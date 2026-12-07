package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyAction
import name.alexwayfer.preglide.engine.layout.KeyPlace
import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import kotlin.time.Duration.Companion.milliseconds

/** A visit past the first inset needs either a deliberate hold or a deeper stroke. */
private const val SPACE_INSET = 0.4f
private const val DEEP_SPACE_INSET = 0.70f
private val SPACE_HOLD = 100.milliseconds

/** Aim below the middle and away from either side of the narrow punctuation keys. */
private const val MARK_INSET = 0.5f
private const val MARK_SIDE_INSET = 0.2f

/** The same targets for splitting a stroke and responding under the finger. */
class GlideWordRegions(layout: KeyboardLayout) {
    private val space = layout.spacePlace()
    private val letters = layout.places.filterKeys(Char::isLetter)
    private val marks = layout.places.filterKeys { it == ',' || it == '.' }
    private var spaceEnteredAt: Long? = null
    internal var spaceConfirmation: GlideSpaceConfirmation? = null
        private set

    fun isLetter(point: KeyPoint): Boolean = letters.values.any { point.isWithin(it) }

    fun isSpace(point: KeyPoint): Boolean = space?.let { point.isWithin(it, SPACE_INSET) } == true

    internal fun spaceDepth(point: KeyPoint): Float? =
        space?.takeIf { point.isWithin(it, SPACE_INSET) }?.let { point.y - it.row }

    /** Confirms a space by depth or time. Paths without timestamps retain their original geometry. */
    fun separatorAt(point: KeyPoint, time: Long? = null): Char? {
        if (isSpace(point)) return ' '.takeIf { confirmsSpace(point, time) }
        spaceEnteredAt = null
        spaceConfirmation = null
        return marks.entries.firstOrNull { point.isWithinMark(it.value) }?.key
    }

    private fun confirmsSpace(point: KeyPoint, time: Long?): Boolean {
        if (spaceConfirmation == null) {
            spaceConfirmation = if (time == null) {
                GlideSpaceConfirmation.Untimed
            } else {
                timedSpaceConfirmation(point, time)
            }
        }
        return spaceConfirmation != null
    }

    private fun timedSpaceConfirmation(point: KeyPoint, time: Long): GlideSpaceConfirmation? {
        val entered = spaceEnteredAt ?: time.also { spaceEnteredAt = it }
        return when {
            point.isWithin(checkNotNull(space), DEEP_SPACE_INSET) -> GlideSpaceConfirmation.Depth
            (time - entered).milliseconds >= SPACE_HOLD -> GlideSpaceConfirmation.Hold
            else -> null
        }
    }

    internal fun isOnMark(point: KeyPoint, mark: Char): Boolean = marks[mark]?.let { point.isWithin(it) } == true

    internal fun letterAt(point: KeyPoint): Char? = letters.entries.firstOrNull { point.isWithin(it.value) }?.key
}

private fun KeyPoint.isWithinMark(place: KeyPlace): Boolean {
    val margin = place.width * MARK_SIDE_INSET
    return isWithin(place, MARK_INSET) && x >= place.left + margin && x < place.left + place.width - margin
}

private fun KeyPoint.isWithin(place: KeyPlace, inset: Float = 0f): Boolean =
    x >= place.left && x < place.left + place.width && y >= place.row + inset && y < place.row + 1

private fun KeyboardLayout.spacePlace(): KeyPlace? {
    val row = rows.lastIndex
    var left = 0f
    for ((action, width) in rows.last()) {
        if (action == KeyAction.Space) return KeyPlace(left, width, row)
        left += width
    }
    return null
}
