package com.mp.player.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build

object DeviceDetector {

    fun listOutputs(context: Context): List<DeviceOutputCaps> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { toCaps(it) }
    }

    /**
     * Aktiver Ausgang heuristisch priorisieren (USB > Wired > BT > Speaker).
     * Android liefert nicht immer "is active"; Priority ist Best-Effort.
     */
    fun activeOutput(context: Context): DeviceOutputCaps? {
        val priority = listOf(
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )
        val all = listOutputs(context)
        return all.minByOrNull { d ->
            val i = priority.indexOf(d.typeConstant)
            if (i < 0) 99 else i
        }
    }

    fun toCaps(d: AudioDeviceInfo): DeviceOutputCaps {
        val rates = d.sampleRates?.toList()?.filter { it > 0 }?.sorted()?.distinct() ?: emptyList()
        val enc = d.encodings?.toList() ?: emptyList()
        val ch = d.channelCounts?.toList() ?: emptyList()
        val isBt = d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        val isUsb = d.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            d.type == AudioDeviceInfo.TYPE_USB_HEADSET
        val isWired = d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || isUsb
        val supportsFloat = AudioFormat.ENCODING_PCM_FLOAT in enc
        val supports24 = AudioFormat.ENCODING_PCM_24BIT_PACKED in enc ||
            (Build.VERSION.SDK_INT >= 31 && enc.any { it == 0x15 /* ENCODING_PCM_24BIT_PACKED */ })
        val supports32 = AudioFormat.ENCODING_PCM_32BIT in enc
        val cat = when {
            isUsb -> OutputCategory.USB
            isBt -> OutputCategory.BLUETOOTH
            d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputCategory.SPEAKER
            isWired -> OutputCategory.WIRED
            d.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> OutputCategory.NETWORK
            else -> OutputCategory.OTHER
        }
        val hiRes = !isBt && (rates.any { it > 48000 } || supports24 || supportsFloat || supports32)
        return DeviceOutputCaps(
            deviceId = d.id,
            productName = d.productName?.toString()?.ifBlank { "Device ${d.id}" } ?: "Device ${d.id}",
            category = cat,
            typeConstant = d.type,
            sampleRatesHz = rates,
            encodings = enc,
            channelCounts = ch,
            supportsFloat = supportsFloat,
            supports24Bit = supports24,
            supports32Bit = supports32,
            isBluetooth = isBt,
            isUsb = isUsb,
            isWired = isWired,
            hiResLikely = hiRes
        )
    }

    /**
     * Probe: kann AudioTrack mit rate/format geöffnet werden?
     * Kein dauerhafter Stream – nur Capability-Check.
     */
    private val probeCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Nach Geräte-/Routing-Wechsel aufrufen: alte Probe-Ergebnisse gelten für den neuen Ausgang nicht mehr. */
    fun clearProbeCache() = probeCache.clear()

    /**
     * Probe: laesst sich ein AudioTrack mit rate/format wirklich ERZEUGEN (state == INITIALIZED)?
     * Frueher genuegte getMinBufferSize() > 0 - das sagt nur, dass die Kombination bekannt ist, nicht dass der Track
     * oeffnet. Der Probe-Track wird sofort wieder freigegeben (kein Ton). Ergebnis wird je Kombination gemerkt.
     */
    fun probeAudioTrack(sampleRate: Int, channelConfig: Int, encoding: Int): Boolean {
        if (sampleRate < 8000) return false
        val key = "$sampleRate/$channelConfig/$encoding"
        probeCache[key]?.let { return it }
        val ok = try {
            val min = AudioTrack.getMinBufferSize(sampleRate, channelConfig, encoding)
            if (min <= 0 || min == AudioTrack.ERROR || min == AudioTrack.ERROR_BAD_VALUE) {
                false
            } else {
                val t = AudioTrack.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(encoding)
                            .setChannelMask(channelConfig)
                            .build()
                    )
                    .setBufferSizeInBytes(min)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                val initialized = t.state == AudioTrack.STATE_INITIALIZED
                t.release()
                initialized
            }
        } catch (_: Throwable) {
            false
        }
        probeCache[key] = ok
        return ok
    }

    fun bluetoothCodecHint(context: Context): String {
        // Android public API liefert Codec-Namen nicht zuverlässig ohne hidden APIs.
        return "unbekannt (System-API liefert Codec nicht zuverlässig)"
    }
}
