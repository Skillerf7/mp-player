package com.mp.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Leichtgewichtige Audio-Diagnose: zählt Underruns/Fehler ohne zusätzlichen
 * Audio-Thread und ohne schwere Allokationen im kritischen Pfad.
 * Keine personenbezogenen Daten – nur technische Events.
 */
object AudioDiagnostics {
    private const val TAG = "AudioDiag"
    private const val MAX_EVENTS = 200

    data class Event(
        val atElapsedMs: Long,
        val kind: String,
        val detail: String
    )

    private val events = ConcurrentLinkedQueue<Event>()
    private val underruns = AtomicInteger(0)
    private val decoderErrors = AtomicInteger(0)
    private val focusChanges = AtomicInteger(0)
    private val outputChanges = AtomicInteger(0)
    private val rateChanges = AtomicInteger(0)
    private val lastEventAt = AtomicLong(0)

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var appCtx: Context? = null

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            decoderErrors.incrementAndGet()
            push("player_error", "${error.errorCodeName}: ${error.message?.take(120)}")
            if (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
            ) {
                underruns.incrementAndGet()
                push("audio_track", "possible underrun/init fail")
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val name = when (playbackState) {
                Player.STATE_IDLE -> "idle"
                Player.STATE_BUFFERING -> "buffering"
                Player.STATE_READY -> "ready"
                Player.STATE_ENDED -> "ended"
                else -> "state_$playbackState"
            }
            push("state", name)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            push("playing", if (isPlaying) "true" else "false")
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            push("audio_session", "id=$audioSessionId")
        }
    }

    fun attach(context: Context, p: ExoPlayer) {
        appCtx = context.applicationContext
        player = p
        p.addListener(listener)
        push("diag", "attached")
    }

    fun detach() {
        player?.removeListener(listener)
        player = null
        push("diag", "detached")
    }

    fun onFocus(kind: String) {
        focusChanges.incrementAndGet()
        push("focus", kind)
    }

    fun onOutputChanged(name: String) {
        outputChanges.incrementAndGet()
        push("output", name)
    }

    fun onSampleRate(hz: Int) {
        rateChanges.incrementAndGet()
        push("sample_rate", "${hz}Hz")
    }

    fun onWake(detail: String) {
        push("wake", detail)
    }

    private fun push(kind: String, detail: String) {
        val now = SystemClock.elapsedRealtime()
        // Dedupe identical spam within 400ms
        if (now - lastEventAt.get() < 400 && events.peek()?.let { it.kind == kind && it.detail == detail } == true) {
            return
        }
        lastEventAt.set(now)
        events.add(Event(now, kind, detail))
        while (events.size > MAX_EVENTS) events.poll()
        if (kind == "player_error" || kind == "audio_track") {
            Log.w(TAG, "$kind $detail")
        }
    }

    fun snapshot(): DiagSnapshot {
        val p = player
        return DiagSnapshot(
            underruns = underruns.get(),
            decoderErrors = decoderErrors.get(),
            focusChanges = focusChanges.get(),
            outputChanges = outputChanges.get(),
            rateChanges = rateChanges.get(),
            isPlaying = p?.isPlaying == true,
            playWhenReady = p?.playWhenReady == true,
            playbackState = p?.playbackState ?: -1,
            targetSampleRate = Engine.proc.targetSampleRate,
            spectrumConsumers = Spectrum.consumers,
            recent = events.toList().takeLast(40)
        )
    }

    fun exportText(): String {
        val s = snapshot()
        val sb = StringBuilder()
        sb.appendLine("Secret Player Audio Diagnostics")
        sb.appendLine("underruns=${s.underruns} decoderErrors=${s.decoderErrors}")
        sb.appendLine("focus=${s.focusChanges} output=${s.outputChanges} rate=${s.rateChanges}")
        sb.appendLine("playing=${s.isPlaying} playWhenReady=${s.playWhenReady} state=${s.playbackState}")
        sb.appendLine("targetSampleRate=${s.targetSampleRate} spectrumConsumers=${s.spectrumConsumers}")
        sb.appendLine("--- events ---")
        for (e in s.recent) {
            sb.appendLine("${e.atElapsedMs}\t${e.kind}\t${e.detail}")
        }
        return sb.toString()
    }

    fun summary(): String {
        val s = snapshot()
        return "Underruns/Track-Fehler: ${s.underruns} · Decoder: ${s.decoderErrors} · " +
            "Focus-Events: ${s.focusChanges} · Playing=${s.isPlaying} · " +
            "targetRate=${s.targetSampleRate} · spectrum=${s.spectrumConsumers}"
    }

    fun clear() {
        events.clear()
        underruns.set(0)
        decoderErrors.set(0)
        focusChanges.set(0)
        outputChanges.set(0)
        rateChanges.set(0)
        push("diag", "cleared")
    }

    data class DiagSnapshot(
        val underruns: Int,
        val decoderErrors: Int,
        val focusChanges: Int,
        val outputChanges: Int,
        val rateChanges: Int,
        val isPlaying: Boolean,
        val playWhenReady: Boolean,
        val playbackState: Int,
        val targetSampleRate: Int,
        val spectrumConsumers: Int,
        val recent: List<Event>
    )
}
