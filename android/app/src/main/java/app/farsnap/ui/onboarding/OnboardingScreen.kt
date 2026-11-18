package app.farsnap.ui.onboarding

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.farsnap.R
import app.farsnap.ui.common.DarkStatusIcons
import app.farsnap.ui.common.DayScene
import app.farsnap.ui.common.PairArt
import app.farsnap.ui.common.PairStage
import app.farsnap.ui.theme.FarsnapTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Whether the first-launch intro has been seen. */
object Onboarding {
    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun isDone(context: Context) = prefs(context).getBoolean("onboarded", false)

    fun markDone(context: Context) = prefs(context).edit { putBoolean("onboarded", true) }
}

private class Page(val art: PairArt, @StringRes val title: Int, @StringRes val body: Int)

private val pages = listOf(
    Page(PairArt.Shoot, R.string.onboarding_1_title, R.string.onboarding_1_body),
    Page(PairArt.Pair, R.string.onboarding_2_title, R.string.onboarding_2_body),
    Page(PairArt.Private, R.string.onboarding_3_title, R.string.onboarding_3_body),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex
    DarkStatusIcons()

    Surface(color = colors.surface, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                HorizontalPager(pager, Modifier.weight(1f)) { index ->
                    // Pages away from the centre (-1..1): the phones lag behind the swipe, so the art has depth.
                    PageContent(pages[index]) { (pager.currentPage - index) + pager.currentPageOffsetFraction }
                }
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dots(count = pages.size, current = pager.currentPage)
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                        contentPadding = PaddingValues(start = 28.dp, end = 20.dp),
                        modifier = Modifier.height(56.dp),
                    ) {
                        Text(stringResource(if (last) R.string.onboarding_start else R.string.onboarding_next), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
            // Over the daylight art in both themes, so it's a light pill rather than a themed text button.
            // Keeps its place on the last page (just hidden) so nothing shifts.
            Surface(
                onClick = onDone,
                enabled = !last,
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.82f),
                contentColor = Color(0xFF171717),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 16.dp)
                    .alpha(if (last) 0f else 1f),
            ) {
                Text(
                    stringResource(R.string.onboarding_skip),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun PageContent(page: Page, offset: () -> Float) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            val parallax = Modifier.graphicsLayer { translationX = offset() * size.width * 0.35f }
            if (page.art == PairArt.Shoot) {
                DayScene(Modifier.matchParentSize()) // Home's hero: the phone on its tripod, the subject holding the remote.
            } else {
                PairStage(page.art, Modifier.matchParentSize(), foreground = parallax)
            }
        }
        // A sheet rising over the art's bottom edge, like Home. Fixed minimum height so the art doesn't
        // change size between pages with shorter or longer text. Mid-swipe, the corners where two pages'
        // sheets meet go square, so the sheets read as one instead of leaving a notch of art between them.
        Column(
            Modifier
                .fillMaxWidth()
                .offset(y = (-28).dp)
                .graphicsLayer {
                    val pos = offset()
                    val meet = 1f - (abs(pos) * 6f).coerceAtMost(1f)
                    val corner = 28.dp.toPx()
                    shape = AbsoluteRoundedCornerShape(
                        topLeft = corner * if (pos < 0f) meet else 1f, // Page coming in from the right.
                        topRight = corner * if (pos > 0f) meet else 1f, // Page leaving to the left.
                    )
                    clip = true
                }
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.heightIn(min = 196.dp).padding(start = 24.dp, end = 24.dp, top = 32.dp)) {
                Text(
                    stringResource(page.title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(page.body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

private val Ease = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
private fun Dots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 24.dp else 8.dp, tween(300, easing = Ease), label = "dot")
            Surface(
                shape = CircleShape,
                color = if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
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
