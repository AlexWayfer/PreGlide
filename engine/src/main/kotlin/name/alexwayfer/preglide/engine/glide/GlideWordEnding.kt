package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** A pause on one letter gives an ending even when the way to space keeps going straight. */
private val LAST_LETTER_HOLD = 120.milliseconds
private const val MAX_HELD_LETTER_OFFSET = 0.5f

internal fun GlideWordPath.withHeldEnding(
    points: List<KeyPoint>,
    regions: GlideWordRegions,
    sampleTimes: List<Long>?,
    lastLetter: Int,
): GlideWordPath {
    if (sampleTimes == null || boundaryAfter?.punctuation != null || range.last >= lastLetter) return this
    val clipped = range.last..lastLetter
    val held = lastHeldLetter(points, regions, sampleTimes, clipped)
    return if (held != null) copy(range = range.first..held) else this
}

private fun lastHeldLetter(
    points: List<KeyPoint>,
    regions: GlideWordRegions,
    sampleTimes: List<Long>,
    clipped: IntRange,
): Int? {
    val cutX = points[clipped.first].x
    var end = clipped.last
    var letter = regions.letterAt(points[end])
    for (index in clipped.last - 1 downTo clipped.first + 1) {
        val current = regions.letterAt(points[index])
        if (current != letter) {
            end = index
            letter = current
        } else if (letter != null && abs(points[end].x - cutX) <= MAX_HELD_LETTER_OFFSET &&
            (sampleTimes[end] - sampleTimes[index]).milliseconds >= LAST_LETTER_HOLD
        ) {
            return end
        }
    }
    return null
}
