package app.farsnap.ui.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.exifinterface.media.ExifInterface

/** Gallery-sized pictures of saved shots. Blocking IO; null when the file can't be read. */
object MediaImages {
    const val THUMB_SIDE = 320

    /** Small preview of a photo or video, upright. */
    fun thumbnail(context: Context, uri: Uri, video: Boolean): Bitmap? = runCatching {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.authority == "media" ->
                context.contentResolver.loadThumbnail(uri, Size(THUMB_SIDE, THUMB_SIDE), null)
            video -> MediaMetadataRetriever().run {
                try {
                    setDataSource(context, uri)
                    getFrameAtTime(0)?.let { fit(it, THUMB_SIDE) }
                } finally {
                    release()
                }
            }
            else -> photo(context, uri, THUMB_SIDE)
        }
    }.getOrNull()

    /** A photo upright (EXIF rotation and mirroring applied), long side at most [maxSide]. */
    fun photo(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) }
        val matrix = Matrix()
        val scale = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale < 1f) matrix.setScale(scale, scale)
        if (exif != null) {
            matrix.postRotate(exif.rotationDegrees.toFloat())
            if (exif.isFlipped) matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }.getOrNull()

    private fun fit(bitmap: Bitmap, maxSide: Int): Bitmap {
        val scale = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
    }
}
