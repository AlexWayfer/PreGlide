package name.alexwayfer.preglide.ime

import java.util.TreeSet

/** Where the user used one-shot Shift in this editing session. Positions follow the keyboard's edits. */
internal class ManualCapitals {
    private val positions = TreeSet<Int>()

    fun contains(start: Int): Boolean = start in positions

    fun edited(start: Int, end: Int, text: String, manual: Boolean) {
        val affected = positions.tailSet(start)
        if (affected.isNotEmpty()) {
            val delta = text.length - (end - start)
            val following = affected.filter { it >= end }.map { it + delta }
            affected.clear()
            positions.addAll(following)
        }
        if (manual) {
            val first = text.indexOfFirst { !it.isWhitespace() }
            if (text.getOrNull(first)?.isUpperCase() == true) positions.add(start + first)
        }
    }

    fun erased(start: Int, end: Int): Boolean = contains(start).also {
        edited(start, end, "", manual = false)
    }

    fun clear() = positions.clear()
}
