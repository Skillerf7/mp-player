package com.mp.player.audio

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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay

@Composable
fun HiResOutputScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    var profiles by remember { mutableStateOf(ProfileStore.all(context)) }
    var selectedKey by remember {
        mutableStateOf(ProfileStore.resolveFor(context, DeviceDetector.activeOutput(context)).key)
    }
    var session by remember { mutableStateOf(OutputEngine.currentSession()) }
    var tick by remember { mutableStateOf(0) }
    var drivers by remember { mutableStateOf(DriverRegistry.availableDrivers(context)) }
    var devices by remember { mutableStateOf(DeviceDetector.listOutputs(context)) }

    val selected = profiles.firstOrNull { it.key == selectedKey } ?: profiles.first()

    fun persist(p: DeviceProfile) {
        ProfileStore.upsert(context, p)
        profiles = ProfileStore.all(context)
        selectedKey = p.key
        OutputEngine.clearFallbackLock()
        session = OutputEngine.apply(context, OutputEngine.trackSampleRateHz, reconfigure = true)
    }

    LaunchedEffect(Unit) {
        while (true) {
            session = OutputEngine.currentSession()
            devices = DeviceDetector.listOutputs(context)
            tick++
            delay(1500)
        }
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
            }
            Text("Hi-Res Output", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground)
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                "Professionelle Ausgabe-Steuerung. Angeforderte und tatsächliche Parameter werden getrennt " +
                    "angezeigt. Nicht verfügbare Treiber sind deaktiviert und begründet.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(12.dp))
            val truth = remember(tick) { HiResTruth.snapshot(context) }
            H("Hi-Res Status")
            KV("Zustand", truth.phase.label)
            truth.rows.forEach { (k, v) -> KV(k, v) }
            Spacer(Modifier.height(12.dp))
            H("Aktive Session (Plan)")
            KV("Gerät", session.activeDevice?.productName ?: "—")
            KV("Kategorie", session.activeDevice?.category?.name ?: "—")
            KV("Treiber", session.activeDriver.name)
            KV("Exclusive", if (session.exclusiveAchieved) "ja" else "nein (Mixer-Pfad)")
            KV("DSP-Zielrate (Plan)", "${session.actualDspTargetRateHz} Hz")
            KV("Sink-Format (Plan)", session.actualSinkEncodingLabel)
            KV("Float-Sink (Plan)", if (session.floatSinkEnabled) "an" else "aus")
            KV("Bit-Perfect STRICT", if (session.bitPerfectStrictActive) "aktiv (DSP-Effekte aus)" else "aus")
            KV("BT-Codec", session.bluetoothCodecHint ?: "—")
            Text("Notes: ${session.notes.joinToString()}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)

            Spacer(Modifier.height(16.dp))
            H("Geräte- / Kategorie-Profil")
            Row {
                profiles.forEach { p ->
                    FilterChip(
                        selected = p.key == selectedKey,
                        onClick = { selectedKey = p.key },
                        label = { Text(p.label) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            H("Treiber (Auswahl)")
            drivers.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    FilterChip(
                        selected = selected.preferredDriver == d.kind && d.available,
                        enabled = d.available,
                        onClick = { if (d.available) persist(selected.copy(preferredDriver = d.kind)) },
                        label = { Text(d.kind.name) }
                    )
                    Text(
                        if (d.available) d.note else (d.reasonIfUnavailable ?: "n/a"),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            H("Sample Rate")
            Row {
                listOf(0 to "Auto", 44100 to "44.1", 48000 to "48", 96000 to "96", 192000 to "192").forEach { (hz, lab) ->
                    FilterChip(
                        selected = selected.sampleRateHz == hz,
                        onClick = { persist(selected.copy(sampleRateHz = hz)) },
                        label = { Text(lab) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
            Text(
                "Weitere Raten (88.2–768 kHz) nur wenn das Gerät sie in Caps meldet – siehe Session/Devices.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Toggle("Follow Track Sample Rate", selected.followTrackRate) {
                persist(selected.copy(followTrackRate = it))
            }
            Toggle("Base-Rate Sync (44.1/48-Familie)", selected.baseRateSync) {
                persist(selected.copy(baseRateSync = it))
            }

            Spacer(Modifier.height(8.dp))
            H("Sample-Format (Anforderung)")
            Row {
                PcmSampleFormat.entries.forEach { f ->
                    FilterChip(
                        selected = selected.format == f,
                        onClick = { persist(selected.copy(format = f)) },
                        label = { Text(f.name.removePrefix("PCM_")) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
            Text(
                "Anforderung ≠ Ist. Float/24-Bit nur wenn Probe + Gerät OK; sonst automatischer 16-Bit-Fallback.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(8.dp))
            H("Bit-Perfect")
            Row {
                BitPerfectMode.entries.forEach { m ->
                    FilterChip(
                        selected = selected.bitPerfect == m,
                        onClick = { persist(selected.copy(bitPerfect = m)) },
                        label = { Text(m.name) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
            Text(
                "STRICT: EQ/Reverb/Limiter/ReplayGain-Wirkung aus. " +
                    "Anzeige „STRICT aktiv“ nur wenn Engine.proc.bitPerfectStrict wirklich gesetzt ist.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(8.dp))
            H("Buffer")
            Row {
                BufferPreset.entries.forEach { b ->
                    FilterChip(
                        selected = selected.buffer == b,
                        onClick = { persist(selected.copy(buffer = b)) },
                        label = { Text(b.name) },
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }

            Toggle("DVC anfordern", selected.dvcRequested) {
                persist(selected.copy(dvcRequested = it))
            }
            Text(
                "DVC: Keine herstellerspezifische Hardware-API in diesem Build. " +
                    "Flag wird gespeichert und in der Session als „requested but no hardware API“ markiert.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(16.dp))
            H("Erkannte Ausgänge")
            devices.forEach { d ->
                Text(
                    "${d.productName} · ${d.category} · rates=${d.sampleRatesHz.take(8)} · " +
                        "float=${d.supportsFloat} · 24=${d.supports24Bit} · hiResLikely=${d.hiResLikely}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(4.dp))
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "USB Exclusive / Oboe / natives DSD: nicht in diesem APK. " +
                    "USB-DACs nutzen den Android-USB-Audio-Pfad (nicht mixer-bypass).",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )
        }
    }
}

@Composable
private fun H(t: String) {
    val colors = spColors()
    Text(t, style = MaterialTheme.typography.titleMedium, color = colors.primary)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun KV(k: String, v: String) {
    val colors = spColors()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, Modifier.weight(0.4f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)
        Text(v, Modifier.weight(0.6f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    val colors = spColors()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, Modifier.weight(1f), color = colors.onSurface)
        Switch(checked = value, onCheckedChange = onChange)
    }
}
