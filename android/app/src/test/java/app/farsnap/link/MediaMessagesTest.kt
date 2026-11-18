package app.farsnap.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MediaMessagesTest {
    @Test
    fun galleryMessagesRoundTrip() {
        val messages = listOf(
            MediaShot(1234L, "Farsnap_1.jpg", MediaKind.PHOTO, "AAEC"),
            MediaGet(1234L),
            MediaUnavailable(1234L),
            MediaBegin(7, MediaKind.VIDEO, "video/mp4", 99L, "Farsnap_2.mp4", shot = 55L, review = true),
        )
        messages.forEach { assertEquals(it, decodeControl(it.encode())) }
    }

    @Test
    fun mediaBeginFromAnOlderCameraIsASaveOnRemoteCopy() {
        val json = """{"t":"media.begin","transferId":3,"kind":"photo","mime":"image/jpeg","size":10,"name":"a.jpg","id":2}"""
        val begin = decodeControl(json.encodeToByteArray()) as MediaBegin
        assertEquals(0L, begin.shot)
        assertFalse(begin.review)
    }
}
