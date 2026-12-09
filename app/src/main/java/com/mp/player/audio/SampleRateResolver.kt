package com.mp.player.audio

/**
 * Deterministische Sample-Rate-Auflösung inkl. Base-Rate-Sync.
 * Keine stillen Sprünge 44.1 → 48 ohne Not.
 */
object SampleRateResolver {

    /**
     * @param trackHz Sample-Rate der Quelle (0 = unbekannt)
     * @param preferredHz Nutzer-/Profil-Wunsch (0 = auto)
     * @param supported Gerät/Treiber-Caps (leer = unbekannt → Wunsch oder Track erlauben)
     * @param followTrack Follow Track Sample Rate
     * @param baseRateSync Hochskalieren innerhalb der Familie
     */
    fun resolve(
        trackHz: Int,
        preferredHz: Int,
        supported: List<Int>,
        followTrack: Boolean,
        baseRateSync: Boolean
    ): ResolveResult {
        val desired = when {
            followTrack && trackHz >= 8000 -> trackHz
            preferredHz >= 8000 -> preferredHz
            trackHz >= 8000 -> trackHz
            else -> 0
        }
        if (desired == 0) {
            return ResolveResult(0, "auto/source", false)
        }
        if (supported.isEmpty()) {
            // Caps unbekannt – Wunsch durchreichen; Sink kann ablehnen und Fallback triggern
            return ResolveResult(desired, "caps_unknown_passthrough", false)
        }
        if (desired in supported) {
            if (baseRateSync) {
                val up = highestInFamily(desired, supported)
                if (up != desired) {
                    return ResolveResult(up, "base_rate_sync_up", true)
                }
            }
            return ResolveResult(desired, "exact", false)
        }
        // Nicht unterstützt: zuerst gleiche Familie (kein 44.1→48-Sprung wenn vermeidbar)
        val family = SampleRateTables.familyOf(desired)
        val inFamily = supported.filter { it in family }.sorted()
        if (inFamily.isNotEmpty()) {
            val best = inFamily.filter { it <= desired }.maxOrNull()
                ?: inFamily.minOrNull()!!
            return ResolveResult(best, "same_family_fallback", best != desired)
        }
        // Nur dann familienübergreifend
        val nearest = supported.minByOrNull { kotlin.math.abs(it - desired) } ?: 0
        return ResolveResult(nearest, "cross_family_fallback", true)
    }

    private fun highestInFamily(desired: Int, supported: List<Int>): Int {
        val family = SampleRateTables.familyOf(desired)
        return supported.filter { it in family && it >= desired }.maxOrNull() ?: desired
    }

    data class ResolveResult(
        val rateHz: Int,
        val reason: String,
        val converted: Boolean
    )
}
