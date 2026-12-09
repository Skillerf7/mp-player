package com.mp.player.ai.llm

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Local AI Model Manager UI.
 *
 * Ablauf: Ordner wählen (SAF) → scannen → Modell auswählen → laden / entladen.
 * Native GGUF-Inferenz ist in diesem Build nicht gebündelt; UI und Persistenz
 * sind vollständig, Laden liefert eine klare Fehlermeldung statt Fake-Erfolg.
 */
@Composable
fun LocalModelsScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slot = remember { NativeLlmSlot(contextProvider = { context }) }
    val runtime = remember { slot.runtime() }

    var folderLabel by remember { mutableStateOf(LocalModelStore.treeDisplayName(context)) }
    var models by remember { mutableStateOf<List<ScannedModel>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf(LocalModelStore.getSelectedModelUri(context)) }
    var selectedName by remember { mutableStateOf(LocalModelStore.getSelectedModelName(context)) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var autoLoad by remember { mutableStateOf(LocalModelStore.getAutoLoad(context)) }
    var ramMb by remember { mutableStateOf(ModelManager.availableRamMb(context)) }

    fun rescan() {
        scanning = true
        statusMsg = null
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                LocalModelScanner.scan(context, LocalModelStore.getTreeUri(context))
            }
            models = list
            scanning = false
            ramMb = ModelManager.availableRamMb(context)
            folderLabel = LocalModelStore.treeDisplayName(context)
            if (!LocalModelStore.isTreeAccessible(context) && LocalModelStore.getTreeUri(context) != null) {
                statusMsg = "Ordner-Berechtigung ungültig – bitte erneut wählen."
            }
        }
    }

    LaunchedEffect(Unit) {
        if (LocalModelStore.getTreeUri(context) != null) rescan()
    }

    val treePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = LocalModelStore.takePersistablePermission(context, uri)
        if (!ok) {
            statusMsg = "Persistente Berechtigung konnte nicht erteilt werden."
            return@rememberLauncherForActivityResult
        }
        // Zusätzlich FLAG für lesende Zugriffe in dieser Session
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) { }
        folderLabel = LocalModelStore.treeDisplayName(context)
        rescan()
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Zurück")
            }
            Text("Local AI Model Manager", style = MaterialTheme.typography.headlineSmall)
        }

        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Text(
                "Wähle einen Ordner mit GGUF-Modellen auf dem Gerät. " +
                    "Secret Player erhält nur Zugriff auf diesen Ordner (SAF).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            Button(onClick = { treePicker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                Text("Modellordner auswählen")
            }
            Spacer(Modifier.height(8.dp))
            Text("Ausgewählter Ordner:", style = MaterialTheme.typography.labelMedium)
            Text(folderLabel, style = MaterialTheme.typography.bodyMedium)

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { rescan() },
                enabled = !scanning && LocalModelStore.getTreeUri(context) != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (scanning) "Scanne…" else "Ordner erneut scannen")
            }

            Spacer(Modifier.height(16.dp))
            Text("Gefundene Modelle", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            if (models.isEmpty()) {
                Text(
                    if (LocalModelStore.getTreeUri(context) == null)
                        "Noch kein Ordner gewählt."
                    else if (scanning) "Suche nach .gguf …"
                    else "Keine unterstützten .gguf-Dateien gefunden.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                models.forEach { m ->
                    val selected = selectedUri == m.uri
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = m.supported) {
                                selectedUri = m.uri
                                selectedName = m.name
                                LocalModelStore.setSelectedModel(context, m.uri, m.name)
                                statusMsg = "Ausgewählt: ${m.name}"
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(
                            (if (selected) "▶ " else "") + m.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (m.supported) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${m.sizeLabel} · ${m.status}" + if (selected) " · ausgewählt" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Divider()
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Laden / Entladen", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Aktuell: ${runtime.loadedDisplayName ?: "kein Modell geladen"} · " +
                    "Zustand: ${runtime.currentState()} · RAM frei ~${ramMb} MB",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!runtime.isNativeAvailable()) {
                Text(
                    "Hinweis: In diesem Build ist keine native GGUF-Runtime (llama.cpp/JNI) enthalten. " +
                        "Ordnerwahl, Scan und Auswahl funktionieren; echtes Laden/Inferenz erfordert " +
                        "eine eingebundene native Bibliothek.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(8.dp))
            Row {
                Button(
                    onClick = {
                        scope.launch {
                            statusMsg = "Lade…"
                            val r = withContext(Dispatchers.IO) { slot.loadSelected(context) }
                            statusMsg = if (r.isSuccess) "Modell geladen."
                            else r.exceptionOrNull()?.message ?: "Laden fehlgeschlagen"
                            ramMb = ModelManager.availableRamMb(context)
                        }
                    },
                    enabled = selectedUri != null,
                    modifier = Modifier.weight(1f)
                ) { Text("Modell laden") }
                Spacer(Modifier.padding(4.dp))
                OutlinedButton(
                    onClick = {
                        slot.unload()
                        statusMsg = "Modell entladen."
                        ramMb = ModelManager.availableRamMb(context)
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Entladen") }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Automatisch laden (nach Start)", modifier = Modifier.weight(1f))
                Switch(
                    checked = autoLoad,
                    onCheckedChange = {
                        autoLoad = it
                        LocalModelStore.setAutoLoad(context, it)
                    }
                )
            }
            Text(
                "Standard: aus. Verhindert unerwarteten RAM-Druck auf schwächeren Geräten.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            statusMsg?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }

            Spacer(Modifier.height(24.dp))
            OutlinedButton(
                onClick = {
                    LocalModelStore.releasePersistablePermission(context)
                    models = emptyList()
                    selectedUri = null
                    selectedName = null
                    folderLabel = LocalModelStore.treeDisplayName(context)
                    slot.unload()
                    statusMsg = "Ordnerfreigabe entfernt."
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Ordnerfreigabe entfernen")
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
