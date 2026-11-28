package com.opencloudgaming.opennow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalLaunchSettingsTest {
    private val saved = StreamSettings(resolution = "1920x1080", fps = 60, maxBitrateMbps = 75, codec = VideoCodec.H264)

    @Test fun launchResolutionReplacesSavedAspectInBothDirections() {
        val wide = saved.copy(resolution = "1920x1200", aspectRatio = "16:10")
        val requested16x9 = ExternalLaunchSettings.apply(wide, "2560x1440", "30", "70", null, null)!!
        assertEquals("16:9", requested16x9.aspectRatio)
        assertEquals("2560x1440", normalizeStreamResolutionForAspect(requested16x9.resolution, requested16x9.aspectRatio))
        val requested16x10 = ExternalLaunchSettings.apply(saved, "1920x1200", "90", "80", null, null)!!
        assertEquals("16:10", requested16x10.aspectRatio)
        assertEquals("1920x1200", normalizeStreamResolutionForAspect(requested16x10.resolution, requested16x10.aspectRatio))
        assertEquals("16:10", wide.aspectRatio)
    }

    @Test fun validValuesOverrideOnlyWhatIsGiven() {
        val result = ExternalLaunchSettings.apply(saved, "2560x1440", "120", null, "av1", null)!!
        assertEquals("2560x1440", result.resolution)
        assertEquals(120, result.fps)
        assertEquals(75, result.maxBitrateMbps)
        assertEquals(VideoCodec.AV1, result.codec)
        assertEquals(saved.hdrEnabled, result.hdrEnabled)
    }

    @Test fun invalidOrMissingValuesKeepTheSavedSettings() {
        assertNull(ExternalLaunchSettings.apply(saved, "huge", "999", "1", "vp9", "maybe"))
        assertNull(ExternalLaunchSettings.apply(saved, null, null, null, null, null))
        assertEquals(VideoCodec.H265, ExternalLaunchSettings.apply(saved, null, null, null, "HEVC", null)!!.codec)
        assertEquals(true, ExternalLaunchSettings.apply(saved, null, null, null, null, "on")!!.hdrEnabled)
    }
}
