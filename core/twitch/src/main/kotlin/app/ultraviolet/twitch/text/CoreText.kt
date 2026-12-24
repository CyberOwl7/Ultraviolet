package app.ultraviolet.twitch.text

import java.util.Locale

/**
 * The sentences this module writes for the user (mostly lines in chat). It has no Android resources, so each is listed
 * here in English, which is also what the tests see; the app shows the string resource of the same name in the user's
 * language (language/CoreTextResources.kt, strings_core.xml).
 *
 * Whole sentences, with the names and numbers as arguments: other languages order and bend the words differently, so
 * none may be glued together from pieces. Use [CoreCount] where a number changes the words.
 */
enum class CoreText(val english: String) {
    // Lengths of time, put together by durationText.
    HOURS("%1\$s h"),
    MINUTES("%1\$s min"),
    SECONDS("%1\$s s"),

    // Who a line is about, when several did the same (chat.NoticeStacks).
    SOMEONE("Someone"),
    TWO_NAMES("%1\$s and %2\$s"),
    THREE_NAMES("%1\$s, %2\$s and %3\$s"),

    SHARED_CHAT_ENDED("Shared Chat ended"),
    SHARED_CHAT_WITH("Shared Chat: %1\$s"),
    SHARED_CHAT_STARTED("Shared Chat: several channels"),
    ;

    operator fun invoke(vararg args: Any): String = CoreTexts.source.text(this, args)
}

/** [CoreText]s with a number in them: `%1$s` is that number, written the language's way. */
enum class CoreCount(val one: String, val other: String) {
    DAYS("%1\$s day", "%1\$s days"),
    MORE_NAMES("%2\$s, %3\$s and %1\$s more", "%2\$s, %3\$s and %1\$s more"),

    // By how many people it was; %2$s are their names.
    FOLLOWED("%2\$s followed", "%2\$s followed"),
    WERE_BANNED("%2\$s was banned", "%2\$s were banned"),
    WERE_TIMED_OUT("%2\$s was timed out for %3\$s", "%2\$s were timed out for %3\$s"),
    SHARED_CHAT_JOINED("%2\$s joined the Shared Chat", "%2\$s joined the Shared Chat"),
    SHARED_CHAT_LEFT("%2\$s left the Shared Chat", "%2\$s left the Shared Chat"),
    ;

    operator fun invoke(n: Long, vararg args: Any): String = CoreTexts.source.count(this, n, args)
    operator fun invoke(n: Int, vararg args: Any): String = invoke(n.toLong(), *args)
}

object CoreTexts {
    interface Source {
        fun text(text: CoreText, args: Array<out Any>): String
        /** [n] is the text's first argument, before [args]. */
        fun count(text: CoreCount, n: Long, args: Array<out Any>): String
    }

    /** Where the texts come from; the app sets its own at start. */
    @Volatile var source: Source = English

    object English : Source {
        override fun text(text: CoreText, args: Array<out Any>): String = String.format(Locale.ROOT, text.english, *args)

        override fun count(text: CoreCount, n: Long, args: Array<out Any>): String =
            String.format(Locale.ROOT, if (n == 1L) text.one else text.other, "%,d".format(Locale.ROOT, n), *args)
    }
}
