package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.layout.withEmojiKey
import name.alexwayfer.preglide.engine.suggest.Dictionary
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class GlideWordPathsTest {
    private val layout = KeyboardLayout.of(Language.English)
    private val first = listOf(center('h'), center('i'))
    private val second = listOf(center('t'), center('h'), center('e'))
    private val third = listOf(center('o'), center('n'))
    private val space = KeyPoint(5f, 3.5f)
    private val edge = KeyPoint(5f, 3.1f)
    private val russian = KeyboardLayout.of(Language.Russian)
    private val pronouns = LanguageModel(Dictionary.parse(sequenceOf("я\t16654448", "ям\t2326")))

    @Test
    fun dividesAtEachVisitToTheSpaceBarAndDropsTheConnectorPoints() {
        val path = first + edge + space + space + edge + second + space + third

        assertEquals(listOf(first, second, third), wordPaths(path, layout))
    }

    @Test
    fun aDeepCommaSeparatesWordsAndAPeriodCanEndTheGlide() {
        val path = first + center(',') + second + center('.')
        val stroke = glideStrokeThroughSpace(path, layout, rowHeight = 1.5f, trace = true)

        assertEquals(listOf(',', '.'), stroke.words.map { it.punctuationAfter })
        assertEquals(mapOf(2..2 to ',', path.lastIndex..path.lastIndex to '.'), stroke.trace?.separators?.punctuation)
        assertEquals(',', glideOfTrace(glideTrace(stroke.words.first())).punctuationAfter)
    }

    @Test
    fun punctuationAtTheTopOrSidesOfTheKeyDoesNotSplitAGlide() {
        val comma = center(',')
        val period = center('.')
        val path = first + comma.copy(y = 3.41f) + second + period.copy(x = period.x + 0.4f) + third
        val stroke = glideStrokeThroughSpace(path, layout, rowHeight = 1.5f)

        assertEquals(1, stroke.words.size)
        assertNull(stroke.words.single().punctuationAfter)
    }

    @Test
    fun liftingOutsideThePunctuationKeyDoesNotInsertTheMark() {
        val stroke = glideStrokeThroughSpace(first + center('.') + KeyPoint(0f, 4.1f), layout, rowHeight = 1.5f)

        assertNull(stroke.words.single().punctuationAfter)
    }

    @Test
    fun removesTheStraightApproachAndExitEvenWhereTheyCrossLetterRows() {
        val path = first + KeyPoint(6.67f, 1.5f) + KeyPoint(5.83f, 2.5f) + space +
            KeyPoint(4.83f, 2.5f) + KeyPoint(4.67f, 1.5f) + second

        assertEquals(listOf(first, second), wordPaths(path, layout))
    }

    @Test
    fun aTracedStrokeKeepsTheRawSamplesTheSpaceVisitAndTheActualCuts() {
        val path = first + KeyPoint(6.67f, 1.5f) + KeyPoint(5.83f, 2.5f) + space + space +
            KeyPoint(4.83f, 2.5f) + KeyPoint(4.67f, 1.5f) + second

        val stroke = glideStrokeThroughSpace(path, layout, rowHeight = 1.5f, trace = true)
        val trace = checkNotNull(stroke.trace)

        assertEquals(path, trace.points)
        assertEquals(1.5f, trace.rowHeight)
        assertEquals(listOf(0..1, 8..10), trace.cuts)
        assertEquals(listOf(4..5), trace.separators.spaces)
        assertEquals(
            listOf(GlideSpaceVisit(4..5, 0.5f, null, GlideSpaceConfirmation.Untimed)),
            trace.separators.spaceVisits,
        )
        val untraced = glideStrokeThroughSpace(path, layout, rowHeight = 1.5f)
        assertNull(untraced.trace)
        assertEquals(untraced.words.map(::glideTrace), stroke.words.map(::glideTrace))
    }

    @Test
    fun aTracedStrokeEndingOnSpaceKeepsTheWholeUnsplitPath() {
        val path = first + space
        val trace = checkNotNull(glideStrokeThroughSpace(path, layout, rowHeight = 1.5f, trace = true).trace)

        assertEquals(listOf(path.indices), trace.cuts)
        assertEquals(listOf(2..2), trace.separators.spaces)
    }

    @Test
    fun aShallowSpaceVisitNeedsAHundredMillisecondHold() {
        val grazed = space.copy(y = 3.49f)
        val path = first + grazed + grazed + second
        val short = listOf(0L, 10L, 20L, 119L, 130L, 140L, 150L)
        val held = listOf(0L, 10L, 20L, 120L, 130L, 140L, 150L)

        assertEquals(1, glideStrokeThroughSpace(path, layout, 1.5f, sampleTimes = short).words.size)
        val stroke = glideStrokeThroughSpace(path, layout, 1.5f, trace = true, sampleTimes = held)
        assertEquals(2, stroke.words.size)
        assertEquals(held, stroke.trace?.sampleTimes)
        assertEquals(
            listOf(GlideSpaceVisit(2..3, grazed.y - 3, 100.milliseconds, GlideSpaceConfirmation.Hold)),
            stroke.trace?.separators?.spaceVisits,
        )
    }

    @Test
    fun briefDipsIntoTheMiddleOfSpaceKeepOneWord() {
        val dips = listOf(3.576f to 78L, 3.645f to 55L)
        for ((depth, duration) in dips) {
            val path = first + listOf(space.copy(y = 3.41f), space.copy(y = depth), space.copy(y = 3.43f)) + second
            val times = listOf(0L, 10L, 20L, 50L, 20L + duration, 110L, 120L, 130L)

            val stroke = glideStrokeThroughSpace(path, layout, 1.5f, trace = true, sampleTimes = times)

            assertEquals(1, stroke.words.size)
            assertEquals(emptyList<IntRange>(), stroke.trace?.separators?.spaces)
            assertEquals(
                listOf(GlideSpaceVisit(2..4, depth - 3, duration.milliseconds, null)),
                stroke.trace?.separators?.spaceVisits,
            )
        }
    }

    @Test
    fun aDeepSpaceVisitStillSplitsWithoutWaiting() {
        val deep = space.copy(y = 3.7f)
        val path = first + deep + second
        val stroke = glideStrokeThroughSpace(path, layout, 1.5f, trace = true, sampleTimes = List(path.size) { 0L })

        assertEquals(2, stroke.words.size)
        assertEquals(
            listOf(GlideSpaceVisit(2..2, deep.y - 3, 0.milliseconds, GlideSpaceConfirmation.Depth)),
            stroke.trace?.separators?.spaceVisits,
        )
    }

    @Test
    fun aFinalSpaceVisitPreservesTheLastWordsSamplesAboveItsDeepZone() {
        val ending = listOf(KeyPoint(5f, 3.12f), KeyPoint(6f, 3.17f), KeyPoint(6.45f, 3.03f))
        val path = first + space + second + ending + KeyPoint(6.45f, 3.5f) + KeyPoint(6.45f, 4.1f)
        val stroke = glideStrokeThroughSpace(path, layout, rowHeight = 1.5f, trace = true)
        val trace = checkNotNull(stroke.trace)

        assertEquals(listOf(0..1, 3..8), trace.cuts)
        assertEquals(listOf(2..2, 9..9), trace.separators.spaces)
        assertEquals(second + ending, wordPaths(path, layout).last())
    }

    @Test
    fun followsACurvedConnectorToTheTurnAtTheFirstLetter() {
        val approach = listOf(
            KeyPoint(6.7f, 2.7f), KeyPoint(7f, 2.2f), KeyPoint(7.4f, 1.7f), KeyPoint(7.8f, 1.2f),
            KeyPoint(8.2f, 0.75f), KeyPoint(8.6f, 0.55f), KeyPoint(9f, 0.4f),
        )
        val word = listOf(
            KeyPoint(9.4f, 0.35f), KeyPoint(9f, 0.25f), KeyPoint(8.6f, 0.2f),
            KeyPoint(5.5f, 0.5f), KeyPoint(3.5f, 1.5f), KeyPoint(9.3f, 2.5f),
        )
        val path = first + KeyPoint(6.1f, 3.5f) + approach + word
        val paths = wordPaths(path, russian)

        assertEquals(2, paths.size)
        val connectorEnd = paths.last().first()
        assertTrue(connectorEnd.x >= 9f && connectorEnd.y < 1f)
        assertEquals(word.drop(1), paths.last().takeLast(word.size - 1))
    }

    @Test
    fun anEarlyStartCanReadNowAfterSpaceEvenWhenTheFirstLetterHasNoSharpTurn() {
        val firstWord = listOf('п', 'р', 'о').map { russian.places.getValue(it).center }
        // The second word starts near the edge of the bottom row and continues toward e without a sharp turn.
        val path = firstWord + listOf(
            KeyPoint(5.93f, 3.43f), KeyPoint(5.84f, 3.07f), KeyPoint(5.81f, 2.89f), KeyPoint(5.69f, 2.60f),
            KeyPoint(5.52f, 2.28f), KeyPoint(5.31f, 2.00f), KeyPoint(5.05f, 1.75f), KeyPoint(4.80f, 1.31f),
            KeyPoint(4.49f, 0.85f), KeyPoint(4.24f, 0.63f), KeyPoint(4.06f, 0.45f), KeyPoint(4.10f, 0.33f),
            KeyPoint(4.28f, 0.40f), KeyPoint(4.41f, 0.58f), KeyPoint(4.39f, 0.97f), KeyPoint(4.32f, 1.46f),
            KeyPoint(4.34f, 1.77f), KeyPoint(4.40f, 1.83f), KeyPoint(4.45f, 1.64f), KeyPoint(4.52f, 0.90f),
            KeyPoint(4.55f, 0.51f), KeyPoint(4.60f, 0.54f), KeyPoint(4.90f, 0.95f), KeyPoint(5.27f, 1.58f),
            KeyPoint(5.86f, 1.95f), KeyPoint(6.91f, 2.26f), KeyPoint(7.23f, 2.40f), KeyPoint(7.41f, 2.67f),
            KeyPoint(7.71f, 2.83f), KeyPoint(7.75f, 2.86f), KeyPoint(7.68f, 3.02f), KeyPoint(7.41f, 3.45f),
        )
        val model = LanguageModel(Dictionary.parse(sequenceOf("теперь\t943423", "еперь\t1367")))
        val rowHeight = 1.483f
        val stroke = glideStrokeThroughSpace(path, russian, rowHeight, trace = true)
        val last = stroke.words.last()
        val cut = checkNotNull(stroke.trace).cuts.last()
        val trimmed = Glide(path.subList(cut.first, cut.last + 1), rowHeight)

        assertEquals(listOf("еперь"), glidedWords(model, russian, trimmed, 2))
        val scored = glidedScores(model, russian, last, 2)
        assertEquals(scored.toString(), "теперь", scored.firstOrNull()?.word)
        assertEquals(listOf("теперь"), glidedWords(model, russian, glideOfTrace(glideTrace(last)), 1))
    }

    @Test
    fun aTurnBackToSpaceCanLeaveJustOneLetterBetweenBreaks() {
        val letter = center('a')
        val bridge = listOf(KeyPoint(3.5f, 2.75f), KeyPoint(2.5f, 2.25f))
        val path = first + space + bridge + letter + bridge.reversed() + space + second

        assertEquals(listOf(first, listOf(letter), second), wordPaths(path, layout))
    }

    @Test
    fun aLaterEndCanReadPryamWhenTheConnectorFollowsTheLastLetterRow() {
        val path = listOf(
            KeyPoint(5.93f, 3.43f), KeyPoint(5.21f, 2.45f), KeyPoint(4.67f, 1.83f), KeyPoint(4.35f, 1.56f),
            KeyPoint(4.38f, 1.48f), KeyPoint(5.05f, 1.37f), KeyPoint(5.74f, 1.41f), KeyPoint(6.04f, 1.62f),
            KeyPoint(5.21f, 2.09f), KeyPoint(4.07f, 2.41f), KeyPoint(2.90f, 2.54f), KeyPoint(2.01f, 2.57f),
            KeyPoint(1.68f, 2.55f), KeyPoint(1.74f, 2.63f), KeyPoint(1.92f, 2.72f), KeyPoint(2.38f, 2.84f),
            KeyPoint(3.08f, 2.87f), KeyPoint(3.77f, 2.85f), KeyPoint(4.11f, 2.83f), KeyPoint(4.19f, 2.78f),
            KeyPoint(4.36f, 2.86f), KeyPoint(4.55f, 2.91f), KeyPoint(4.64f, 2.95f), KeyPoint(4.75f, 3.05f),
            KeyPoint(4.97f, 3.32f), KeyPoint(5.55f, 3.82f), KeyPoint(6.21f, 4.31f),
        )
        val before = listOf('э', 'т', 'о').map { russian.places.getValue(it).center }
        val after = listOf('х', 'о', 'р').map { russian.places.getValue(it).center }
        val model = LanguageModel(Dictionary.parse(sequenceOf("прям\t24682", "моя\t535495")))
        val glide = glideStrokeThroughSpace(before + path + after, russian, rowHeight = 1.483f).words[1]

        val scored = glidedScores(model, russian, glide, 2)
        assertEquals(scored.toString(), "прям", scored.firstOrNull()?.word)
        assertEquals(listOf("прям"), glidedWords(model, russian, glideOfTrace(glideTrace(glide)), 1))
    }

    @Test
    fun theFirstLetterCanBeAWordWhenTheTailContinuesTowardSpace() {
        val tail = listOf(
            KeyPoint(1.4f, 2.63f), KeyPoint(1.9f, 2.5f), KeyPoint(2.46f, 2.48f),
            KeyPoint(2.84f, 2.56f), KeyPoint(3.37f, 2.68f), KeyPoint(3.84f, 2.82f), KeyPoint(4.12f, 2.99f),
        )
        val stroke = tail + KeyPoint(4.65f, 3.5f) + second
        val glides = glideStrokeThroughSpace(stroke, russian, rowHeight = 1.483f).words

        assertEquals(listOf("я", "ям"), glidedWords(pronouns, russian, glides.first(), 2))
        assertEquals(listOf("я", "ям"), glidedWords(pronouns, russian, glideOfTrace(glideTrace(glides.first())), 2))
        assertEquals(listOf("ям", "я"), glidedWords(pronouns, russian, Glide(tail, rowHeight = 1.483f), 2))
    }

    @Test
    fun aClearTurnFromTheLastLetterToSpacePreservesBothLetters() {
        val letters = listOf('я', 'м').map { russian.places.getValue(it).center }
        val stroke = letters + KeyPoint(letters.last().x, 3.5f) + second

        val glides = glideStrokeThroughSpace(stroke, russian, rowHeight = 1.483f).words

        assertEquals(listOf("ям", "я"), glidedWords(pronouns, russian, glides.first(), 2))
    }

    @Test
    fun aHeldLetterStaysInTheWordEvenOnAStraightApproachToSpace() {
        val e = russian.places.getValue('е').center
        val m = russian.places.getValue('м').center.copy(y = 2.95f)
        val path = listOf(KeyPoint(8f, e.y), e, m.copy(y = 1.5f), m, m, m.copy(y = 3.7f)) + second
        val crossing = listOf(0L, 30L, 60L, 90L, 100L, 130L, 160L, 190L, 220L)
        val held = crossing.mapIndexed { index, time -> if (index >= 4) time + 150L else time }

        val briefWord = glideWordPaths(path, russian, crossing).first().range
        val heldWord = glideWordPaths(path, russian, held).first().range

        assertEquals(0..1, briefWord)
        assertEquals(0..4, heldWord)
    }

    @Test
    fun aPauseOnASidewaysConnectorDoesNotExtendTheWord() {
        val e = russian.places.getValue('е').center
        val i = russian.places.getValue('и').center.copy(y = 2.95f)
        val path = listOf(KeyPoint(8f, e.y), e, i.copy(y = 1.5f), i, i, i.copy(y = 3.7f)) + second
        val held = listOf(0L, 30L, 60L, 90L, 250L, 280L, 310L, 340L, 370L)

        val untimed = glideWordPaths(path, russian).map { it.range }
        assertEquals(untimed, glideWordPaths(path, russian, held).map { it.range })
    }

    @Test
    fun aHeldFirstLetterAfterSpaceSurvivesASweepAlongItsRow() {
        val path = listOf(
            KeyPoint(5.7f, 1.5f), KeyPoint(5.80384f, 3.45209f), KeyPoint(5.80384f, 3.45209f),
            KeyPoint(5.63922f, 2.98444f), KeyPoint(5.86976f, 2.05208f), KeyPoint(5.85684f, 1.99609f),
            KeyPoint(5.25075f, 1.43403f), KeyPoint(5.00459f, 1.29792f), KeyPoint(4.95743f, 1.27066f),
            KeyPoint(1.81788f, 1.35695f), KeyPoint(7.90198f, 2.39250f),
        )
        val times = listOf(0L, 50L, 150L, 184L, 247L, 251L, 314L, 330L, 334L, 506L, 851L)

        assertEquals(5, glideWordPaths(path, russian, times).last().range.first)
    }

    @Test
    fun aSpaceVisitSplitsOnlyAfterReachingFortyPercentOfTheKey() {
        val path = first + KeyPoint(space.x, 3.384f) + second

        assertEquals(listOf(path), wordPaths(path, layout))
        assertEquals(2, wordPaths(first + KeyPoint(space.x, 3.4f) + second, layout).size)
    }

    @Test
    fun startingOrLiftingOnSpaceDoesNotCreateAnotherWord() {
        val path = listOf(space) + first + space

        assertEquals(listOf(path), wordPaths(path, layout))
        assertEquals(listOf(first, second), wordPaths(first + space + second + space, layout))
    }

    @Test
    fun theEmojiKeyMovesTheSpaceBarsLeftEdge() {
        val besideSpace = KeyPoint(2.6f, 3.5f)
        val path = first + besideSpace + second
        val withEmoji = layout.copy(rows = layout.rows.dropLast(1) + listOf(withEmojiKey(layout.rows.last())))

        assertEquals(listOf(first, second), wordPaths(path, layout))
        assertEquals(listOf(path), wordPaths(path, withEmoji))
        val comma = withEmoji.places.getValue(',').center
        val punctuated = glideStrokeThroughSpace(first + comma + second, withEmoji, rowHeight = 1.5f)
        assertEquals(listOf(',', null), punctuated.words.map { it.punctuationAfter })
    }

    private fun center(char: Char): KeyPoint = layout.places.getValue(char).center

    private fun wordPaths(points: List<KeyPoint>, keyboard: KeyboardLayout): List<List<KeyPoint>> =
        glideWordPaths(points, keyboard).map { points.subList(it.range.first, it.range.last + 1) }
}
