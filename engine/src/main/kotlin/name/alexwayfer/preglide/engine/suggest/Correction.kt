package name.alexwayfer.preglide.engine.suggest

import name.alexwayfer.preglide.engine.predict.NextTokens
import kotlin.math.exp

/**
 * How likely, per billion words, a word that neither the dictionary nor the user knows is taken to be as typed:
 * about as likely as the dictionary's rarest words. A word the user may have meant must beat it to take its place.
 */
const val UNKNOWN_WORD_SCORE = 50.0

/**
 * How many times likelier than the word as typed a word must be to take its place. A wrong correction costs the
 * user more than a typo left in place, so the keyboard corrects only when it is fairly sure.
 */
const val CORRECTION_MARGIN = 5.0

/**
 * The fewest letters a word needs for autocorrect to change it: a shorter one is a slip away from too many others,
 * and slang is full of them, as "ща" is a slip away from "за".
 */
private const val FEWEST_CORRECTED_LETTERS = 3

private val RUSSIAN_NOUN_ENDINGS = listOf("ами", "ах", "ам", "ом", "ов", "а", "у", "е", "ы", "и")
private const val RUSSIAN_STEM_FINALS = "бвгджзклмнпрстфхцчшщ"
private const val I_AFTER = "гкхжчшщ"

/**
 * The word autocorrect puts in place of the word being typed at the end of [textBefore] as the user ends it, or
 * null to leave it as typed: the likeliest of [words], what the strip suggests for it, read as the whole word from
 * [touches], when it is [CORRECTION_MARGIN] times likelier than the word as typed. [next] is what the prediction
 * model gives for the text before the word, if anything; without it, a word's frequency tells how likely it is.
 */
fun correction(
    textBefore: CharSequence,
    words: List<String>,
    model: LanguageModel,
    next: NextTokens?,
    touches: Touches,
): String? {
    val typed = currentWord(textBefore)
    if (!isCorrectable(typed, model)) return null
    return secondCapitalSuggestion(typed, model) ?: likelyCorrection(textBefore, words, model, next, touches)
}

private fun likelyCorrection(
    textBefore: CharSequence,
    words: List<String>,
    model: LanguageModel,
    next: NextTokens?,
    touches: Touches,
): String? {
    val typed = currentWord(textBefore)
    val typing = Typing(typed, touches)
    val scorer = WordScorer(model, next, wordContext(textBefore, RANKED_CONTEXT))
    val asTyped = maxOf(scorer.score(typed), UNKNOWN_WORD_SCORE)
    val nounStem = russianNounStem(typed, model)
    val candidate = words.asSequence()
        .filterNot { foldsTheSame(it, typed) }
        .filterNot { nounStem != null && startsWithFolded(it, nounStem) }
        .mapNotNull { word -> typing.wholeCostOf(word)?.let { word to scorer.score(word) * exp(-it.toDouble()) } }
        .maxByOrNull { it.second }
        ?.takeIf { it.second >= CORRECTION_MARGIN * asTyped }
        ?.first
    return candidate ?: accidentalHyphenCorrection(typed, words, model, nounStem)
}

/**
 * An unknown word with an accidental hyphen (e.g. "анти-депрессанты") may have a valid solid spelling
 * ("антидепрессанты") whose dictionary frequency alone falls below the general margin.
 */
private fun accidentalHyphenCorrection(
    typed: String,
    words: List<String>,
    model: LanguageModel,
    nounStem: String?,
): String? {
    val known = model.dictionary.frequency(typed) > 0L || model.personal.learned(typed) != null
    if ('-' !in typed || typed.endsWith('-') || known) return null
    val target = foldedKey(typed.replace("-", ""))
    return words.asSequence()
        .filterNot { nounStem != null && startsWithFolded(it, nounStem) }
        .firstOrNull { foldedKey(it) == target }
}

/** A known consonant-final base in a plausible Russian noun form, such as "коммит" in "коммиту". */
private fun russianNounStem(typed: String, model: LanguageModel): String? {
    val folded = foldedKey(typed)
    return RUSSIAN_NOUN_ENDINGS.asSequence()
        .filter { folded.endsWith(it) }
        .mapNotNull { russianNounStemBefore(folded, it) }
        .firstOrNull { model.dictionary.knows(it) || model.personal.learned(it) != null }
}

private fun russianNounStemBefore(word: String, ending: String): String? {
    val stem = word.dropLast(ending.length)
    val last = stem.lastOrNull() ?: return null
    val validEnding = when (ending) {
        "и" -> last in I_AFTER
        "ы" -> last !in I_AFTER
        else -> true
    }
    return stem.takeIf { validEnding && last in RUSSIAN_STEM_FINALS && it.all { char -> char in 'а'..'я' } }
}

/**
 * Whether autocorrect may change [typed]: a word of [FEWEST_CORRECTED_LETTERS] at least, not one in caps, as an
 * abbreviation is, nor one the user kept as typed before, which they meant so, nor one with a digit, as "mp3", which
 * no word of the dictionary is a slip of.
 */
private fun isCorrectable(typed: String, model: LanguageModel): Boolean {
    val letters = typed.filter { it.isLetter() }
    val inCaps = letters.all { it.isUpperCase() }
    val kept = (model.personal.learned(typed)?.kept ?: 0) > 0
    return letters.length >= FEWEST_CORRECTED_LETTERS && !inCaps && !kept && typed.none(Char::isDigit)
}

/**
 * How likely a word is to come next after [context], the words before it, per billion words, as the suggestions
 * score it: by the prediction [next] mixed with the user's next words, or by the dictionary's frequency without
 * it, and by the user's uses of the word.
 */
private class WordScorer(private val model: LanguageModel, next: NextTokens?, context: List<String>) {
    private val mix = next?.let { NextMix(model, it, context) }

    fun score(word: String): Double {
        // Typed at a sentence start or with е for ё, a word is still the dictionary's.
        val spelling = model.dictionary.spellingOf(word) ?: word
        val frequency = model.dictionary.frequency(spelling)
        val likely = mix?.let { it.probability(spelling, frequency) * PER_BILLION } ?: frequency.toDouble()
        return withUses(likely, frequency, model.personal.learned(word)?.count ?: 0)
    }
}
