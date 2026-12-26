package app.ultraviolet.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.R
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.AdFreeBenefits
import app.ultraviolet.playback.HelixViewer
import app.ultraviolet.playback.SubscriptionLookups
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The optional twitch.tv *website* login (its "auth-token" cookie), used only to request streams the way Twitch's
 * own player does, so Turbo and channel subscriptions make them ad-free. It is a full-access token for the account,
 * so it is stored encrypted (TokenCipher) and only ever sent to Twitch (gql.twitch.tv, hermes.twitch.tv for live events,
 * and id.twitch.tv to check it).
 */
@Singleton
class WebLoginStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: TokenCipher,
    private val auth: DeviceCodeAuth,
    @AppScope scope: CoroutineScope,
    http: OkHttpClient,
    helix: dagger.Lazy<HelixClient>,
    session: dagger.Lazy<SessionStore>,
) {
    /**
     * Whether this login is subscribed to a channel / has Turbo (cached per channel), for StreamSource's ad-free
     * decision: Twitch's official API when the app's login may ask it (same account, `user:read:subscriptions`),
     * else / for Turbo as Twitch's website asks it. Emptied whenever the login changes.
     */
    val benefits = AdFreeBenefits(
        ViewerBenefitsGql(http, webToken = { token }),
        official = SubscriptionLookups(
            helix = { helix.get() },
            viewer = {
                (session.get().state.value as? SessionState.LoggedIn)?.let {
                    HelixViewer(it.account.userId, it.account.login, SubscriptionLookups.granted(it.missingScopes))
                }
            },
            webLogin = { _login.value },
        ),
    )

    private val store = guardedDataStore(context, "web_session")
    private val tokenKey = stringPreferencesKey("token")
    private val loginKey = stringPreferencesKey("login")
    private val loaded = CompletableDeferred<Unit>()

    /** The token, for the playback resolver (read on its threads). */
    @Volatile
    var token: String? = null
        private set

    /** [token] -> its account's user ID, once Twitch said so. */
    @Volatile
    private var owner: Pair<String, String>? = null

    private val _login = MutableStateFlow<String?>(null)
    /** The twitch.tv account the token belongs to, or null when there is none. */
    val login: StateFlow<String?> = _login.asStateFlow()

    init {
        scope.launch {
            try {
                val prefs = store.data.first()
                token = prefs[tokenKey]?.let(cipher::decrypt)
                _login.value = if (token != null) prefs[loginKey] else null
            } finally {
                // Also when the store can't be read: that means no web login, not streams waiting for it forever.
                loaded.complete(Unit)
            }
        }
        // The app's own login changing (other account, logout, new permissions) also outdates the cached answers.
        scope.launch {
            benefits.followAccount(
                // Not while the stored login is still being read: "loading, then logged in" at every start is no change.
                session.get().state.filter { it != SessionState.Loading }.map { s ->
                    (s as? SessionState.LoggedIn)?.let { it.account.userId to SubscriptionLookups.granted(it.missingScopes) }
                },
            )
        }
    }

    suspend fun awaitLoaded() = loaded.await()

    /** The user ID of the token's account, which may be another one than the app's login. Null: none, or Twitch couldn't be asked. */
    suspend fun userId(): String? {
        val asked = token ?: return null
        owner?.takeIf { it.first == asked }?.let { return it.second }
        val id = catching { auth.validate(asked) }.getOrNull()?.userId ?: return null
        owner = asked to id
        return id
    }

    /**
     * Checks [rawToken] with Twitch and keeps it. Returns the account name, or an error message. With
     * [expectedUserId] (the app login's account, when the token comes with it), a token of another account is not kept.
     */
    suspend fun save(rawToken: String, expectedUserId: String? = null): Result<String> {
        val value = rawToken.trim().removePrefix("OAuth ").removePrefix("auth-token=").trim().trim('"')
        if (value.length < 20 || value.any { it.isWhitespace() }) return Result.failure(IllegalArgumentException(context.getString(R.string.web_token_not_one)))
        val owner = try {
            auth.validate(value)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException(context.getString(R.string.web_token_not_checked, e.message.orEmpty())))
        } ?: return Result.failure(IllegalArgumentException(context.getString(R.string.web_token_refused)))
        if (expectedUserId != null && owner.userId != expectedUserId) {
            return Result.failure(IllegalStateException(context.getString(R.string.web_token_other_account)))
        }
        store.edit {
            it[tokenKey] = cipher.encrypt(value)
            it[loginKey] = owner.login
        }
        token = value
        this.owner = value to owner.userId
        benefits.clear()
        WebLoginHealth.report(false)
        _login.value = owner.login
        return Result.success(owner.login)
    }

    suspend fun clear() {
        store.edit { it.clear() }
        token = null
        owner = null
        benefits.clear()
        WebLoginHealth.report(false)
        _login.value = null
    }
}
