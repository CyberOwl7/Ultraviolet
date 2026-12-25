package app.ultraviolet.check

import app.ultraviolet.R
import app.ultraviolet.twitch.check.Trouble
import app.ultraviolet.ui.stream.UiText
import app.ultraviolet.ui.stream.uiText

/** How one [CheckItem] did: [detail] for the user, [words] as Twitch put it, [fix] what the user can do about it. */
data class CheckResult(val state: State, val detail: UiText? = null, val words: String? = null, val fix: Fix? = null, val kind: Trouble.Kind? = null) {
    enum class State {
        Waiting, Running, Works, Partly, Fails, Skipped;

        val done: Boolean get() = this != Waiting && this != Running
        val problem: Boolean get() = this == Partly || this == Fails
    }

    enum class Fix { LogIn, WebLogin }

    companion object {
        val Waiting = CheckResult(State.Waiting)
        val Running = CheckResult(State.Running)
        val TimedOut = CheckResult(State.Fails, uiText(R.string.check_trouble_timeout))

        fun works(detail: UiText? = null) = CheckResult(State.Works, detail)
        fun partly(detail: UiText, words: String? = null, fix: Fix? = null, kind: Trouble.Kind? = null) = CheckResult(State.Partly, detail, words, fix, kind)
        fun fails(detail: UiText, words: String? = null, fix: Fix? = null) = CheckResult(State.Fails, detail, words, fix)
        fun skipped(why: Int) = CheckResult(State.Skipped, uiText(why))

        fun fails(trouble: Trouble) = CheckResult(State.Fails, uiText(text(trouble.kind)), trouble.words, kind = trouble.kind)

        private fun text(kind: Trouble.Kind): Int = when (kind) {
            Trouble.Kind.LoginRejected -> R.string.check_trouble_login
            Trouble.Kind.Integrity -> R.string.check_trouble_integrity
            Trouble.Kind.Changed -> R.string.check_trouble_changed
            Trouble.Kind.NotAllowed -> R.string.check_trouble_not_allowed
            Trouble.Kind.TooMany -> R.string.check_trouble_too_many
            Trouble.Kind.TwitchDown -> R.string.check_trouble_down
            Trouble.Kind.Unreachable -> R.string.check_trouble_unreachable
            Trouble.Kind.Unknown -> R.string.check_trouble_unknown
        }
    }
}

/** Something [TwitchRequests] asked for didn't work. */
class CheckFailure(val trouble: Trouble) : Exception(trouble.words)
