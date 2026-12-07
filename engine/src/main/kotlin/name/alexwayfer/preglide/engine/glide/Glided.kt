package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.predict.NextTokens
import name.alexwayfer.preglide.engine.suggest.ContextParts
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.Learned
import name.alexwayfer.preglide.engine.suggest.Meant
import name.alexwayfer.preglide.engine.suggest.NextMix
import name.alexwayfer.preglide.engine.suggest.PER_BILLION
import name.alexwayfer.preglide.engine.suggest.isRemoved
import name.alexwayfer.preglide.engine.suggest.rankedAfter
import name.alexwayfer.preglide.engine.suggest.withUses
import java.util.Locale
import kotlin.math.exp

/**
 * How many of the dictionary's words a glide may mean are looked at, the likeliest by their frequency and cost:
 * enough that the context can still pick a rarer one, which the model's likeliest words add to besides. A search
 * for more goes deeper into the dictionary, and a long glide's for 30 took several times as long.
 */
internal const val GLIDED_WORDS = 16

/** A manual capital adds four nats to a name's prior; the glide's shape can still outweigh it. */
internal const val CAPITAL_GLIDE_BONUS = 4f

/** A one-letter fallback must be much likelier before it can explain away the rest of a path to space. */
private const val SINGLE_LETTER_TAIL_COST = 6f

/** Prefer the trimmed path when keeping a possible first letter barely improves the fit. */
private const val EARLIER_START_COST = 1f

/**
 * A word a glide may mean, in the dictionary's spelling, and what it was scored by: its [frequency] per billion
 * words, how likely it comes next by the context, per billion, null without the prediction model, how many [uses]
 * the user taught, and what reading the glide as it costs, in nats (see [shapeCost]).
 */
data class GlidedWord(
    val word: String,
    val frequency: Long,
    val context: Double?,
    val uses: Int,
    val cost: Float,
    /**
     * How likely the word is before the user's per-word boost, per billion words. Ranking can discount its learned
     * context. Spellings with е and ё share it by use (see [splitByUses]).
     */
    val likelihood: Double = context ?: frequency.toDouble(),
    /** The uses that make it likelier: its own, or all its spellings' once they are split (see [splitByUses]). */
    val boostUses: Int = uses,
    /** What [context] was mixed from, null without the model: for the debug glide log. */
    val contextParts: ContextParts? = null,
    /** The case the user requested, counted after the uses and spelling shares. */
    val capitalBonus: Float = 0f,
    /** The share of the per-word use boost that remains after comparing the fits. */
    val useBoostWeight: Double = 1.0,
    /** The model's contribution before learned followers are added, after mixing and spelling shares. */
    val modelLikelihood: Double? = contextParts?.let { it.model * it.modelShare },
    /** The added cost when the glide gives another word stronger geometric evidence. */
    val fitPenalty: Float = 0f,
) {
    internal val scoreWithoutLearning: Double = glideScore(modelLikelihood ?: likelihood, cost - capitalBonus)

    /** How likely the word is meant after applying its weighted use boost. */
    val score: Double = glideScore(likelihoodWithUses(), cost - capitalBonus + fitPenalty)

    private fun likelihoodWithUses(): Double {
        val boosted = withUses(likelihood, frequency, boostUses)
        return if (useBoostWeight == 1.0) boosted else likelihood + (boosted - likelihood) * useBoostWeight
    }
}

/**
 * What comes before a glided word: the [words] before it, the nearest last, and [next], what the prediction model
 * gives for the text before it, null without the model. [learnedAfter] can supply the learned followers of
 * those words when the model's personal snapshot was taken for an earlier context.
 */
class WordsBefore(
    val words: List<String> = emptyList(),
    val next: NextTokens? = null,
    val preferCapital: Boolean = false,
    val learnedAfter: List<List<Learned>>? = null,
)

/** The words of [glidedScores], alone. */
fun glidedWords(
    model: LanguageModel,
    layout: KeyboardLayout,
    glide: Glide,
    count: Int,
    before: WordsBefore = WordsBefore(),
): List<String> = glidedScores(model, layout, glide, count, before).map { it.word }

/**
 * Up to [count] words a [glide] over [layout]'s keys may mean, the likeliest first, with what each was scored by.
 * Each is made less likely by how far the glide strays from its keys (see [shapeCost]) and scored by its frequency
 * and the user's uses of it; with the prediction model's guess for the text [before] it, by how likely it comes next
 * after the words before it, as a word typed is. Besides the dictionary's likeliest, the model's likeliest words and
 * the user's own, learned or typed after those words, are looked at. Removed words are left out.
 */
fun glidedScores(
    model: LanguageModel,
    layout: KeyboardLayout,
    glide: Glide,
    count: Int,
    before: WordsBefore = WordsBefore(),
): List<GlidedWord> {
    val keys = GlideKeys(layout, glide)
    val next = before.next
    val learnedAfter = before.learnedAfter ?: model.personal.rankedAfter(before.words)
    val mix = next?.let { NextMix(it, learnedAfter) }
    val likely = next?.likeliest?.map { next.prediction.spellings[it] }.orEmpty() +
        learnedAfter.flatten().map { it.spelling } +
        model.personal.all().map { it.spelling }
    val found = matchingWords(model, keys, before.preferCapital, likely)
    glide.earlierStart?.let { earlier ->
        val matches = matchingWords(model, GlideKeys(layout, earlier), before.preferCapital, likely)
        for ((key, meant) in matches) {
            val cost = meant.cost + EARLIER_START_COST
            if (cost < (found[key]?.cost ?: Float.POSITIVE_INFINITY)) found[key] = meant.copy(cost = cost)
        }
    }
    singleLetterReading(model, layout, glide)?.let { meant ->
        val key = keyOf(meant.word)
        if (meant.cost < (found[key]?.cost ?: Float.POSITIVE_INFINITY)) found[key] = meant
    }
    val scored = found.values.filterNot { model.personal.isRemoved(it.word) }.map { meant ->
        GlidedWord(
            meant.word,
            meant.frequency,
            mix?.let { it.probability(meant.word, meant.frequency) * PER_BILLION },
            model.personal.learned(meant.word)?.count ?: 0,
            meant.cost,
            contextParts = mix?.parts(meant.word, meant.frequency),
            capitalBonus = capitalGlideBonus(
                model.personal.learned(meant.word)?.spelling ?: meant.word, before.preferCapital,
            ),
        )
    }
    val initial = if (glide.earlierStart == null) GlideInitial(layout, glide.start) else null
    return splitByUses(scored).rankGlideWords(initial).take(count)
}

private fun matchingWords(
    model: LanguageModel,
    keys: GlideKeys,
    preferCapital: Boolean,
    likely: List<String>,
): MutableMap<String, Meant> {
    val found = LinkedHashMap<String, Meant>()
    for (meant in model.dictionary.glided(keys, GLIDED_WORDS + model.personal.removedCount, preferCapital)) {
        found[keyOf(meant.word)] = meant
    }
    for (word in likely) {
        // The letters have no keys for digits: a word with one, as "топ-3", is no glide's.
        if (keyOf(word) !in found && word.none(Char::isDigit)) {
            keys.costOf(word)?.let { found[keyOf(word)] = Meant(word, it, model.dictionary.frequency(word)) }
        }
    }
    return found
}

private fun singleLetterReading(model: LanguageModel, layout: KeyboardLayout, glide: Glide): Meant? {
    val word = glide.singleLetterBeforeSpace?.toString()?.let { letter ->
        model.dictionary.spellingOf(letter) ?: model.personal.learned(letter)?.spelling
    } ?: return null
    val start = GlideKeys(layout, Glide(listOf(glide.start), glide.rowHeight))
    return start.costOf(word)?.let { cost ->
        Meant(word, cost + SINGLE_LETTER_TAIL_COST, model.dictionary.frequency(word))
    }
}

/**
 * [likelihood] made less by [cost] (see [shapeCost]), unrounded: a long glide's words cost so much that rounding
 * to whole counts, as typed words' scores are, left them all at 0, and sorted them by the alphabet.
 */
internal fun glideScore(likelihood: Double, cost: Float): Double = likelihood * exp(-cost.toDouble())

/**
 * How far ahead of the next word, in nats of score, a glide's best word must be for the glide to be sure of it: of
 * the user's 3488 Russian glides logged till 2026-10-25, 57% were that sure, and he swapped 1.2% of those for
 * another word the strip offered.
 */
const val SURE_GLIDE_MARGIN = 4.0

/**
 * How much better, in nats of shape cost, another word must fit a glide than its best word for the glide not to be
 * sure of it, whatever the scores: then the context or the user's uses alone put the best word ahead, as знаешь over
 * зашли or создал over создавал.
 */
const val SURE_SHAPE_MARGIN = 0.8f

/**
 * Whether a glide is sure of the first of [words], its likeliest first (see [glidedScores]): it scores
 * [SURE_GLIDE_MARGIN] ahead of the second, or no other word came, and none of the others fits the glide's shape
 * [SURE_SHAPE_MARGIN] better.
 */
fun glideIsSure(words: List<GlidedWord>): Boolean {
    val best = words.firstOrNull() ?: return false
    val next = words.getOrNull(1)?.score ?: 0.0
    val betterShaped = words.drop(1).any { best.cost - it.cost >= SURE_SHAPE_MARGIN }
    return best.score > 0.0 && best.score >= next * exp(SURE_GLIDE_MARGIN) && !betterShaped
}

private fun keyOf(word: String): String = word.lowercase(Locale.ROOT)

/** The name's prior when a capital was requested, before changing any candidate's displayed case. */
internal fun capitalGlideBonus(word: String, preferCapital: Boolean): Float =
    if (preferCapital && word.firstOrNull()?.isUpperCase() == true) CAPITAL_GLIDE_BONUS else 0f
