package app.farsnap.camera

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.asImageBitmap
import app.farsnap.link.LinkConnection
import app.farsnap.link.MediaKind
import app.farsnap.link.MediaShot
import app.farsnap.ui.gallery.GalleryShot
import app.farsnap.ui.gallery.MediaImages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.IOException

/** MediaStore id of a saved shot: unique on this phone, so it names the shot on the link too. */
fun shotId(uri: Uri): Long = runCatching { ContentUris.parseId(uri) }.getOrDefault(0L)

/**
 * Everything saved during this camera session, for the gallery on both phones. Each shot gets a
 * thumbnail once; the remote is told about every shot taken while it's paired (`media.shot`) and may
 * then fetch any of them at full quality (`media.get`). A different remote only hears about shots
 * taken after it connected.
 */
class SessionShots(private val context: Context, private val scope: CoroutineScope) {
    class Shot(val id: Long, val uri: Uri, val name: String, val kind: String, val thumb: Bitmap?) {
        /** Base64 JPEG for `media.shot`, made on first send. */
        var thumbData: String? = null
        @Volatile var deleted = false
    }

    private val shots = mutableListOf<Shot>()
    private val added = Channel<Unit>(Channel.CONFLATED)
    /** Thumbnails in capture order, one at a time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.IO.limitedParallelism(1)
    /** Remote the shots are announced to, and how many of [shots] it has heard about. */
    private var remoteId: String? = null
    private var announced = 0

    private val _gallery = MutableStateFlow<List<GalleryShot>>(emptyList())
    /** This phone's own copies, oldest first. */
    val gallery: StateFlow<List<GalleryShot>> = _gallery.asStateFlow()

    fun add(uri: Uri, name: String) {
        val id = shotId(uri)
        if (id == 0L) return
        scope.launch(worker) {
            val video = context.contentResolver.getType(uri)?.startsWith("video/") == true
            val kind = if (video) MediaKind.VIDEO else MediaKind.PHOTO
            val shot = Shot(id, uri, name, kind, MediaImages.thumbnail(context, uri, video))
            synchronized(shots) { shots += shot }
            _gallery.update { it + GalleryShot(id, name, kind, shot.thumb?.asImageBitmap(), uri) }
            added.trySend(Unit)
        }
    }

    /** Our copy was deleted after the remote confirmed its own (Save on camera off). */
    fun deleted(uri: Uri) {
        val id = shotId(uri)
        synchronized(shots) { shots.find { it.id == id } }?.deleted = true
        _gallery.update { list -> list.filterNot { it.id == id } }
    }

    /** A shot this remote was told about and we still have; anything else it can't fetch. */
    fun find(remote: String, id: Long): Shot? = synchronized(shots) {
        if (remote != remoteId) return null
        shots.take(announced).find { it.id == id && !it.deleted }
    }

    /** Announces shots to the remote for one connection; cancel it when the link drops. */
    fun start(conn: LinkConnection, remote: String): Job = scope.launch(Dispatchers.IO) {
        synchronized(shots) {
            if (remote != remoteId) {
                remoteId = remote
                announced = shots.size
            }
        }
        while (isActive) {
            val shot = synchronized(shots) { shots.getOrNull(announced) }
            if (shot == null) {
                added.receive()
                continue
            }
            try {
                conn.send(MediaShot(shot.id, shot.name, shot.kind, shot.thumbData ?: encode(shot.thumb).also { shot.thumbData = it }))
            } catch (_: IOException) {
                return@launch // Link dropped: the rest go out after the reconnect.
            }
            synchronized(shots) { announced++ }
        }
    }

    private fun encode(thumb: Bitmap?): String? {
        thumb ?: return null
        val out = ByteArrayOutputStream()
        thumb.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
