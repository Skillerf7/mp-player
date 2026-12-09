package com.mp.player.ai.llm

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Schnittstelle und Referenz-Implementierung für lokale GGUF-Inferenz.
 *
 * WICHTIG – ehrlicher Status dieses Builds:
 * - Es ist **kein** natives llama.cpp/JNI-Backend gebündelt.
 * - [NativeBackend] bleibt ein Stub, der Laden ablehnt und erklärt warum.
 * - Der Model Manager (SAF, Scan, Auswahl, Persistenz, Lifecycle-Hooks) ist
 *   vollständig und bereit für eine echte Runtime.
 * - Sobald eine JNI-Bibliothek (z. B. llama.cpp Android build) und passende
 *   .so-Dateien unter jniLibs liegen, kann [NativeBackend] ausgetauscht werden,
 *   ohne die restliche Architektur zu ändern.
 *
 * Eine GGUF-Datei gilt erst als integriert, wenn laden + inferenz nachweisbar
 * funktionieren. Bis dahin liefert interpret() null → Fallback PlayerBrain.
 */
interface GgufBackend {
    fun isNativeAvailable(): Boolean
    fun load(modelPath: String): Result<Unit>
    fun unload()
    fun isLoaded(): Boolean
    fun generate(prompt: String, maxTokens: Int, cancel: AtomicBoolean): Result<String>
    fun modelName(): String?
}

/** Stub-Backend: dokumentiert, dass keine native Runtime im APK liegt. */
class StubGgufBackend : GgufBackend {
    @Volatile private var loadedName: String? = null

    override fun isNativeAvailable(): Boolean = false

    override fun load(modelPath: String): Result<Unit> {
        return Result.failure(
            IllegalStateException(
                "Keine native GGUF-Runtime in diesem Build. " +
                    "llama.cpp/JNI ist nicht eingebunden. Modelldatei erkannt: $modelPath – " +
                    "Inferenz nicht möglich. PlayerBrain bleibt aktiv."
            )
        )
    }

    override fun unload() {
        loadedName = null
    }

    override fun isLoaded(): Boolean = false

    override fun generate(prompt: String, maxTokens: Int, cancel: AtomicBoolean): Result<String> =
        Result.failure(IllegalStateException("Keine native Runtime geladen"))

    override fun modelName(): String? = loadedName
}

/**
 * Verwaltet Laden/Entladen über SAF-URI.
 * Große Modelle werden nicht unnötig in den App-Privatspeicher kopiert;
 * wenn die Runtime einen echten Dateipfad braucht, wird ein kontrollierter
 * Cache-Pfad genutzt (nur bei aktivierter nativer Runtime).
 */
class GgufRuntime(
    private val backend: GgufBackend = StubGgufBackend()
) {
    private val logTag = "GgufRuntime"
    private val cancelFlag = AtomicBoolean(false)
    private val state = AtomicReference(State.IDLE)

    enum class State { IDLE, LOADING, READY, ERROR, UNLOADING }

    @Volatile var lastError: String? = null
        private set
    @Volatile var loadedDisplayName: String? = null
        private set
    @Volatile var loadedUri: Uri? = null
        private set

    fun currentState(): State = state.get()
    fun isNativeAvailable(): Boolean = backend.isNativeAvailable()
    fun isLoaded(): Boolean = backend.isLoaded() && state.get() == State.READY

    /**
     * Lädt ein Modell aus einer SAF-URI.
     * Ohne native Runtime: klarer Fehler, kein Fake-Erfolg.
     */
    fun load(ctx: Context, modelUri: Uri, displayName: String): Result<Unit> {
        if (state.get() == State.LOADING) {
            return Result.failure(IllegalStateException("Laden läuft bereits"))
        }
        state.set(State.LOADING)
        lastError = null
        cancelFlag.set(false)
        return try {
            if (!backend.isNativeAvailable()) {
                val msg = "Keine native GGUF-Runtime (llama.cpp/JNI) in diesem Build. " +
                    "Modell \"$displayName\" kann nicht inferenziert werden."
                lastError = msg
                state.set(State.ERROR)
                Log.w(logTag, msg)
                return Result.failure(IllegalStateException(msg))
            }
            // Pfad-Auflösung nur wenn native Runtime wirklich vorhanden
            val path = resolveReadablePath(ctx, modelUri, displayName)
            if (path == null) {
                val error = IllegalStateException("Modelldatei nicht lesbar")
                lastError = error.message
                state.set(State.ERROR)
                return Result.failure(error)
            }
            val r = backend.load(path)
            if (r.isSuccess) {
                loadedDisplayName = displayName
                loadedUri = modelUri
                state.set(State.READY)
            } else {
                lastError = r.exceptionOrNull()?.message
                state.set(State.ERROR)
            }
            r
        } catch (t: Throwable) {
            lastError = t.message
            state.set(State.ERROR)
            Result.failure(t)
        }
    }

    fun unload() {
        state.set(State.UNLOADING)
        cancelFlag.set(true)
        try {
            backend.unload()
        } catch (t: Throwable) {
            Log.w(logTag, "unload", t)
        }
        loadedDisplayName = null
        loadedUri = null
        state.set(State.IDLE)
        lastError = null
    }

    fun cancelGeneration() {
        cancelFlag.set(true)
    }

    fun generate(prompt: String, maxTokens: Int = 128): Result<String> {
        if (!isLoaded()) {
            return Result.failure(IllegalStateException("Kein Modell geladen"))
        }
        cancelFlag.set(false)
        return backend.generate(prompt, maxTokens, cancelFlag)
    }

    /**
     * Versucht einen lesbaren Dateipfad zu beschaffen.
     * Bevorzugt keinen Voll-Copy großer Modelle; nur wenn unumgänglich und
     * native Runtime aktiv, könnte ein Cache genutzt werden.
     * Im Stub-Fall wird null zurückgegeben.
     */
    private fun resolveReadablePath(ctx: Context, uri: Uri, name: String): String? {
        // file:// direkt
        if ("file".equals(uri.scheme, ignoreCase = true)) {
            return uri.path
        }
        // Ohne native Runtime keinen Cache anlegen
        if (!backend.isNativeAvailable()) return null
        // Optional: in App-Cache spiegeln (nur wenn Backend wirklich lädt)
        return try {
            val cacheDir = File(ctx.cacheDir, "gguf_models").apply { mkdirs() }
            val dest = File(cacheDir, name.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
            if (!dest.exists() || dest.length() == 0L) {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                } ?: return null
            }
            dest.absolutePath
        } catch (t: Throwable) {
            Log.w(logTag, "resolve path", t)
            null
        }
    }
}
