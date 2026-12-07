package name.alexwayfer.preglide.ime

internal const val REMEMBERED_GLIDES = 16

internal data class RememberedGlide(val glided: Glided, val before: String, val end: Int)

/**
 * The words glided earlier in the current field, kept in order while [Glides] may still bring them back once
 * deleting returns the cursor to the end of one.
 */
internal class GlideHistory {
    private val entries = ArrayDeque<RememberedGlide>()
    private var cursor: Int? = null
    private var bringingBack = false

    fun remember(glided: Glided, before: CharSequence, end: Int) {
        bringingBack = false
        pruneAfter(end - glided.text.length)
        entries.addLast(RememberedGlide(glided.copy(nextWords = false, broughtBack = true), before.toString(), end))
        if (entries.size > REMEMBERED_GLIDES) entries.removeFirst()
    }

    fun typedAt(cursor: Int) {
        bringingBack = false
        pruneAfter(cursor)
    }

    fun passed(before: CharSequence) {
        bringingBack = false
        if (cursor == null && before.length < TEXT_BEFORE_CURSOR) pruneAfter(before.length)
    }

    fun atCursor(cursor: Int) {
        this.cursor = cursor
        pruneAfter(cursor)
    }

    fun erasedTo(cursor: Int) {
        if (this.cursor != null) this.cursor = cursor
        pruneAfter(cursor)
    }

    fun pruneAfter(cursor: Int) {
        entries.removeAll { it.end > cursor }
    }

    fun backspacing(bringsBack: Boolean) {
        if (bringsBack) bringingBack = true else clear()
    }

    fun afterErasingWords(start: Int, bringsBack: Boolean) {
        cursor = start
        pruneAfter(start)
        if (bringsBack) bringingBack = true else clear()
    }

    fun takeAt(before: CharSequence): RememberedGlide? {
        val limit = cursor ?: before.length.takeIf { it < TEXT_BEFORE_CURSOR }
        if (limit != null) pruneAfter(limit)
        val match = entries.lastOrNull()?.takeIf {
            bringingBack && (limit == null || it.end == limit) && it.before == before.toString()
        }
        if (match != null) {
            entries.removeLast()
            bringingBack = false
        }
        return match
    }

    fun clear() {
        entries.clear()
        cursor = null
        bringingBack = false
    }
}
