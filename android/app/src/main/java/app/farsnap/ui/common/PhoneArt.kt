package app.farsnap.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.farsnap.ui.theme.FarsnapTheme
import kotlinx.coroutines.delay

/** What the two-phone drawing shows: shooting, pairing by QR, or the private link. */
enum class PairArt { Shoot, Pair, Private }

enum class PhoneRole { Camera, Remote }

// Phones are hardware, so they keep their own colors in both themes.
private val Body = Color(0xFF1C1C1E)
private val Edge = Color.White.copy(alpha = 0.12f)
private val Ui = Color(0xFF0E0E0F)
private val Paper = Color(0xFFF5F5F4)
private val Sky = listOf(Color(0xFF5FA8E0), Color(0xFFA9D4F0), Color(0xFFFDE3C2))
private val Sun = Color(0xFFFFE59A)
private val HillFar = Color(0xFF8DBA86)
private val HillNear = Color(0xFF5E9658)
private val Figure = Color(0xFF2B3530)

/**
 * The camera phone propped up on the left, the remote with its live view on the right. Drawn for the
 * daylight [PairStage], so its colors are fixed. The link's dashes flow from camera to remote; on the
 * pairing page a scan line sweeps the code in the remote's viewfinder.
 */
@Composable
fun PhonePair(art: PairArt, modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "pair")
    // Animated values are read while drawing, so the motion only redraws this canvas.
    val flow = motion.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "flow")
    val scan = motion.animateFloat(0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "scan")
    Canvas(modifier.aspectRatio(300f / 220f)) {
        val u = size.width / 300f
        drawOval(GroundShadow, Offset(40 * u, 196 * u), Size(104 * u, 12 * u))
        drawOval(GroundShadow, Offset(168 * u, 200 * u), Size(92 * u, 10 * u))

        phone(Rect(Offset(44 * u, 22 * u), Size(92 * u, 180 * u)), -6f, u) {
            if (art == PairArt.Pair) qr(it) else scene(it)
        }
        phone(Rect(Offset(172 * u, 40 * u), Size(84 * u, 166 * u)), 4f, u) {
            remoteScreen(it, u, showsQr = art == PairArt.Pair, scan = if (art == PairArt.Pair) scan.value else null)
        }

        val arc = Path().apply {
            moveTo(118 * u, 40 * u)
            quadraticTo(156 * u, 4 * u, 200 * u, 52 * u)
        }
        // A negative phase moves the dashes along the path, away from the camera.
        val dash = PathEffect.dashPathEffect(floatArrayOf(6 * u, 6 * u), -flow.value * 12 * u)
        drawPath(arc, Color.White, style = Stroke(5 * u, cap = StrokeCap.Round, pathEffect = dash))
        drawPath(arc, AmberInk, style = Stroke(2.5f * u, cap = StrokeCap.Round, pathEffect = dash))
        // Midpoint of the arc: the link itself is what stays private.
        if (art == PairArt.Private) lock(Offset(157.5f * u, 25 * u), u, AmberInk, Color.White)
    }
}

/**
 * Full-bleed intro art: the phones stand on a sunny hillside, the same daylight as Home's scene.
 * [foreground] goes on the phones only (e.g. a parallax shift) so the landscape stays put.
 */
@Composable
fun PairStage(art: PairArt, modifier: Modifier = Modifier, foreground: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { hillside() }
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

private fun DrawScope.hillside() {
    val w = size.width
    val h = size.height
    val u = w / 360f
    // Sky, sun and clouds sit where DayScene puts them, so swiping from the first intro page keeps the same sky.
    val horizon = h * 0.66f
    drawRect(Brush.verticalGradient(Sky, 0f, horizon))
    val sun = Offset(w * 0.8f, h * 0.2f)
    drawCircle(Brush.radialGradient(listOf(Sun.copy(alpha = 0.6f), Sun.copy(alpha = 0f)), sun, 110 * u), 110 * u, sun)
    drawCircle(Color(0xFFFFF4CF), 24 * u, sun)
    cloud(Offset(w * 0.84f, h * 0.3f), u)
    cloud(Offset(w * 0.18f, h * 0.5f), u * 0.7f)
    fun hill(top: Float, dip: Float, color: Color) = drawPath(
        Path().apply {
            moveTo(0f, top)
            cubicTo(w * 0.3f, top - dip, w * 0.6f, top + dip, w, top - dip * 0.4f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        },
        color,
    )
    hill(horizon - 6 * u, 22 * u, Haze)
    hill(horizon + 30 * u, -16 * u, HillMid)
    hill(h * 0.8f, 10 * u, Grass)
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

private fun DrawScope.phone(r: Rect, angle: Float, u: Float, screen: DrawScope.(Rect) -> Unit) {
    rotate(angle, Offset(r.center.x, r.bottom)) {
        val corner = CornerRadius(14 * u)
        drawRoundRect(Body, r.topLeft, r.size, corner)
        drawRoundRect(Edge, r.topLeft, r.size, corner, style = Stroke(1 * u))
        val s = r.deflate(4 * u)
        clipPath(Path().apply { addRoundRect(RoundRect(s, CornerRadius(10 * u))) }) { screen(s) }
    }
}

/** The shot: someone standing in front of hills at sunset. */
private fun DrawScope.scene(r: Rect) {
    drawRect(Brush.verticalGradient(Sky, r.top, r.top + r.height * 0.7f), r.topLeft, r.size)
    drawCircle(Sun, r.width * 0.14f, r.at(0.66f, 0.6f))
    val far = Path().apply {
        moveTo(r.left, r.top + r.height * 0.66f)
        quadraticTo(r.at(0.35f, 0.56f).x, r.at(0.35f, 0.56f).y, r.at(0.7f, 0.68f).x, r.at(0.7f, 0.68f).y)
        quadraticTo(r.at(0.85f, 0.72f).x, r.at(0.85f, 0.72f).y, r.right, r.top + r.height * 0.66f)
        lineTo(r.right, r.bottom)
        lineTo(r.left, r.bottom)
        close()
    }
    drawPath(far, HillFar)
    val near = Path().apply {
        moveTo(r.left, r.top + r.height * 0.78f)
        quadraticTo(r.at(0.55f, 0.72f).x, r.at(0.55f, 0.72f).y, r.right, r.top + r.height * 0.8f)
        lineTo(r.right, r.bottom)
        lineTo(r.left, r.bottom)
        close()
    }
    drawPath(near, HillNear)
    val feet = r.at(0.32f, 0.8f)
    val h = r.height * 0.16f
    drawRoundRect(Figure, Offset(feet.x - h * 0.18f, feet.y - h * 0.72f), Size(h * 0.36f, h * 0.72f), CornerRadius(h * 0.18f))
    drawCircle(Figure, h * 0.14f, Offset(feet.x, feet.y - h * 0.88f))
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

/** The remote app: live view in viewfinder brackets, shutter below. */
private fun DrawScope.remoteScreen(r: Rect, u: Float, showsQr: Boolean, scan: Float? = null) {
    drawRect(Ui, r.topLeft, r.size)
    val view = Rect(r.left, r.top + r.height * 0.12f, r.right, r.top + r.height * 0.74f)
    if (showsQr) qr(view) else scene(view)
    // Scanning the code: a soft amber line sweeping down the viewfinder.
    scan?.let { t ->
        val y = view.top + view.height * (0.12f + 0.76f * t)
        drawRect(
            Brush.verticalGradient(listOf(Amber.copy(alpha = 0f), Amber.copy(alpha = 0.45f)), y - 14 * u, y),
            Offset(view.left, y - 14 * u),
            Size(view.width, 14 * u),
        )
        drawLine(AmberInk, Offset(view.left + 4 * u, y), Offset(view.right - 4 * u, y), 1.5f * u, StrokeCap.Round)
    }
    // Dark on the white code, light on the scene.
    brackets(view.deflate(6 * u), 8 * u, 1.5f * u, if (showsQr) Ui else Color.White.copy(alpha = 0.9f))
    val shutter = r.at(0.5f, 0.87f)
    drawCircle(Color.White, 9 * u, shutter, style = Stroke(2 * u))
    drawCircle(Color.White, 6 * u, shutter)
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

private fun DrawScope.lock(c: Offset, u: Float, ink: Color, surface: Color) {
    drawCircle(surface, 11 * u, c)
    drawCircle(ink, 11 * u, c, style = Stroke(1.5f * u))
    drawArc(ink, 180f, 180f, false, Offset(c.x - 3.5f * u, c.y - 6 * u), Size(7 * u, 10 * u), style = Stroke(1.5f * u))
    drawRoundRect(ink, Offset(c.x - 5 * u, c.y - 1 * u), Size(10 * u, 7 * u), CornerRadius(1.5f * u))
}

private val Haze = Color(0xFFA8C9C4)
private val HillMid = Color(0xFF7FB074)
private val Grass = Color(0xFF4F8A4B)
private val Tripod = Color(0xFF2A2F33)
private val Cloud = Color.White.copy(alpha = 0.85f)
private val Jacket = Color(0xFFE0663F)
private val Skin = Color(0xFF6B4A3A)
private val Trousers = Color(0xFF2F3A44)

// The scene has its own light, so the amber is fixed rather than the theme's.
val Amber = Color(0xFFF5A524)
private val AmberInk = Color(0xFFD97F06)
private val GroundShadow = Color.Black.copy(alpha = 0.16f)

/**
 * Home hero: on a sunny afternoon a phone on a tripod frames someone on a hill, who holds the remote.
 * The viewfinder brackets lock onto them once, like focus confirming.
 */
@Composable
fun DayScene(modifier: Modifier = Modifier) {
    val lock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(300)
        lock.animateTo(1f, tween(600, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = w / 360f
        val horizon = h * 0.66f

        drawRect(Brush.verticalGradient(Sky, 0f, horizon))
        val sun = Offset(w * 0.8f, h * 0.2f)
        drawCircle(Brush.radialGradient(listOf(Sun.copy(alpha = 0.6f), Sun.copy(alpha = 0f)), sun, 110 * u), 110 * u, sun)
        drawCircle(Color(0xFFFFF4CF), 24 * u, sun)
        cloud(Offset(w * 0.84f, h * 0.3f), u)
        cloud(Offset(w * 0.18f, h * 0.5f), u * 0.7f)

        val far = Path().apply {
            moveTo(0f, horizon - 10 * u)
            cubicTo(w * 0.25f, horizon - 40 * u, w * 0.45f, horizon - 4 * u, w * 0.6f, horizon - 14 * u)
            cubicTo(w * 0.75f, horizon - 24 * u, w * 0.9f, horizon - 2 * u, w, horizon - 12 * u)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(far, Haze)
        val mid = Path().apply {
            moveTo(0f, horizon + 18 * u)
            cubicTo(w * 0.3f, horizon - 6 * u, w * 0.55f, horizon + 30 * u, w, horizon + 8 * u)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(mid, HillMid)
        val near = Path().apply {
            moveTo(0f, h * 0.86f)
            cubicTo(w * 0.35f, h * 0.84f, w * 0.5f, h * 0.745f, w * 0.68f, h * 0.745f)
            cubicTo(w * 0.82f, h * 0.745f, w * 0.92f, h * 0.8f, w, h * 0.8f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(near, Grass)

        // The subject, holding the remote.
        val feet = Offset(w * 0.68f, h * 0.748f)
        drawRoundRect(Trousers, Offset(feet.x - 5 * u, feet.y - 14 * u), Size(10 * u, 14 * u), CornerRadius(2 * u))
        drawRoundRect(Jacket, Offset(feet.x - 6.5f * u, feet.y - 31 * u), Size(13 * u, 19 * u), CornerRadius(5 * u))
        drawCircle(Skin, 6.5f * u, Offset(feet.x, feet.y - 38 * u))
        val remote = Offset(feet.x + 7 * u, feet.y - 27 * u)
        drawRoundRect(Ui, remote, Size(5 * u, 8 * u), CornerRadius(1 * u))

        val t = lock.value
        val target = Rect(feet.x - 18 * u, feet.y - 54 * u, feet.x + 20 * u, feet.y + 6 * u)
        brackets(target.inflate(28 * u * (1 - t)), 9 * u, 2.5f * u, AmberInk.copy(alpha = t))

        // The camera phone on its tripod, seen from behind: its screen shows the shot.
        val head = Offset(w * 0.22f, h * 0.82f)
        listOf(-0.09f, 0f, 0.08f).forEach { dx ->
            drawLine(Tripod, head, Offset(head.x + w * dx, h + 4 * u), 3 * u, StrokeCap.Round)
        }
        val cam = Rect(Offset(head.x - 40 * u, head.y - 48 * u), Size(80 * u, 42 * u))
        drawLine(Tripod, head, Offset(head.x, cam.bottom), 4 * u)
        phone(cam, -3f, u * 0.7f) { scene(it) }

        val arc = Path().apply {
            moveTo(cam.right - 4 * u, cam.top)
            quadraticTo((cam.right + remote.x) / 2, cam.top - 70 * u, remote.x + 2 * u, remote.y - 4 * u)
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(5 * u, 5 * u))
        drawPath(arc, Color.White.copy(alpha = 0.95f * t), style = Stroke(2 * u, cap = StrokeCap.Round, pathEffect = dash))
    }
}

private val Dusk = listOf(Color(0xFFB9B5E4), Color(0xFFF4C0A8), Color(0xFFFBD48E))
private val DuskSun = Color(0xFFFFEAB2)
private val Ridge = Color(0xFFA295C6)
private val RidgeNear = Color(0xFF8576AE)
private val Lake = listOf(Color(0xFFEDB99F), Color(0xFFA79BC9))
private val Shore = Color(0xFF55704A)
private val ShoreLight = Color(0xFF6E8A58)
private val Teal = Color(0xFF2F7F86)
private val Cream = Color(0xFFF1E4CF)
private val SkinLight = Color(0xFFB07A5C)
private val Bird = Color(0xFF6F6390)

/**
 * Home hero: golden hour by a lake. A family poses on the shore while one of them raises the remote; the
 * phone on its tripod frames them, the viewfinder brackets lock on, and the link flows from remote to camera.
 * (The intro's first page has the hillside [DayScene], so Home shows something new.)
 */
@Composable
fun DuskScene(modifier: Modifier = Modifier) {
    val lock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(300)
        lock.animateTo(1f, tween(600, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
    }
    // Read while drawing, so the flowing link only redraws this canvas.
    val flow = rememberInfiniteTransition(label = "dusk")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "flow")
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = w / 360f
        val horizon = h * 0.52f

        drawRect(Brush.verticalGradient(Dusk, 0f, horizon), size = Size(w, horizon))
        // Setting in a valley left of the group, so it shows and its path on the water stays clear of them.
        val sun = Offset(w * 0.42f, horizon - 14 * u)
        drawCircle(Brush.radialGradient(listOf(DuskSun.copy(alpha = 0.7f), DuskSun.copy(alpha = 0f)), sun, 150 * u), 150 * u, sun)
        drawCircle(DuskSun, 30 * u, sun)
        bird(Offset(w * 0.24f, h * 0.2f), u)
        bird(Offset(w * 0.31f, h * 0.26f), u * 0.75f)
        bird(Offset(w * 0.2f, h * 0.3f), u * 0.6f)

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

        drawRect(Brush.verticalGradient(Lake, horizon, h * 0.76f), Offset(0f, horizon), Size(w, h * 0.76f - horizon))
        // The sun's path on the water.
        for (i in 0 until 5) {
            val y = horizon + (7 + i * 9) * u
            val half = (26 - i * 4) * u
            drawLine(DuskSun.copy(alpha = 0.85f - i * 0.14f), Offset(sun.x - half, y), Offset(sun.x + half, y), 3 * u, StrokeCap.Round)
        }

        fun shore(top: Float, rise: Float, color: Color) = drawPath(
            Path().apply {
                moveTo(0f, top)
                cubicTo(w * 0.35f, top + 6 * u, w * 0.6f, top - rise, w, top - rise * 0.6f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            },
            color,
        )
        shore(h * 0.74f, 16 * u, ShoreLight)
        shore(h * 0.77f, 14 * u, Shore)

        // The group, the tallest one raising the remote.
        val feetY = h * 0.775f
        person(Offset(w * 0.6f, feetY), 44 * u, Teal, Trousers, Skin)
        val holder = Offset(w * 0.68f, feetY + 1 * u)
        person(holder, 50 * u, Jacket, Trousers, SkinLight)
        person(Offset(w * 0.755f, feetY), 32 * u, Cream, Teal, Skin)
        val hand = Offset(holder.x + 16 * u, holder.y - 50 * u)
        drawLine(Jacket, Offset(holder.x + 6 * u, holder.y - 32 * u), hand, 4.5f * u, StrokeCap.Round)
        val remote = Offset(hand.x - 2.5f * u, hand.y - 8 * u)
        drawRoundRect(Ui, remote, Size(5 * u, 8 * u), CornerRadius(1 * u))

        val t = lock.value
        val group = Rect(w * 0.6f - 18 * u, feetY - 62 * u, w * 0.755f + 14 * u, feetY + 6 * u)
        brackets(group.inflate(26 * u * (1 - t)), 9 * u, 2.5f * u, AmberInk.copy(alpha = t))

        // The camera phone on its tripod, seen from behind: its screen shows the group.
        val head = Offset(w * 0.2f, h * 0.84f)
        listOf(-0.09f, 0f, 0.08f).forEach { dx ->
            drawLine(Tripod, head, Offset(head.x + w * dx, h + 4 * u), 3 * u, StrokeCap.Round)
        }
        val cam = Rect(Offset(head.x - 40 * u, head.y - 48 * u), Size(80 * u, 42 * u))
        drawLine(Tripod, head, Offset(head.x, cam.bottom), 4 * u)
        phone(cam, -3f, u * 0.7f) { duskThumb(it) }

        // The shot is triggered from the remote, so the link flows towards the camera.
        val arc = Path().apply {
            moveTo(remote.x + 2 * u, remote.y - 4 * u)
            quadraticTo((cam.right + remote.x) / 2, cam.top - 80 * u, cam.right - 4 * u, cam.top)
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(5 * u, 5 * u), -flow.value * 10 * u)
        drawPath(arc, Color.White.copy(alpha = 0.95f * t), style = Stroke(2 * u, cap = StrokeCap.Round, pathEffect = dash))
    }
}

/** Someone standing at [feet], [tall] from feet to the top of the head. */
private fun DrawScope.person(feet: Offset, tall: Float, jacket: Color, trousers: Color, skin: Color) {
    drawRoundRect(trousers, Offset(feet.x - tall * 0.11f, feet.y - tall * 0.32f), Size(tall * 0.22f, tall * 0.32f), CornerRadius(tall * 0.04f))
    drawRoundRect(jacket, Offset(feet.x - tall * 0.15f, feet.y - tall * 0.71f), Size(tall * 0.3f, tall * 0.44f), CornerRadius(tall * 0.11f))
    drawCircle(skin, tall * 0.15f, Offset(feet.x, feet.y - tall * 0.85f))
}

private fun DrawScope.bird(c: Offset, u: Float) {
    val wing = Path().apply {
        moveTo(c.x - 7 * u, c.y - 3 * u)
        quadraticTo(c.x - 3 * u, c.y - 4 * u, c.x, c.y)
        quadraticTo(c.x + 3 * u, c.y - 4 * u, c.x + 7 * u, c.y - 3 * u)
    }
    drawPath(wing, Bird, style = Stroke(1.5f * u, cap = StrokeCap.Round))
}

/** The camera phone's screen in [DuskScene]: the same lake, with the group in frame. */
private fun DrawScope.duskThumb(r: Rect) {
    drawRect(Brush.verticalGradient(Dusk, r.top, r.top + r.height * 0.6f), r.topLeft, r.size)
    drawCircle(DuskSun, r.height * 0.13f, r.at(0.3f, 0.58f))
    drawRect(RidgeNear, Offset(r.left, r.top + r.height * 0.58f), Size(r.width, r.height * 0.12f))
    drawRect(Lake[0], Offset(r.left, r.top + r.height * 0.7f), Size(r.width, r.height * 0.12f))
    drawRect(Shore, Offset(r.left, r.top + r.height * 0.82f), Size(r.width, r.height * 0.18f))
    listOf(0.42f to Teal, 0.52f to Jacket, 0.61f to Cream).forEach { (x, color) ->
        val p = r.at(x, 0.62f)
        drawRoundRect(color, Offset(p.x - r.width * 0.03f, p.y), Size(r.width * 0.06f, r.height * 0.24f), CornerRadius(r.width * 0.02f))
    }
}

private fun DrawScope.cloud(c: Offset, u: Float) {
    drawRoundRect(Cloud, Offset(c.x - 34 * u, c.y - 6 * u), Size(68 * u, 14 * u), CornerRadius(7 * u))
    drawCircle(Cloud, 13 * u, Offset(c.x - 8 * u, c.y - 6 * u))
    drawCircle(Cloud, 9 * u, Offset(c.x + 12 * u, c.y - 4 * u))
}

@Preview(widthDp = 360, heightDp = 520)
@Composable
private fun PairStagePreview() {
    FarsnapTheme { PairStage(PairArt.Pair, Modifier.fillMaxSize()) }
}
