package com.mp.player

import com.mp.player.audio.DeviceProfile
import com.mp.player.audio.HiResFacts
import com.mp.player.audio.HiResPhase
import com.mp.player.audio.HiResTruth
import com.mp.player.audio.OutputCategory
import com.mp.player.audio.OutputEngine
import com.mp.player.audio.PcmSampleFormat
import com.mp.player.audio.TrackInitFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Hi-Res-Reparatur: Einstellungen erreichen die Engine, und der Status behauptet nie mehr als bekannt ist. */
class HiResRepairTest {

    private val base = DeviceProfile("cat_speaker", "Lautsprecher", OutputCategory.SPEAKER)

    // ---- Einstellungen "Hi-Res / Ausgabe" fliessen in die Engine ----

    @Test fun hiresModeAppliesRateAndBitDepthFromSettings() {
        val p = OutputEngine.effectiveProfile(base, "OUTPUT_HIRES", 96000, 32)
        assertEquals(96000, p.sampleRateHz)
        assertEquals(PcmSampleFormat.PCM_32BIT_FLOAT, p.format)
    }

    @Test fun hiresModeKeepsProfileRateWhenSettingIsAuto() {
        val withRate = base.copy(sampleRateHz = 48000)
        val p = OutputEngine.effectiveProfile(withRate, "OUTPUT_HIRES", 0, 24)
        assertEquals(48000, p.sampleRateHz)
        assertEquals(PcmSampleFormat.PCM_24_IN_32, p.format)
    }

    @Test fun sixteenBitSettingGivesStandardFormat() {
        assertEquals(PcmSampleFormat.PCM_16BIT, OutputEngine.effectiveProfile(base, "OUTPUT_HIRES", 0, 16).format)
    }

    @Test fun standardModeSwitchesHiResOff() {
        val usb = base.copy(sampleRateHz = 192000, format = PcmSampleFormat.PCM_32BIT_FLOAT, followTrackRate = true)
        val p = OutputEngine.effectiveProfile(usb, "OUTPUT_STANDARD", 96000, 32)
        assertEquals(0, p.sampleRateHz)
        assertEquals(PcmSampleFormat.PCM_16BIT, p.format)
        assertEquals(false, p.followTrackRate)
    }

    @Test fun autoModeLeavesDeviceProfileAlone() {
        val usb = base.copy(sampleRateHz = 192000, format = PcmSampleFormat.PCM_32BIT_FLOAT)
        assertEquals(usb, OutputEngine.effectiveProfile(usb, "OUTPUT_AUTO", 44100, 16))
    }

    // ---- Status: angefordert / initialisiert / aktiv werden nicht verwechselt ----

    private fun facts(
        requested: Boolean = true, rate: Int = 96000, float: Boolean = true,
        probeFailed: Boolean = false, fallback: String? = null,
        configured: Boolean = false, offeredRate: Int = 0, offeredFloat: Boolean = false,
        track: TrackInitFact? = null, error: String? = null
    ) = HiResFacts(requested, rate, float, probeFailed, fallback, configured, offeredRate, offeredFloat, track, error)

    private fun track(rate: Int, float: Boolean) = TrackInitFact(rate, float, if (float) "PCM Float32" else "PCM 16 Bit", 8192, false)

    @Test fun notRequestedIsDisabled() {
        assertEquals(HiResPhase.DISABLED, HiResTruth.derivePhase(facts(requested = false)))
    }

    @Test fun requestedWithoutAnyPlaybackIsOnlyRequested() {
        assertEquals(HiResPhase.REQUESTED, HiResTruth.derivePhase(facts()))
    }

    @Test fun dspConfiguredButNoTrackReportedYetIsInitializingNeverActive() {
        val ph = HiResTruth.derivePhase(facts(configured = true, offeredRate = 96000, offeredFloat = true))
        assertEquals(HiResPhase.INITIALIZING, ph)
    }

    @Test fun activeOnlyWhenSinkReportsTheRequestedFormat() {
        val ph = HiResTruth.derivePhase(
            facts(configured = true, offeredRate = 96000, offeredFloat = true, track = track(96000, true))
        )
        assertEquals(HiResPhase.ACTIVE, ph)
    }

    @Test fun trackOpenedWithOtherFormatIsNotActive() {
        val ph = HiResTruth.derivePhase(
            facts(configured = true, offeredRate = 96000, offeredFloat = true, track = track(48000, false))
        )
        assertEquals(HiResPhase.INITIALIZED, ph)
        assertNotEquals(HiResPhase.ACTIVE, ph)
    }

    @Test fun planThatDegradedToStandardIsReportedAsStandard() {
        val ph = HiResTruth.derivePhase(
            facts(rate = 0, float = false, configured = true, offeredRate = 44100, offeredFloat = false, track = track(44100, false))
        )
        assertEquals(HiResPhase.STANDARD_ACTIVE, ph)
    }

    @Test fun fallbackErrorAndUnavailableWinOverActive() {
        val t = track(96000, true)
        assertEquals(HiResPhase.FALLBACK_ACTIVE, HiResTruth.derivePhase(facts(fallback = "AUDIO_TRACK_INIT_FAILED", track = t)))
        assertEquals(HiResPhase.FAILED, HiResTruth.derivePhase(facts(error = "WriteException", track = t)))
        assertEquals(HiResPhase.UNAVAILABLE, HiResTruth.derivePhase(facts(probeFailed = true, rate = 0, float = false)))
    }
}
