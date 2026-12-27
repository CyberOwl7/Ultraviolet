package app.ultraviolet.language

import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import app.ultraviolet.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/**
 * Settings › Appearance › Language: the app in another language than the phone.
 *
 * Android 13 and later keep this per app and do all of it; their own settings show the same choice (the languages come
 * from res/xml/locales_config.xml for both). Below that the app does it: the choice is kept here, and every context that
 * reads texts is wrapped ([wrap] for the application and services, [overrides] for the activity).
 */
object AppLanguage {
    /** Below Android 13 only: the chosen language's tag ("pt-BR"); null follows the phone. */
    @Volatile private var chosen: String? = null

    private val _changes = MutableStateFlow(0)
    /** Goes up when the app's language may have changed: for texts handed to Android (notification buttons, shortcuts). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val androidKeepsIt = Build.VERSION.SDK_INT >= 33

    /** In the application's attachBaseContext, before anything reads a text. */
    fun load(base: Context) {
        val kept = prefs(base).getString(TAG, null) ?: return
        if (androidKeepsIt) return // handOver
        chosen = kept
        setFormats()
    }

    /** The phone was updated to Android 13 or later since the language was chosen: Android gets the choice. */
    fun handOver(context: Context) {
        if (Build.VERSION.SDK_INT < 33) return
        val kept = prefs(context).getString(TAG, null) ?: return
        val manager = context.getSystemService(LocaleManager::class.java)
        if (manager.applicationLocales.isEmpty) manager.applicationLocales = LocaleList.forLanguageTags(kept)
        prefs(context).edit { clear() }
    }

    /** The language chosen for the app, one of [available]; null: the phone's. */
    fun current(context: Context): String? {
        val tag = if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag()
        } else {
            chosen
        }
        return tag?.let { match(it, available(context)) }
    }

    /** Changes the language. True when the caller has to recreate the activity to show it; Android 13 does so itself. */
    fun choose(context: Context, tag: String?): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
            return false
        }
        prefs(context).edit { if (tag == null) remove(TAG) else putString(TAG, tag) }
        chosen = tag
        setFormats()
        changed()
        return true
    }

    /** The languages the app has, as tags, by their own names ([nameOf]). */
    fun available(context: Context): List<String> = buildList {
        context.resources.getXml(R.xml.locales_config).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "locale") xml.getAttributeValue(ANDROID, "name")?.let(::add)
            }
        }
    }.sortedBy { nameOf(it).lowercase() }

    /** A language in itself: "Deutsch", "Português (Brasil)". */
    fun nameOf(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
    }

    /** Which of [tags] is meant by [tag], which may name a country too ("de-DE" for "de"). */
    internal fun match(tag: String, tags: List<String>): String? {
        val language = tag.substringBefore('-')
        return tags.firstOrNull { tag == it || tag.startsWith("$it-") }
            // Chinese is there in two scripts; without one in the tag, the country tells which.
            ?: (if (language == "zh") chineseOf(tag) else null)?.takeIf { it in tags }
            ?: tags.firstOrNull { it.substringBefore('-') == language }
    }

    private fun chineseOf(tag: String) = if (Locale.forLanguageTag(tag).country in TRADITIONAL_CHINESE) "zh-Hant" else "zh-Hans"

    /** For the application and the services, in attachBaseContext: their texts follow the choice from then on. */
    fun wrap(base: Context): Context = if (androidKeepsIt) base else TranslatedContext(base)

    /** What the activity overrides in its configuration (it is recreated when the choice changes); null: nothing. */
    fun overrides(): Configuration? = chosen?.let(::configurationOf)

    /** The texts are in another language from now on. */
    fun changed() = _changes.update { it + 1 }

    /** Also in the application's onConfigurationChanged: Android puts the phone's language back there. */
    fun setFormats() {
        if (androidKeepsIt) return
        val phone = Resources.getSystem().configuration.locales
        val tag = chosen
        // Dates and numbers follow Locale.getDefault().
        LocaleList.setDefault(if (tag == null) phone else LocaleList.forLanguageTags(tag + "," + phone.toLanguageTags()))
    }

    private fun configurationOf(tag: String) = Configuration().apply {
        fontScale = 0f // not overridden
        setLocale(Locale.forLanguageTag(tag))
    }

    private class TranslatedContext(base: Context) : ContextWrapper(base) {
        @Volatile private var made: Pair<String, Resources>? = null

        override fun getResources(): Resources {
            val tag = chosen ?: return super.getResources()
            made?.let { (forTag, resources) -> if (forTag == tag) return resources }
            // Android keeps these up to date with the rest of the phone's configuration (dark mode, screen size).
            return baseContext.createConfigurationContext(configurationOf(tag)).resources.also { made = tag to it }
        }

        override fun getAssets(): AssetManager = resources.assets
    }

    private fun prefs(context: Context) = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    private const val TAG = "tag"
    private val TRADITIONAL_CHINESE = setOf("TW", "HK", "MO")
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
}
