package name.alexwayfer.preglide.ime

/**
 * Where the selection goes after each of the keyboard's edits or word-swipe selections the field has not reported
 * yet, in order. The field reports edits later, and fast typing makes several before the first report, so each
 * expected place follows on from the one before, not from the cursor last reported. A report at an expected place
 * is the keyboard's own change; anything else is a cursor move or an app's own change.
 */
class EditExpectations {
    private val places = ArrayDeque<IntRange>()

    /** Where the cursor is once the field reports every edit still expected; null when none is, or on a selection. */
    val cursor: Int? get() = places.lastOrNull()?.takeIf { it.first == it.last }?.first

    /**
     * The keyboard made [edit]; [selectionStart] and [selectionEnd] are the last reported selection, which the
     * edit replaces when nothing else is still expected.
     */
    fun expect(edit: SuggestionEdit, selectionStart: Int, selectionEnd: Int) {
        val last = places.lastOrNull()
        val place = if (last == null) {
            cursorAfterEdit(selectionStart, selectionEnd, edit.deleteBefore, edit.text.length)
        } else {
            cursorAfterEdit(last.first, last.last, edit.deleteBefore, edit.text.length)
        }
        places.addLast(place..place)
    }

    /** The keyboard set the selection from [start] to [end] itself, as while swiping from backspace. */
    fun expectSelection(start: Int, end: Int) {
        places.addLast(minOf(start, end)..maxOf(start, end))
    }

    /**
     * Whether the field's report of the selection from [start] to [end] is of the keyboard's edits. A field may
     * report several edits at once, at the last one's place, so the places before it are done too. A report
     * anywhere else forgets what was expected: the text is not what the keyboard thought.
     */
    fun reported(start: Int, end: Int = start): Boolean {
        val range = minOf(start, end)..maxOf(start, end)
        val index = places.indexOf(range)
        if (index < 0) {
            places.clear()
        } else {
            repeat(index + 1) { places.removeFirst() }
        }
        return index >= 0
    }

    fun clear() = places.clear()
}

/**
 * Where the cursor goes after the keyboard deletes [deleteBefore] chars before it, or the selection from
 * [selectionStart] to [selectionEnd] when there is one, and then types [inserted] chars.
 */
fun cursorAfterEdit(selectionStart: Int, selectionEnd: Int, deleteBefore: Int, inserted: Int): Int {
    val start = if (selectionStart != selectionEnd) selectionStart else maxOf(0, selectionStart - deleteBefore)
    return start + inserted
}
