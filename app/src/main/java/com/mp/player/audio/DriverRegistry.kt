package com.mp.player.audio

import android.content.Context
import android.media.AudioManager
import android.os.Build

/**
 * Welche Treiber sind **in diesem Build** real nutzbar?
 *
 * AUDIOTRACK: ja (Media3 DefaultAudioSink)
 * AAUDIO/OBOE/OPENSL/USB_EXCLUSIVE: Detection-Hinweise; ohne natives Modul nicht als aktiv auswählbar.
 */
object DriverRegistry {

    fun availableDrivers(context: Context): List<OutputDriverInfo> {
        val list = ArrayList<OutputDriverInfo>()
        list += OutputDriverInfo(
            kind = OutputDriverKind.AUDIOTRACK,
            available = true,
            reasonIfUnavailable = null,
            canExclusive = false,
            note = "Media3 DefaultAudioSink → Android AudioTrack. Mixer-Pfad; kein System-Exclusive."
        )
        // AAudio ab API 26 vorhanden, wird von Media3 intern ggf. genutzt – wir steuern es nicht direkt
        list += OutputDriverInfo(
            kind = OutputDriverKind.AAUDIO,
            available = Build.VERSION.SDK_INT >= 26,
            reasonIfUnavailable = if (Build.VERSION.SDK_INT < 26) "API < 26" else null,
            canExclusive = false,
            note = "Vom System/Media3 intern möglich; in diesem Build kein direkter AAudio-Sink-Selector."
        )
        list += OutputDriverInfo(
            kind = OutputDriverKind.OPENSL_ES,
            available = false,
            reasonIfUnavailable = "Kein OpenSL-ES-Backend in diesem APK",
            canExclusive = false,
            note = "Legacy. Nicht eingebunden."
        )
        list += OutputDriverInfo(
            kind = OutputDriverKind.OBOE,
            available = false,
            reasonIfUnavailable = "Kein Oboe/NDK-Modul in diesem APK",
            canExclusive = false,
            note = "Oboe würde AAudio/OpenSL abstrahieren. Erfordert natives .so + JNI."
        )
        list += OutputDriverInfo(
            kind = OutputDriverKind.USB_EXCLUSIVE,
            available = false,
            reasonIfUnavailable = "Kein USB-UAC-Exclusive-Treiber in diesem APK",
            canExclusive = false,
            note = "Echter Mixer-Bypass braucht nativen USB-Audio-Class-Host. " +
                "USB-DACs laufen über Android USB-Audio → AudioTrack (nicht exclusive)."
        )
        return list
    }

    fun selectableDriver(preferred: OutputDriverKind, context: Context): OutputDriverKind {
        val avail = availableDrivers(context).filter { it.available }.map { it.kind }
        if (preferred in avail) return preferred
        return OutputDriverKind.AUDIOTRACK
    }
}
