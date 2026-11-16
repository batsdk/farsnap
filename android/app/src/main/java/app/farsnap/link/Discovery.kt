package app.farsnap.link

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.net.Inet4Address
import java.net.InetAddress

private const val TAG = "FarsnapDiscovery"
const val SERVICE_TYPE = "_farsnap._tcp"
/** Wi-Fi Direct service discovery stops on its own; ask again this often. */
private const val P2P_REFRESH_MS = 15_000L
/** Wi-Fi Direct has no "service lost" event: drop a camera not heard from for this long. */
private const val P2P_EXPIRE_MS = 50_000L

/**
 * A camera found without a QR code (docs/PROTOCOL.md §2): on the same Wi-Fi via NSD, or over the air
 * via Wi-Fi Direct service discovery, which also carries its group's credentials.
 */
data class NearbyCamera(
    val id: String,
    val name: String,
    val port: Int,
    /** Addresses on the shared Wi-Fi; no network to join. */
    val lanHosts: List<String> = emptyList(),
    val direct: Direct? = null,
) {
    data class Direct(val ssid: String, val passphrase: String, val ownerAddress: String)

    /** Prefers the shared Wi-Fi (no "connect to device" prompt); falls back to joining the group. */
    fun pairingInfo(code: String): PairingInfo =
        if (lanHosts.isNotEmpty()) PairingInfo(lanHosts, port, code, name = name, id = id)
        else PairingInfo(listOfNotNull(direct?.ownerAddress), port, code, direct?.ssid, direct?.passphrase, name, id)

    companion object {
        /** TXT record the camera advertises over Wi-Fi Direct; null if it isn't a usable Farsnap one. */
        fun fromDirectTxt(txt: Map<String, String>): NearbyCamera? {
            if (txt["v"]?.toIntOrNull() != PROTOCOL_VERSION) return null
            val id = txt["id"] ?: return null
            val port = txt["port"]?.toIntOrNull() ?: return null
            val ssid = txt["ssid"] ?: return null
            val pass = txt["pass"] ?: return null
            val host = txt["host"] ?: return null
            return NearbyCamera(id, txt["name"] ?: "Camera", port, direct = Direct(ssid, pass, host))
        }

        fun directTxt(me: Identity, port: Int, group: WifiDirectHost.Group): Map<String, String> = mapOf(
            "v" to PROTOCOL_VERSION.toString(),
            "id" to me.id,
            "name" to me.name,
            "port" to port.toString(),
            "ssid" to group.ssid,
            "pass" to group.passphrase,
            "host" to group.ownerAddress,
        )

        /** The same camera can show up on both paths; one entry per id with everything known. */
        fun merge(lan: Collection<NearbyCamera>, direct: Collection<NearbyCamera>): List<NearbyCamera> =
            (lan + direct).groupBy { it.id }.map { (_, found) ->
                found.reduce { a, b ->
                    a.copy(
                        lanHosts = (a.lanHosts + b.lanHosts).distinct(),
                        direct = a.direct ?: b.direct,
                        port = if (a.lanHosts.isNotEmpty()) a.port else b.port,
                    )
                }
            }.sortedBy { it.name }
    }
}

/** Camera side: advertises on the current Wi-Fi via NSD. Unregister with [stop]. */
class LanAdvert(context: Context) {
    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.RegistrationListener? = null

    fun start(me: Identity, port: Int) {
        val nsd = nsd ?: return
        if (listener != null) return
        val info = NsdServiceInfo().apply {
            serviceName = me.name
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("v", PROTOCOL_VERSION.toString())
            setAttribute("id", me.id)
            setAttribute("name", me.name)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
            Log.i(TAG, "NSD advertised as ${info.serviceName}")
        }
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {
            Log.w(TAG, "NSD advertise failed: $error")
        }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        listener = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { Log.w(TAG, "NSD advertise failed", it); listener = null }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        runCatching { nsd?.unregisterService(l) }
    }
}

/**
 * Remote side: cameras advertising nearby, updated as they come and go. Wi-Fi Direct discovery runs
 * only when [wifiDirect] is true (it needs the Nearby devices / location permission).
 */
fun discoverCameras(context: Context, me: Identity, wifiDirect: Boolean): Flow<List<NearbyCamera>> = callbackFlow {
    val lan = mutableMapOf<String, NearbyCamera>() // by NSD service name
    val direct = mutableMapOf<String, Pair<NearbyCamera, Long>>() // by camera id, with last seen
    fun publish() {
        val now = System.currentTimeMillis()
        direct.values.removeAll { now - it.second > P2P_EXPIRE_MS }
        trySend(NearbyCamera.merge(lan.values, direct.values.map { it.first }).filterNot { it.id == me.id })
    }
    // All map changes happen on this flow's coroutine; callbacks just post here.
    val updates = Channel<() -> Unit>(Channel.UNLIMITED)
    launch { for (update in updates) { update(); publish() } }

    val stopLan = browseLan(context, this) { event -> updates.trySend { event(lan) } }
    val stopDirect = if (wifiDirect) {
        browseDirect(context, this) { camera -> updates.trySend { direct[camera.id] = camera to System.currentTimeMillis() } }
    } else null
    if (stopDirect != null) launch {
        while (true) {
            delay(P2P_REFRESH_MS)
            updates.trySend { } // Expires cameras that stopped answering.
        }
    }
    publish()
    awaitClose {
        stopLan()
        stopDirect?.invoke()
    }
}.distinctUntilChanged()

/** NSD browse + resolve; [onEvent] edits the LAN map. Returns a function that stops browsing. */
private fun browseLan(context: Context, scope: CoroutineScope, onEvent: ((MutableMap<String, NearbyCamera>) -> Unit) -> Unit): () -> Unit {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return {}
    // Before Android 14 NSD resolves one service at a time; queue them.
    val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val resolver = scope.launch(Dispatchers.IO) {
        for (service in toResolve) {
            val resolved = resolve(nsd, service) ?: continue
            val camera = resolved.toNearbyCamera() ?: continue
            onEvent { it[service.serviceName] = camera }
        }
    }
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            toResolve.trySend(info)
        }

        override fun onServiceLost(info: NsdServiceInfo) = onEvent { it.remove(info.serviceName) }
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, error: Int) {
            Log.w(TAG, "NSD browse failed: $error")
        }
        override fun onStopDiscoveryFailed(serviceType: String, error: Int) = Unit
    }
    val started = runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        .onFailure { Log.w(TAG, "NSD browse failed", it) }.isSuccess
    return {
        if (started) runCatching { nsd.stopServiceDiscovery(listener) }
        toResolve.close()
        resolver.cancel()
    }
}

@Suppress("DEPRECATION") // resolveService still works on 34+, and is the only option below it.
private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? {
    val result = CompletableDeferred<NsdServiceInfo?>()
    nsd.resolveService(service, object : NsdManager.ResolveListener {
        override fun onServiceResolved(info: NsdServiceInfo) {
            result.complete(info)
        }

        override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
            Log.i(TAG, "NSD resolve failed for ${info.serviceName}: $error")
            result.complete(null)
        }
    })
    return result.await()
}

private fun NsdServiceInfo.toNearbyCamera(): NearbyCamera? {
    val txt = attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8).orEmpty() }
    if (txt["v"]?.toIntOrNull() != PROTOCOL_VERSION) return null
    val id = txt["id"] ?: return null
    @Suppress("DEPRECATION")
    val addresses: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) hostAddresses else listOfNotNull(host)
    // Link-local IPv6 needs a scope the socket can't use; the camera always has IPv4 on Wi-Fi.
    val hosts = addresses.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
    if (hosts.isEmpty()) return null
    return NearbyCamera(id, txt["name"] ?: serviceName, port, lanHosts = hosts)
}

/** Wi-Fi Direct DNS-SD browse; [onFound] gets each camera heard. Returns a function that stops it. */
@SuppressLint("MissingPermission") // Caller only asks for it with the permission granted.
private fun browseDirect(context: Context, scope: CoroutineScope, onFound: (NearbyCamera) -> Unit): () -> Unit {
    val manager = context.getSystemService(WifiP2pManager::class.java) ?: return {}
    val channel = manager.initialize(context, context.mainLooper, null) ?: return {}
    manager.setDnsSdResponseListeners(
        channel,
        null,
        { domain, txt, _ ->
            if (SERVICE_TYPE in domain) NearbyCamera.fromDirectTxt(txt)?.let(onFound)
        },
    )
    // newInstance(type) asks for the PTR record only, which has no TXT; the catch-all query gets both.
    val request = WifiP2pDnsSdServiceRequest.newInstance()
    val job = scope.launch {
        while (true) {
            try {
                manager.clearServiceRequests(channel, null)
                manager.addServiceRequest(channel, request, null)
                manager.discoverServices(channel, logFailure("Wi-Fi Direct service discovery"))
            } catch (e: SecurityException) {
                Log.w(TAG, "Wi-Fi Direct discovery not allowed", e)
                return@launch
            }
            delay(P2P_REFRESH_MS)
        }
    }
    return {
        job.cancel()
        runCatching {
            manager.clearServiceRequests(channel, null)
            manager.stopPeerDiscovery(channel, null)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) channel.close()
    }
}

/**
 * Ends any Wi-Fi Direct discovery and waits for it. A discovery still running makes the join's scan
 * fail with "device busy", and some phones (Galaxy Z Flip5) then give up on the join.
 */
@SuppressLint("MissingPermission")
suspend fun stopWifiDirectDiscovery(context: Context) {
    val manager = context.getSystemService(WifiP2pManager::class.java) ?: return
    val channel = manager.initialize(context, context.mainLooper, null) ?: return
    try {
        suspendCancellableCoroutine<Unit> { cont ->
            manager.stopPeerDiscovery(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cont.resume(Unit)
                override fun onFailure(reason: Int) = cont.resume(Unit)
            })
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Wi-Fi Direct not allowed", e)
    } finally {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) channel.close()
    }
}

internal fun logFailure(what: String) = object : WifiP2pManager.ActionListener {
    override fun onSuccess() = Unit
    override fun onFailure(reason: Int) {
        Log.i(TAG, "$what failed: $reason")
    }
}
