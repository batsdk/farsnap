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
import app.farsnap.link.KnownCamera
import app.farsnap.link.LinkConnection
import app.farsnap.link.LinkRejected
import app.farsnap.link.Mode
import app.farsnap.link.PairingInfo
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewControl
import app.farsnap.link.PreviewFrame
import app.farsnap.link.RejectReason
import app.farsnap.link.SetSettings
import app.farsnap.link.StateMessage
import app.farsnap.link.StreamStats
import app.farsnap.link.TrustStore
import app.farsnap.link.Welcome
import app.farsnap.link.WifiJoin
import app.farsnap.link.connectToCamera
import app.farsnap.link.joinWifi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
/** Roughly a minute of retries (1 s, 2 s, then every 3 s) before giving up on a dropped camera. */
private const val MAX_RECONNECT_ATTEMPTS = 20

sealed interface RemoteStatus {
    data object Scanning : RemoteStatus
    data class Connecting(val step: String) : RemoteStatus
    data class Failed(val message: String) : RemoteStatus
    data class Connected(val peerName: String) : RemoteStatus
    /** Link dropped; retrying in the background while the last frame stays on screen. */
    data class Reconnecting(val peerName: String) : RemoteStatus
}

class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val trust = TrustStore(app)

    private val _status = MutableStateFlow<RemoteStatus>(RemoteStatus.Scanning)
    val status: StateFlow<RemoteStatus> = _status.asStateFlow()

    private val _known = MutableStateFlow(trust.knownCameras())
    /** Cameras paired before; tap one to reconnect without scanning. */
    val known: StateFlow<List<KnownCamera>> = _known.asStateFlow()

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
    /** False while this app is in the background: no point streaming to a hidden screen. */
    @Volatile private var previewActive = true

    /** Accepts a scanned QR / opened link. Returns false if it isn't a Farsnap code. */
    fun onScanned(text: String): Boolean {
        val info = PairingInfo.parse(text) ?: return false
        connect(info)
        return true
    }

    fun connectKnown(camera: KnownCamera) = connect(camera.pairingInfo())

    fun forget(camera: KnownCamera) {
        trust.forgetCamera(camera.id)
        _known.value = trust.knownCameras()
    }

    /**
     * One session = first connect plus automatic reconnects. A drop (phone call, app frozen in the
     * background, out of range) keeps the session alive and retries with the remembered token, so it
     * works even after the camera app restarted with a new code.
     */
    private fun connect(info: PairingInfo) {
        if (session?.isActive == true) return
        session = viewModelScope.launch {
            var wifi: WifiJoin? = null
            var peerName: String? = null
            var attempts = 0
            try {
                while (isActive) {
                    try {
                        if ((wifi == null || wifi.lost) && info.ssid != null && info.passphrase != null) {
                            wifi?.release()
                            _status.value = peerName?.let(RemoteStatus::Reconnecting)
                                ?: RemoteStatus.Connecting("Joining ${info.name ?: "camera"}…")
                            // Declined or out of range: still try the addresses on the current network.
                            wifi = joinWifi(getApplication(), info.ssid, info.passphrase)
                        }
                        if (peerName == null) _status.value = RemoteStatus.Connecting("Connecting…")
                        val token = trust.camera(info.id)?.token
                        val factory = wifi?.socketFactory ?: SocketFactory.getDefault()
                        val (conn, welcome) = connectToCamera(info, token, Device.identity(getApplication()), factory)
                        remember(info, welcome, token)
                        peerName = welcome.name
                        attempts = 0
                        runSession(conn, welcome)
                    } catch (e: LinkRejected) {
                        if (!isActive) return@launch
                        _status.value = RemoteStatus.Failed(
                            when {
                                e.reason != RejectReason.BAD_CODE -> "The camera refused to connect (${e.reason})."
                                peerName != null || info.code.isEmpty() -> "The camera no longer recognizes this phone. Scan its QR code again."
                                else -> "That QR code has expired. Scan the one on screen now."
                            },
                        )
                        return@launch
                    } catch (e: IOException) {
                        Log.i(TAG, "Link closed", e)
                    }
                    if (!isActive) return@launch
                    val name = peerName
                    if (name == null || ++attempts > MAX_RECONNECT_ATTEMPTS) {
                        _status.value = RemoteStatus.Failed(
                            if (name == null) "Couldn't reach the camera. Keep both phones close and make sure it's on the camera screen."
                            else "Lost the connection to $name.",
                        )
                        return@launch
                    }
                    _status.value = RemoteStatus.Reconnecting(name)
                    delay(minOf(attempts, 3) * 1_000L)
                }
            } finally {
                connection?.close()
                connection = null
                wifi?.release()
                _preview.value = null
                _stream.value = null
            }
        }
    }

    /** Runs one live connection until it drops (throws [IOException]) or the session is cancelled. */
    private suspend fun CoroutineScope.runSession(conn: LinkConnection, welcome: Welcome) {
        connection = conn
        val keepAlive = conn.keepAlive(this)
        try {
            if (!previewActive) conn.send(PreviewControl(on = false))
            _status.value = RemoteStatus.Connected(welcome.name)
            conn.incoming().collect { onIncoming(conn, it) }
        } finally {
            keepAlive.cancel()
            conn.close()
            connection = null
            _stream.value = null
        }
    }

    private fun remember(info: PairingInfo, welcome: Welcome, oldToken: String?) {
        val token = welcome.token ?: oldToken ?: return // e.g. a test camera that hands out no token
        trust.saveCamera(
            KnownCamera(
                id = welcome.id,
                name = welcome.name,
                token = token,
                hosts = info.hosts,
                port = info.port,
                ssid = info.ssid,
                passphrase = info.passphrase,
                lastUsed = System.currentTimeMillis(),
            ),
        )
        _known.value = trust.knownCameras()
    }

    fun scanAgain() {
        disconnect()
        _status.value = RemoteStatus.Scanning
    }

    fun disconnect() {
        session?.cancel() // First, so the socket error below is ignored.
        connection?.close()
    }

    /** Called from the screen's lifecycle: stop the stream while this app is hidden. */
    fun setPreviewActive(active: Boolean) {
        previewActive = active
        send(PreviewControl(on = active))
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
                    if (_camera.value.mode != Mode.VIDEO) _captures.value++ // The white flash is a photo cue.
                    // Runs show progress in their own pill; a message per photo would be noise.
                    if (!_camera.value.sequenceRunning) _events.send("Saved on the camera phone")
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
