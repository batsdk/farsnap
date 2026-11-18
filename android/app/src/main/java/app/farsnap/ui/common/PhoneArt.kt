package app.farsnap.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.farsnap.ui.theme.FarsnapTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What the two-phone drawing shows: shooting, pairing by QR, or the private link. */
enum class PairArt { Shoot, Pair, Private }

enum class PhoneRole { Camera, Remote }

// A small palette: each scene is tints of one hue, details are ink, and amber is the only accent.

// Phones are hardware, so they keep their own colors in both themes.
private val Body = Color(0xFF26282E)
private val Edge = Color.White.copy(alpha = 0.12f)
private val Glass = Color.White.copy(alpha = 0.08f)
private val Ui = Color(0xFF0E0E0F)
private val Paper = Color(0xFFF5F5F4)
private val Ink = Color(0xFF1F2A37)

// The scene has its own light, so the amber is fixed rather than the theme's.
val Amber = Color(0xFFF5A524)
private val AmberInk = Color(0xFFD97F06)
private val AmberSoft = Color(0xFFFFD58A)
private val GroundShadow = Color.Black.copy(alpha = 0.12f)

// Daylight: sage tints under a pale sky.
private val Sky = Color(0xFFDCEFF8)
private val SunCore = Color(0xFFFFE3A3)
private val Haze = Color(0xFFC4E3D0)
private val HillMid = Color(0xFF9ED0B2)
private val Grass = Color(0xFF7BBE96)

// Golden hour: mauve tints under a peach sky.
private val DuskSky = Color(0xFFF8DCCB)
private val DuskSun = Color(0xFFFFF1DE)
private val Ridge = Color(0xFFE2C6CF)
private val RidgeNear = Color(0xFFCDAFC4)
private val Lake = Color(0xFFEFD3D2)
private val ShoreLight = Color(0xFFAF90AE)
private val Shore = Color(0xFF977897)

// People share the ink and the accent; only skin varies.
private val SkinWarm = Color(0xFFE7B48F)
private val SkinDeep = Color(0xFFB27A57)

private class Look(val shirt: Color, val skin: Color, val bun: Boolean = false)

private val Hiker = Look(Amber, SkinDeep)
private val Friend = Look(Color.White, SkinWarm, bun = true)
private val Holder = Look(Amber, SkinWarm)
private val Kid = Look(AmberSoft, SkinDeep, bun = true)

// Motion. Idle loops are slow and small; the one big beat is the photo being taken.

/** Every idle loop shares one lap and repeats a whole number of times in it, so nothing jumps at the seam. */
private const val LapMs = 8000

@Composable
private fun rememberLap(label: String): State<Float> = rememberInfiniteTransition(label)
    .animateFloat(0f, 1f, infiniteRepeatable(tween(LapMs, easing = LinearEasing)), label = label)

/** Runs 0..1 once as the art appears; each part pops in at its own point along it. */
@Composable
private fun rememberEntrance(): State<Float> {
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(1400, easing = LinearEasing)) }
    return entrance.asState()
}

private val Ease = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private fun wave(t: Float, times: Int, shift: Float = 0f) = sin((t * times + shift) * 2 * PI).toFloat()

/** How far [t] is between [from] and [to], 0..1. */
private fun span(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** Rises and falls back once between [from] and [to]. */
private fun bump(t: Float, from: Float, to: Float) = sin(span(t, from, to) * PI).toFloat()

/** Closed for a tenth of a second, [times] a lap. */
private fun blinks(t: Float, times: Int, shift: Float) = (t * times + shift) % 1f < 0.025f

/** Overshoots a little and settles, for things popping into place. */
private fun backOut(x: Float): Float {
    val p = x - 1
    return 1 + 2.9f * p * p * p + 1.9f * p * p
}

private fun smooth(x: Float) = x * x * (3 - 2 * x)

private inline fun DrawScope.pop(amount: Float, pivot: Offset, block: DrawScope.() -> Unit) {
    if (amount > 0f) scale(amount, pivot, block)
}

/** One photo a lap: the remote is pressed, a pulse runs down the link, the camera flashes and everyone hops. */
private object Shot {
    fun press(t: Float) = bump(t, 0.5f, 0.58f)
    fun pulse(t: Float) = smooth(span(t, 0.54f, 0.64f))
    fun flash(t: Float) = if (t < 0.64f) 0f else 1f - span(t, 0.64f, 0.74f)
    fun squeeze(t: Float) = bump(t, 0.64f, 0.76f)
    fun hop(t: Float, shift: Float = 0f) = bump(t, 0.66f + shift, 0.76f + shift)
    fun joy(t: Float) = bump(t, 0.64f, 0.92f)
}

/**
 * The camera phone propped up on the left, the remote with its live view on the right. Drawn for the
 * daylight [PairStage], so its colors are fixed. The phones float out of step and the link's dots drift
 * from camera to remote. On the pairing page the remote scans the code, ticks, and only then links up.
 */
@Composable
fun PhonePair(art: PairArt, modifier: Modifier = Modifier) {
    // Animated values are read while drawing, so the motion only redraws this canvas.
    val lap = rememberLap("pair")
    val entrance = rememberEntrance()
    Canvas(modifier.aspectRatio(300f / 220f)) {
        val u = size.width / 300f
        val t = lap.value
        val e = entrance.value
        val camLift = (1 + wave(t, 2)) * 2 * u
        val remoteLift = (1 + wave(t, 2, 0.5f)) * 2 * u
        val camIn = backOut(span(e, 0f, 0.5f))
        val remoteIn = backOut(span(e, 0.15f, 0.65f))
        groundShadow(Offset(92 * u, 202 * u), 104 * u * camIn, camLift / (4 * u))
        groundShadow(Offset(214 * u, 205 * u), 92 * u * remoteIn, remoteLift / (4 * u))

        val cam = Rect(Offset(44 * u, 22 * u - camLift), Size(92 * u, 180 * u))
        pop(camIn, Offset(cam.center.x, cam.bottom)) {
            phone(cam, -6f, u) {
                if (art == PairArt.Pair) qr(it) else scene(it)
                if (art == PairArt.Shoot) flashScreen(it, Shot.flash(t))
            }
        }
        // Pairing: two sweeps over the code, a tick, then the link holds until the lap ends.
        val pairing = art == PairArt.Pair
        val paired = backOut(span(t, 0.62f, 0.74f)) * (1 - span(t, 0.92f, 0.98f))
        val remote = Rect(Offset(172 * u, 40 * u - remoteLift), Size(84 * u, 166 * u))
        pop(remoteIn, Offset(remote.center.x, remote.bottom)) {
            phone(remote, 4f, u) {
                if (pairing) {
                    remoteScreen(
                        it, u, showsQr = true,
                        scan = 0.5f - 0.5f * cos(span(t, 0f, 0.6f) * 3 * PI).toFloat(),
                        scanAlpha = span(t, 0f, 0.04f) * (1 - span(t, 0.58f, 0.64f)),
                        paired = paired,
                    )
                } else {
                    remoteScreen(it, u, showsQr = false)
                }
            }
        }

        val from = Offset(118 * u, 40 * u - camLift)
        val bend = Offset(156 * u, 4 * u)
        val to = Offset(200 * u, 52 * u - remoteLift)
        val linked = span(e, 0.5f, 0.8f) * if (pairing) span(t, 0.62f, 0.7f) * (1 - span(t, 0.92f, 0.98f)) else 1f
        link(from, bend, to, u, drift = t * 8 % 1f, alpha = linked)
        // The link itself is what stays private: a lock at its middle, its shackle snapping shut.
        if (art == PairArt.Private) {
            val mid = quad(from, bend, to, 0.5f) + Offset(0f, wave(t, 2, 0.25f) * 2 * u)
            val ring = t * 2 % 1f
            val settled = span(e, 0.85f, 1f)
            drawCircle(Amber.copy(alpha = 0.5f * (1 - ring) * settled), (14 + ring * 16) * u, mid, style = Stroke(2 * u))
            pop(backOut(span(e, 0.5f, 0.8f)), mid) { lock(mid, u, open = 1 - Ease.transform(span(e, 0.75f, 1f))) }
        }
    }
}

/**
 * Full-bleed intro art: the phones stand on a sunny hillside, the same daylight as [DayScene].
 * [foreground] goes on the phones only (e.g. a parallax shift) so the landscape stays put.
 */
@Composable
fun PairStage(art: PairArt, modifier: Modifier = Modifier, foreground: Modifier = Modifier) {
    val lap = rememberLap("stage")
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { hillside(lap.value) }
        PhonePair(
            art,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 64.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth(0.88f)
                .then(foreground),
        )
    }
}

private fun DrawScope.hillside(t: Float) {
    val w = size.width
    val h = size.height
    val u = w / 360f
    val horizon = h * 0.66f
    daySky(u, t, entrance = 1f)
    fun rolling(top: Float, dip: Float) =
        Hill(Offset(0f, top), Offset(w * 0.3f, top - dip), Offset(w * 0.6f, top + dip), Offset(w, top - dip * 0.4f))
    hill(rolling(horizon - 6 * u, 22 * u), Haze)
    hill(rolling(horizon + 30 * u, -16 * u), HillMid)
    hill(rolling(h * 0.8f, 10 * u), Grass)
}

/**
 * Sky, sun and clouds, placed alike in [DayScene] and [hillside] so swiping between intro pages keeps
 * the same sky. The sun's halo breathes and the clouds sway; on [entrance] the sun pops and the clouds
 * slide in from the edges.
 */
private fun DrawScope.daySky(u: Float, t: Float, entrance: Float) {
    val w = size.width
    val h = size.height
    drawRect(Sky)
    val sun = Offset(w * 0.8f, h * 0.2f)
    pop(backOut(span(entrance, 0f, 0.4f)), sun) {
        drawCircle(Color.White.copy(alpha = 0.5f), 48 * u * (1 + 0.05f * wave(t, 2)), sun)
        drawCircle(SunCore, 26 * u, sun)
    }
    val drift = 1 - Ease.transform(span(entrance, 0.05f, 0.5f))
    cloud(Offset(w * 0.84f + wave(t, 1) * 8 * u + drift * 120 * u, h * 0.3f), u)
    cloud(Offset(w * 0.18f + wave(t, 1, 0.4f) * 6 * u - drift * 120 * u, h * 0.5f), u * 0.7f)
}

/** A small phone for a role tile: the camera shows the scene, the remote its live view. */
@Composable
fun PhoneGlyph(role: PhoneRole, modifier: Modifier = Modifier) {
    Canvas(modifier.size(40.dp, 64.dp)) {
        val u = size.width / 84f
        phone(Rect(Offset.Zero, size), 0f, u) {
            if (role == PhoneRole.Camera) scene(it) else remoteScreen(it, u, showsQr = false)
        }
    }
}

private fun Rect.at(x: Float, y: Float) = Offset(left + width * x, top + height * y)

/** A point [s] (0..1) along the curve from [a] to [c], bending towards [b]. */
private fun quad(a: Offset, b: Offset, c: Offset, s: Float): Offset {
    val m = 1 - s
    return a * (m * m) + b * (2 * m * s) + c * (s * s)
}

/** A hill's top edge as one cubic curve, so things can stand on it [at] any point along it. */
private class Hill(val a: Offset, val b: Offset, val c: Offset, val d: Offset) {
    fun at(s: Float): Offset {
        val m = 1 - s
        return a * (m * m * m) + b * (3 * m * m * s) + c * (3 * m * s * s) + d * (s * s * s)
    }
}

private fun DrawScope.hill(hill: Hill, color: Color) = drawPath(
    Path().apply {
        moveTo(hill.a.x, hill.a.y)
        cubicTo(hill.b.x, hill.b.y, hill.c.x, hill.c.y, hill.d.x, hill.d.y)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    },
    color,
)

private fun DrawScope.groundShadow(center: Offset, width: Float, lift: Float) {
    if (width <= 0f) return
    // Rising phones cast a smaller, fainter shadow.
    val w = width * (1 - 0.12f * lift)
    drawOval(GroundShadow.copy(alpha = 0.12f * (1 - 0.35f * lift)), Offset(center.x - w / 2, center.y - w * 0.055f), Size(w, w * 0.11f))
}

private fun DrawScope.phone(r: Rect, angle: Float, u: Float, screen: DrawScope.(Rect) -> Unit) {
    rotate(angle, Offset(r.center.x, r.bottom)) {
        val corner = CornerRadius(14 * u)
        drawRoundRect(Body, r.topLeft, r.size, corner)
        drawRoundRect(Edge, r.topLeft, r.size, corner, style = Stroke(1 * u))
        val s = r.deflate(4 * u)
        clipPath(Path().apply { addRoundRect(RoundRect(s, CornerRadius(10 * u))) }) {
            screen(s)
            // A band of light across the glass.
            val band = Path().apply {
                moveTo(s.left + s.width * 0.55f, s.top)
                lineTo(s.left + s.width * 0.85f, s.top)
                lineTo(s.left + s.width * 0.25f, s.bottom)
                lineTo(s.left - s.width * 0.05f, s.bottom)
                close()
            }
            drawPath(band, Glass)
        }
    }
}

private fun DrawScope.flashScreen(r: Rect, amount: Float) {
    if (amount > 0f) drawRect(Color.White.copy(alpha = 0.9f * amount), r.topLeft, r.size)
}

/** The shot: someone standing on a hill, the sun behind. */
private fun DrawScope.scene(r: Rect) {
    drawRect(Sky, r.topLeft, r.size)
    drawCircle(SunCore, r.width * 0.14f, r.at(0.68f, 0.5f))
    val near = Path().apply {
        moveTo(r.left, r.top + r.height * 0.74f)
        quadraticTo(r.at(0.55f, 0.66f).x, r.at(0.55f, 0.66f).y, r.right, r.top + r.height * 0.76f)
        lineTo(r.right, r.bottom)
        lineTo(r.left, r.bottom)
        close()
    }
    drawPath(near, HillMid)
    buddy(r.at(0.32f, 0.78f), r.height * 0.2f, Hiker, breath = 0f, blink = false)
}

private fun DrawScope.qr(r: Rect) {
    drawRect(Paper, r.topLeft, r.size)
    val n = 13
    val side = r.width * 0.72f
    val m = side / n
    val o = Offset(r.center.x - side / 2, r.center.y - side / 2)
    for (y in 0 until n) for (x in 0 until n) {
        val inFinder = (x < 4 && y < 4) || (x > n - 5 && y < 4) || (x < 4 && y > n - 5)
        if (!inFinder && (x * 7 + y * 11 + x * y) % 3 == 0) {
            drawRect(Ui, Offset(o.x + x * m, o.y + y * m), Size(m, m))
        }
    }
    listOf(Offset(0f, 0f), Offset((n - 3) * m, 0f), Offset(0f, (n - 3) * m)).forEach {
        val c = o + it
        drawRect(Ui, c + Offset(m * 0.35f, m * 0.35f), Size(m * 2.3f, m * 2.3f), style = Stroke(m * 0.7f))
        drawRect(Ui, c + Offset(m, m), Size(m, m))
    }
}

/**
 * The remote app: live view in viewfinder brackets, shutter below. While pairing, a scan line sweeps the
 * code at [scan] (0 top, 1 bottom) and a tick pops up once [paired].
 */
private fun DrawScope.remoteScreen(
    r: Rect,
    u: Float,
    showsQr: Boolean,
    scan: Float = 0f,
    scanAlpha: Float = 0f,
    paired: Float = 0f,
) {
    drawRect(Ui, r.topLeft, r.size)
    val view = Rect(r.left, r.top + r.height * 0.12f, r.right, r.top + r.height * 0.74f)
    if (showsQr) qr(view) else scene(view)
    if (scanAlpha > 0f) {
        val y = view.top + view.height * (0.12f + 0.76f * scan)
        drawRect(
            Brush.verticalGradient(listOf(Amber.copy(alpha = 0f), Amber.copy(alpha = 0.45f * scanAlpha)), y - 14 * u, y),
            Offset(view.left, y - 14 * u),
            Size(view.width, 14 * u),
        )
        drawLine(AmberInk.copy(alpha = scanAlpha), Offset(view.left + 4 * u, y), Offset(view.right - 4 * u, y), 1.5f * u, StrokeCap.Round)
    }
    // Dark on the white code, light on the scene.
    brackets(view.deflate(6 * u), 8 * u, 1.5f * u, if (showsQr) Ui else Color.White.copy(alpha = 0.9f))
    pop(paired, view.center) { tick(view.center, u) }
    val shutter = r.at(0.5f, 0.87f)
    drawCircle(Color.White, 9 * u, shutter, style = Stroke(2 * u))
    drawCircle(Color.White, 6 * u, shutter)
}

private fun DrawScope.tick(c: Offset, u: Float) {
    drawCircle(Color.White, 16 * u, c)
    drawCircle(Amber, 13 * u, c)
    val mark = Path().apply {
        moveTo(c.x - 5.5f * u, c.y + 0.5f * u)
        lineTo(c.x - 1.5f * u, c.y + 4.5f * u)
        lineTo(c.x + 6 * u, c.y - 4 * u)
    }
    drawPath(mark, Color.White, style = Stroke(3 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Viewfinder corner marks, Farsnap's one recurring detail. */
private fun DrawScope.brackets(r: Rect, arm: Float, width: Float, color: Color) {
    val stroke = Stroke(width, cap = StrokeCap.Round)
    listOf(
        Triple(r.topLeft, 1f, 1f),
        Triple(r.topRight, -1f, 1f),
        Triple(r.bottomLeft, 1f, -1f),
        Triple(r.bottomRight, -1f, -1f),
    ).forEach { (p, dx, dy) ->
        val corner = Path().apply {
            moveTo(p.x + dx * arm, p.y)
            lineTo(p.x, p.y)
            lineTo(p.x, p.y + dy * arm)
        }
        drawPath(corner, color, style = stroke)
    }
}

/** A padlock badge; [open] 1 lifts the shackle clear, 0 has it shut. */
private fun DrawScope.lock(c: Offset, u: Float, open: Float) {
    drawCircle(Color.White, 14 * u, c)
    val lift = open * 4 * u
    val shackle = Stroke(2.2f * u, cap = StrokeCap.Round)
    drawArc(AmberInk, 180f, 180f, false, Offset(c.x - 4.5f * u, c.y - 8 * u - lift), Size(9 * u, 10 * u), style = shackle)
    listOf(-4.5f, 4.5f).forEach { dx ->
        drawLine(AmberInk, Offset(c.x + dx * u, c.y - 3 * u - lift), Offset(c.x + dx * u, c.y), 2.2f * u, StrokeCap.Round)
    }
    drawRoundRect(Amber, Offset(c.x - 7 * u, c.y - 1 * u), Size(14 * u, 10 * u), CornerRadius(2.5f * u))
    drawCircle(Color.White, 1.6f * u, Offset(c.x, c.y + 3.5f * u))
}

/** The dotted link between two phones; [drift] (0..1) moves its dots along from [from] towards [to]. */
private fun DrawScope.link(from: Offset, bend: Offset, to: Offset, u: Float, drift: Float, alpha: Float) {
    if (alpha <= 0f) return
    val arc = Path().apply {
        moveTo(from.x, from.y)
        quadraticTo(bend.x, bend.y, to.x, to.y)
    }
    // A near-zero dash with round caps draws dots; a negative phase moves them away from the start.
    val dots = PathEffect.dashPathEffect(floatArrayOf(0.1f, 10 * u), -drift * 10 * u)
    drawPath(arc, Color.White.copy(alpha = alpha), style = Stroke(6 * u, cap = StrokeCap.Round, pathEffect = dots))
    drawPath(arc, AmberInk.copy(alpha = alpha), style = Stroke(3 * u, cap = StrokeCap.Round, pathEffect = dots))
}

/** A bright pulse [at] 0..1 along the link, with a short tail behind it. */
private fun DrawScope.pulse(from: Offset, bend: Offset, to: Offset, at: Float, u: Float) {
    if (at <= 0f || at >= 1f) return
    for (i in 3 downTo 0) {
        drawCircle(Color.White.copy(alpha = 1f - i * 0.25f), (5 - i) * u, quad(from, bend, to, (at - i * 0.05f).coerceAtLeast(0f)))
    }
    drawCircle(Amber, 2.5f * u, quad(from, bend, to, at))
}

/** The camera phone on its tripod, seen from behind, its screen showing the shot. Returns the phone's frame. */
private fun DrawScope.tripodCam(head: Offset, u: Float, appear: Float, flash: Float, screen: DrawScope.(Rect) -> Unit): Rect {
    val cam = Rect(Offset(head.x - 40 * u, head.y - 48 * u), Size(80 * u, 42 * u))
    pop(appear, Offset(head.x, size.height)) {
        listOf(-0.09f, 0f, 0.08f).forEach { dx ->
            drawLine(Ink, head, Offset(head.x + size.width * dx, size.height + 4 * u), 3 * u, StrokeCap.Round)
        }
        drawLine(Ink, head, Offset(head.x, cam.bottom), 4 * u)
        phone(cam, -3f, u * 0.7f) {
            screen(it)
            flashScreen(it, flash)
        }
    }
    // Light bursts off the phone as it takes the shot.
    if (flash > 0f) {
        val out = 1 - flash
        listOf(-160f, -125f, -90f, -55f, -20f).forEach { deg ->
            val a = deg / 180f * PI.toFloat()
            val dir = Offset(cos(a), sin(a))
            val start = cam.center + Offset(dir.x * (50 + out * 12) * u, dir.y * (32 + out * 12) * u)
            drawLine(Amber.copy(alpha = flash), start, start + dir * (9 * u), 3 * u, StrokeCap.Round)
        }
    }
    return cam
}

/** Twinkles around [around] just after the photo is taken. */
private fun DrawScope.sparkles(around: Rect, t: Float, u: Float) {
    listOf(Triple(-0.08f, 0.15f, 0f), Triple(1.08f, 0.3f, 0.04f), Triple(0.8f, -0.1f, 0.08f)).forEach { (x, y, delay) ->
        val s = bump(t, 0.68f + delay, 0.84f + delay)
        if (s > 0f) sparkle(around.at(x, y), 7 * u * s)
    }
}

private fun DrawScope.sparkle(c: Offset, r: Float) {
    val star = Path().apply {
        moveTo(c.x, c.y - r)
        quadraticTo(c.x, c.y, c.x + r, c.y)
        quadraticTo(c.x, c.y, c.x, c.y + r)
        quadraticTo(c.x, c.y, c.x - r, c.y)
        quadraticTo(c.x, c.y, c.x, c.y - r)
        close()
    }
    drawPath(star, Amber)
}

/**
 * Someone standing at [feet], [tall] from feet to the top of the head, facing us. [breath] (-1..1) lifts
 * the upper body, [blink] closes the eyes and [joy] (0..1) widens the smile. Given [reach], the arm on that
 * side holds the remote up there.
 */
private fun DrawScope.buddy(
    feet: Offset,
    tall: Float,
    look: Look,
    breath: Float,
    blink: Boolean,
    joy: Float = 0f,
    reach: Offset? = null,
) {
    val x = feet.x
    // Legs stay planted; everything above rises and falls with each breath.
    listOf(-1f, 1f).forEach { side ->
        drawRoundRect(
            Ink,
            Offset(x + side * tall * 0.075f - tall * 0.055f, feet.y - tall * 0.3f),
            Size(tall * 0.11f, tall * 0.3f),
            CornerRadius(tall * 0.055f),
        )
    }
    val lift = breath * tall * 0.012f
    val shoulderY = feet.y - tall * 0.58f - lift
    val sleeve = tall * 0.09f
    listOf(-1f, 1f).forEach { side ->
        val raised = reach?.takeIf { (it.x < x) == (side < 0) }
        val hand = raised ?: Offset(x + side * tall * 0.2f, feet.y - tall * 0.33f - lift * 0.5f)
        drawLine(look.shirt, Offset(x + side * tall * 0.12f, shoulderY + sleeve * 0.6f), hand, sleeve, StrokeCap.Round)
        if (raised != null) {
            drawRoundRect(Ui, Offset(hand.x - tall * 0.045f, hand.y - tall * 0.14f), Size(tall * 0.09f, tall * 0.14f), CornerRadius(tall * 0.02f))
            drawCircle(Amber, tall * 0.015f, Offset(hand.x, hand.y - tall * 0.11f))
        }
        drawCircle(look.skin, sleeve * 0.55f, hand)
    }
    drawRoundRect(look.shirt, Offset(x - tall * 0.17f, shoulderY), Size(tall * 0.34f, tall * 0.33f), CornerRadius(tall * 0.13f))

    val head = Offset(x, feet.y - tall * 0.79f - lift)
    val r = tall * 0.17f
    if (look.bun) drawCircle(Ink, r * 0.42f, Offset(head.x + r * 0.15f, head.y - r * 1.02f))
    drawCircle(look.skin, r, head)
    drawArc(Ink, 180f, 180f, true, Offset(head.x - r * 1.04f, head.y - r * 1.08f), Size(r * 2.08f, r * 1.6f))
    val eyeY = head.y + r * 0.12f
    listOf(-1f, 1f).forEach { side ->
        val eye = Offset(head.x + side * r * 0.38f, eyeY)
        if (blink) {
            drawLine(Ink, eye - Offset(r * 0.12f, 0f), eye + Offset(r * 0.12f, 0f), r * 0.09f, StrokeCap.Round)
        } else {
            drawCircle(Ink, r * 0.11f, eye)
        }
    }
    val mouth = r * (0.28f + 0.14f * joy)
    drawArc(
        Ink, 20f, 140f, false,
        Offset(head.x - mouth, eyeY + r * 0.1f - mouth * 0.6f),
        Size(mouth * 2, mouth * 1.4f),
        style = Stroke(r * 0.09f, cap = StrokeCap.Round),
    )
}

/**
 * Intro hero: on a sunny afternoon a phone on a tripod frames someone on a hill, who holds up the remote.
 * The viewfinder brackets lock onto them; then every few seconds they take a photo and hop for joy.
 */
@Composable
fun DayScene(modifier: Modifier = Modifier) {
    val lap = rememberLap("day")
    val entrance = rememberEntrance()
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = w / 360f
        val t = lap.value
        val e = entrance.value
        val horizon = h * 0.66f
        daySky(u, t, e)

        hill(Hill(Offset(0f, horizon - 10 * u), Offset(w * 0.3f, horizon - 46 * u), Offset(w * 0.62f, horizon + 4 * u), Offset(w, horizon - 14 * u)), Haze)
        hill(Hill(Offset(0f, horizon + 18 * u), Offset(w * 0.3f, horizon - 6 * u), Offset(w * 0.55f, horizon + 30 * u), Offset(w, horizon + 8 * u)), HillMid)
        val near = Hill(Offset(0f, h * 0.86f), Offset(w * 0.35f, h * 0.84f), Offset(w * 0.5f, h * 0.72f), Offset(w, h * 0.76f))
        hill(near, Grass)

        // The subject, holding the remote up towards the camera.
        val tall = 64 * u
        val feet = near.at(0.72f) + Offset(0f, 2 * u)
        val hop = Shot.hop(t) * tall * 0.1f
        val hand = Offset(feet.x - tall * 0.3f, feet.y - tall * 0.92f - Shot.press(t) * 3 * u - hop)
        pop(backOut(span(e, 0.2f, 0.55f)), feet) {
            buddy(feet - Offset(0f, hop), tall, Hiker, wave(t, 3), blinks(t, 2, 0.3f), Shot.joy(t), reach = hand)
        }

        val lock = Ease.transform(span(e, 0.55f, 1f))
        val target = Rect(feet.x - tall * 0.46f, feet.y - tall * 1.12f, feet.x + tall * 0.34f, feet.y + 6 * u)
        brackets(target.inflate(28 * u * (1 - lock) - Shot.squeeze(t) * 4 * u), 10 * u, 3 * u, AmberInk.copy(alpha = lock))

        val cam = tripodCam(Offset(w * 0.22f, h * 0.82f), u, backOut(span(e, 0.35f, 0.7f)), Shot.flash(t)) { scene(it) }

        // The shot is triggered from the remote, so the pulse runs towards the camera.
        val from = hand - Offset(0f, tall * 0.14f)
        val to = Offset(cam.right - 4 * u, cam.top)
        val bend = Offset((cam.right + hand.x) / 2, cam.top - 80 * u)
        link(from, bend, to, u, drift = 0f, alpha = lock * 0.9f)
        pulse(from, bend, to, Shot.pulse(t), u)
        sparkles(target, t, u)
    }
}

/**
 * Home hero: golden hour by a lake. A family poses on the shore while one of them raises the remote; the
 * phone on its tripod frames them and the viewfinder brackets lock on. Every few seconds the remote fires,
 * the camera flashes and the family hops. (The intro's first page has the hillside [DayScene], so Home
 * shows something new.)
 */
@Composable
fun DuskScene(modifier: Modifier = Modifier) {
    val lap = rememberLap("dusk")
    val entrance = rememberEntrance()
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = w / 360f
        val t = lap.value
        val e = entrance.value
        val horizon = h * 0.52f

        drawRect(DuskSky, size = Size(w, horizon))
        // Setting in a valley left of the group, so it shows and its path on the water stays clear of them.
        val sun = Offset(w * 0.42f, horizon - 14 * u)
        drawCircle(Color.White.copy(alpha = 0.35f), 56 * u * (1 + 0.05f * wave(t, 2)), sun)
        drawCircle(DuskSun, 30 * u, sun)
        listOf(Triple(0.24f, 0.2f, 1f), Triple(0.31f, 0.26f, 0.75f)).forEachIndexed { i, (x, y, scale) ->
            bird(Offset(w * x + wave(t, 1, i * 0.2f) * 6 * u, h * y), u * scale, wave(t, 10, i * 0.3f))
        }

        // Mountains across the lake; they hide the bottom of the setting sun.
        fun ridge(color: Color, vararg peaks: Pair<Float, Float>) = drawPath(
            Path().apply {
                moveTo(0f, horizon)
                peaks.forEach { (x, y) -> lineTo(w * x, horizon - y * u) }
                lineTo(w, horizon)
                close()
            },
            color,
        )
        ridge(Ridge, 0f to 30f, 0.14f to 52f, 0.3f to 24f, 0.42f to 4f, 0.56f to 30f, 0.8f to 58f, 1f to 34f)
        ridge(RidgeNear, 0f to 12f, 0.22f to 26f, 0.42f to 2f, 0.66f to 16f, 0.88f to 30f, 1f to 16f)

        drawRect(Lake, Offset(0f, horizon), Size(w, h * 0.76f - horizon))
        // The sun's path on the water, shimmering.
        for (i in 0 until 4) {
            val y = horizon + (7 + i * 9) * u
            val half = (24 - i * 5) * u * (1 + 0.18f * wave(t, 4, i * 0.21f))
            drawLine(Color.White.copy(alpha = 0.8f - i * 0.15f), Offset(sun.x - half, y), Offset(sun.x + half, y), 3 * u, StrokeCap.Round)
        }

        fun shore(top: Float, rise: Float) =
            Hill(Offset(0f, top), Offset(w * 0.35f, top + 6 * u), Offset(w * 0.6f, top - rise), Offset(w, top - rise * 0.6f))
        hill(shore(h * 0.74f, 16 * u), ShoreLight)
        hill(shore(h * 0.77f, 14 * u), Shore)

        // The group, the tallest one raising the remote. Each pops in, breathes and hops in their own time.
        val feetY = h * 0.775f
        fun member(feet: Offset, tall: Float, look: Look, turn: Int, reach: Offset? = null) {
            val hop = Shot.hop(t, turn * 0.025f) * tall * 0.1f
            pop(backOut(span(e, 0.15f + turn * 0.1f, 0.5f + turn * 0.1f)), feet) {
                buddy(feet - Offset(0f, hop), tall, look, wave(t, 3, turn * 0.33f), blinks(t, 2, 0.2f + turn * 0.37f), Shot.joy(t), reach)
            }
        }
        val friend = Offset(w * 0.595f, feetY)
        val holder = Offset(w * 0.68f, feetY + 1 * u)
        val kid = Offset(w * 0.765f, feetY)
        val holderTall = 62 * u
        val hand = Offset(
            holder.x + holderTall * 0.28f,
            holder.y - holderTall * 0.95f - Shot.press(t) * 3 * u - Shot.hop(t, 0.025f) * holderTall * 0.1f,
        )
        member(friend, 54 * u, Friend, turn = 0)
        member(kid, 40 * u, Kid, turn = 2)
        member(holder, holderTall, Holder, turn = 1, reach = hand)

        val lock = Ease.transform(span(e, 0.55f, 1f))
        val group = Rect(friend.x - 18 * u, feetY - 74 * u, kid.x + 16 * u, feetY + 6 * u)
        brackets(group.inflate(26 * u * (1 - lock) - Shot.squeeze(t) * 4 * u), 9 * u, 2.5f * u, AmberInk.copy(alpha = lock))

        val cam = tripodCam(Offset(w * 0.2f, h * 0.84f), u, backOut(span(e, 0.35f, 0.7f)), Shot.flash(t)) { duskThumb(it) }

        // The shot is triggered from the remote, so the pulse runs towards the camera.
        val from = hand - Offset(0f, holderTall * 0.14f)
        val to = Offset(cam.right - 4 * u, cam.top)
        val bend = Offset((cam.right + hand.x) / 2, cam.top - 80 * u)
        link(from, bend, to, u, drift = 0f, alpha = lock * 0.9f)
        pulse(from, bend, to, Shot.pulse(t), u)
        sparkles(group, t, u)
    }
}

/** A gull with its wings at [flap] (-1 down to 1 up). */
private fun DrawScope.bird(c: Offset, u: Float, flap: Float) {
    val tip = (3 + flap * 3) * u
    val wing = Path().apply {
        moveTo(c.x - 7 * u, c.y - tip)
        quadraticTo(c.x - 3 * u, c.y - 4 * u, c.x, c.y)
        quadraticTo(c.x + 3 * u, c.y - 4 * u, c.x + 7 * u, c.y - tip)
    }
    drawPath(wing, Shore, style = Stroke(1.5f * u, cap = StrokeCap.Round))
}

/** The camera phone's screen in [DuskScene]: the same lake, with the group in frame. */
private fun DrawScope.duskThumb(r: Rect) {
    drawRect(DuskSky, r.topLeft, r.size)
    drawCircle(DuskSun, r.height * 0.13f, r.at(0.3f, 0.58f))
    drawRect(RidgeNear, Offset(r.left, r.top + r.height * 0.58f), Size(r.width, r.height * 0.12f))
    drawRect(Lake, Offset(r.left, r.top + r.height * 0.7f), Size(r.width, r.height * 0.12f))
    drawRect(Shore, Offset(r.left, r.top + r.height * 0.82f), Size(r.width, r.height * 0.18f))
    listOf(Triple(0.42f, 0.34f, Friend), Triple(0.61f, 0.26f, Kid), Triple(0.52f, 0.38f, Holder)).forEach { (x, tall, look) ->
        buddy(r.at(x, 0.9f), r.height * tall, look, breath = 0f, blink = false)
    }
}

private fun DrawScope.cloud(c: Offset, u: Float) {
    drawRoundRect(Color.White, Offset(c.x - 36 * u, c.y - 4 * u), Size(72 * u, 16 * u), CornerRadius(8 * u))
    drawCircle(Color.White, 14 * u, Offset(c.x - 8 * u, c.y - 4 * u))
    drawCircle(Color.White, 10 * u, Offset(c.x + 14 * u, c.y - 2 * u))
    drawCircle(Color.White, 8 * u, Offset(c.x - 24 * u, c.y + 1 * u))
}

@Preview(widthDp = 360, heightDp = 520)
@Composable
private fun PairStagePreview() {
    FarsnapTheme { PairStage(PairArt.Pair, Modifier.fillMaxSize()) }
}

@Preview(widthDp = 360, heightDp = 560)
@Composable
private fun DayScenePreview() {
    FarsnapTheme { DayScene(Modifier.fillMaxSize()) }
}

@Preview(widthDp = 360, heightDp = 320)
@Composable
private fun DuskScenePreview() {
    FarsnapTheme { DuskScene(Modifier.size(360.dp, 320.dp)) }
}
