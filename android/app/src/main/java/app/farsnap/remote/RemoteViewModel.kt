package app.farsnap.remote

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import app.farsnap.link.Incoming
import app.farsnap.link.KnownCamera
import app.farsnap.link.LinkConnection
import app.farsnap.link.LinkRejected
import app.farsnap.link.MediaBegin
import app.farsnap.link.MediaEnd
import app.farsnap.link.MediaGet
import app.farsnap.link.MediaKind
import app.farsnap.link.MediaReceived
import app.farsnap.link.MediaShot
import app.farsnap.link.MediaUnavailable
import app.farsnap.link.NearbyCamera
import app.farsnap.link.Mode
import app.farsnap.link.PairingInfo
import app.farsnap.link.PreviewAck
import app.farsnap.link.PreviewControl
import app.farsnap.link.PreviewFrame
import app.farsnap.link.RejectReason
import app.farsnap.link.RoleSwap
import app.farsnap.link.SetSettings
import app.farsnap.link.StateMessage
import app.farsnap.link.StreamStats
import app.farsnap.link.SwapRequest
import app.farsnap.link.SwapRoles
import app.farsnap.link.TrustStore
import app.farsnap.link.Welcome
import app.farsnap.link.WifiDirectHost
import app.farsnap.link.WifiJoin
import app.farsnap.link.connectToCamera
import app.farsnap.link.discoverCameras
import app.farsnap.link.stopWifiDirectDiscovery
import app.farsnap.link.joinWifi
import app.farsnap.ui.gallery.GalleryShot
import app.farsnap.ui.gallery.MediaImages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

private const val TAG = "FarsnapRemote"
/** Roughly a minute of retries (1 s, 2 s, then every 3 s) before giving up on a dropped camera. */
private const val MAX_RECONNECT_ATTEMPTS = 20

/** A decoded stream frame; the screen turns it upright as it draws, instead of copying every frame rotated. */
class LiveFrame(val image: ImageBitmap, val rotation: Int)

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

    private val _nearby = MutableStateFlow<List<NearbyCamera>>(emptyList())
    /** Unpaired cameras advertising nearby (same Wi-Fi or Wi-Fi Direct); pick one and type its code. */
    val nearby: StateFlow<List<NearbyCamera>> = _nearby.asStateFlow()
    private var discovery: Job? = null
    /** Everything discovery last reported; re-split into known/unknown when the remembered list changes. */
    private var found: List<NearbyCamera> = emptyList()
    /** Cameras already connected to from this screen: no auto-connect to them again (no loop on failure or Disconnect). */
    private val autoConnected = mutableSetOf<String>()

    private val _preview = MutableStateFlow<LiveFrame?>(null)
    val preview: StateFlow<LiveFrame?> = _preview.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)
    /** One-off messages for a snackbar. */
    val events = _events.receiveAsFlow()

    private val _camera = MutableStateFlow(CameraState())
    /** Mirror of the camera phone's settings; drives the same camera UI as on the camera phone. */
    val camera: StateFlow<CameraState> = _camera.asStateFlow()

    private val _stream = MutableStateFlow<StreamStats?>(null)
    /** Link health reported by the camera; drives the quality dot. */
    val stream: StateFlow<StreamStats?> = _stream.asStateFlow()

    private val receiver = MediaReceiver(app)
    private val _transfer = MutableStateFlow<TransferProgress?>(null)
    /** Photo or video arriving from the camera phone (Save on remote); drives a progress pill. */
    val transfer: StateFlow<TransferProgress?> = _transfer.asStateFlow()

    private val _gallery = MutableStateFlow<List<GalleryShot>>(emptyList())
    /** This session's shots on the camera phone, oldest first; full quality once fetched or saved here. */
    val gallery: StateFlow<List<GalleryShot>> = _gallery.asStateFlow()
    /** Camera the gallery belongs to: a different one starts it afresh. */
    private var galleryCamera: String? = null

    private val _captures = MutableStateFlow(0)
    /** Increments on every confirmed capture; drives the shutter flash. */
    val captures: StateFlow<Int> = _captures.asStateFlow()

    private val _swapped = Channel<Unit>(Channel.CONFLATED)
    /** Fires once the roles are swapped: the screen switches to the camera. */
    val swapped: Flow<Unit> = _swapped.receiveAsFlow()

    private var connection: LinkConnection? = null
    private var session: Job? = null
    /** Joined camera network; released when the session ends unless a role swap takes it along. */
    private var wifi: WifiJoin? = null
    /** After a swap from the camera role: the Wi-Fi Direct group this phone still hosts for the link. */
    private var group: WifiDirectHost? = null
    private var groupInfo: WifiDirectHost.Group? = null
    private var swapping = false
    private val requestIds = AtomicInteger(0)
    /** False while this app is in the background: no point streaming to a hidden screen. */
    @Volatile private var previewActive = true

    private var leftoverRemoved = false

    init {
        receiver.clearReviews() // Left over from a session that ended with the app killed.
        // This phone was the camera a moment ago: connect back to the other phone, now the camera.
        RoleSwap.take()?.let { handoff ->
            wifi = handoff.wifi
            group = handoff.group
            groupInfo = handoff.groupInfo
            handoff.target?.let { connect(it, swap = true) }
        }
    }

    /**
     * This phone's own group, left over from being the camera when the app died, owns 192.168.49.1 like
     * the camera's group does; remove it before connecting. Checked at connect time, since the
     * permission it needs may only be granted after this screen opened.
     */
    private suspend fun removeLeftoverGroup() {
        if (leftoverRemoved || group != null) return // A group from a role swap is the live link.
        val ssid = trust.ownWifiDirectSsid() ?: return
        val host = WifiDirectHost(getApplication())
        if (!host.hasPermission()) return
        leftoverRemoved = true
        host.removeLeftover(ssid)
    }

    /** Accepts a scanned QR / opened link. Returns false if it isn't a Farsnap code. */
    fun onScanned(text: String): Boolean {
        val info = PairingInfo.parse(text) ?: return false
        connect(info)
        return true
    }

    fun connectKnown(camera: KnownCamera) = connect(camera.pairingInfo())

    /** [code] is the one on the camera's screen. */
    fun connectNearby(camera: NearbyCamera, code: String) = connect(camera.pairingInfo(code), typedCode = true)

    /**
     * Looks for cameras while the scan screen is up. A remembered one connects on its own (once per
     * visit to this screen); others are listed for [connectNearby]. [wifiDirect]: permission granted.
     */
    fun startDiscovery(wifiDirect: Boolean) {
        discovery?.cancel()
        discovery = viewModelScope.launch {
            discoverCameras(getApplication(), Device.identity(getApplication()), wifiDirect).collect { cameras ->
                found = cameras
                val known = cameras.filter { trust.camera(it.id) != null }
                _nearby.value = cameras - known.toSet()
                val auto = known.firstOrNull { it.id !in autoConnected } ?: return@collect
                if (_status.value != RemoteStatus.Scanning || session?.isActive == true) return@collect
                autoConnected += auto.id
                Log.i(TAG, "Remembered camera ${auto.name} nearby, connecting")
                connect(auto.pairingInfo(code = ""))
            }
        }
    }

    fun stopDiscovery() {
        discovery?.cancel()
        discovery = null
        found = emptyList()
        _nearby.value = emptyList()
    }

    fun forget(camera: KnownCamera) {
        trust.forgetCamera(camera.id)
        _known.value = trust.knownCameras()
        _nearby.value = found.filter { trust.camera(it.id) == null } // A forgotten camera nearby is listed again.
    }

    /**
     * One session = first connect plus automatic reconnects. A drop (phone call, app frozen in the
     * background, out of range) keeps the session alive and retries with the remembered token, so it
     * works even after the camera app restarted with a new code.
     *
     * [swap]: the other phone is just starting its camera after a role swap, so the first connect is
     * retried like a reconnect instead of failing at once. [typedCode]: the code was typed, not scanned.
     */
    private fun connect(info: PairingInfo, swap: Boolean = false, typedCode: Boolean = false) {
        if (session?.isActive == true) return
        info.id?.let(autoConnected::add) // Disconnecting from it shouldn't trigger an auto-connect right back.
        session = viewModelScope.launch {
            removeLeftoverGroup()
            var peerName: String? = null
            var attempts = 0
            try {
                while (isActive) {
                    try {
                        val joined = wifi
                        if ((joined == null || joined.lost) && info.ssid != null && info.passphrase != null) {
                            joined?.release()
                            _status.value = peerName?.let(RemoteStatus::Reconnecting)
                                ?: RemoteStatus.Connecting("Joining ${info.name ?: "camera"}…")
                            // The scan screen's Nearby search would keep the radio busy during the join.
                            stopDiscovery()
                            stopWifiDirectDiscovery(getApplication())
                            // Declined or out of range: still try the addresses on the current network.
                            val joinStart = System.currentTimeMillis()
                            wifi = joinWifi(getApplication(), info.ssid, info.passphrase)
                            // scripts/p2p_check.sh reads these lines.
                            Log.i(TAG, if (wifi != null) "Wi-Fi Direct joined ${info.ssid} in ${System.currentTimeMillis() - joinStart} ms"
                                else "Wi-Fi Direct join failed or declined: ${info.ssid}")
                        }
                        if (peerName == null) {
                            _status.value = RemoteStatus.Connecting(if (swap) "Switching roles…" else "Connecting…")
                        }
                        val token = trust.camera(info.id)?.token
                        val factory = wifi?.socketFactory ?: SocketFactory.getDefault() // Group owner: plain sockets.
                        val (conn, welcome) = connectToCamera(info, token, Device.identity(getApplication()), factory)
                        Log.i(TAG, "Link up: ${welcome.name} at ${conn.peerAddress}:${info.port} via ${if (wifi != null) "Wi-Fi Direct" else "current network"}")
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
                                typedCode -> "That code didn't match. Check the code on the camera phone and try again."
                                else -> "That QR code has expired. Scan the one on screen now."
                            },
                        )
                        return@launch
                    } catch (e: IOException) {
                        Log.i(TAG, "Link closed", e)
                    }
                    if (!isActive) return@launch
                    val name = peerName
                    if ((name == null && !swap) || ++attempts > MAX_RECONNECT_ATTEMPTS) {
                        _status.value = RemoteStatus.Failed(
                            when {
                                name != null -> "Lost the connection to $name."
                                swap -> "${info.name ?: "The other phone"} didn't start its camera. Pair again with the QR code."
                                else -> "Couldn't reach the camera. Keep both phones close and make sure it's on the camera screen."
                            },
                        )
                        return@launch
                    }
                    if (name != null) _status.value = RemoteStatus.Reconnecting(name)
                    delay(minOf(attempts, 3) * 1_000L)
                }
            } finally {
                connection?.close()
                connection = null
                wifi?.release() // Null if a role swap took it.
                wifi = null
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
            if (welcome.id != galleryCamera) {
                galleryCamera = welcome.id
                _gallery.value = emptyList()
                withContext(Dispatchers.IO) { receiver.clearReviews() }
            }
            // Fetches cut off by the drop (or still waiting): the camera may have restarted and forgotten them.
            _gallery.value.filter { it.progress != null }.forEach { conn.send(MediaGet(it.id)) }
            _status.value = RemoteStatus.Connected(welcome.name)
            conn.incoming().collect { onIncoming(conn, it) }
        } finally {
            keepAlive.cancel()
            conn.close()
            connection = null
            _stream.value = null
            receiver.abortAll() // The camera resends unconfirmed shots after the reconnect.
            _transfer.value = null
            _gallery.update { list -> list.map { if (it.progress != null) it.copy(progress = 0f) else it } }
        }
    }

    private fun remember(info: PairingInfo, welcome: Welcome, oldToken: String?) {
        val token = welcome.token ?: oldToken ?: return // e.g. a test camera that hands out no token
        // A role swap connects by bare address; keep the Wi-Fi details from the original QR pairing.
        val before = trust.camera(welcome.id)?.takeIf { info.ssid == null }
        trust.saveCamera(
            KnownCamera(
                id = welcome.id,
                name = welcome.name,
                token = token,
                hosts = (info.hosts + before?.hosts.orEmpty()).distinct(),
                port = info.port,
                ssid = info.ssid ?: before?.ssid,
                passphrase = info.passphrase ?: before?.passphrase,
                lastUsed = System.currentTimeMillis(),
            ),
        )
        _known.value = trust.knownCameras()
    }

    fun scanAgain() {
        disconnect()
        _status.value = RemoteStatus.Scanning
    }

    /**
     * This phone becomes the camera. The camera gets a one-time code and connects back to us; our
     * network goes with the handoff so the link's Wi-Fi stays up. Also the answer to `swap.request`.
     */
    fun swapRoles() {
        val conn = connection ?: return
        val s = _camera.value
        if (swapping || s.recording || s.sequenceRunning) return
        swapping = true
        viewModelScope.launch {
            val code = (100000..999999).random().toString()
            try {
                conn.send(SwapRoles(code, DEFAULT_PORT))
            } catch (_: IOException) {
                swapping = false
                _events.send("Couldn't swap: the camera phone isn't reachable.")
                return@launch
            }
            val peerName = (_status.value as? RemoteStatus.Connected)?.peerName
            RoleSwap.hand(RoleSwap.Handoff(code = code, peerName = peerName, group = group, groupInfo = groupInfo, wifi = wifi))
            wifi = null
            group = null
            groupInfo = null
            disconnect()
            _swapped.send(Unit)
        }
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

    /** Gallery wants [shot] at full quality; it arrives as a `review` transfer (sent again after a reconnect). */
    fun fetch(shot: GalleryShot) {
        if (shot.uri != null) return
        updateShot(shot.id) { it.copy(progress = 0f, unavailable = false) }
        send(MediaGet(shot.id))
    }

    /** Changes the gallery entry for [id], adding it first if this is the first we hear of it. */
    private fun updateShot(id: Long, name: String = "", kind: String = MediaKind.PHOTO, change: (GalleryShot) -> GalleryShot) {
        _gallery.update { list ->
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) list + change(GalleryShot(id, name, kind)) else list.toMutableList().apply { set(i, change(get(i))) }
        }
    }

    private suspend fun onIncoming(conn: LinkConnection, incoming: Incoming) {
        when (incoming) {
            is Incoming.Preview -> {
                val image = withContext(Dispatchers.Default) { decode(incoming.frame) }
                conn.send(PreviewAck(incoming.frame.seq))
                if (image != null) _preview.value = image
            }
            is Incoming.Media -> {
                val progress = withContext(Dispatchers.IO) { receiver.chunk(incoming.chunk) } ?: return
                // A chunk is 128 KB: a big video would redraw hundreds of times for the same percentage.
                if (progress.review) {
                    val shown = _gallery.value.find { it.id == progress.shot }?.progress
                    if (shown == null || (shown * 100).toInt() != progress.percent) updateShot(progress.shot) { it.copy(progress = progress.fraction) }
                } else if (progress.percent != _transfer.value?.percent) {
                    _transfer.value = progress
                }
            }
            is Incoming.Message -> when (val msg = incoming.control) {
                is CaptureDone -> {
                    if (_camera.value.mode != Mode.VIDEO) _captures.value++ // The white flash is a photo cue.
                    // Runs show progress in their own pill; a message per photo would be noise.
                    // With Save on remote, the message waits until the copy has arrived here.
                    if (!_camera.value.sequenceRunning && !_camera.value.saveOnRemote) _events.send("Saved on the camera phone")
                }
                is MediaShot -> {
                    val thumb = msg.thumb?.let { withContext(Dispatchers.Default) { decodeThumb(it) } }
                    updateShot(msg.shot, msg.name, msg.kind) { it.copy(name = msg.name, kind = msg.kind, thumb = thumb ?: it.thumb) }
                }
                is MediaUnavailable -> updateShot(msg.shot) { it.copy(progress = null, unavailable = it.uri == null) }
                is MediaBegin -> {
                    val opened = withContext(Dispatchers.IO) { receiver.begin(msg) }
                    if (msg.review) {
                        updateShot(msg.shot, msg.name, msg.kind) { it.copy(progress = if (opened) 0f else null) }
                        if (!opened) _events.send("Couldn't load that shot: this phone may be out of space.")
                    } else {
                        _transfer.value = if (opened) TransferProgress(msg.name, msg.kind, 0, msg.size, inRun = msg.folder != null) else null
                    }
                }
                is MediaEnd -> {
                    val received = withContext(Dispatchers.IO) { receiver.end(msg) }
                    val uri = received?.uri
                    conn.send(MediaReceived(msg.transferId, ok = uri != null))
                    val begin = received?.begin
                    if (begin != null && begin.shot != 0L && (uri != null || begin.review)) onShotArrived(begin, uri)
                    if (begin?.review == true) {
                        if (uri == null) _events.send("Couldn't load that shot. Open it again to retry.")
                        return
                    }
                    val inRun = _transfer.value?.inRun == true
                    _transfer.value = null
                    when {
                        uri == null -> _events.send("Couldn't save a copy on this phone. It's kept on the camera phone.")
                        inRun || _camera.value.sequenceRunning -> Unit // Burst/interval shots: no message per photo.
                        _camera.value.saveOnCamera -> _events.send("Saved on both phones")
                        else -> _events.send("Saved on this phone")
                    }
                }
                is StateMessage -> _camera.value = msg.camera
                is StreamStats -> _stream.value = msg
                is ErrorMessage -> _events.send("Camera error: ${msg.message.ifEmpty { msg.code }}")
                SwapRequest -> swapRoles()
                else -> Unit
            }
        }
    }

    /** The full-quality file is here (gallery fetch or Save on remote); null = a fetch that failed. */
    private suspend fun onShotArrived(begin: MediaBegin, uri: Uri?) {
        updateShot(begin.shot, begin.name, begin.kind) { it.copy(uri = uri ?: it.uri, progress = null) }
        // Announced without a thumbnail (or not at all yet): make one from our copy.
        if (uri == null || _gallery.value.find { it.id == begin.shot }?.thumb != null) return
        val thumb = withContext(Dispatchers.IO) { MediaImages.thumbnail(getApplication(), uri, begin.kind == MediaKind.VIDEO) } ?: return
        updateShot(begin.shot) { it.copy(thumb = it.thumb ?: thumb.asImageBitmap()) }
    }

    private fun decodeThumb(base64: String): ImageBitmap? = runCatching {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()

    private fun decode(frame: PreviewFrame): LiveFrame? {
        val bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size) ?: return null
        return LiveFrame(bitmap.asImageBitmap(), frame.rotation)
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
        receiver.clearReviews()
        wifi?.release()
        group?.stop()
    }
}
