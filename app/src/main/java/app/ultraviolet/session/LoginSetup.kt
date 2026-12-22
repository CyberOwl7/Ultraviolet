package app.ultraviolet.session

/**
 * What is left to set up right after a login, so that no feature asks for another one later: the twitch.tv web login
 * ([webLogin]: missing after an approval in the browser) and the Android TV login ([tvLogin]: redeems, claims,
 * follows and cheers without Twitch's integrity check). Pure, for tests.
 */
data class LoginSetup(val webLogin: Boolean, val tvLogin: Boolean) {
    val needed: Boolean get() = webLogin || tvLogin

    companion object {
        /**
         * For the account [login] that just logged in. [webAccount]: the account of the web login on the phone (null
         * without one), [webExpired]: Twitch called it expired, [hasTv]: there is a TV login for this account.
         */
        fun of(login: String, webAccount: String?, webExpired: Boolean, hasTv: Boolean): LoginSetup {
            // Another account's web login was put there on purpose (Settings): left alone, and Twitch's page, which
            // opens with it, couldn't approve this account's TV login.
            if (webAccount != null && !webExpired && !webAccount.equals(login, ignoreCase = true)) return LoginSetup(false, false)
            return LoginSetup(webLogin = webAccount == null || webExpired, tvLogin = !hasTv)
        }
    }
}
