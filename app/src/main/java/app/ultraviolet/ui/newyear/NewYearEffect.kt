package app.ultraviolet.ui.newyear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.ultraviolet.R
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.rememberIsInPip
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Confetti, fireworks and a greeting for the first seconds of a new year on the phone's clock, over whatever the app
 * shows. Only drawn: it takes no touches, and it leaves out every video picture ([Pictures]). Not in picture-in-picture,
 * where the picture is all there is. Until midnight it is one waiting timer, and only while the app is on screen.
 * [clock] is the phone's; tests bring their own.
 */
@Composable
fun NewYearEffect(clock: () -> ZonedDateTime = ZonedDateTime::now) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var year by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            clockSet(context).collectLatest {
                while (true) {
                    val now = clock()
                    val elapsed = NewYear.elapsed(now)
                    year = if (elapsed == null) null else now.year
                    delay(if (elapsed == null) NewYear.untilNext(now) else NewYear.LASTS_MS - elapsed)
                }
            }
        }
    }
    val inPip = rememberIsInPip()
    year?.takeUnless { inPip }?.let { NewYearShow(it, clock) }
}

/** Once at first, then whenever the phone's time or time zone is set: a wait for midnight has to start over. */
private fun clockSet(context: Context): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
    }
    val filter = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}.conflate()

@Composable
private fun NewYearShow(year: Int, clock: () -> ZonedDateTime) {
    val context = LocalContext.current
    val still = remember { Motion.animationsOff(context) } // then only the greeting, without anything flying about
    val pieces = remember(year) { Pieces(Random(year)) }
    var seconds by remember { mutableFloatStateOf((NewYear.elapsed(clock()) ?: 0L) / 1000f) }
    LaunchedEffect(year) {
        val from = seconds
        val first = withFrameNanos { it }
        while (true) withFrameNanos { seconds = from + (it - first) / 1e9f }
    }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = TextStyle(color = GOLD, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    val greeting = stringResource(R.string.happy_new_year, year.toString())
    val long = remember(greeting) { measurer.measure(greeting, style, maxLines = 1) }
    val short = remember(year) { measurer.measure(year.toString(), style, maxLines = 1) }
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val t = seconds
            val pictures = Pictures.bounds()
            val all = fade(t, NewYear.LASTS_MS / 1000f)
            if (all <= 0f) return@drawBehind
            if (!still) {
                around(pictures) {
                    confetti(pieces.confetti, t, all)
                    fireworks(pieces.fireworks, t, all)
                }
            }
            greeting(long, short, freeSpace(size, pictures), all)
        },
    )
}

/** 0 to 1 at the start, back to 0 over the last seconds. */
private fun fade(t: Float, end: Float) = minOf(t / 0.4f, (end - t) / 2f).coerceIn(0f, 1f)

/** Draws everywhere but on the [pictures]. */
private fun DrawScope.around(pictures: List<Rect>, draw: DrawScope.() -> Unit) {
    val first = pictures.firstOrNull() ?: return draw()
    clipRect(first.left, first.top, first.right, first.bottom, ClipOp.Difference) { around(pictures.drop(1), draw) }
}

/** The largest strip above, below or beside all the [pictures] together. */
internal fun freeSpace(size: Size, pictures: List<Rect>): Rect {
    val screen = Rect(Offset.Zero, size)
    if (pictures.isEmpty()) return screen
    val left = pictures.minOf { it.left }
    val top = pictures.minOf { it.top }
    val right = pictures.maxOf { it.right }
    val bottom = pictures.maxOf { it.bottom }
    return listOf(
        screen.copy(bottom = top), screen.copy(top = bottom), screen.copy(right = left), screen.copy(left = right),
    ).maxBy { it.width.coerceAtLeast(0f) * it.height.coerceAtLeast(0f) }
}

/** The greeting on a dark pill in the [free] space, only the year where that is narrow, nothing where neither fits. */
private fun DrawScope.greeting(long: TextLayoutResult, short: TextLayoutResult, free: Rect, alpha: Float) {
    val padX = 10.dp.toPx()
    val padY = 6.dp.toPx()
    val text = listOf(long, short).firstOrNull {
        it.size.width + 2 * padX <= free.width && it.size.height + 2 * padY <= free.height
    } ?: return
    val pill = Size(text.size.width + 2 * padX, text.size.height + 2 * padY)
    val at = Offset(free.left + (free.width - pill.width) / 2f, free.top + (free.height - pill.height) * 0.3f)
    drawRoundRect(Color.Black, at, pill, CornerRadius(pill.height / 2f), alpha = 0.7f * alpha)
    drawText(text, topLeft = at + Offset(padX, padY), alpha = alpha)
}

private val GOLD = Color(0xFFFFD54F)
private val COLORS = listOf(GOLD, Color(0xFFB388FF), Color(0xFFFF80AB), Color(0xFF80D8FF), Color(0xFFB9F6CA))

/** Everything that flies, set once; where it is follows from the time alone. Places are parts of the screen (0 to 1). */
private class Pieces(random: Random) {
    val confetti = List(100) {
        Confetti(
            x = random.nextFloat(), delay = random.nextFloat() * 6f, fall = 3.5f + random.nextFloat() * 2.5f,
            sway = random.nextFloat() * 2f * PI.toFloat(), spin = (random.nextFloat() - 0.5f) * 500f,
            width = 4f + random.nextFloat() * 4f, color = COLORS.random(random),
        )
    }
    val fireworks = List(9) { i ->
        Firework(
            // Some near the sides, which are free beside a video in full screen.
            x = when (i % 3) { 0 -> 0.05f; 1 -> 0.95f; else -> 0.3f + random.nextFloat() * 0.4f },
            y = 0.15f + random.nextFloat() * 0.6f, at = 0.3f + i, color = COLORS.random(random),
        )
    }
}

private class Confetti(
    val x: Float, val delay: Float, val fall: Float, val sway: Float, val spin: Float, val width: Float, val color: Color,
)

private class Firework(val x: Float, val y: Float, val at: Float, val color: Color)

private fun DrawScope.confetti(pieces: List<Confetti>, t: Float, alpha: Float) {
    for (c in pieces) {
        val age = t - c.delay
        if (age < 0f || age > c.fall) continue
        val piece = Size(c.width.dp.toPx(), c.width.dp.toPx() * 0.6f)
        val center = Offset(
            c.x * size.width + sin(age * 2f + c.sway) * 12.dp.toPx(),
            age / c.fall * (size.height + 20.dp.toPx()) - 10.dp.toPx(),
        )
        rotate(c.spin * age, center) {
            drawRect(c.color, center - Offset(piece.width / 2f, piece.height / 2f), piece, alpha = 0.8f * alpha)
        }
    }
}

private const val SPARKS = 18
private const val BURST_SECONDS = 1.6f

private fun DrawScope.fireworks(bursts: List<Firework>, t: Float, alpha: Float) {
    for (f in bursts) {
        val p = (t - f.at) / BURST_SECONDS
        if (p !in 0f..1f) continue
        val out = 1f - (1f - p) * (1f - p) * (1f - p) // fast at first, then slowing down
        val center = Offset(f.x * size.width, f.y * size.height + p * p * 24.dp.toPx())
        for (i in 0 until SPARKS) {
            val angle = 2f * PI.toFloat() * i / SPARKS
            val reach = 70.dp.toPx() * out * if (i % 2 == 0) 1f else 0.65f
            drawCircle(f.color, 2.5f.dp.toPx(), center + Offset(cos(angle), sin(angle)) * reach, alpha = (1f - p) * alpha)
        }
    }
}
