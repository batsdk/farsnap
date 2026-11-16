package app.farsnap.link

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A camera this phone has paired with; enough to reconnect without scanning its QR again. */
@Serializable
data class KnownCamera(
    val id: String,
    val name: String,
    val token: String,
    val hosts: List<String>,
    val port: Int,
    val ssid: String? = null,
    val passphrase: String? = null,
    val lastUsed: Long = 0,
) {
    /** No code: the camera will challenge us and we answer with [token]. */
    fun pairingInfo() = PairingInfo(hosts, port, code = "", ssid, passphrase, name, id)
}

@Serializable
private data class TrustedRemote(val id: String, val name: String, val token: String)

/**
 * Pairing memory for both roles. The camera hands out a random token after a QR (code) pairing;
 * later the remote proves it holds the token by answering a challenge, so the token itself is sent
 * only once.
 */
class TrustStore(context: Context) {
    private val prefs = context.getSharedPreferences("trust", Context.MODE_PRIVATE)
    private val camerasSerializer = ListSerializer(KnownCamera.serializer())
    private val remotesSerializer = ListSerializer(TrustedRemote.serializer())

    // Remote side

    fun knownCameras(): List<KnownCamera> =
        read(KEY_CAMERAS) { LinkJson.decodeFromString(camerasSerializer, it) }.orEmpty().sortedByDescending { it.lastUsed }

    fun camera(id: String?): KnownCamera? = id?.let { wanted -> knownCameras().find { it.id == wanted } }

    fun saveCamera(camera: KnownCamera) =
        write(KEY_CAMERAS, LinkJson.encodeToString(camerasSerializer, knownCameras().filterNot { it.id == camera.id } + camera))

    fun forgetCamera(id: String) =
        write(KEY_CAMERAS, LinkJson.encodeToString(camerasSerializer, knownCameras().filterNot { it.id == id }))

    // Camera side

    private fun remotes(): List<TrustedRemote> =
        read(KEY_REMOTES) { LinkJson.decodeFromString(remotesSerializer, it) }.orEmpty()

    fun remoteToken(id: String): String? = remotes().find { it.id == id }?.token

    fun trustRemote(id: String, name: String, token: String) =
        write(KEY_REMOTES, LinkJson.encodeToString(remotesSerializer, remotes().filterNot { it.id == id } + TrustedRemote(id, name, token)))

    /** This phone's own Wi-Fi Direct network name, if it has hosted one. */
    fun ownWifiDirectSsid(): String? = prefs.getString(KEY_SSID, null)

    /** Same Wi-Fi Direct network every session, so remembered remotes can rejoin it. */
    fun wifiDirectCredentials(): Pair<String, String> {
        val ssid = prefs.getString(KEY_SSID, null)
        val pass = prefs.getString(KEY_PASS, null)
        if (ssid != null && pass != null) return ssid to pass
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        val newSsid = "DIRECT-fs-Farsnap-${(1000..9999).random()}"
        val newPass = (1..12).map { chars[random.nextInt(chars.length)] }.joinToString("")
        prefs.edit().putString(KEY_SSID, newSsid).putString(KEY_PASS, newPass).apply()
        return newSsid to newPass
    }

    private fun <T> read(key: String, decode: (String) -> T): T? =
        prefs.getString(key, null)?.let { runCatching { decode(it) }.getOrNull() }

    private fun write(key: String, value: String) = prefs.edit().putString(key, value).apply()

    private companion object {
        const val KEY_CAMERAS = "cameras"
        const val KEY_REMOTES = "remotes"
        const val KEY_SSID = "wifi_direct_ssid"
        const val KEY_PASS = "wifi_direct_pass"
        val random = SecureRandom()
    }
}

/** Challenge-response for remembered devices (docs/PROTOCOL.md §5, Handshake). */
object Auth {
    private val random = SecureRandom()

    fun newToken(): String = randomBase64(32)

    fun newNonce(): String = randomBase64(16)

    fun mac(token: String, nonce: String): String {
        val hmac = Mac.getInstance("HmacSHA256")
        hmac.init(SecretKeySpec(Base64.getDecoder().decode(token), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(hmac.doFinal(Base64.getDecoder().decode(nonce)))
    }

    fun verify(token: String, nonce: String, mac: String): Boolean = runCatching {
        MessageDigest.isEqual(mac(token, nonce).toByteArray(), mac.toByteArray())
    }.getOrDefault(false)

    private fun randomBase64(bytes: Int): String =
        Base64.getEncoder().encodeToString(ByteArray(bytes).also(random::nextBytes))
}
