package com.mp.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

data class Band(val f: Float, val g: Float, val q: Float) // Hz, dB, Q

data class Dsp(
    val on: Boolean = true,
    val pre: Float = 0f,
    val bands: List<Band> = Eq.flatBands(), // 32 Baender (aeltere gespeicherte Staende mit anderer Bandzahl laufen weiter)
    val bass: Float = 0f,
    val treble: Float = 0f,
    val bassBoost: Boolean = false,
    val trebleBoost: Boolean = false,
    val limiter: Boolean = true,
    val reverbMix: Float = 0f,   // 0 = aus/trocken, 1 = voller Hall-Anteil
    val reverbSize: Float = 0.5f, // 0 = kleiner Raum, 1 = großer Raum (Decay-Länge)
    // PARAM 2 (wie Poweramp-Stack DVC > EQ > PARAM 2 > TON > LMT): zwei Shelf-Baender mit Gain/Freq/Q
    val pLowDb: Float = 0f,
    val pLowHz: Float = Eq.PARAM_LOW_HZ,
    val pLowQ: Float = Eq.PARAM_LOW_Q,
    val pHighDb: Float = 0f,
    val pHighHz: Float = Eq.PARAM_HIGH_HZ,
    val pHighQ: Float = Eq.PARAM_HIGH_Q
)

/**
 * Shared spectrum for UI visualizers. FFT only runs while [consumers] > 0
 * so background playback (screen off) skips the expensive analysis path.
 */
object Spectrum {
    @Volatile var bands = FloatArray(32)
    /** Number of active visualizer/UI consumers. Audio path skips FFT when 0. */
    @Volatile var consumers: Int = 0
    fun acquire() { synchronized(this) { consumers++ } }
    fun release() { synchronized(this) { if (consumers > 0) consumers-- } }
    fun isNeeded(): Boolean = consumers > 0
}

object Engine {
    val proc = DspProcessor()

    /**
     * true = der laufende Klang wurde nur fuer diese Sitzung veraendert (z. B. durch den KI-Assistenten) und
     * ist NICHT gespeichert. Die Klang-Screens zeigen dann diesen Stand an, speichern ihn aber nicht von selbst.
     */
    @Volatile var sessionChanged = false

    /** Der Stand, den die Wiedergabe gerade wirklich benutzt - sonst der gespeicherte. */
    fun currentDsp(store: Store): Dsp = if (sessionChanged) proc.cfg else store.dsp()
}

// Biquad-Filter (RBJ Cookbook). kind: 0 = Peak, 1 = Low-Shelf, 2 = High-Shelf
internal class Bq {
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
    var z1 = 0.0; var z2 = 0.0
    fun reset() { z1 = 0.0; z2 = 0.0 }
    /** Betrag des Frequenzgangs in dB bei Frequenz f (fuer die Kurvenanzeige). */
    fun magDb(f: Double, fs: Double): Double {
        val w = 2 * PI * f / fs
        val cw = cos(w); val sw = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = b0 + b1 * cw + b2 * c2; val ni = -(b1 * sw + b2 * s2)
        val dr = 1 + a1 * cw + a2 * c2; val di = -(a1 * sw + a2 * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di + 1e-30) + 1e-30)
    }
    fun run(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
    fun set(kind: Int, f: Double, g: Double, q: Double, fs: Double) {
        val a = 10.0.pow(g / 40)
        val w = 2 * PI * min(f, fs * 0.45) / fs
        val c = cos(w)
        val s = sin(w)
        val n: DoubleArray
        if (kind == 0) {
            val al = s / (2 * q)
            n = doubleArrayOf(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
        } else {
            val t = sqrt(a) * s / q.coerceAtLeast(0.2) // RBJ: 2*sqrt(A)*alpha, alpha = sin(w)/(2Q)
            n = if (kind == 1) doubleArrayOf(
                a * ((a + 1) - (a - 1) * c + t), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - t),
                (a + 1) + (a - 1) * c + t, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - t
            ) else doubleArrayOf(
                a * ((a + 1) + (a - 1) * c + t), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - t),
                (a + 1) - (a - 1) * c + t, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - t
            )
        }
        b0 = n[0] / n[3]; b1 = n[1] / n[3]; b2 = n[2] / n[3]; a1 = n[4] / n[3]; a2 = n[5] / n[3]
    }
}

// Einfacher Schroeder-Hall: 4 parallele Kammfilter + 2 serielle Allpass-Filter.
// Stereo-Variante (separate Verzögerungslängen L/R für Breite) für ch==2,
// Mono-Fallback (auf mono-Summe, gleich auf alle Kanäle addiert) für alles andere.
private class Comb(size: Int) {
    private val buf = DoubleArray(size.coerceAtLeast(1))
    private var idx = 0
    var fb = 0.5
    fun process(x: Double): Double {
        val y = buf[idx]
        buf[idx] = x + y * fb
        idx = (idx + 1) % buf.size
        return y
    }
}

private class Allpass(size: Int) {
    private val buf = DoubleArray(size.coerceAtLeast(1))
    private var idx = 0
    private val g = 0.5
    fun process(x: Double): Double {
        val bo = buf[idx]
        val y = -g * x + bo
        buf[idx] = x + bo * g
        idx = (idx + 1) % buf.size
        return y
    }
}

private class ReverbChannel(fs: Double, msOffset: Double) {
    private val combs = listOf(29.7, 37.1, 41.1, 43.7).map {
        Comb(((it + msOffset) / 1000.0 * fs).toInt())
    }
    private val aps = listOf(5.0, 1.7).map { Allpass((it / 1000.0 * fs).toInt()) }
    fun setFeedback(fb: Double) { combs.forEach { it.fb = fb } }
    fun process(x: Double): Double {
        var w = combs.sumOf { it.process(x) } * 0.25
        for (ap in aps) w = ap.process(w)
        return w
    }
}

private class Reverb(fs: Double, stereo: Boolean) {
    private val left = ReverbChannel(fs, 0.0)
    private val right = if (stereo) ReverbChannel(fs, 0.8) else left
    fun setSize(size: Float) {
        val fb = 0.28 + size.toDouble().coerceIn(0.0, 1.0) * 0.68 // 0.28..0.96
        left.setFeedback(fb); if (right !== left) right.setFeedback(fb)
    }
    fun process(l: Double, r: Double): Pair<Double, Double> = left.process(l) to right.process(r)
}

class DspProcessor : BaseAudioProcessor() {
    @Volatile private var dirty = true
    @Volatile var cfg = Dsp()
        set(v) { field = v; dirty = true }

    /**
     * Früher: true = PCM-Float an AudioTrack (bricht auf vielen Samsungs).
     * Jetzt: steuert nur noch den optionalen Float-Sink (experimentell).
     * EQ läuft IMMER in Double – Hi-Res-Qualität braucht keinen Float an den DAC.
     * Standard false = stabile 16-Bit-Ausgabe (Poweramp-ähnlich: intern high-res, Gerät bekommt was geht).
     */
    @Volatile var floatOutput = false

    /** true = Nutzer will wirklich Float an den Sink (kann scheitern → Fallback 16-Bit). */
    @Volatile var preferFloatSink = false

    /**
     * Erzwungene Ausgabe-Sample-Rate in Hz (0 = Quellrate).
     * z. B. 96000 / 192000 – DSP resamplet, AudioTrack öffnet mit dieser Rate (Poweramp-ähnlich).
     * Scheitert der Track → handleError setzt auf 0 zurück.
     */
    @Volatile var targetSampleRate = 0

    /**
     * Wird in [onConfigure] mit der TATSAECHLICHEN Quellrate des gerade startenden Titels aufgerufen und liefert die
     * Ziel-Rate (0 = Quellrate). Vorher kam die Quellrate erst nach dem Titelwechsel (onMediaItemTransition) - der Sink
     * war da schon mit den Werten des vorherigen Titels konfiguriert, Hi-Res griff einen Titel zu spaet.
     */
    @Volatile var rateResolver: ((Int) -> Int)? = null

    /** Ist-Werte der letzten Konfiguration (was dem Sink angeboten wurde) - fuer ehrliche Statusanzeige. */
    @Volatile var configuredInRateHz = 0
    @Volatile var offeredOutRateHz = 0
    @Volatile var offeredOutFloat = false

    /** ReplayGain / Lautheits-Normalisierung in dB (wirkt immer, unabhaengig vom EQ-Schalter; 0 = aus). */
    @Volatile var replayGainDb = 0f
    /** false = kein AutoComp (Transparent / Nutzer-Aus). */
    @Volatile var autoCompOn = true
        set(v) {
            if (field == v) return
            field = v
            // Sofort wirksam: Rebuild erzwingen, damit autoCompDb neu berechnet wird
            dirty = true
        }
    private var outFloat = true
    // Nach einem unerwarteten Fehler: Effekte aus, Ton laeuft unveraendert weiter (statt Stille/Absturz)
    @Volatile private var failed = false

    private var fs = 44100.0
    private var ch = 2
    private var isFloat = false
    private var fl = Array(0) { Array(0) { Bq() } }
    private var y = DoubleArray(2)
    private var gain = 1.0
    private val N = 1024
    private val buf = DoubleArray(N)
    private var n = 0
    private val re = DoubleArray(N)
    private val im = DoubleArray(N)
    private val win = DoubleArray(N) { 0.5 - 0.5 * cos(2 * PI * it / N) }
    private val sm = FloatArray(32)
    private var reverb: Reverb? = null
    private var reverbFs = -1.0
    private var reverbSizeApplied = -1f

    private var inRate = 44100
    private var outRate = 44100
    /**
     * Phasen-Akkumulator für kontinuierliches Resampling über Buffer hinweg.
     * Darf temporär negativ sein (Rest aus vorherigem Buffer relativ zur aktuellen Buffer-Startposition).
     * Wird in onFlush/onReset/onConfigure sauber zurückgesetzt.
     */
    private var resamplePhase = 0.0
    private var lastIn = DoubleArray(0)
    /** Einfacher Anti-Alias-Zustand für Downsampling (One-Pole LP pro Kanal). */
    private var aaState = DoubleArray(0)
    private var aaCoeff = 1.0
    /**
     * Wiederverwendete Resample-Eingangspuffer – keine Allokation pro Buffer.
     * Verhindert GC-Pausen (häufige Ursache für Screen-off-Stottern).
     */
    private var resampleRaw: Array<DoubleArray> = Array(0) { DoubleArray(0) }
    private var resampleCap = 0

    /** Bit-Perfect STRICT: EQ/Reverb/Limiter überspringen (nur Gain-Pfad / Passthrough-nah). */
    @Volatile var bitPerfectStrict = false
    /** Track-Source-Rate in Hz (0 = unbekannt) – für Follow-Track-Resampling. */
    @Volatile var trackSampleRateHz = 0

    override fun onConfigure(inp: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inp.encoding != C.ENCODING_PCM_16BIT && inp.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        isFloat = inp.encoding == C.ENCODING_PCM_FLOAT
        inRate = inp.sampleRate
        ch = inp.channelCount
        y = DoubleArray(ch)
        lastIn = DoubleArray(ch)
        resamplePhase = 0.0
        aaState = DoubleArray(ch)
        // Die Quellrate ist erst HIER sicher bekannt (Format des gerade startenden Titels).
        trackSampleRateHz = inRate
        val forced = try { rateResolver?.invoke(inRate) ?: targetSampleRate } catch (_: Throwable) { targetSampleRate }
        targetSampleRate = forced
        outRate = when {
            forced >= 44100 && forced <= 384000 -> forced
            else -> inRate
        }
        // Filter bei Ausgabe-Rate (nach Resample)
        fs = outRate.toDouble()
        // Anti-Alias nur bei echtem Downsampling (inRate > outRate)
        aaCoeff = if (inRate > outRate && outRate > 0) {
            // Einpoliger LP nahe Nyquist der Zielrate; einfache, stabile Approximation
            val fc = 0.45 * outRate
            val x = exp(-2.0 * PI * fc / inRate)
            1.0 - x
        } else 1.0
        fl = Array(0) { Array(0) { Bq() } }
        dirty = true
        failed = false
        outFloat = preferFloatSink && floatOutput
        configuredInRateHz = inRate
        offeredOutRateHz = outRate
        offeredOutFloat = outFloat
        return AudioProcessor.AudioFormat(
            outRate, inp.channelCount,
            if (outFloat) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
        )
    }

    // Baender mit ~0 dB werden uebersprungen (spart CPU: ein flacher 32-Band-EQ kostet nichts)
    private var active = BooleanArray(0)
    @Volatile private var autoCompDb = 0.0 // gemessene Preamp-Absenkung gegen Uebersteuern (siehe Eq.autoComp)

    private fun rebuild() {
        val sp = Eq.specs(cfg)
        autoCompDb = if (autoCompOn) Eq.autoComp(cfg) else 0.0
        if (fl.size != ch || fl.firstOrNull()?.size != sp.size) fl = Array(ch) { Array(sp.size) { Bq() } }
        if (active.size != sp.size) active = BooleanArray(sp.size)
        sp.forEachIndexed { i, s -> active[i] = abs(s[2]) > 0.05 }
        for (k in 0 until ch) sp.forEachIndexed { i, s ->
            fl[k][i].set(s[0].toInt(), s[1], s[2], s[3], fs)
            if (!active[i]) fl[k][i].reset()
        }
    }

    // Ein Fehler in der DSP-Kette darf nie die Wiedergabe beenden: Effekte abschalten, Ton unveraendert weiter.
    override fun queueInput(inp: ByteBuffer) {
        inp.order(ByteOrder.nativeOrder())
        val bytesPerIn = if (isFloat) 4 else 2
        val inFrames = inp.remaining() / bytesPerIn / ch
        if (inFrames <= 0) {
            inp.position(inp.limit())
            return
        }
        val start = inp.position()
        if (failed) {
            // 1:1, keine Rate-Änderung im Fail-Pfad
            val out = replaceOutputBuffer(inFrames * ch * (if (outFloat) 4 else 2))
            passthrough(inp, out, inFrames)
            inp.position(inp.limit())
            out.flip()
            return
        }
        try {
            if (outRate == inRate) {
                val out = replaceOutputBuffer(inFrames * ch * (if (outFloat) 4 else 2))
                process(inp, out, inFrames)
                inp.position(inp.limit())
                out.flip()
            } else {
                processResampled(inp, inFrames)
            }
        } catch (t: Throwable) {
            failed = true
            inp.position(start)
            val out = replaceOutputBuffer(inFrames * ch * (if (outFloat) 4 else 2))
            out.clear()
            passthrough(inp, out, inFrames)
            inp.position(inp.limit())
            out.flip()
        }
    }

    /**
     * Liest [inFrames] bei inRate, resamplet linear auf outRate, EQ bei outRate, schreibt Output.
     * Erzwingt z. B. 96/192 kHz an den AudioTrack (Poweramp-ähnlich), auch wenn Caps nur 48 kHz melden.
     *
     * Kontinuierliche Phase über Buffergrenzen (auch negativer Rest erlaubt, solange lastIn gültig ist).
     * Bei Downsampling: einfacher One-Pole-Anti-Alias vor der Interpolation.
     * Spectrum-Tap wird wie im 1:1-Pfad aktualisiert.
     */
    private fun ensureResampleCapacity(frames: Int) {
        if (resampleRaw.size == ch && resampleCap >= frames) return
        val need = max(frames, 4096)
        resampleRaw = Array(ch) { DoubleArray(need) }
        resampleCap = need
    }

    private fun processResampled(inp: ByteBuffer, inFrames: Int) {
        if (dirty) { dirty = false; rebuild() }
        val c = cfg
        val dspOn = c.on && !bitPerfectStrict
        val pre = 10.0.pow((c.pre + autoCompDb) / 20.0)
        val rg = 10.0.pow(replayGainDb / 20.0)
        val rel = 1 - exp(-1.0 / (0.1 * fs))
        // Wiederverwendete Puffer – keine GC pro Callback
        ensureResampleCapacity(inFrames)
        val raw = resampleRaw
        val doAa = aaCoeff < 1.0 - 1e-9
        for (i in 0 until inFrames) {
            for (k in 0 until ch) {
                var s = readSample(inp) * rg
                if (doAa) {
                    aaState[k] += aaCoeff * (s - aaState[k])
                    s = aaState[k]
                }
                raw[k][i] = s
            }
        }
        // ratio = Eingangsfortschritt pro Ausgangsframe
        val ratio = inRate.toDouble() / outRate.toDouble()
        if (ratio <= 0.0 || !ratio.isFinite()) {
            // Defensiv: 1:1-Fallback
            val out = replaceOutputBuffer(inFrames * ch * (if (outFloat) 4 else 2))
            for (i in 0 until inFrames) {
                for (k in 0 until ch) writeSample(out, raw[k][i])
            }
            out.flip()
            inp.position(inp.limit())
            resamplePhase = 0.0
            return
        }
        // Maximal erwartbare Ausgangsframes + kleiner Puffer; tatsächliche Anzahl wird getrimmt
        val expected = ((inFrames - resamplePhase) / ratio).toInt() + 2
        val outCap = max(1, expected.coerceAtLeast(1))
        val out = replaceOutputBuffer(outCap * ch * (if (outFloat) 4 else 2))
        var phase = resamplePhase
        var produced = 0
        var monoAcc = 0.0
        while (true) {
            val idx = floor(phase).toInt()
            val frac = phase - idx
            // Brauchen zwei Stützstellen; wenn idx + 1 außerhalb des aktuellen Buffers liegt → Restphase speichern
            if (idx >= inFrames - 1) break
            if (idx < -1) {
                // Phase zu weit zurück (sollte nach korrektem Carry nicht vorkommen)
                phase += ratio
                continue
            }
            for (k in 0 until ch) {
                val s0 = if (idx >= 0) raw[k][idx] else lastIn[k]
                val s1 = if (idx + 1 >= 0) raw[k][idx + 1] else lastIn[k]
                var x = s0 + (s1 - s0) * frac
                if (c.on && !bitPerfectStrict) {
                    x *= pre
                    val chain = fl[k]
                    for (bi in chain.indices) if (active[bi]) x = chain[bi].run(x)
                    if (!x.isFinite()) x = 0.0
                }
                y[k] = x
            }
            if (c.on && c.reverbMix > 0f) {
                if (reverb == null || reverbFs != fs) {
                    reverb = Reverb(fs, ch == 2)
                    reverbFs = fs
                    reverbSizeApplied = -1f
                }
                if (reverbSizeApplied != c.reverbSize) {
                    reverb!!.setSize(c.reverbSize); reverbSizeApplied = c.reverbSize
                }
                val mix = c.reverbMix.toDouble().coerceIn(0.0, 1.0)
                if (ch == 2) {
                    val (wl, wr) = reverb!!.process(y[0], y[1])
                    y[0] += wl * mix; y[1] += wr * mix
                } else {
                    val w = reverb!!.process(y[0], y[0]).first
                    for (k in 0 until ch) y[k] += w * mix
                }
            }
            if (c.on && c.limiter) {
                var pk = 0.0
                for (k in 0 until ch) pk = max(pk, abs(y[k]))
                val tlim = if (pk > 0.98) 0.98 / pk else 1.0
                gain = if (tlim < gain) tlim else gain + (1 - gain) * rel
            } else gain = 1.0
            var mono = 0.0
            for (k in 0 until ch) {
                val outV = y[k] * gain
                writeSample(out, outV)
                mono += outV
            }
            monoAcc = mono / ch
            tap(monoAcc)
            phase += ratio
            produced++
            if (produced >= outCap) break
        }
        // Restphase relativ zum nächsten Buffer (kann negativ sein → Interpolation mit lastIn)
        resamplePhase = phase - inFrames
        for (k in 0 until ch) if (inFrames > 0) lastIn[k] = raw[k][inFrames - 1]
        val bytesPer = if (outFloat) 4 else 2
        out.limit(produced * ch * bytesPer)
        out.flip()
        inp.position(inp.limit())
    }

    private fun readSample(inp: ByteBuffer): Double =
        if (isFloat) inp.getFloat().toDouble() else inp.getShort() / 32768.0

    private fun writeSample(out: ByteBuffer, v: Double) {
        val c = if (v.isNaN()) 0.0 else v.coerceIn(-1.0, 1.0)
        if (outFloat) out.putFloat(c.toFloat()) else out.putShort((c * 32767.0).toInt().toShort())
    }

    private fun passthrough(inp: ByteBuffer, out: ByteBuffer, frames: Int) {
        for (i in 0 until frames * ch) writeSample(out, readSample(inp))
    }

    private fun process(inp: ByteBuffer, out: ByteBuffer, frames: Int) {
        if (dirty) { dirty = false; rebuild() }
        val c = cfg
        val dspOn = c.on && !bitPerfectStrict
        val pre = 10.0.pow((c.pre + autoCompDb) / 20.0)
        val rg = 10.0.pow(replayGainDb / 20.0)
        val rel = 1 - exp(-1.0 / (0.1 * fs))
        var bad = false
        for (i in 0 until frames) {
            var mono = 0.0
            for (k in 0 until ch) {
                var x = readSample(inp) * rg
                if (c.on && !bitPerfectStrict) {
                    x *= pre
                    val chain = fl[k]
                    for (bi in chain.indices) if (active[bi]) x = chain[bi].run(x)
                    if (!x.isFinite()) { x = 0.0; bad = true }
                }
                y[k] = x
                mono += x
            }
            if (c.on && c.reverbMix > 0f) {
                if (reverb == null || reverbFs != fs) {
                    reverb = Reverb(fs, ch == 2)
                    reverbFs = fs
                    reverbSizeApplied = -1f
                }
                if (reverbSizeApplied != c.reverbSize) { reverb!!.setSize(c.reverbSize); reverbSizeApplied = c.reverbSize }
                val mix = c.reverbMix.toDouble().coerceIn(0.0, 1.0)
                if (ch == 2) {
                    val (wl, wr) = reverb!!.process(y[0], y[1])
                    y[0] += wl * mix; y[1] += wr * mix
                } else {
                    val w = reverb!!.process(mono / ch, mono / ch).first
                    for (k in 0 until ch) y[k] += w * mix
                }
            }
            if (c.on && c.limiter) {
                // Spitzenpegel erst NACH dem Hall messen: der Limiter muss das komplette Ausgangssignal sehen,
                // sonst addiert der Hall seinen Anteil hinter dem Limiter und die Ausgabe kann clippen.
                var pk = 0.0
                for (k in 0 until ch) pk = max(pk, abs(y[k]))
                val t = if (pk > 0.98) 0.98 / pk else 1.0
                gain = if (t < gain) t else gain + (1 - gain) * rel
            } else gain = 1.0
            for (k in 0 until ch) writeSample(out, y[k] * gain)
            tap(mono / ch)
        }
        if (bad) {
            // Ein Filter ist numerisch aus dem Ruder gelaufen (NaN/Unendlich): zuruecksetzen
            fl.forEach { perChannel -> perChannel.forEach { it.reset() } }
            reverb = null
            gain = 1.0
        }
    }

    override fun onFlush() {
        fl = Array(0) { Array(0) { Bq() } }
        n = 0
        gain = 1.0
        dirty = true
        reverb = null
        resamplePhase = 0.0
        lastIn = DoubleArray(ch)
        aaState = DoubleArray(ch)
    }
    override fun onReset() { onFlush() }

    private fun tap(v: Double) {
        // Skip FFT when no visualizer/UI is listening – critical for screen-off stability
        if (!Spectrum.isNeeded()) {
            n = 0
            return
        }
        buf[n++] = v
        if (n < N) return
        n = 0
        for (i in 0 until N) { re[i] = buf[i] * win[i]; im[i] = 0.0 }
        fft()
        for (b in 0 until 32) {
            val lo = 40.0 * (400.0).pow(b / 32.0)
            val hi = 40.0 * (400.0).pow((b + 1) / 32.0)
            val i0 = (lo * N / fs).toInt().coerceIn(1, N / 2 - 1)
            val i1 = max(i0 + 1, (hi * N / fs).toInt()).coerceAtMost(N / 2)
            var m = 0.0
            for (i in i0 until i1) m = max(m, hypot(re[i], im[i]))
            val db = 20 * log10(m / (N / 4.0) + 1e-9)
            val nv = ((db + 70) / 70).coerceIn(0.0, 1.0).toFloat()
            sm[b] = max(nv, sm[b] * 0.85f)
        }
        Spectrum.bands = sm.copyOf()
    }

    private fun fft() {
        var j = 0
        for (i in 1 until N) {
            var bit = N shr 1
            while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val a = re[i]; re[i] = re[j]; re[j] = a
                val b = im[i]; im[i] = im[j]; im[j] = b
            }
        }
        var len = 2
        while (len <= N) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            val h = len / 2
            var i = 0
            while (i < N) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until h) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + h] * cr - im[i + k + h] * ci
                    val vi = re[i + k + h] * ci + im[i + k + h] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + h] = ur - vr; im[i + k + h] = ui - vi
                    val t = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = t
                }
                i += len
            }
            len = len shl 1
        }
    }
}

fun Dsp.toJson(): JSONObject = JSONObject()
    .put("on", on).put("pre", pre.toDouble()).put("bass", bass.toDouble()).put("treble", treble.toDouble())
    .put("bb", bassBoost).put("tb", trebleBoost).put("lim", limiter)
    .put("rvMix", reverbMix.toDouble()).put("rvSize", reverbSize.toDouble())
    .put("pl", JSONArray(listOf(pLowDb.toDouble(), pLowHz.toDouble(), pLowQ.toDouble())))
    .put("ph", JSONArray(listOf(pHighDb.toDouble(), pHighHz.toDouble(), pHighQ.toDouble())))
    .put("bands", JSONArray(bands.map { JSONArray(listOf(it.f.toDouble(), it.g.toDouble(), it.q.toDouble())) }))

fun dspFrom(o: JSONObject): Dsp {
    val a = o.getJSONArray("bands")
    return Dsp(
        on = o.getBoolean("on"),
        pre = o.getDouble("pre").toFloat(),
        bands = (0 until a.length()).map { i ->
            val b = a.getJSONArray(i)
            Band(b.getDouble(0).toFloat(), b.getDouble(1).toFloat(), b.getDouble(2).toFloat())
        },
        bass = o.getDouble("bass").toFloat(),
        treble = o.getDouble("treble").toFloat(),
        bassBoost = o.getBoolean("bb"),
        trebleBoost = o.getBoolean("tb"),
        limiter = o.getBoolean("lim"),
        // rückwärtskompatibel: alte gespeicherte Presets/DSP-Werte ohne Reverb-Felder laden weiterhin (Default 0/0.5)
        reverbMix = o.optDouble("rvMix", 0.0).toFloat(),
        reverbSize = o.optDouble("rvSize", 0.5).toFloat(),
        // rückwärtskompatibel: ältere Stände ohne PARAM-Block laden mit 0 dB / Poweramp-Standard-Freq/Q
        pLowDb = o.optJSONArray("pl")?.optDouble(0, 0.0)?.toFloat() ?: 0f,
        pLowHz = o.optJSONArray("pl")?.optDouble(1, Eq.PARAM_LOW_HZ.toDouble())?.toFloat() ?: Eq.PARAM_LOW_HZ,
        pLowQ = o.optJSONArray("pl")?.optDouble(2, Eq.PARAM_LOW_Q.toDouble())?.toFloat() ?: Eq.PARAM_LOW_Q,
        pHighDb = o.optJSONArray("ph")?.optDouble(0, 0.0)?.toFloat() ?: 0f,
        pHighHz = o.optJSONArray("ph")?.optDouble(1, Eq.PARAM_HIGH_HZ.toDouble())?.toFloat() ?: Eq.PARAM_HIGH_HZ,
        pHighQ = o.optJSONArray("ph")?.optDouble(2, Eq.PARAM_HIGH_Q.toDouble())?.toFloat() ?: Eq.PARAM_HIGH_Q
    )
}

// Speicher: Favoriten, Playlists, EQ-Presets, EQ-Einstellungen, Hi-Res
class Store(c: Context) {
    internal val appContext: Context = c.applicationContext
    private val p = c.getSharedPreferences("mp", 0)

    /** ReplayGain: 0 = aus, 1 = Titel, 2 = Album */
    var rgMode: Int
        get() = p.getInt("rgMode", 0)
        set(v) { p.edit().putInt("rgMode", v).apply() }
    /** Titel ohne ReplayGain-Tag: Lautheit aus der Audioanalyse nutzen */
    var rgFallback: Boolean
        get() = p.getBoolean("rgFallback", true)
        set(v) { p.edit().putBoolean("rgFallback", v).apply() }
    /**
     * Transparent-Modus: kein AutoComp, Limiter bleibt separat schaltbar.
     * ReplayGain bleibt unabhängig (rgMode). Ziel: weniger unnötige Pegelabsenkung.
     */
    var transparentPlayback: Boolean
        get() = p.getBoolean("transparentPlayback", false)
        set(v) { p.edit().putBoolean("transparentPlayback", v).apply() }
    /** AutoComp nur bei EQ-Boosts – aus im Transparent-Modus oder wenn Nutzer abschaltet. */
    var autoCompEnabled: Boolean
        get() = p.getBoolean("autoCompEnabled", true)
        set(v) { p.edit().putBoolean("autoCompEnabled", v).apply() }
    /** Sleep-Timer: Ausblenden in Sekunden (0 = aus) */
    var sleepFadeSec: Int
        get() = p.getInt("sleepFade", 10)
        set(v) { p.edit().putInt("sleepFade", v).apply() }
    fun favs(): Set<Long> = try { p.getStringSet("fav", emptySet())!!.map { it.toLong() }.toSet() } catch (e: Exception) { emptySet() }
    fun saveFavs(s: Set<Long>) { p.edit().putStringSet("fav", s.map { it.toString() }.toSet()).apply() }
    /** Stabile Favoriten-Schlüssel = Track-URI (SAF-sicherer als hashCode allein). */
    fun favUris(): Set<String> = try {
        p.getStringSet("fav_uri", emptySet()) ?: emptySet()
    } catch (e: Exception) { emptySet() }
    fun saveFavUris(s: Set<String>) {
        p.edit().putStringSet("fav_uri", s).apply()
    }
    fun isFavorite(track: Track): Boolean {
        if (track.uri in favUris()) return true
        return track.id in favs()
    }
    fun setFavorite(track: Track, liked: Boolean) {
        val uris = favUris().toMutableSet()
        val ids = favs().toMutableSet()
        if (liked) {
            uris += track.uri
            ids += track.id
        } else {
            uris -= track.uri
            ids -= track.id
        }
        saveFavUris(uris)
        saveFavs(ids)
    }
    fun pls(): Map<String, List<Long>> = try {
        val o = JSONObject(p.getString("pl", "{}")!!)
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k)
            (0 until a.length()).map { a.getLong(it) }
        }
    } catch (e: Exception) { emptyMap() }
    fun savePls(m: Map<String, List<Long>>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        p.edit().putString("pl", o.toString()).apply()
    }
    fun presets(): Map<String, Dsp> = try {
        val o = JSONObject(p.getString("pr", "{}")!!)
        o.keys().asSequence().associateWith { dspFrom(o.getJSONObject(it)) }
    } catch (e: Exception) { emptyMap() }
    fun savePresets(m: Map<String, Dsp>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v.toJson()) }
        p.edit().putString("pr", o.toString()).apply()
    }
    fun dsp(): Dsp = try { p.getString("dsp", null)?.let { dspFrom(JSONObject(it)) } ?: Dsp() } catch (e: Exception) { Dsp() }
    fun saveDsp(d: Dsp) { p.edit().putString("dsp", d.toJson().toString()).apply() }
    /** true = Hi-Res-Pfad (Float-Ausgabe der DSP), Poweramp-ähnlich „Hi-Res Output“. */
    var hires: Boolean
        get() = p.getBoolean("hires", true)
        set(v) { p.edit().putBoolean("hires", v).apply() }

    /**
     * Bevorzugte Sample-Rate in Hz. 0 = Auto (Quellrate / System).
     * Poweramp-ähnlich: 44100 / 48000 / 96000 / 192000 – wird an Geräte-Caps geklemmt.
     */
    var hiresSampleRate: Int
        get() = p.getInt("hires_sr", 0)
        set(v) { p.edit().putInt("hires_sr", v).apply() }

    /**
     * Bevorzugte Bit-Tiefe: 16 | 24 | 32 (32 = Float-Pfad).
     * Poweramp: 16 / 24 / Float32 – bei uns 32 steuert floatOutput.
     */
    var hiresBitDepth: Int
        get() = p.getInt("hires_bits", 32)
        set(v) { p.edit().putInt("hires_bits", v).apply() }

    /** OUTPUT_STANDARD | OUTPUT_HIRES | OUTPUT_AUTO */
    var hiresOutputMode: String
        get() = p.getString("hires_mode", "OUTPUT_HIRES") ?: "OUTPUT_HIRES"
        set(v) { p.edit().putString("hires_mode", v).apply() }
    fun rawFolders(): String = p.getString("folders", "[]")!!
    fun saveRawFolders(s: String) { p.edit().putString("folders", s).apply() }
    fun rawLibrary(): String = p.getString("library", "[]")!!
    fun saveRawLibrary(s: String) { p.edit().putString("library", s).apply() }
}
