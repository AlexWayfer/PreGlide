package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.suggest.LONGEST_CONTEXT
import name.alexwayfer.preglide.engine.suggest.currentWord
import name.alexwayfer.preglide.engine.suggest.wordRest

internal data class RecentGlideWord(val placed: Placed, val context: List<String>) {
    val start: Int get() = placed.start
    val text: String get() = placed.text
    val end: Int get() = start + text.length
}

/** Owns the learning of the latest phrase in this field while its positions can still be verified. */
internal class RecentGlidePhrase(private val teacher: Teacher, private val trail: LearnedTrail) {
    private val words = ArrayList<RecentGlideWord>()
    private var collecting = false
    private var firstInPhrase = false

    val lastPlaced: Placed? get() = trail.last

    fun begin() {
        collecting = true
        firstInPhrase = true
    }

    fun end() {
        if (firstInPhrase) words.clear()
        collecting = false
        firstInPhrase = false
    }

    fun clear() {
        words.clear()
        collecting = false
        firstInPhrase = false
    }

    fun record(placed: Placed, context: List<String>) {
        if (!collecting) return
        // An unlearnable word or a join left a gap. Its earlier contexts cannot be rebuilt from this span.
        if (firstInPhrase || words.lastOrNull()?.let { it.end + 1 != placed.start } == true) words.clear()
        firstInPhrase = false
        words += RecentGlideWord(placed, context)
    }

    fun matching(before: CharSequence, after: CharSequence, cursor: Int, selectionEnd: Int): RecentGlideWord? {
        val head = currentWord(before)
        val tail = wordRest(after)
        val start = cursor - head.length
        val end = selectionEnd + tail.length
        val word = words.firstOrNull { it.start == start && it.end == end } ?: return null
        val matches = word.text.startsWith(head, ignoreCase = true) && word.text.endsWith(tail, ignoreCase = true)
        return word.takeIf { matches && neighborsMatch(word, before, after, cursor..selectionEnd) }
    }

    private fun neighborsMatch(
        edited: RecentGlideWord,
        before: CharSequence,
        after: CharSequence,
        selection: IntRange,
    ): Boolean = words.all { word ->
        when {
            word === edited -> true
            word.end <= selection.first -> word.matches(before, selection.first - before.length)
            word.start >= selection.last -> word.matches(after, selection.last)
            else -> false
        }
    }

    fun takeBackLast(placed: Placed, text: String?, instead: () -> Placed?): Boolean {
        val word = words.lastOrNull()?.takeIf { it.placed == placed } ?: return false
        replace(words.lastIndex..words.lastIndex, text.orEmpty().length - word.text.length, text, instead)
        return true
    }

    fun correct(word: RecentGlideWord, newLength: Int, text: String?, replacement: () -> Placed?): Boolean {
        val index = words.indexOf(word)
        if (index < 0) return false
        replace(index..index, newLength - word.text.length, text, replacement)
        return true
    }

    fun erasedWords(before: FieldSelection, start: Int) {
        val offset = before.start - before.before.length
        val selected = before.selected?.takeIf { it.length == before.end - before.start }?.toString().orEmpty()
        val available = before.before.toString() + selected
        val touched = words.indices.filter { words[it].start < before.end && words[it].end > start }
        if (touched.isEmpty()) {
            trail.replaceFrom(start, emptyList())
            return
        }
        val removed = touched.filter { index ->
            val word = words[index]
            word.start >= maxOf(start, offset) && word.end <= offset + available.length &&
                word.matches(available, offset)
        }
        if (removed == touched) {
            replace(removed.first()..removed.last(), shift = start - before.end, text = null) { null }
        } else {
            // Keep exact removals when a swipe also clips a word or the field hides part of its selection.
            for (index in removed.asReversed()) teacher.unlearnGlide(words[index].placed.use)
            trail.replaceFrom(words[touched.first()].start, emptyList())
            clear()
        }
    }

    private fun replace(indices: IntRange, shift: Int, text: String?, learnReplacement: () -> Placed?) {
        val from = words[indices.first]
        val following = words.drop(indices.last + 1)
        for (index in indices.reversed()) teacher.unlearnGlide(words[index].placed.use)
        val replacement = learnReplacement()
        words.subList(indices.first, words.size).clear()
        replacement?.let { words += RecentGlideWord(it, from.context) }
        var context = if (replacement?.use?.numberKind != null) emptyList()
        else (from.context + listOfNotNull(text)).takeLast(LONGEST_CONTEXT)
        for ((index, word) in following.withIndex()) {
            val moved = if (index < LONGEST_CONTEXT) teacher.moveGlideContext(word.placed.use, context)
            else word.placed.use
            words += RecentGlideWord(word.placed.copy(start = word.start + shift, use = moved), context)
            context = (context + word.text).takeLast(LONGEST_CONTEXT)
        }
        trail.replaceFrom(from.start, words.drop(indices.first).map { it.placed })
    }
}

internal fun RecentGlidePhrase.track(size: Int, type: () -> Unit) {
    if (size <= 1) return type()
    begin()
    try {
        type()
    } finally {
        end()
    }
}

private fun RecentGlideWord.matches(text: CharSequence, offset: Int): Boolean {
    val from = start - offset
    return from < 0 || from + this.text.length > text.length ||
        text.subSequence(from, from + this.text.length).toString().equals(this.text, ignoreCase = true)
}
