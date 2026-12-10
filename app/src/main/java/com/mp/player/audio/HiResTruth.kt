package com.mp.player.audio

import android.content.Context
import android.media.AudioManager
import com.mp.player.Engine

/**
 * Die vier Zustände, die bisher vermischt wurden (siehe HI-RES OUTPUT REPAIR, Abschnitt 2):
 *  1. angefordert   - Einstellung/Profil verlangt Hi-Res
 *  2. initialisiert - AudioTrack-Probe hat das Format wirklich geöffnet / DSP hat es dem Sink angeboten
 *  3. bereitgestellt - Media3 meldet: AudioTrack wurde mit genau diesen Parametern geöffnet
 *  4. übernommen    - Rate/Encoding des geöffneten AudioTracks entsprechen dem Plan
 * Was dahinter im Android-Mixer/HAL passiert, ist über öffentliche APIs NICHT feststellbar und wird so auch nicht behauptet.
 */
enum class HiResPhase(val label: String) {
    DISABLED("Hi-Res deaktiviert"),
    REQUESTED("Hi-Res angefordert"),
    INITIALIZING("Hi-Res wird initialisiert"),
    INITIALIZED("Hi-Res initialisiert – Ausgabe weicht vom Plan ab"),
    ACTIVE("Hi-Res aktiv – Format vom System übernommen"),
    UNAVAILABLE("Hi-Res nicht verfügbar"),
    FAILED("Hi-Res fehlgeschlagen"),
    STANDARD_ACTIVE("Standardausgabe aktiv"),
    FALLBACK_ACTIVE("Fallback aktiv")
}

/** Was Media3 über den tatsächlich geöffneten AudioTrack gemeldet hat. */
data class TrackInitFact(
    val sampleRateHz: Int,
    val isFloat: Boolean,
    val encodingLabel: String,
    val bufferBytes: Int,
    val offload: Boolean
)

data class HiResFacts(
    val requested: Boolean,
    val plannedRateHz: Int,          // 0 = Quellrate
    val plannedFloat: Boolean,
    val probeFailedForRequest: Boolean,
    val fallbackReason: String?,
    val dspConfigured: Boolean,
    val dspOfferedRateHz: Int,
    val dspOfferedFloat: Boolean,
    val trackInit: TrackInitFact?,
    val lastSinkError: String?
)

data class HiResSnapshot(
    val phase: HiResPhase,
    val rows: List<Pair<String, String>>
)

object HiResTruth {

    // ---- vom OutputEngine.apply() gesetzt (Plan) ----
    @Volatile var requested = false
    @Volatile var requestedRateHz = 0
    @Volatile var requestedFloat = false
    @Volatile var plannedRateHz = 0
    @Volatile var plannedFloat = false
    @Volatile var probeFailedForRequest = false
    @Volatile var probeNote = ""
    @Volatile var fallbackReason: String? = null

    // ---- vom Media3-Sink gemeldet (Ist) ----
    @Volatile var trackInit: TrackInitFact? = null
    @Volatile var lastSinkError: String? = null

    fun onTrackInitialized(f: TrackInitFact) {
        trackInit = f
        lastSinkError = null
    }

    fun onSinkError(msg: String) {
        lastSinkError = msg
    }

    /** Reine Logik, ohne Android-Klassen: testbar. */
    fun derivePhase(f: HiResFacts): HiResPhase {
        if (!f.requested) return HiResPhase.DISABLED
        if (f.fallbackReason != null) return HiResPhase.FALLBACK_ACTIVE
        if (f.lastSinkError != null) return HiResPhase.FAILED
        if (f.probeFailedForRequest) return HiResPhase.UNAVAILABLE
        val t = f.trackInit ?: return if (f.dspConfigured) HiResPhase.INITIALIZING else HiResPhase.REQUESTED
        val matchesOffer = t.sampleRateHz == f.dspOfferedRateHz && t.isFloat == f.dspOfferedFloat
        val matchesPlan = matchesOffer && t.isFloat == f.plannedFloat &&
            (f.plannedRateHz == 0 || f.plannedRateHz == t.sampleRateHz)
        val planIsMoreThanStandard = f.plannedFloat || f.plannedRateHz > 0
        return when {
            matchesPlan && planIsMoreThanStandard -> HiResPhase.ACTIVE
            matchesPlan -> HiResPhase.STANDARD_ACTIVE
            else -> HiResPhase.INITIALIZED
        }
    }

    fun snapshot(context: Context): HiResSnapshot {
        val p = Engine.proc
        val t = trackInit
        val facts = HiResFacts(
            requested = requested,
            plannedRateHz = plannedRateHz,
            plannedFloat = plannedFloat,
            probeFailedForRequest = probeFailedForRequest,
            fallbackReason = fallbackReason,
            dspConfigured = p.offeredOutRateHz > 0,
            dspOfferedRateHz = p.offeredOutRateHz,
            dspOfferedFloat = p.offeredOutFloat,
            trackInit = t,
            lastSinkError = lastSinkError
        )
        val phase = derivePhase(facts)

        val mixer = try {
            (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        } catch (_: Throwable) { null }

        fun rate(hz: Int) = if (hz > 0) "${hz / 1000f} kHz" else "Quellrate"
        fun fmt(f: Boolean) = if (f) "Float32" else "16 Bit"
        val rows = ArrayList<Pair<String, String>>()
        rows += "1 Angefordert" to if (requested) "${rate(requestedRateHz)} · ${fmt(requestedFloat)}" else "Standard"
        rows += "2 Geprüft (AudioTrack-Probe)" to
            (if (probeNote.isBlank()) "noch nicht geprüft" else probeNote)
        rows += "Plan für den Sink" to "${rate(plannedRateHz)} · ${fmt(plannedFloat)}"
        rows += "3 DSP bietet dem Sink an" to
            (if (p.offeredOutRateHz > 0) "${p.offeredOutRateHz / 1000f} kHz · ${fmt(p.offeredOutFloat)} (Quelle: ${p.configuredInRateHz} Hz)"
            else "noch keine Wiedergabe seit Start")
        rows += "4 AudioTrack geöffnet (Media3 meldet)" to
            (if (t != null) "${t.sampleRateHz / 1000f} kHz · ${t.encodingLabel} · Puffer ${t.bufferBytes} B" +
                (if (t.offload) " · Offload" else "")
            else "unbekannt (noch nicht gemeldet)")
        rows += "System-Mixerrate (Primärausgang)" to (mixer?.let { "$it Hz" } ?: "unbekannt")
        if (t != null && mixer != null && t.sampleRateHz != mixer) {
            rows += "Hinweis" to "Track-Rate ≠ Mixerrate: Android kann intern resamplen. Ob der Pfad direkt arbeitet, ist über öffentliche APIs nicht feststellbar."
        } else if (phase == HiResPhase.ACTIVE) {
            rows += "Hinweis" to "„Aktiv“ = AudioTrack mit dem geplanten Format geöffnet. Was der Samsung-Audio-HAL dahinter macht, ist nicht nachweisbar."
        }
        fallbackReason?.let { rows += "Fallback-Ursache" to it }
        lastSinkError?.let { rows += "Letzter Sink-Fehler" to it }
        return HiResSnapshot(phase, rows)
    }
}
