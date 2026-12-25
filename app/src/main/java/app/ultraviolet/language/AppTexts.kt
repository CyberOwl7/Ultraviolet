package app.ultraviolet.language

import android.annotation.SuppressLint
import android.content.Context
import android.icu.text.CompactDecimalFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import app.ultraviolet.R
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import app.ultraviolet.twitch.text.CoreTexts
import java.text.NumberFormat
import java.util.Locale

/** String resources for code that has no Context, and for core/twitch, which can't have one ([CoreText]). */
@SuppressLint("StaticFieldLeak") // the application, which lives as long as the process
object AppTexts : CoreTexts.Source {
    @Volatile private var app: Context? = null

    /** With the application itself: its texts follow the chosen language (AppLanguage). */
    fun install(application: Context) {
        app = application
        CoreTexts.source = this
    }

    /** Unit tests have no resources: empty there, or what a test puts here (EnglishTexts). */
    @VisibleForTesting internal var withoutApp: (id: Int, quantity: Int?, args: Array<out Any>) -> String = { _, _, _ -> "" }

    fun get(@StringRes id: Int, vararg args: Any): String = app?.getString(id, *args) ?: withoutApp(id, null, args)

    fun count(@PluralsRes id: Int, quantity: Int, vararg args: Any): String =
        app?.resources?.getQuantityString(id, quantity, *args) ?: withoutApp(id, quantity, args)

    override fun text(text: CoreText, args: Array<out Any>): String = get(text.resource, *args)

    override fun count(text: CoreCount, n: Long, args: Array<out Any>): String =
        count(text.resource, quantity(n), number(n), *args)

    override fun number(n: Long): String = NumberFormat.getIntegerInstance().format(n)

    /** "12,3 тыс.", as the language the texts are in shortens it; null in English (and unit tests), which has the app's own "12.3K". */
    fun compact(n: Int): String? {
        val language = app?.getString(R.string.language_tag) ?: return null
        if (language == "en") return null
        val format = compact?.takeIf { it.first == language } ?: Pair(
            language, CompactDecimalFormat.getInstance(Locale.forLanguageTag(language), CompactDecimalFormat.CompactStyle.SHORT),
        ).also { compact = it }
        // Shared by all threads, and not made for it.
        return synchronized(format) { format.second.format(n) }
    }

    @Volatile private var compact: Pair<String, CompactDecimalFormat>? = null

    /** An Int that takes the same words as [n]: past the largest one, the last six digits still decide. */
    internal fun quantity(n: Long): Int = if (n in 0..Int.MAX_VALUE) n.toInt() else (Math.floorMod(n, 1_000_000L) + 1_000_000L).toInt()
}
