package com.mp.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mp.player.ui.theme.spColors

@Composable
fun OutputProfilesScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    var profiles by remember { mutableStateOf(OutputProfileStore.all(context)) }
    var selectedKey by remember { mutableStateOf(OutputProfileStore.activeKey(context)) }
    val selected = profiles.firstOrNull { it.key == selectedKey } ?: profiles.first()

    fun persist(p: OutputProfile) {
        OutputProfileStore.update(context, p)
        profiles = OutputProfileStore.all(context)
        HiRes.applyToEngine(context, Store(context))
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
            }
            Text("Output-Profile", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground)
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                "Pro Ausgangskategorie eigene Einstellungen (Poweramp-Prinzip). " +
                    "Beim Gerätewechsel wird das passende Profil aktiv. " +
                    "Keine erfundenen Caps – unbekannte Raten werden an Geräte-Meldungen geklemmt.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )
            Spacer(Modifier.height(12.dp))
            Row {
                profiles.forEach { p ->
                    FilterChip(
                        selected = p.key == selectedKey,
                        onClick = {
                            selectedKey = p.key
                            OutputProfileStore.setActiveKey(context, p.key)
                        },
                        label = { Text(p.label) },
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(selected.label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text("Kategorie: ${selected.category.name}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)

            Spacer(Modifier.height(12.dp))
            Text("Sample-Rate-Ziel", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Row {
                listOf(0 to "Auto", 44100 to "44.1", 48000 to "48", 96000 to "96", 192000 to "192").forEach { (hz, label) ->
                    FilterChip(
                        selected = selected.sampleRateHz == hz,
                        onClick = { persist(selected.copy(sampleRateHz = hz)) },
                        label = { Text(label) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Follow Track Sample Rate", modifier = Modifier.weight(1f), color = colors.onSurface)
                Switch(
                    checked = selected.followTrackRate,
                    onCheckedChange = { persist(selected.copy(followTrackRate = it)) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Base-Rate Sync (Familie)", modifier = Modifier.weight(1f), color = colors.onSurface)
                Switch(
                    checked = selected.baseRateSync,
                    onCheckedChange = { persist(selected.copy(baseRateSync = it)) }
                )
            }

            Spacer(Modifier.height(8.dp))
            Text("Bit-Perfect", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Row {
                OutputProfile.BitPerfectMode.entries.forEach { m ->
                    FilterChip(
                        selected = selected.bitPerfectMode == m,
                        onClick = { persist(selected.copy(bitPerfectMode = m)) },
                        label = {
                            Text(
                                when (m) {
                                    OutputProfile.BitPerfectMode.OFF -> "Off"
                                    OutputProfile.BitPerfectMode.HIGH_PRECISION -> "High Prec"
                                    OutputProfile.BitPerfectMode.FOLLOW_TRACK -> "Follow"
                                    OutputProfile.BitPerfectMode.STRICT -> "Strict"
                                }
                            )
                        },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
            Text(
                "Strict: EQ/Reverb/Limiter aus. Follow: Track-Rate anstreben. " +
                    "Kein USB-Exclusive und kein Fake-24-Bit-DAC – Media3 AudioTrack-Pfad.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(8.dp))
            Text("Buffer", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Row {
                OutputProfile.BufferBias.entries.forEach { b ->
                    FilterChip(
                        selected = selected.bufferBias == b,
                        onClick = { persist(selected.copy(bufferBias = b)) },
                        label = { Text(b.name) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
            Text(
                "STABLE empfohlen für Screen-off / Bluetooth (weniger Underruns, etwas mehr Latenz).",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("DVC (Direct Volume)", color = colors.onSurface)
                    Text(
                        "Nur speichern – aktiver Hardware-DVC erfordert herstellerspezifische APIs und ist hier nicht vorgetäuscht.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted
                    )
                }
                Switch(
                    checked = selected.dvcEnabled,
                    onCheckedChange = { persist(selected.copy(dvcEnabled = it)) }
                )
            }
        }
    }
}
