package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.helix.Suspicion

/** A moderator chat command typed into the message box, e.g. `/timeout spammer 10m caps`. */
sealed interface ChatCommand {
    data class Ban(val login: String, val reason: String?) : ChatCommand
    data class Timeout(val login: String, val seconds: Int, val reason: String?) : ChatCommand
    /** Also ends a timeout (/untimeout). */
    data class Unban(val login: String) : ChatCommand
    data class Warn(val login: String, val reason: String) : ChatCommand
    /** Marks a user as suspicious; [suspicion] null takes the mark off. */
    data class Suspect(val login: String, val suspicion: Suspicion?) : ChatCommand
    /** [seconds] null turns slow mode off. */
    data class Slow(val seconds: Int?) : ChatCommand
    /** [minutes] null turns followers-only off; 0 means any follower. */
    data class Followers(val minutes: Int?) : ChatCommand
    data class Subscribers(val on: Boolean) : ChatCommand
    data class EmoteOnly(val on: Boolean) : ChatCommand
    data class UniqueChat(val on: Boolean) : ChatCommand
    data class Shield(val on: Boolean) : ChatCommand
    data object Clear : ChatCommand
    /** [color]: primary, blue, green, orange or purple. */
    data class Announce(val message: String, val color: String) : ChatCommand
    /** Own channel only: raid [login] (Twitch counts down 90 s), or cancel the countdown. */
    data class Raid(val login: String) : ChatCommand
    data object Unraid : ChatCommand
    /** Own channel only: make [login] a VIP / moderator, or take it back ([add] false). */
    data class Vip(val login: String, val add: Boolean) : ChatCommand
    data class Mod(val login: String, val add: Boolean) : ChatCommand
}

/** The outcome of [ChatCommands.parse]. */
sealed interface CommandParse {
    data class Ok(val command: ChatCommand) : CommandParse
    /** A known command with missing or invalid arguments; [usage] shows how it's written. */
    data class Usage(val name: String, val usage: String) : CommandParse
    data class Unknown(val name: String) : CommandParse
}

/**
 * Parses Twitch's moderator chat commands, with the same defaults as twitch.tv: a timeout without a duration is
 * 10 minutes, `/slow` alone is 30 seconds, `/followers` alone allows any follower. Durations are written like
 * Twitch's: `600`, `30s`, `10m`, `1h`, `1d`, `2w`, `1mo`, or combined (`1h30m`).
 */
object ChatCommands {
    const val DEFAULT_TIMEOUT_SECONDS = 600
    const val MAX_TIMEOUT_SECONDS = 1_209_600
    const val DEFAULT_SLOW_SECONDS = 30
    const val MAX_FOLLOW_MINUTES = 129_600

    /** The commands [parse] knows, for help texts. */
    val usages: Map<String, String> = linkedMapOf(
        "ban" to "/ban <user> [reason]",
        "unban" to "/unban <user>",
        "timeout" to "/timeout <user> [duration] [reason]",
        "untimeout" to "/untimeout <user>",
        "warn" to "/warn <user> <reason>",
        "monitor" to "/monitor <user>",
        "unmonitor" to "/unmonitor <user>",
        "restrict" to "/restrict <user>",
        "unrestrict" to "/unrestrict <user>",
        "slow" to "/slow [seconds]",
        "slowoff" to "/slowoff",
        "followers" to "/followers [duration]",
        "followersoff" to "/followersoff",
        "subscribers" to "/subscribers",
        "subscribersoff" to "/subscribersoff",
        "emoteonly" to "/emoteonly",
        "emoteonlyoff" to "/emoteonlyoff",
        "uniquechat" to "/uniquechat",
        "uniquechatoff" to "/uniquechatoff",
        "shield" to "/shield",
        "shieldoff" to "/shieldoff",
        "clear" to "/clear",
        "announce" to "/announce <message>",
        "raid" to "/raid <channel>",
        "unraid" to "/unraid",
        "vip" to "/vip <user>",
        "unvip" to "/unvip <user>",
        "mod" to "/mod <user>",
        "unmod" to "/unmod <user>",
    )

    private val ANNOUNCE_COLORS = setOf("blue", "green", "orange", "purple")

    /** True for text that should be treated as a command (a single leading slash; `//` sends a literal slash). */
    fun isCommand(text: String): Boolean {
        val t = text.trimStart()
        return t.startsWith("/") && !t.startsWith("//") && t.length > 1
    }

    fun parse(input: String): CommandParse {
        val text = input.trim().removePrefix("/")
        val name = text.substringBefore(' ').lowercase()
        val rest = text.substringAfter(' ', "").trim()
        val args = rest.split(Regex("\\s+")).filter { it.isNotEmpty() }
        fun usage() = CommandParse.Usage(name, usages[name] ?: "/$name <message>")
        fun ok(c: ChatCommand) = CommandParse.Ok(c)
        fun user(i: Int) = args.getOrNull(i)?.removePrefix("@")?.lowercase()?.takeIf { LOGIN.matches(it) }
        fun after(n: Int) = args.drop(n).joinToString(" ").takeIf { it.isNotBlank() }

        return when (name) {
            "ban" -> user(0)?.let { ok(ChatCommand.Ban(it, after(1))) } ?: usage()
            "unban", "untimeout" -> user(0)?.let { ok(ChatCommand.Unban(it)) } ?: usage()
            "timeout" -> {
                val login = user(0) ?: return usage()
                val given = args.getOrNull(1)?.let { parseDuration(it, defaultUnitSeconds = 1) }
                val seconds = given ?: DEFAULT_TIMEOUT_SECONDS
                if (seconds !in 1..MAX_TIMEOUT_SECONDS) return usage()
                ok(ChatCommand.Timeout(login, seconds, after(if (given != null) 2 else 1)))
            }
            "warn" -> {
                val login = user(0) ?: return usage()
                val reason = after(1) ?: return usage()
                ok(ChatCommand.Warn(login, reason))
            }
            "monitor" -> user(0)?.let { ok(ChatCommand.Suspect(it, Suspicion.Monitored)) } ?: usage()
            "restrict" -> user(0)?.let { ok(ChatCommand.Suspect(it, Suspicion.Restricted)) } ?: usage()
            "unmonitor", "unrestrict" -> user(0)?.let { ok(ChatCommand.Suspect(it, null)) } ?: usage()
            "slow" -> {
                val seconds = args.getOrNull(0)?.let { parseDuration(it, 1) ?: return usage() } ?: DEFAULT_SLOW_SECONDS
                if (seconds !in 3..120) usage() else ok(ChatCommand.Slow(seconds))
            }
            "slowoff" -> ok(ChatCommand.Slow(null))
            "followers" -> {
                val seconds = args.getOrNull(0)?.let { parseDuration(it, 60) ?: return usage() } ?: 0
                val minutes = seconds / 60
                if (minutes !in 0..MAX_FOLLOW_MINUTES) usage() else ok(ChatCommand.Followers(minutes))
            }
            "followersoff" -> ok(ChatCommand.Followers(null))
            "subscribers", "subs" -> ok(ChatCommand.Subscribers(true))
            "subscribersoff", "subsoff" -> ok(ChatCommand.Subscribers(false))
            "emoteonly" -> ok(ChatCommand.EmoteOnly(true))
            "emoteonlyoff" -> ok(ChatCommand.EmoteOnly(false))
            "uniquechat", "r9kbeta" -> ok(ChatCommand.UniqueChat(true))
            "uniquechatoff", "r9kbetaoff" -> ok(ChatCommand.UniqueChat(false))
            "shield" -> ok(ChatCommand.Shield(true))
            "shieldoff" -> ok(ChatCommand.Shield(false))
            "clear" -> ok(ChatCommand.Clear)
            "announce" -> if (rest.isBlank()) usage() else ok(ChatCommand.Announce(rest, "primary"))
            "raid" -> user(0)?.let { ok(ChatCommand.Raid(it)) } ?: usage()
            "unraid" -> ok(ChatCommand.Unraid)
            "vip", "unvip" -> user(0)?.let { ok(ChatCommand.Vip(it, add = name == "vip")) } ?: usage()
            "mod", "unmod" -> user(0)?.let { ok(ChatCommand.Mod(it, add = name == "mod")) } ?: usage()
            else -> {
                val color = name.removePrefix("announce")
                if (name.startsWith("announce") && color in ANNOUNCE_COLORS) {
                    if (rest.isBlank()) usage() else ok(ChatCommand.Announce(rest, color))
                } else {
                    CommandParse.Unknown(name)
                }
            }
        }
    }

    /**
     * Seconds in a Twitch-style duration, or null if it isn't one. A bare number is in [defaultUnitSeconds]
     * (seconds for timeouts, minutes for followers-only, as on twitch.tv).
     */
    fun parseDuration(text: String, defaultUnitSeconds: Int): Int? {
        val t = text.lowercase()
        t.toLongOrNull()?.let { n -> return if (n in 0..Int.MAX_VALUE) (n * defaultUnitSeconds).takeIf { it <= Int.MAX_VALUE }?.toInt() else null }
        if (!DURATION.matches(t)) return null
        var total = 0L
        for (m in PART.findAll(t)) {
            val n = m.groupValues[1].toLongOrNull()?.takeIf { it <= Int.MAX_VALUE } ?: return null
            total += n * when (m.groupValues[2]) {
                "s", "sec", "secs", "second", "seconds" -> 1
                "m", "min", "mins", "minute", "minutes" -> 60
                "h", "hr", "hrs", "hour", "hours" -> 3600
                "d", "day", "days" -> 86_400
                "w", "week", "weeks" -> 604_800
                "mo", "month", "months" -> 2_592_000
                else -> return null
            }
            if (total > Int.MAX_VALUE) return null
        }
        return total.toInt()
    }

    private val PART = Regex("(\\d+)([a-z]+)")
    private val DURATION = Regex("(\\d+[a-z]+)+")
    private val LOGIN = Regex("[a-z0-9_]{1,25}")
}
