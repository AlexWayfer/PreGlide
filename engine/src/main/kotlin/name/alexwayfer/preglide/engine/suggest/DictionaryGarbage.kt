package name.alexwayfer.preglide.engine.suggest

import java.util.Locale

private val RUSSIAN_SIGNS = setOf('ь', 'Ь', 'ъ', 'Ъ')
private val KEPT_TRIPLE_LETTER_WORDS = setOf("ооо", "ссср", "зппп", "иппп", "ссс", "гггг")
private val VALID_TRIPLE_E_PARTS = listOf("шеее", "ееед")
private const val MIN_STUTTER_LENGTH = 3
private const val STRETCHED_RUN = 3

/** Confirmed corpus corruption, shared by dictionary builds and old models whose token ids must stay intact. */
fun isDictionaryGarbage(word: String): Boolean {
    val lower = word.lowercase(Locale.ROOT)
    return word.firstOrNull() in RUSSIAN_SIGNS ||
        lower in RejectedWords.spellings ||
        isSingleLetterStutter(lower) ||
        isStretchedCyrillicWord(lower)
}

/** Subtitle hesitations and stutters such as "э-э", "в-вы" or "н-нет". */
private fun isSingleLetterStutter(lower: String): Boolean =
    lower.length >= MIN_STUTTER_LENGTH && lower[1] == '-' && isCyrillicLetter(lower[0]) && lower[0] == lower[2]

/** Drawn-out interjections and spellings such as "нееет" or "ммм", keeping real abbreviations and "-еее" words. */
private fun isStretchedCyrillicWord(lower: String): Boolean =
    lower !in KEPT_TRIPLE_LETTER_WORDS &&
        VALID_TRIPLE_E_PARTS.none(lower::contains) &&
        hasRepeatedCyrillicRun(lower)

private fun hasRepeatedCyrillicRun(lower: String): Boolean {
    var run = 0
    var previous = '\u0000'
    for (char in lower) {
        run = if (char == previous && isCyrillicLetter(char)) run + 1 else 1
        previous = char
        if (run >= STRETCHED_RUN) return true
    }
    return false
}

private fun isCyrillicLetter(char: Char): Boolean = char in 'а'..'я' || char == 'ё'

private object RejectedWords {
    val spellings: Set<String> = loadSpellings("/dictionary-garbage.tsv") +
        loadSpellings("/dictionary-corruptions.tsv")

    private fun loadSpellings(resource: String): Set<String> =
        checkNotNull(javaClass.getResourceAsStream(resource)).bufferedReader().useLines { lines ->
            lines.filter(String::isNotBlank).map { it.substringBefore('\t').lowercase(Locale.ROOT) }.toSet()
        }
}
