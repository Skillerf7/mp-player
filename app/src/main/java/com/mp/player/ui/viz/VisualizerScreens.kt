package com.mp.player.ui.viz

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mp.player.PlaybackState
import com.mp.player.PlayerBridge
import com.mp.player.ui.theme.spColors
import kotlinx.coroutines.delay

@Composable
fun VisualizerGalleryScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    val rev = VizPrefs.revision
    @Suppress("UNUSED_EXPRESSION") rev
    val selected = VizPrefs.type

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
            }
            Text("Visualizations", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.navigate("visualizer/fullscreen") }) {
                Icon(Icons.Filled.Fullscreen, "Vollbild", tint = colors.primary)
            }
        }

        // Live preview of selected type
        Box(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surface)
                .border(1.dp, colors.outline, RoundedCornerShape(20.dp))
        ) {
            VizCanvas(type = selected, active = true, modifier = Modifier.fillMaxSize())
        }

        Spacer(Modifier.height(12.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(VizType.entries.toList()) { t ->
                val active = t == selected
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) colors.surfaceHigh else colors.surface)
                        .border(
                            width = if (active) 2.dp else 1.dp,
                            color = if (active) colors.primary else colors.outline,
                            shape = RoundedCornerShape(16.dp)
                        )
                        .clickable { VizPrefs.setType(context, t) }
                        .padding(10.dp)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.6f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.background)
                    ) {
                        // Lightweight preview: only selected type runs full engine; others show static hint
                        if (active) {
                            VizCanvas(type = t, active = true, modifier = Modifier.fillMaxSize())
                        } else {
                            // Cheap static placeholder bars
                            VizCanvas(type = t, active = false, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Text(t.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Settings strip
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Einstellungen", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            SettingSlider("Empfindlichkeit", VizPrefs.sensitivity, 0.3f..2.5f) { VizPrefs.setSensitivity(context, it) }
            SettingSlider("Intensität", VizPrefs.intensity, 0.2f..2f) { VizPrefs.setIntensity(context, it) }
            SettingSlider("Geschwindigkeit", VizPrefs.speed, 0.25f..2.5f) { VizPrefs.setSpeed(context, it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Farbmodus", color = colors.onSurfaceMuted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                listOf("Theme", "Rainbow", "Mono").forEachIndexed { i, label ->
                    FilterChip(
                        selected = VizPrefs.colorMode == i,
                        onClick = { VizPrefs.setColorMode(context, i) },
                        label = { Text(label) },
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Qualität", color = colors.onSurfaceMuted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                listOf("Niedrig", "Mittel", "Hoch").forEachIndexed { i, label ->
                    FilterChip(
                        selected = VizPrefs.quality == i,
                        onClick = { VizPrefs.setQuality(context, i) },
                        label = { Text(label) },
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Auto-Wechsel", color = colors.onSurface, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(
                    checked = VizPrefs.autoCycle,
                    onCheckedChange = { VizPrefs.setAutoCycle(context, it) }
                )
            }
        }
    }
}

@Composable
private fun SettingSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    val colors = spColors()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = colors.onSurfaceMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.35f))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(0.65f))
    }
}

@Composable
fun FullscreenVisualizerScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    var controlsVisible by remember { mutableStateOf(true) }
    val controller = PlayerBridge.controller
    val isPlaying = PlaybackState.isPlaying
    val title = PlaybackState.title
    val artist = PlaybackState.artist
    val rev = VizPrefs.revision
    @Suppress("UNUSED_EXPRESSION") rev

    // Auto-hide controls
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            delay(3500)
            controlsVisible = false
        }
    }

    // Auto-cycle visualizations
    LaunchedEffect(VizPrefs.autoCycle) {
        if (!VizPrefs.autoCycle) return@LaunchedEffect
        while (true) {
            delay(20_000)
            if (VizPrefs.autoCycle) VizPrefs.cycleNext(context)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .clickable { controlsVisible = !controlsVisible }
    ) {
        VizCanvas(type = VizPrefs.type, active = true, modifier = Modifier.fillMaxSize())

        if (controlsVisible) {
            // Top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.background.copy(alpha = 0.85f), colors.background.copy(alpha = 0f))
                        )
                    )
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { nav.popBackStack() }) {
                    Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
                }
                Column(Modifier.weight(1f)) {
                    Text(title.ifBlank { "—" }, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(artist, color = colors.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { VizPrefs.cycleNext(context) }) {
                    Text(VizPrefs.type.title, color = colors.primary)
                }
            }

            // Bottom transport
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.background.copy(alpha = 0f), colors.background.copy(alpha = 0.9f))
                        )
                    )
                    .padding(24.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { controller?.seekToPrevious() }) {
                    Icon(Icons.Filled.SkipPrevious, "Zurück", tint = colors.onBackground, modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (isPlaying) "Pause" else "Play",
                        tint = colors.primary,
                        modifier = Modifier.size(52.dp)
                    )
                }
                IconButton(onClick = { controller?.seekToNext() }) {
                    Icon(Icons.Filled.SkipNext, "Weiter", tint = colors.onBackground, modifier = Modifier.size(36.dp))
                }
            }
        }
    }
}
