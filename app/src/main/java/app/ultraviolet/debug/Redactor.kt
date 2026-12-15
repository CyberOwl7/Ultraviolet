package app.ultraviolet.debug

/**
 * Takes secrets and personal data out of debug text before it is kept or shared: OAuth/Bearer tokens, token-like
 * query or JSON values (access/refresh tokens, playback signatures, device codes, passwords), Twitch-style 30
 * character tokens, query strings of URLs (playlist URLs carry signed tokens), e-mail and IP addresses.
 */
object Redactor {
    private const val HIDDEN = "‹hidden›"

    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\b(oauth|bearer)\\s+[A-Za-z0-9._~+/=-]{6,}") to "$1 $HIDDEN",
        Regex("(?i)\"(access_token|refresh_token|token|value|signature|sig|device_code|password|auth-token|client_secret)\"\\s*:\\s*\"[^\"]*\"") to "\"$1\":\"$HIDDEN\"",
        Regex("(?i)\\b(access_token|refresh_token|token|sig|signature|device_code|device-code|password|auth-token|client_secret)=([^&\\s;\"']+)") to "$1=$HIDDEN",
        // URLs: keep scheme, host and path; the query often carries tokens.
        Regex("(https?://[^\\s?#\"']+)\\?[^\\s\"']*") to "$1?$HIDDEN",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "‹e-mail›",
        Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b") to "‹ip›",
        // Twitch access tokens: 30 lowercase letters/digits with at least one digit and one letter.
        Regex("\\b(?=[a-z0-9]*\\d)(?=[a-z0-9]*[a-z])[a-z0-9]{30}\\b") to HIDDEN,
    )

    fun redact(text: String): String = rules.fold(text) { acc, (regex, replacement) -> regex.replace(acc, replacement) }
}
