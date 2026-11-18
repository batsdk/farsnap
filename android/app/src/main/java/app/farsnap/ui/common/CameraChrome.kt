package app.farsnap.ui.common

import android.app.Activity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.farsnap.link.StreamStats
import kotlinx.coroutines.delay
import java.util.WeakHashMap

/** Controls that float over a live camera image: dark translucent fill, white content. */
val GlassColor = Color.Black.copy(alpha = 0.45f)

@Composable
fun GlassIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(containerColor = GlassColor, contentColor = Color.White),
    ) {
        Icon(icon, contentDescription)
    }
}

/** Small status capsule, e.g. "● Connected to Pixel 9". */
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, live: Boolean = false, dotColor: Color = Color(0xFF34C759)) {
    Surface(modifier = modifier, shape = CircleShape, color = GlassColor, contentColor = Color.White) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (live) PulsingDot(dotColor)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PulsingDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "dot")
    val alpha = transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "dotAlpha",
    )
    // Read in the draw phase, so the pulse doesn't recompose the camera UI every frame.
    Box(Modifier.size(8.dp).graphicsLayer { this.alpha = alpha.value }.background(color, CircleShape))
}

/**
 * Counts the screens asking for a window effect, so it's undone only when the last one leaves. On a
 * role swap the new screen arrives before the old one is disposed; a plain on/off would let the old
 * screen's cleanup undo the new screen's setting.
 */
private class WindowEffect(private val on: (View) -> Unit, private val off: (View) -> Unit) {
    private val holders = WeakHashMap<View, Int>()

    fun hold(view: View) {
        val n = holders[view] ?: 0
        if (n == 0) on(view)
        holders[view] = n + 1
    }

    fun release(view: View) {
        val n = (holders[view] ?: return) - 1
        if (n > 0) {
            holders[view] = n
        } else {
            holders.remove(view)
            off(view)
        }
    }
}

private var barsBefore = true to true

private val lightBarIcons = WindowEffect(
    on = { view ->
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        barsBefore = controller.isAppearanceLightStatusBars to controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    },
    off = { view ->
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        controller.isAppearanceLightStatusBars = barsBefore.first
        controller.isAppearanceLightNavigationBars = barsBefore.second
    },
)

private var statusBefore = false

private val darkStatusIcons = WindowEffect(
    on = { view ->
        val controller = WindowCompat.getInsetsController((view.context as Activity).window, view)
        statusBefore = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = true
    },
    off = { view ->
        WindowCompat.getInsetsController((view.context as Activity).window, view).isAppearanceLightStatusBars = statusBefore
    },
)

private val screenOn = WindowEffect(on = { it.keepScreenOn = true }, off = { it.keepScreenOn = false })

/** Camera screens are always dark, so force light status/navigation bar icons while shown. */
@Composable
fun LightSystemBarIcons() {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view) {
        lightBarIcons.hold(view)
        onDispose { lightBarIcons.release(view) }
    }
}

/** Keeps the display on while shown (camera on a tripod, remote mid-shoot). */
@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        screenOn.hold(view)
        onDispose { screenOn.release(view) }
    }
}

private const val DIM_AFTER_MS = 30_000L
private const val DIM_BRIGHTNESS = 0.01f

/**
 * Camera phone on a tripod: after [DIM_AFTER_MS] without a touch the screen drops to minimum
 * brightness behind a dark veil (saves battery and heat on long shoots; the screen stays on). A touch
 * wakes it, and that touch is swallowed so a blind tap can't change a setting. [awake] keeps it bright,
 * e.g. during a countdown that the people in the shot are watching.
 */
@Composable
fun DimWhenIdle(enabled: Boolean, awake: Boolean, content: @Composable () -> Unit) {
    var touches by remember { mutableIntStateOf(0) }
    var dimmed by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, awake, touches) {
        dimmed = false
        if (!enabled || awake) return@LaunchedEffect
        delay(DIM_AFTER_MS)
        dimmed = true
    }
    WindowBrightness(if (dimmed) DIM_BRIGHTNESS else null)
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // Initial pass: see every touch before the controls do, without consuming it.
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++
                }
            }
        },
    ) {
        content()
        if (dimmed) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown().consume()
                            dimmed = false
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("Tap to wake", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.5f))
            }
        }
    }
}

/** Overrides the window brightness (0..1) while shown; null = system brightness. */
@Composable
private fun WindowBrightness(level: Float?) {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view, level) {
        val window = (view.context as Activity).window
        window.attributes = window.attributes.apply {
            screenBrightness = level ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}

/** Link health dot: green = smooth, amber = degraded, red = struggling. Unknown counts as smooth. */
fun linkColor(stats: StreamStats?): Color = when {
    stats == null || stats.rttMs < 150 -> Color(0xFF34C759)
    stats.rttMs < 300 -> Color(0xFFFFCC00)
    else -> Color(0xFFFF3B30)
}

/** "Pixel 9 · 720p" once the camera has reported stream stats. */
fun linkLabel(name: String, stats: StreamStats?): String = if (stats == null) name else "$name · ${stats.label}"

/** Daylight illustrations (Home, the intro) stay light in both themes, so the status bar icons stay dark over them. */
@Composable
fun DarkStatusIcons() {
    val view = LocalView.current
    if (view.isInEditMode) return
    // Counted like the other window effects: going from the intro to Home, the intro's cleanup runs after
    // Home has asked for dark icons, and a plain restore turned them light over Home's sky.
    DisposableEffect(view) {
        darkStatusIcons.hold(view)
        onDispose { darkStatusIcons.release(view) }
    }
}
