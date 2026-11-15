package app.farsnap.camera

import app.farsnap.link.StreamStats

/**
 * Picks preview resolution + JPEG quality from how fast the link moves frames.
 *
 * Signal: mean round-trip time per ~1 s window (frame sent → ack). With only a couple of frames in
 * flight there is no queue to hide in, so RTT is essentially "transfer time of one frame": big
 * frames on a slow link show up as high RTT. Delivered fps is reported but not used to decide; it
 * also drops when the camera slows down in dim light, which isn't the link's fault.
 * Bad windows step down at once; it takes several good windows in a row to step back up.
 */
class AdaptiveQuality(private val startLevel: Int = 2) {
    data class Level(val maxSide: Int, val jpegQuality: Int)

    val levels = listOf(
        Level(1280, 80),
        Level(960, 75),
        Level(800, 70),
        Level(640, 65),
        Level(480, 55),
        Level(320, 45),
    )

    @Volatile
    var level: Level = levels[startLevel]
        private set

    private var index = startLevel
    private val sentAt = HashMap<Int, Long>()
    private var windowStart = NO_WINDOW
    private var acks = 0
    private var rttSum = 0L
    private var goodWindows = 0
    private var lastWidth = 0
    private var lastHeight = 0

    /** New connection: forget the old link and start from the middle again. */
    @Synchronized
    fun reset() {
        index = startLevel
        level = levels[startLevel]
        sentAt.clear()
        windowStart = NO_WINDOW
        acks = 0
        rttSum = 0L
        goodWindows = 0
    }

    /**
     * Preview was paused and resumed (remote app was hidden). Frames acked after a pause measure the
     * pause, not the link, so drop the samples but keep the current level.
     */
    @Synchronized
    fun restartWindow() {
        sentAt.clear()
        windowStart = NO_WINDOW
        acks = 0
        rttSum = 0L
    }

    @Synchronized
    fun onSent(seq: Int, width: Int, height: Int, nowMs: Long) {
        sentAt[seq] = nowMs
        lastWidth = width
        lastHeight = height
        if (windowStart == NO_WINDOW) windowStart = nowMs
    }

    /** Returns stats once per window (about a second), after adjusting the level. */
    @Synchronized
    fun onAck(seq: Int, nowMs: Long): StreamStats? {
        val sent = sentAt.remove(seq) ?: return null
        acks++
        rttSum += nowMs - sent
        val elapsed = nowMs - windowStart
        if (elapsed < WINDOW_MS) return null

        val fps = acks * 1000f / elapsed
        val rtt = (rttSum / acks).toInt()
        when {
            rtt > BAD_RTT_MS -> {
                goodWindows = 0
                if (index < levels.lastIndex) index++
            }
            rtt < GOOD_RTT_MS -> {
                if (++goodWindows >= GOOD_WINDOWS_TO_STEP_UP && index > 0) {
                    index--
                    goodWindows = 0
                }
            }
            else -> goodWindows = 0
        }
        level = levels[index]
        windowStart = nowMs
        acks = 0
        rttSum = 0L
        return StreamStats(
            level = levels.lastIndex - index, // 0 = lowest, so higher reads as better on the wire.
            levels = levels.size,
            width = lastWidth,
            height = lastHeight,
            fps = fps,
            rttMs = rtt,
        )
    }

    private companion object {
        const val NO_WINDOW = -1L
        const val WINDOW_MS = 1_000L
        const val BAD_RTT_MS = 250
        const val GOOD_RTT_MS = 120
        const val GOOD_WINDOWS_TO_STEP_UP = 3
    }
}
