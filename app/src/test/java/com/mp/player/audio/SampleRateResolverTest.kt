package com.mp.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleRateResolverTest {

    @Test
    fun exactMatch() {
        val r = SampleRateResolver.resolve(44100, 0, listOf(44100, 48000, 96000), followTrack = true, baseRateSync = false)
        assertEquals(44100, r.rateHz)
        assertEquals("exact", r.reason)
        assertFalse(r.converted)
    }

    @Test
    fun baseRateSyncUpsWithinFamily() {
        val r = SampleRateResolver.resolve(
            44100, 0, listOf(44100, 88200, 176400, 48000),
            followTrack = true, baseRateSync = true
        )
        assertEquals(176400, r.rateHz)
        assertTrue(r.reason.contains("base_rate"))
    }

    @Test
    fun prefersSameFamilyOverCross() {
        val r = SampleRateResolver.resolve(
            44100, 0, listOf(48000, 96000, 88200),
            followTrack = true, baseRateSync = false
        )
        assertEquals(88200, r.rateHz)
        assertEquals("same_family_fallback", r.reason)
    }

    @Test
    fun crossFamilyOnlyWhenNeeded() {
        val r = SampleRateResolver.resolve(
            44100, 0, listOf(48000, 96000),
            followTrack = true, baseRateSync = false
        )
        assertEquals(48000, r.rateHz)
        assertEquals("cross_family_fallback", r.reason)
    }

    @Test
    fun preferredWhenNotFollow() {
        val r = SampleRateResolver.resolve(
            44100, 96000, listOf(44100, 48000, 96000),
            followTrack = false, baseRateSync = false
        )
        assertEquals(96000, r.rateHz)
    }

    @Test
    fun autoWhenUnknown() {
        val r = SampleRateResolver.resolve(0, 0, emptyList(), followTrack = true, baseRateSync = false)
        assertEquals(0, r.rateHz)
    }

    @Test
    fun bitPerfectModesDistinct() {
        assertTrue(BitPerfectMode.STRICT != BitPerfectMode.OFF)
        assertTrue(BitPerfectMode.FOLLOW_TRACK != BitPerfectMode.HIGH_PRECISION)
    }
}
