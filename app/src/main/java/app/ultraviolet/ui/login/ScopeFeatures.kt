package app.ultraviolet.ui.login

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.twitch.auth.Scopes

/** What a permission added in a later version is for, so the re-login banner can say why it asks. */
object ScopeFeatures {
    @StringRes
    fun of(scope: String): Int? = when (scope) {
        Scopes.SUBSCRIPTIONS -> R.string.relogin_feature_subscriptions
        else -> null
    }
}

/** The start screen's "log in again" banner: the general note plus one line per new feature the login unlocks. */
@Composable
fun reloginBannerText(missingScopes: List<String>): String {
    val base = stringResource(R.string.nav_relogin_banner)
    val features = missingScopes.mapNotNull(ScopeFeatures::of).distinct().map { stringResource(it) }
    return if (features.isEmpty()) base else (listOf(base) + features).joinToString("\n")
}
