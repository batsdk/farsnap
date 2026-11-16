package app.farsnap.ui.home

import android.app.Activity
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhotoCameraFront
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.farsnap.R
import app.farsnap.ui.common.Amber
import app.farsnap.ui.common.DayScene
import app.farsnap.ui.common.PhoneGlyph
import app.farsnap.ui.common.PhoneRole
import app.farsnap.ui.theme.FarsnapTheme

@Composable
fun HomeScreen(onCamera: () -> Unit, onRemote: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DarkStatusIcons()
    Surface(color = colors.surface, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(320.dp)) {
                DayScene(Modifier.matchParentSize())
            }
            // A sheet rising over the scene's bottom edge.
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = colors.surface,
                modifier = Modifier.fillMaxWidth().offset(y = (-28).dp),
            ) {
                Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 24.dp)) {
                    RoleTile(
                        role = PhoneRole.Camera,
                        title = stringResource(R.string.role_camera_title),
                        body = stringResource(R.string.role_camera_body),
                        onClick = onCamera,
                    )
                    Spacer(Modifier.height(12.dp))
                    RoleTile(
                        role = PhoneRole.Remote,
                        title = stringResource(R.string.role_remote_title),
                        body = stringResource(R.string.role_remote_body),
                        onClick = onRemote,
                    )

                    Spacer(Modifier.height(40.dp))
                    Text(stringResource(R.string.home_ideas_title), style = MaterialTheme.typography.titleMedium)
                    UseCases(Modifier.padding(top = 12.dp))

                    Spacer(Modifier.height(40.dp))
                    Text(stringResource(R.string.home_how_title), style = MaterialTheme.typography.titleMedium)
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Step(1, stringResource(R.string.home_step_1))
                        Step(2, stringResource(R.string.home_step_2))
                        Step(3, stringResource(R.string.home_step_3))
                    }

                    Text(
                        listOf(R.string.badge_offline, R.string.badge_no_ads, R.string.badge_free)
                            .map { stringResource(it) }
                            .joinToString("  ·  "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.outline,
                        modifier = Modifier.padding(top = 32.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }
}

/** The scene is daylight in both themes, so the status bar icons stay dark while Home shows. */
@Composable
private fun DarkStatusIcons() {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(view) {
        val window = (view.context as Activity).window
        val insets = WindowCompat.getInsetsController(window, view)
        val before = insets.isAppearanceLightStatusBars
        insets.isAppearanceLightStatusBars = true
        onDispose { insets.isAppearanceLightStatusBars = before }
    }
}

private val Ease = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** A large tonal card; the role's phone bleeds off the bottom edge. Corners tighten while pressed. */
@Composable
private fun RoleTile(role: PhoneRole, title: String, body: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (role) {
        PhoneRole.Camera -> Amber to Color(0xFF1C1305)
        PhoneRole.Remote -> colors.surfaceContainerHigh to colors.onSurface
    }
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 20.dp else 28.dp, tween(150, easing = Ease), label = "corner")
    Surface(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            onClick()
        },
        shape = RoundedCornerShape(radius),
        color = container,
        contentColor = content,
        interactionSource = interaction,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 140.dp)) {
            Box(Modifier.matchParentSize()) {
                PhoneGlyph(
                    role,
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 20.dp, end = 24.dp)
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .rotate(if (role == PhoneRole.Camera) -6f else 6f)
                        .size(68.dp, 134.dp),
                )
            }
            Column(Modifier.align(Alignment.CenterStart).padding(start = 24.dp, end = 116.dp, top = 20.dp, bottom = 20.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = content.copy(alpha = 0.78f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** What people use two phones for; scrolls sideways so the roles stay the focus. */
@Composable
private fun UseCases(modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).height(IntrinsicSize.Max), // Cards share the tallest height.
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UseCase(Icons.Rounded.Groups, stringResource(R.string.idea_group_title), stringResource(R.string.idea_group_body))
        UseCase(Icons.Rounded.PhotoCameraFront, stringResource(R.string.idea_booth_title), stringResource(R.string.idea_booth_body))
        UseCase(Icons.Rounded.Pets, stringResource(R.string.idea_monitor_title), stringResource(R.string.idea_monitor_body))
    }
}

@Composable
private fun UseCase(icon: ImageVector, title: String, body: String) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = colors.surfaceContainer, modifier = Modifier.width(220.dp).fillMaxHeight()) {
        Column(Modifier.padding(20.dp)) {
            Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(28.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).border(1.dp, colors.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun HomePreview() {
    FarsnapTheme { HomeScreen(onCamera = {}, onRemote = {}) }
}
