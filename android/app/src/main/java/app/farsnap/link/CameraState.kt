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
    val mode: String = Mode.PHOTO,
    /** Modes this phone supports for the current lens (Night/Portrait need CameraX Extensions). */
    val modes: List<String> = listOf(Mode.PHOTO),
    val zoom: Float = 1f,
    val zoomMin: Float = 1f,
    val zoomMax: Float = 1f,
    val exposure: Int = 0,
    val exposureMin: Int = 0,
    val exposureMax: Int = 0,
    val exposureStep: Float = 0f,
    val flash: String = Flash.OFF,
    val hasFlash: Boolean = false,
    /** Video mode uses a steady light instead of flash. */
    val torch: Boolean = false,
    val recording: Boolean = false,
    val recordingSeconds: Int = 0,
    val timer: Int = 0,
    val ratio: String = Ratio.R16_9,
    /** Chosen photo size "WxH"; null = largest regular size. */
    val resolution: String? = null,
    /** Photo sizes for the current ratio, largest first ("WxH"). */
    val resolutions: List<String> = emptyList(),
    /** Video size, one of [videoQualities]. */
    val videoQuality: String = VideoQuality.FHD,
    /** Video sizes this lens records, largest first. */
    val videoQualities: List<String> = listOf(VideoQuality.FHD),
    val videoFps: Int = 30,
    /** [30] or [30, 60]; 60 only where the lens can run it. */
    val videoFpsOptions: List<Int> = listOf(30),
    val hdr: Boolean = false,
    val hasHdr: Boolean = false,
    /** Save front-camera photos mirrored (as seen in the viewfinder). */
    val mirror: Boolean = true,
    val grid: String = Grid.OFF,
    /** Off by default: silent shooting (where the law allows it). */
    val sound: Boolean = false,
    /** Seconds left on the self-timer; 0 when idle. */
    val countdown: Int = 0,
    /** A photo is being taken (Night can take a few seconds: hold still). */
    val capturing: Boolean = false,
    /** What one shutter press does: one photo, a burst, or an interval (time-lapse) run. */
    val drive: String = Drive.SINGLE,
    val burstCount: Int = 10,
    val intervalSec: Int = 5,
    /** Shots in an interval run; 0 = until stopped. */
    val intervalShots: Int = 30,
    /** A burst or interval run is going; the shutter stops it. */
    val sequenceRunning: Boolean = false,
    val sequenceTaken: Int = 0,
    /** 0 = open-ended (interval until stopped). */
    val sequenceTotal: Int = 0,
    /** Seconds until the next interval shot. */
    val nextShotIn: Int = 0,
    /** Last focus point (0..1 of the upright frame), shown as a ring until it times out. */
    val focusX: Float? = null,
    val focusY: Float? = null,
    /** Camera app is in the background (phone call, another app); preview resumes on its own. */
    val paused: Boolean = false,
    /** Where captures end up. At least one is always on; with no remote connected the camera keeps everything. */
    val saveOnCamera: Boolean = true,
    /** Send each photo and video to the remote at full quality (MEDIA_CHUNK, sha256 checked). */
    val saveOnRemote: Boolean = false,
    /** Camera phone's screen dims after a while without a touch, while a remote is connected. */
    val dimScreen: Boolean = true,
    // Camera phone health, shown on the remote so nobody has to walk over and check.
    /** Battery percent; -1 = unknown. */
    val battery: Int = -1,
    val charging: Boolean = false,
    /** Free space where photos and videos are saved; -1 = unknown. */
    val freeBytes: Long = -1,
    // Pro controls (Camera2 interop). Only offered when the lens has the MANUAL_SENSOR capability.
    val manualSupported: Boolean = false,
    val manualExposure: Boolean = false,
    val iso: Int = 400,
    val isoMin: Int = 100,
    val isoMax: Int = 3200,
    val shutterNs: Long = 16_666_667,
    val shutterMinNs: Long = 100_000,
    val shutterMaxNs: Long = 500_000_000,
    val wb: String = WhiteBalance.AUTO,
    val wbModes: List<String> = listOf(WhiteBalance.AUTO),
    /** Light temperature for [WhiteBalance.CUSTOM] (3200 = tungsten looks neutral). */
    val wbKelvin: Int = 5500,
    /** -50 (green) to +50 (magenta), for [WhiteBalance.CUSTOM]. */
    val wbTint: Int = 0,
    val manualFocus: Boolean = false,
    /** Diopters: 0 = infinity, [focusMax] = closest. */
    val focusDistance: Float = 0f,
    val focusMax: Float = 0f,
    /** The Pro panel is open on either phone (last one to open or close it wins). */
    val proPanel: Boolean = false,
) {
    /** Video is always 16:9; photos use the chosen [ratio]. */
    val effectiveRatio: String get() = if (mode == Mode.VIDEO) Ratio.R16_9 else ratio

    /** Width / height of the upright (portrait) frame. */
    val portraitAspect: Float get() = if (effectiveRatio == Ratio.R16_9) 9f / 16f else 3f / 4f

    /** Extensions (Night, Portrait, HDR) run their own processing and don't take manual settings. */
    val proAvailable: Boolean get() = manualSupported && ((mode == Mode.PHOTO && !hdr) || mode == Mode.VIDEO)

    /** Some pro setting is off auto. */
    val proOverride: Boolean get() = manualExposure || wb != WhiteBalance.AUTO || manualFocus

    /** Photo skips the Auto extension (it ignores manual settings) while Pro is open or in use. */
    val plainCamera: Boolean get() = proOverride || proPanel

    /**
     * Burst needs fast captures; extension modes take seconds per shot, so they shoot singles.
     * Video's shutter starts/stops recording, so drive doesn't apply.
     */
    val effectiveDrive: String get() = when {
        mode == Mode.VIDEO -> Drive.SINGLE
        drive == Drive.BURST && mode != Mode.PHOTO -> Drive.SINGLE
        else -> drive
    }
}

object Drive {
    const val SINGLE = "single"
    const val BURST = "burst"
    const val INTERVAL = "interval"
    val all = listOf(SINGLE, BURST, INTERVAL)
}

val BurstOptions = listOf(5, 10, 20)
val IntervalOptions = listOf(2, 5, 10, 30, 60)
/** 0 = until stopped. */
val IntervalShotOptions = listOf(10, 30, 100, 0)

object Mode {
    const val PHOTO = "photo"
    const val VIDEO = "video"
    const val NIGHT = "night"
    const val PORTRAIT = "portrait"
    // Coming next: TIMELAPSE (video).
}

/** Video sizes offered; all 16:9 so every screen frames the shot alike. */
object VideoQuality {
    const val UHD = "2160p"
    const val FHD = "1080p"
    const val HD = "720p"
    /** Largest first. */
    val all = listOf(UHD, FHD, HD)
}

val VideoFpsOptions = listOf(30, 60)

object WhiteBalance {
    const val AUTO = "auto"
    const val DAYLIGHT = "daylight"
    const val CLOUDY = "cloudy"
    const val INCANDESCENT = "incandescent"
    const val FLUORESCENT = "fluorescent"
    /** Kelvin + tint; only offered when the lens takes manual colour correction and has calibration data. */
    const val CUSTOM = "custom"

    /** Rough light temperature of each preset, so the Kelvin slider starts from the preset picked. */
    fun presetKelvin(wb: String): Int? = when (wb) {
        DAYLIGHT -> 5500
        CLOUDY -> 6500
        INCANDESCENT -> 3200
        FLUORESCENT -> 4000
        else -> null
    }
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
