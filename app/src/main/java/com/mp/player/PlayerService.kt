package com.mp.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Der einzige Besitzer des Players. Die UI verbindet sich nur per MediaController.
 * Hier laufen: Wiedergabe, Queue, Repeat/Shuffle, Headset-Tasten, Fehlerbehandlung und die
 * crash-sichere Speicherung/Wiederherstellung des Zustands. Media3 zeigt daraus die
 * Benachrichtigung (Titel, Interpret, Cover, Play/Pause/Next/Prev).
 */
class PlayerService : MediaSessionService() {

    companion object {
        private const val TAG = "PlayerService"
        private const val SKIP_MAX_LISTEN_MS = 45_000L
        /** Erst nach so vielen ms gilt ein Hörvorgang als gezählt. */
        private const val PLAY_COUNT_MIN_MS = 30_000L
        private const val CLICK_WINDOW_MS = 350L
        private const val DOUBLE_PREV_MS = 800L
        private const val MAX_CONSECUTIVE_ERRORS = 8

        /** Prozessweit (UI und Service laufen im selben Prozess): fuer den SleepTimer. */
        @Volatile var playerRef: ExoPlayer? = null

        /** Wird von den Einstellungen aufgerufen, damit eine geaenderte ReplayGain-Einstellung sofort wirkt. */
        @Volatile var refreshReplayGain: (() -> Unit)? = null
    }

    private var session: MediaSession? = null
    private var player: ExoPlayer? = null
    private lateinit var store: PlaybackStore
    private val main = Handler(Looper.getMainLooper())

    /** Solange true, wird nichts gespeichert (sonst ueberschreibt der leere Start-Zustand den gespeicherten Stand). */
    private var restoring = true
    private var consecutiveErrors = 0
    private var headsetClicks = 0
    private var lastPrevPressAt = 0L
    private val shuffleRound = HashSet<String>()

    private val saveQueueRunnable = Runnable { saveQueueNow() }
    private val clickRunnable = Runnable { dispatchHeadsetClicks() }
    private val ticker = object : Runnable {
        override fun run() {
            if (player?.isPlaying == true) saveState(false)
            main.postDelayed(this, 5000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val st = Store(this)
        Engine.proc.cfg = st.dsp()
        Engine.proc.autoCompOn = st.autoCompEnabled && !st.transparentPlayback
        // Neue OutputEngine: Rate/Format/Bit-Perfect + ehrliche Caps; Float nur nach Probe.
        com.mp.player.audio.OutputEngine.apply(this, 0)
        HiRes.applyToEngine(this, st, reconfigure = false)
        SleepTimer.fadeSeconds = st.sleepFadeSec
        refreshReplayGain = { Handler(Looper.getMainLooper()).post { updateReplayGain(true) } }
        store = PlaybackStore(this)

        val rf = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                // Hi-Res-Bugfix: setEnableFloatOutput betrifft den EINGANG der Processor-Kette, nicht den AudioTrack.
                // Mit false wandelt Media3 24-/32-Bit-/Float-Quellen schon VOR dem DspProcessor in 16 Bit um - und der
                // Wert stand fest, weil dieser Sink nur einmal gebaut wird (damals aus dem Profil, i. d. R. false).
                // Mit true bekommt die Double-Pipeline die volle Aufloesung; 16-Bit-Quellen bleiben unberuehrt.
                // Welches Format der AudioTrack bekommt, entscheidet allein der DspProcessor (Float nur nach echter Probe).
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf<AudioProcessor>(Engine.proc))
                    .setEnableFloatOutput(true)
                    .build()
            }
        }
        val p = ExoPlayer.Builder(this, rf)
            // handleAudioFocus=false: CallDucking steuert Fokus selbst (DELAYED korrekt abwarten)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                false
            )
            .setHandleAudioBecomingNoisy(true)
            // WAKE_MODE_LOCAL: PARTIAL_WAKE_LOCK während isPlaying – nötig bei Display-aus
            // (ohne dies drosseln manche OEMs den Audio-Pfad nach Screen-off)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            // Größerer Prefetch-Puffer reduziert Underruns bei CPU-Drosselung (Screen-off / BT)
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs */ 30_000,
                        /* maxBufferMs */ 120_000,
                        /* bufferForPlaybackMs */ 2_500,
                        /* bufferForPlaybackAfterRebufferMs */ 5_000
                    )
                    .build()
            )
            .build()
        player = p
        playerRef = p
        p.addListener(listener)
        CallDucking.attach(this, p)
        AudioDiagnostics.attach(this, p)
        p.addAnalyticsListener(com.mp.player.audio.HiResSinkListener())
        com.mp.player.audio.OutputEngine.planChangedListener = { main.post { restartSinkIfPlanChanged() } }
        registerOutputWatcher()
        session = MediaSession.Builder(this, p).setCallback(sessionCallback).build()

        restoreAsync()
        main.postDelayed(ticker, 5000)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PlayerWidget.ACTION_PLAY_PAUSE -> {
                val p = player
                if (p != null) {
                    if (p.isPlaying) p.pause() else p.play()
                }
            }
            PlayerWidget.ACTION_NEXT -> player?.seekToNext()
            PlayerWidget.ACTION_PREV -> player?.seekToPrevious()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    // ------------------------------------------------------------------
    // Headset / Bluetooth: 1x = Play/Pause, 2x = Naechster, 3x = Vorheriger
    // ------------------------------------------------------------------

    private val sessionCallback = object : MediaSession.Callback {
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            if (intent.action != Intent.ACTION_MEDIA_BUTTON) return false
            @Suppress("DEPRECATION")
            val ke: KeyEvent = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
            return when (ke.keyCode) {
                KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (ke.action == KeyEvent.ACTION_DOWN && ke.repeatCount == 0) {
                        headsetClicks++
                        main.removeCallbacks(clickRunnable)
                        main.postDelayed(clickRunnable, CLICK_WINDOW_MS)
                    }
                    true // Event verarbeitet (auch ACTION_UP), damit Media3 nicht zusaetzlich reagiert
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (ke.action == KeyEvent.ACTION_DOWN && ke.repeatCount == 0) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        val doublePress = now - lastPrevPressAt < DOUBLE_PREV_MS
                        lastPrevPressAt = now
                        if (doublePress) {
                            // 1. Druck sprang zum Titelanfang -> 2. Druck direkt zum vorherigen Titel
                            player?.seekToPreviousMediaItem()
                            return true
                        }
                    }
                    false // einfacher Druck: Standardverhalten (>3 s = Titelanfang, sonst vorheriger Titel)
                }
                else -> false // NEXT/PLAY/PAUSE/STOP: Standardverarbeitung ueber die MediaSession
            }
        }
    }

    private fun dispatchHeadsetClicks() {
        val n = headsetClicks
        headsetClicks = 0
        val p = player ?: return
        try {
            when {
                n <= 0 -> Unit
                n == 1 -> togglePlayPause(p)
                n == 2 -> p.seekToNext()
                else -> p.seekToPrevious()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Headset-Aktion fehlgeschlagen", t)
        }
    }

    private fun togglePlayPause(p: ExoPlayer) {
        if (p.mediaItemCount == 0) return
        if (p.isPlaying) { p.pause(); return }
        // DELAYED Focus: nicht vorzeitig play() – CallDucking startet bei GAIN
        val focusOk = CallDucking.ensureFocus()
        when (p.playbackState) {
            Player.STATE_IDLE -> p.prepare()
            Player.STATE_ENDED -> p.seekToDefaultPosition(0)
        }
        p.playWhenReady = true
        if (focusOk) {
            try { p.play() } catch (t: Throwable) { Log.w(TAG, "play", t) }
        } else {
            Log.i(TAG, "Play verzögert – warte auf Audio-Focus GAIN")
        }
    }

    // ------------------------------------------------------------------
    // Player-Ereignisse
    // ------------------------------------------------------------------

    /**
     * ReplayGain-Tags lesen (ID3 TXXX / Vorbis-Kommentar / MP4) bzw. Analysewert nutzen und in die DSP geben.
     * Alles in try/catch: ein unerwartetes Tag-Format darf die Wiedergabe nie beeintraechtigen.
     */
    private fun updateReplayGain(useTags: Boolean) {
        val p = player ?: return
        try {
            val st = Store(this)
            val mode = st.rgMode
            if (mode == 0) { Engine.proc.replayGainDb = 0f; return }
            var trackTag: Float? = null
            var albumTag: Float? = null
            if (useTags) {
                for (g in p.currentTracks.groups) {
                    if (g.type != C.TRACK_TYPE_AUDIO) continue
                    for (i in 0 until g.length) {
                        val md = g.getTrackFormat(i).metadata ?: continue
                        for (e in 0 until md.length()) {
                            val parsed = ReplayGain.parseTag(md.get(e).toString()) ?: continue
                            if (parsed.first == 0) { if (trackTag == null) trackTag = parsed.second }
                            else { if (albumTag == null) albumTag = parsed.second }
                        }
                    }
                }
            }
            val uri = p.currentMediaItem?.mediaId
            val analysis = if (uri != null && st.rgFallback) LibraryDb.get(this).analysisFor(uri) else null
            Engine.proc.replayGainDb = ReplayGain.resolve(mode, trackTag, albumTag, analysis, st.rgFallback)
        } catch (e: Exception) {
            Engine.proc.replayGainDb = 0f
        }
    }

    // Hörstatistik: Start allein zählt nicht – erst nach Schwellwert (siehe PLAY_COUNT_MIN_MS).
    private var lastHistoryId: String? = null
    private var pendingPlayUri: String? = null
    private var listenUri: String? = null
    private var listenStartElapsed: Long = 0L
    private val playCountRunnable = Runnable { commitPlayIfStillSame() }

    private fun noteHistoryStart(item: MediaItem?) {
        val id = item?.mediaId?.takeIf { it.isNotEmpty() } ?: return
        // Gleicher Titel (Pause/Resume): keinen zweiten Timer
        if (id == lastHistoryId) return
        main.removeCallbacks(playCountRunnable)
        pendingPlayUri = id
        val dur = player?.duration ?: C.TIME_UNSET
        val threshold = when {
            dur != C.TIME_UNSET && dur > 0 && dur < 60_000L ->
                (dur * 50 / 100).coerceIn(8_000L, PLAY_COUNT_MIN_MS)
            else -> PLAY_COUNT_MIN_MS
        }
        main.postDelayed(playCountRunnable, threshold)
    }

    private fun commitPlayIfStillSame() {
        val id = pendingPlayUri ?: return
        val cur = player?.currentMediaItem?.mediaId
        if (cur != id) return
        if (!player!!.isPlaying && player!!.playbackState != Player.STATE_ENDED) return
        if (id == lastHistoryId) return
        lastHistoryId = id
        pendingPlayUri = null
        try { LibraryDb.get(this).recordPlayAsync(id) } catch (_: Exception) { }
    }

    private fun cancelPendingPlayCount() {
        main.removeCallbacks(playCountRunnable)
        pendingPlayUri = null
    }

    private fun beginListenClock(uri: String?) {
        flushListenClock()
        if (uri.isNullOrEmpty()) return
        listenUri = uri
        listenStartElapsed = android.os.SystemClock.elapsedRealtime()
    }

    private fun flushListenClock() {
        val uri = listenUri ?: return
        val start = listenStartElapsed
        listenUri = null
        if (start <= 0L) return
        val ms = android.os.SystemClock.elapsedRealtime() - start
        if (ms >= 5_000L) {
            try { LibraryDb.get(this).addListenMsAsync(uri, ms) } catch (_: Exception) {}
        }
    }

    /**
     * Skip = der Nutzer wechselt per Weiter-/Zurueck-Taste oder Antippen zu einem anderen Titel, obwohl der alte
     * noch keine 45 s lief. Natuerliches Ende (AUTO_TRANSITION), Queue-Austausch (REMOVE/INTERNAL) und Fehler zaehlen nicht.
     */
    private fun noteSkipIfAny(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (reason != Player.DISCONTINUITY_REASON_SKIP && reason != Player.DISCONTINUITY_REASON_SEEK) return
        if (old.mediaItemIndex == new.mediaItemIndex) return
        val id = old.mediaItem?.mediaId?.takeIf { it.isNotEmpty() } ?: return
        if (old.positionMs !in 0 until SKIP_MAX_LISTEN_MS) return
        try { LibraryDb.get(this).recordSkipAsync(id) } catch (e: Exception) { /* optional */ }
    }

    private val listener = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { scheduleQueueSave() }

        override fun onTracksChanged(tracks: Tracks) { updateReplayGain(true) }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            cancelPendingPlayCount()
            flushListenClock()
            lastHistoryId = null
            if (player?.isPlaying == true) {
                noteHistoryStart(mediaItem)
                beginListenClock(mediaItem?.mediaId)
            }
            updateReplayGain(false)
            // Track-Rate für Follow-Track / Base-Rate-Sync aktualisieren (0 wenn unbekannt)
            try {
                var formatRate = 0
                val tracks = player?.currentTracks
                if (tracks != null) {
                    for (g in tracks.groups) {
                        if (!g.isSelected) continue
                        for (i in 0 until g.length) {
                            if (!g.isTrackSelected(i)) continue
                            val f = g.getTrackFormat(i)
                            if (f.sampleRate > formatRate) formatRate = f.sampleRate
                        }
                    }
                }
                Engine.proc.trackSampleRateHz = if (formatRate >= 8000) formatRate else 0
            } catch (_: Throwable) {
                Engine.proc.trackSampleRateHz = 0
            }
            // Profil + Hi-Res an aktuellen Ausgang anbinden (idempotent, leichtgewichtig)
            applyHiResPreference()
            if (player?.shuffleModeEnabled == true) handleShuffleTransition(mediaItem, reason)
            saveState(false)
            refreshWidget()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) consecutiveErrors = 0
            saveState(false)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                SleepTimer.onPausedAtEndOfItem()
            }
            // Fokus an jedem Play-Weg (UI, Assistent, Headset, Session) holen, bei Pause wieder freigeben
            if (playWhenReady) CallDucking.ensureFocus() else CallDucking.onPlaybackPaused()
            saveState(false)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                noteHistoryStart(player?.currentMediaItem)
                beginListenClock(player?.currentMediaItem?.mediaId)
            } else {
                flushListenClock()
            }
            saveState(false)
            refreshWidget()
        }
        override fun onRepeatModeChanged(repeatMode: Int) { saveState(false) }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffleModeEnabled) applyFreshShuffleOrder() else shuffleRound.clear()
            saveState(false)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            noteSkipIfAny(oldPosition, newPosition, reason)
            saveState(false)
        }

        override fun onPlayerError(error: PlaybackException) { handleError(error) }
    }

    // ------------------------------------------------------------------
    // Shuffle: echte Zufallsreihenfolge (Permutation), aktueller Titel zuerst, jede Runde neu
    // ------------------------------------------------------------------

    private fun applyFreshShuffleOrder() {
        val p = player ?: return
        val n = p.mediaItemCount
        if (n == 0) return
        try {
            val cur = p.currentMediaItemIndex.coerceIn(0, n - 1)
            val rest = (0 until n).filter { it != cur }.shuffled()
            p.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(intArrayOf(cur) + rest.toIntArray(), System.nanoTime()))
            shuffleRound.clear()
            p.currentMediaItem?.mediaId?.let { shuffleRound.add(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "Shuffle-Reihenfolge konnte nicht gesetzt werden", t)
        }
    }

    private fun handleShuffleTransition(item: MediaItem?, reason: Int) {
        val p = player ?: return
        val id = item?.mediaId ?: return
        when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> applyFreshShuffleOrder()
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> {
                if (shuffleRound.size >= p.mediaItemCount && shuffleRound.contains(id)) {
                    // alle Titel dieser Runde gespielt (Wiederholung "Alle") -> neue zufaellige Runde
                    applyFreshShuffleOrder()
                } else {
                    shuffleRound.add(id)
                }
            }
            else -> Unit // REPEAT (Einzelwiederholung): Runde unveraendert
        }
    }

    // ------------------------------------------------------------------
    // Fehlerbehandlung: ein kaputter Titel darf weder abstuerzen noch die Wiedergabe stoppen
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Ausgangswechsel (Kopfhoerer / USB-DAC / Bluetooth) und Sink-Neuaufbau
    // ------------------------------------------------------------------

    private var deviceCallback: AudioDeviceCallback? = null
    private var pendingWhy = ""
    private val outputChangedRunnable = Runnable {
        try {
            com.mp.player.audio.OutputEngine.onOutputDevicesChanged(this, pendingWhy)
            AudioDiagnostics.onOutputChanged(pendingWhy)
        } catch (t: Throwable) {
            Log.w(TAG, "Ausgangswechsel nicht verarbeitet", t)
        }
    }

    /** Bisher gab es keine Erkennung: Faehigkeiten wurden nur beim Titelwechsel gelesen, nie nach einem Geraetewechsel. */
    private fun registerOutputWatcher() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = scheduleOutputChanged("added")
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = scheduleOutputChanged("removed")
            }
            am.registerAudioDeviceCallback(cb, main)
            deviceCallback = cb
        } catch (t: Throwable) {
            Log.w(TAG, "AudioDeviceCallback nicht registrierbar", t)
        }
    }

    /** Mehrere Geraete-Events in kurzer Folge (z. B. USB-DAC) zu einem Durchlauf zusammenfassen. */
    private fun scheduleOutputChanged(why: String) {
        pendingWhy = why
        main.removeCallbacks(outputChangedRunnable)
        main.postDelayed(outputChangedRunnable, 400)
    }

    /**
     * Wurde der Plan (Rate/Float) geaendert, der Sink laeuft aber noch mit dem alten Format, wird er neu aufgebaut.
     * Position und Queue bleiben erhalten. Ohne Aenderung passiert nichts (kein unnoetiger Aussetzer).
     */
    private fun restartSinkIfPlanChanged() {
        try {
            val p = player ?: return
            val proc = Engine.proc
            val src = proc.configuredInRateHz
            if (src <= 0 || p.mediaItemCount == 0) return // Sink wurde noch nie konfiguriert: beim ersten Titel wirkt der Plan ohnehin
            val rate = try { proc.rateResolver?.invoke(src) ?: proc.targetSampleRate } catch (_: Throwable) { proc.targetSampleRate }
            val plannedRate = if (rate in 44100..384000) rate else src
            val plannedFloat = proc.preferFloatSink && proc.floatOutput
            if (plannedRate == proc.offeredOutRateHz && plannedFloat == proc.offeredOutFloat) return
            Log.i(TAG, "Hi-Res-Plan geaendert: ${proc.offeredOutRateHz}Hz/float=${proc.offeredOutFloat} -> ${plannedRate}Hz/float=$plannedFloat - Sink neu")
            val wasPlaying = p.playWhenReady
            val idx = p.currentMediaItemIndex
            val pos = p.currentPosition
            p.stop()
            p.prepare()
            p.seekTo(idx, pos)
            p.playWhenReady = wasPlaying
        } catch (t: Throwable) {
            Log.w(TAG, "Sink-Neuaufbau fehlgeschlagen", t)
        }
    }

    /** OutputEngine + Legacy-HiRes-Store anwenden. */
    private fun applyHiResPreference() {
        try {
            val trackHz = Engine.proc.trackSampleRateHz
            com.mp.player.audio.OutputEngine.apply(this, trackHz)
            HiRes.applyToEngine(this, Store(this), reconfigure = false)
        } catch (e: Throwable) {
            Log.w(TAG, "Hi-Res-Präferenz nicht anwendbar", e)
        }
    }

    private fun handleError(error: PlaybackException) {
        Log.w(TAG, "Player-Fehler ${error.errorCodeName}", error)
        val p = player ?: return
        try {
            val n = p.mediaItemCount
            if (n == 0) return
            if (++consecutiveErrors > MAX_CONSECUTIVE_ERRORS) {
                p.pause() // Endlosschleife bei lauter kaputten Titeln verhindern
                return
            }
            val sinkError = error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
            if (sinkError) {
                com.mp.player.audio.OutputEngine.fallbackToSafe16(this@PlayerService, error.errorCodeName)
                Engine.proc.floatOutput = false
                Engine.proc.preferFloatSink = false
                if (Engine.proc.targetSampleRate != 0) {
                    Log.i(TAG, "AudioTrack lehnt ${Engine.proc.targetSampleRate} Hz ab → Auto-Rate")
                    Engine.proc.targetSampleRate = 0
                }
                p.prepare()
                return
            }
            // Datei geloescht/nicht zugreifbar/defekt: nur aus der Queue nehmen (Datei bleibt unangetastet)
            val idx = p.currentMediaItemIndex
            if (idx in 0 until n) p.removeMediaItem(idx)
            if (p.mediaItemCount > 0) p.prepare()
        } catch (t: Throwable) {
            Log.w(TAG, "Fehlerbehandlung fehlgeschlagen", t)
        }
    }

    // ------------------------------------------------------------------
    // Speichern / Wiederherstellen
    // ------------------------------------------------------------------

    private fun scheduleQueueSave() {
        if (restoring) return
        main.removeCallbacks(saveQueueRunnable)
        main.postDelayed(saveQueueRunnable, 400)
    }

    private fun saveQueueNow() {
        val p = player ?: return
        if (restoring) return
        try {
            val items = (0 until p.mediaItemCount).map { MediaItems.toSaved(p.getMediaItemAt(it)) }
            store.saveQueueAsync(items)
            saveState(false)
        } catch (t: Throwable) {
            Log.w(TAG, "Queue speichern fehlgeschlagen", t)
        }
    }

    private fun refreshWidget() {
        try { PlayerWidget.requestUpdate(this) } catch (_: Exception) {}
    }

    private fun saveState(blocking: Boolean) {
        val p = player ?: return
        if (restoring) return
        try {
            val ended = p.playbackState == Player.STATE_ENDED
            val s = SavedState(
                mediaId = p.currentMediaItem?.mediaId,
                index = p.currentMediaItemIndex.coerceAtLeast(0),
                positionMs = if (ended) 0L else p.currentPosition.coerceAtLeast(0L),
                wasPlaying = p.playWhenReady && !ended,
                repeatMode = p.repeatMode,
                shuffle = p.shuffleModeEnabled
            )
            if (blocking) store.saveStateBlocking(s) else store.saveStateAsync(s)
        } catch (t: Throwable) {
            Log.w(TAG, "Zustand speichern fehlgeschlagen", t)
        }
    }

    private fun readable(uriStr: String): Boolean = try {
        contentResolver.query(Uri.parse(uriStr), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { it.moveToFirst() } ?: false
    } catch (e: Exception) {
        false // geloescht oder keine Berechtigung mehr
    }

    /** Laedt den gespeicherten Stand im Hintergrund, prueft die Dateien und setzt ihn dann auf dem Main-Thread. */
    private fun restoreAsync() {
        Thread({
            var saved: SavedPlayback? = null
            var valid: List<SavedItem> = emptyList()
            try {
                saved = store.load()
                valid = saved?.items?.filter { readable(it.uri) } ?: emptyList()
            } catch (t: Throwable) {
                Log.w(TAG, "Wiederherstellung: Lesen fehlgeschlagen", t)
            }
            main.post { applyRestore(saved, valid) }
        }, "playback-restore").start()
    }

    private fun applyRestore(saved: SavedPlayback?, valid: List<SavedItem>) {
        val p = player
        try {
            if (p != null && saved != null && p.mediaItemCount == 0) {
                val s = saved.state
                p.repeatMode = s.repeatMode
                p.shuffleModeEnabled = s.shuffle
                if (valid.isNotEmpty()) {
                    val byId = valid.indexOfFirst { it.uri == s.mediaId }
                    val idx = if (byId >= 0) byId else s.index.coerceIn(0, valid.size - 1)
                    // Position nur uebernehmen, wenn genau der gespeicherte Titel noch existiert
                    val pos = if (byId >= 0) s.positionMs.coerceAtLeast(0L) else 0L
                    p.setMediaItems(valid.map { MediaItems.from(it) }, idx, pos)
                    // bewusst NICHT automatisch abspielen (Android 12+ verbietet das Starten aus dem
                    // Hintergrund, und ungewollter Ton nach einem Neustart waere stoerend)
                    p.playWhenReady = false
                    p.prepare()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Wiederherstellung fehlgeschlagen", t)
        } finally {
            restoring = false
            saveQueueNow() // schreibt die bereinigte Queue (ohne geloeschte Dateien) zurueck
        }
    }

    // ------------------------------------------------------------------

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveState(true)
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) stopSelf()
    }

    override fun onDestroy() {
        try { saveState(true) } catch (ignored: Throwable) {}
        main.removeCallbacksAndMessages(null)
        SleepTimer.cancel()
        CallDucking.detach()
        AudioDiagnostics.detach()
        com.mp.player.audio.OutputEngine.planChangedListener = null
        try { deviceCallback?.let { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(it) } } catch (_: Throwable) {}
        deviceCallback = null
        playerRef = null
        refreshReplayGain = null
        session?.run {
            player.release()
            release()
        }
        session = null
        player = null
        super.onDestroy()
    }
}
