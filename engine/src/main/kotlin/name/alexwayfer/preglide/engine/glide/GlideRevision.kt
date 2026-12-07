package name.alexwayfer.preglide.engine.glide

import kotlin.math.exp

private val REVISION_SCORE_RATIO = exp(SURE_GLIDE_MARGIN)
private const val REVISION_SHAPE_MARGIN = 2f
private const val GLIDE_TIE_RATIO = 1.02
private const val CLOSE_GLIDE_SCORE_RATIO = 1.35
private const val CLOSE_GLIDE_SCORE_RATIO_WITHOUT_CONTEXT = 1.15
private const val CLOSE_GLIDE_SHAPE_GAP = 0.8f
private const val OPENING_SHAPE_GAP = 1.5f
private const val OPENING_SCORE_RATIO = 5.0

/** A much closer path can also decide a close score. Preserve the remaining order. */
internal fun List<GlidedWord>.preferGlideShapeOnTie(): List<GlidedWord> {
    val leading = firstOrNull()?.takeIf { it.score > 0.0 } ?: return this
    val ratio = if (leading.context != null) CLOSE_GLIDE_SCORE_RATIO else CLOSE_GLIDE_SCORE_RATIO_WITHOUT_CONTEXT
    val betterShaped = asSequence()
        .takeWhile { leading.score <= it.score * ratio }
        .filter { leading.score <= it.score * GLIDE_TIE_RATIO || leading.cost - it.cost >= CLOSE_GLIDE_SHAPE_GAP }
        .minBy { it.cost }
    return if (betterShaped === leading) this else listOf(betterShaped) + filterNot { it === betterShaped }
}

/** Only a plausible runner-up that follows the finger substantially better warrants another prediction. */
fun canReviseGlideWord(leading: GlidedWord, alternative: GlidedWord): Boolean =
    leading.cost - alternative.cost >= REVISION_SHAPE_MARGIN && leading.score < alternative.score * REVISION_SCORE_RATIO

/** At a sentence opening a standout by shape can also be considered before any words have provided context. */
fun glideRevisionOptions(words: List<GlidedWord>, firstWord: Boolean): List<GlidedWord> {
    val leading = words.firstOrNull() ?: return emptyList()
    val runnerUp = words.getOrNull(1)?.takeIf { canReviseGlideWord(leading, it) }
    val opening = if (firstWord) clearOpeningShape(words, leading) else null
    return listOfNotNull(runnerUp, opening).distinct()
}

private fun clearOpeningShape(words: List<GlidedWord>, leading: GlidedWord): GlidedWord? {
    val byShape = words.sortedBy { it.cost }
    val other = byShape.getOrNull(1) ?: return null
    val best = byShape.first()
    return best.takeIf {
        it !== leading && other.cost - it.cost >= OPENING_SHAPE_GAP && leading.score < it.score * OPENING_SCORE_RATIO
    }
}

/** The gain on the immediately following glide must pay for giving up the leading word. */
fun glideContinuationSupportsRevision(
    leading: GlidedWord,
    alternative: GlidedWord,
    nextScore: Double,
    alternativeNextScore: Double,
): Boolean = alternative.score * alternativeNextScore > leading.score * nextScore
