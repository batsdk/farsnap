package app.farsnap.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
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

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Returns null when Wi-Fi Direct isn't available (Wi-Fi off, no permission, emulator). */
    suspend fun start(): Group? {
        val m = manager ?: return null
        if (!hasPermission()) return null
        val ch = m.initialize(context, context.mainLooper, null) ?: return null
        channel = ch
        return try {
            awaitAction { m.removeGroup(ch, it) } // Leftover group from a previous session.
            val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val config = WifiP2pConfig.Builder()
                    .setNetworkName("DIRECT-fs-Farsnap-${(1000..9999).random()}")
                    .setPassphrase(randomPassphrase())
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

    fun stop() {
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

private fun randomPassphrase(): String {
    val chars = "abcdefghjkmnpqrstuvwxyz23456789"
    return (1..12).map { chars.random() }.joinToString("")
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
