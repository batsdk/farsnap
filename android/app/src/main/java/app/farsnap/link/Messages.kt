package app.farsnap.link

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

const val PROTOCOL_VERSION = 1
const val DEFAULT_PORT = 47820

/** CONTROL messages from docs/PROTOCOL.md §5. The `t` field selects the subtype. */
@Serializable
sealed interface Control

@Serializable
@SerialName("hello")
data class Hello(
    val v: Int,
    val role: String,
    val name: String,
    val id: String,
    val platform: String,
    val code: String? = null,
) : Control

@Serializable
@SerialName("welcome")
data class Welcome(
    val v: Int,
    val name: String,
    val id: String,
    val platform: String,
    /** Sent once, after a code (QR) pairing; the remote stores it to reconnect without a code. */
    val token: String? = null,
) : Control

/** Camera → remote, when the hello had no valid code but came from a remembered remote. */
@Serializable
@SerialName("auth.challenge")
data class Challenge(val nonce: String) : Control

/** Remote → camera: base64 HMAC-SHA256(token, nonce). */
@Serializable
@SerialName("auth.response")
data class AuthResponse(val mac: String) : Control

/** Remote → camera: pause/resume the preview stream (remote app in the background). */
@Serializable
@SerialName("preview")
data class PreviewControl(val on: Boolean) : Control

@Serializable
@SerialName("reject")
data class Reject(val reason: String) : Control

@Serializable
@SerialName("preview.ack")
data class PreviewAck(val seq: Int) : Control

@Serializable
@SerialName("capture.photo")
data class CapturePhoto(val id: Int) : Control

@Serializable
@SerialName("state")
data class StateMessage(val camera: CameraState) : Control

/** Partial update: only the fields present change. */
@Serializable
@SerialName("set")
data class SetSettings(
    val lens: String? = null,
    val mode: String? = null,
    val zoom: Float? = null,
    val exposure: Int? = null,
    val flash: String? = null,
    val torch: Boolean? = null,
    val timer: Int? = null,
    val ratio: String? = null,
    val resolution: String? = null,
    val videoQuality: String? = null,
    val videoFps: Int? = null,
    val hdr: Boolean? = null,
    val mirror: Boolean? = null,
    val grid: String? = null,
    val sound: Boolean? = null,
    val dimScreen: Boolean? = null,
    val saveOnCamera: Boolean? = null,
    val saveOnRemote: Boolean? = null,
    val drive: String? = null,
    val burstCount: Int? = null,
    val intervalSec: Int? = null,
    val intervalShots: Int? = null,
    val manualExposure: Boolean? = null,
    val iso: Int? = null,
    val shutterNs: Long? = null,
    val wb: String? = null,
    val wbKelvin: Int? = null,
    val wbTint: Int? = null,
    val manualFocus: Boolean? = null,
    val focusDistance: Float? = null,
    val proPanel: Boolean? = null,
) : Control

/** Tap to focus at (x, y), 0..1 of the upright frame. */
@Serializable
@SerialName("focus")
data class Focus(val x: Float, val y: Float) : Control

/** Preview link health, sent by the camera about once a second. `level` 0 = lowest quality. */
@Serializable
@SerialName("stream")
data class StreamStats(
    val level: Int,
    val levels: Int,
    val width: Int,
    val height: Int,
    val fps: Float,
    val rttMs: Int,
) : Control {
    /** "720p" style label from the short side. */
    val label: String get() = "${minOf(width, height)}p"
}

/** Camera → remote: the camera phone's user asked to swap roles; the remote answers with [SwapRoles]. */
@Serializable
@SerialName("swap.request")
data object SwapRequest : Control

/**
 * Remote → camera: "I'm becoming the camera". The camera turns into the remote and connects back to
 * the address it sees this link on, at [port], with the one-time [code]. No QR, no re-pairing.
 */
@Serializable
@SerialName("swap")
data class SwapRoles(val code: String, val port: Int) : Control

@Serializable
@SerialName("capture.done")
data class CaptureDone(val id: Int, val name: String) : Control

/**
 * Camera → remote: a saved photo or video follows as MEDIA_CHUNK frames. [folder] is the burst/interval album.
 * [shot] links it to a [MediaShot]; [review] = sent for the gallery (`media.get`), not to be saved on the remote.
 */
@Serializable
@SerialName("media.begin")
data class MediaBegin(
    val transferId: Int,
    val kind: String,
    val mime: String,
    val size: Long,
    val name: String,
    val id: Int = 0,
    val folder: String? = null,
    val shot: Long = 0,
    val review: Boolean = false,
) : Control

/** Camera → remote: a shot was saved this session; [thumb] is a small base64 JPEG for the gallery grid. */
@Serializable
@SerialName("media.shot")
data class MediaShot(val shot: Long, val name: String, val kind: String, val thumb: String? = null) : Control

/** Remote → camera: send this shot at full quality for the gallery (answered with a `review` transfer). */
@Serializable
@SerialName("media.get")
data class MediaGet(val shot: Long) : Control

/** Camera → remote: can't send that shot (deleted, or never announced to this remote). */
@Serializable
@SerialName("media.unavailable")
data class MediaUnavailable(val shot: Long) : Control

/** Camera → remote: all chunks sent; [sha256] (hex) of the whole file. */
@Serializable
@SerialName("media.end")
data class MediaEnd(val transferId: Int, val sha256: String) : Control

/** Remote → camera: the file arrived intact and is saved ([ok]), or it didn't and the camera keeps its copy. */
@Serializable
@SerialName("media.received")
data class MediaReceived(val transferId: Int, val ok: Boolean = true) : Control

object MediaKind {
    const val PHOTO = "photo"
    const val VIDEO = "video"
}

@Serializable
@SerialName("error")
data class ErrorMessage(val id: Int? = null, val code: String, val message: String = "") : Control

object RejectReason {
    const val BAD_CODE = "bad_code"
    const val VERSION = "version"
    const val BUSY = "busy"
}

val LinkJson = Json {
    classDiscriminator = "t"
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

fun Control.encode(): ByteArray = LinkJson.encodeToString(Control.serializer(), this).encodeToByteArray()

/** Returns null for message types this version doesn't know (§7: ignore them). */
fun decodeControl(payload: ByteArray): Control? = try {
    LinkJson.decodeFromString(Control.serializer(), payload.decodeToString())
} catch (_: SerializationException) {
    null
}
