package app.farsnap.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoveryTest {
    private val me = Identity("Flip", "cam-1")
    private val group = WifiDirectHost.Group("DIRECT-fs-Farsnap-1234", "secretpass12", "192.168.49.1")

    @Test
    fun directTxtRoundTrips() {
        val camera = NearbyCamera.fromDirectTxt(NearbyCamera.directTxt(me, 47820, group))!!
        assertEquals("cam-1", camera.id)
        assertEquals("Flip", camera.name)
        assertEquals(47820, camera.port)
        assertEquals(NearbyCamera.Direct("DIRECT-fs-Farsnap-1234", "secretpass12", "192.168.49.1"), camera.direct)
    }

    @Test
    fun directTxtRejectsOtherVersionsAndMissingFields() {
        val txt = NearbyCamera.directTxt(me, 47820, group)
        assertNull(NearbyCamera.fromDirectTxt(txt + ("v" to "99")))
        assertNull(NearbyCamera.fromDirectTxt(txt - "pass"))
        assertNull(NearbyCamera.fromDirectTxt(txt - "id"))
    }

    @Test
    fun mergeCombinesBothPathsPerCamera() {
        val lan = NearbyCamera("cam-1", "Flip", 47820, lanHosts = listOf("192.168.8.103"))
        val direct = NearbyCamera.fromDirectTxt(NearbyCamera.directTxt(me, 47820, group))!!
        val other = NearbyCamera("cam-2", "Alpha", 47820, lanHosts = listOf("192.168.8.50"))
        val merged = NearbyCamera.merge(listOf(lan, other), listOf(direct))
        assertEquals(listOf("Alpha", "Flip"), merged.map { it.name })
        val flip = merged.last()
        assertEquals(listOf("192.168.8.103"), flip.lanHosts)
        assertEquals(direct.direct, flip.direct)
    }

    @Test
    fun pairingPrefersSharedWifiOverJoiningTheGroup() {
        val both = NearbyCamera("cam-1", "Flip", 47820, listOf("192.168.8.103"), NearbyCamera.Direct("s", "p", "192.168.49.1"))
        val viaLan = both.pairingInfo("123456")
        assertEquals(listOf("192.168.8.103"), viaLan.hosts)
        assertNull(viaLan.ssid)
        val viaDirect = both.copy(lanHosts = emptyList()).pairingInfo("123456")
        assertEquals(listOf("192.168.49.1"), viaDirect.hosts)
        assertEquals("s", viaDirect.ssid)
        assertEquals("p", viaDirect.passphrase)
        assertEquals("123456", viaDirect.code)
    }
}
