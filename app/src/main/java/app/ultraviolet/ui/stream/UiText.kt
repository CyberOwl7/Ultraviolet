package app.ultraviolet.ui.stream

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.obs.ObsNotConnectedException
import app.ultraviolet.twitch.obs.ObsRequestException
import java.io.IOException

/**
 * Text a ViewModel wants shown, resolved in the UI: ViewModels keep string resource IDs instead of a Context so
 * every user-visible string stays in strings_stream.xml.
 */
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Raw(val text: String) : UiText

    @Composable
    fun resolve(): String = when (this) {
        is Res -> stringResource(id, *args.toTypedArray())
        is Raw -> text
    }

    /** The same outside composition (snackbars are shown from a coroutine). */
    fun resolve(context: Context): String = when (this) {
        is Res -> context.getString(id, *args.toTypedArray())
        is Raw -> text
    }
}

fun uiText(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())

/**
 * A readable reason for a failed Twitch or OBS call. 401 after the token refresh means a missing permission (the
 * scopes come from login); 403 is explained by the caller where it has a specific cause (rewards of another app).
 */
fun Throwable.toUiText(): UiText = when (this) {
    is TwitchApiException -> when (status) {
        401 -> uiText(R.string.stream_error_unauthorized)
        429 -> uiText(R.string.stream_error_rate_limited, ModError.twitchMessage(this))
        else -> uiText(R.string.stream_error_twitch, ModError.twitchMessage(this))
    }
    is ObsRequestException -> uiText(R.string.obs_error_request, comment ?: code.toString())
    is ObsNotConnectedException -> uiText(R.string.obs_error_not_connected, message ?: "")
    is IOException -> uiText(R.string.stream_error_network, message ?: toString())
    else -> UiText.Raw(message ?: toString())
}
