package app.farsnap.camera

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.Display
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import app.farsnap.link.CameraState
import app.farsnap.link.CaptureDone
import app.farsnap.link.CapturePhoto
import app.farsnap.link.Control
import app.farsnap.link.DEFAULT_PORT
import app.farsnap.link.Device
import app.farsnap.link.ErrorMessage
import app.farsnap.link.Flash
import app.farsnap.link.Focus
import app.farsnap.link.FrameType
import app.farsnap.link.Incoming
import app.farsnap.link.Lens
import app.farsnap.link.LinkConnection
import app.farsnap.link.PairingInfo
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewControl
import app.farsnap.link.PreviewFrame
import app.farsnap.link.Ratio
import app.farsnap.link.SetSettings
import app.farsnap.link.StateMessage
import app.farsnap.link.StreamStats
import app.farsnap.link.TrustStore
import app.farsnap.link.WifiDirectHost
import app.farsnap.link.acceptRemote
import app.farsnap.link.qrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "FarsnapCamera"
private const val MAX_FRAMES_IN_FLIGHT = 2
private const val FOCUS_RING_MS = 4_000L
private const val PAIRING_FILE = "pairing-uri.txt"
private const val RECONNECT_GRACE_MS = 60_000L

data class PairingUiState(
    val qr: ImageBitmap? = null,
    /** Wi-Fi Direct network name, or null when only same-Wi-Fi pairing is possible. */
    val directNetwork: String? = null,
    val peerName: String? = null,
    val shots: Int = 0,
    val lastPhoto: Uri? = null,
    val stream: StreamStats? = null,
    /** Remote that just dropped; for a grace period we wait for it instead of showing the QR. */
    val reconnectingPeer: String? = null,
)

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val _pairing = MutableStateFlow(PairingUiState())
    val pairing: StateFlow<PairingUiState> = _pairing.asStateFlow()

    private val _camera = MutableStateFlow(CameraState())
    /** Mirrored to the remote on every change. */
    val camera: StateFlow<CameraState> = _camera.asStateFlow()

    private val analysisExecutor = Executors.newSingleThreadExecutor()

    /** Owned here so settings survive recomposition; the screen only binds it to its lifecycle. */
    val controller = LifecycleCameraController(app).apply {
        isTapToFocusEnabled = false // Focus and zoom go through focus()/apply() so the remote sees them.
        isPinchToZoomEnabled = false
        setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
        imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        imageAnalysisOutputImageFormat = ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
        setImageAnalysisAnalyzer(analysisExecutor, ::onPreviewFrame)
    }

    /** Zoom to restore after the camera restarts (ratio change rebinds it at 1×). */
    private var restoreZoom: Float? = null

    private val zoomObserver = Observer<ZoomState> { zoom ->
        restoreZoom?.let { target ->
            restoreZoom = null
            controller.setZoomRatio(target.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio))
        }
        _camera.update { it.copy(zoom = zoom.zoomRatio, zoomMin = zoom.minZoomRatio, zoomMax = zoom.maxZoomRatio) }
        refreshCapabilities() // Zoom state changes whenever a (new) camera is bound.
    }

    private val code = (100000..999999).random().toString()
    private val trust = TrustStore(app)
    private val wifiDirect = WifiDirectHost(app)
    private val shutterSound = MediaActionSound()
    private var started = false
    private var server: ServerSocket? = null
    @Volatile private var connection: LinkConnection? = null
    private val framesInFlight = AtomicInteger(0)
    private val seq = AtomicInteger(0)
    private val quality = AdaptiveQuality()
    private var timerJob: Job? = null
    private var focusJob: Job? = null
    private var graceJob: Job? = null
    /** Remote asked to stop the stream (its app is in the background). */
    @Volatile private var previewWanted = true

    init {
        applyRatio(_camera.value.ratio)
        controller.zoomState.observeForever(zoomObserver)
        controller.initializationFuture.addListener({ refreshCapabilities() }, ContextCompat.getMainExecutor(app))
        shutterSound.load(MediaActionSound.SHUTTER_CLICK)
    }

    // region Camera settings (main thread)

    fun apply(set: SetSettings) {
        val state = _camera.value
        set.lens?.takeIf { it != state.lens }?.let { lens ->
            controller.cameraSelector = if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            _camera.update { it.copy(lens = lens, exposure = 0, focusX = null, focusY = null) }
        }
        set.zoom?.let { controller.setZoomRatio(it.coerceIn(state.zoomMin, state.zoomMax)) }
        set.exposure?.let { index ->
            val clamped = index.coerceIn(state.exposureMin, state.exposureMax)
            controller.cameraControl?.setExposureCompensationIndex(clamped)
            _camera.update { it.copy(exposure = clamped) }
            if (state.focusX != null) scheduleFocusRingHide() // Keep the brightness slider up while dragging.
        }
        set.flash?.let { flash ->
            controller.imageCaptureFlashMode = when (flash) {
                Flash.ON -> ImageCapture.FLASH_MODE_ON
                Flash.AUTO -> ImageCapture.FLASH_MODE_AUTO
                else -> ImageCapture.FLASH_MODE_OFF
            }
            _camera.update { it.copy(flash = flash) }
        }
        set.timer?.let { timer -> _camera.update { it.copy(timer = timer) } }
        set.ratio?.takeIf { it != state.ratio }?.let { ratio ->
            restoreZoom = state.zoom
            applyRatio(ratio)
            _camera.update { it.copy(ratio = ratio, focusX = null, focusY = null) }
        }
        set.grid?.let { grid -> _camera.update { it.copy(grid = grid) } }
        set.sound?.let { sound -> _camera.update { it.copy(sound = sound) } }
    }

    /** Camera screen left the foreground (call, other app): tell the remote why the preview stopped. */
    fun setPaused(paused: Boolean) = _camera.update { it.copy(paused = paused) }

    /** Tap to focus; [x], [y] are 0..1 of the upright frame (same on both phones). */
    fun focus(x: Float, y: Float) {
        val info = controller.cameraInfo ?: return
        val display = getApplication<Application>().getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)
        val point = DisplayOrientedMeteringPointFactory(display, info, 1f, 1f).createPoint(x, y)
        controller.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(point).setAutoCancelDuration(5, TimeUnit.SECONDS).build(),
        )
        _camera.update { it.copy(focusX = x, focusY = y) }
        scheduleFocusRingHide()
    }

    private fun scheduleFocusRingHide() {
        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            delay(FOCUS_RING_MS)
            _camera.update { it.copy(focusX = null, focusY = null) }
        }
    }

    /** Preview, photo and remote stream all use the same aspect ratio, so every screen shows the shot. */
    private fun applyRatio(ratio: String) {
        val aspect = if (ratio == Ratio.R16_9) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        // Top of the adaptive-quality ladder; lower levels are scaled down in software, so no rebind.
        val streamSize = if (ratio == Ratio.R16_9) Size(1280, 720) else Size(960, 720)
        controller.previewResolutionSelector = ResolutionSelector.Builder().setAspectRatioStrategy(aspect).build()
        controller.imageCaptureResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
        controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect)
            .setResolutionStrategy(ResolutionStrategy(streamSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build()
    }

    private fun refreshCapabilities() {
        val info = controller.cameraInfo ?: return
        val exposure = info.exposureState
        val hasFront = runCatching { controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        _camera.update {
            it.copy(
                hasFront = hasFront,
                hasFlash = info.hasFlashUnit(),
                exposure = exposure.exposureCompensationIndex,
                exposureMin = exposure.exposureCompensationRange.lower,
                exposureMax = exposure.exposureCompensationRange.upper,
                exposureStep = exposure.exposureCompensationStep.toFloat(),
            )
        }
    }

    // endregion

    // region Capture (main thread)

    /** Shutter from either phone. Pressing during a countdown cancels it, like the Pixel camera. */
    fun shutter(requestId: Int = 0) {
        if (timerJob?.isActive == true) {
            timerJob?.cancel()
            _camera.update { it.copy(countdown = 0) }
            return
        }
        val seconds = _camera.value.timer
        if (seconds == 0) {
            takePhoto(requestId)
            return
        }
        timerJob = viewModelScope.launch {
            for (left in seconds downTo 1) {
                _camera.update { it.copy(countdown = left) }
                delay(1_000)
            }
            _camera.update { it.copy(countdown = 0) }
            takePhoto(requestId)
        }
    }

    private fun takePhoto(requestId: Int) {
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
        controller.takePicture(
            output,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() {
                    if (_camera.value.sound || mustPlayShutterSound()) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                }

                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    _pairing.update { it.copy(shots = it.shots + 1, lastPhoto = result.savedUri) }
                    reply(CaptureDone(requestId, name))
                }

                override fun onError(e: ImageCaptureException) {
                    Log.e(TAG, "Capture failed", e)
                    reply(ErrorMessage(requestId, "capture_failed", e.message.orEmpty()))
                }
            },
        )
    }

    /** Some countries (e.g. Japan, Korea) require the shutter sound; silent mode is ignored there. */
    private fun mustPlayShutterSound(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && MediaActionSound.mustPlayShutterSound()

    // endregion

    // region Link

    /** Called once permissions are settled; Wi-Fi Direct is used only if its permission was granted. */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch(Dispatchers.IO) {
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DEFAULT_PORT))
                }
            } catch (e: IOException) {
                Log.e(TAG, "Cannot listen on $DEFAULT_PORT", e)
                return@launch
            }
            server = socket
            val (ssid, passphrase) = trust.wifiDirectCredentials()
            val group = wifiDirect.start(ssid, passphrase)
            val hosts = (listOfNotNull(group?.ownerAddress) + Device.localAddresses()).distinct()
            val me = Device.identity(getApplication())
            val pairing = PairingInfo(hosts, DEFAULT_PORT, code, group?.ssid, group?.passphrase, me.name, me.id)
            val uri = pairing.toUri()
            Log.i(TAG, "Pairing URI: $uri")
            // `make pair` reads this via `adb run-as` (debug builds only) to pair the emulator.
            File(getApplication<Application>().cacheDir, PAIRING_FILE).writeText(uri)
            _pairing.update { it.copy(qr = qrCode(uri), directNetwork = group?.ssid) }
            serve(socket)
        }
    }

    private suspend fun serve(socket: ServerSocket) {
        val me = Device.identity(getApplication())
        while (!socket.isClosed) {
            val (conn, hello) = try {
                acceptRemote(socket, code, me, trust)
            } catch (e: IOException) {
                break
            }
            connection = conn
            framesInFlight.set(0)
            quality.reset()
            previewWanted = true
            graceJob?.cancel()
            _pairing.update { it.copy(peerName = hello.name, reconnectingPeer = null) }
            val keepAlive = conn.keepAlive(viewModelScope)
            val sync = viewModelScope.launch {
                _camera.collect { state ->
                    try {
                        conn.send(StateMessage(state))
                    } catch (_: IOException) {
                    }
                }
            }
            try {
                conn.incoming().collect { onIncoming(it) }
            } catch (e: IOException) {
                Log.i(TAG, "Remote disconnected", e)
            } finally {
                sync.cancel()
                keepAlive.cancel()
                conn.close()
                connection = null
                _pairing.update { it.copy(peerName = null, stream = null, reconnectingPeer = hello.name) }
                graceJob = viewModelScope.launch {
                    delay(RECONNECT_GRACE_MS)
                    _pairing.update { it.copy(reconnectingPeer = null) }
                }
            }
        }
    }

    private fun onIncoming(incoming: Incoming) {
        val msg = (incoming as? Incoming.Message)?.control ?: return
        if (msg is PreviewAck) {
            framesInFlight.updateAndGet { (it - 1).coerceAtLeast(0) }
            quality.onAck(msg.seq, SystemClock.elapsedRealtime())?.let { stats ->
                Log.d(TAG, "stream ${stats.label} q${quality.level.jpegQuality} ${"%.1f".format(stats.fps)}fps ${stats.rttMs}ms")
                _pairing.update { it.copy(stream = stats) }
                reply(stats)
            }
            return
        }
        if (msg is PreviewControl) {
            previewWanted = msg.on
            if (msg.on) {
                quality.restartWindow()
                framesInFlight.set(0) // Frames sent before the pause may never be acked.
            }
            return
        }
        viewModelScope.launch(Dispatchers.Main) {
            when (msg) {
                is CapturePhoto -> shutter(msg.id)
                is SetSettings -> apply(msg)
                is Focus -> focus(msg.x, msg.y)
                else -> Unit
            }
        }
    }

    /** ImageAnalysis callback (background thread). Drops frames while the remote is behind. */
    private fun onPreviewFrame(image: ImageProxy) {
        val conn = connection
        if (conn == null || !previewWanted || framesInFlight.get() >= MAX_FRAMES_IN_FLIGHT) {
            image.close()
            return
        }
        val rotation = image.imageInfo.rotationDegrees
        val crop = image.cropRect
        val full = image.use { it.toBitmap() }
        // Match the viewport the camera phone shows, so both screens frame the shot identically.
        val cropped = if (crop.width() in 1 until full.width || crop.height() in 1 until full.height) {
            Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height()).also { full.recycle() }
        } else {
            full
        }
        val level = quality.level
        val bitmap = cropped.scaledToFit(level.maxSide)
        val jpeg = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, level.jpegQuality, it)
            it.toByteArray()
        }
        val frame = PreviewFrame(seq.incrementAndGet(), rotation, jpeg)
        quality.onSent(frame.seq, bitmap.width, bitmap.height, SystemClock.elapsedRealtime())
        bitmap.recycle()
        framesInFlight.incrementAndGet()
        viewModelScope.launch {
            try {
                conn.sendFrame(FrameType.PREVIEW_FRAME, frame.encode())
            } catch (_: IOException) {
                // Reader loop notices the disconnect.
            }
        }
    }

    private fun Bitmap.scaledToFit(maxSide: Int): Bitmap {
        val longSide = maxOf(width, height)
        if (longSide <= maxSide) return this
        val scale = maxSide.toFloat() / longSide
        return Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true).also { recycle() }
    }

    private fun reply(msg: Control) {
        val conn = connection ?: return
        viewModelScope.launch {
            try {
                conn.send(msg)
            } catch (_: IOException) {
            }
        }
    }

    // endregion

    override fun onCleared() {
        controller.zoomState.removeObserver(zoomObserver)
        controller.clearImageAnalysisAnalyzer()
        analysisExecutor.shutdown()
        shutterSound.release()
        connection?.close()
        server?.close()
        wifiDirect.stop()
        File(getApplication<Application>().cacheDir, PAIRING_FILE).delete() // Its code is dead now.
    }
}
