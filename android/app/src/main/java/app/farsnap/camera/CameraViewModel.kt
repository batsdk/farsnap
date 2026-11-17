package app.farsnap.camera

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.farsnap.link.CameraState
import app.farsnap.link.CaptureDone
import app.farsnap.link.CapturePhoto
import app.farsnap.link.Control
import app.farsnap.link.DEFAULT_PORT
import app.farsnap.link.Device
import app.farsnap.link.ErrorMessage
import app.farsnap.link.Focus
import app.farsnap.link.FrameType
import app.farsnap.link.Hello
import app.farsnap.link.Incoming
import app.farsnap.link.LanAdvert
import app.farsnap.link.Lens
import app.farsnap.link.LinkConnection
import app.farsnap.link.MediaReceived
import app.farsnap.link.NearbyCamera
import app.farsnap.link.PairingInfo
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewControl
import app.farsnap.link.PreviewFrame
import app.farsnap.link.RoleSwap
import app.farsnap.link.SetSettings
import app.farsnap.link.StateMessage
import app.farsnap.link.StreamStats
import app.farsnap.link.SwapRequest
import app.farsnap.link.SwapRoles
import app.farsnap.link.TrustStore
import app.farsnap.link.WifiDirectHost
import app.farsnap.link.WifiJoin
import app.farsnap.link.acceptRemote
import app.farsnap.link.qrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "FarsnapCamera"
private const val MAX_FRAMES_IN_FLIGHT = 2
private const val PAIRING_FILE = "pairing-uri.txt"
private const val RECONNECT_GRACE_MS = 60_000L
/** Viewfinder-copy fallback (extension modes without ImageAnalysis): ~15 fps is plenty. */
private const val PREVIEW_COPY_INTERVAL_MS = 66L
/** Keeps the Wi-Fi Direct group owner listening for discovery (one listen lasts about two minutes). */
private const val P2P_LISTEN_INTERVAL_MS = 90_000L

data class PairingUiState(
    val qr: ImageBitmap? = null,
    /** This session's pairing code, for remotes that found this phone nearby instead of scanning. */
    val code: String? = null,
    /** Wi-Fi Direct network name, or null when only same-Wi-Fi pairing is possible. */
    val directNetwork: String? = null,
    /** Wi-Fi Direct group still coming up; [qr] only covers the shared Wi-Fi until then. */
    val directStarting: Boolean = false,
    val peerName: String? = null,
    val shots: Int = 0,
    val lastPhoto: Uri? = null,
    val stream: StreamStats? = null,
    /** Remote that just dropped; for a grace period we wait for it instead of showing the QR. */
    val reconnectingPeer: String? = null,
)

/** Camera phone: pairs with a remote, streams the preview, and runs its commands on [engine]. */
class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    val engine = CameraEngine(app, viewModelScope, ::onPreviewFrame, analysisExecutor).apply {
        onCaptured = { id, name, uri ->
            _pairing.update { it.copy(shots = it.shots + 1, lastPhoto = uri) }
            reply(CaptureDone(id, name))
            if (uri != null && state.value.saveOnRemote) media.enqueue(MediaSender.Item(uri, name, id))
        }
        onCaptureFailed = { id, message -> reply(ErrorMessage(id, "capture_failed", message)) }
    }

    /** Mirrored to the remote on every change. */
    val camera: StateFlow<CameraState> = engine.state

    /** Full-quality copies for the remote (Save on remote). */
    private val media = MediaSender(app, viewModelScope).apply { onDelivered = ::onDelivered }
    /** Shots queued for one remote aren't sent to a different one. */
    private var lastRemoteId: String? = null

    private val _swapped = Channel<Unit>(Channel.CONFLATED)
    /** Fires once the roles are swapped: the screen switches to the remote. */
    val swapped: Flow<Unit> = _swapped.receiveAsFlow()

    /** Set when this phone was the remote a moment ago (role swap): reuse its code and network. */
    private val handoff = RoleSwap.take()
    private val _pairing = MutableStateFlow(PairingUiState(reconnectingPeer = handoff?.peerName))
    val pairing: StateFlow<PairingUiState> = _pairing.asStateFlow()

    private val code = handoff?.code ?: (100000..999999).random().toString()
    private val trust = TrustStore(app)
    /** Group this phone hosts. None after a swap from a phone that joined someone else's group. */
    private var wifiDirect: WifiDirectHost? = handoff?.group ?: WifiDirectHost(app).takeIf { handoff?.wifi == null }
    private var group: WifiDirectHost.Group? = handoff?.groupInfo
    /** The other phone's group, joined back when this phone was the remote; kept until we leave. */
    private var joinedWifi: WifiJoin? = handoff?.wifi
    @Volatile private var peer: Hello? = null
    private var started = false
    private var server: ServerSocket? = null
    @Volatile private var connection: LinkConnection? = null
    private val framesInFlight = AtomicInteger(0)
    private val seq = AtomicInteger(0)
    private val quality = AdaptiveQuality()
    private var graceJob: Job? = null
    private val lanAdvert = LanAdvert(app)
    private var advertising: Job? = null
    /** Remote asked to stop the stream (its app is in the background). */
    @Volatile private var previewWanted = true

    init {
        viewModelScope.launch { engine.streamFromPreview.collectLatest { if (it) copyViewfinder() } }
        viewModelScope.launch { phoneHealth(app).collect(engine::setHealth) }
        if (handoff != null) waitForReturningPeer()
    }

    fun apply(set: SetSettings) = engine.apply(set)

    fun focus(x: Float, y: Float) = engine.focus(x, y)

    fun shutter() = engine.shutter()

    fun setPaused(paused: Boolean) = engine.setPaused(paused)

    /** Asks the remote to take over as the camera; it answers with `swap` and we become the remote. */
    fun requestSwap() {
        val s = camera.value
        if (s.recording || s.sequenceRunning) return // Leaving would cut the video or run short.
        reply(SwapRequest)
    }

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
            // After a swap the group (ours, or the one we joined) is already up.
            if (handoff?.group == null && wifiDirect != null) {
                // Creating the group takes seconds: show a same-Wi-Fi QR meanwhile, then swap in the full one.
                publishPairing(null, directStarting = true)
                val (ssid, passphrase) = trust.wifiDirectCredentials()
                group = wifiDirect?.start(ssid, passphrase)
            }
            val group = group
            Log.i(TAG, if (group != null) "Wi-Fi Direct group ${group.ssid} up, owner ${group.ownerAddress}" else "No Wi-Fi Direct group")
            publishPairing(group, directStarting = false)
            advertise(true)
            serve(socket)
        }
    }

    private fun publishPairing(group: WifiDirectHost.Group?, directStarting: Boolean) {
        val hosts = (listOfNotNull(group?.ownerAddress) + Device.localAddresses()).distinct()
        val me = Device.identity(getApplication())
        val uri = PairingInfo(hosts, DEFAULT_PORT, code, group?.ssid, group?.passphrase, me.name, me.id).toUri()
        Log.i(TAG, "Pairing URI: $uri")
        // `make pair` reads this via `adb run-as` (debug builds only) to pair the emulator.
        File(getApplication<Application>().cacheDir, PAIRING_FILE).writeText(uri)
        _pairing.update { it.copy(qr = qrCode(uri), code = code, directNetwork = group?.ssid, directStarting = directStarting) }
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
            peer = hello
            advertise(false)
            Log.i(TAG, "Link up: ${hello.name} from ${conn.peerAddress}")
            if (hello.id != lastRemoteId) media.clear()
            lastRemoteId = hello.id
            framesInFlight.set(0)
            quality.reset()
            previewWanted = true
            graceJob?.cancel()
            _pairing.update { it.copy(peerName = hello.name, reconnectingPeer = null) }
            val keepAlive = conn.keepAlive(viewModelScope)
            val transfers = media.start(conn)
            val sync = viewModelScope.launch {
                camera.collect { state ->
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
                transfers.cancel()
                keepAlive.cancel()
                conn.close()
                connection = null
                peer = null
                _pairing.update { it.copy(peerName = null, stream = null, reconnectingPeer = hello.name) }
                waitForReturningPeer()
                if (!socket.isClosed) advertise(true)
            }
        }
    }

    /**
     * Lets remotes nearby find this phone without the QR: NSD on the current Wi-Fi, and Wi-Fi Direct
     * service discovery with the group's credentials. Only while no remote is connected.
     */
    private fun advertise(on: Boolean) {
        advertising?.cancel()
        advertising = null
        if (!on) {
            lanAdvert.stop()
            wifiDirect?.stopAdvertising()
            return
        }
        val me = Device.identity(getApplication())
        lanAdvert.start(me, DEFAULT_PORT)
        val host = wifiDirect ?: return
        val group = group ?: return
        host.advertise(me.name, NearbyCamera.directTxt(me, DEFAULT_PORT, group))
        advertising = viewModelScope.launch {
            while (isActive) {
                delay(P2P_LISTEN_INTERVAL_MS)
                host.listen()
            }
        }
    }

    /** For a grace period the dropped (or swapping) remote is expected back, instead of showing the QR. */
    private fun waitForReturningPeer() {
        graceJob?.cancel()
        graceJob = viewModelScope.launch {
            delay(RECONNECT_GRACE_MS)
            _pairing.update { it.copy(reconnectingPeer = null) }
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
        if (msg is MediaReceived) {
            media.onReceived(msg)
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
                is CapturePhoto -> engine.shutter(msg.id)
                is SetSettings -> engine.apply(msg)
                is Focus -> engine.focus(msg.x, msg.y)
                is SwapRoles -> becomeRemote(msg)
                else -> Unit
            }
        }
    }

    /** The remote has its copy. With Save on camera off, ours goes; it's only kept when delivery failed. */
    private fun onDelivered(uri: Uri, ok: Boolean) {
        if (!ok || camera.value.saveOnCamera) return
        val deleted = runCatching { getApplication<Application>().contentResolver.delete(uri, null, null) > 0 }
            .onFailure { Log.w(TAG, "Couldn't delete $uri after sending it", it) }
            .getOrDefault(false)
        if (deleted) _pairing.update { if (it.lastPhoto == uri) it.copy(lastPhoto = null) else it }
    }

    /**
     * The remote is now listening as the camera. Hand our network and its address to the remote
     * screen; it connects back with the one-time code. Our server and link close when this screen goes.
     */
    private fun becomeRemote(msg: SwapRoles) {
        val s = camera.value
        val host = connection?.peerAddress
        if (host == null || s.recording || s.sequenceRunning) return
        val hello = peer
        RoleSwap.hand(
            RoleSwap.Handoff(
                target = PairingInfo(listOf(host), msg.port, msg.code, name = hello?.name, id = hello?.id),
                peerName = hello?.name,
                group = wifiDirect,
                groupInfo = group,
                wifi = joinedWifi,
            ),
        )
        wifiDirect = null // Now owned by the handoff; onCleared mustn't tear it down.
        joinedWifi = null
        _swapped.trySend(Unit)
    }

    private fun canSend(): LinkConnection? {
        val conn = connection
        return if (conn == null || !previewWanted || framesInFlight.get() >= MAX_FRAMES_IN_FLIGHT) null else conn
    }

    /** ImageAnalysis callback (background thread). Drops frames while the remote is behind. */
    private fun onPreviewFrame(image: ImageProxy) {
        val conn = canSend()
        if (conn == null) {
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
        send(conn, cropped, rotation)
    }

    /**
     * Fallback stream for extension modes that can't run ImageAnalysis: copy the on-screen viewfinder.
     * It's already upright, and mirrored for the front camera; un-mirror it so the remote handles the
     * mirror setting the same way as for analysis frames.
     */
    private suspend fun copyViewfinder() {
        while (viewModelScope.isActive) {
            delay(PREVIEW_COPY_INTERVAL_MS)
            val conn = canSend() ?: continue
            val bitmap = withContext(Dispatchers.Main) { engine.previewBitmap?.invoke() } ?: continue
            val front = camera.value.lens == Lens.FRONT
            withContext(Dispatchers.Default) {
                val upright = if (front) bitmap.mirrored() else bitmap
                send(conn, upright, rotation = 0)
            }
        }
    }

    private fun Bitmap.mirrored(): Bitmap =
        Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { preScale(-1f, 1f) }, true).also { recycle() }

    private fun send(conn: LinkConnection, source: Bitmap, rotation: Int) {
        val level = quality.level
        val bitmap = source.scaledToFit(level.maxSide)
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
        engine.release()
        analysisExecutor.shutdown()
        connection?.close()
        server?.close()
        lanAdvert.stop()
        wifiDirect?.stop()
        joinedWifi?.release()
        File(getApplication<Application>().cacheDir, PAIRING_FILE).delete() // Its code is dead now.
    }
}
