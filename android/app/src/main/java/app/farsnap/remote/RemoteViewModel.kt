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
import app.farsnap.link.CameraState
import app.farsnap.link.CaptureDone
import app.farsnap.link.CapturePhoto
import app.farsnap.link.Control
import app.farsnap.link.Device
import app.farsnap.link.ErrorMessage
import app.farsnap.link.Focus
import app.farsnap.link.Incoming
import app.farsnap.link.LinkConnection
import app.farsnap.link.LinkRejected
import app.farsnap.link.PairingInfo
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewFrame
import app.farsnap.link.RejectReason
import app.farsnap.link.SetSettings
import app.farsnap.link.StateMessage
import app.farsnap.link.StreamStats
import app.farsnap.link.WifiJoin
import app.farsnap.link.connectToCamera
import app.farsnap.link.joinWifi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

private const val TAG = "FarsnapRemote"

sealed interface RemoteStatus {
    data object Scanning : RemoteStatus
    data class Connecting(val step: String) : RemoteStatus
    data class Failed(val message: String) : RemoteStatus
    data class Connected(val peerName: String) : RemoteStatus
}

class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val _status = MutableStateFlow<RemoteStatus>(RemoteStatus.Scanning)
    val status: StateFlow<RemoteStatus> = _status.asStateFlow()

    private val _preview = MutableStateFlow<ImageBitmap?>(null)
    val preview: StateFlow<ImageBitmap?> = _preview.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)
    /** One-off messages for a snackbar. */
    val events = _events.receiveAsFlow()

    private val _camera = MutableStateFlow(CameraState())
    /** Mirror of the camera phone's settings; drives the same camera UI as on the camera phone. */
    val camera: StateFlow<CameraState> = _camera.asStateFlow()

    private val _stream = MutableStateFlow<StreamStats?>(null)
    /** Link health reported by the camera; drives the quality dot. */
    val stream: StateFlow<StreamStats?> = _stream.asStateFlow()

    private val _captures = MutableStateFlow(0)
    /** Increments on every confirmed capture; drives the shutter flash. */
    val captures: StateFlow<Int> = _captures.asStateFlow()

    private var connection: LinkConnection? = null
    private var session: Job? = null
    private val requestIds = AtomicInteger(0)

    /** Accepts a scanned QR / opened link. Returns false if it isn't a Farsnap code. */
    fun onScanned(text: String): Boolean {
        val info = PairingInfo.parse(text) ?: return false
        connect(info)
        return true
    }

    private fun connect(info: PairingInfo) {
        if (session?.isActive == true) return
        session = viewModelScope.launch {
            var wifi: WifiJoin? = null
            try {
                if (info.ssid != null && info.passphrase != null) {
                    _status.value = RemoteStatus.Connecting("Joining ${info.name ?: "camera"}…")
                    wifi = joinWifi(getApplication(), info.ssid, info.passphrase)
                    // Declined or out of range: still try the addresses on the current network.
                    if (wifi == null) Log.i(TAG, "Wi-Fi Direct join failed, trying current network")
                }
                _status.value = RemoteStatus.Connecting("Connecting…")
                val factory = wifi?.socketFactory ?: SocketFactory.getDefault()
                val (conn, welcome) = connectToCamera(info, Device.identity(getApplication()), factory)
                connection = conn
                _status.value = RemoteStatus.Connected(welcome.name)
                conn.incoming().collect { onIncoming(conn, it) }
            } catch (e: LinkRejected) {
                if (isActive) _status.value = RemoteStatus.Failed(
                    if (e.reason == RejectReason.BAD_CODE) "That QR code has expired. Scan the one on screen now."
                    else "The camera refused to connect (${e.reason}).",
                )
            } catch (e: IOException) {
                Log.i(TAG, "Link closed", e)
                val wasConnected = _status.value is RemoteStatus.Connected
                // A cancelled session means the user left on purpose; keep their chosen state.
                if (isActive) _status.value = RemoteStatus.Failed(
                    if (wasConnected) "Connection to the camera was lost."
                    else "Couldn't reach the camera. Keep both phones close and try again.",
                )
            } finally {
                connection?.close()
                connection = null
                wifi?.release()
                _preview.value = null
                _stream.value = null
            }
        }
    }

    fun scanAgain() {
        disconnect()
        _status.value = RemoteStatus.Scanning
    }

    fun disconnect() {
        session?.cancel() // First, so the socket error below is ignored.
        connection?.close()
    }

    fun shutter() = send(CapturePhoto(requestIds.incrementAndGet()))

    fun set(settings: SetSettings) = send(settings)

    fun focus(x: Float, y: Float) = send(Focus(x, y))

    private suspend fun onIncoming(conn: LinkConnection, incoming: Incoming) {
        when (incoming) {
            is Incoming.Preview -> {
                val image = withContext(Dispatchers.Default) { decode(incoming.frame) }
                conn.send(PreviewAck(incoming.frame.seq))
                if (image != null) _preview.value = image
            }
            is Incoming.Message -> when (val msg = incoming.control) {
                is CaptureDone -> {
                    _captures.value++
                    _events.send("Saved on the camera phone")
                }
                is StateMessage -> _camera.value = msg.camera
                is StreamStats -> _stream.value = msg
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
