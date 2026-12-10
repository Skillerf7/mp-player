package com.mp.player.audio

import androidx.media3.common.C
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/**
 * Liefert den IST-Zustand des Ausgangs: Media3 meldet hier, mit welcher Rate/Encoding der AudioTrack
 * wirklich geoeffnet wurde. Nur diese Werte gelten als "tatsaechlich konfiguriert" - alles andere ist Plan.
 * (Bewusst eigene Datei: haengt als einziges an AnalyticsListener/AudioTrackConfig.)
 */
class HiResSinkListener : AnalyticsListener {

    override fun onAudioTrackInitialized(
        eventTime: AnalyticsListener.EventTime,
        audioTrackConfig: AudioSink.AudioTrackConfig
    ) {
        HiResTruth.onTrackInitialized(
            TrackInitFact(
                sampleRateHz = audioTrackConfig.sampleRate,
                isFloat = audioTrackConfig.encoding == C.ENCODING_PCM_FLOAT,
                encodingLabel = encodingLabel(audioTrackConfig.encoding),
                bufferBytes = audioTrackConfig.bufferSize,
                offload = audioTrackConfig.offload
            )
        )
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        HiResTruth.onSinkError(audioSinkError.javaClass.simpleName + ": " + (audioSinkError.message ?: "").take(80))
    }

    private fun encodingLabel(enc: Int): String = when (enc) {
        C.ENCODING_PCM_16BIT -> "PCM 16 Bit"
        C.ENCODING_PCM_24BIT -> "PCM 24 Bit"
        C.ENCODING_PCM_32BIT -> "PCM 32 Bit"
        C.ENCODING_PCM_FLOAT -> "PCM Float32"
        else -> "Encoding $enc"
    }
}
