package name.alexwayfer.preglide.ime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlidedWord
import name.alexwayfer.preglide.engine.glide.glideContinuationSupportsRevision
import name.alexwayfer.preglide.engine.glide.glideRevisionOptions

/** An immutable reading of the path so far, shared by preview and final recognition. */
internal class GlidePhraseRead private constructor(
    val reading: GlideReading,
    private val steps: List<Step>,
) {
    constructor(reading: GlideReading) : this(reading, emptyList())

    private class Step(
        val glide: Glide,
        val context: GlideReading.Context,
        val scores: List<GlidedWord>,
        val preceding: List<GlidedWord> = emptyList(),
        val continuation: Continuation? = null,
    )

    private class Continuation(val leading: GlideReading.Context, val alternatives: Map<String, GlideReading.Context>)

    private class PhraseOption(
        val previous: GlidedWord,
        val context: GlideReading.Context,
        val scores: List<GlidedWord>,
    ) {
        val nextScore: Double get() = scores.firstOrNull()?.score ?: 0.0
    }

    /** A preview can keep showing the preceding words while the new path does not yet read as a word. */
    fun scores(): List<List<GlidedWord>> =
        steps.drop(1).map { it.preceding } + listOfNotNull(steps.lastOrNull()?.scores)

    fun wholeScores(): List<List<GlidedWord>> =
        if (steps.lastOrNull()?.scores.isNullOrEmpty()) emptyList() else scores()

    suspend fun read(stroke: List<Glide>, log: ((String) -> Unit)? = null): GlidePhraseRead {
        val kept = matchingPrefix(stroke)
        val next = steps.take(kept).toMutableList()
        for (index in kept until stroke.size) {
            val previous = next.lastOrNull()
            if (previous?.scores?.isEmpty() == true) break
            currentCoroutineContext().ensureActive()
            val start = System.nanoTime()
            val glide = stroke[index]
            // An unchanged preceding step gives the same contexts even when this path grows.
            val cached = steps.getOrNull(index)?.continuation.takeIf { index == kept }
            next += if (previous == null) {
                Step(glide, reading.first, reading.scores(glide, reading.first))
            } else {
                readContinuation(previous, glide, cached, firstWord = index == 1)
            }
            log?.invoke(glideReadLine(System.nanoTime() - start, glide.length))
        }
        return GlidePhraseRead(reading, next)
    }

    private fun matchingPrefix(stroke: List<Glide>): Int {
        val limit = minOf(stroke.size, steps.size)
        var prefix = 0
        while (prefix < limit && steps[prefix].glide.followsSamePath(stroke[prefix])) prefix++
        return prefix
    }

    private suspend fun readContinuation(
        previous: Step,
        glide: Glide,
        cached: Continuation?,
        firstWord: Boolean,
    ): Step {
        val leading = previous.scores.first()
        val punctuation = previous.glide.punctuationAfter
        val context = cached?.leading ?: reading.after(previous.context, leading.word, punctuation)
        var winner = PhraseOption(leading, context, reading.scores(glide, context))
        val contexts = mutableMapOf<String, GlideReading.Context>()
        val options = if (reading.canRevise) {
            glideRevisionOptions(previous.scores, firstWord = firstWord && previous.context.before.words.isEmpty())
        } else {
            emptyList()
        }
        for (alternative in options) {
            currentCoroutineContext().ensureActive()
            val next = cached?.alternatives?.get(alternative.word)
                ?: reading.after(previous.context, alternative.word, punctuation)
            contexts[alternative.word] = next
            val option = PhraseOption(alternative, next, reading.scores(glide, next))
            if (glideContinuationSupportsRevision(winner.previous, alternative, winner.nextScore, option.nextScore)) {
                winner = option
            }
        }
        val picked = winner.previous
        val revised = if (picked === leading) previous.scores
        else listOf(picked) + previous.scores.filterNot { it === picked }
        return Step(glide, winner.context, winner.scores, revised, Continuation(context, contexts))
    }
}
