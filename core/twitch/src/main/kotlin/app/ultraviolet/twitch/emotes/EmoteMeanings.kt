package app.ultraviolet.twitch.emotes

/**
 * What common emotes are used for, so typing what you want to say finds them: "laugh" gives KEKW and OMEGALUL, whose names
 * don't have those letters. Only names well known across Twitch; an emote fits when its name, or a word in it, starts
 * with one of [Meaning.names].
 */
object EmoteMeanings {
    private class Meaning(words: String, names: String) {
        val words = words.split(' ')
        val names = names.split(' ')
    }

    private val all = listOf(
        Meaning("laugh laughing lol lmao lmfao rofl haha hahaha funny hilarious", "kek lul omegalul lol lmao icant laugh pepelaugh xdd haha giggle elegiggle"),
        Meaning("sad cry crying tears upset", "sad cry crying biblethump pepehands feelsbad despair sob"),
        Meaning("happy yay joy glad", "happy feelsgood yay yippie yippee"),
        Meaning("hype excited exciting amazing", "pog hype letsgo pagman kreygasp wow"),
        Meaning("surprised shocked omg gasp", "omg gasp shock surprised kreygasp wow pog"),
        Meaning("dance dancing party music vibing", "dance jam vibe party disco rave catjam ratjam pepeds pepejam"),
        Meaning("love heart cute aww adorable", "love heart luv kiss hug cute aww <3"),
        Meaning("hug cuddle", "hug cuddle love"),
        Meaning("hello hey wave greetings", "hello hey heyguys wave vohiyo arrive"),
        Meaning("bye goodbye cya", "bye wave leave cya"),
        Meaning("sleep sleepy tired night goodnight bed", "sleep bedge gn goodnight tired yawn residentsleeper"),
        Meaning("bored boring", "residentsleeper bored yawn sleep"),
        Meaning("scared nervous afraid worried anxious stressed fear", "monka scared nervous panic sweat fear"),
        Meaning("angry mad rage furious", "mad angry rage swiftrage babyrage reee"),
        Meaning("think thinking hmm wondering", "think hmm hmmm monkahmm"),
        Meaning("confused huh wtf", "huh wut wtf confused what"),
        Meaning("cringe awkward yikes weird", "cringe yikes weird"),
        Meaning("gross disgusting eww", "dansgame eww gross disgust"),
        Meaning("sarcasm sarcastic joking kidding troll trolling", "kappa troll jebaited clueless surely tomfoolery"),
        Meaning("cope coping hoping", "cope copium copege hopium prayge"),
        Meaning("pray praying", "pray prayge hopium"),
        Meaning("clap applause bravo congrats congratulations", "clap ezclap applause congrats"),
        Meaning("easy", "ez ezclap"),
        Meaning("cool based", "cool based chad gigachad coolcat"),
        Meaning("dumb stupid idiot", "pepega dumb brainlet clueless failfish"),
        Meaning("smart genius", "5head smart brain nerd nerdge galaxybrain"),
        Meaning("fail facepalm oof", "fail failfish facepalm notlikethis oof"),
        Meaning("dead died skull", "skull dead rip"),
        Meaning("drama popcorn", "popcorn corn"),
        Meaning("hungry eating food", "eat food hungry nom popcorn"),
        Meaning("lurk lurking", "lurk"),
        Meaning("writing notes", "noted notes nerd"),
        Meaning("money rich", "money cash rich stonks"),
    )

    /** The names of emotes that mean [word] (any case); with [partial], also while it is still being typed ("lau"). */
    fun namesFor(word: String, partial: Boolean): List<String> {
        if (word.length < MIN_LETTERS) return emptyList()
        return all.filter { m -> m.words.any { if (partial) it.startsWith(word, ignoreCase = true) else it.equals(word, ignoreCase = true) } }
            .flatMap { it.names }
            .distinct()
    }

    /** Whether the emote [name], or a word in it, starts with one of [names]. */
    fun fits(name: String, names: List<String>): Boolean =
        names.isNotEmpty() && name.indices.any { i -> EmoteMatch.isWordStart(name, i) && names.any { name.startsWith(it, i, ignoreCase = true) } }

    private const val MIN_LETTERS = 3
}
