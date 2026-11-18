package app.farsnap.remote

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import app.farsnap.link.MediaBegin
import app.farsnap.link.MediaChunk
import app.farsnap.link.MediaEnd
import app.farsnap.link.MediaKind
import app.farsnap.link.toHex
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

private const val TAG = "FarsnapMedia"
private const val REVIEW_DIR = "review"

/** A photo or video arriving from the camera phone. */
data class TransferProgress(
    val name: String,
    val kind: String,
    val received: Long,
    val size: Long,
    val inRun: Boolean = false,
    val shot: Long = 0,
    /** Fetched for the gallery, not a Save-on-remote copy. */
    val review: Boolean = false,
) {
    val fraction: Float get() = if (size <= 0) 0f else (received.toFloat() / size).coerceIn(0f, 1f)
    val percent: Int get() = (fraction * 100).toInt()
}

/**
 * Remote side of a media transfer: writes chunks straight into a hidden gallery entry (same folders as
 * the camera: Pictures/Farsnap, Movies/Farsnap), hashes as it goes, and publishes the entry only when the
 * sha256 matches. Anything incomplete or corrupt is deleted. Call from one coroutine at a time; blocking IO.
 * Gallery fetches (`review`) go to a private cache folder instead, shared through a FileProvider.
 */
class MediaReceiver(private val context: Context) {
    private class Download(val begin: MediaBegin, val uri: Uri, val out: OutputStream, val file: File? = null) {
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
        var received = 0L
    }

    private val downloads = mutableMapOf<Int, Download>()

    /** Opens the gallery entry; false when it can't be created (no space, no storage permission before Android 10). */
    fun begin(msg: MediaBegin): Boolean {
        downloads.remove(msg.transferId)?.let(::discard) // A resend after a reconnect reuses nothing.
        if (msg.review) return beginReview(msg)
        val video = msg.kind == MediaKind.VIDEO
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, msg.name)
            put(MediaStore.MediaColumns.MIME_TYPE, msg.mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val root = if (video) "Movies/Farsnap" else "Pictures/Farsnap"
                put(MediaStore.MediaColumns.RELATIVE_PATH, root + (msg.folder?.let { "/$it" } ?: ""))
                put(MediaStore.MediaColumns.IS_PENDING, 1) // Hidden from the gallery until verified.
            }
        }
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return try {
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: return false
            val out = resolver.openOutputStream(uri) ?: run {
                resolver.delete(uri, null, null)
                return false
            }
            downloads[msg.transferId] = Download(msg, uri, out)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Can't save ${msg.name}", e)
            false
        }
    }

    private fun beginReview(msg: MediaBegin): Boolean = try {
        val dir = File(context.cacheDir, REVIEW_DIR).apply { mkdirs() }
        val file = File(dir, "${msg.shot}_" + msg.name.replace('/', '_'))
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        downloads[msg.transferId] = Download(msg, uri, file.outputStream(), file)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Can't cache ${msg.name}", e)
        false
    }

    /** Gallery fetches are only for this session: gone when the remote screen closes. */
    fun clearReviews() {
        File(context.cacheDir, REVIEW_DIR).deleteRecursively()
    }

    /** Returns progress, or null for a chunk of an unknown/failed transfer (it's dropped). */
    fun chunk(chunk: MediaChunk): TransferProgress? {
        val d = downloads[chunk.transferId] ?: return null
        if (chunk.offset != d.received) { // Chunks arrive in order on one TCP link; anything else is corrupt.
            fail(chunk.transferId)
            return null
        }
        try {
            d.out.write(chunk.bytes)
        } catch (e: Exception) {
            Log.w(TAG, "Writing ${d.begin.name} failed", e)
            fail(chunk.transferId)
            return null
        }
        d.digest.update(chunk.bytes)
        d.received += chunk.bytes.size
        return TransferProgress(d.begin.name, d.begin.kind, d.received, d.begin.size, d.begin.folder != null, d.begin.shot, d.begin.review)
    }

    /** A finished transfer; [uri] is null when it arrived corrupt or couldn't be saved. */
    class Received(val begin: MediaBegin, val uri: Uri?)

    /** Publishes the file if size and hash match. Null for a transfer that never began here. */
    fun end(msg: MediaEnd): Received? {
        val d = downloads.remove(msg.transferId) ?: return null
        return Received(d.begin, finish(d, msg))
    }

    private fun finish(d: Download, msg: MediaEnd): Uri? {
        val intact = d.received == d.begin.size && d.digest.digest().toHex().equals(msg.sha256, ignoreCase = true)
        return try {
            d.out.close()
            if (!intact) {
                Log.w(TAG, "${d.begin.name} arrived corrupt (${d.received}/${d.begin.size} bytes)")
                delete(d)
                return null
            }
            if (d.file == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.update(d.uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            d.uri
        } catch (e: Exception) {
            Log.w(TAG, "Finishing ${d.begin.name} failed", e)
            discard(d)
            null
        }
    }

    /** Link dropped: half-received files are deleted; the camera resends them after the reconnect. */
    fun abortAll() {
        downloads.values.forEach(::discard)
        downloads.clear()
    }

    private fun fail(transferId: Int) {
        downloads.remove(transferId)?.let(::discard)
    }

    private fun discard(d: Download) {
        runCatching { d.out.close() }
        runCatching { delete(d) }
    }

    private fun delete(d: Download) {
        if (d.file != null) d.file.delete() else context.contentResolver.delete(d.uri, null, null)
    }
}
