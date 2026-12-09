package com.mp.player.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController

@Composable
fun ThemeSettingsScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    val rev = SpThemePrefs.revision
    @Suppress("UNUSED_EXPRESSION") rev

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
            }
            Text("Design & Theme", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground)
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Modus", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpThemeMode.entries.forEach { m ->
                    FilterChip(
                        selected = SpThemePrefs.mode == m,
                        onClick = { SpThemePrefs.setMode(context, m) },
                        label = {
                            Text(
                                when (m) {
                                    SpThemeMode.DARK -> "Dark"
                                    SpThemeMode.LIGHT -> "Light"
                                    SpThemeMode.AMOLED -> "AMOLED"
                                    SpThemeMode.DYNAMIC -> "Dynamic"
                                }
                            )
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Dynamic nutzt Farben des aktuellen Covers (wenn verfügbar).",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(20.dp))
            Text("Akzent", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpAccent.entries.filter { it != SpAccent.CUSTOM }.forEach { a ->
                    val (p, s, t) = accentColors(a)
                    val selected = SpThemePrefs.accent == a
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) colors.primary else colors.outline,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { SpThemePrefs.setAccent(context, a) }
                            .padding(10.dp)
                    ) {
                        Row {
                            Box(Modifier.size(18.dp).clip(CircleShape).background(p))
                            Box(Modifier.size(18.dp).clip(CircleShape).background(s))
                            Box(Modifier.size(18.dp).clip(CircleShape).background(t))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when (a) {
                                SpAccent.AURORA -> "Aurora"
                                SpAccent.EMBER -> "Ember"
                                SpAccent.FOREST -> "Forest"
                                SpAccent.OCEAN -> "Ocean"
                                SpAccent.CUSTOM -> "Custom"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurface
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("Player-Layout", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("immersive" to "Immersive", "classic" to "Classic", "minimal" to "Minimal", "modern" to "Modern").forEach { (id, label) ->
                    FilterChip(
                        selected = SpThemePrefs.playerLayout == id,
                        onClick = { SpThemePrefs.setPlayerLayout(context, id) },
                        label = { Text(label) }
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Animationen reduzieren", color = colors.onSurface)
                    Text("Weniger Bewegung, sparsamere Visuals", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)
                }
                Switch(
                    checked = SpThemePrefs.reduceMotion,
                    onCheckedChange = { SpThemePrefs.setReduceMotion(context, it) }
                )
            }

            Spacer(Modifier.height(24.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.playerGradient())
                    .border(1.dp, colors.outline, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("Aurora Pulse · Vorschau", color = colors.onBackground, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
