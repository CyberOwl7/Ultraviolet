package app.ultraviolet.ui.channel

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import app.ultraviolet.chat.DeletedStyle
import app.ultraviolet.chat.MeStyle

/** Annotation tag on each badge in a chat line's text ("setId/version"), for tapping a badge. */
const val BADGE_TAG = "badge"

/** Annotation tag on the text of a deleted message drawn blurred (see [appendDeleted]). */
const val DELETED_BODY_TAG = "deleted-body"

/** How [buildChatText] draws badges and deleted messages (from Settings › Chat). */
@Immutable
data class ChatTextLook(
    val badgeScale: Float = 1f,
    val showBadge: (setId: String) -> Boolean = { true },
    val deleted: DeletedStyle = DeletedStyle.Greyed,
    /** The user tapped the deleted message to see it: drawn normally after a "deleted" note. */
    val revealed: Boolean = false,
    /** For [DeletedStyle.Hidden]: what stands in for the text. */
    val deletedPlaceholder: String = "message deleted",
    /** After a greyed-out message, and before a revealed one. */
    val deletedNote: String = "(deleted)",
    /** Real blur is available (Android 12+); below that, [DeletedStyle.Blurred] masks the letters. */
    val canBlur: Boolean = false,
    /** The chatter's 7TV badge and name paint (NamePaints.kt), if any. */
    val stv: StvLook? = null,
    /** How the text of a /me message looks. */
    val meStyle: MeStyle = MeStyle.Italic,
    /** The chatter's pronouns ("He/Him"), drawn small before the name; null: none known or turned off. */
    val pronouns: String? = null,
)

/** The style of a /me message's text: italic and/or in the chatter's [nameColor]. */
fun MeStyle.span(nameColor: Color) = SpanStyle(
    fontStyle = if (this != MeStyle.Colored) FontStyle.Italic else null,
    color = if (this != MeStyle.Italic) nameColor else Color.Unspecified,
)

/**
 * Writes a deleted message's text as [look] says. Returns true when that was all (the caller stops), false when the
 * message should follow as usual (revealed by a tap).
 */
fun AnnotatedString.Builder.appendDeleted(text: String, look: ChatTextLook, muted: Color): Boolean {
    if (look.revealed) {
        withStyle(SpanStyle(color = muted, fontStyle = FontStyle.Italic)) { append(look.deletedNote + " ") }
        return false
    }
    when (look.deleted) {
        DeletedStyle.Greyed -> {
            withStyle(SpanStyle(color = muted, fontStyle = FontStyle.Italic)) { append(text) }
            withStyle(SpanStyle(color = muted)) { append("  " + look.deletedNote) }
        }
        DeletedStyle.StrikeThrough -> withStyle(SpanStyle(color = muted, textDecoration = TextDecoration.LineThrough)) { append(text) }
        DeletedStyle.Blurred -> if (look.canBlur) {
            pushStringAnnotation(DELETED_BODY_TAG, "")
            withStyle(SpanStyle(color = muted)) { append(text) }
            pop()
        } else {
            withStyle(SpanStyle(color = muted)) { append(mask(text)) }
        }
        DeletedStyle.Hidden -> withStyle(SpanStyle(color = muted, fontStyle = FontStyle.Italic)) { append(look.deletedPlaceholder) }
    }
    return true
}

/** Letters hidden behind block characters, spaces kept (the blur stand-in before Android 12). */
fun mask(text: String): String = buildString(text.length) {
    text.forEach { append(if (it.isWhitespace()) it else '▒') }
}

/**
 * For drawing a blurred deleted message: the line once with the deleted text invisible (sharp), once with
 * everything else invisible (to be drawn blurred on top). Null when [text] has no blurred part.
 */
fun splitForBlur(text: AnnotatedString): Pair<AnnotatedString, AnnotatedString>? {
    val range = text.getStringAnnotations(DELETED_BODY_TAG, 0, text.length).firstOrNull() ?: return null
    val invisible = SpanStyle(color = Color.Transparent)
    val sharp = AnnotatedString.Builder(text).apply { addStyle(invisible, range.start, range.end) }.toAnnotatedString()
    val blurred = AnnotatedString.Builder(text).apply {
        if (range.start > 0) addStyle(invisible, 0, range.start)
        if (range.end < text.length) addStyle(invisible, range.end, text.length)
    }.toAnnotatedString()
    return sharp to blurred
}
