package app.farsnap.ui.camera

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Timer10
import androidx.compose.material.icons.rounded.Timer3
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.farsnap.link.BurstOptions
import app.farsnap.link.CameraState
import app.farsnap.link.Drive
import app.farsnap.link.IntervalOptions
import app.farsnap.link.IntervalShotOptions
import app.farsnap.link.Flash
import app.farsnap.link.Grid
import app.farsnap.camera.CameraFormat
import app.farsnap.link.Lens
import app.farsnap.link.Mode
import app.farsnap.link.Ratio
import app.farsnap.link.SetSettings
import app.farsnap.link.TimerOptions
import app.farsnap.ui.common.GlassColor
import app.farsnap.ui.common.GlassIconButton
import app.farsnap.ui.common.ShutterButton
import app.farsnap.ui.common.StatusPill
import kotlinx.coroutines.delay
import java.util.Locale

/** Camera apps are always dark (Pixel camera, iOS Camera); keep wallpaper colors for accents. */
@Composable
fun CameraTheme(content: @Composable () -> Unit) {
    val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(LocalContext.current) else darkColorScheme()
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, content = content)
}

/**
 * Full camera UI shared by the camera phone and the remote: same controls, same layout, same state.
 * [viewfinder] fills a box with exactly the photo's aspect ratio, so what you see is what you get.
 */
@Composable
fun CameraUi(
    state: CameraState,
    onSet: (SetSettings) -> Unit,
    onFocus: (x: Float, y: Float) -> Unit,
    onShutter: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    status: @Composable () -> Unit = {},
    bottomStart: @Composable () -> Unit = {},
    /** Extra buttons next to Back, e.g. swap roles. */
    topStart: @Composable RowScope.() -> Unit = {},
    /** Width / height of the viewfinder box; the camera phone holds it while its camera restarts. */
    viewfinderAspect: Float = state.portraitAspect,
    viewfinder: @Composable () -> Unit,
) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var proOpen by rememberSaveable { mutableStateOf(false) }
    CameraTheme {
        Box(modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                TopBar(
                    state,
                    onOpenSettings = { settingsOpen = true },
                    onSet = onSet,
                    onBack = onBack,
                    topStart = topStart,
                )
                Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
                    Viewfinder(state, viewfinderAspect, proOpen && state.proAvailable, {
                        proOpen = !proOpen
                        onSet(SetSettings(proPanel = proOpen))
                    }, onSet, onFocus, viewfinder)
                    Column(Modifier.align(Alignment.TopCenter).padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        status()
                        if (state.recording) {
                            StatusPill(
                                "REC ${CameraFormat.duration(state.recordingSeconds)}",
                                Modifier.padding(top = 8.dp),
                                live = true,
                                dotColor = Color(0xFFFF3B30),
                            )
                        }
                        if (state.sequenceRunning) {
                            StatusPill(
                                CameraFormat.sequence(state.effectiveDrive == Drive.BURST, state.sequenceTaken, state.sequenceTotal, state.nextShotIn),
                                Modifier.padding(top = 8.dp),
                                live = true,
                                dotColor = Color(0xFFFF3B30),
                            )
                        }
                    }
                }
                BottomBar(state, onSet, onShutter, bottomStart)
            }
            SettingsSheet(settingsOpen, onClose = { settingsOpen = false }, state, onSet)
        }
    }
}

@Composable
private fun TopBar(
    state: CameraState,
    onOpenSettings: () -> Unit,
    onSet: (SetSettings) -> Unit,
    onBack: () -> Unit,
    topStart: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
        topStart()
        Spacer(Modifier.weight(1f))
        // Quick toggles cycle through values. Video is always 16:9, so ratio is a photo control.
        if (state.mode != Mode.VIDEO) {
            RatioButton(state.ratio) { onSet(SetSettings(ratio = Ratio.all.next(state.ratio))) }
            Spacer(Modifier.width(8.dp))
        }
        if (state.hasFlash && state.mode == Mode.VIDEO) {
            GlassIconButton(
                if (state.torch) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                if (state.torch) "Torch on" else "Torch off",
                { onSet(SetSettings(torch = !state.torch)) },
            )
            Spacer(Modifier.width(8.dp))
        } else if (state.hasFlash) {
            GlassIconButton(flashIcon(state.flash), "Flash ${state.flash}", { onSet(SetSettings(flash = Flash.all.next(state.flash))) })
            Spacer(Modifier.width(8.dp))
        }
        GlassIconButton(timerIcon(state.timer), "Timer ${state.timer}s", { onSet(SetSettings(timer = TimerOptions.next(state.timer))) })
        Spacer(Modifier.width(8.dp))
        GlassIconButton(Icons.Rounded.Settings, "Settings", onOpenSettings)
    }
}

@Composable
private fun RatioButton(ratio: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = GlassColor,
        contentColor = Color.White,
        modifier = Modifier.height(48.dp).semantics { contentDescription = "Ratio $ratio" },
    ) {
        Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(ratio, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

private const val SHEET_OPEN = 0.6f // 3/5 of the screen: the top of the live view stays visible.
private const val SHEET_FULL = 0.92f
private const val SHEET_CLOSE_BELOW = 0.45f

/**
 * Settings over the camera UI. Opens at 3/5 of the screen; drag the handle up for the rest, down (or
 * tap outside) to close.
 */
@Composable
private fun SettingsSheet(open: Boolean, onClose: () -> Unit, state: CameraState, onSet: (SetSettings) -> Unit) {
    AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
        // Swallows taps so closing the sheet can't also focus or press something underneath.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).pointerInput(Unit) { detectTapGestures { onClose() } })
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullPx = constraints.maxHeight.toFloat()
        var fraction by remember { mutableFloatStateOf(SHEET_OPEN) }
        var dragging by remember { mutableStateOf(false) }
        LaunchedEffect(open) { if (open) fraction = SHEET_OPEN }
        val shown by animateFloatAsState(fraction, if (dragging) snap() else spring(), label = "sheet")
        AnimatedVisibility(
            open,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().height(maxHeight * shown),
            ) {
                Column {
                    Column(
                        Modifier.fillMaxWidth().draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta -> fraction = (fraction - delta / fullPx).coerceIn(0.2f, SHEET_FULL) },
                            onDragStarted = { dragging = true },
                            onDragStopped = {
                                dragging = false
                                when {
                                    fraction < SHEET_CLOSE_BELOW -> onClose()
                                    fraction > (SHEET_OPEN + SHEET_FULL) / 2 -> fraction = SHEET_FULL
                                    else -> fraction = SHEET_OPEN
                                }
                            },
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.padding(top = 10.dp).size(width = 32.dp, height = 4.dp)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                        )
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close settings") }
                        }
                    }
                    SettingsContent(state, onSet, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * What one shot looks like (this mode), then what applies to the whole session on both phones.
 * Flash, timer and ratio aren't here: they're one tap away in the top bar.
 */
@Composable
private fun SettingsContent(state: CameraState, onSet: (SetSettings) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val video = state.mode == Mode.VIDEO
        SectionTitle(modeLabel(state.mode))
        if (state.resolutions.size > 1 && !video) {
            SettingRow("Photo size", state.resolutions, state.resolution ?: state.resolutions.first(), CameraFormat::megapixels) {
                onSet(SetSettings(resolution = it))
            }
        }
        // Locked while recording: the size can't change mid-file.
        if (video && !state.recording) {
            if (state.videoQualities.size > 1) {
                SettingRow("Video size", state.videoQualities, state.videoQuality, CameraFormat::videoQuality) {
                    onSet(SetSettings(videoQuality = it))
                }
            }
            if (state.videoFpsOptions.size > 1) {
                SettingRow("Frame rate", state.videoFpsOptions, state.videoFps, { "$it fps" }) { onSet(SetSettings(videoFps = it)) }
            }
        }
        if (state.hasHdr && state.mode == Mode.PHOTO) {
            SettingRow("HDR", listOf(false, true), state.hdr, { if (it) "On" else "Off" }) { onSet(SetSettings(hdr = it)) }
        }
        if (state.lens == Lens.FRONT) {
            SettingRow("Mirror front camera", listOf(true, false), state.mirror, { if (it) "On" else "Off" }) {
                onSet(SetSettings(mirror = it))
            }
        }
        if (!video) DriveRows(state, onSet)
        SettingRow("Grid", Grid.all, state.grid, { if (it == Grid.OFF) "Off" else it.replace("x", "×") }) { onSet(SetSettings(grid = it)) }
        SectionTitle("Both phones", Modifier.padding(top = 10.dp))
        SaveRow(state, onSet)
        SettingRow("Shutter sound", listOf(true, false), state.sound, { if (it) "On" else "Off" }) { onSet(SetSettings(sound = it)) }
        SettingRow("Camera phone screen", listOf(true, false), state.dimScreen, { if (it) "Dim when idle" else "Stay bright" }) {
            onSet(SetSettings(dimScreen = it))
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = modifier)
}

/** Where shots are kept. One choice of three, so they can never be saved nowhere. */
@Composable
private fun SaveRow(state: CameraState, onSet: (SetSettings) -> Unit) {
    val selected = when {
        state.saveOnCamera && state.saveOnRemote -> SaveOn.BOTH
        state.saveOnRemote -> SaveOn.REMOTE
        else -> SaveOn.CAMERA
    }
    SettingRow("Save on", SaveOn.entries, selected, { it.label }) {
        onSet(SetSettings(saveOnCamera = it != SaveOn.REMOTE, saveOnRemote = it != SaveOn.CAMERA))
    }
}

private enum class SaveOn(val label: String) { BOTH("Both"), CAMERA("Camera"), REMOTE("Remote") }

/** Single / Burst / Interval, plus the options for whichever is chosen. Locked while a run is going. */
@Composable
private fun DriveRows(state: CameraState, onSet: (SetSettings) -> Unit) {
    if (state.sequenceRunning) return
    // Burst needs Photo mode; elsewhere offer Single / Interval only.
    val drives = if (state.mode == Mode.PHOTO) Drive.all else Drive.all - Drive.BURST
    SettingRow("Drive", drives, state.effectiveDrive, ::driveLabel) { onSet(SetSettings(drive = it)) }
    when (state.effectiveDrive) {
        Drive.BURST -> SettingRow("Burst shots", BurstOptions, state.burstCount, { it.toString() }) { onSet(SetSettings(burstCount = it)) }
        Drive.INTERVAL -> {
            SettingRow("Every", IntervalOptions, state.intervalSec, CameraFormat::interval) { onSet(SetSettings(intervalSec = it)) }
            SettingRow("Shots", IntervalShotOptions, state.intervalShots, CameraFormat::shots) { onSet(SetSettings(intervalShots = it)) }
        }
    }
}

private fun driveLabel(drive: String) = when (drive) {
    Drive.BURST -> "Burst"
    Drive.INTERVAL -> "Interval"
    else -> "Single"
}

@Composable
private fun <T> SettingRow(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    label = { Text(label(option)) },
                )
            }
        }
    }
}

@Composable
private fun Viewfinder(
    state: CameraState,
    aspect: Float,
    proOpen: Boolean,
    onTogglePro: () -> Unit,
    onSet: (SetSettings) -> Unit,
    onFocus: (Float, Float) -> Unit,
    content: @Composable () -> Unit,
) {
    // Optimistic zoom while pinching, so a laggy link doesn't make the gesture stutter.
    var pinchZoom by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(pinchZoom) {
        if (pinchZoom != null) {
            delay(600)
            pinchZoom = null
        }
    }
    val latest by rememberUpdatedState(state)
    val zoom = pinchZoom ?: state.zoom

    // Largest box with the photo's aspect ratio that fits between the top and bottom bars.
    // (Forcing full width made tall 16:9 frames overflow onto the top bar on shorter screens.)
    Box(
        Modifier
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(20.dp)),
    ) {
        content()
        GridOverlay(state.grid)
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { onFocus(it.x / size.width, it.y / size.height) }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, change, _ ->
                        if (change != 1f) {
                            val target = ((pinchZoom ?: latest.zoom) * change).coerceIn(latest.zoomMin, latest.zoomMax)
                            pinchZoom = target
                            onSet(SetSettings(zoom = target))
                        }
                    }
                },
        )
        FocusRing(state.focusX, state.focusY)
        Countdown(state.countdown, Modifier.align(Alignment.Center))
        Column(
            Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (proOpen) {
                ProPanel(state, onSet)
            } else {
                // Manual exposure ignores compensation, so the brightness slider only shows in auto.
                val showBrightness = state.focusX != null && state.exposureMax > state.exposureMin && !state.manualExposure
                AnimatedVisibility(visible = showBrightness, enter = fadeIn(), exit = fadeOut()) {
                    ExposureSlider(state, onSet)
                }
            }
            Row(
                Modifier.padding(top = if (proOpen) 8.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.proAvailable) ProChip(proOpen, onTogglePro)
                if (!proOpen) ZoomPills(state, zoom, onSet)
            }
        }
    }
}

@Composable
private fun GridOverlay(grid: String) {
    val lines = when (grid) {
        Grid.G3 -> 3
        Grid.G4 -> 4
        else -> return
    }
    Canvas(Modifier.fillMaxSize()) {
        val color = Color.White.copy(alpha = 0.45f)
        val stroke = 1.dp.toPx()
        for (i in 1 until lines) {
            val x = size.width * i / lines
            val y = size.height * i / lines
            drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
            drawLine(color, Offset(0f, y), Offset(size.width, y), stroke)
        }
    }
}

@Composable
private fun FocusRing(x: Float?, y: Float?) {
    val scale by animateFloatAsState(if (x != null) 1f else 1.4f, label = "focusScale")
    if (x == null || y == null) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val ring = 64.dp
        Canvas(
            Modifier
                .offset(maxWidth * x - ring / 2, maxHeight * y - ring / 2)
                .size(ring),
        ) {
            drawCircle(Color.White, radius = size.minDimension / 2 * scale - 2.dp.toPx(), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
private fun Countdown(seconds: Int, modifier: Modifier) {
    AnimatedContent(
        targetState = seconds,
        transitionSpec = { (scaleIn(initialScale = 1.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) },
        modifier = modifier,
        label = "countdown",
    ) { left ->
        if (left > 0) {
            Text(left.toString(), color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Light)
        }
    }
}

@Composable
private fun ExposureSlider(state: CameraState, onSet: (SetSettings) -> Unit) {
    Surface(shape = CircleShape, color = GlassColor, contentColor = Color.White, modifier = Modifier.padding(bottom = 12.dp)) {
        Row(Modifier.padding(horizontal = 12.dp).width(240.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WbSunny, contentDescription = "Brightness", modifier = Modifier.size(18.dp))
            Slider(
                value = state.exposure.toFloat(),
                onValueChange = { onSet(SetSettings(exposure = Math.round(it))) },
                valueRange = state.exposureMin.toFloat()..state.exposureMax.toFloat(),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** Manual ISO / shutter / white balance / focus, opened where the image is, with a label instead of an icon to guess. */
@Composable
private fun ProChip(open: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (open) MaterialTheme.colorScheme.primaryContainer else GlassColor,
        contentColor = if (open) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
        modifier = Modifier.height(52.dp).semantics { contentDescription = if (open) "Hide pro controls" else "Pro controls" },
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (open) Icons.Rounded.Close else Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Pro", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Pixel-style zoom stops; the active pill shows the exact zoom. */
@Composable
private fun ZoomPills(state: CameraState, zoom: Float, onSet: (SetSettings) -> Unit) {
    val stops = listOf(0.5f, 1f, 2f, 5f, 10f).filter { it >= state.zoomMin - 0.05f && it <= state.zoomMax + 0.05f }
    if (stops.size < 2) return
    val active = stops.lastOrNull { zoom >= it - 0.05f } ?: stops.first()
    Surface(shape = CircleShape, color = GlassColor) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            stops.forEach { stop ->
                val selected = stop == active
                Surface(
                    onClick = { onSet(SetSettings(zoom = stop.coerceIn(state.zoomMin, state.zoomMax))) },
                    shape = CircleShape,
                    color = if (selected) Color.White.copy(alpha = 0.2f) else Color.Transparent,
                    contentColor = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (selected) "${formatZoom(zoom)}×" else formatZoom(stop),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(
    state: CameraState,
    onSet: (SetSettings) -> Unit,
    onShutter: () -> Unit,
    bottomStart: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        ModeStrip(state, onSet)
        Row(
            Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomRowContent(state, onSet, onShutter, bottomStart)
        }
    }
}

/** Pixel-style mode switcher. Only modes this lens supports are listed. */
@Composable
private fun ModeStrip(state: CameraState, onSet: (SetSettings) -> Unit) {
    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
        if (state.capturing && state.mode == Mode.NIGHT) {
            Text("Hold still…", color = Color.White, style = MaterialTheme.typography.labelLarge)
        } else if (state.modes.size > 1 && !state.recording) { // Modes are locked mid-recording.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                state.modes.forEach { mode ->
                    val selected = mode == state.mode
                    Surface(
                        onClick = { onSet(SetSettings(mode = mode)) },
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
                        modifier = Modifier.height(40.dp),
                    ) {
                        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                            Text(modeLabel(mode), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

private fun modeLabel(mode: String) = when (mode) {
    Mode.VIDEO -> "Video"
    Mode.NIGHT -> "Night"
    Mode.PORTRAIT -> "Portrait"
    else -> "Photo"
}

@Composable
private fun RowScope.BottomRowContent(
    state: CameraState,
    onSet: (SetSettings) -> Unit,
    onShutter: () -> Unit,
    bottomStart: @Composable () -> Unit,
) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { bottomStart() }
    Box(contentAlignment = Alignment.Center) {
        // During a run the shutter is a stop button and must stay pressable.
        ShutterButton(
            onClick = onShutter,
            enabled = !state.capturing || state.sequenceRunning,
            stop = state.sequenceRunning || state.recording,
            record = state.mode == Mode.VIDEO,
        )
        if (state.capturing && !state.sequenceRunning) {
            CircularProgressIndicator(Modifier.size(84.dp), color = Color.White, strokeWidth = 4.dp)
        }
    }
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
        if (state.hasFront && !state.recording) {
            GlassIconButton(
                Icons.Rounded.Cameraswitch,
                "Switch camera",
                { onSet(SetSettings(lens = if (state.lens == Lens.BACK) Lens.FRONT else Lens.BACK)) },
                Modifier.size(56.dp),
            )
        }
    }
}

private fun flashIcon(flash: String) = when (flash) {
    Flash.ON -> Icons.Rounded.FlashOn
    Flash.AUTO -> Icons.Rounded.FlashAuto
    else -> Icons.Rounded.FlashOff
}

private fun timerIcon(timer: Int) = when (timer) {
    0 -> Icons.Rounded.TimerOff
    3 -> Icons.Rounded.Timer3
    10 -> Icons.Rounded.Timer10
    else -> Icons.Rounded.Timer
}

private fun <T> List<T>.next(current: T): T = this[(indexOf(current) + 1) % size]

private fun formatZoom(z: Float): String =
    if (z % 1f < 0.05f || z % 1f > 0.95f) Math.round(z).toString() else String.format(Locale.US, "%.1f", z)
