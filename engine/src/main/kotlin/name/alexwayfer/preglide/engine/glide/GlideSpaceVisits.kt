package name.alexwayfer.preglide.engine.glide

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

enum class GlideSpaceConfirmation { Depth, Hold, Untimed }

/** One visit to the space target, including visits that never qualified as separators. */
data class GlideSpaceVisit(
    val range: IntRange,
    val peakDepth: Float,
    val duration: Duration?,
    val confirmation: GlideSpaceConfirmation?,
)

/** Collects only the visits, leaving the raw points and the actual word cuts in the stroke trace. */
internal class GlideSpaceVisits {
    private val visits = mutableListOf<GlideSpaceVisit>()
    private var entry: Int? = null
    private var enteredAt: Long? = null
    private var lastAt: Long? = null
    private var peak = 0f
    private var confirmation: GlideSpaceConfirmation? = null

    fun sample(index: Int, depth: Float?, time: Long?, reason: GlideSpaceConfirmation?) {
        if (depth == null) {
            end(index)
        } else {
            if (entry == null) {
                entry = index
                enteredAt = time
                peak = depth
            }
            lastAt = time
            peak = maxOf(peak, depth)
            confirmation = reason
        }
    }

    fun finish(size: Int): List<GlideSpaceVisit> {
        end(size)
        return visits
    }

    private fun end(index: Int) {
        val start = entry ?: return
        val duration = enteredAt?.let { first -> lastAt?.let { (it - first).milliseconds } }
        visits += GlideSpaceVisit(start until index, peak, duration, confirmation)
        entry = null
    }
}
