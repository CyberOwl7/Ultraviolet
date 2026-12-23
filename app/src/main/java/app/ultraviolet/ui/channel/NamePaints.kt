package app.ultraviolet.ui.channel

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.RadialGradient
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import app.ultraviolet.chat.BadgeKinds
import app.ultraviolet.emotes.ChatCosmetics
import app.ultraviolet.twitch.emotes.PaintFunction
import app.ultraviolet.twitch.emotes.PaintGradient
import app.ultraviolet.twitch.emotes.StvBadge
import app.ultraviolet.twitch.emotes.StvPaint
import coil3.compose.AsyncImage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import app.ultraviolet.ui.theme.isDark

/** A 7TV paint for a name: the brush and its first drop shadow. */
@Immutable
data class NamePaint(val brush: NamePaintBrush, val shadow: Shadow?)

/** What [buildChatText] draws from 7TV for one chatter (see ChatCosmetics). */
@Immutable
data class StvLook(val badge: StvBadge? = null, val paint: NamePaint? = null)

/**
 * A 7TV paint as a Compose brush over the name. Compose sizes a span's brush to the whole paragraph, but 7TV paints
 * (CSS `background-clip: text`) span only the name; so the brush draws in the name's own box, which
 * [placeNamePaints] reads from the text layout ([box]; until then, and where no layout reports it, the whole text).
 * Image paints show the picture stretched over the name once it's loaded ([image]), the name colour until then.
 *
 * Equal by paint and colour, so rebuilding a line's text doesn't re-lay it out (the laid-out brush keeps its box).
 */
class NamePaintBrush(
    val paint: StvPaint,
    private val fallback: Color,
    private val image: State<Bitmap?>? = null,
    /** On a light theme: a gradient's pale parts are darkened until the name can be read. */
    private val onLight: Boolean = false,
) : ShaderBrush() {
    /** The name's box in the paragraph, from the layout; null = unknown (the whole paragraph is used). */
    var box by mutableStateOf<Rect?>(null)

    override fun createShader(size: Size): Shader {
        // Reads snapshot state: Compose's span shader is a derived state, so it's made again when these change.
        val b = box ?: Rect(Offset.Zero, size)
        val w = b.width.coerceAtLeast(1f)
        val h = b.height.coerceAtLeast(1f)
        if (paint.function == PaintFunction.Url) {
            val bitmap = image?.value ?: return solid(fallback)
            // CSS: background-size 100% 100% over the name.
            return BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(w / bitmap.width, h / bitmap.height)
                    postTranslate(b.left, b.top)
                })
            }
        }
        return when (val g = PaintGradient.of(paint, w, h)) {
            is PaintGradient.Linear -> LinearGradient(
                b.left + g.x0, b.top + g.y0, b.left + g.x1, b.top + g.y1,
                colors(g.colors), g.positions.toFloatArray(),
                if (g.repeat) android.graphics.Shader.TileMode.REPEAT else android.graphics.Shader.TileMode.CLAMP,
            )
            is PaintGradient.Radial -> RadialGradient(
                b.left + g.cx, b.top + g.cy, g.radius.coerceAtLeast(1f), colors(g.colors), g.positions.toFloatArray(),
                android.graphics.Shader.TileMode.CLAMP,
            ).apply {
                if (g.scaleY != 1f) setLocalMatrix(Matrix().apply { setScale(1f, g.scaleY, b.left + g.cx, b.top + g.cy) })
            }
            null -> solid(fallback)
        }
    }

    private fun colors(of: List<Int>): IntArray =
        if (!onLight) of.toIntArray() else IntArray(of.size) { Color(of[it]).noLighterThan(LIGHT_PAINT_LUMINANCE).toArgb() }

    private fun solid(color: Color): Shader {
        val c = color.toArgb()
        return LinearGradient(0f, 0f, 1f, 0f, c, c, android.graphics.Shader.TileMode.CLAMP)
    }

    override fun equals(other: Any?) = other is NamePaintBrush && other.paint.id == paint.id && other.fallback == fallback && other.onLight == onLight
    override fun hashCode() = paint.id.hashCode() * 31 + fallback.hashCode()
}

/** The lightest a gradient may be on a light theme: paler than a plain name's color may be, so a paint stays itself. */
private const val LIGHT_PAINT_LUMINANCE = 0.3f

/** Tells each [NamePaintBrush] in a laid-out text where its name is (the first line of it, if it wraps). */
fun placeNamePaints(layout: TextLayoutResult) {
    val text = layout.layoutInput.text
    for (range in text.spanStyles) {
        val brush = range.item.brush as? NamePaintBrush ?: continue
        if (range.start >= range.end || range.end > text.length) continue
        val start = layout.getBoundingBox(range.start)
        val line = layout.getLineForOffset(range.start)
        val endBox = layout.getBoundingBox(range.end - 1)
        val right = if (layout.getLineForOffset(range.end - 1) == line) endBox.right else layout.getLineRight(line)
        val box = Rect(start.left, layout.getLineTop(line), right.coerceAtLeast(start.left + 1f), layout.getLineBottom(line))
        if (brush.box != box) brush.box = box
    }
}

/**
 * [userId]'s 7TV badge and paint as Settings › Chat allows them ("7TV" badge group, "7TV name paints"), or null.
 * [density] turns 7TV's CSS pixels into screen pixels for the shadow; [dark] is the theme's.
 */
fun stvLook(cosmetics: ChatCosmetics, userId: String, nameColor: Color, density: Float, dark: Boolean, showBadge: (String) -> Boolean): StvLook? {
    val c = cosmetics.of(userId) ?: return null
    val badge = c.badge?.takeIf { showBadge(BadgeKinds.SEVEN_TV_SET) }
    val paint = c.paint?.takeIf { cosmetics.paints }?.let { p ->
        val image = p.imageUrl?.takeIf { p.function == PaintFunction.Url }?.let(cosmetics::paintImage)
        // 7TV's extension can draw only the first shadow ("reduced" setting); one is all a text span takes.
        val shadow = p.shadows.firstOrNull()?.let { s ->
            Shadow(Color(s.color), Offset(s.x * density, s.y * density), s.radius * density)
        }
        NamePaint(NamePaintBrush(p, nameColor, image, onLight = !dark), shadow)
    }
    return if (badge == null && paint == null) null else StvLook(badge, paint)
}

/** The name's style: bold in [nameColor], or with the 7TV [paint] (and its shadow) instead of the colour. */
fun nameStyle(nameColor: Color, paint: NamePaint?): SpanStyle =
    if (paint == null) {
        SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)
    } else {
        SpanStyle(brush = paint.brush, fontWeight = FontWeight.Bold, shadow = paint.shadow)
    }

/**
 * A 7TV badge after the Twitch badges, as big as they are; tapping it opens the badge sheet like theirs
 * ([BADGE_TAG] "7tv/<badge id>", hidden with the "7TV" badge group or that sheet's "hide").
 */
fun AnnotatedString.Builder.appendStvBadge(badge: StvBadge, size: TextUnit, inline: MutableMap<String, InlineTextContent>) {
    val url = badge.url(3) ?: return
    val key = "stv:${badge.id}"
    pushStringAnnotation(BADGE_TAG, "${BadgeKinds.SEVEN_TV_SET}/${badge.id}")
    appendInlineContent(key, "[7tv]")
    pop()
    append(' ')
    inline.getOrPut(key) {
        InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.Center)) {
            AsyncImage(url, badge.tooltip, Modifier.fillMaxSize())
        }
    }
}

/**
 * A name on its own (the user card's header) with the user's 7TV paint and badge, if they have one and the
 * settings allow it; plain [Text] otherwise. The paint spans exactly this text here, so no layout step is needed.
 */
@Composable
fun StvName(userId: String, name: String, style: TextStyle, modifier: Modifier = Modifier) {
    val cosmetics = rememberChatCosmetics()
    val color = LocalContentColor.current
    val look = stvLook(cosmetics, userId, color, LocalDensity.current.density, MaterialTheme.colorScheme.isDark) { cosmetics.badges }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val paint = look?.paint
        Text(name, style = if (paint == null) style else style.merge(TextStyle(brush = paint.brush, shadow = paint.shadow)))
        look?.badge?.let { b ->
            AsyncImage(b.url(3), b.tooltip, Modifier.padding(start = 6.dp).size(with(LocalDensity.current) { style.fontSize.toDp() }))
        }
    }
}

/** The app's [ChatCosmetics], for composables that draw names. */
@Composable
fun rememberChatCosmetics(): ChatCosmetics {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, CosmeticsEntryPoint::class.java).cosmetics() }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CosmeticsEntryPoint {
    fun cosmetics(): ChatCosmetics
}
