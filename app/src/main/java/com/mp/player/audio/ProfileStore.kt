package com.mp.player.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object ProfileStore {
    private const val PREFS = "sp_hires_profiles_v2"
    private const val KEY = "profiles"
    private const val KEY_GLOBAL = "global_request"

    private fun defaults(): List<DeviceProfile> = listOf(
        DeviceProfile("cat_speaker", "Lautsprecher", OutputCategory.SPEAKER, buffer = BufferPreset.STABLE),
        DeviceProfile(
            "cat_wired", "Kabel-Kopfhörer", OutputCategory.WIRED,
            followTrackRate = true, format = PcmSampleFormat.PCM_16BIT, buffer = BufferPreset.NORMAL
        ),
        DeviceProfile(
            "cat_bt", "Bluetooth", OutputCategory.BLUETOOTH,
            format = PcmSampleFormat.PCM_16BIT, buffer = BufferPreset.STABLE
        ),
        DeviceProfile(
            "cat_usb", "USB-DAC", OutputCategory.USB,
            followTrackRate = true, bitPerfect = BitPerfectMode.HIGH_PRECISION,
            format = PcmSampleFormat.PCM_32BIT_FLOAT, buffer = BufferPreset.NORMAL
        ),
        DeviceProfile("cat_other", "Sonstiges", OutputCategory.OTHER)
    )

    fun all(ctx: Context): List<DeviceProfile> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return defaults()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<DeviceProfile>()
            for (i in 0 until arr.length()) out += fromJson(arr.getJSONObject(i))
            if (out.isEmpty()) defaults() else out
        } catch (_: Exception) {
            defaults()
        }
    }

    fun saveAll(ctx: Context, list: List<DeviceProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun upsert(ctx: Context, profile: DeviceProfile) {
        val list = all(ctx).toMutableList()
        val i = list.indexOfFirst { it.key == profile.key }
        if (i >= 0) list[i] = profile else list += profile
        saveAll(ctx, list)
    }

    /** Spezifisches Gerät oder Kategorie-Fallback. */
    fun resolveFor(ctx: Context, device: DeviceOutputCaps?): DeviceProfile {
        val list = all(ctx)
        if (device != null) {
            list.firstOrNull { it.matchDeviceId == device.deviceId }?.let { return it }
            list.firstOrNull {
                val m = it.matchProductContains
                !m.isNullOrBlank() && device.productName.contains(m, ignoreCase = true)
            }?.let { return it }
            list.firstOrNull { it.key.startsWith("cat_") && it.category == device.category }?.let { return it }
            list.firstOrNull { it.category == device.category }?.let { return it }
        }
        return list.firstOrNull { it.key == "cat_speaker" } ?: defaults().first()
    }

    fun saveGlobalOverrides(ctx: Context, follow: Boolean?, baseSync: Boolean?, bitPerfect: BitPerfectMode?) {
        val o = JSONObject()
        if (follow != null) o.put("follow", follow)
        if (baseSync != null) o.put("baseSync", baseSync)
        if (bitPerfect != null) o.put("bitPerfect", bitPerfect.name)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_GLOBAL, o.toString()).apply()
    }

    private fun toJson(p: DeviceProfile) = JSONObject().apply {
        put("key", p.key)
        put("label", p.label)
        put("category", p.category.name)
        put("matchProductContains", p.matchProductContains)
        put("matchDeviceId", p.matchDeviceId ?: -1)
        put("preferredDriver", p.preferredDriver.name)
        put("sampleRateHz", p.sampleRateHz)
        put("format", p.format.name)
        put("followTrackRate", p.followTrackRate)
        put("baseRateSync", p.baseRateSync)
        put("bitPerfect", p.bitPerfect.name)
        put("buffer", p.buffer.name)
        put("dvcRequested", p.dvcRequested)
    }

    private fun fromJson(o: JSONObject) = DeviceProfile(
        key = o.getString("key"),
        label = o.getString("label"),
        category = OutputCategory.valueOf(o.optString("category", "OTHER")),
        matchProductContains = o.optString("matchProductContains", null)?.takeIf { it.isNotBlank() && it != "null" },
        matchDeviceId = o.optInt("matchDeviceId", -1).takeIf { it >= 0 },
        preferredDriver = runCatching {
            OutputDriverKind.valueOf(o.optString("preferredDriver", "AUDIOTRACK"))
        }.getOrDefault(OutputDriverKind.AUDIOTRACK),
        sampleRateHz = o.optInt("sampleRateHz", 0),
        format = runCatching {
            PcmSampleFormat.valueOf(o.optString("format", "PCM_16BIT"))
        }.getOrDefault(PcmSampleFormat.PCM_16BIT),
        followTrackRate = o.optBoolean("followTrackRate", false),
        baseRateSync = o.optBoolean("baseRateSync", false),
        bitPerfect = runCatching {
            BitPerfectMode.valueOf(o.optString("bitPerfect", "OFF"))
        }.getOrDefault(BitPerfectMode.OFF),
        buffer = runCatching {
            BufferPreset.valueOf(o.optString("buffer", "STABLE"))
        }.getOrDefault(BufferPreset.STABLE),
        dvcRequested = o.optBoolean("dvcRequested", false)
    )
}
