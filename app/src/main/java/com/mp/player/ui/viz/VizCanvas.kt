package com.mp.player.ui.viz

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.mp.player.PlaybackState
import com.mp.player.Spectrum
import com.mp.player.ui.theme.spColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Live music visualization driven by [VizEngine] ← DSP [Spectrum].
 * Pauses ticking when not visible or when [active] is false.
 */
@Composable
fun VizCanvas(
    type: VizType,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    coverTint: Color? = null
) {
    val colors = spColors()
    val playing = PlaybackState.isPlaying
    val rev = VizPrefs.revision
    @Suppress("UNUSED_EXPRESSION") rev

    LaunchedEffect(active, playing, VizPrefs.sensitivity) {
        if (!active) return@LaunchedEffect
        Spectrum.acquire()
        try {
            while (true) {
                withFrameNanos {
                    VizEngine.tick(playing, sensitivity = VizPrefs.sensitivity)
                }
            }
        } finally {
            Spectrum.release()
        }
    }

    val primary = colors.primary
    val secondary = colors.secondary
    val tertiary = colors.tertiary
    val bg = colors.background

    // Particle state (persists across frames while composition alive)
    val particles = remember {
        Array(64) {
            Particle(
                x = Random.nextFloat(),
                y = Random.nextFloat(),
                vx = (Random.nextFloat() - 0.5f) * 0.002f,
                vy = (Random.nextFloat() - 0.5f) * 0.002f,
                life = Random.nextFloat()
            )
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val bands = VizEngine.snapshotBands()
        val energy = VizEngine.energy()
        val bass = VizEngine.bass()
        val frame = VizEngine.frame
        val intensity = VizPrefs.intensity
        val speed = VizPrefs.speed
        val colorMode = VizPrefs.colorMode
        val quality = VizPrefs.quality

        fun bandColor(i: Int, total: Int): Color {
            return when (colorMode) {
                1 -> Color.hsv((i * 360f / total + frame * 0.4f * speed) % 360f, 0.85f, 1f)
                2 -> primary
                else -> {
                    val t = i.toFloat() / (total - 1).coerceAtLeast(1)
                    lerpColor(primary, tertiary, t)
                }
            }
        }

        when (type) {
            VizType.SPECTRUM -> drawSpectrum(bands, intensity, ::bandColor, bg)
            VizType.WAVEFORM -> drawWaveform(bands, energy, intensity, speed, frame, primary, secondary)
            VizType.CIRCULAR -> drawCircular(bands, intensity, speed, frame, ::bandColor, primary)
            VizType.RADIAL -> drawRadial(bands, bass, energy, intensity, speed, frame, primary, secondary, tertiary)
            VizType.PARTICLES -> drawParticles(particles, bands, bass, energy, intensity, speed, quality, primary, secondary, tertiary)
            VizType.PLASMA -> drawPlasma(bands, energy, intensity, speed, frame, quality, primary, secondary, tertiary, bg)
            VizType.NEON -> drawNeon(bands, energy, intensity, speed, frame, primary, secondary, tertiary)
            VizType.TUNNEL -> drawTunnel(bands, bass, energy, intensity, speed, frame, primary, secondary)
            VizType.RETRO -> drawRetro(bands, energy, intensity, speed, frame, primary, secondary, tertiary)
            VizType.COVER_REACTIVE -> drawCoverReactive(bands, bass, energy, intensity, speed, frame, coverTint ?: primary, secondary)
        }
    }
}

private data class Particle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var life: Float
)

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val u = t.coerceIn(0f, 1f)
    return Color(
        a.red + (b.red - a.red) * u,
        a.green + (b.green - a.green) * u,
        a.blue + (b.blue - a.blue) * u,
        a.alpha + (b.alpha - a.alpha) * u
    )
}

private fun DrawScope.drawSpectrum(
    bands: FloatArray,
    intensity: Float,
    colorAt: (Int, Int) -> Color,
    bg: Color
) {
    val n = bands.size
    val gap = size.width * 0.01f
    val barW = (size.width - gap * (n + 1)) / n
    val maxH = size.height * 0.92f
    for (i in 0 until n) {
        val h = (bands[i] * intensity).coerceIn(0f, 1.2f) * maxH
        val x = gap + i * (barW + gap)
        val y = size.height - h
        val c = colorAt(i, n)
        drawRect(
            brush = Brush.verticalGradient(listOf(c.copy(alpha = 0.25f), c), startY = y, endY = size.height),
            topLeft = Offset(x, y),
            size = Size(barW, h)
        )
        // Peak cap
        drawRect(c, topLeft = Offset(x, y), size = Size(barW, 3f))
    }
}

private fun DrawScope.drawWaveform(
    bands: FloatArray,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    primary: Color,
    secondary: Color
) {
    val path = Path()
    val n = bands.size
    val midY = size.height * 0.5f
    val amp = size.height * 0.42f * intensity
    path.moveTo(0f, midY)
    for (i in 0 until n) {
        val x = i * size.width / (n - 1).coerceAtLeast(1)
        val phase = sin((frame * 0.05 * speed + i * 0.4).toFloat())
        val y = midY - bands[i] * amp * (0.7f + 0.3f * phase) * (0.5f + energy)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    for (i in n - 1 downTo 0) {
        val x = i * size.width / (n - 1).coerceAtLeast(1)
        val phase = sin((frame * 0.05 * speed + i * 0.4).toFloat())
        val y = midY + bands[i] * amp * 0.55f * (0.7f + 0.3f * phase)
        path.lineTo(x, y)
    }
    path.close()
    drawPath(path, brush = Brush.verticalGradient(listOf(primary.copy(alpha = 0.55f), secondary.copy(alpha = 0.2f))))
    // Center line
    val line = Path()
    line.moveTo(0f, midY)
    for (i in 0 until n) {
        val x = i * size.width / (n - 1).coerceAtLeast(1)
        val y = midY - bands[i] * amp * 0.85f
        if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
    }
    drawPath(line, primary, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
}

private fun DrawScope.drawCircular(
    bands: FloatArray,
    intensity: Float,
    speed: Float,
    frame: Long,
    colorAt: (Int, Int) -> Color,
    primary: Color
) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val baseR = min(size.width, size.height) * 0.22f
    val n = bands.size
    val rot = frame * 0.3f * speed
    for (i in 0 until n) {
        val a0 = Math.toRadians((i * 360.0 / n + rot).toDouble())
        val a1 = Math.toRadians(((i + 0.85) * 360.0 / n + rot).toDouble())
        val len = baseR + bands[i] * intensity * min(size.width, size.height) * 0.28f
        val x0 = cx + cos(a0).toFloat() * baseR
        val y0 = cy + sin(a0).toFloat() * baseR
        val x1 = cx + cos(a0).toFloat() * len
        val y1 = cy + sin(a0).toFloat() * len
        drawLine(colorAt(i, n), Offset(x0, y0), Offset(x1, y1), strokeWidth = 6f, cap = StrokeCap.Round)
    }
    drawCircle(primary.copy(alpha = 0.15f + VizEngine.bass() * 0.25f), radius = baseR * 0.85f, center = Offset(cx, cy))
}

private fun DrawScope.drawRadial(
    bands: FloatArray,
    bass: Float,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    primary: Color,
    secondary: Color,
    tertiary: Color
) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val maxR = min(size.width, size.height) * 0.48f
    val rings = 6
    for (r in 1..rings) {
        val pulse = 1f + bass * 0.12f * intensity * sin((frame * 0.04 * speed + r).toFloat())
        val rad = maxR * (r / rings.toFloat()) * pulse
        val c = when (r % 3) {
            0 -> primary
            1 -> secondary
            else -> tertiary
        }.copy(alpha = 0.15f + energy * 0.25f / r)
        drawCircle(c, radius = rad, center = Offset(cx, cy), style = Stroke(width = 2f + bands[r % bands.size] * 8f))
    }
    val spokes = 16
    for (i in 0 until spokes) {
        val a = i * 2f * Math.PI.toFloat() / spokes + frame * 0.01f * speed
        val len = maxR * (0.3f + bands[i % bands.size] * 0.7f * intensity)
        val ca = cos(a)
        val sa = sin(a)
        drawLine(
            primary.copy(alpha = 0.4f),
            Offset(cx, cy),
            Offset(cx + ca * len, cy + sa * len),
            strokeWidth = 2f
        )
    }
}

private fun DrawScope.drawParticles(
    particles: Array<Particle>,
    bands: FloatArray,
    bass: Float,
    energy: Float,
    intensity: Float,
    speed: Float,
    quality: Int,
    primary: Color,
    secondary: Color,
    tertiary: Color
) {
    val count = when (quality) {
        0 -> 24
        2 -> particles.size
        else -> 40
    }
    val boost = 1f + bass * 2.5f * intensity
    for (i in 0 until count) {
        val p = particles[i]
        p.vx += (Random.nextFloat() - 0.5f) * 0.0008f * boost * speed
        p.vy += (Random.nextFloat() - 0.5f) * 0.0008f * boost * speed - energy * 0.0003f
        p.x += p.vx * speed
        p.y += p.vy * speed
        p.life -= 0.004f
        if (p.x < 0f || p.x > 1f || p.y < 0f || p.y > 1f || p.life <= 0f) {
            p.x = 0.5f + (Random.nextFloat() - 0.5f) * 0.2f
            p.y = 0.5f + (Random.nextFloat() - 0.5f) * 0.2f
            p.vx = (Random.nextFloat() - 0.5f) * 0.004f * boost
            p.vy = (Random.nextFloat() - 0.5f) * 0.004f * boost
            p.life = 0.6f + Random.nextFloat() * 0.4f
        }
        val c = when (i % 3) {
            0 -> primary
            1 -> secondary
            else -> tertiary
        }
        val r = (3f + bands[i % bands.size] * 14f * intensity) * p.life
        drawCircle(c.copy(alpha = 0.35f + energy * 0.4f), radius = r, center = Offset(p.x * size.width, p.y * size.height))
    }
}

private fun DrawScope.drawPlasma(
    bands: FloatArray,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    quality: Int,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    bg: Color
) {
    val step = when (quality) {
        0 -> 28
        2 -> 12
        else -> 18
    }
    val t = frame * 0.02f * speed
    var y = 0f
    while (y < size.height) {
        var x = 0f
        while (x < size.width) {
            val nx = x / size.width
            val ny = y / size.height
            val v = (
                sin(nx * 6 + t) +
                    sin(ny * 5 - t * 0.7f) +
                    sin((nx + ny) * 4 + t * 0.5f) +
                    bands[((nx * bands.size).toInt()).coerceIn(0, bands.lastIndex)] * 2f * intensity
                ) * 0.25f + 0.5f
            val c = when {
                v < 0.33f -> lerpColor(bg, primary, v * 3f)
                v < 0.66f -> lerpColor(primary, secondary, (v - 0.33f) * 3f)
                else -> lerpColor(secondary, tertiary, (v - 0.66f) * 3f)
            }.copy(alpha = 0.35f + energy * 0.25f)
            drawRect(c, topLeft = Offset(x, y), size = Size(step.toFloat() + 1f, step.toFloat() + 1f))
            x += step
        }
        y += step
    }
}

private fun DrawScope.drawNeon(
    bands: FloatArray,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    primary: Color,
    secondary: Color,
    tertiary: Color
) {
    val layers = 3
    for (layer in 0 until layers) {
        val path = Path()
        val n = bands.size
        val yBase = size.height * (0.25f + layer * 0.25f)
        val amp = size.height * 0.12f * intensity * (1f + layer * 0.15f)
        for (i in 0 until n) {
            val x = i * size.width / (n - 1).coerceAtLeast(1)
            val y = yBase + sin((i * 0.5f + frame * 0.04f * speed + layer).toFloat()) * amp * bands[i]
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val c = when (layer) {
            0 -> primary
            1 -> secondary
            else -> tertiary
        }
        drawPath(path, c.copy(alpha = 0.25f + energy * 0.3f), style = Stroke(width = 8f, cap = StrokeCap.Round))
        drawPath(path, c, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawTunnel(
    bands: FloatArray,
    bass: Float,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    primary: Color,
    secondary: Color
) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val rings = 14
    val t = frame * 0.03f * speed
    for (i in 0 until rings) {
        val z = ((i + t) % rings) / rings
        val scale = 0.05f + z * 0.95f
        val alpha = (1f - z) * (0.2f + energy * 0.5f)
        val wobble = 1f + bands[i % bands.size] * 0.15f * intensity + bass * 0.08f
        val w = size.width * scale * wobble
        val h = size.height * scale * wobble
        drawRect(
            color = lerpColor(primary, secondary, z).copy(alpha = alpha),
            topLeft = Offset(cx - w / 2f, cy - h / 2f),
            size = Size(w, h),
            style = Stroke(width = 2f + (1f - z) * 4f)
        )
    }
}

private fun DrawScope.drawRetro(
    bands: FloatArray,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    primary: Color,
    secondary: Color,
    tertiary: Color
) {
    // Grid
    val grid = 24
    for (i in 0..grid) {
        val x = i * size.width / grid
        drawLine(primary.copy(alpha = 0.08f), Offset(x, 0f), Offset(x, size.height), 1f)
        val y = i * size.height / grid
        drawLine(primary.copy(alpha = 0.08f), Offset(0f, y), Offset(size.width, y), 1f)
    }
    // Floating shapes
    val shapes = 8
    for (i in 0 until shapes) {
        val a = frame * 0.02f * speed + i * 0.8f
        val cx = size.width * (0.5f + 0.35f * cos(a + i.toFloat()))
        val cy = size.height * (0.5f + 0.3f * sin(a * 0.7f + i * 0.5f))
        val r = (20f + bands[i % bands.size] * 60f * intensity) * (0.7f + energy * 0.5f)
        val c = when (i % 3) {
            0 -> primary
            1 -> secondary
            else -> tertiary
        }.copy(alpha = 0.35f)
        if (i % 2 == 0) {
            drawCircle(c, r, Offset(cx, cy), style = Stroke(3f))
        } else {
            rotate(degrees = a * 40f, pivot = Offset(cx, cy)) {
                drawRect(c, topLeft = Offset(cx - r, cy - r), size = Size(r * 2, r * 2), style = Stroke(3f))
            }
        }
    }
    // Bottom spectrum strip
    val n = bands.size
    val stripH = size.height * 0.18f
    for (i in 0 until n) {
        val w = size.width / n
        val h = bands[i] * stripH * intensity
        drawRect(
            lerpColor(secondary, tertiary, i / n.toFloat()).copy(alpha = 0.7f),
            topLeft = Offset(i * w, size.height - h),
            size = Size(w - 2f, h)
        )
    }
}

private fun DrawScope.drawCoverReactive(
    bands: FloatArray,
    bass: Float,
    energy: Float,
    intensity: Float,
    speed: Float,
    frame: Long,
    tint: Color,
    secondary: Color
) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val base = min(size.width, size.height) * 0.28f
    val pulse = base * (1f + bass * 0.2f * intensity)
    // Outer reactive rings
    for (i in 1..5) {
        val r = pulse * (1f + i * 0.22f) + bands[i * 3 % bands.size] * 40f * intensity
        drawCircle(
            tint.copy(alpha = 0.12f + energy * 0.1f / i),
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = 3f)
        )
    }
    drawCircle(tint.copy(alpha = 0.2f + energy * 0.25f), radius = pulse, center = Offset(cx, cy))
    drawCircle(secondary.copy(alpha = 0.35f), radius = pulse * 0.55f, center = Offset(cx, cy))
    // Orbiting dots
    val dots = 12
    for (i in 0 until dots) {
        val a = frame * 0.02f * speed + i * (2f * Math.PI.toFloat() / dots)
        val dist = pulse * 1.35f + bands[i % bands.size] * 30f
        val ca = cos(a)
        val sa = sin(a)
        drawCircle(
            tint,
            radius = 4f + bands[i % bands.size] * 8f,
            center = Offset(cx + ca * dist, cy + sa * dist)
        )
    }
}
