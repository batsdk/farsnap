package app.farsnap.camera

import app.farsnap.link.VideoQuality
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure helpers for camera settings, shared by both phones' UI and unit-testable on the JVM. */
object CameraFormat {
    data class Dim(val width: Int, val height: Int) {
        val pixels: Long get() = width.toLong() * height
        override fun toString() = "${width}x$height"
    }

    fun parse(size: String?): Dim? {
        val (w, h) = size?.split('x')?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 2 } ?: return null
        return Dim(w, h)
    }

    /**
     * Photo sizes offered in the picker: those matching [ratio] (4:3 → 1.333, 16:9 → 1.778), one per
     * rounded megapixel count, largest first, at most [limit]. High-resolution sizes (e.g. 50 MP sensor
     * modes) come first when the phone exposes them.
     */
    fun resolutionOptions(normal: List<Dim>, highRes: List<Dim>, ratio: Float, limit: Int = 4): List<Dim> {
        fun matches(d: Dim) = abs(max(d.width, d.height).toFloat() / min(d.width, d.height) - ratio) < 0.03f
        return (highRes + normal)
            .filter(::matches)
            .sortedByDescending { it.pixels }
            .distinctBy { (it.pixels / 1_000_000.0).roundToInt() }
            .take(limit)
    }

    /** "12 MP", "8.3 MP" (one decimal under 10 MP). */
    fun megapixels(size: String): String {
        val d = parse(size) ?: return size
        val mp = d.pixels / 1_000_000.0
        return if (mp >= 9.95) "${mp.roundToInt()} MP" else String.format(Locale.US, "%.1f MP", mp)
    }

    /** [current] if [available] has it, else the next smaller size (the largest if none is smaller). */
    fun closestVideoQuality(current: String, available: List<String>): String {
        if (current in available) return current
        val rank = VideoQuality.all.indexOf(current)
        return available.firstOrNull { VideoQuality.all.indexOf(it) > rank } ?: available.first()
    }

    /** "4K", "1080p", "720p". */
    fun videoQuality(quality: String): String = if (quality == VideoQuality.UHD) "4K" else quality

    /** Photographer-style shutter label: "1/60", "1/4000", "0.5s". */
    fun shutter(ns: Long): String {
        val seconds = ns / 1e9
        return if (seconds >= 0.3) String.format(Locale.US, "%.1fs", seconds) else "1/${(1 / seconds).roundToInt()}"
    }

    /** Shutter sliders are logarithmic: 1/8000 → 1/2 s spans most of the travel evenly. */
    fun shutterToSlider(ns: Long, minNs: Long, maxNs: Long): Float =
        ((ln(ns.toDouble()) - ln(minNs.toDouble())) / (ln(maxNs.toDouble()) - ln(minNs.toDouble()))).toFloat().coerceIn(0f, 1f)

    fun sliderToShutter(t: Float, minNs: Long, maxNs: Long): Long =
        exp(ln(minNs.toDouble()) + t * (ln(maxNs.toDouble()) - ln(minNs.toDouble()))).toLong().coerceIn(minNs, maxNs)

    /** Focus label: 0 diopters is infinity; otherwise distance in cm/m. */
    fun focus(diopters: Float): String = when {
        diopters <= 0.05f -> "∞"
        1 / diopters >= 1f -> String.format(Locale.US, "%.1f m", 1 / diopters)
        else -> "${(100 / diopters).roundToInt()} cm"
    }

    /** Interval label: "5s", "1 min". */
    fun interval(seconds: Int): String = if (seconds % 60 == 0) "${seconds / 60} min" else "${seconds}s"

    /** Shot-count label; 0 means "until stopped". */
    fun shots(count: Int): String = if (count == 0) "∞" else count.toString()

    /** Progress pill: "Burst 3/10", "Interval 4/30 · next in 7s", "Interval 12 · next in 2s". */
    fun sequence(burst: Boolean, taken: Int, total: Int, nextShotIn: Int): String {
        val count = if (total == 0) "$taken" else "$taken/$total"
        val next = if (nextShotIn > 0) " · next in ${nextShotIn}s" else ""
        return (if (burst) "Burst " else "Interval ") + count + next
    }

    /** Recording time: "0:07", "12:34", "1:02:03". */
    fun duration(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** Camera phone health turns amber at or below these (battery only when not charging). */
    const val LOW_BATTERY = 15
    const val LOW_STORAGE_BYTES = 1_000_000_000L

    /** Free space: "850 MB", "4.2 GB", "112 GB" (decimal units, like the system's storage screen). */
    fun storage(bytes: Long): String {
        val gb = bytes / 1e9
        return when {
            gb >= 9.95 -> "${gb.roundToInt()} GB"
            gb >= 1 -> String.format(Locale.US, "%.1f GB", gb)
            else -> "${(bytes / 1e6).roundToInt()} MB"
        }
    }
}
