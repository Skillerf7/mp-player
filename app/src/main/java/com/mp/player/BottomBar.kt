package com.mp.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mp.player.ui.theme.spColors
import kotlinx.coroutines.delay

@Composable
fun BottomNavBar(
    currentRoute: String? = null,
    onCategories: () -> Unit,
    onVisualizer: () -> Unit,
    onSearch: () -> Unit,
    onMenu: () -> Unit
) {
    val colors = spColors()
    NavigationBar(
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        tonalElevation = 0.dp
    ) {
        val itemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.primary,
            selectedTextColor = colors.primary,
            indicatorColor = colors.primary.copy(alpha = 0.15f),
            unselectedIconColor = colors.onSurfaceMuted,
            unselectedTextColor = colors.onSurfaceMuted
        )
        NavigationBarItem(
            selected = currentRoute == Routes.LIBRARY_HOME || currentRoute?.startsWith("category") == true,
            onClick = onCategories,
            icon = { Icon(Icons.Filled.GridView, null) },
            label = { Text("Bibliothek") },
            colors = itemColors
        )
        NavigationBarItem(
            selected = currentRoute == "visualizer" || currentRoute?.startsWith("visualizer") == true,
            onClick = onVisualizer,
            icon = { Icon(Icons.Filled.GraphicEq, null) },
            label = { Text("Visuals") },
            colors = itemColors
        )
        NavigationBarItem(
            selected = currentRoute == Routes.SEARCH,
            onClick = onSearch,
            icon = { Icon(Icons.Filled.Search, null) },
            label = { Text("Suche") },
            colors = itemColors
        )
        NavigationBarItem(
            selected = currentRoute == Routes.SETTINGS || currentRoute?.startsWith("settings") == true,
            onClick = onMenu,
            icon = { Icon(Icons.Filled.Menu, null) },
            label = { Text("Menü") },
            colors = itemColors
        )
    }
}

/**
 * Globaler Mini-Player – Aurora-Stil mit Cover, Fortschritt und Transport.
 */
@Composable
fun MiniPlayerBar(onOpen: () -> Unit) {
    val mediaId = PlaybackState.mediaId
    if (PlaybackState.itemCount == 0 || mediaId == null) return

    val controller = PlayerBridge.controller
    val isPlaying = PlaybackState.isPlaying
    val cover = rememberCover(mediaId, 96)
    val colors = spColors()

    var progress by remember { mutableStateOf(0f) }
    LaunchedEffect(mediaId, isPlaying, PlaybackState.durationMs) {
        while (true) {
            val d = PlaybackState.durationMs
            progress = if (d > 0) (PlaybackState.positionMs().toFloat() / d).coerceIn(0f, 1f) else 0f
            if (!isPlaying) break
            delay(500)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(colors.surfaceHigh.copy(alpha = 0.95f), colors.surface)
                )
            )
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(colors.outline.copy(alpha = 0.4f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(2.dp)
                    .background(colors.primary)
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onOpen() }
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceHigh),
                contentAlignment = Alignment.Center
            ) {
                if (cover != null) Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Filled.MusicNote, null, tint = colors.onSurfaceMuted)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    PlaybackState.title.ifBlank { "Unbekannter Titel" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface
                )
                Text(
                    PlaybackState.artist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted
                )
            }
            IconButton(onClick = { controller?.seekToPrevious() }, enabled = controller != null) {
                Icon(Icons.Filled.SkipPrevious, "Zurück", tint = colors.onSurface)
            }
            IconButton(
                onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                enabled = controller != null
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (isPlaying) "Pause" else "Wiedergabe",
                    tint = colors.primary
                )
            }
            IconButton(onClick = { controller?.seekToNext() }, enabled = controller != null) {
                Icon(Icons.Filled.SkipNext, "Weiter", tint = colors.onSurface)
            }
        }
    }
}
