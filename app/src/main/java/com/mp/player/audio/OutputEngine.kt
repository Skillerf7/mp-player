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

    /** Wird vom PlayerService gesetzt: Sink neu aufbauen, wenn sich der Plan geaendert hat. */
    @Volatile var planChangedListener: (() -> Unit)? = null

    /** Nach einem AudioTrack-Fehler gesperrt, bis Nutzer/Geraet etwas aendern (sonst probiert apply() es sofort wieder). */
    @Volatile private var fallbackLock: String? = null

    fun clearFallbackLock() {
        fallbackLock = null
        HiResTruth.fallbackReason = null
    }

    /**
     * Einstellungen "Hi-Res / Ausgabe" (Modus, Rate, Bit-Tiefe) und Geraete-Profil zusammenfuehren.
     *
     * Frueher las apply() NUR das Geraete-Profil (Lautsprecher/Kabel/BT: 16 Bit, Rate Auto). Was der Nutzer unter
     * "Hi-Res / Ausgabe" einstellte, wurde in den Store geschrieben und nie an die Engine weitergereicht.
     *  - STANDARD: kein Hi-Res (Quellrate, 16 Bit)
     *  - HIRES:    Rate/Bit-Tiefe aus den Einstellungen gewinnen gegen das Profil
     *  - AUTO:     das Geraete-Profil entscheidet
     */
    internal fun effectiveProfile(base: DeviceProfile, mode: String, rateHz: Int, bits: Int): DeviceProfile = when (mode) {
        "OUTPUT_STANDARD" -> base.copy(
            sampleRateHz = 0, format = PcmSampleFormat.PCM_16BIT,
            followTrackRate = false, baseRateSync = false
        )
        "OUTPUT_HIRES" -> base.copy(
            sampleRateHz = if (rateHz >= 8000) rateHz else base.sampleRateHz,
            format = when {
                bits >= 32 -> PcmSampleFormat.PCM_32BIT_FLOAT
                bits >= 24 -> PcmSampleFormat.PCM_24_IN_32
                else -> PcmSampleFormat.PCM_16BIT
            }
        )
        else -> base
    }

    /** Hoechste Rate <= Wunsch (selbe Familie, dann 48/44,1 kHz), die sich als AudioTrack wirklich oeffnen laesst. */
    internal fun verifyRate(requestedHz: Int, float: Boolean): Pair<Int, String> {
        if (requestedHz < 8000) return 0 to "Quellrate (keine Zielrate)"
        val enc = if (float) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val cands = (listOf(requestedHz) +
            SampleRateTables.familyOf(requestedHz).filter { it < requestedHz }.sortedDescending() +
            listOf(48000, 44100)).distinct().filter { it in 8000..384000 }
        val tried = StringBuilder()
        for (c in cands) {
            val ok = DeviceDetector.probeAudioTrack(c, AudioFormat.CHANNEL_OUT_STEREO, enc)
            tried.append("${c / 1000f} kHz ").append(if (ok) "ok" else "nicht oeffnbar").append("; ")
            if (ok) {
                val note = if (c == requestedHz) tried.toString().trim()
                else tried.toString().trim() + " -> ${c / 1000f} kHz"
                return c to note
            }
        }
        return 0 to (tried.toString().trim() + " -> Quellrate")
    }

    fun apply(context: Context, trackHz: Int = trackSampleRateHz, reconfigure: Boolean = false): OutputSessionInfo {
        trackSampleRateHz = trackHz
        val device = DeviceDetector.activeOutput(context)
        val store = com.mp.player.Store(context)
        val profile = effectiveProfile(
            ProfileStore.resolveFor(context, device),
            store.hiresOutputMode, store.hiresSampleRate, store.hiresBitDepth
        )
        val driver = DriverRegistry.selectableDriver(profile.preferredDriver, context)
        val notes = ArrayList<String>()
        val locked = fallbackLock

        val followTrack = profile.followTrackRate || profile.bitPerfect == BitPerfectMode.FOLLOW_TRACK
        val rateRes = SampleRateResolver.resolve(
            trackHz = trackHz,
            preferredHz = profile.sampleRateHz,
            supported = device?.sampleRatesHz.orEmpty(),
            followTrack = followTrack,
            baseRateSync = profile.baseRateSync
        )
        notes += "rate:${rateRes.reason}"

        val strict = profile.bitPerfect == BitPerfectMode.STRICT
        // Jedes Format ueber 16 Bit laeuft hier als Float-Transport (Media3 kann 24/32 Bit nicht anders an den Sink geben).
        val wantFloat = profile.format != PcmSampleFormat.PCM_16BIT

        var floatOk = false
        var sinkLabel = "PCM_16BIT"
        if (locked != null) {
            notes += "fallback_locked:$locked"
            sinkLabel = "PCM_16BIT (Fallback: $locked)"
        } else if (wantFloat) {
            val probeRate = when {
                rateRes.rateHz in 8000..384000 -> rateRes.rateHz
                trackHz >= 8000 -> trackHz
                else -> 48000
            }
            val deviceAllows = device == null || device.supportsFloat || device.sampleRatesHz.isEmpty() ||
                device.encodings.isEmpty()
            // Echte Probe: AudioTrack mit Float wirklich erzeugen (nicht nur getMinBufferSize).
            val probe = DeviceDetector.probeAudioTrack(
                sampleRate = probeRate,
                channelConfig = AudioFormat.CHANNEL_OUT_STEREO,
                encoding = AudioFormat.ENCODING_PCM_FLOAT
            )
            if (device?.isBluetooth == true) {
                notes += "bt_float_discouraged"
                sinkLabel = "PCM_16BIT (Bluetooth: Codec vom System, Float nicht angefordert)"
            } else if (deviceAllows && probe) {
                floatOk = true
                sinkLabel = "PCM_FLOAT (geplant; AudioTrack-Probe ok)"
                notes += "float_probe_ok"
            } else {
                sinkLabel = "PCM_16BIT (Float: Probe fehlgeschlagen oder vom Geraet nicht gemeldet)"
                notes += "float_fallback_16"
            }
        }

        // Zielrate pro Titel: wird erst beim Konfigurieren des Sinks mit der echten Quellrate aufgeloest.
        val rateWanted = profile.sampleRateHz >= 8000 || followTrack || profile.baseRateSync
        val finalFloat = floatOk
        Engine.proc.rateResolver = if (locked != null || !rateWanted) {
            { _: Int -> 0 }
        } else {
            { src: Int ->
                val r = SampleRateResolver.resolve(
                    src, profile.sampleRateHz, device?.sampleRatesHz.orEmpty(), followTrack, profile.baseRateSync
                )
                val (vr, vnote) = verifyRate(r.rateHz, finalFloat)
                HiResTruth.plannedRateHz = vr
                HiResTruth.probeNote = vnote
                vr
            }
        }
        val verified: Int
        if (locked != null || !rateWanted) {
            verified = 0
            HiResTruth.probeNote = if (locked != null) "Fallback aktiv ($locked)" else "keine Zielrate noetig (Quellrate)"
        } else {
            val (v, note) = verifyRate(rateRes.rateHz, floatOk)
            verified = v
            HiResTruth.probeNote = note
        }
        notes += "rate_verified:$verified"

        if (device?.isBluetooth == true) notes += "bluetooth_compressed_path"
        if (profile.preferredDriver != driver) notes += "driver_fallback:${profile.preferredDriver}->$driver"
        if (profile.dvcRequested) notes += "dvc_requested_but_no_hardware_api"

        // DSP anbinden
        Engine.proc.bitPerfectStrict = strict
        Engine.proc.trackSampleRateHz = trackHz
        Engine.proc.targetSampleRate = verified
        Engine.proc.preferFloatSink = floatOk
        Engine.proc.floatOutput = floatOk
        preferFloatSinkForPlayer = floatOk

        // Ehrlicher Status: angefordert / geprueft / geplant (Ist-Werte kommen vom Sink, siehe HiResTruth)
        HiResTruth.requested = wantFloat || profile.sampleRateHz >= 88200
        HiResTruth.requestedRateHz = profile.sampleRateHz
        HiResTruth.requestedFloat = wantFloat
        HiResTruth.plannedRateHz = verified
        HiResTruth.plannedFloat = floatOk
        HiResTruth.fallbackReason = locked
        HiResTruth.probeFailedForRequest = locked == null && HiResTruth.requested && !floatOk && verified == 0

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
            requestedSampleRateHz = profile.sampleRateHz,
            actualDspTargetRateHz = verified,
            actualSinkEncodingLabel = sinkLabel,
            floatSinkEnabled = floatOk,
            bitPerfectStrictActive = strict,
            dspBypassed = strict,
            notes = notes,
            bluetoothCodecHint = if (device?.isBluetooth == true)
                DeviceDetector.bluetoothCodecHint(context) else null
        )
        session.set(info)
        Log.i(
            TAG,
            "apply requested=${profile.sampleRateHz}Hz/${profile.format} planned=${verified}Hz float=$floatOk " +
                "strict=$strict device=${device?.productName} notes=$notes"
        )
        if (reconfigure) planChangedListener?.invoke()
        return info
    }

    /** Ausgang gewechselt (Kopfhoerer/USB/BT): alte Probe-Ergebnisse und Fallback-Sperre gelten nicht mehr. */
    fun onOutputDevicesChanged(context: Context, why: String): OutputSessionInfo {
        DeviceDetector.clearProbeCache()
        clearFallbackLock()
        HiResTruth.lastSinkError = null
        Log.i(TAG, "Ausgang geaendert ($why) - Faehigkeiten werden neu ermittelt")
        return apply(context, trackSampleRateHz, reconfigure = true)
    }

    /** Nach AudioTrack-Init-Fehler: hart auf 16-Bit / Auto-Rate - mit Ursache, bis sich Ausgang/Einstellung aendert. */
    fun fallbackToSafe16(context: Context, reason: String): OutputSessionInfo {
        fallbackLock = reason
        Engine.proc.preferFloatSink = false
        Engine.proc.floatOutput = false
        Engine.proc.targetSampleRate = 0
        Engine.proc.rateResolver = { _: Int -> 0 }
        preferFloatSinkForPlayer = false
        HiResTruth.fallbackReason = reason
        HiResTruth.plannedFloat = false
        HiResTruth.plannedRateHz = 0
        val prev = session.get()
        val info = prev.copy(
            floatSinkEnabled = false,
            actualSinkEncodingLabel = "PCM_16BIT (Fallback: $reason)",
            actualDspTargetRateHz = 0,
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
