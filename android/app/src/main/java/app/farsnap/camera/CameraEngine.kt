package app.farsnap.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.display.DisplayManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Display
import androidx.exifinterface.media.ExifInterface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.video.AudioConfig
import androidx.camera.view.LifecycleCameraController
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import app.farsnap.camera.CameraFormat.Dim
import app.farsnap.link.BurstOptions
import app.farsnap.link.CameraState
import app.farsnap.link.Drive
import app.farsnap.link.IntervalOptions
import app.farsnap.link.IntervalShotOptions
import app.farsnap.link.Flash
import app.farsnap.link.Lens
import app.farsnap.link.VideoFpsOptions
import app.farsnap.link.VideoQuality
import app.farsnap.link.Mode
import app.farsnap.link.Ratio
import app.farsnap.link.SetSettings
import app.farsnap.link.WhiteBalance
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

private const val TAG = "FarsnapEngine"
private const val FOCUS_RING_MS = 4_000L
/** Longer exposures make the live preview unusable; 1/2 s is plenty for a phone on a tripod. */
private const val MAX_SHUTTER_NS = 500_000_000L

/**
 * Owns the camera: CameraX controller, extension modes (Night, Portrait, HDR), Camera2 pro controls,
 * capture. [state] is the single source of truth that both phones render. Main thread only.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(
    private val app: Application,
    private val scope: CoroutineScope,
    analyzer: ImageAnalysis.Analyzer,
    analyzerExecutor: java.util.concurrent.Executor,
) {
    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state.asStateFlow()

    /**
     * False until the screen may bind the camera. When the starting mode can use an extension (e.g. Photo with
     * Auto), that waits for the lens's extension list so it binds once: plain first then a rebind froze ~1.5 s.
     * Otherwise it's true at once, since that lookup takes seconds.
     */
    private val _ready = MutableStateFlow(!mayUseExtension(_state.value))
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** A batched camera restart is pending or running (see [reconfigure]); the screen covers the viewfinder. */
    private val _switching = MutableStateFlow(false)
    val switching: StateFlow<Boolean> = _switching.asStateFlow()
    private var lifecycleOwner: LifecycleOwner? = null

    /**
     * The viewfinder's shape. CameraX ties its use cases to the PreviewView's shape, so resizing the view
     * restarts the camera by itself; this only follows the ratio while the camera is unbound (see [reconfigure]).
     */
    private val _previewAspect = MutableStateFlow(CameraState().portraitAspect)
    val previewAspect: StateFlow<Float> = _previewAspect.asStateFlow()
    private val pendingConfig = ArrayDeque<() -> Unit>()
    private var bindJob: Job? = null
    /** Extension the camera is bound with; restarts into or out of one block the main thread. */
    private var boundExtension = ExtensionMode.NONE

    private val _streamFromPreview = MutableStateFlow(false)
    /**
     * True when the current extension can't run ImageAnalysis alongside it (common for Night and
     * Portrait): the remote stream then copies the viewfinder via [previewBitmap] instead.
     */
    val streamFromPreview: StateFlow<Boolean> = _streamFromPreview.asStateFlow()

    /** Set by the screen: grabs the on-screen viewfinder (PreviewView.bitmap). */
    var previewBitmap: (() -> Bitmap?)? = null

    /** Called after each photo is saved (or fails) with the request id from [shutter]. */
    var onCaptured: ((requestId: Int, name: String, uri: Uri?) -> Unit)? = null
    var onCaptureFailed: ((requestId: Int, message: String) -> Unit)? = null

    val controller = LifecycleCameraController(app).apply {
        isTapToFocusEnabled = false // Focus and zoom go through focus()/apply() so the remote sees them.
        isPinchToZoomEnabled = false
        setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
        imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        imageAnalysisOutputImageFormat = ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
        setImageAnalysisAnalyzer(analyzerExecutor, analyzer)
    }

    private val mainExecutor = ContextCompat.getMainExecutor(app)
    /** Burst callbacks: copying JPEG bytes off the main thread keeps the UI smooth mid-burst. */
    private val saveExecutor = Executors.newSingleThreadExecutor()
    private val shutterSound = MediaActionSound().apply {
        load(MediaActionSound.SHUTTER_CLICK)
        load(MediaActionSound.START_VIDEO_RECORDING)
        load(MediaActionSound.STOP_VIDEO_RECORDING)
    }
    private var extensions: ExtensionsManager? = null
    private var highResSizes: Set<Dim> = emptySet()
    /** Calibration for Kelvin white balance; null hides [WhiteBalance.CUSTOM]. */
    private var wbReferences: Pair<WhiteBalanceMath.Reference, WhiteBalanceMath.Reference?>? = null
    /** Video size + fps last handed to the controller; each setter rebinds, so skip repeats. */
    private var appliedVideo: Pair<String, Int>? = null
    /** "Let CameraX pick" (30 fps on every phone tried); captured before we ever set one. */
    private val defaultFrameRate: Range<Int> = controller.videoCaptureTargetFrameRate
    private var cameraProvider: ProcessCameraProvider? = null
    /** Per lens: video size → frame rates it records next to preview + analysis. */
    private val videoSupport = mutableMapOf<String, Map<String, List<Int>>>()
    /** Per lens: extension modes (Night, Bokeh, HDR) it supports. */
    private val extensionSupport = mutableMapOf<String, Set<Int>>()
    /** Zoom to hold across camera restarts (ratio/mode changes rebind it at 1×); cleared by the next user zoom. */
    private var restoreZoom: Float? = null
    private var timerJob: Job? = null
    private var sequenceJob: Job? = null
    private var recording: Recording? = null
    private var focusJob: Job? = null
    private var sessionJob: Job? = null
    /** Camera [onCameraBound] last read, so it runs once per bind. */
    private var boundInfo: CameraInfo? = null

    private val zoomObserver = Observer<ZoomState> { zoom ->
        // A mode switch rebinds up to twice and each new camera starts at 1×, so the target stays
        // until the user zooms or switches lens (a stale 2× from the outgoing camera isn't "restored").
        restoreZoom?.let { target ->
            val clamped = target.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
            if (abs(zoom.zoomRatio - clamped) >= 0.01f) controller.setZoomRatio(clamped)
        }
        _state.update { it.copy(zoom = zoom.zoomRatio, zoomMin = zoom.minZoomRatio, zoomMax = zoom.maxZoomRatio) }
        onCameraBound() // Zoom state changes whenever a (new) camera is bound.
    }

    init {
        applyResolutionSelectors()
        setVideoConfig()
        controller.zoomState.observeForever(zoomObserver)
        controller.initializationFuture.addListener({ onCameraBound() }, mainExecutor)
        val providerFuture = ProcessCameraProvider.getInstance(app)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            probeLenses(videoSupport, ::videoSupportFor, ::refreshVideoOptions)
            scope.launch {
                // Its setup queries the camera service on the calling thread (~200 ms): not the main one.
                extensions = withContext(Dispatchers.Default) {
                    // The camera waits for this (see [ready]), so a stuck vendor service mustn't hold it forever.
                    runCatching { ExtensionsManager.getInstanceAsync(app, providerFuture.get()).get(3, TimeUnit.SECONDS) }.getOrNull()
                }
                if (extensions == null) refreshModes() else probeLenses(extensionSupport, ::extensionsFor, ::refreshModes)
            }
        }, mainExecutor)
    }

    /**
     * Capability checks take a few hundred ms per lens; on the main thread they stutter the screen
     * opening. Fills [cache] off it, current lens first, and runs [onCurrent] once that one is in.
     */
    private fun <T> probeLenses(cache: MutableMap<String, T>, probe: (String) -> T, onCurrent: () -> Unit) {
        scope.launch {
            val current = _state.value.lens
            for (lens in listOf(current, if (current == Lens.FRONT) Lens.BACK else Lens.FRONT)) {
                cache[lens] = withContext(Dispatchers.Default) { probe(lens) }
                if (lens == current) onCurrent()
            }
        }
    }

    fun bindToLifecycle(owner: LifecycleOwner) {
        lifecycleOwner = owner
        controller.bindToLifecycle(owner)
    }

    fun unbind() {
        lifecycleOwner = null
        bindJob?.cancel()
        while (pendingConfig.isNotEmpty()) pendingConfig.removeFirst()()
        _switching.value = false
        controller.unbind()
    }

    /**
     * Every CameraController setter (camera, use cases, sizes, capture mode, video config) restarts the camera on
     * its own, and with an extension each restart blocks the main thread for about a second; a ratio change alone
     * made three. So changes are queued: the viewfinder cover goes up, and a few frames later the camera is unbound,
     * every queued change applied, and it's bound once. That one freeze happens behind the cover's spinner.
     */
    private fun reconfigure(change: () -> Unit) {
        val owner = lifecycleOwner
        // Not bound: setters don't restart anything. Plain camera to plain camera: restarts take well under a
        // second without blocking, so the old in-place path (live preview until the new one) feels faster.
        if (owner == null || (bindJob?.isActive != true && boundExtension == ExtensionMode.NONE && targetExtension() == ExtensionMode.NONE)) {
            change()
            _previewAspect.value = _state.value.portraitAspect
            return
        }
        pendingConfig.addLast(change)
        if (bindJob?.isActive == true) return
        _switching.value = true
        bindJob = scope.launch {
            delay(COVER_DELAY_MS)
            controller.unbind()
            while (pendingConfig.isNotEmpty()) pendingConfig.removeFirst()()
            if (_previewAspect.value != _state.value.portraitAspect) {
                _previewAspect.value = _state.value.portraitAspect
                delay(RELAYOUT_MS) // Let the view take its new shape before binding to it.
                while (pendingConfig.isNotEmpty()) pendingConfig.removeFirst()()
            }
            controller.bindToLifecycle(owner)
            applyPro() // Interop options belong to the camera instance.
            _switching.value = false
        }
    }

    // region Settings

    fun apply(set: SetSettings) {
        val s = _state.value
        set.lens?.takeIf { it != s.lens && !s.recording }?.let { lens ->
            restoreZoom = null // A new lens starts at its own 1×.
            _state.update { it.copy(lens = lens, exposure = 0, focusX = null, focusY = null, manualFocus = false) }
            refreshVideoOptions() // Before the rebind: the front lens may not record the current size/fps.
            refreshModes() // Front cameras often lack Night/Portrait.
            rebindSelector()
        }
        set.mode?.takeIf { it != s.mode && it in s.modes && !s.recording }?.let { mode ->
            restoreZoom = s.zoom
            if (s.torch) controller.enableTorch(false) // Torch is a video-only light.
            _state.update { it.copy(mode = mode, torch = false) }
            if (_state.value.effectiveRatio != s.effectiveRatio) applyResolutionSelectors()
            rebindSelector()
        }
        set.videoQuality?.takeIf { it != s.videoQuality && it in s.videoQualities && !s.recording }?.let { quality ->
            restoreZoom = s.zoom
            _state.update { it.copy(videoQuality = quality) }
            refreshVideoOptions() // Frame rates depend on the size.
            if (_state.value.mode == Mode.VIDEO) setVideoConfig() // The mode may have changed in this same message.
        }
        set.videoFps?.takeIf { it != s.videoFps && it in s.videoFpsOptions && !s.recording }?.let { fps ->
            restoreZoom = s.zoom
            _state.update { it.copy(videoFps = fps) }
            if (_state.value.mode == Mode.VIDEO) setVideoConfig() // The mode may have changed in this same message.
        }
        set.torch?.takeIf { s.mode == Mode.VIDEO && s.hasFlash }?.let { torch ->
            controller.enableTorch(torch)
            _state.update { it.copy(torch = torch) }
        }
        set.hdr?.takeIf { it != s.hdr }?.let { hdr ->
            restoreZoom = s.zoom
            _state.update { it.copy(hdr = hdr) }
            rebindSelector()
        }
        set.zoom?.let {
            restoreZoom = null // The user's zoom wins over one we're still restoring.
            controller.setZoomRatio(it.coerceIn(s.zoomMin, s.zoomMax))
        }
        set.exposure?.let { index ->
            val clamped = index.coerceIn(s.exposureMin, s.exposureMax)
            controller.cameraControl?.setExposureCompensationIndex(clamped)
            _state.update { it.copy(exposure = clamped) }
            if (s.focusX != null) scheduleFocusRingHide() // Keep the brightness slider up while dragging.
        }
        set.flash?.let { flash ->
            controller.imageCaptureFlashMode = when (flash) {
                Flash.ON -> ImageCapture.FLASH_MODE_ON
                Flash.AUTO -> ImageCapture.FLASH_MODE_AUTO
                else -> ImageCapture.FLASH_MODE_OFF
            }
            _state.update { it.copy(flash = flash) }
        }
        set.timer?.let { timer -> _state.update { it.copy(timer = timer) } }
        set.ratio?.takeIf { it != s.ratio }?.let { ratio ->
            restoreZoom = s.zoom
            // The chosen size belongs to the old ratio; fall back to the largest of the new one.
            _state.update { it.copy(ratio = ratio, resolution = null, focusX = null, focusY = null) }
            if (_state.value.effectiveRatio != s.effectiveRatio) applyResolutionSelectors()
        }
        set.resolution?.takeIf { it != s.resolution && it in s.resolutions }?.let { size ->
            restoreZoom = s.zoom
            _state.update { it.copy(resolution = size) }
            applyResolutionSelectors()
        }
        set.mirror?.let { mirror -> _state.update { it.copy(mirror = mirror) } }
        if (!s.sequenceRunning) { // Changing the plan mid-run would make the progress meaningless.
            set.drive?.takeIf { it in Drive.all }?.let { drive -> _state.update { it.copy(drive = drive) } }
            set.burstCount?.takeIf { it in BurstOptions }?.let { n -> _state.update { it.copy(burstCount = n) } }
            set.intervalSec?.takeIf { it in IntervalOptions }?.let { sec -> _state.update { it.copy(intervalSec = sec) } }
            set.intervalShots?.takeIf { it in IntervalShotOptions }?.let { n -> _state.update { it.copy(intervalShots = n) } }
            if (set.drive != null) applyCaptureMode()
        }
        set.grid?.let { grid -> _state.update { it.copy(grid = grid) } }
        set.sound?.let { sound -> _state.update { it.copy(sound = sound) } }
        set.dimScreen?.let { dim -> _state.update { it.copy(dimScreen = dim) } }
        if (set.saveOnCamera != null || set.saveOnRemote != null) {
            val onCamera = set.saveOnCamera ?: s.saveOnCamera
            val onRemote = set.saveOnRemote ?: s.saveOnRemote
            // Saving nowhere would lose every shot.
            if (onCamera || onRemote) _state.update { it.copy(saveOnCamera = onCamera, saveOnRemote = onRemote) }
        }

        val pro = set.manualExposure != null || set.iso != null || set.shutterNs != null ||
            set.wb != null || set.wbKelvin != null || set.wbTint != null || set.manualFocus != null || set.focusDistance != null
        set.proPanel?.let { open -> updateSession { it.copy(proPanel = open) } }
        if (pro) {
            updateSession {
                it.copy(
                    manualExposure = set.manualExposure ?: it.manualExposure,
                    iso = (set.iso ?: it.iso).coerceIn(it.isoMin, it.isoMax),
                    shutterNs = (set.shutterNs ?: it.shutterNs).coerceIn(it.shutterMinNs, it.shutterMaxNs),
                    wb = set.wb?.takeIf { wb -> wb in it.wbModes } ?: it.wb,
                    wbKelvin = (set.wbKelvin ?: it.wbKelvin).coerceIn(WhiteBalanceMath.KELVIN_MIN, WhiteBalanceMath.KELVIN_MAX),
                    wbTint = (set.wbTint ?: it.wbTint).coerceIn(-WhiteBalanceMath.TINT_RANGE, WhiteBalanceMath.TINT_RANGE),
                    manualFocus = set.manualFocus ?: it.manualFocus,
                    focusDistance = (set.focusDistance ?: it.focusDistance).coerceIn(0f, it.focusMax),
                    // A manual focus point replaces the tap-to-focus ring.
                    focusX = if (set.manualFocus == true) null else it.focusX,
                    focusY = if (set.manualFocus == true) null else it.focusY,
                )
            }
        }
    }

    /**
     * Applies a pro / Pro-panel change. If it moves Photo on or off the Auto extension (which ignores manual
     * exposure and white balance), rebinds — that blocks the main thread for about a second, so it waits until
     * the panel has animated. Opening the panel does the switch, so the Auto | Manual toggles stay instant.
     */
    private fun updateSession(change: (CameraState) -> CameraState) {
        val before = _state.value.plainCamera
        _state.update(change)
        if (_state.value.plainCamera == before) {
            applyPro()
            return
        }
        sessionJob?.cancel()
        sessionJob = scope.launch {
            delay(SESSION_SWITCH_DELAY_MS)
            rebindSelector()
        }
    }

    /** Camera screen left the foreground (call, other app): tell the remote why the preview stopped. */
    fun setPaused(paused: Boolean) = _state.update { it.copy(paused = paused) }

    /** Battery and free storage, mirrored to the remote. */
    fun setHealth(health: PhoneHealth) =
        _state.update { it.copy(battery = health.battery, charging = health.charging, freeBytes = health.freeBytes) }

    /** Tap to focus; [x], [y] are 0..1 of the upright frame (same on both phones). Leaves manual focus. */
    fun focus(x: Float, y: Float) {
        val info = controller.cameraInfo ?: return
        if (_state.value.manualFocus) {
            _state.update { it.copy(manualFocus = false) }
            applyPro()
        }
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val point = DisplayOrientedMeteringPointFactory(display, info, 1f, 1f).createPoint(x, y)
        controller.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(point).setAutoCancelDuration(5, TimeUnit.SECONDS).build(),
        )
        _state.update { it.copy(focusX = x, focusY = y) }
        scheduleFocusRingHide()
    }

    private fun scheduleFocusRingHide() {
        focusJob?.cancel()
        focusJob = scope.launch {
            delay(FOCUS_RING_MS)
            _state.update { it.copy(focusX = null, focusY = null) }
        }
    }

    // endregion

    // region Camera selection: lens + extension mode

    private fun baseSelector() = selectorFor(_state.value.lens)

    private fun selectorFor(lens: String) =
        if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    private fun extensionMode(s: CameraState): Int = when {
        s.mode == Mode.NIGHT -> ExtensionMode.NIGHT
        s.mode == Mode.PORTRAIT -> ExtensionMode.BOKEH
        s.mode == Mode.PHOTO && s.hdr -> ExtensionMode.HDR
        // Extensions do their own exposure and colour, so manual settings need the plain camera.
        s.mode == Mode.PHOTO && !s.plainCamera && available(ExtensionMode.AUTO) -> ExtensionMode.AUTO // EXP
        else -> ExtensionMode.NONE
    }

    private fun available(mode: Int): Boolean {
        if (extensions == null) return false
        val lens = _state.value.lens
        return mode in extensionSupport.getOrPut(lens) { extensionsFor(lens) }
    }

    /** Whether [s] can bind an extension, so the first bind has to wait until the lens's extensions are known. */
    private fun mayUseExtension(s: CameraState) = s.mode == Mode.NIGHT || s.mode == Mode.PORTRAIT || s.hdr ||
        (s.mode == Mode.PHOTO && ExtensionMode.AUTO in PROBED_EXTENSIONS)

    private fun extensionsFor(lens: String): Set<Int> {
        val manager = extensions ?: return emptySet()
        return PROBED_EXTENSIONS
            .filter { runCatching { manager.isExtensionAvailable(selectorFor(lens), it) }.getOrDefault(false) }
            .toSet().also { Log.d("FarsnapExp", "extensions $lens: $it") } // EXP
    }

    /** Which modes this lens supports; drops the current mode/HDR if they're gone (e.g. after a lens switch). */
    private fun refreshModes() {
        val modes = buildList {
            add(Mode.PHOTO)
            add(Mode.VIDEO)
            if (available(ExtensionMode.NIGHT)) add(Mode.NIGHT)
            if (available(ExtensionMode.BOKEH)) add(Mode.PORTRAIT)
        }
        val hasHdr = available(ExtensionMode.HDR)
        _state.update {
            it.copy(
                modes = modes,
                mode = if (it.mode in modes) it.mode else Mode.PHOTO,
                hasHdr = hasHdr,
                hdr = it.hdr && hasHdr,
            )
        }
        rebindSelector()
        _ready.value = true
    }

    private fun rebindSelector() = reconfigure(::rebindSelectorNow)

    /** The extension the current settings bind (NONE when the mode has none or this lens lacks it). */
    private fun targetExtension(): Int {
        val ext = extensionMode(_state.value)
        return if (ext != ExtensionMode.NONE && extensions != null && available(ext)) ext else ExtensionMode.NONE
    }

    private fun rebindSelectorNow() {
        val s = _state.value
        val ext = extensionMode(s)
        val manager = extensions
        boundExtension = targetExtension()
        val selector = if (boundExtension != ExtensionMode.NONE && manager != null) {
            manager.getExtensionEnabledCameraSelector(baseSelector(), ext)
        } else {
            baseSelector()
        }
        val analysisOk = ext == ExtensionMode.NONE || manager == null ||
            runCatching { manager.isImageAnalysisSupported(baseSelector(), ext) }.getOrDefault(false)
        // Video keeps ImageAnalysis next to the recorder, so the remote's live preview never stops.
        // Phones that can't run three streams get them merged by CameraX (stream sharing).
        val main = if (s.mode == Mode.VIDEO) CameraController.VIDEO_CAPTURE else CameraController.IMAGE_CAPTURE
        // Each call rebinds, so order them to never pair analysis with an extension that refuses it:
        // leaving Portrait, switch the selector before analysis comes back; entering it, drop analysis first.
        if (s.mode == Mode.VIDEO) setVideoConfig()
        if (analysisOk && controller.cameraSelector != selector) controller.cameraSelector = selector
        controller.setEnabledUseCases(main or (if (analysisOk) CameraController.IMAGE_ANALYSIS else 0))
        _streamFromPreview.value = !analysisOk
        if (controller.cameraSelector != selector) controller.cameraSelector = selector
        applyCaptureMode() // Burst falls back to single in extension modes.
        applyPro()
    }

    /**
     * Offers only the video sizes and frame rates this lens can record next to preview + analysis.
     * Checked up front: once CameraX refuses a bind, the controller stays broken until the screen
     * rebinds it, so trying and stepping down isn't an option.
     */
    private fun refreshVideoOptions() {
        val lens = _state.value.lens
        val support = videoSupport.getOrPut(lens) { videoSupportFor(lens) }.ifEmpty { mapOf(VideoQuality.FHD to listOf(30)) }
        _state.update {
            val quality = CameraFormat.closestVideoQuality(it.videoQuality, support.keys.toList())
            val rates = support.getValue(quality)
            it.copy(
                videoQualities = support.keys.toList(),
                videoQuality = quality,
                videoFpsOptions = rates,
                videoFps = if (it.videoFps in rates) it.videoFps else 30,
            )
        }
    }

    private fun videoSupportFor(lens: String): Map<String, List<Int>> {
        val info = runCatching { cameraProvider?.getCameraInfo(selectorFor(lens)) }.getOrNull() ?: return emptyMap()
        val caps = Recorder.getVideoCapabilities(info)
        // The session check doesn't weigh frame rate (the Flip 5 "passes" 60 and records 30), so also
        // require a fixed [fps, fps] range from the camera itself.
        val fixedRates = info.supportedFrameRateRanges.filter { it.lower == it.upper }.map { it.upper }.toSet()
        return VideoQuality.all.mapNotNull { name ->
            val quality = VIDEO_QUALITIES.getValue(name)
            val rates = if (caps.isQualitySupported(quality, DynamicRange.SDR)) {
                VideoFpsOptions.filter { fps -> (fps == 30 || fps in fixedRates) && videoSessionSupported(info, quality, fps) }
            } else {
                emptyList()
            }
            rates.takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap().also { Log.i(TAG, "Video on $lens camera: $it") }
    }

    /** Same streams the controller binds in Video mode: 16:9 preview, the recorder, 720p analysis. */
    private fun videoSessionSupported(info: CameraInfo, quality: Quality, fps: Int): Boolean {
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build())
            .build()
        val video = VideoCapture.Builder(Recorder.Builder().setQualitySelector(QualitySelector.from(quality)).build())
            .apply { if (fps != 30) setTargetFrameRate(Range(fps, fps)) }
            .build()
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(analysisSelector(Ratio.R16_9))
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        return runCatching { info.isSessionConfigSupported(SessionConfig(listOf(preview, video, analysis))) }
            .onFailure { Log.w(TAG, "Video $quality $fps fps check failed", it) }
            .getOrDefault(false)
    }

    /** Hands the chosen video size + frame rate to the controller (rebinds the camera when they change). */
    private fun setVideoConfig() = reconfigure(::setVideoConfigNow)

    private fun setVideoConfigNow() {
        val s = _state.value
        val config = s.videoQuality to s.videoFps
        if (config == appliedVideo) return
        val quality = VIDEO_QUALITIES[s.videoQuality] ?: Quality.FHD
        controller.videoCaptureTargetFrameRate = if (s.videoFps == 30) defaultFrameRate else Range(s.videoFps, s.videoFps)
        // No fallback strategy: CameraX would quietly record a smaller size while the UI says 4K.
        controller.videoCaptureQualitySelector = QualitySelector.from(quality)
        appliedVideo = config
    }

    // endregion

    // region Capabilities, resolution, pro controls

    private fun onCameraBound() {
        val info = controller.cameraInfo ?: return
        // Zoom state fires many times per bind; the capability reads are slow on extension cameras.
        if (info === boundInfo) return
        boundInfo = info
        val exposure = info.exposureState
        val hasFront = runCatching { controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        _state.update {
            it.copy(
                hasFront = hasFront,
                hasFlash = info.hasFlashUnit(),
                exposure = exposure.exposureCompensationIndex,
                exposureMin = exposure.exposureCompensationRange.lower,
                exposureMax = exposure.exposureCompensationRange.upper,
                exposureStep = exposure.exposureCompensationStep.toFloat(),
            )
        }
        readCharacteristics()
        applyPro() // Interop options belong to the camera instance; re-send after every rebind.
    }

    /** Pro ranges + photo sizes from Camera2. Any failure just hides the feature. */
    private fun readCharacteristics() {
        val c2 = runCatching { Camera2CameraInfo.from(controller.cameraInfo ?: return) }.getOrNull() ?: return
        fun <T> get(key: CameraCharacteristics.Key<T>): T? = runCatching { c2.getCameraCharacteristic(key) }.getOrNull()

        val capabilities = get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
        val iso = get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val shutter = get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val minFocus = get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val awbModes = get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList().orEmpty()
        wbReferences = readWbReferences(c2).takeIf {
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities &&
                CameraMetadata.CONTROL_AWB_MODE_OFF in awbModes
        }
        val wbModes = awbModes
            .mapNotNull { mode -> WB_MODES.entries.find { it.value == mode }?.key }
            .ifEmpty { listOf(WhiteBalance.AUTO) }
            .let { if (wbReferences != null) it + WhiteBalance.CUSTOM else it }
        val manual = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities && iso != null && shutter != null

        val map = get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val normal = map?.getOutputSizes(ImageFormat.JPEG).orEmpty().map { Dim(it.width, it.height) }
        val high = map?.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().map { Dim(it.width, it.height) }
        highResSizes = high.toSet()
        val ratio = if (_state.value.ratio == Ratio.R16_9) 16f / 9f else 4f / 3f
        val sizes = CameraFormat.resolutionOptions(normal, high, ratio).map { it.toString() }

        _state.update {
            it.copy(
                manualSupported = manual,
                isoMin = iso?.lower ?: it.isoMin,
                isoMax = iso?.upper ?: it.isoMax,
                iso = it.iso.coerceIn(iso?.lower ?: it.isoMin, iso?.upper ?: it.isoMax),
                shutterMinNs = shutter?.lower ?: it.shutterMinNs,
                shutterMaxNs = shutter?.upper?.coerceAtMost(MAX_SHUTTER_NS) ?: it.shutterMaxNs,
                focusMax = minFocus,
                wbModes = wbModes,
                wb = if (it.wb in wbModes) it.wb else WhiteBalance.AUTO,
                resolutions = sizes,
                resolution = it.resolution?.takeIf { size -> size in sizes },
            )
        }
    }

    /**
     * The sensor's two reference lights (typically daylight and tungsten) with their colour matrices, which
     * Kelvin white balance interpolates between. Null when the lens doesn't publish them (no RAW support).
     */
    private fun readWbReferences(c2: Camera2CameraInfo): Pair<WhiteBalanceMath.Reference, WhiteBalanceMath.Reference?>? {
        fun <T> get(key: CameraCharacteristics.Key<T>): T? = runCatching { c2.getCameraCharacteristic(key) }.getOrNull()
        fun matrix(key: CameraCharacteristics.Key<ColorSpaceTransform>): DoubleArray? {
            val t = get(key) ?: return null
            val elements = arrayOfNulls<Rational>(9)
            t.copyElements(elements, 0)
            return DoubleArray(9) { elements[it]!!.toDouble() }
        }
        val kelvin1 = get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)?.let(WhiteBalanceMath::illuminantKelvin)
        val cm1 = matrix(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)
        if (kelvin1 == null || cm1 == null) return null
        val ref1 = WhiteBalanceMath.Reference(kelvin1, cm1, matrix(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1))
        val kelvin2 = get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.toInt()?.let(WhiteBalanceMath::illuminantKelvin)
        val cm2 = matrix(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)
        val ref2 = if (kelvin2 != null && cm2 != null) {
            WhiteBalanceMath.Reference(kelvin2, cm2, matrix(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2))
        } else {
            null
        }
        // Sanity check: bad calibration data shouldn't offer a slider that does nothing useful.
        return (ref1 to ref2).takeIf { WhiteBalanceMath.compute(5500, 0, ref1, ref2) != null }
    }

    /** Preview, photo and remote stream share one aspect ratio, so every screen frames the shot alike. */
    private fun applyResolutionSelectors() = reconfigure(::applyResolutionSelectorsNow)

    private fun applyResolutionSelectorsNow() {
        val s = _state.value
        val aspect = if (s.effectiveRatio == Ratio.R16_9) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        controller.previewResolutionSelector = ResolutionSelector.Builder().setAspectRatioStrategy(aspect).build()
        val chosen = CameraFormat.parse(s.resolution)
        controller.imageCaptureResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect)
            .apply {
                if (chosen == null) {
                    setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                } else {
                    setResolutionStrategy(
                        ResolutionStrategy(Size(chosen.width, chosen.height), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    )
                    // 50 MP-style sensor modes are only offered when explicitly allowed.
                    if (chosen in highResSizes) setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                }
            }
            .build()
        controller.imageAnalysisResolutionSelector = analysisSelector(s.effectiveRatio)
    }

    /** The remote stream's source: top of the adaptive-quality ladder (lower levels are scaled in software). */
    private fun analysisSelector(ratio: String): ResolutionSelector {
        val wide = ratio == Ratio.R16_9
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(
                if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY,
            )
            .setResolutionStrategy(
                ResolutionStrategy(if (wide) Size(1280, 720) else Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build()
    }

    /** Sends the full set of pro overrides (an empty set hands everything back to auto). */
    private fun applyPro() {
        val control = controller.cameraControl ?: return
        val s = _state.value
        val options = CaptureRequestOptions.Builder()
        if (s.proAvailable) {
            if (s.manualExposure) {
                options.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                options.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, s.iso)
                options.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, s.shutterNs)
            }
            val refs = wbReferences
            val custom = refs?.takeIf { s.wb == WhiteBalance.CUSTOM }
                ?.let { WhiteBalanceMath.compute(s.wbKelvin, s.wbTint, it.first, it.second) }
            if (custom != null) {
                val g = custom.gains
                val transform = IntArray(18) { i -> if (i % 2 == 0) Math.round(custom.transform[i / 2] * 10_000) else 10_000 }
                options.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
                options.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                options.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(g[0], g[1], g[2], g[3]))
                options.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, ColorSpaceTransform(transform))
            } else {
                WB_MODES[s.wb]?.takeIf { s.wb != WhiteBalance.AUTO }?.let {
                    options.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, it)
                }
            }
            if (s.manualFocus && s.focusMax > 0f) {
                options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                options.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDistance)
            }
        }
        runCatching { Camera2CameraControl.from(control).setCaptureRequestOptions(options.build()) }
            .onFailure { Log.w(TAG, "Pro controls not applied", it) }
    }

    // endregion

    // region Capture

    /**
     * Shutter from either phone. During a countdown it cancels the countdown; during a burst or
     * interval run it stops the run (like the Pixel camera).
     */
    fun shutter(requestId: Int = 0) {
        if (_state.value.countdown > 0) {
            timerJob?.cancel()
            _state.update { it.copy(countdown = 0) }
            return
        }
        if (sequenceJob?.isActive == true) {
            sequenceJob?.cancel()
            return
        }
        if (_switching.value) {
            onCaptureFailed?.invoke(requestId, "Camera is restarting")
            return
        }
        val s = _state.value
        if (s.mode == Mode.VIDEO) {
            val active = recording
            if (active != null) {
                active.stop()
            } else {
                timerJob = scope.launch {
                    for (left in s.timer downTo 1) {
                        _state.update { it.copy(countdown = left) }
                        delay(1_000)
                    }
                    _state.update { it.copy(countdown = 0) }
                    startRecording(requestId)
                }
            }
            return
        }
        if (s.capturing) return // Night captures take a moment; don't queue up shots.
        timerJob = scope.launch {
            for (left in s.timer downTo 1) {
                _state.update { it.copy(countdown = left) }
                delay(1_000)
            }
            _state.update { it.copy(countdown = 0) }
            when (s.effectiveDrive) {
                Drive.BURST -> runSequence(total = s.burstCount) { burst(requestId, s.burstCount, it) }
                Drive.INTERVAL -> runSequence(total = s.intervalShots) { interval(requestId, s.intervalSec, s.intervalShots, it) }
                else -> {
                    _state.update { it.copy(capturing = true) }
                    try {
                        val shot = takePhoto(requestId)
                        // Night needs the phone held still until the frame is processed. Any other photo
                        // frees the shutter once the sensor has it; encoding and saving carry on behind.
                        if (s.mode == Mode.NIGHT) shot.saved.await() else shot.started.await()
                    } finally {
                        _state.update { it.copy(capturing = false) }
                    }
                }
            }
        }
    }

    private fun runSequence(total: Int, block: suspend (folder: String) -> Unit) {
        val kind = if (_state.value.effectiveDrive == Drive.BURST) "Burst" else "Interval"
        val folder = kind + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        sequenceJob = scope.launch {
            _state.update { it.copy(sequenceRunning = true, sequenceTaken = 0, sequenceTotal = total, nextShotIn = 0) }
            try {
                block(folder)
            } finally {
                _state.update { it.copy(sequenceRunning = false, nextShotIn = 0, capturing = false) }
            }
        }
    }

    /**
     * Burst captures into memory and hands each JPEG to a background saver, so the camera is free for
     * the next shot as soon as the bytes are copied. (Saving straight to the gallery made every shot
     * wait for the previous file write: ~0.8 s per shot.)
     */
    private suspend fun burst(requestId: Int, count: Int, folder: String) {
        _state.update { it.copy(capturing = true) }
        val mirror = _state.value.let { it.lens == Lens.FRONT && it.mirror }
        val saves = (1..count).mapNotNull { index ->
            val shot = try {
                captureToMemory()
            } catch (e: ImageCaptureException) {
                Log.e(TAG, "Burst shot $index failed", e)
                onCaptureFailed?.invoke(requestId, e.message.orEmpty())
                return@mapNotNull null
            }
            scope.launch(Dispatchers.IO) { saveBurstShot(shot, mirror, folder, index, requestId) }
        }
        saves.joinAll()
    }

    private class MemoryShot(val jpeg: ByteArray, val rotation: Int)

    private suspend fun captureToMemory(): MemoryShot = suspendCancellableCoroutine { cont ->
        controller.takePicture(
            saveExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureStarted() {
                    if (_state.value.sound || mustPlayShutterSound()) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                }

                override fun onCaptureSuccess(image: ImageProxy) {
                    val shot = image.use { MemoryShot(it.jpegBytes(), it.imageInfo.rotationDegrees) }
                    cont.resume(shot)
                }

                override fun onError(exception: ImageCaptureException) {
                    cont.resumeWithException(exception)
                }
            },
        )
    }

    /** JPEG straight from the camera when possible; re-encode only if the pipeline handed us YUV. */
    private fun ImageProxy.jpegBytes(): ByteArray {
        if (format == ImageFormat.JPEG) {
            val buffer = planes[0].buffer
            return ByteArray(buffer.remaining()).also { buffer.get(it) }
        }
        val bitmap = toBitmap()
        return ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
            bitmap.recycle()
            it.toByteArray()
        }
    }

    /** Writes rotation (and mirror) as EXIF, like the gallery path does, then adds it to the gallery. */
    private fun saveBurstShot(shot: MemoryShot, mirror: Boolean, folder: String, index: Int, requestId: Int) {
        val name = "Farsnap_${folder}_%03d".format(Locale.US, index)
        val temp = File(app.cacheDir, "$name.jpg")
        try {
            temp.writeBytes(shot.jpeg)
            ExifInterface(temp).apply {
                resetOrientation()
                rotate(shot.rotation)
                if (mirror) flipHorizontally()
                saveAttributes()
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Farsnap/$folder")
                    put(MediaStore.MediaColumns.IS_PENDING, 1) // Hidden from the gallery until complete.
                }
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore insert failed")
            resolver.openOutputStream(uri)?.use { out -> temp.inputStream().use { it.copyTo(out) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            _state.update { it.copy(sequenceTaken = it.sequenceTaken + 1) }
            onCaptured?.invoke(requestId, name, uri)
        } catch (e: Exception) {
            Log.e(TAG, "Saving burst shot $index failed", e)
            onCaptureFailed?.invoke(requestId, "Couldn't save burst photo $index")
        } finally {
            temp.delete()
        }
    }

    /** One shot every [seconds], timed from the start of each shot, for [total] shots (0 = until stopped). */
    private suspend fun interval(requestId: Int, seconds: Int, total: Int, folder: String) {
        var index = 0
        while (total == 0 || index < total) {
            index++
            val startedAt = SystemClock.elapsedRealtime()
            _state.update { it.copy(capturing = true, nextShotIn = 0) }
            takePhoto(requestId, folder, index).saved.await() // A failed shot (camera paused) is skipped.
            _state.update { it.copy(capturing = false) }
            if (total != 0 && index >= total) break
            val next = startedAt + seconds * 1_000L
            while (true) {
                val left = next - SystemClock.elapsedRealtime()
                if (left <= 0) break
                _state.update { it.copy(nextShotIn = ((left + 999) / 1_000).toInt()) }
                delay(minOf(left, 1_000L))
            }
        }
    }

    /** Records to Movies/Farsnap; with sound if the mic permission was granted. */
    @SuppressLint("MissingPermission") // Checked right here; without it the video is silent.
    private fun startRecording(requestId: Int) {
        val name = "Farsnap_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Farsnap")
            }
        }
        val output = MediaStoreOutputOptions.Builder(app.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        recording = controller.startRecording(output, AudioConfig.create(mic), mainExecutor) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    if (_state.value.sound || mustPlayShutterSound()) shutterSound.play(MediaActionSound.START_VIDEO_RECORDING)
                    _state.update { it.copy(recording = true, recordingSeconds = 0) }
                }
                is VideoRecordEvent.Status -> {
                    val seconds = (event.recordingStats.recordedDurationNanos / 1_000_000_000L).toInt()
                    // Status fires many times a second; only a new second is worth mirroring to the remote.
                    if (seconds != _state.value.recordingSeconds) _state.update { it.copy(recordingSeconds = seconds) }
                }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    _state.update { it.copy(recording = false, recordingSeconds = 0) }
                    if (_state.value.sound || mustPlayShutterSound()) shutterSound.play(MediaActionSound.STOP_VIDEO_RECORDING)
                    val uri = event.outputResults.outputUri
                    // Some errors (e.g. camera taken away by a phone call) still leave a playable file.
                    if (uri != Uri.EMPTY) {
                        onCaptured?.invoke(requestId, name, uri)
                    } else {
                        Log.e(TAG, "Recording failed: ${event.error}", event.cause)
                        onCaptureFailed?.invoke(requestId, "Video couldn't be saved (error ${event.error})")
                    }
                }
            }
        }
    }

    private class Shot(val started: CompletableDeferred<Unit>, val saved: CompletableDeferred<Boolean>)

    /** Starts one capture. Burst and interval shots go into their own folder so runs stay together. */
    private fun takePhoto(requestId: Int, folder: String? = null, index: Int = 0): Shot {
        val shot = Shot(CompletableDeferred(), CompletableDeferred())
        val s = _state.value
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val name = if (folder == null) "Farsnap_$stamp" else "Farsnap_${folder}_%03d".format(Locale.US, index)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Farsnap" + (folder?.let { "/$it" } ?: ""))
            }
        }
        // Set explicitly, so the controller doesn't apply its own front-camera default.
        val metadata = ImageCapture.Metadata().apply { isReversedHorizontal = s.lens == Lens.FRONT && s.mirror }
        val output = ImageCapture.OutputFileOptions.Builder(app.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            .setMetadata(metadata)
            .build()
        controller.takePicture(
            output,
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() {
                    if (_state.value.sound || mustPlayShutterSound()) shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                    shot.started.complete(Unit)
                }

                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    if (_state.value.sequenceRunning) _state.update { it.copy(sequenceTaken = it.sequenceTaken + 1) }
                    onCaptured?.invoke(requestId, name, result.savedUri)
                    shot.started.complete(Unit)
                    shot.saved.complete(true)
                }

                override fun onError(e: ImageCaptureException) {
                    Log.e(TAG, "Capture failed", e)
                    onCaptureFailed?.invoke(requestId, e.message.orEmpty())
                    shot.started.complete(Unit)
                    shot.saved.complete(false)
                }
            },
        )
        return shot
    }

    /**
     * Burst trades a little quality for speed; everything else takes the best-quality path.
     * (Zero-shutter-lag isn't an option: alongside preview + analysis it fails to bind on the Flip 5.)
     */
    private fun applyCaptureMode() = reconfigure(::applyCaptureModeNow)

    private fun applyCaptureModeNow() {
        val mode = if (_state.value.effectiveDrive == Drive.BURST) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        if (controller.imageCaptureMode != mode) controller.imageCaptureMode = mode
    }

    /** Some countries (e.g. Japan, Korea) require the shutter sound; silent mode is ignored there. */
    @SuppressLint("NewApi")
    private fun mustPlayShutterSound(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && MediaActionSound.mustPlayShutterSound()

    // endregion

    fun release() {
        recording?.stop()
        saveExecutor.shutdown()
        controller.zoomState.removeObserver(zoomObserver)
        controller.clearImageAnalysisAnalyzer()
        shutterSound.release()
    }

    private companion object {
        /** Extensions looked up per lens; Photo runs in Auto only when it's listed here. */
        val PROBED_EXTENSIONS = listOf(ExtensionMode.NIGHT, ExtensionMode.BOKEH, ExtensionMode.HDR) // ExtensionMode.AUTO, ExtensionMode.FACE_RETOUCH
        /** Lets the Pro panel finish opening before the session switch freezes the main thread. */
        const val SESSION_SWITCH_DELAY_MS = 350L
        /** Long enough for the viewfinder cover to fade fully in before a restart blocks the main thread. */
        const val COVER_DELAY_MS = 180L
        /** A couple of frames for the viewfinder to re-measure at a new ratio. */
        const val RELAYOUT_MS = 50L
        val VIDEO_QUALITIES = mapOf(
            VideoQuality.UHD to Quality.UHD,
            VideoQuality.FHD to Quality.FHD,
            VideoQuality.HD to Quality.HD,
        )
        val WB_MODES = mapOf(
            WhiteBalance.AUTO to CameraMetadata.CONTROL_AWB_MODE_AUTO,
            WhiteBalance.DAYLIGHT to CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            WhiteBalance.CLOUDY to CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            WhiteBalance.INCANDESCENT to CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            WhiteBalance.FLUORESCENT to CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
        )
    }
}
