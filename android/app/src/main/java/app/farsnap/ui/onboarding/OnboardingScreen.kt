package app.farsnap.ui.onboarding

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.graphics.shapes.RoundedPolygon
import app.farsnap.R
import app.farsnap.ui.theme.FarsnapTheme
import kotlinx.coroutines.launch

/** Whether the first-launch intro has been seen. */
object Onboarding {
    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun isDone(context: Context) = prefs(context).getBoolean("onboarded", false)

    fun markDone(context: Context) = prefs(context).edit { putBoolean("onboarded", true) }
}

private class Page(val icon: ImageVector, val shape: RoundedPolygon, @StringRes val title: Int, @StringRes val body: Int)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val pages = listOf(
    Page(Icons.Rounded.PhotoCamera, MaterialShapes.Cookie9Sided, R.string.onboarding_1_title, R.string.onboarding_1_body),
    Page(Icons.Rounded.QrCodeScanner, MaterialShapes.Clover4Leaf, R.string.onboarding_2_title, R.string.onboarding_2_body),
    Page(Icons.Rounded.Lock, MaterialShapes.Sunny, R.string.onboarding_3_title, R.string.onboarding_3_body),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex

    Surface(color = colors.surface, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
                // Keeps its space on the last page so the pager doesn't jump.
                TextButton(onClick = onDone, enabled = !last, modifier = Modifier.padding(top = 4.dp).alpha(if (last) 0f else 1f)) {
                    Text(stringResource(R.string.onboarding_skip))
                }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { PageContent(pages[it], accent(it)) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Dots(count = pages.size, current = pager.currentPage)
                Spacer(Modifier.weight(1f))
                Button(onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                    Text(stringResource(if (last) R.string.onboarding_start else R.string.onboarding_next))
                }
            }
        }
    }
}

@Composable
private fun accent(page: Int): Pair<Color, Color> = with(MaterialTheme.colorScheme) {
    when (page) {
        0 -> primaryContainer to onPrimaryContainer
        1 -> tertiaryContainer to onTertiaryContainer
        else -> secondaryContainer to onSecondaryContainer
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PageContent(page: Page, accent: Pair<Color, Color>) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(shape = page.shape.toShape(), color = accent.first, contentColor = accent.second, modifier = Modifier.size(160.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(page.icon, contentDescription = null, modifier = Modifier.size(72.dp)) }
        }
        Spacer(Modifier.height(40.dp))
        Text(
            stringResource(page.title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(page.body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun Dots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 24.dp else 8.dp, label = "dot")
            Surface(
                shape = CircleShape,
                color = if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.height(8.dp).width(width),
            ) {}
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OnboardingPreview() {
    FarsnapTheme { OnboardingScreen(onDone = {}) }
}
