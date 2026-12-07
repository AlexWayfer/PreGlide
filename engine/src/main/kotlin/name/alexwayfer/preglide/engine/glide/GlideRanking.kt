package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPlace
import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.suggest.fold
import kotlin.math.exp

/** Learned followers and words outside the dictionary can add a large prior after only a few uses. */
private const val ADDITIVE_BOOST_DECAY = 2.0

/** Increase the cost of straying from a path only when the path fits another word exceptionally well. */
private const val EXACT_FIT_COST = 0.5f
private const val POOR_FIT_GAP = 1f
private const val POOR_FIT_WEIGHT = 2f

private const val START_ROW_INSET = 0.20f
private const val START_KEY_EDGE_ALLOWANCE = 0.10f
private const val START_FIT_MIN_USES = 4
private const val START_FIT_GAP = 1.2f
private const val START_FIT_PENALTY = 5.5f

internal fun List<GlidedWord>.rankGlideWords(initial: GlideInitial? = null): List<GlidedWord> {
    val ranked = adjustLearningBoosts().discountPoorFits()
    return (initial?.discountNeighbors(ranked) ?: ranked)
        .balanceReflexiveEndings()
        .sortedWith(compareByDescending<GlidedWord> { it.score }.thenBy { it.word })
        .preferGlideShapeOnTie()
        .dropWeakUnusedYoTwins()
}

/** A clear starting row can distinguish learned words from a neighbor whose remaining letters are identical. */
internal class GlideInitial(private val layout: KeyboardLayout, private val start: KeyPoint) {
    fun discountNeighbors(words: List<GlidedWord>): List<GlidedWord> {
        val starts = words.mapNotNull { word ->
            firstKey(word)?.takeIf { word.uses >= START_FIT_MIN_USES && word.word.length > 1 && startsNear(it) }
                ?.let { word to it }
        }
        if (starts.isEmpty()) return words
        return words.map { word ->
            val place = firstKey(word)
            if (place != null && starts.any { (other, key) -> competesWith(word, place, other, key) }) {
                word.copy(fitPenalty = word.fitPenalty + START_FIT_PENALTY)
            } else {
                word
            }
        }
    }

    private fun firstKey(word: GlidedWord): KeyPlace? =
        word.word.firstOrNull()?.let { layout.glidePlaces[fold(it)] }

    private fun startsNear(key: KeyPlace): Boolean =
        start.y in key.row + START_ROW_INSET..key.row + 1 - START_ROW_INSET &&
            start.x in key.pointAt(-START_KEY_EDGE_ALLOWANCE, 0f).x..key.pointAt(1 + START_KEY_EDGE_ALLOWANCE, 0f).x

    private fun competesWith(word: GlidedWord, place: KeyPlace, other: GlidedWord, key: KeyPlace): Boolean =
        place.row != key.row && place.isNextTo(key) && word.cost - other.cost >= START_FIT_GAP &&
            word.word.length == other.word.length &&
            word.word.regionMatches(1, other.word, 1, word.word.length - 1, ignoreCase = true)
}

private fun List<GlidedWord>.discountPoorFits(): List<GlidedWord> {
    val closest = minByOrNull { it.cost }
        ?.takeIf { it.context != null && it.cost <= EXACT_FIT_COST && it.score > 0.0 } ?: return this
    val maxCloseCost = closest.cost + POOR_FIT_GAP
    return map { word ->
        if (word.cost <= maxCloseCost) word
        else word.copy(fitPenalty = (word.cost - maxCloseCost) * POOR_FIT_WEIGHT)
    }
}

/** Discounts learning when a closer fit also scores at least as well before learning. */
private fun List<GlidedWord>.adjustLearningBoosts(): List<GlidedWord> {
    if (none { it.boostUses > 0 || it.modelLikelihood != null && it.likelihood > it.modelLikelihood }) return this
    var bestCost = Float.POSITIVE_INFINITY
    return sortedWith(compareByDescending<GlidedWord> { it.scoreWithoutLearning }.thenBy { it.cost }).map { word ->
        if (word.scoreWithoutLearning > 0.0) bestCost = minOf(bestCost, word.cost)
        val gap = word.cost - bestCost
        if (gap > 0f) word.discountLearning(gap.toDouble()) else word
    }
}

private fun GlidedWord.discountLearning(gap: Double): GlidedWord {
    val base = modelLikelihood ?: likelihood
    val additiveWeight = exp(-gap * ADDITIVE_BOOST_DECAY)
    val context = base + (likelihood - base).coerceAtLeast(0.0) * additiveWeight
    val usesWeight = if (frequency == 0L) additiveWeight else exp(-gap)
    return copy(likelihood = context, useBoostWeight = if (boostUses > 0) usesWeight else useBoostWeight)
}
