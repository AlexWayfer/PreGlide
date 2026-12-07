package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import kotlin.math.abs
import kotlin.math.hypot

/** How much of the path on each side of a point to use when measuring its turn, in key widths. */
private const val TURN_LOOK = 0.75f

/** The cosine of a 60-degree turn: a gradual bend on the way to or from space is still part of the connector. */
private const val CONNECTOR_TURN = 0.5f

/** A shallower turn can mark the end of a horizontal sweep across at least two keys. */
private const val SWEEP_TURN = 0.8f
private const val SWEEP_WIDTH = 2f

/** A turn two rows above the next word's first letter sample can already be its second letter. */
private const val ROWS_SKIPPED_AT_START = 2

internal class GlideBoundary(val entry: Int, separator: Char) {
    var exit = entry
        private set
    var punctuation = separator.takeUnless { it == ' ' }
        private set
    val range: IntRange get() = entry..exit

    fun visit(index: Int, separator: Char) {
        exit = index
        if (punctuation == null && separator != ' ') punctuation = separator
    }
}

internal data class GlideWordPath(
    val range: IntRange,
    val singleLetter: Char? = null,
    val boundaryAfter: GlideBoundary? = null,
    val earlierStart: Int? = null,
)

class GlideStroke(val words: List<Glide>, val trace: GlideStrokeTrace? = null)

/** The whole path before splitting. [cuts] and [separators] index [points] from zero. */
class GlideStrokeTrace(
    val points: List<KeyPoint>,
    val rowHeight: Float,
    val cuts: List<IntRange>,
    val separators: GlideStrokeSeparators = GlideStrokeSeparators(),
    val sampleTimes: List<Long>? = null,
)

/** The boundaries used for the cuts and every visit considered by the space recognizer. */
class GlideStrokeSeparators(
    val spaces: List<IntRange> = emptyList(),
    val punctuation: Map<IntRange, Char> = emptyMap(),
    val spaceVisits: List<GlideSpaceVisit> = emptyList(),
)

/** The words of a stroke on the displayed layout, including the possible one-letter reading of its start. */
fun glideStrokeThroughSpace(
    points: List<KeyPoint>,
    layout: KeyboardLayout,
    rowHeight: Float,
    trace: Boolean = false,
    sampleTimes: List<Long>? = null,
): GlideStroke {
    require(sampleTimes == null || sampleTimes.size == points.size)
    val visits = if (trace) GlideSpaceVisits() else null
    val paths = glideWordPaths(points, layout, sampleTimes, visits)
    val words = paths.map { path ->
        val (range, singleLetter) = path
        val end = range.last + 1
        val earlier = path.earlierStart?.let { Glide(points.subList(it, end), rowHeight) }
        Glide(points.subList(range.first, end), rowHeight, singleLetter, earlier, path.boundaryAfter?.punctuation)
    }
    val recorded = if (trace) {
        val (spaces, marks) = paths.mapNotNull { it.boundaryAfter }.partition { it.punctuation == null }
        val separators = GlideStrokeSeparators(
            spaces.map { it.range },
            marks.associate { it.range to checkNotNull(it.punctuation) },
            checkNotNull(visits).finish(points.size),
        )
        GlideStrokeTrace(points, rowHeight, paths.map { it.range }, separators, sampleTimes)
    } else {
        null
    }
    return GlideStroke(words, recorded)
}

/**
 * Splits a path at each visit to a separator between letters. Approaches to and from the key may cross
 * the letter rows, so clip them at a turn when there is one. A path with no break is kept intact, including one
 * starting or lifting on the bar. [layout] has the bar's displayed width, including room taken by the emoji key.
 */
internal fun glideWordPaths(
    points: List<KeyPoint>,
    layout: KeyboardLayout,
    sampleTimes: List<Long>? = null,
    spaceTrace: GlideSpaceVisits? = null,
): List<GlideWordPath> {
    val regions = GlideWordRegions(layout)
    val words = mutableListOf<GlideWordPath>()
    var start = 0
    var lastLetter = -1
    var incoming: Int? = null
    var boundary: GlideBoundary? = null
    for ((index, point) in points.withIndex()) {
        val time = sampleTimes?.get(index)
        val separator = regions.separatorAt(point, time)
        spaceTrace?.sample(index, regions.spaceDepth(point), time, regions.spaceConfirmation)
        if (regions.isLetter(point)) {
            boundary?.let { visit ->
                val initial = if (words.isEmpty()) regions.letterAt(points[start]) else null
                val word = wordPath(points, start..lastLetter, incoming, visit, initial)
                words += word.withHeldEnding(points, regions, sampleTimes, lastLetter)
                    .withHeldStart(points, regions, sampleTimes, start)
                start = index
                incoming = visit.exit
                boundary = null
            }
            lastLetter = index
        } else if (lastLetter >= 0) {
            boundary = visitSeparator(points, index, regions, separator, boundary)
        }
    }
    val finalBoundary = boundary?.takeIf { visit ->
        visit.punctuation?.let { regions.isOnMark(points.last(), it) } ?: true
    }
    val initial = if (words.isEmpty()) regions.letterAt(points[start]) else null
    words += lastWordPath(points, start..lastLetter, incoming, finalBoundary, initial)
        .withHeldStart(points, regions, sampleTimes, start)
    return words
}

private fun visitSeparator(
    points: List<KeyPoint>,
    index: Int,
    regions: GlideWordRegions,
    separator: Char?,
    boundary: GlideBoundary?,
): GlideBoundary? {
    val key = separator ?: ' '.takeIf { boundary != null && regions.isSpace(points[index]) } ?: return boundary
    val visit = boundary ?: run {
        // A shallow space is confirmed later than its entry, where the connector began.
        var entry = index
        if (key == ' ') {
            while (entry > 0 && regions.isSpace(points[entry - 1])) entry--
        }
        GlideBoundary(entry, key)
    }
    visit.visit(index, key)
    return visit
}

private fun lastWordPath(
    points: List<KeyPoint>,
    letters: IntRange,
    incoming: Int?,
    boundary: GlideBoundary?,
    initial: Char?,
): GlideWordPath = when {
    boundary?.punctuation != null -> wordPath(points, letters, incoming, boundary, initial)
    incoming == null -> GlideWordPath(points.indices, boundaryAfter = boundary)
    else -> {
        // A final space has no following word. Keep the ending up to the deep zone of the bar.
        val end = boundary?.entry?.minus(1) ?: points.lastIndex
        wordPath(points, letters.first..end, incoming, outgoing = null).copy(boundaryAfter = boundary)
    }
}

private fun wordPath(
    points: List<KeyPoint>,
    letters: IntRange,
    incoming: Int?,
    outgoing: GlideBoundary?,
    initial: Char? = null,
): GlideWordPath {
    val start = incoming?.let { bridgeEnd(points, it, letters.first, letters.last) } ?: letters.first
    val turn = outgoing?.let { outgoingTurn(points, letters, it.entry) }
    val end = turn ?: letters.last
    val bounds = if (start <= end) start..end else letters
    // A first word that heads straight for space may have ended at the key where the stroke came down.
    val singleLetter = initial.takeIf { outgoing != null && turn == null }
    val skippedRows = points[letters.first].y.toInt() - points[bounds.first].y.toInt()
    val earlier = letters.first.takeIf { skippedRows >= ROWS_SKIPPED_AT_START }
    return GlideWordPath(bounds, singleLetter, outgoing, earlier)
}

private fun outgoingTurn(points: List<KeyPoint>, letters: IntRange, space: Int): Int? {
    val turn = bridgeEnd(points, space, letters.last, letters.first) ?: return null
    val kept = points[turn]
    val edge = points[letters.last]
    return if (spansRow(kept, edge)) {
        val wider = bridgeEnd(points, space, letters.last, letters.first, turnCosine = SWEEP_TURN)
        wider?.takeIf { spansRow(kept, points[it]) } ?: turn
    } else {
        turn
    }
}

private fun spansRow(from: KeyPoint, to: KeyPoint): Boolean =
    from.y.toInt() == to.y.toInt() && abs(to.x - from.x) >= SWEEP_WIDTH

/** Walks from space into the word until the path makes a sharp turn, even if the approach there curves. */
private fun bridgeEnd(
    points: List<KeyPoint>,
    space: Int,
    edge: Int,
    limit: Int,
    turnCosine: Float = CONNECTOR_TURN,
): Int? {
    val step = if (space < edge) 1 else -1
    val fromSpace = if (step > 0) points.subList(space, limit + 1) else points.subList(limit, space + 1).asReversed()
    val turn = firstBridgeTurn(fromSpace, abs(edge - space), turnCosine) ?: return null
    return space + turn * step
}

private fun firstBridgeTurn(points: List<KeyPoint>, edge: Int, turnCosine: Float): Int? {
    val lengths = bridgeLengths(points)
    var before = 0
    var after = edge + 1
    for (index in edge until points.lastIndex) {
        while (before + 1 < index && lengths[index] - lengths[before + 1] >= TURN_LOOK) before++
        after = maxOf(after, index + 1)
        while (after < points.lastIndex && lengths[after] - lengths[index] < TURN_LOOK) after++
        if (turnsAt(points[before], points[index], points[after], turnCosine)) return index
    }
    return null
}

private fun bridgeLengths(points: List<KeyPoint>): FloatArray {
    val lengths = FloatArray(points.size)
    for (index in 1..points.lastIndex) {
        val before = points[index - 1]
        val after = points[index]
        lengths[index] = lengths[index - 1] + hypot(after.x - before.x, after.y - before.y)
    }
    return lengths
}

private fun turnsAt(before: KeyPoint, at: KeyPoint, after: KeyPoint, turnCosine: Float): Boolean {
    val inX = at.x - before.x
    val inY = at.y - before.y
    val outX = after.x - at.x
    val outY = after.y - at.y
    val lengths = hypot(inX, inY) * hypot(outX, outY)
    return lengths > 0f && inX * outX + inY * outY <= turnCosine * lengths
}
