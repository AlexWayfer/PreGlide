package name.alexwayfer.preglide.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlideHistoryTest {
    private val history = GlideHistory()

    @Test
    fun remembersUpToTheCapAndBringsWordsBackInReverseOrder() {
        for (index in 0..REMEMBERED_GLIDES) {
            val word = "w$index"
            val before = "prefix $word"
            history.remember(
                Glided(" $word", word, start = index * 10 + 1, alternatives = listOf("alt$index"), nextWords = true),
                before,
                end = index * 10 + 1 + word.length,
            )
        }

        val lastIndex = REMEMBERED_GLIDES
        history.backspacing(bringsBack = true)
        history.atCursor(lastIndex * 10 + 1 + "w$lastIndex".length)
        val restored = history.takeAt("prefix w$lastIndex")
        assertEquals("w$lastIndex", restored?.glided?.word)
        assertEquals(false, restored?.glided?.nextWords)
        assertEquals(true, restored?.glided?.broughtBack)

        // The oldest beyond REMEMBERED_GLIDES was dropped.
        history.backspacing(bringsBack = true)
        history.atCursor(1 + "w0".length)
        assertNull(history.takeAt("prefix w0"))
    }

    @Test
    fun turningOffTheSettingClearsRememberedGlides() {
        history.remember(Glided("привет", "привет", start = 0, alternatives = listOf("приват")), "привет", end = 6)
        history.backspacing(bringsBack = false)
        history.backspacing(bringsBack = true)

        assertNull(history.takeAt("привет"))
    }

    @Test
    fun deletedCharCountCountsMultiCharEmojiWhole() {
        assertEquals(1, deletedCharCount(""))
        assertEquals(1, deletedCharCount("привет "))
        assertEquals(2, deletedCharCount("привет 👋"))
        assertEquals(4, deletedCharCount("привет 👋🏻"))
    }
}
