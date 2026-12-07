package name.alexwayfer.preglide.ime

import android.text.InputType
import kotlinx.coroutines.CoroutineScope
import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlideStrokeTrace
import name.alexwayfer.preglide.engine.glide.GlideStrokeSeparators
import name.alexwayfer.preglide.engine.layout.KeyAction
import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.suggest.Dictionary
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.LearningPolicy
import name.alexwayfer.preglide.testDispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.asCoroutineDispatcher

class GlideTypingTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** A field that holds its text, with the cursor at its end. */
    private class Field : SuggestionField {
        var text = ""
        override var inputType = InputType.TYPE_CLASS_TEXT
        override val imeOptions = 0

        override fun textBeforeCursor(length: Int): CharSequence = text.takeLast(length)

        override fun textAfterCursor(length: Int): CharSequence = ""

        override fun replace(deleteBefore: Int, text: String, deleteAfter: Int) {
            this.text = this.text.dropLast(deleteBefore) + text
        }
    }

    private val field = Field()
    private val now = testDispatchers.now
    private val personal = PersonalData(PersonalStore { File(folder.root, "personal") }, CoroutineScope(now), now)

    // Lazy: the words load from the folder, which the rule makes only once the test starts.
    private val model by lazy {
        val dictionary = Dictionary.parse(sequenceOf("привет\t100000", "приват\t5000", "как\t50000"))
        LanguageModel(dictionary, personal = personal.load(personalName(Language.Russian)))
    }
    private val models = LanguageModels(CoroutineScope(now), now) { model }
    private val keyboard = KeyboardState()
    private val suggestions =
        WordSuggestions(keyboard, field, KeyboardWork(CoroutineScope(now), now), WordSources(models))
    private val learning = Learning(
        field,
        language = { Language.Russian },
        models = { suggestions.model(it) },
        emails = { null },
        personal = personal,
        clock = { 42 },
    ).apply { policy = { LearningPolicy(uses = 1) } }
    private var erasesWord = true
    /** How many glides ended, a word typed or not. */
    private var glided = 0
    /** The lines logged of glides read. */
    private val logged = mutableListOf<String>()
    /** The glided words told of, as typed, swapped or erased. */
    private val slips = mutableListOf<GlideSlip>()
    private val traces = mutableListOf<GlideStrokeTrace>()
    private val glideTyping = typing(now)

    /** Glide typing that reads in [readContext]. */
    private fun typing(readContext: CoroutineContext) = GlideTyping(
        keyboard,
        suggestions,
        learning,
        GlideContexts(CoroutineScope(now), readContext),
        GlideOptions(erasesWord = { erasesWord }, bringsBackWords = { true }),
        GlideHooks(
            log = { logged += it },
            recorded = { slips += it },
            afterGlide = { glided++ },
            clock = { 1_000L * slips.size },
            strokeRecorded = { trace, _ ->
                traces += trace
                "stroke-${traces.size}"
            },
        ),
    )

    /** Reads run when [runReads] runs them, as a background thread does later. */
    private val reads = ArrayDeque<Runnable>()
    private val later = Executor { reads.addLast(it) }.asCoroutineDispatcher()

    private fun runReads() {
        while (reads.isNotEmpty()) reads.removeFirst().run()
    }

    private fun reported() {
        learning.selectionChanged(field.text.length, field.text.length)
        suggestions.update()
    }

    private fun glide(word: String, typing: GlideTyping = glideTyping) {
        typing.glided(listOf(glideThrough(word)))
        reported()
    }

    @Test
    fun aGlideTypesItsWordLearnedAsChosenAndOffersTheOthers() {
        field.text = "Ну "
        reported()
        keyboard.shift = ShiftState.Once

        glide("привет")

        assertEquals("Ну Привет", field.text)
        assertEquals(1, model.personal.learned("привет")?.count)
        assertEquals(listOf("Привет", "Приват"), keyboard.suggestions)
        assertEquals(ShiftState.Off, keyboard.shift)
    }

    @Test
    fun theStripShowsTheWordsAsTheFingerGoesAndDropsAReadTheLiftOvertook() {
        val typing = typing(later)
        field.text = "ну "
        reported()

        typing.preview(listOf(glideThrough("привет")))
        // One read at a time: a second way waits for the first to be read.
        typing.preview(listOf(glideThrough("привет")))
        runReads()
        assertEquals(listOf("привет", "приват"), keyboard.suggestions)
        assertEquals("ну ", field.text)

        typing.preview(listOf(glideThrough("как")))
        typing.glided(listOf(glideThrough("привет")))
        runReads()
        reported()
        assertEquals("ну привет", field.text)
        assertEquals(listOf("привет", "приват"), keyboard.suggestions)
    }

    @Test
    fun theStripShowsTheWholePhraseUntilTheLiftIsRead() {
        val typing = typing(later)
        reported()
        keyboard.shift = ShiftState.Once
        val stroke = listOf(glideThrough("как"), glideThrough("привет"))
        keyboard.glideWordShift = GlideWordShift().apply { crossedSpace = true }

        typing.preview(stroke)
        runReads()
        assertEquals("Как привет", (stripContent(keyboard) as StripContent.GlidePhrase).text)
        assertEquals("", field.text)

        val trace = GlideStrokeTrace(
            listOf(KeyPoint(1f, 1f), KeyPoint(2f, 3.5f), KeyPoint(2f, 1f)),
            1.5f, listOf(0..0, 2..2), GlideStrokeSeparators(spaces = listOf(1..1)),
        )
        typing.glided(stroke, trace)
        assertEquals(listOf(trace), traces)
        assertTrue(slips.isEmpty())
        assertEquals("Как привет", keyboard.glidePhrase?.text)
        assertEquals(ShiftState.Off, keyboard.shownShift)
        runReads()
        reported()

        assertEquals("Как привет", field.text)
        assertEquals(listOf("stroke-1", "stroke-1"), slips.map { it.strokeId })
        assertNull(keyboard.glideWordShift)
        assertNull(keyboard.glidePhrase)
        assertEquals(listOf("привет", "приват"), keyboard.suggestions)
    }

    @Test
    fun cancelingThePhraseRestoresTheStripAndDiscardsAReadStillInFlight() {
        val typing = typing(later)
        reported()
        val stroke = listOf(glideThrough("как"), glideThrough("привет"))
        typing.preview(stroke)
        runReads()
        assertEquals("как привет", keyboard.glidePhrase?.text)

        typing.preview(stroke + glideThrough("как"))
        keyboard.shift = ShiftState.Once
        keyboard.glideWordShift = GlideWordShift().apply { crossedSpace = true }
        typing.cancelPreview()
        runReads()

        assertNull(keyboard.glidePhrase)
        assertEquals(StripContent.Empty, stripContent(keyboard))
        assertEquals("", field.text)
        assertEquals(ShiftState.Once, keyboard.shownShift)
    }

    @Test
    fun aGlidePreviewsPunctuationAndCapitalizesAfterAPeriod() {
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        reported()
        val layout = KeyboardLayout.of(Language.Russian)
        fun word(text: String, mark: Char? = null) = Glide(
            text.map { layout.places.getValue(it).center },
            punctuationAfter = mark,
        )
        val stroke = listOf(word("привет", ','), word("как", '.'), word("привет", '.'))

        glideTyping.preview(stroke)

        assertEquals("привет, как. Привет.", keyboard.glidePhrase?.text)
        assertEquals("", field.text)
        glideTyping.glided(stroke)

        assertEquals("привет, как. Привет.", field.text)
    }

    @Test
    fun aWordFromTheStripSwapsInForTheGlidedOneWithASpaceAndTheStripMovesOn() {
        reported()
        glide("привет")

        assertFalse(glideTyping.swap("как"))
        assertTrue(glideTyping.swap("приват"))
        reported()

        assertEquals("приват ", field.text)
        assertNull(model.personal.learned("привет"))
        assertEquals(1, model.personal.learned("приват")?.count)
        // The strip suggests the next word now, not the glide's.
        assertNull(suggestions.glides.last())
        assertFalse(glideTyping.swap("привет"))
    }

    @Test
    fun theGlidedWordFromTheStripGetsItsSpaceAndStaysLearned() {
        reported()
        glide("привет")

        assertTrue(glideTyping.swap("привет"))
        reported()

        assertEquals("привет ", field.text)
        assertEquals(1, model.personal.learned("привет")?.count)
        assertNull(suggestions.glides.last())
    }

    @Test
    fun eachGlidedWordIsToldAsItGoesInAndAgainWhenSwapped() {
        reported()
        glide("как")
        glide("привет")
        val glided = suggestions.glides.last()

        glideTyping.swap("приват")

        assertEquals(listOf("как", "привет", "приват"), slips.map { it.chosen })
        val slip = slips.last()
        assertEquals(2, slip.number)
        // When the glide typed its word, not when it was swapped.
        assertEquals(1_000L, slip.at)
        assertEquals(Language.Russian, slip.language)
        assertEquals("привет", slip.typed)
        assertEquals(listOf(glided?.word) + glided?.alternatives.orEmpty(), slip.offered)
    }

    @Test
    fun theGlidedWordItselfIsNoSwap() {
        reported()
        glide("привет")

        glideTyping.swap("привет")

        assertEquals(listOf("привет"), slips.map { it.chosen })
    }

    @Test
    fun aGlidedWordErasedWholeIsToldWithNothingChosen() {
        reported()
        glide("привет")

        glideTyping.beforeKey(KeyAction.Backspace)
        glideTyping.erase()

        assertEquals(listOf("привет", ""), slips.map { it.chosen })
        assertEquals(slips.first().number, slips.last().number)
    }

    @Test
    fun aBackspaceRightAfterErasesTheGlidedWordWholeWhileTheSettingIsOn() {
        field.text = "Ну "
        reported()
        glide("привет")

        glideTyping.beforeKey(KeyAction.Backspace)
        assertEquals(ShiftState.Off, glideTyping.erase())
        reported()

        assertEquals("Ну ", field.text)
        assertNull(model.personal.learned("привет"))

        glide("привет")
        erasesWord = false
        assertNull(glideTyping.erase())
    }

    @Test
    fun anotherKeyPutsTheGlidedWordPastSwappingButShiftDoesNot() {
        reported()
        glide("привет")

        assertTrue(glideTyping.beforeKey(KeyAction.Shift))
        assertTrue(suggestions.glides.last() != null)
        // Right after the glided word, for autocorrect to leave it be.
        assertTrue(glideTyping.beforeKey(KeyAction.Letter('к')))
        assertNull(suggestions.glides.last())
        assertFalse(glideTyping.swap("приват"))
        assertFalse(glideTyping.beforeKey(KeyAction.Letter('к')))
    }

    @Test
    fun aLetterRightAfterAGlidedWordGoesOnWithItAndOnlyTheWordItEndsUpIsLearned() {
        reported()
        glide("привет")

        for (char in "ы ") {
            glideTyping.beforeKey(KeyAction.Letter(char))
            learning.beforeTyping(char)
            learning.expectEdit(suggestions.ownSpace.type(char))
            reported()
        }

        assertEquals("приветы ", field.text)
        assertNull(model.personal.learned("привет"))
        assertEquals(1, model.personal.learned("приветы")?.count)
    }

    @Test
    fun aGlideInAFieldThatAsksForNoSuggestionsTypesItsWordAndOffersTheOthers() {
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        reported()

        glide("привет")

        assertEquals("привет", field.text)
        assertEquals(listOf("привет", "приват"), keyboard.suggestions)
    }

    @Test
    fun aGlideInAPasswordFieldTypesNothing() {
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        glide("привет")

        assertEquals("", field.text)
        // Still told of, so the shift follows the text either way.
        assertEquals(1, glided)
    }

    @Test
    fun whatTheUserDoesWhileTheGlideIsReadWaitsForItsWordAndReadsItOnce() {
        val typing = typing(later)
        reported()
        val done = mutableListOf<String>()

        glide("привет", typing)
        typing.afterGlides.whenRead { done += field.text }
        typing.afterGlides.whenRead { done += "after" }
        assertEquals(emptyList<String>(), done)

        runReads()
        assertEquals(listOf("привет", "after"), done)
        assertEquals(1, logged.size)
        // With no glide being read, at once.
        typing.afterGlides.whenRead { done += "now" }
        assertEquals("now", done.last())
    }

    @Test
    fun aGlideLiftedWhileTheOneBeforeIsReadGoesInAfterIt() {
        val typing = typing(later)
        reported()

        glide("привет", typing)
        glide("как", typing)
        runReads()

        assertEquals("привет как", field.text)
        assertEquals(2, glided)
    }

    @Test
    fun oneGlideTypesAndLearnsSeveralWordsInOrderAndOffersTheLastWordsAlternatives() {
        val typing = typing(later)
        reported()
        keyboard.shift = ShiftState.Once
        val seen = mutableListOf<String>()

        typing.glided(listOf(glideThrough("как"), glideThrough("привет")))
        typing.afterGlides.whenRead { seen += field.text }
        assertEquals("", field.text)
        runReads()
        reported()

        assertEquals(listOf("Как привет"), seen)
        assertEquals(listOf("Как", "привет"), slips.map { it.typed })
        assertEquals(1, model.personal.learned("как")?.count)
        assertEquals(1, model.personal.after(listOf("как")).firstOrNull { it.spelling == "привет" }?.count)
        assertEquals(listOf("привет", "приват"), keyboard.suggestions)
        assertEquals(1, glided)
        assertTrue(typing.swap("приват"))
        assertEquals("Как приват ", field.text)
    }

    @Test
    fun erasingAfterAContinuousGlideErasesItsLastWordAndSpace() {
        reported()
        glideTyping.glided(listOf(glideThrough("как"), glideThrough("привет")))

        glideTyping.beforeKey(KeyAction.Backspace)
        assertEquals(ShiftState.Off, glideTyping.erase())
        assertEquals("как", field.text)
        assertNull(model.personal.learned("привет"))
    }

    @Test
    fun leavingDuringAContinuousGlideReadDropsTheWholePhrase() {
        val typing = typing(later)
        reported()
        typing.glided(listOf(glideThrough("как"), glideThrough("привет")))
        typing.drop()
        runReads()

        assertEquals("", field.text)
        assertEquals(emptyList<GlideSlip>(), slips)
    }

    @Test
    fun leavingTheFieldDropsWhatWaitedForTheGlide() {
        val typing = typing(later)
        reported()
        var done = false

        glide("привет", typing)
        typing.afterGlides.whenRead { done = true }
        typing.drop()
        runReads()

        assertFalse(done)
        assertEquals("", field.text)
    }

    @Test
    fun eachReadOfALiftedGlideIsLoggedWithoutItsWordsButNoPreviewIs() {
        val typing = typing(later)
        reported()

        typing.preview(listOf(glideThrough("как")))
        runReads()
        assertEquals(emptyList<String>(), logged)

        glide("привет", typing)
        runReads()
        assertEquals(1, logged.size)
        assertTrue(logged.single().startsWith("Glide of "))
        assertFalse(logged.single().contains("привет"))
    }

    @Test
    fun aGlideReadLineTellsTheLengthAndTime() {
        assertEquals("Glide of 9 key widths read in 12 ms", glideReadLine(12_400_000, 8.6f))
        assertEquals("Glide of 3 key widths read in 0 ms", glideReadLine(300_000, 3.2f))
    }

    @Test
    fun aGlideReadInTheBackgroundGoesInWhenDoneUnlessTheFieldWasLeft() {
        val typing = typing(later)
        reported()

        glide("привет", typing)
        runReads()
        assertEquals("привет", field.text)

        glide("привет", typing)
        typing.drop()
        runReads()
        assertEquals("привет", field.text)
    }
}
