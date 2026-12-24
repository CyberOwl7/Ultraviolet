package app.ultraviolet.language

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import app.ultraviolet.twitch.text.CoreTexts
import java.text.NumberFormat

/** String resources for code that has no Context, and for core/twitch, which can't have one ([CoreText]). */
@SuppressLint("StaticFieldLeak") // the application, which lives as long as the process
object AppTexts : CoreTexts.Source {
    @Volatile private var app: Context? = null

    /** With the application itself: its texts follow the chosen language (AppLanguage). */
    fun install(application: Context) {
        app = application
        CoreTexts.source = this
    }

    /** Empty in unit tests, which have no resources. */
    fun get(@StringRes id: Int, vararg args: Any): String = app?.getString(id, *args).orEmpty()

    fun count(@PluralsRes id: Int, quantity: Int, vararg args: Any): String = app?.resources?.getQuantityString(id, quantity, *args).orEmpty()

    override fun text(text: CoreText, args: Array<out Any>): String = get(text.resource, *args)

    override fun count(text: CoreCount, n: Long, args: Array<out Any>): String =
        count(text.resource, quantity(n), NumberFormat.getIntegerInstance().format(n), *args)

    /** An Int that takes the same words as [n]: past the largest one, the last six digits still decide. */
    internal fun quantity(n: Long): Int = if (n in 0..Int.MAX_VALUE) n.toInt() else (Math.floorMod(n, 1_000_000L) + 1_000_000L).toInt()
}
