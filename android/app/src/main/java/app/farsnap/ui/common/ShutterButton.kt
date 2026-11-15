package app.farsnap.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * White ring shutter, shared by camera and remote. Squishes on press and gives a haptic tick.
 * [stop] turns it into a red stop button while a burst or interval run is going.
 */
@Composable
fun ShutterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stop: Boolean = false,
    /** Video mode: red record dot instead of the white photo disc. */
    record: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "shutterScale",
    )
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier
            .size(84.dp)
            .border(4.dp, Color.White.copy(alpha = alpha), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = when {
                    stop -> "Stop"
                    record -> "Start recording"
                    else -> "Take photo"
                },
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (stop) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFFFF3B30),
                modifier = Modifier.size(32.dp).scale(scale),
            ) {}
        } else {
            Surface(
                shape = CircleShape,
                color = if (record) Color(0xFFFF3B30) else Color.White.copy(alpha = alpha),
                modifier = Modifier.padding(if (record) 14.dp else 8.dp).size(if (record) 56.dp else 68.dp).scale(scale),
            ) {}
        }
    }
}
