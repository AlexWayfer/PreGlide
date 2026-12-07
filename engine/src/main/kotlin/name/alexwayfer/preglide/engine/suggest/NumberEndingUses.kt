package name.alexwayfer.preglide.engine.suggest

internal const val NUMBER_ENDING_ROW = "ending"
private const val COUNT_COLUMN = 3

/** How often each ending was used on this device after a number of each kind. */
internal class NumberEndingUses(private val changed: () -> Unit) {
    private val counts = HashMap<String, MutableMap<String, Int>>()
    val isEmpty: Boolean get() = counts.isEmpty()

    fun learn(kind: String, ending: String) {
        val uses = counts.getOrPut(kind, ::mutableMapOf)
        uses.merge(keyOf(ending), 1, Int::plus)
        changed()
    }

    fun unlearn(kind: String, ending: String) {
        val uses = counts[kind] ?: return
        uses.computeIfPresent(keyOf(ending)) { _, count -> (count - 1).takeIf { it > 0 } }
        if (uses.isEmpty()) counts.remove(kind)
        changed()
    }

    fun rank(kind: String, endings: List<String>): List<String> {
        val uses = counts[kind] ?: return endings
        return (endings + uses.keys.sorted()).distinct().sortedByDescending { uses[it] ?: 0 }
    }

    fun replaceWith(other: NumberEndingUses) {
        counts.clear()
        other.counts.forEach { (kind, uses) -> counts[kind] = uses.toMutableMap() }
    }

    fun write(out: Appendable) {
        for ((kind, uses) in counts) {
            for ((ending, count) in uses) {
                out.appendLine(listOf(NUMBER_ENDING_ROW, kind, ending, count).joinToString("\t"))
            }
        }
    }

    fun read(fields: List<String>) {
        val count = fields.getOrNull(COUNT_COLUMN)?.toIntOrNull()?.takeIf { it > 0 } ?: return
        val kind = fields[1]
        val ending = fields[2]
        if (knownNumberEnding(kind, ending)) counts.getOrPut(kind, ::mutableMapOf)[ending] = count
    }
}

/** Counts an occurrence of [ending] after a number of [kind], as identified by [numberKindBefore]. */
fun PersonalWords.learnNumberEnding(kind: String, ending: String) = numberEndingUses.learn(kind, ending)

/** Takes back a use of [ending], as when the user immediately changes it. */
fun PersonalWords.unlearnNumberEnding(kind: String, ending: String) = numberEndingUses.unlearn(kind, ending)
