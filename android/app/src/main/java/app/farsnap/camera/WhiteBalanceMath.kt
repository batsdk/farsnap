package app.farsnap.camera

import kotlin.math.exp

/**
 * Custom white balance (Kelvin + tint) from the sensor's DNG-style calibration, pure so it runs on the JVM.
 *
 * [kelvin] is the light in the scene, as on a pro camera or in Lightroom: 3200 K makes tungsten light
 * look neutral, so lower values cool the picture and higher values warm it. Matrices are row-major 3x3.
 */
object WhiteBalanceMath {
    const val KELVIN_MIN = 2000
    const val KELVIN_MAX = 10000
    const val TINT_RANGE = 50

    /** One reference light: its colour temperature, its XYZ → camera matrix and its calibration (may be null). */
    class Reference(val kelvin: Double, val colorMatrix: DoubleArray, val calibration: DoubleArray?)

    /** Camera2 COLOR_CORRECTION_GAINS (R, G even, G odd, B) and COLOR_CORRECTION_TRANSFORM (camera → linear sRGB). */
    class Result(val gains: FloatArray, val transform: FloatArray)

    /**
     * [tint] is -[TINT_RANGE] (green) to +[TINT_RANGE] (magenta). Returns null if the matrices can't be
     * inverted (bad calibration data), so the caller falls back to auto.
     */
    fun compute(kelvin: Int, tint: Int, ref1: Reference, ref2: Reference?): Result? {
        val t = kelvin.toDouble().coerceIn(KELVIN_MIN.toDouble(), KELVIN_MAX.toDouble())
        val white = xyToXyz(planckianXy(t))

        // DNG interpolates the two calibrations by inverse temperature.
        val cm = if (ref2 == null || ref1.kelvin == ref2.kelvin) {
            calibrated(ref1)
        } else {
            val w = ((1 / t - 1 / ref2.kelvin) / (1 / ref1.kelvin - 1 / ref2.kelvin)).coerceIn(0.0, 1.0)
            lerp(calibrated(ref2), calibrated(ref1), w)
        }

        // What a neutral surface under this light reads as on the sensor; the gains flatten it to grey.
        val neutral = mul(cm, white)
        if (neutral.any { it <= 1e-6 }) return null
        val green = exp(tint / TINT_RANGE.toDouble() * 0.3) // Positive tint = less green = more magenta.
        var r = neutral[1] / neutral[0]
        var g = 1 / green
        var b = neutral[1] / neutral[2]
        val lowest = minOf(r, g, b) // HALs expect gains >= 1.
        r /= lowest; g /= lowest; b /= lowest

        // Balanced camera RGB → raw camera RGB → XYZ under this light → adapted to D65 → linear sRGB.
        val camToXyz = invert(cm) ?: return null
        val unbalance = doubleArrayOf(1 / r, 0.0, 0.0, 0.0, 1 / g, 0.0, 0.0, 0.0, 1 / b)
        var transform = mul(XYZ_TO_SRGB, mul(bradford(white, D65), mul(camToXyz, unbalance)))
        // A balanced neutral should come out as equal RGB, at unit brightness on green.
        val outWhite = mul(transform, doubleArrayOf(1.0, 1.0, 1.0))
        if (outWhite[1] <= 1e-6) return null
        transform = transform.map { it / outWhite[1] }.toDoubleArray()

        return Result(floatArrayOf(r.toFloat(), g.toFloat(), g.toFloat(), b.toFloat()), transform.map { it.toFloat() }.toFloatArray())
    }

    /** Colour temperature of a DNG / Camera2 reference illuminant code, or null if unknown. */
    fun illuminantKelvin(code: Int): Double? = when (code) {
        1, 4, 9 -> 5500.0 // Daylight, flash, fine weather
        2, 14 -> 4150.0 // Fluorescent, cool white fluorescent
        3, 17 -> 2856.0 // Tungsten, standard A
        10 -> 6500.0 // Cloudy
        11 -> 7500.0 // Shade
        12 -> 6430.0 // Daylight fluorescent
        13 -> 5000.0 // Day white fluorescent
        15 -> 3450.0 // White fluorescent
        18 -> 4874.0 // Standard B
        19 -> 6774.0 // Standard C
        20 -> 5503.0 // D55
        21 -> 6504.0 // D65
        22 -> 7504.0 // D75
        23 -> 5003.0 // D50
        24 -> 3200.0 // ISO studio tungsten
        else -> null
    }

    /** CIE 1931 xy of a black body (Kim et al. cubic fit, 1667–25000 K). */
    internal fun planckianXy(t: Double): DoubleArray {
        val x = if (t <= 4000) {
            -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
        } else {
            -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        }
        val y = when {
            t <= 2222 -> -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
            t <= 4000 -> -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }
        return doubleArrayOf(x, y)
    }

    private fun xyToXyz(xy: DoubleArray) = doubleArrayOf(xy[0] / xy[1], 1.0, (1 - xy[0] - xy[1]) / xy[1])

    private fun calibrated(ref: Reference) = ref.calibration?.let { mul(it, ref.colorMatrix) } ?: ref.colorMatrix

    private fun bradford(from: DoubleArray, to: DoubleArray): DoubleArray {
        val src = mul(BRADFORD, from)
        val dst = mul(BRADFORD, to)
        val scale = doubleArrayOf(dst[0] / src[0], 0.0, 0.0, 0.0, dst[1] / src[1], 0.0, 0.0, 0.0, dst[2] / src[2])
        return mul(BRADFORD_INV, mul(scale, BRADFORD))
    }

    private fun lerp(a: DoubleArray, b: DoubleArray, w: Double) = DoubleArray(9) { a[it] + (b[it] - a[it]) * w }

    /** 3x3 · 3x3, or 3x3 · vector. */
    internal fun mul(a: DoubleArray, b: DoubleArray): DoubleArray =
        if (b.size == 3) {
            DoubleArray(3) { r -> a[r * 3] * b[0] + a[r * 3 + 1] * b[1] + a[r * 3 + 2] * b[2] }
        } else {
            DoubleArray(9) { i -> (0..2).sumOf { k -> a[i / 3 * 3 + k] * b[k * 3 + i % 3] } }
        }

    internal fun invert(m: DoubleArray): DoubleArray? {
        val (a, b, c, d, e) = m
        val f = m[5]; val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-9) return null
        return doubleArrayOf(
            e * i - f * h, c * h - b * i, b * f - c * e,
            f * g - d * i, a * i - c * g, c * d - a * f,
            d * h - e * g, b * g - a * h, a * e - b * d,
        ).map { it / det }.toDoubleArray()
    }

    private val D65 = doubleArrayOf(0.95047, 1.0, 1.08883)
    private val XYZ_TO_SRGB = doubleArrayOf(
        3.2404542, -1.5371385, -0.4985314,
        -0.9692660, 1.8760108, 0.0415560,
        0.0556434, -0.2040259, 1.0572252,
    )
    private val BRADFORD = doubleArrayOf(
        0.8951, 0.2664, -0.1614,
        -0.7502, 1.7135, 0.0367,
        0.0389, -0.0685, 1.0296,
    )
    private val BRADFORD_INV = invert(BRADFORD)!!
}
