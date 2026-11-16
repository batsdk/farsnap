package app.farsnap.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Graphite neutrals with one amber accent, like a camera's focus-confirm light.
// Secondary and tertiary stay neutral so the accent is the only color in the chrome.

private val LightColors = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFDEFD8),
    onPrimaryContainer = Color(0xFF5A2E02),
    secondary = Color(0xFF525252),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDEDEE),
    onSecondaryContainer = Color(0xFF171717),
    tertiary = Color(0xFF525252),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDEDEE),
    onTertiaryContainer = Color(0xFF171717),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF171717),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF171717),
    surfaceVariant = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFF525252),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF4F4F5),
    surfaceContainerHigh = Color(0xFFEDEDEE),
    surfaceContainerHighest = Color(0xFFE6E6E8),
    outline = Color(0xFF737373),
    outlineVariant = Color(0xFFE2E2E4),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5A524),
    onPrimary = Color(0xFF1C1305),
    primaryContainer = Color(0xFF3A2A0E),
    onPrimaryContainer = Color(0xFFFCD9A0),
    secondary = Color(0xFFA1A1A6),
    onSecondary = Color(0xFF141415),
    secondaryContainer = Color(0xFF232325),
    onSecondaryContainer = Color(0xFFEDEDED),
    tertiary = Color(0xFFA1A1A6),
    onTertiary = Color(0xFF141415),
    tertiaryContainer = Color(0xFF232325),
    onTertiaryContainer = Color(0xFFEDEDED),
    background = Color(0xFF141415),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF141415),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF19191B),
    onSurfaceVariant = Color(0xFFA1A1A6),
    surfaceContainerLowest = Color(0xFF0F0F10),
    surfaceContainerLow = Color(0xFF171718),
    surfaceContainer = Color(0xFF19191B),
    surfaceContainerHigh = Color(0xFF232325),
    surfaceContainerHighest = Color(0xFF2B2B2E),
    outline = Color(0xFF85858B),
    outlineVariant = Color(0xFF2E2E31),
)

/** Fixed Farsnap palette (no wallpaper colors) and standard, non-bouncy motion. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FarsnapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialExpressiveTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        motionScheme = MotionScheme.standard(),
        content = content,
    )
}
