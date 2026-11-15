package app.farsnap.ui.common

import android.app.Activity
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.farsnap.link.StreamStats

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

/** Camera screens are always dark, so force light status/navigation bar icons while shown. */
@Composable
fun LightSystemBarIcons() {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view) {
        val window = (view.context as Activity).window
        val controller = WindowCompat.getInsetsController(window, view)
        val status = controller.isAppearanceLightStatusBars
        val nav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.isAppearanceLightStatusBars = status
            controller.isAppearanceLightNavigationBars = nav
        }
    }
}

/** Keeps the display on while shown (camera on a tripod, remote mid-shoot). */
@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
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
