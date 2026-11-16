package app.farsnap.link

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Frame types from docs/PROTOCOL.md §4. */
object FrameType {
    const val CONTROL = 0x01
    const val PREVIEW_FRAME = 0x02
    const val MEDIA_CHUNK = 0x03
    const val PING = 0x04
    const val PONG = 0x05
}

const val MAX_PAYLOAD = 4 shl 20

class Frame(val type: Int, val payload: ByteArray)

fun DataInputStream.readFrame(): Frame {
    val type = readUnsignedByte()
    val length = readInt()
    if (length !in 0..MAX_PAYLOAD) throw IOException("Frame too large: $length")
    val payload = ByteArray(length)
    readFully(payload)
    return Frame(type, payload)
}

fun DataOutputStream.writeFrame(type: Int, payload: ByteArray) {
    writeByte(type)
    writeInt(payload.size)
    write(payload)
    flush()
}

/** Lowercase hex, as `media.end` carries the sha256. */
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** MEDIA_CHUNK payload: transferId:4, offset:8, bytes. Part of a photo or video sent to the remote. */
class MediaChunk(val transferId: Int, val offset: Long, val bytes: ByteArray) {
    fun encode(): ByteArray = ByteBuffer.allocate(12 + bytes.size)
        .putInt(transferId)
        .putLong(offset)
        .put(bytes)
        .array()

    companion object {
        fun decode(payload: ByteArray): MediaChunk {
            val buf = ByteBuffer.wrap(payload)
            val id = buf.int
            val offset = buf.long
            return MediaChunk(id, offset, payload.copyOfRange(12, payload.size))
        }
    }
}

/** PREVIEW_FRAME payload: seq:4, rotation:2, JPEG bytes. */
class PreviewFrame(val seq: Int, val rotation: Int, val jpeg: ByteArray) {
    fun encode(): ByteArray = ByteBuffer.allocate(6 + jpeg.size)
        .putInt(seq)
        .putShort(rotation.toShort())
        .put(jpeg)
        .array()

    companion object {
        fun decode(payload: ByteArray): PreviewFrame {
            val buf = ByteBuffer.wrap(payload)
            val seq = buf.int
            val rotation = buf.short.toInt()
            return PreviewFrame(seq, rotation, payload.copyOfRange(6, payload.size))
        }
    }
}
