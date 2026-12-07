package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.suggest.wordRest

/** Tracks what is re-entered at the point where a glide was erased, for the local glide journal only. */
internal class GlideReplacementTrace(private val write: (String) -> Unit) {
    private class Retype(val start: Int) {
        val erased = mutableListOf<String>()
        var text = ""
        val body: String get() = text.removePrefix(" ")
    }

    private var pending: Retype? = null

    fun erased(slip: GlideSlip, start: Int) {
        val retype = pending?.takeIf { it.start == start && it.body.isEmpty() } ?: Retype(start)
        val stroke = slip.strokeId?.let { " stroke=$it" }.orEmpty()
        retype.erased += "glide=${slip.number} glideAt=${slip.at}$stroke"
        pending = retype
    }

    fun edited(from: Int, to: Int, text: String) {
        val retype = pending ?: return
        if (from < retype.start || to != retype.start + retype.text.length || from > to) return clear()
        retype.text = retype.text.take(from - retype.start) + text
        val body = retype.body
        val word = wordRest(body)
        when {
            body.isNotEmpty() && word.isEmpty() -> clear()
            // A trailing hyphen or apostrophe can still become part of the word on the next key.
            body.drop(word.length).any { it != '-' && it != '\'' } -> finish()
        }
    }

    fun finish() {
        val retype = pending ?: return
        clear()
        val word = wordRest(retype.body)
        if (word.isNotEmpty()) retype.erased.forEach { write("glide-replacement $it word=$word") }
    }

    fun clear() {
        pending = null
    }
}
