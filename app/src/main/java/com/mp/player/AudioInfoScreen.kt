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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/**
 * Transparente Audiokette – nur gemessene/bekannte Werte, keine erfundenen Fidelity-Scores.
 */
@Composable
fun AudioInfoScreen(nav: NavController) {
    val context = LocalContext.current
    val colors = spColors()
    val store = remember { Store(context) }
    var line by remember { mutableStateOf(HiRes.audioInfoLine(context, store)) }
    var caps by remember { mutableStateOf(HiRes.activeOutput(context)) }
    var profile by remember { mutableStateOf(OutputProfileStore.resolveActive(context).second) }
    var diag by remember { mutableStateOf(AudioDiagnostics.summary()) }
    var trackRate by remember { mutableStateOf(Engine.proc.trackSampleRateHz) }
    var targetRate by remember { mutableStateOf(Engine.proc.targetSampleRate) }
    var bp by remember { mutableStateOf(Engine.proc.bitPerfectStrict) }
    var spectrumConsumers by remember { mutableStateOf(Spectrum.consumers) }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            line = HiRes.audioInfoLine(context, store)
            caps = HiRes.activeOutput(context)
            profile = OutputProfileStore.resolveActive(context).second
            diag = AudioDiagnostics.summary()
            trackRate = Engine.proc.trackSampleRateHz
            targetRate = Engine.proc.targetSampleRate
            bp = Engine.proc.bitPerfectStrict
            spectrumConsumers = Spectrum.consumers
            tick++
            delay(1000)
        }
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, "Zurück", tint = colors.onBackground)
            }
            Text("Audio-Information", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground)
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Section("Hi-Res Status")
            val truth = remember(tick) { com.mp.player.audio.HiResTruth.snapshot(context) }
            KV("Zustand", truth.phase.label)
            truth.rows.forEach { (k, v) -> KV(k, v) }
            Spacer(Modifier.height(12.dp))
            Section("OutputEngine Session (Plan)")
            val sess = com.mp.player.audio.OutputEngine.currentSession()
            KV("Treiber", sess.activeDriver.name)
            KV("Sink (Plan)", sess.actualSinkEncodingLabel)
            KV("Float-Sink (Plan)", if (sess.floatSinkEnabled) "an" else "aus")
            KV("Exclusive", if (sess.exclusiveAchieved) "ja" else "nein")
            KV("STRICT", if (sess.bitPerfectStrictActive) "aktiv" else "aus")
            KV("Notes", sess.notes.joinToString())
            Spacer(Modifier.height(12.dp))
            Section("Ausgang")
            KV("Gerät", caps?.deviceName ?: "unbekannt")
            KV("Typ", when {
                caps == null -> "?"
                caps!!.isBluetooth -> "Bluetooth (komprimiert – Codec vom System)"
                caps!!.isWired -> "Kabel / USB"
                else -> "Lautsprecher / sonstig"
            })
            KV("Caps Sample-Rates", caps?.sampleRates?.joinToString().orEmpty().ifBlank { "vom System nicht gemeldet" })
            KV("Caps Bit-Tiefen", caps?.bitDepths?.joinToString().orEmpty().ifBlank { "vom System nicht gemeldet" })
            KV("Hi-Res-fähig (Caps)", if (caps?.supportsHiRes == true) "ja (wired + >48k/16bit)" else "nein / unbekannt")

            Spacer(Modifier.height(12.dp))
            Section("Aktives Profil")
            KV("Profil", profile.label)
            KV("Follow-Track", if (profile.followTrackRate) "an" else "aus")
            KV("Base-Rate-Sync", if (profile.baseRateSync) "an" else "aus")
            KV("Bit-Perfect-Modus", profile.bitPerfectMode.name)
            KV("Buffer-Bias", profile.bufferBias.name)
            KV("DVC", if (profile.dvcEnabled) "gewünscht (nur wenn Pfad unterstützt)" else "aus")

            Spacer(Modifier.height(12.dp))
            Section("DSP / Pipeline")
            KV("Track Sample-Rate", if (trackRate > 0) "$trackRate Hz" else "unbekannt")
            KV("DSP targetSampleRate", if (targetRate > 0) "$targetRate Hz (Resample)" else "0 = Quellrate")
            KV("Bit-Perfect STRICT aktiv", if (bp) "ja – EQ/Reverb/Limiter übersprungen" else "nein")
            KV("EQ (cfg.on)", if (Engine.proc.cfg.on) "an" else "aus")
            KV("AutoComp", if (Engine.proc.autoCompOn) "an" else "aus")
            KV("ReplayGain", "${Engine.proc.replayGainDb} dB")
            KV("Float-Sink", "aus (stabiler 16-Bit-Pfad – kein Fake-24/32-DAC)")
            KV("Interne DSP-Präzision", "Double (64-bit float Pipeline)")

            Spacer(Modifier.height(12.dp))
            Section("Kurzinfo")
            Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)

            Spacer(Modifier.height(12.dp))
            Section("Diagnose (Session)")
            KV("Spectrum-Consumer", "$spectrumConsumers (FFT nur wenn >0)")
            Text(diag, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)

            Spacer(Modifier.height(12.dp))
            Text(
                "Hinweis: Bluetooth-Ausgabe ist immer vom ausgehandelten A2DP/LE-Codec begrenzt. " +
                    "Eine hohe interne DSP-Rate beweist keine höhere BT-Übertragungsqualität. " +
                    "USB Exclusive / echter Bit-Perfect-DAC-Pfad erfordert Hardware + Treiber jenseits von Media3 AudioTrack.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted
            )

            Spacer(Modifier.height(16.dp))
            TextButton(onClick = {
                AudioDiagnostics.clear()
                diag = AudioDiagnostics.summary()
            }) {
                Text("Diagnose zurücksetzen")
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    val colors = spColors()
    Text(title, style = MaterialTheme.typography.titleMedium, color = colors.primary)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun KV(k: String, v: String) {
    val colors = spColors()
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, modifier = Modifier.weight(0.42f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceMuted)
        Text(v, modifier = Modifier.weight(0.58f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    }
}
