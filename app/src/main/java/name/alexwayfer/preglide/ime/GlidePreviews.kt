package name.alexwayfer.preglide.ime

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.alexwayfer.preglide.engine.glide.Glide

/** Reads a stroke under the finger at most one way at a time, with completed words reused across previews. */
internal class GlidePreviews(
    private val keyboard: KeyboardState,
    private val suggestions: WordSuggestions,
    private val contexts: GlideContexts,
) {
    private var current: GlidePhraseRead? = null
    private var job: Job? = null
    private var shownWords = emptyList<String>()
    private var shownPhrase: StripContent.GlidePhrase? = null

    /** Reuses the reading until the initial prediction that it was waiting for becomes available. */
    fun reading(): GlidePhraseRead? {
        val known = current
        val glides = suggestions.glides
        if (known != null && !known.reading.contextComing && known.reading.canRevise == glides.hasGlideModel) {
            return known
        }
        return glides.reading()?.let { GlidePhraseRead(it).also { fresh -> current = fresh } } ?: known
    }

    fun show(stroke: List<Glide>) {
        if (job?.isActive == true) return
        val preview = reading() ?: return
        job = contexts.scope.launch {
            val read = withContext(contexts.preview) { preview.read(stroke) }
            if (current === preview) {
                current = read
                val phrase = stroke.size > 1 || stroke.firstOrNull()?.punctuationAfter != null
                val words = if (!phrase) {
                    read.scores().singleOrNull().orEmpty().map { it.word }
                } else {
                    read.scores().mapNotNull { it.firstOrNull()?.word }
                }
                showWords(words, stroke.takeIf { phrase })
            }
        }
    }

    private fun showWords(words: List<String>, stroke: List<Glide>?) {
        if (stroke != null) {
            if (words.isEmpty()) return
            val text = phraseText(words, stroke)
            val shown = shownPhrase?.takeIf { it.text == text } ?: StripContent.GlidePhrase(text)
            keyboard.glidePhrase = shown
            shownPhrase = shown
        } else {
            keyboard.glidePhrase = null
            val next = suggestions.glides.cased(words).take(STRIP_SLOTS)
            keyboard.suggestions = steadyPreview(shownWords, next).also { shownWords = it }
        }
        keyboard.glidedWord = null
    }

    private fun phraseText(words: List<String>, stroke: List<Glide>): String = buildString {
        val glides = suggestions.glides
        val shift = if (keyboard.shift == ShiftState.Locked) ShiftState.Locked else ShiftState.Off
        for ((index, word) in words.withIndex()) {
            val cased = if (index == 0) glides.cased(listOf(word)) else glides.cased(listOf(word), this, shift)
            if (index > 0) append(' ')
            append(cased.single())
            stroke[index].punctuationAfter?.let { append(it) }
        }
    }

    fun stop() {
        current = null
        job?.cancel()
        job = null
        shownWords = emptyList()
        shownPhrase = null
    }

    fun cancel() {
        if (current == null) return
        hide(shownPhrase)
        stop()
        suggestions.update()
    }

    /** An older stroke's final read can finish after another stroke began previewing. */
    fun hide(phrase: StripContent.GlidePhrase?) {
        if (keyboard.glidePhrase === phrase) keyboard.glidePhrase = null
    }
}
