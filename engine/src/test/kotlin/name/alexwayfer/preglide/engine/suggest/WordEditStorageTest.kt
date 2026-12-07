package name.alexwayfer.preglide.engine.suggest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WordEditStorageTest {
    private val first = "000000000000000a0000000000000001"
    private val second = "00000000000000140000000000000001"

    private fun tsv(vararg fields: Any): String = fields.joinToString("\t")

    @Test
    fun aSnapshotUsesChainedEditsForWordsFieldStartsAndContexts() {
        val rows = listOf(
            tsv("w", "old", 4, 1), EDIT_BASE,
            tsv("e", second, "new", "latest", 0), tsv("e", first, "old", "new", 0),
            tsv("h", first, "", "old", 4, 1, 1), tsv("hs", first, "old", 1, 1, 0),
            tsv("h", first, "my old", "name", 1, 2, 0),
            tsv("bn", "my latest", "name", 1, 30),
        )
        val words = PersonalWords.read(rows.asSequence())
        val context = listOf("my", "latest")
        val snapshot = PersonalWords.snapshot(words, context)
        assertEquals(Learned("latest", 4, 1, 1), snapshot.learned("latest"))
        assertEquals(Learned("name", 2, 30), snapshot.after(context).single())
        assertEquals(ContextSeen(2, seen = true, withWord = true), snapshot.seen("name", context).last())
        assertEquals("latest", snapshot.allStarts().single().spelling)
        assertNull(snapshot.learned("old"))
    }

    @Test
    fun editsKeepYoDistinctAndIgnoreMalformedCommands() {
        val words = PersonalWords.read(sequenceOf(
            EDIT_BASE, tsv("e", first, "все", "Всё", 0), tsv("e", second, "Всё", "два слова", 0),
            tsv("e", "bad", "Всё", "лишнее", 0), tsv("e", second, "Всё", "лишнее", 2),
            tsv("h", first, "", "все", 3, 1), tsv("h", first, "", "всё", 1, 2), "h\t$first",
        ))
        assertNull(words.learned("все"))
        assertEquals(Learned("Всё", 4, 2), words.learned("всё"))
        assertFalse(buildString { words.write(this) }.contains(second))
    }
}
