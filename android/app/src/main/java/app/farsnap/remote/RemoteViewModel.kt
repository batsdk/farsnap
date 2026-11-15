package app.farsnap.remote

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.farsnap.link.CaptureDone
import app.farsnap.link.CapturePhoto
import app.farsnap.link.Control
import app.farsnap.link.Device
import app.farsnap.link.ErrorMessage
import app.farsnap.link.Incoming
import app.farsnap.link.LinkConnection
import app.farsnap.link.LinkRejected
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewFrame
import app.farsnap.link.RejectReason
import app.farsnap.link.connectToCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "FarsnapRemote"

sealed interface LinkStatus {
    data class Disconnected(val error: String? = null) : LinkStatus
    data object Connecting : LinkStatus
    data class Connected(val peerName: String) : LinkStatus
}

class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val _status = MutableStateFlow<LinkStatus>(LinkStatus.Disconnected())
    val status: StateFlow<LinkStatus> = _status.asStateFlow()

    private val _preview = MutableStateFlow<ImageBitmap?>(null)
    val preview: StateFlow<ImageBitmap?> = _preview.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)
    /** One-off messages for a snackbar. */
    val events = _events.receiveAsFlow()

    private var connection: LinkConnection? = null
    private var session: Job? = null
    private val requestIds = AtomicInteger(0)

    fun connect(host: String, port: Int, code: String) {
        if (session?.isActive == true) return
        _status.value = LinkStatus.Connecting
        session = viewModelScope.launch {
            try {
                val (conn, welcome) = connectToCamera(host, port, code, Device.identity(getApplication()))
                connection = conn
                _status.value = LinkStatus.Connected(welcome.name)
                conn.incoming().collect { onIncoming(conn, it) }
            } catch (e: LinkRejected) {
                _status.value = LinkStatus.Disconnected(
                    if (e.reason == RejectReason.BAD_CODE) "Wrong code" else "Camera refused: ${e.reason}",
                )
            } catch (e: IOException) {
                Log.i(TAG, "Link closed", e)
                val wasConnected = _status.value is LinkStatus.Connected
                _status.value = LinkStatus.Disconnected(if (wasConnected) "Connection lost" else "Can't reach camera")
            } finally {
                connection?.close()
                connection = null
                _preview.value = null
            }
        }
    }

    fun disconnect() {
        connection?.close()
        session?.cancel()
        _status.value = LinkStatus.Disconnected()
    }

    fun shutter() = send(CapturePhoto(requestIds.incrementAndGet()))

    private suspend fun onIncoming(conn: LinkConnection, incoming: Incoming) {
        when (incoming) {
            is Incoming.Preview -> {
                val image = withContext(Dispatchers.Default) { decode(incoming.frame) }
                conn.send(PreviewAck(incoming.frame.seq))
                if (image != null) _preview.value = image
            }
            is Incoming.Message -> when (val msg = incoming.control) {
                is CaptureDone -> _events.send("Photo saved on camera")
                is ErrorMessage -> _events.send("Camera error: ${msg.message.ifEmpty { msg.code }}")
                else -> Unit
            }
        }
    }

    private fun decode(frame: PreviewFrame): ImageBitmap? {
        val bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size) ?: return null
        if (frame.rotation == 0) return bitmap.asImageBitmap()
        val matrix = Matrix().apply { postRotate(frame.rotation.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        bitmap.recycle()
        return rotated.asImageBitmap()
    }

    private fun send(msg: Control) {
        val conn = connection ?: return
        viewModelScope.launch {
            try {
                conn.send(msg)
            } catch (_: IOException) {
            }
        }
    }

    override fun onCleared() {
        connection?.close()
    }
}
