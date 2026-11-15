package app.farsnap.camera

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.farsnap.link.CaptureDone
import app.farsnap.link.CapturePhoto
import app.farsnap.link.DEFAULT_PORT
import app.farsnap.link.Device
import app.farsnap.link.ErrorMessage
import app.farsnap.link.FrameType
import app.farsnap.link.Incoming
import app.farsnap.link.LinkConnection
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewFrame
import app.farsnap.link.acceptRemote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "FarsnapCamera"
private const val MAX_FRAMES_IN_FLIGHT = 2
private const val PREVIEW_JPEG_QUALITY = 70

data class CameraUiState(
    val code: String,
    val port: Int = DEFAULT_PORT,
    val addresses: List<String> = emptyList(),
    val peerName: String? = null,
    val shots: Int = 0,
)

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(CameraUiState(code = (100000..999999).random().toString()))
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    /** Set by the screen once CameraX is bound. */
    var controller: LifecycleCameraController? = null

    private var server: ServerSocket? = null
    @Volatile private var connection: LinkConnection? = null
    private val framesInFlight = AtomicInteger(0)
    private val seq = AtomicInteger(0)

    init {
        viewModelScope.launch(Dispatchers.IO) { serve() }
    }

    private suspend fun serve() {
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(DEFAULT_PORT))
            }
        } catch (e: IOException) {
            Log.e(TAG, "Cannot listen on $DEFAULT_PORT", e)
            return
        }
        server = socket
        Log.i(TAG, "Listening on $DEFAULT_PORT, code ${_state.value.code}")
        _state.update { it.copy(addresses = Device.localAddresses()) }
        val me = Device.identity(getApplication())
        while (!socket.isClosed) {
            val (conn, hello) = try {
                acceptRemote(socket, _state.value.code, me)
            } catch (e: IOException) {
                break
            }
            connection = conn
            framesInFlight.set(0)
            _state.update { it.copy(peerName = hello.name) }
            try {
                conn.incoming().collect { onIncoming(conn, it) }
            } catch (e: IOException) {
                Log.i(TAG, "Remote disconnected", e)
            } finally {
                conn.close()
                connection = null
                _state.update { it.copy(peerName = null) }
            }
        }
    }

    private fun onIncoming(conn: LinkConnection, incoming: Incoming) {
        val msg = (incoming as? Incoming.Message)?.control ?: return
        when (msg) {
            is PreviewAck -> framesInFlight.updateAndGet { (it - 1).coerceAtLeast(0) }
            is CapturePhoto -> viewModelScope.launch(Dispatchers.Main) { takePhoto(msg.id) }
            else -> Unit
        }
    }

    /** ImageAnalysis callback (background thread). Drops frames while the remote is behind. */
    fun onPreviewFrame(image: ImageProxy) {
        val conn = connection
        if (conn == null || framesInFlight.get() >= MAX_FRAMES_IN_FLIGHT) {
            image.close()
            return
        }
        val rotation = image.imageInfo.rotationDegrees
        val bitmap = image.use { it.toBitmap() }
        val jpeg = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, PREVIEW_JPEG_QUALITY, it)
            it.toByteArray()
        }
        bitmap.recycle()
        framesInFlight.incrementAndGet()
        val frame = PreviewFrame(seq.incrementAndGet(), rotation, jpeg)
        viewModelScope.launch {
            try {
                conn.sendFrame(FrameType.PREVIEW_FRAME, frame.encode())
            } catch (_: IOException) {
                // Reader loop notices the disconnect.
            }
        }
    }

    /** Must run on the main thread. [requestId] is 0 for local shutter presses. */
    fun takePhoto(requestId: Int = 0) {
        val camera = controller ?: return
        val context = getApplication<Application>()
        val name = "Farsnap_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Farsnap")
            }
        }
        val output = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values,
        ).build()
        camera.takePicture(
            output,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    _state.update { it.copy(shots = it.shots + 1) }
                    reply(CaptureDone(requestId, name))
                }

                override fun onError(e: ImageCaptureException) {
                    Log.e(TAG, "Capture failed", e)
                    reply(ErrorMessage(requestId, "capture_failed", e.message.orEmpty()))
                }
            },
        )
    }

    private fun reply(msg: app.farsnap.link.Control) {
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
        server?.close()
    }
}
