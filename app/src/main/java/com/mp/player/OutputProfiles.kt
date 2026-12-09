package com.mp.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.json.JSONObject

/**
 * Gerätespezifische Audio-Profile (Poweramp-Architekturprinzip).
 * Pro Ausgangskategorie (Speaker / Wired / BT / USB / Other) eigene Einstellungen.
 * Keine erfundenen Caps – unbekannte Geräte erben Kategorie-Defaults.
 */
data class OutputProfile(
    val key: String,
    val label: String,
    val category: Category,
    /** 0 = auto / follow track */
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 16,
    val followTrackRate: Boolean = false,
    val baseRateSync: Boolean = false,
    val bitPerfectMode: BitPerfectMode = BitPerfectMode.OFF,
    val dvcEnabled: Boolean = false,
    val eqPresetName: String? = null,
    val bufferBias: BufferBias = BufferBias.NORMAL
) {
    enum class Category { SPEAKER, WIRED, BLUETOOTH, USB, OTHER }
    enum class BitPerfectMode {
        /** DSP aktiv, Double-Pipeline intern */
        OFF,
        /** Interne Double-Pipeline, Gain/EQ erlaubt */
        HIGH_PRECISION,
        /** Follow track rate + minimale Verarbeitung */
        FOLLOW_TRACK,
        /** EQ/Limiter/Fade aus – nur Decoder + nötiges Resample wenn Caps es erzwingen */
        STRICT
    }
    enum class BufferBias { LOW_LATENCY, NORMAL, STABLE }
}

object OutputProfileStore {
    private const val PREFS = "sp_output_profiles"
    private const val KEY_JSON = "profiles_v1"
    private const val KEY_ACTIVE = "active_key"

    private val defaults = listOf(
        OutputProfile("speaker", "Lautsprecher", OutputProfile.Category.SPEAKER, bufferBias = OutputProfile.BufferBias.STABLE),
        OutputProfile("wired", "Kabel-Kopfhörer", OutputProfile.Category.WIRED, sampleRateHz = 0, followTrackRate = true),
        OutputProfile("bluetooth", "Bluetooth", OutputProfile.Category.BLUETOOTH, sampleRateHz = 0, bitDepth = 16, bufferBias = OutputProfile.BufferBias.STABLE),
        OutputProfile("usb", "USB-DAC", OutputProfile.Category.USB, followTrackRate = true, bitPerfectMode = OutputProfile.BitPerfectMode.HIGH_PRECISION),
        OutputProfile("other", "Sonstiger Ausgang", OutputProfile.Category.OTHER)
    )

    fun all(ctx: Context): List<OutputProfile> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, null)
        if (raw.isNullOrBlank()) return defaults
        return try {
            val arr = org.json.JSONArray(raw)
            val list = ArrayList<OutputProfile>()
            for (i in 0 until arr.length()) {
                list += fromJson(arr.getJSONObject(i))
            }
            if (list.isEmpty()) defaults else list
        } catch (_: Exception) {
            defaults
        }
    }

    fun save(ctx: Context, profiles: List<OutputProfile>) {
        val arr = org.json.JSONArray()
        profiles.forEach { arr.put(toJson(it)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_JSON, arr.toString())
            .apply()
    }

    fun update(ctx: Context, profile: OutputProfile) {
        val list = all(ctx).toMutableList()
        val idx = list.indexOfFirst { it.key == profile.key }
        if (idx >= 0) list[idx] = profile else list += profile
        save(ctx, list)
    }

    fun activeKey(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE, "speaker") ?: "speaker"

    fun setActiveKey(ctx: Context, key: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ACTIVE, key).apply()
    }

    fun resolveForDevice(ctx: Context, deviceType: Int?): OutputProfile {
        val cat = when (deviceType) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputProfile.Category.SPEAKER
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> OutputProfile.Category.WIRED
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> OutputProfile.Category.BLUETOOTH
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET -> OutputProfile.Category.USB
            else -> OutputProfile.Category.OTHER
        }
        return all(ctx).firstOrNull { it.category == cat } ?: defaults.first { it.category == cat }
    }

    /** Erkennt aktiven Ausgang und liefert passendes Profil. */
    fun resolveActive(ctx: Context): Pair<HiResCapabilities?, OutputProfile> {
        val caps = HiRes.activeOutput(ctx)
        val profile = resolveForDevice(ctx, caps?.deviceType)
        setActiveKey(ctx, profile.key)
        return caps to profile
    }

    private fun toJson(p: OutputProfile) = JSONObject().apply {
        put("key", p.key)
        put("label", p.label)
        put("category", p.category.name)
        put("sampleRateHz", p.sampleRateHz)
        put("bitDepth", p.bitDepth)
        put("followTrackRate", p.followTrackRate)
        put("baseRateSync", p.baseRateSync)
        put("bitPerfectMode", p.bitPerfectMode.name)
        put("dvcEnabled", p.dvcEnabled)
        put("eqPresetName", p.eqPresetName)
        put("bufferBias", p.bufferBias.name)
    }

    private fun fromJson(o: JSONObject) = OutputProfile(
        key = o.getString("key"),
        label = o.getString("label"),
        category = runCatching { OutputProfile.Category.valueOf(o.getString("category")) }
            .getOrDefault(OutputProfile.Category.OTHER),
        sampleRateHz = o.optInt("sampleRateHz", 0),
        bitDepth = o.optInt("bitDepth", 16),
        followTrackRate = o.optBoolean("followTrackRate", false),
        baseRateSync = o.optBoolean("baseRateSync", false),
        bitPerfectMode = runCatching {
            OutputProfile.BitPerfectMode.valueOf(o.optString("bitPerfectMode", "OFF"))
        }.getOrDefault(OutputProfile.BitPerfectMode.OFF),
        dvcEnabled = o.optBoolean("dvcEnabled", false),
        eqPresetName = o.optString("eqPresetName", null).takeIf { !it.isNullOrBlank() },
        bufferBias = runCatching {
            OutputProfile.BufferBias.valueOf(o.optString("bufferBias", "NORMAL"))
        }.getOrDefault(OutputProfile.BufferBias.NORMAL)
    )
}
