package app.farsnap.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val TAG = "FarsnapWifiDirect"
private const val FALLBACK_OWNER_ADDRESS = "192.168.49.1"

/**
 * Camera side: creates a Wi-Fi Direct group that the remote joins like an ordinary Wi-Fi network.
 * No router or internet needed, and iPhones can join it too (as a legacy client).
 */
@SuppressLint("MissingPermission") // Checked in hasPermission().
class WifiDirectHost(private val context: Context) {
    data class Group(val ssid: String, val passphrase: String, val ownerAddress: String)

    private val manager: WifiP2pManager? = context.getSystemService(WifiP2pManager::class.java)
    private var channel: WifiP2pManager.Channel? = null
    private var advert: WifiP2pDnsSdServiceInfo? = null

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Creates the group with fixed credentials (Android 10+), so remembered remotes can rejoin it.
     * Returns null when Wi-Fi Direct isn't available (Wi-Fi off, no permission, emulator).
     */
    suspend fun start(ssid: String, passphrase: String): Group? {
        val m = manager ?: return null
        if (!hasPermission()) return null
        val ch = m.initialize(context, context.mainLooper, null) ?: return null
        channel = ch
        return try {
            // The system keeps the group up when the app dies. Reuse it if it's ours: remotes still on it
            // then reconnect at once instead of rejoining a fresh group (~20 s).
            val leftover = awaitGroup(m, ch)
            if (leftover != null && leftover.isGroupOwner && leftover.networkName == ssid && leftover.passphrase == passphrase) {
                val owner = awaitConnectionInfo(m, ch)?.groupOwnerAddress?.hostAddress ?: FALLBACK_OWNER_ADDRESS
                Log.i(TAG, "Reusing Wi-Fi Direct group $ssid")
                return Group(ssid, passphrase, owner)
            }
            awaitAction { m.removeGroup(ch, it) } // Someone else's group, or old credentials.
            val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val config = WifiP2pConfig.Builder()
                    .setNetworkName(ssid)
                    .setPassphrase(passphrase)
                    .build()
                awaitAction { m.createGroup(ch, config, it) }
            } else {
                awaitAction { m.createGroup(ch, it) }
            }
            if (!created) return null
            // The group comes up asynchronously.
            repeat(20) {
                val group = awaitGroup(m, ch)
                if (group != null && group.isGroupOwner && group.passphrase != null) {
                    val owner = awaitConnectionInfo(m, ch)?.groupOwnerAddress?.hostAddress ?: FALLBACK_OWNER_ADDRESS
                    return Group(group.networkName, group.passphrase, owner)
                }
                delay(250)
            }
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct not allowed", e)
            null
        }
    }

    /**
     * Answers Wi-Fi Direct service discovery with [txt] (docs/PROTOCOL.md §2), so remotes nearby find
     * this camera without a QR. Only while no remote is connected: the record carries the passphrase.
     */
    fun advertise(name: String, txt: Map<String, String>) {
        val m = manager ?: return
        val ch = channel ?: return
        if (advert != null) return
        val info = WifiP2pDnsSdServiceInfo.newInstance(name, SERVICE_TYPE, txt)
        advert = info
        try {
            m.addLocalService(ch, info, logFailure("Wi-Fi Direct advertise"))
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct advertise not allowed", e)
            advert = null
            return
        }
        listen()
    }

    /**
     * A group owner only answers service queries while it's listening, which a peer discovery turns on
     * for about two minutes. Called again periodically while [advertise] is on.
     */
    fun listen() {
        val ch = channel ?: return
        if (advert == null) return
        try {
            manager?.discoverPeers(ch, logFailure("Wi-Fi Direct listen"))
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct listen not allowed", e)
        }
    }

    fun stopAdvertising() {
        val info = advert ?: return
        advert = null
        val ch = channel ?: return
        runCatching {
            manager?.removeLocalService(ch, info, null)
            manager?.stopPeerDiscovery(ch, null)
        }
    }

    /**
     * Removes this phone's own group if it outlived the camera screen (app killed while it was the
     * camera). As a remote it would clash with the other camera's group: both own 192.168.49.1.
     */
    suspend fun removeLeftover(ssid: String) {
        val m = manager ?: return
        if (!hasPermission()) return
        val ch = m.initialize(context, context.mainLooper, null) ?: return
        try {
            val group = awaitGroup(m, ch)
            if (group != null && group.isGroupOwner && group.networkName == ssid) {
                Log.i(TAG, "Removing leftover Wi-Fi Direct group $ssid")
                awaitAction { m.removeGroup(ch, it) }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct not allowed", e)
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) ch.close()
        }
    }

    fun stop() {
        stopAdvertising()
        val ch = channel ?: return
        manager?.removeGroup(ch, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) ch.close()
        channel = null
    }

    companion object {
        val permission: String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.NEARBY_WIFI_DEVICES
            else Manifest.permission.ACCESS_FINE_LOCATION
    }
}

private suspend fun awaitAction(block: (WifiP2pManager.ActionListener) -> Unit): Boolean =
    suspendCancellableCoroutine { cont ->
        block(object : WifiP2pManager.ActionListener {
            override fun onSuccess() = cont.resume(true)
            override fun onFailure(reason: Int) = cont.resume(false)
        })
    }

@SuppressLint("MissingPermission")
private suspend fun awaitGroup(m: WifiP2pManager, ch: WifiP2pManager.Channel): WifiP2pGroup? =
    suspendCancellableCoroutine { cont -> m.requestGroupInfo(ch) { cont.resume(it) } }

private suspend fun awaitConnectionInfo(m: WifiP2pManager, ch: WifiP2pManager.Channel): WifiP2pInfo? =
    suspendCancellableCoroutine { cont -> m.requestConnectionInfo(ch) { cont.resume(it) } }
