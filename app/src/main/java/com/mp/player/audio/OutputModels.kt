package com.mp.player.audio

/**
 * Poweramp-orientiertes Hi-Res-Modell: angeforderte vs. tatsächliche Parameter getrennt.
 * Keine erfundenen Caps – [actual*] nur setzen, wenn gemessen/vom System bestätigt.
 */

enum class OutputCategory {
    SPEAKER,
    WIRED,
    BLUETOOTH,
    USB,
    NETWORK,
    OTHER
}

enum class OutputDriverKind {
    /** Android AudioTrack über Media3 DefaultAudioSink (immer verfügbar). */
    AUDIOTRACK,
    /** AAudio, falls über Oboe/Media3-Pfad verfügbar – hier: erkannt, nicht eigenständig. */
    AAUDIO,
    /** OpenSL ES – Legacy, nur als Capability-Hinweis. */
    OPENSL_ES,
    /** Oboe-Abstraktion – erfordert natives Modul; Status nur Detection. */
    OBOE,
    /** Eigener USB UAC Exclusive – nur wenn natives Modul vorhanden. */
    USB_EXCLUSIVE
}

enum class PcmSampleFormat {
    PCM_16BIT,
    PCM_24BIT_PACKED,
    PCM_24_IN_32,
    PCM_32BIT_INT,
    PCM_32BIT_FLOAT
}

enum class BitPerfectMode {
    OFF,
    /** Interne Double-Pipeline, EQ erlaubt */
    HIGH_PRECISION,
    /** Follow track rate, minimale Verarbeitung */
    FOLLOW_TRACK,
    /** Kein EQ/Reverb/Limiter/ReplayGain/Crossfade; kein unnötiges Resample */
    STRICT
}

enum class BufferPreset {
    LOW_LATENCY,
    NORMAL,
    STABLE
}

data class OutputDriverInfo(
    val kind: OutputDriverKind,
    val available: Boolean,
    val reasonIfUnavailable: String?,
    val canExclusive: Boolean,
    val note: String
)

data class DeviceOutputCaps(
    val deviceId: Int,
    val productName: String,
    val category: OutputCategory,
    val typeConstant: Int,
    val sampleRatesHz: List<Int>,
    val encodings: List<Int>,
    val channelCounts: List<Int>,
    val supportsFloat: Boolean,
    val supports24Bit: Boolean,
    val supports32Bit: Boolean,
    val isBluetooth: Boolean,
    val isUsb: Boolean,
    val isWired: Boolean,
    /** true nur wenn rates>48k oder bits>16 und wired/usb – nie für reines BT behaupten */
    val hiResLikely: Boolean
)

data class OutputRequest(
    val driver: OutputDriverKind,
    val sampleRateHz: Int,          // 0 = source / auto
    val format: PcmSampleFormat,
    val followTrackRate: Boolean,
    val baseRateSync: Boolean,
    val bitPerfect: BitPerfectMode,
    val buffer: BufferPreset,
    val dvcRequested: Boolean
)

/**
 * Session-Wahrheit: was angefragt wurde vs. was der Sink/DSP wirklich nutzt.
 */
data class OutputSessionInfo(
    val request: OutputRequest,
    val activeDevice: DeviceOutputCaps?,
    val activeDriver: OutputDriverKind,
    val exclusiveAchieved: Boolean,
    val requestedSampleRateHz: Int,
    val actualDspTargetRateHz: Int,
    val actualSinkEncodingLabel: String,
    val floatSinkEnabled: Boolean,
    val bitPerfectStrictActive: Boolean,
    val dspBypassed: Boolean,
    val notes: List<String>,
    val bluetoothCodecHint: String?
)

data class DeviceProfile(
    val key: String,
    val label: String,
    val category: OutputCategory,
    /** Match: product name contains, or exact deviceId, or category fallback */
    val matchProductContains: String? = null,
    val matchDeviceId: Int? = null,
    val preferredDriver: OutputDriverKind = OutputDriverKind.AUDIOTRACK,
    val sampleRateHz: Int = 0,
    val format: PcmSampleFormat = PcmSampleFormat.PCM_16BIT,
    val followTrackRate: Boolean = false,
    val baseRateSync: Boolean = false,
    val bitPerfect: BitPerfectMode = BitPerfectMode.OFF,
    val buffer: BufferPreset = BufferPreset.STABLE,
    val dvcRequested: Boolean = false
)

object SampleRateTables {
    val ALL = listOf(
        44100, 48000, 88200, 96000, 176400, 192000,
        352800, 384000, 705600, 768000
    )
    val FAMILY_441 = listOf(44100, 88200, 176400, 352800, 705600)
    val FAMILY_48 = listOf(48000, 96000, 192000, 384000, 768000)

    fun familyOf(hz: Int): List<Int> =
        if (hz % 48000 == 0 || hz == 48000) FAMILY_48 else FAMILY_441
}
