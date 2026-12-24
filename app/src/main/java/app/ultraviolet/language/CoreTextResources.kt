package app.ultraviolet.language

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText

// Every text of core/twitch has a resource of its own here, so a new one without it doesn't compile.

@get:StringRes
internal val CoreText.resource: Int
    get() = when (this) {
        CoreText.HOURS -> R.string.core_hours
        CoreText.MINUTES -> R.string.core_minutes
        CoreText.SECONDS -> R.string.core_seconds
        CoreText.SOMEONE -> R.string.core_someone
        CoreText.TWO_NAMES -> R.string.core_two_names
        CoreText.THREE_NAMES -> R.string.core_three_names
        CoreText.SHARED_CHAT_ENDED -> R.string.core_shared_chat_ended
        CoreText.SHARED_CHAT_WITH -> R.string.core_shared_chat_with
        CoreText.SHARED_CHAT_STARTED -> R.string.core_shared_chat_started
    }

@get:PluralsRes
internal val CoreCount.resource: Int
    get() = when (this) {
        CoreCount.DAYS -> R.plurals.core_days
        CoreCount.MORE_NAMES -> R.plurals.core_more_names
        CoreCount.FOLLOWED -> R.plurals.core_followed
        CoreCount.WERE_BANNED -> R.plurals.core_were_banned
        CoreCount.WERE_TIMED_OUT -> R.plurals.core_were_timed_out
        CoreCount.SHARED_CHAT_JOINED -> R.plurals.core_shared_chat_joined
        CoreCount.SHARED_CHAT_LEFT -> R.plurals.core_shared_chat_left
    }
