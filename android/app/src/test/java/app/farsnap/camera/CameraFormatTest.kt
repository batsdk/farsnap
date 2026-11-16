package app.farsnap.camera

import app.farsnap.camera.CameraFormat.Dim
import app.farsnap.link.CameraState
import app.farsnap.link.Drive
import app.farsnap.link.Mode
import app.farsnap.link.Ratio
import app.farsnap.link.VideoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraFormatTest {
    private val normal = listOf(Dim(4000, 3000), Dim(4000, 2252), Dim(3264, 2448), Dim(2560, 1440), Dim(1920, 1080), Dim(640, 480))

    @Test
    fun resolutionsMatchRatioLargestFirst() {
        val opts = CameraFormat.resolutionOptions(normal, emptyList(), 4f / 3f)
        assertEquals(listOf(Dim(4000, 3000), Dim(3264, 2448), Dim(640, 480)), opts)
    }

    @Test
    fun highResSensorModeIsOffered() {
        val opts = CameraFormat.resolutionOptions(normal, listOf(Dim(8160, 6120)), 4f / 3f)
        assertEquals(Dim(8160, 6120), opts.first())
    }

    @Test
    fun sixteenByNineToleratesOddHeights() {
        val opts = CameraFormat.resolutionOptions(normal, emptyList(), 16f / 9f)
        assertTrue(Dim(4000, 2252) in opts) // 1.776, not exactly 16:9
    }

    @Test
    fun oneSizePerMegapixelCount() {
        val opts = CameraFormat.resolutionOptions(listOf(Dim(4000, 3000), Dim(4032, 3024)), emptyList(), 4f / 3f)
        assertEquals(1, opts.size)
    }

    @Test
    fun labels() {
        assertEquals("12 MP", CameraFormat.megapixels("4000x3000"))
        assertEquals("8.0 MP", CameraFormat.megapixels("3264x2448"))
        assertEquals("1/60", CameraFormat.shutter(16_666_667))
        assertEquals("1/4000", CameraFormat.shutter(250_000))
        assertEquals("0.5s", CameraFormat.shutter(500_000_000))
        assertEquals("∞", CameraFormat.focus(0f))
        assertEquals("50 cm", CameraFormat.focus(2f))
        assertEquals("2.0 m", CameraFormat.focus(0.5f))
        assertNull(CameraFormat.parse("bad"))
    }

    @Test
    fun shutterSliderRoundTrips() {
        val min = 125_000L // 1/8000
        val max = 500_000_000L
        for (ns in listOf(min, 1_000_000L, 16_666_667L, max)) {
            val back = CameraFormat.sliderToShutter(CameraFormat.shutterToSlider(ns, min, max), min, max)
            assertEquals(ns.toDouble(), back.toDouble(), ns * 0.001)
        }
    }

    @Test
    fun sequenceLabels() {
        assertEquals("5s", CameraFormat.interval(5))
        assertEquals("1 min", CameraFormat.interval(60))
        assertEquals("∞", CameraFormat.shots(0))
        assertEquals("Burst 3/10", CameraFormat.sequence(burst = true, taken = 3, total = 10, nextShotIn = 0))
        assertEquals("Interval 4/30 · next in 7s", CameraFormat.sequence(burst = false, taken = 4, total = 30, nextShotIn = 7))
        assertEquals("Interval 12 · next in 2s", CameraFormat.sequence(burst = false, taken = 12, total = 0, nextShotIn = 2))
    }

    @Test
    fun burstFallsBackToSingleOutsidePhotoMode() {
        val photo = CameraState(drive = Drive.BURST)
        assertEquals(Drive.BURST, photo.effectiveDrive)
        assertEquals(Drive.SINGLE, photo.copy(mode = Mode.NIGHT).effectiveDrive)
        val interval = photo.copy(drive = Drive.INTERVAL, mode = Mode.NIGHT)
        assertEquals("Night time-lapse is allowed", Drive.INTERVAL, interval.effectiveDrive)
    }

    @Test
    fun videoRules() {
        assertEquals("0:07", CameraFormat.duration(7))
        assertEquals("12:34", CameraFormat.duration(754))
        assertEquals("1:02:03", CameraFormat.duration(3723))
        val video = CameraState(mode = Mode.VIDEO, ratio = Ratio.R4_3, drive = Drive.INTERVAL)
        assertEquals("Video is always 16:9", Ratio.R16_9, video.effectiveRatio)
        assertEquals("Shutter records; no drive", Drive.SINGLE, video.effectiveDrive)
    }

    @Test
    fun videoQualityKeepsOrStepsDown() {
        val noUhd = listOf(VideoQuality.FHD, VideoQuality.HD)
        assertEquals(VideoQuality.HD, CameraFormat.closestVideoQuality(VideoQuality.HD, noUhd))
        assertEquals("4K not here: next smaller", VideoQuality.FHD, CameraFormat.closestVideoQuality(VideoQuality.UHD, noUhd))
        assertEquals("Nothing smaller: largest", VideoQuality.UHD, CameraFormat.closestVideoQuality(VideoQuality.HD, listOf(VideoQuality.UHD)))
        assertEquals("4K", CameraFormat.videoQuality(VideoQuality.UHD))
        assertEquals("720p", CameraFormat.videoQuality(VideoQuality.HD))
    }
}
