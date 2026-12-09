package com.mp.player.ai.llm

import android.content.Context
import android.net.Uri
import android.util.Log

/**
 * Slot für optionales externes quantisiertes GGUF-Modell.
 *
 * Standard: **nicht aktiv** — Secret Player nutzt das interne Modell
 * ([PlayerBrain] + [TrainedIntentModel] in Assets/Kotlin-Code).
 *
 * Architektur:
 * - [LocalModelStore] + [LocalModelScanner] + SAF: Modellordner wählen & scannen
 * - [GgufRuntime]: Laden/Entladen/Inferenz (aktuell Stub ohne native .so)
 * - Dieser Slot: Anbindung an [OptionalLlmInterpreter] / [LlmCoordinator]
 *
 * Sobald eine echte llama.cpp/JNI-Runtime gelinkt ist und [GgufRuntime]
 * erfolgreich lädt, liefert [interpret] generative Ergebnisse.
 * Bis dahin: immer null (sauberer Fallback, **kein** Fake-LLM).
 *
 * Speicher-Budget: Modell nur laden wenn RAM ≥ [LlmGate.MIN_RAM_MB],
 * nach Nutzung optional entladen, nie auf dem UI-Thread.
 */
class NativeLlmSlot(
    private val contextProvider: () -> Context? = { null },
    private val modelPathProvider: () -> String? = { null },
    private val availableRamMb: () -> Long = {
        val rt = Runtime.getRuntime()
        (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024)
    },
    private val runtime: GgufRuntime = GgufRuntime()
) : OptionalLlmInterpreter {

    private val logTag = "NativeLlmSlot"

    @Volatile private var loaded = false

    fun runtime(): GgufRuntime = runtime

    override fun isAvailable(): Boolean {
        // Verfügbar nur wenn Runtime nativ ist UND ein Modell gewählt/geladen werden kann
        if (!runtime.isNativeAvailable()) return false
        val ctx = contextProvider()
        val uri = ctx?.let { LocalModelStore.getSelectedModelUri(it) }
        if (uri == null && modelPathProvider().isNullOrBlank()) return false
        if (availableRamMb() < LlmGate.MIN_RAM_MB) return false
        return true
    }

    /**
     * Versucht das vom Nutzer gewählte Modell zu laden.
     * Bei Stub-Runtime: klarer Fehler, loaded bleibt false.
     */
    fun loadSelected(ctx: Context): Result<Unit> {
        val uri = LocalModelStore.getSelectedModelUri(ctx)
            ?: return Result.failure(IllegalStateException("Kein Modell ausgewählt"))
        val name = LocalModelStore.getSelectedModelName(ctx) ?: "model.gguf"
        if (availableRamMb() < ModelManager.MIN_RAM_MB_GGUF) {
            return Result.failure(
                IllegalStateException(
                    "Zu wenig freier RAM (~${availableRamMb()} MB). " +
                        "Mindestens ${ModelManager.MIN_RAM_MB_GGUF} MB empfohlen."
                )
            )
        }
        val r = runtime.load(ctx, uri, name)
        loaded = r.isSuccess
        if (r.isFailure) {
            Log.w(logTag, "loadSelected: ${r.exceptionOrNull()?.message}")
        }
        return r
    }

    fun loadUri(ctx: Context, uri: Uri, name: String): Result<Unit> {
        LocalModelStore.setSelectedModel(ctx, uri, name)
        return loadSelected(ctx)
    }

    fun unload() {
        runtime.unload()
        loaded = false
    }

    override fun interpret(text: String, hintPlaylists: List<String>): StructuredMusicIntent? {
        // Kein natives Backend in diesem Build – bewusst null (Fallback auf PlayerBrain).
        if (!runtime.isLoaded()) return null
        // Wenn eine echte Runtime aktiv wäre: Prompt bauen und parsen.
        // Hier absichtlich kein Fake-JSON – nur echte Inferenz oder null.
        return null
    }

    override fun release() {
        loaded = runtime.isLoaded()
    }
}
