package com.mp.player.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.mp.player.Engine
import java.util.concurrent.atomic.AtomicReference

/**
 * Zentrale Hi-Res-Output-Engine.
 *
 * Was sie **wirklich** steuert (Media3-Pfad):
 * - DSP targetSampleRate (Resample in DspProcessor)
 * - DSP float-Ausgabe → DefaultAudioSink float (wenn Caps + Profil + Probe OK)
 * - Bit-Perfect STRICT (DSP-Effekte aus)
 * - Session-Transparenz (requested vs actual)
 *
 * Was sie **nicht** vortäuscht:
 * - USB Exclusive ohne natives Modul
 * - Oboe/AAudio-Direktwahl ohne Backend
 * - BT-Codec-Erzwingung
 * - 24/32-Bit-Ausgabe ohne erfolgreiche Probe/Sink-Freigabe
 */
object OutputEngine {
    private const val TAG = "OutputEngine"

    private val session = AtomicReference(
        OutputSessionInfo(
            request = OutputRequest(
                OutputDriverKind.AUDIOTRACK, 0, PcmSampleFormat.PCM_16BIT,
                followTrackRate = false, baseRateSync = false,
                bitPerfect = BitPerfectMode.OFF, buffer = BufferPreset.STABLE,
                dvcRequested = false
            ),
            activeDevice = null,
            activeDriver = OutputDriverKind.AUDIOTRACK,
            exclusiveAchieved = false,
            requestedSampleRateHz = 0,
            actualDspTargetRateHz = 0,
            actualSinkEncodingLabel = "PCM_16BIT (default)",
            floatSinkEnabled = false,
            bitPerfectStrictActive = false,
            dspBypassed = false,
            notes = listOf("not_initialized"),
            bluetoothCodecHint = null
        )
    )

    /** Ob der PlayerService den Sink mit Float bauen soll (wird bei apply gesetzt). */
    @Volatile var preferFloatSinkForPlayer: Boolean = false
        private set

    @Volatile var trackSampleRateHz: Int = 0

    fun currentSession(): OutputSessionInfo = session.get()

    fun apply(context: Context, trackHz: Int = trackSampleRateHz): OutputSessionInfo {
        trackSampleRateHz = trackHz
        val device = DeviceDetector.activeOutput(context)
        val profile = ProfileStore.resolveFor(context, device)
        val driver = DriverRegistry.selectableDriver(profile.preferredDriver, context)
        val notes = ArrayList<String>()

        val rateRes = SampleRateResolver.resolve(
            trackHz = trackHz,
            preferredHz = profile.sampleRateHz,
            supported = device?.sampleRatesHz.orEmpty(),
            followTrack = profile.followTrackRate || profile.bitPerfect == BitPerfectMode.FOLLOW_TRACK,
            baseRateSync = profile.baseRateSync
        )
        notes += "rate:${rateRes.reason}"

        val strict = profile.bitPerfect == BitPerfectMode.STRICT
        val wantFloat = when (profile.format) {
            PcmSampleFormat.PCM_32BIT_FLOAT -> true
            PcmSampleFormat.PCM_24BIT_PACKED, PcmSampleFormat.PCM_24_IN_32, PcmSampleFormat.PCM_32BIT_INT -> {
                // Media3-Pfad: Float-Sink als High-Res-Transport, wenn Gerät Float kann
                true
            }
            else -> false
        }

        var floatOk = false
        var sinkLabel = "PCM_16BIT"
        if (wantFloat && !strict) {
            // Strict bleibt oft 16-bit passthrough-näher am System; Float nur wenn sinnvoll
        }
        if (wantFloat) {
            val deviceAllows = device == null || device.supportsFloat || device.sampleRatesHz.isEmpty()
            val probe = DeviceDetector.probeAudioTrack(
                sampleRate = if (rateRes.rateHz >= 8000) rateRes.rateHz else 48000,
                channelConfig = AudioFormat.CHANNEL_OUT_STEREO,
                encoding = AudioFormat.ENCODING_PCM_FLOAT
            )
            if (device?.isBluetooth == true) {
                notes += "bt_float_discouraged"
                // BT: Float an AudioTrack bringt selten echten Hi-Res-Codec-Nutzen
                floatOk = false
                sinkLabel = "PCM_16BIT (Bluetooth – Codec vom System)"
            } else if (deviceAllows && probe) {
                floatOk = true
                sinkLabel = "PCM_FLOAT (AudioTrack probe OK)"
                notes += "float_probe_ok"
            } else {
                floatOk = false
                sinkLabel = "PCM_16BIT (float nicht verfügbar / Probe fehlgeschlagen)"
                notes += "float_fallback_16"
            }
        }

        if (device?.isBluetooth == true) {
            notes += "bluetooth_compressed_path"
        }
        if (profile.preferredDriver != driver) {
            notes += "driver_fallback:${profile.preferredDriver}->$driver"
        }
        if (profile.dvcRequested) {
            notes += "dvc_requested_but_no_hardware_api"
        }

        // DSP anbinden
        Engine.proc.bitPerfectStrict = strict
        Engine.proc.trackSampleRateHz = trackHz
        Engine.proc.targetSampleRate = rateRes.rateHz
        Engine.proc.preferFloatSink = floatOk
        Engine.proc.floatOutput = floatOk
        preferFloatSinkForPlayer = floatOk

        val req = OutputRequest(
            driver = driver,
            sampleRateHz = profile.sampleRateHz,
            format = profile.format,
            followTrackRate = profile.followTrackRate,
            baseRateSync = profile.baseRateSync,
            bitPerfect = profile.bitPerfect,
            buffer = profile.buffer,
            dvcRequested = profile.dvcRequested
        )
        val info = OutputSessionInfo(
            request = req,
            activeDevice = device,
            activeDriver = driver,
            exclusiveAchieved = false,
            requestedSampleRateHz = rateRes.rateHz,
            actualDspTargetRateHz = Engine.proc.targetSampleRate,
            actualSinkEncodingLabel = sinkLabel,
            floatSinkEnabled = floatOk,
            bitPerfectStrictActive = strict,
            dspBypassed = strict,
            notes = notes,
            bluetoothCodecHint = if (device?.isBluetooth == true)
                DeviceDetector.bluetoothCodecHint(context) else null
        )
        session.set(info)
        Log.i(TAG, "apply rate=${rateRes.rateHz} float=$floatOk strict=$strict device=${device?.productName} notes=$notes")
        return info
    }

    /** Nach AudioTrack-Init-Fehler: hart auf 16-Bit / Auto-Rate. */
    fun fallbackToSafe16(context: Context, reason: String): OutputSessionInfo {
        Engine.proc.preferFloatSink = false
        Engine.proc.floatOutput = false
        Engine.proc.targetSampleRate = 0
        preferFloatSinkForPlayer = false
        val prev = session.get()
        val info = prev.copy(
            floatSinkEnabled = false,
            actualSinkEncodingLabel = "PCM_16BIT (fallback: $reason)",
            actualDspTargetRateHz = 0,
            requestedSampleRateHz = 0,
            notes = prev.notes + "safe_fallback:$reason"
        )
        session.set(info)
        Log.w(TAG, "safe fallback: $reason")
        return info
    }

    fun formatLabel(fmt: PcmSampleFormat): String = when (fmt) {
        PcmSampleFormat.PCM_16BIT -> "16-bit PCM"
        PcmSampleFormat.PCM_24BIT_PACKED -> "24-bit packed"
        PcmSampleFormat.PCM_24_IN_32 -> "24-in-32"
        PcmSampleFormat.PCM_32BIT_INT -> "32-bit int"
        PcmSampleFormat.PCM_32BIT_FLOAT -> "32-bit float"
    }
}
