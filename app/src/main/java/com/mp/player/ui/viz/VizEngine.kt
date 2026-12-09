package com.mp.player.ui.viz

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mp.player.Spectrum
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Shared audio-reactive state for all visualizers.
 * Reads [Spectrum.bands] from the DSP path (real FFT of the played signal).
 * No second audio pipeline – zero impact on playback stability.
 */
object VizEngine {

    const val BANDS = 32

    /** Smoothed spectrum 0..1 (copy, safe for UI thread). */
    @Volatile private var smooth = FloatArray(BANDS)
    @Volatile private var energy = 0f
    @Volatile private var bass = 0f
    @Volatile private var mid = 0f
    @Volatile private var treble = 0f
    @Volatile private var peak = 0f

    /** Frame counter for animations. */
    var frame by mutableStateOf(0L)
        private set

    fun snapshotBands(): FloatArray = smooth.copyOf()
    fun energy(): Float = energy
    fun bass(): Float = bass
    fun mid(): Float = mid
    fun treble(): Float = treble
    fun peak(): Float = peak

    /**
     * Call from visualizer composition at ~60fps while visible.
     * Pulls Spectrum.bands and applies exponential smoothing.
     */
    fun tick(playing: Boolean, sensitivity: Float = 1f, attack: Float = 0.45f, release: Float = 0.12f) {
        if (!playing) {
            // Decay toward silence when paused
            for (i in 0 until BANDS) smooth[i] *= 0.92f
            energy *= 0.9f
            bass *= 0.9f
            mid *= 0.9f
            treble *= 0.9f
            peak *= 0.9f
            frame++
            return
        }
        val raw = Spectrum.bands
        val n = min(BANDS, raw.size)
        var e = 0f
        var b = 0f
        var m = 0f
        var t = 0f
        var pk = 0f
        for (i in 0 until n) {
            val v = (raw[i] * sensitivity).coerceIn(0f, 1.5f)
            val prev = smooth[i]
            val next = if (v > prev) prev + (v - prev) * attack else prev + (v - prev) * release
            smooth[i] = next.coerceIn(0f, 1.2f)
            e += smooth[i] * smooth[i]
            when {
                i < 6 -> b += smooth[i]
                i < 18 -> m += smooth[i]
                else -> t += smooth[i]
            }
            if (smooth[i] > pk) pk = smooth[i]
        }
        energy = sqrt(e / n.coerceAtLeast(1)).coerceIn(0f, 1.2f)
        bass = (b / 6f).coerceIn(0f, 1.2f)
        mid = (m / 12f).coerceIn(0f, 1.2f)
        treble = (t / max(1, n - 18)).coerceIn(0f, 1.2f)
        peak = pk
        frame++
    }
}

enum class VizType(
    val id: String,
    val title: String,
    val subtitle: String
) {
    SPECTRUM("spectrum", "Spectrum", "Klassische Frequenzbalken"),
    WAVEFORM("waveform", "Waveform", "Animierte Audiowelle"),
    CIRCULAR("circular", "Circular", "Kreisförmiger Equalizer"),
    RADIAL("radial", "Radial", "Geometrische Pulse"),
    PARTICLES("particles", "Particles", "Bass-reaktive Partikel"),
    PLASMA("plasma", "Plasma", "Organische Fluid-Felder"),
    NEON("neon", "Neon", "Leuchtende Linien"),
    TUNNEL("tunnel", "Tunnel", "Tiefen-Tunnel"),
    RETRO("retro", "Retro", "Klassischer Media-Player-Stil"),
    COVER_REACTIVE("cover", "Cover Pulse", "Cover als Zentrum")
}

object VizPrefs {
    private const val P = "sp_viz"
    private const val KEY_TYPE = "type"
    private const val KEY_SPEED = "speed"
    private const val KEY_INTENSITY = "intensity"
    private const val KEY_SENSITIVITY = "sensitivity"
    private const val KEY_QUALITY = "quality"
    private const val KEY_COLOR_MODE = "color_mode"
    private const val KEY_AUTO_CYCLE = "auto_cycle"

    var type: VizType = VizType.SPECTRUM
        private set
    var speed: Float = 1f
        private set
    var intensity: Float = 1f
        private set
    var sensitivity: Float = 1f
        private set
    /** 0=low 1=med 2=high */
    var quality: Int = 1
        private set
    /** 0=theme 1=rainbow 2=mono */
    var colorMode: Int = 0
        private set
    var autoCycle: Boolean = false
        private set

    var revision by mutableStateOf(0)
        private set

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        type = VizType.entries.find { it.id == p.getString(KEY_TYPE, VizType.SPECTRUM.id) } ?: VizType.SPECTRUM
        speed = p.getFloat(KEY_SPEED, 1f)
        intensity = p.getFloat(KEY_INTENSITY, 1f)
        sensitivity = p.getFloat(KEY_SENSITIVITY, 1f)
        quality = p.getInt(KEY_QUALITY, 1)
        colorMode = p.getInt(KEY_COLOR_MODE, 0)
        autoCycle = p.getBoolean(KEY_AUTO_CYCLE, false)
        revision++
    }

    fun setType(ctx: Context, t: VizType) {
        type = t
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString(KEY_TYPE, t.id).apply()
        revision++
    }

    fun setSpeed(ctx: Context, v: Float) {
        speed = v.coerceIn(0.25f, 2.5f)
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putFloat(KEY_SPEED, speed).apply()
        revision++
    }

    fun setIntensity(ctx: Context, v: Float) {
        intensity = v.coerceIn(0.2f, 2f)
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putFloat(KEY_INTENSITY, intensity).apply()
        revision++
    }

    fun setSensitivity(ctx: Context, v: Float) {
        sensitivity = v.coerceIn(0.3f, 2.5f)
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putFloat(KEY_SENSITIVITY, sensitivity).apply()
        revision++
    }

    fun setQuality(ctx: Context, q: Int) {
        quality = q.coerceIn(0, 2)
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putInt(KEY_QUALITY, quality).apply()
        revision++
    }

    fun setColorMode(ctx: Context, m: Int) {
        colorMode = m.coerceIn(0, 2)
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putInt(KEY_COLOR_MODE, colorMode).apply()
        revision++
    }

    fun setAutoCycle(ctx: Context, v: Boolean) {
        autoCycle = v
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CYCLE, v).apply()
        revision++
    }

    fun cycleNext(ctx: Context) {
        val all = VizType.entries
        val i = (all.indexOf(type) + 1) % all.size
        setType(ctx, all[i])
    }
}
