package name.alexwayfer.preglide.engine.glide

import kotlin.math.ln

private const val NOUN_ENDING = "тья"
private const val REFLEXIVE_ENDING = "ться"
private const val MIN_VERB_FIT_GAP = 0.15f
private const val MAX_NOUN_FREQUENCY_RATIO = 4.0

/** The extra key of a reflexive verb can lie right on the noun's path through the Russian bottom row. */
internal fun List<GlidedWord>.balanceReflexiveEndings(): List<GlidedWord> {
    if (none { it.word.endsWith(REFLEXIVE_ENDING, ignoreCase = true) }) return this
    return map { noun ->
        val verb = noun.word.takeIf { it.endsWith(NOUN_ENDING, ignoreCase = true) }
            ?.let { it.dropLast(NOUN_ENDING.length) + REFLEXIVE_ENDING }
            ?.let { spelling -> firstOrNull { it.word.equals(spelling, ignoreCase = true) } }
        if (verb == null) noun else noun.balanceFrequencyWith(verb)
    }
}

/** Discount the noun's base frequency advantage while keeping the contribution of context and learning. */
private fun GlidedWord.balanceFrequencyWith(verb: GlidedWord): GlidedWord {
    if (verb.frequency <= 0L || cost - verb.cost < MIN_VERB_FIT_GAP) return this
    val ratio = (frequency.toDouble() / verb.frequency).coerceIn(1.0, MAX_NOUN_FREQUENCY_RATIO)
    return if (verb.score >= score / ratio && verb.score < score) {
        copy(fitPenalty = fitPenalty + ln(ratio).toFloat())
    } else {
        this
    }
}
