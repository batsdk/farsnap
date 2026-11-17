package app.farsnap.camera

import app.farsnap.camera.WhiteBalanceMath.Reference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteBalanceMathTest {
    // A made-up sensor: linear sRGB with weak red and blue, like real sensors (which need R/B gains > 1).
    private val xyzToSrgb = doubleArrayOf(
        3.2404542, -1.5371385, -0.4985314,
        -0.9692660, 1.8760108, 0.0415560,
        0.0556434, -0.2040259, 1.0572252,
    )
    private val sensor = WhiteBalanceMath.mul(doubleArrayOf(0.5, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.7), xyzToSrgb)
    private val daylight = Reference(6504.0, sensor, null)
    private val tungsten = Reference(2856.0, sensor, null)

    /** Grey under a [kelvin] light, through the gains and transform, comes out as equal R, G, B. */
    private fun assertNeutral(kelvin: Int) {
        val result = assertNotNull(WhiteBalanceMath.compute(kelvin, 0, daylight, tungsten))
        val xy = WhiteBalanceMath.planckianXy(kelvin.toDouble())
        val white = doubleArrayOf(xy[0] / xy[1], 1.0, (1 - xy[0] - xy[1]) / xy[1])
        val raw = WhiteBalanceMath.mul(sensor, white)
        val balanced = doubleArrayOf(raw[0] * result.gains[0], raw[1] * result.gains[1], raw[2] * result.gains[3])
        val out = WhiteBalanceMath.mul(result.transform.map { it.toDouble() }.toDoubleArray(), balanced)
        assertEquals(out[1], out[0], 1e-3)
        assertEquals(out[1], out[2], 1e-3)
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }

    @Test
    fun greyStaysGreyAcrossTheRange() {
        listOf(2000, 2856, 3200, 4500, 5500, 6504, 8000, 10000).forEach(::assertNeutral)
    }

    @Test
    fun gainsCompensateTheSensor() {
        val g = assertNotNull(WhiteBalanceMath.compute(6504, 0, daylight, tungsten)).gains
        assertTrue(g.all { it >= 1f })
        assertEquals(1f, g[1], 0.01f)
        assertTrue("red ${g[0]}", g[0] > 1.5f)
    }

    @Test
    fun lowerKelvinBoostsBlueOverRed() {
        val warm = assertNotNull(WhiteBalanceMath.compute(3000, 0, daylight, tungsten)).gains
        val cool = assertNotNull(WhiteBalanceMath.compute(7500, 0, daylight, tungsten)).gains
        assertTrue(warm[3] / warm[0] > cool[3] / cool[0])
    }

    @Test
    fun magentaTintCutsGreen() {
        val neutral = assertNotNull(WhiteBalanceMath.compute(5500, 0, daylight, tungsten)).gains
        val magenta = assertNotNull(WhiteBalanceMath.compute(5500, 30, daylight, tungsten)).gains
        assertTrue(magenta[1] / magenta[0] < neutral[1] / neutral[0])
    }

    @Test
    fun singleReferenceWorks() {
        assertNotNull(WhiteBalanceMath.compute(5000, 0, daylight, null))
        assertEquals(2856.0, WhiteBalanceMath.illuminantKelvin(17)!!, 0.0)
    }
}
