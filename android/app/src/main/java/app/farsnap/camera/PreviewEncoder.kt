package app.farsnap.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Turns camera frames into PREVIEW_FRAME payloads, reusing its bitmaps and buffer from frame to frame.
 * At up to 30 fps, fresh full-size copies per frame (convert, crop, scale, then two byte-array copies)
 * kept the garbage collector busy and the camera screen stuttered. Crop and scale are one bilinear draw,
 * the same filter createScaledBitmap used, so frames look the same. Not thread-safe; callers synchronize.
 */
class PreviewEncoder {
    class Encoded(val payload: ByteArray, val width: Int, val height: Int)

    private var source: Bitmap? = null
    private var scaled: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()
    private val out = PayloadStream()

    /** An RGBA ImageAnalysis frame, cropped to its viewport. Closes [image]. */
    fun encode(image: ImageProxy, seq: Int, maxSide: Int, quality: Int): Encoded {
        val rotation = image.imageInfo.rotationDegrees
        val crop = Rect(image.cropRect)
        val bitmap = image.use(::toBitmap)
        return encode(bitmap, crop, seq, rotation, mirror = false, maxSide, quality)
    }

    /** A frame that is already a bitmap (the viewfinder copy); [mirror] flips it left to right. */
    fun encode(bitmap: Bitmap, seq: Int, mirror: Boolean, maxSide: Int, quality: Int): Encoded =
        encode(bitmap, Rect(0, 0, bitmap.width, bitmap.height), seq, rotation = 0, mirror, maxSide, quality)

    private fun encode(bitmap: Bitmap, crop: Rect, seq: Int, rotation: Int, mirror: Boolean, maxSide: Int, quality: Int): Encoded {
        if (crop.isEmpty || !crop.intersect(0, 0, bitmap.width, bitmap.height)) crop.set(0, 0, bitmap.width, bitmap.height)
        val longSide = max(crop.width(), crop.height())
        val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
        val width = (crop.width() * scale).toInt()
        val height = (crop.height() * scale).toInt()
        val whole = crop.width() == bitmap.width && crop.height() == bitmap.height
        val frame = if (whole && scale == 1f && !mirror) {
            bitmap
        } else {
            reuse(scaled, width, height).also { target ->
                scaled = target
                dst.set(0, 0, width, height)
                Canvas(target).apply { if (mirror) scale(-1f, 1f, width / 2f, 0f) }.drawBitmap(bitmap, crop, dst, paint)
            }
        }
        out.begin(seq, rotation)
        frame.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Encoded(out.payload(), width, height)
    }

    /** Copies the RGBA pixels into a bitmap kept between frames; CameraX's toBitmap() makes a new one each time. */
    private fun toBitmap(image: ImageProxy): Bitmap {
        val plane = image.planes[0]
        if (image.format != PixelFormat.RGBA_8888 || plane.pixelStride != 4 || plane.rowStride != image.width * 4) {
            return image.toBitmap() // Padded rows: let CameraX unpack them.
        }
        return reuse(source, image.width, image.height).also {
            source = it
            plane.buffer.rewind()
            it.copyPixelsFromBuffer(plane.buffer)
        }
    }

    private fun reuse(bitmap: Bitmap?, width: Int, height: Int): Bitmap {
        if (bitmap != null && bitmap.width == width && bitmap.height == height) return bitmap
        bitmap?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    /** Keeps its buffer across frames and leaves room for the header (seq:4, rotation:2), so the JPEG needs one copy. */
    private class PayloadStream : ByteArrayOutputStream(256 * 1024) {
        fun begin(seq: Int, rotation: Int) {
            reset()
            ByteBuffer.wrap(buf, 0, HEADER).putInt(seq).putShort(rotation.toShort())
            count = HEADER
        }

        fun payload(): ByteArray = buf.copyOf(count)
    }

    private companion object {
        const val HEADER = 6
    }
}
