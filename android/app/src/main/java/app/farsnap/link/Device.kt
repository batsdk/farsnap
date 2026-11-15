package app.farsnap.link

import android.content.Context
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

object Device {
    /** Stable per-install id + model name, sent in the handshake. */
    fun identity(context: Context): Identity {
        val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)
        val id = prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("id", it).apply()
        }
        return Identity(name = Build.MODEL, id = id)
    }

    /** IPv4 addresses a remote on the same network could reach. */
    fun localAddresses(): List<String> = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .map { it.hostAddress.orEmpty() }
}
