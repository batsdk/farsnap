package app.farsnap.link

import kotlinx.serialization.Serializable

/**
 * Everything the camera phone is currently doing, mirrored to the remote in `state` messages so both
 * screens render the same controls. The camera phone is the source of truth; the remote sends `set`.
 */
@Serializable
data class CameraState(
    val lens: String = Lens.BACK,
    val hasFront: Boolean = false,
    val zoom: Float = 1f,
    val zoomMin: Float = 1f,
    val zoomMax: Float = 1f,
    val exposure: Int = 0,
    val exposureMin: Int = 0,
    val exposureMax: Int = 0,
    val exposureStep: Float = 0f,
    val flash: String = Flash.OFF,
    val hasFlash: Boolean = false,
    val timer: Int = 0,
    val ratio: String = Ratio.R16_9,
    val grid: String = Grid.OFF,
    val sound: Boolean = true,
    /** Seconds left on the self-timer; 0 when idle. */
    val countdown: Int = 0,
    /** Last focus point (0..1 of the upright frame), shown as a ring until it times out. */
    val focusX: Float? = null,
    val focusY: Float? = null,
    /** Camera app is in the background (phone call, another app); preview resumes on its own. */
    val paused: Boolean = false,
) {
    /** Width / height of the upright (portrait) frame. */
    val portraitAspect: Float get() = if (ratio == Ratio.R16_9) 9f / 16f else 3f / 4f
}

object Lens {
    const val BACK = "back"
    const val FRONT = "front"
}

object Flash {
    const val OFF = "off"
    const val AUTO = "auto"
    const val ON = "on"
    val all = listOf(OFF, AUTO, ON)
}

object Ratio {
    const val R4_3 = "4:3"
    const val R16_9 = "16:9"
    val all = listOf(R16_9, R4_3)
}

object Grid {
    const val OFF = "off"
    const val G3 = "3x3"
    const val G4 = "4x4"
    val all = listOf(OFF, G3, G4)
}

val TimerOptions = listOf(0, 3, 10)
