package app.farsnap.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.net.SocketFactory
import kotlin.coroutines.resume

private const val JOIN_TIMEOUT_MS = 30_000

/** A joined camera network. Keep it until the session ends; [release] drops the network. */
class WifiJoin(private val release: () -> Unit, private val network: Network?) {
    val socketFactory: SocketFactory get() = network?.socketFactory ?: SocketFactory.getDefault()

    /** The network went away (camera stopped its group, out of range); join again before retrying. */
    @Volatile
    var lost = false

    fun release() = release.invoke()
}

/**
 * Remote side: joins the camera's Wi-Fi Direct group. Android 10+ shows the system
 * "connect to device" prompt; older versions join silently. Null if the user cancels or it times out.
 */
suspend fun joinWifi(context: Context, ssid: String, passphrase: String): WifiJoin? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) joinWithSpecifier(context, ssid, passphrase)
    else joinLegacy(context, ssid, passphrase)

private suspend fun joinWithSpecifier(context: Context, ssid: String, passphrase: String): WifiJoin? {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .setNetworkSpecifier(WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(passphrase).build())
        .build()
    return suspendCancellableCoroutine { cont ->
        var join: WifiJoin? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (cont.isActive) cont.resume(WifiJoin({ unregister(cm, this) }, network).also { join = it })
            }

            override fun onLost(network: Network) {
                join?.lost = true
            }

            override fun onUnavailable() {
                unregister(cm, this)
                if (cont.isActive) cont.resume(null)
            }
        }
        cm.requestNetwork(request, callback, JOIN_TIMEOUT_MS)
        cont.invokeOnCancellation { unregister(cm, callback) }
    }
}

private fun unregister(cm: ConnectivityManager, callback: ConnectivityManager.NetworkCallback) {
    runCatching { cm.unregisterNetworkCallback(callback) }
}

@Suppress("DEPRECATION") // The only way to join a network before Android 10.
private suspend fun joinLegacy(context: Context, ssid: String, passphrase: String): WifiJoin? {
    val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    val quoted = "\"$ssid\""
    val id = wifi.addNetwork(WifiConfiguration().apply {
        SSID = quoted
        preSharedKey = "\"$passphrase\""
    })
    if (id == -1) return null
    wifi.enableNetwork(id, true)
    val joined = withTimeoutOrNull(JOIN_TIMEOUT_MS.toLong()) {
        while (wifi.connectionInfo?.ssid != quoted || wifi.connectionInfo.ipAddress == 0) delay(500)
    }
    val release = {
        wifi.removeNetwork(id)
        wifi.reconnect()
        Unit
    }
    if (joined == null) {
        release()
        return null
    }
    return WifiJoin(release, network = null)
}
