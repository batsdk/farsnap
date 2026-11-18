package app.farsnap.camera

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import app.farsnap.link.FrameType
import app.farsnap.link.LinkConnection
import app.farsnap.link.MediaBegin
import app.farsnap.link.MediaChunk
import app.farsnap.link.MediaEnd
import app.farsnap.link.MediaKind
import app.farsnap.link.MediaReceived
import app.farsnap.link.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

private const val TAG = "FarsnapMedia"
/** Small enough that preview frames and pings slip in between chunks of a long video. */
private const val CHUNK_SIZE = 128 * 1024
/** The remote hashes and publishes the file after the last chunk; a big video takes a moment. */
private const val ACK_TIMEOUT_MS = 60_000L

/**
 * Sends saved photos and videos to the remote at full quality, one at a time: `media.begin`, MEDIA_CHUNK
 * frames, `media.end` with the file's sha256, then waits for `media.received`. Shots wait in an outbox
 * until the remote confirms them, so a dropped link resends them after the reconnect. The camera deletes
 * its own copy only when the remote has confirmed one and Save on camera is off.
 */
class MediaSender(private val context: Context, private val scope: CoroutineScope) {
    /** [review]: asked for by the remote's gallery (`media.get`); it isn't saved there and ours is never deleted. */
    class Item(val uri: Uri, val name: String, val requestId: Int, val shot: Long = 0, val review: Boolean = false)

    private val outbox = ArrayDeque<Item>()
    private val added = Channel<Unit>(Channel.CONFLATED)
    private val acks = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val transferIds = AtomicInteger(0)
    /** Head of [outbox] while it's on its way. */
    @Volatile private var sending: Item? = null

    /** Called with the uri once the remote has a verified copy (true) or gave up on it (false). */
    var onDelivered: ((uri: Uri, ok: Boolean) -> Unit)? = null
    /** A [Item.review] file is gone on our side; the remote should stop waiting for it. */
    var onMissing: ((Item) -> Unit)? = null

    fun enqueue(item: Item) {
        synchronized(outbox) { outbox.addLast(item) }
        added.trySend(Unit)
    }

    /** Someone is looking at this shot on the remote: it goes ahead of queued Save-on-remote copies. */
    fun enqueueReview(item: Item) {
        synchronized(outbox) {
            if (outbox.any { it.review && it.shot == item.shot }) return
            var at = if (sending != null && outbox.firstOrNull() === sending) 1 else 0
            while (at < outbox.size && outbox[at].review) at++
            outbox.add(at, item)
        }
        added.trySend(Unit)
    }

    /** A different remote connected: the queued shots were meant for the previous one. */
    fun clear() = synchronized(outbox) { outbox.clear() }

    fun onReceived(msg: MediaReceived) {
        acks.remove(msg.transferId)?.complete(msg.ok)
    }

    /** Runs for one connection; cancel it when the link drops. Unconfirmed shots stay queued. */
    fun start(conn: LinkConnection): Job = scope.launch(Dispatchers.IO) {
        while (isActive) {
            val item = synchronized(outbox) { outbox.firstOrNull() }
            if (item == null) {
                added.receive()
                continue
            }
            sending = item
            val ok = try {
                send(conn, item)
            } catch (e: IOException) {
                Log.i(TAG, "Transfer of ${item.name} interrupted", e)
                return@launch // Link dropped: resend from the start on the next connection.
            } finally {
                sending = null
            }
            // Delivered, or the remote couldn't take it (no space, unreadable file): either way move on.
            synchronized(outbox) { outbox.remove(item) }
            when {
                item.review -> if (ok == null) onMissing?.invoke(item)
                ok != null -> onDelivered?.invoke(item.uri, ok)
            }
        }
    }

    /** True = remote confirmed, false = remote refused or never answered, null = file gone on our side. */
    private suspend fun send(conn: LinkConnection, item: Item): Boolean? {
        val resolver = context.contentResolver
        val size = size(item.uri) ?: return null.also { Log.w(TAG, "${item.name} is gone, not sending") }
        val mime = resolver.getType(item.uri) ?: "image/jpeg"
        val input = runCatching { resolver.openInputStream(item.uri) }.getOrNull() ?: return null
        val id = transferIds.incrementAndGet()
        val ack = CompletableDeferred<Boolean>().also { acks[id] = it }
        try {
            val kind = if (mime.startsWith("video/")) MediaKind.VIDEO else MediaKind.PHOTO
            conn.send(MediaBegin(id, kind, mime, size, item.name, item.requestId, folder(item.uri), item.shot, item.review))
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { stream ->
                val buffer = ByteArray(CHUNK_SIZE)
                var offset = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    coroutineContext.ensureActive()
                    digest.update(buffer, 0, read)
                    conn.sendFrame(FrameType.MEDIA_CHUNK, MediaChunk(id, offset, buffer.copyOf(read)).encode())
                    offset += read
                }
            }
            conn.send(MediaEnd(id, digest.digest().toHex()))
            return withTimeoutOrNull(ACK_TIMEOUT_MS) { ack.await() } ?: false
        } finally {
            input.close()
            acks.remove(id)
        }
    }

    private fun size(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        } ?: context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
    }.getOrNull()?.takeIf { it >= 0 }

    /** Burst/interval album under Pictures/Farsnap ("Burst_20261116_101500"), so the remote files it alike. */
    private fun folder(uri: Uri): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val path = runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: return null
        return path.trimEnd('/').split('/').drop(2).joinToString("/").ifEmpty { null } // Drop "Pictures/Farsnap".
    }
}
