package app.ultraviolet.debug

/**
 * Takes secrets and personal data out of debug text before it is kept or shared: OAuth/Bearer tokens, token-like
 * query or JSON values (access/refresh tokens, playback signatures, device codes, passwords), Twitch-style 30
 * character tokens, query strings of URLs (playlist URLs carry signed tokens), e-mail and IP addresses, and the
 * piece of a server's answer that a JSON parse error quotes in its message.
 */
object Redactor {
    private const val HIDDEN = "‹hidden›"
    /** One group of an IPv6 address. */
    private const val HEX = "[0-9a-f]{1,4}"

    private val rules: List<Pair<Regex, String>> = listOf(
        // A JSON parse error quotes the piece of the answer it tripped over (names, chat text): the rest of that line.
        Regex("JSON input: .*") to "JSON input: $HIDDEN",
        Regex("(?i)\\b(oauth|bearer)\\s+[A-Za-z0-9._~+/=-]{6,}") to "$1 $HIDDEN",
        Regex("(?i)\"(access_token|refresh_token|token|value|signature|sig|device_code|password|auth-token|client_secret)\"\\s*:\\s*\"[^\"]*\"") to "\"$1\":\"$HIDDEN\"",
        Regex("(?i)\\b(access_token|refresh_token|token|sig|signature|device_code|device-code|password|auth-token|client_secret)=([^&\\s;\"']+)") to "$1=$HIDDEN",
        // URLs: keep scheme, host and path; the query often carries tokens.
        Regex("(https?://[^\\s?#\"']+)\\?[^\\s\"']*") to "$1?$HIDDEN",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "‹e-mail›",
        Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b") to "‹ip›",
        // IPv6, written out or shortened with "::" (a failed connection's message names the phone's own address).
        Regex("(?i)(?<![\\w:.])(?:(?:$HEX:){7}$HEX|$HEX(?::$HEX)*::(?:$HEX(?::$HEX)*)?|::$HEX(?::$HEX)*)(?:%\\w+)?(?![\\w:])") to "‹ip›",
        // GitHub tokens (Settings › Updates): classic (ghp_, gho_, …) and fine-grained (github_pat_).
        Regex("\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})") to HIDDEN,
        // JSON Web Tokens and Twitch's integrity tokens (v4.public.…): header.payload, base64url.
        Regex("\\b(?:eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}(?:\\.[A-Za-z0-9_-]*)?|v4\\.public\\.[A-Za-z0-9_-]{16,})") to HIDDEN,
        // Twitch access tokens: 30 lowercase letters/digits with at least one digit and one letter.
        Regex("\\b(?=[a-z0-9]*\\d)(?=[a-z0-9]*[a-z])[a-z0-9]{30}\\b") to HIDDEN,
    )

    fun redact(text: String): String = rules.fold(text) { acc, (regex, replacement) -> regex.replace(acc, replacement) }
}
