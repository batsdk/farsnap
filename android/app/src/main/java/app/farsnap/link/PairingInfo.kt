package app.farsnap.link

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Everything a remote needs to reach a camera; carried by the QR code (docs/PROTOCOL.md §3). */
data class PairingInfo(
    val hosts: List<String>,
    val port: Int,
    val code: String,
    val ssid: String? = null,
    val passphrase: String? = null,
    val name: String? = null,
    /** Camera's device id, so a remembered remote can find its token. */
    val id: String? = null,
) {
    fun toUri(): String = Uri.Builder()
        .scheme("farsnap")
        .authority("pair")
        .appendQueryParameter("v", PROTOCOL_VERSION.toString())
        .appendQueryParameter("role", "camera")
        .appendQueryParameter("host", hosts.joinToString(","))
        .appendQueryParameter("port", port.toString())
        .appendQueryParameter("code", code)
        .apply {
            if (ssid != null && passphrase != null) {
                appendQueryParameter("ssid", ssid)
                appendQueryParameter("pass", passphrase)
                appendQueryParameter("sec", "wpa2")
            }
            name?.let { appendQueryParameter("name", it) }
            id?.let { appendQueryParameter("id", it) }
        }
        .build()
        .toString()

    companion object {
        /** Returns null for anything that isn't a valid Farsnap pairing link. */
        fun parse(text: String): PairingInfo? {
            val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
            if (uri.scheme != "farsnap" || uri.host != "pair") return null
            if (uri.getQueryParameter("v")?.toIntOrNull() != PROTOCOL_VERSION) return null
            val hosts = uri.getQueryParameter("host")?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            val port = uri.getQueryParameter("port")?.toIntOrNull()
            val code = uri.getQueryParameter("code")
            if (hosts.isNullOrEmpty() || port == null || code == null || code.length != 6) return null
            return PairingInfo(
                hosts = hosts,
                port = port,
                code = code,
                ssid = uri.getQueryParameter("ssid"),
                passphrase = uri.getQueryParameter("pass"),
                name = uri.getQueryParameter("name"),
                id = uri.getQueryParameter("id"),
            )
        }
    }
}

fun qrCode(text: String, size: Int = 512): ImageBitmap {
    val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.BLACK else Color.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}
