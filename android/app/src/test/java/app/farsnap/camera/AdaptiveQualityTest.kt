package app.farsnap.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AdaptiveQualityTest {
    private var seq = 0

    /** Simulates one second: [fps] frames sent, each acked [rttMs] later. */
    private fun AdaptiveQuality.second(start: Long, fps: Int, rttMs: Long): Long {
        val gap = 1_000L / fps
        for (i in 0..fps) {
            val sent = start + i * gap
            onSent(++seq, 1280, 720, sent)
            onAck(seq, sent + rttMs)
        }
        return start + 1_000L + gap
    }

    @Test
    fun slowRoundTripsStepDownEverySecond() {
        val q = AdaptiveQuality(startLevel = 2)
        var t = 0L
        t = q.second(t, fps = 5, rttMs = 400)
        assertEquals(640, q.level.maxSide)
        t = q.second(t, fps = 5, rttMs = 400)
        assertEquals(480, q.level.maxSide)
        repeat(5) { t = q.second(t, fps = 5, rttMs = 400) }
        assertEquals("Stops at the lowest level", 320, q.level.maxSide)
    }

    @Test
    fun dimLightLowFpsIsNotPunished() {
        // Camera only makes 8 fps in the dark, but the link is quick.
        val q = AdaptiveQuality(startLevel = 2)
        var t = 0L
        repeat(3) { t = q.second(t, fps = 8, rttMs = 60) }
        assertEquals(960, q.level.maxSide)
    }

    @Test
    fun goodLinkStepsUpOnlyAfterThreeGoodSeconds() {
        val q = AdaptiveQuality(startLevel = 2)
        var t = 0L
        t = q.second(t, fps = 30, rttMs = 40)
        t = q.second(t, fps = 30, rttMs = 40)
        assertEquals("Two good seconds are not enough", 800, q.level.maxSide)
        t = q.second(t, fps = 30, rttMs = 40)
        assertEquals(960, q.level.maxSide)
    }

    @Test
    fun middlingLinkHoldsLevel() {
        val q = AdaptiveQuality(startLevel = 2)
        var t = 0L
        repeat(6) { t = q.second(t, fps = 15, rttMs = 200) }
        assertEquals(800, q.level.maxSide)
    }

    @Test
    fun pauseDoesNotCountAgainstTheLink() {
        val q = AdaptiveQuality(startLevel = 2)
        q.onSent(1, 1280, 720, 0) // In flight when the remote went to the background...
        q.restartWindow()
        q.onAck(1, 10_000) // ...acked 10 s later on resume: must not step down.
        q.second(10_000, fps = 30, rttMs = 40)
        assertEquals(800, q.level.maxSide)
    }

    @Test
    fun reportsStatsOncePerSecond() {
        val q = AdaptiveQuality()
        q.onSent(1, 1280, 720, 0)
        q.onSent(2, 1280, 720, 1_000)
        q.onAck(1, 50)
        val stats = q.onAck(2, 1_050)
        assertNotNull(stats)
        assertEquals("720p", stats!!.label)
    }
}
