package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** A pause before a sweep along a letter row can mark the start before the path next turns. */
private val FIRST_LETTER_HOLD = 75.milliseconds
private const val FIRST_LETTER_SWEEP_WIDTH = 2f

internal fun GlideWordPath.withHeldStart(
    points: List<KeyPoint>,
    regions: GlideWordRegions,
    sampleTimes: List<Long>?,
    firstLetter: Int,
): GlideWordPath {
    if (sampleTimes == null || firstLetter >= range.first) return this
    val held = firstHeldLetter(points, regions, sampleTimes, firstLetter..range.first)
    return if (held == null) this else copy(
        range = held..range.last,
        earlierStart = earlierStart?.takeIf { it < held },
    )
}

private fun firstHeldLetter(
    points: List<KeyPoint>,
    regions: GlideWordRegions,
    sampleTimes: List<Long>,
    clipped: IntRange,
): Int? {
    val cut = points[clipped.last]
    var start = clipped.first
    var letter = regions.letterAt(points[start])
    for (index in clipped.first + 1 until clipped.last) {
        val current = regions.letterAt(points[index])
        if (current != letter) {
            start = index
            letter = current
        } else if (letter != null && startsSweep(points[start], cut) &&
            (sampleTimes[index] - sampleTimes[start]).milliseconds >= FIRST_LETTER_HOLD
        ) {
            return start
        }
    }
    return null
}

private fun startsSweep(from: KeyPoint, cut: KeyPoint): Boolean =
    from.y.toInt() == cut.y.toInt() && abs(from.x - cut.x) >= FIRST_LETTER_SWEEP_WIDTH
