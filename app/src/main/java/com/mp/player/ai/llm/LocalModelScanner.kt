package com.mp.player.ai.llm

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.util.Locale

/**
 * Scannt einen SAF-Ordner (rekursiv, begrenzte Tiefe) nach unterstützten
 * Modelldateien. Lädt keine Dateiinhalte – nur Metadaten (Name, Größe, MIME/Endung).
 */
data class ScannedModel(
    val name: String,
    val uri: Uri,
    val sizeBytes: Long,
    val extension: String,
    val supported: Boolean,
    val status: String
) {
    val sizeLabel: String
        get() = when {
            sizeBytes < 0 -> "?"
            sizeBytes < 1024 -> "$sizeBytes B"
            sizeBytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", sizeBytes / 1024.0)
            sizeBytes < 1024L * 1024 * 1024 ->
                String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024))
            else ->
                String.format(Locale.US, "%.2f GB", sizeBytes / (1024.0 * 1024 * 1024))
        }
}

object LocalModelScanner {

    /** Unterstützte Endungen – nur Formate, die die Runtime wirklich laden kann. */
    val SUPPORTED_EXTENSIONS = setOf("gguf")

    private const val MAX_DEPTH = 4
    private const val MAX_FILES = 200

    /**
     * Rekursiver Scan ab [treeUri]. Doppelte URIs werden ausgefiltert.
     * Ungültige / unlesbare Einträge erscheinen mit supported=false.
     */
    fun scan(ctx: Context, treeUri: Uri?): List<ScannedModel> {
        if (treeUri == null) return emptyList()
        val root = try {
            DocumentFile.fromTreeUri(ctx, treeUri)
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        if (!root.exists() || !root.canRead()) return emptyList()

        val found = ArrayList<ScannedModel>()
        val seen = HashSet<String>()
        walk(root, 0, found, seen)
        found.sortBy { it.name.lowercase(Locale.US) }
        LocalModelStore.setLastScanAt(ctx, System.currentTimeMillis())
        return found
    }

    private fun walk(
        dir: DocumentFile,
        depth: Int,
        out: MutableList<ScannedModel>,
        seen: MutableSet<String>
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = try {
            dir.listFiles()
        } catch (_: Exception) {
            return
        }
        for (f in children) {
            if (out.size >= MAX_FILES) break
            try {
                if (f.isDirectory) {
                    walk(f, depth + 1, out, seen)
                    continue
                }
                if (!f.isFile) continue
                val name = f.name ?: continue
                val uri = f.uri
                val key = uri.toString()
                if (!seen.add(key)) continue
                val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                if (ext.isEmpty()) continue
                // Nur bekannte Modell-Endungen anzeigen (kein Rauschen durch andere Dateien)
                if (ext !in SUPPORTED_EXTENSIONS && !name.lowercase(Locale.US).contains("gguf")) {
                    continue
                }
                val size = try { f.length() } catch (_: Exception) { -1L }
                val supported = ext in SUPPORTED_EXTENSIONS && size > 0
                val status = when {
                    !supported && size <= 0 -> "Ungültig / leer"
                    !supported -> "Nicht unterstützt ($ext)"
                    size > 4L * 1024 * 1024 * 1024 -> "Sehr groß – RAM prüfen"
                    else -> "Verfügbar"
                }
                out += ScannedModel(
                    name = name,
                    uri = uri,
                    sizeBytes = size,
                    extension = ext,
                    supported = supported,
                    status = status
                )
            } catch (_: Exception) {
                // Einzelne fehlerhafte Einträge überspringen
            }
        }
    }
}
