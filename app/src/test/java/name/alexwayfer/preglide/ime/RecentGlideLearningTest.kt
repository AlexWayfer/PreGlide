package name.alexwayfer.preglide.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentGlideLearningTest {
    private val bench = TypingBench()
    private val field = bench.field
    private val learner = bench.learner
    private val events = bench.events

    @Test
    fun correctingTheMiddleOfARecentPhraseMovesOnlyItsAffectedContextCounts() {
        learner.recentGlide.begin()
        listOf("это", "кот", "снова", "тут").forEach(bench::glide)
        learner.recentGlide.end()
        events.clear()

        field.moveTo(field.text.indexOf("кот") + "кот".length)
        field.backspace()
        field.type("д")
        field.moveTo(field.text.length)

        assertEquals("это код снова тут ", field.text)
        assertEquals(
            listOf(
                "-кот after это", "+код after это", "~снова: это кот → это код", "~тут: это кот снова → это код снова",
            ),
            events,
        )
    }

    @Test
    fun takingBackThreeWordsOfARecentPhraseKeepsTheFirstWordLearned() {
        learner.recentGlide.begin()
        listOf("это", "кот", "снова", "тут").forEach(bench::glide)
        learner.recentGlide.end()
        events.clear()

        val from = field.text.indexOf("кот")
        val before = FieldSelection(field.text, field.text.length, field.text.length)
        field.replace(field.cursor - from, "")
        learner.recentGlide.erasedWords(before, from)

        assertEquals("это ", field.text)
        assertEquals(listOf("-тут after это кот снова", "-снова after это кот", "-кот after это"), events)
    }

    @Test
    fun swipingAfterASelectionCorrectionStillFindsWordsAtTheirNewPositions() {
        learner.recentGlide.track(4) { listOf("это", "кот", "снова", "тут").forEach(bench::glide) }
        val cat = field.text.indexOf("кот")
        field.replaceSelection(cat, cat + "кот".length, "котёнок")
        field.moveTo(field.text.length)
        events.clear()

        val from = field.text.indexOf("снова")
        val before = FieldSelection(field.text, field.cursor, field.cursor)
        field.replace(field.cursor - from, "")
        learner.recentGlide.erasedWords(before, from)

        assertEquals("это котёнок ", field.text)
        assertEquals(listOf("-тут after это котёнок снова", "-снова after это котёнок"), events)
    }
}
