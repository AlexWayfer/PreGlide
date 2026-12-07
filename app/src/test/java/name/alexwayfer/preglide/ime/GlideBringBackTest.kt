package name.alexwayfer.preglide.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.CoroutineScope
import name.alexwayfer.preglide.engine.layout.KeyAction
import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.suggest.Dictionary
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.LearningPolicy
import name.alexwayfer.preglide.testDispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GlideBringBackTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bench = KeyboardBench { folder.root }
    private val field = bench.field
    private val keyboard = bench.keyboard

    @Before
    fun startTheField() {
        bench.session.start(field.inputType, 0, 0)
    }

    @Test
    fun backspacingThroughAFinishedTypedWordBringsBackTheGlidesWordsAndSwapsCleanly() {
        bench.type("ну ")
        bench.glide("привет")
        val offered = keyboard.suggestions
        bench.type("как ")

        repeat(" как ".length) { bench.press(KeyAction.Backspace) }

        assertEquals("Ну привет", field.text)
        assertEquals(offered, keyboard.suggestions)
        bench.typing.chose("приват")
        bench.reported()
        assertEquals("Ну приват ", field.text)
        assertNull(bench.model.personal.learned("привет"))
        assertEquals(1, bench.model.personal.learned("приват")?.count)
    }

    @Test
    fun backspacingThroughAChosenNextWordBringsBackTheGlidesWords() {
        bench.model.personal.learnNext("как", listOf("привет"), 0)
        bench.type("ну ")
        bench.glideStrip = GlideStrip.NextWords
        bench.glide("привет")
        bench.typing.chose("как")
        bench.reported()
        assertEquals("Ну привет как ", field.text)

        repeat(" как ".length) { bench.press(KeyAction.Backspace) }

        assertEquals("Ну привет", field.text)
        assertEquals(listOf("привет", "приват", "ну"), keyboard.suggestions)
        bench.typing.chose("приват")
        bench.reported()
        assertEquals("Ну приват ", field.text)
        assertNull(bench.model.personal.learned("привет"))
        assertEquals(1, bench.model.personal.learned("приват")?.count)
    }

    @Test
    fun erasingASecondGlidedWordBringsBackTheFirstGlidesWordsAndRecordsItsSlip() {
        val slips = mutableListOf<GlideSlip>()
        val now = testDispatchers.now
        val personal = PersonalData(PersonalStore { File(folder.root, "slips") }, CoroutineScope(now), now)
        val dictionary = Dictionary.parse(sequenceOf("привет\t100000", "приват\t5000", "как\t50000"))
        val model = LanguageModel(dictionary, personal = personal.load(personalName(Language.Russian)))
        val models = LanguageModels(CoroutineScope(now), now) { model }
        val state = KeyboardState()
        val localField = KeyboardBench.Field()
        val suggestions = WordSuggestions(
            state, localField, KeyboardWork(CoroutineScope(now), now), WordSources(models),
        )
        val learning = Learning(
            localField,
            language = { Language.Russian },
            models = suggestions::model,
            emails = { null },
            personal = personal,
            clock = { 42 },
        ).apply { policy = { LearningPolicy(uses = 1) } }
        val glideTyping = GlideTyping(
            state,
            suggestions,
            learning,
            GlideContexts(CoroutineScope(now), now),
            GlideOptions(erasesWord = { true }, bringsBackWords = { true }),
            GlideHooks(log = {}, recorded = { slips += it }, clock = { 100L * slips.size }),
        )
        val output = object : KeyOutput by bench.output {
            override fun delete() {
                localField.text = localField.text.dropLast(1)
            }
        }
        val removal = WordRemoval(localField, { Language.Russian }, suggestions::model, { null }, personal)
        val typing = KeyTyping(state, suggestions, learning, glideTyping, removal, output)
        val session = FieldSession(
            state, suggestions, learning, glideTyping, typing::autoCapitalize, CoroutineScope(now),
        )
        session.start(localField.inputType, 0, 0)

        glideTyping.glided(listOf(glideThrough("привет")))
        session.selectionChanged(localField.text.length, localField.text.length)
        val offered = state.suggestions
        glideTyping.glided(listOf(glideThrough("как")))
        session.selectionChanged(localField.text.length, localField.text.length)
        assertEquals("Привет как", localField.text)

        typing.key(KeyAction.Backspace, longPress = false, tap = null)
        session.selectionChanged(localField.text.length, localField.text.length)
        assertEquals("Привет", localField.text)
        assertEquals(offered, state.suggestions)

        typing.chose("Приват")
        session.selectionChanged(localField.text.length, localField.text.length)
        assertEquals("Приват ", localField.text)
        assertNull(model.personal.learned("привет"))
        assertEquals(1, model.personal.learned("приват")?.count)
        assertEquals(1, slips.last().number)
        assertEquals("Привет", slips.last().typed)
        assertEquals("Приват", slips.last().chosen)
    }

    @Test
    fun erasingTheSecondWordOfAContinuousGlideBringsBackTheFirstWordsVariants() {
        bench.glideTyping.glided(listOf(glideThrough("привет"), glideThrough("как")))
        bench.reported()
        assertEquals("Привет как", field.text)

        bench.press(KeyAction.Backspace)
        assertEquals("Привет", field.text)
        assertEquals(listOf("Привет", "Приват"), keyboard.suggestions)

        // Brought back, the next backspace fixes its end rather than erasing the first word whole.
        bench.press(KeyAction.Backspace)
        assertEquals("Приве", field.text)
    }

    @Test
    fun swipingFromBackspaceThroughTheNextWordKeepsTheGlideEvenWithDelayedSelectionReports() {
        bench.session.start(field.inputType, 0, 0)
        bench.type("ну ")
        bench.glide("привет")
        val offered = keyboard.suggestions
        bench.type("как ")
        assertEquals("Ну привет как ", field.text)

        val pendingReports = mutableListOf<Pair<Int, Int>>()
        val wordField = object : WordField {
            override fun canDelete() = field.text.isNotEmpty()
            override fun selection(length: Int) =
                FieldSelection(field.text.takeLast(length), field.text.length, field.text.length)

            override fun select(start: Int, end: Int) {
                bench.learning.expectations.expectSelection(start, end)
                pendingReports += start to end
            }

            override fun eraseSelection(): Boolean {
                val (start, end) = pendingReports.last()
                field.text = field.text.removeRange(start, end)
                pendingReports += start to start
                return true
            }
        }
        val erasing = WordErasing(
            wordField,
            beforeSelecting = bench.typing::beforeSelectingWords,
            afterErasing = bench.typing::afterErasingWords,
            afterSelecting = bench.typing::afterSelectingWords,
        )
        erasing.startSwipe()
        erasing.select(1)
        erasing.endSwipe(lifted = true)
        // Android reports the swipe's selection and commit after afterSelectingWords already cleared selectingWords.
        for ((start, end) in pendingReports) bench.session.selectionChanged(start, end)

        assertEquals("Ну привет ", field.text)
        assertNull(bench.suggestions.glides.last())

        bench.press(KeyAction.Backspace)
        assertEquals("Ну привет", field.text)
        assertEquals(offered, keyboard.suggestions)
        bench.typing.chose("приват")
        bench.reported()
        assertNull(bench.model.personal.learned("привет"))
        assertEquals(1, bench.model.personal.learned("приват")?.count)
    }

    @Test
    fun swipingPastTheGlidedWordForgetsItEvenWhenTheSameWordIsTypedAgain() {
        bench.session.start(field.inputType, 0, 0)
        bench.type("ну ")
        bench.glide("привет")
        bench.type("как")
        val before = FieldSelection(field.text, field.text.length, field.text.length)
        field.text = "Ну "
        bench.typing.afterErasingWords(before, start = 3)
        bench.reported()

        bench.type("привет ")
        bench.press(KeyAction.Backspace)

        assertEquals("Ну привет", field.text)
        assertNull(bench.suggestions.glides.last())
    }

    @Test
    fun typingOnAgainRemembersABroughtBackGlideWhileEditingInsideItForgetsIt() {
        bench.type("ну ")
        bench.glide("привет")
        val offered = keyboard.suggestions
        bench.type("к")
        repeat(2) { bench.press(KeyAction.Backspace) }
        assertEquals(offered, keyboard.suggestions)

        bench.type(" м")
        repeat(2) { bench.press(KeyAction.Backspace) }
        assertEquals(offered, keyboard.suggestions)

        bench.press(KeyAction.Backspace)
        assertEquals("Ну приве", field.text)
        bench.type("т ")
        bench.press(KeyAction.Backspace)
        assertEquals("Ну привет", field.text)
        assertNull(bench.suggestions.glides.last())
    }

    @Test
    fun backspacingThroughAStripEmojiBringsBackTheGlidesWords() {
        bench.glideStrip = GlideStrip.NextWords
        bench.glide("привет")
        bench.emojiChoice.choose("👋")
        bench.reported()
        assertEquals("Привет 👋 ", field.text)

        // Space, then the two-char emoji grapheme as Android's delete key erases it, then the leading space.
        bench.press(KeyAction.Backspace)
        bench.typing.key(KeyAction.Backspace, longPress = false, tap = null)
        field.text = "Привет "
        bench.reported()
        bench.press(KeyAction.Backspace)

        assertEquals("Привет", field.text)
        assertEquals(listOf("Привет", "Приват"), keyboard.suggestions)
    }

    @Test
    fun swappingAGlideBroughtBackThroughAMarkUnlearnsItAndLearnsTheReplacement() {
        bench.type("ну ")
        bench.glide("привет")
        bench.type(",")
        bench.press(KeyAction.Backspace)

        bench.typing.chose("приват")
        bench.reported()

        assertEquals("Ну приват ", field.text)
        assertNull(bench.model.personal.learned("привет"))
        assertEquals(1, bench.model.personal.learned("приват")?.count)
    }

    @Test
    fun anEditorActionForgetsRememberedGlidesWhileANewLineKeepsThem() {
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        bench.glide("привет")
        val offered = keyboard.suggestions
        bench.press(KeyAction.Enter)
        assertEquals("Привет\n", field.text)

        bench.press(KeyAction.Backspace)
        assertEquals("Привет", field.text)
        assertEquals(offered, keyboard.suggestions)

        field.imeOptions = EditorInfo.IME_ACTION_SEND
        bench.type(" ")
        bench.press(KeyAction.Enter)
        bench.press(KeyAction.Backspace)
        assertNull(bench.suggestions.glides.last())
    }

    @Test
    fun typingLettersAfterDeletingTheSpaceBehindAGlidedWordJoinsThemToTheWord() {
        bench.glide("привет")
        bench.type(" ")
        bench.press(KeyAction.Backspace)
        assertEquals("Привет", field.text)

        bench.type("ик")
        assertEquals("Приветик", field.text)
    }

    @Test
    fun deletingAnAutoInsertedSpaceAfterAGlideLetsTheNextLettersJoinTheWord() {
        bench.glide("привет")
        bench.type("и")
        assertEquals("Привет и", field.text)

        repeat(2) { bench.press(KeyAction.Backspace) }
        assertEquals("Привет", field.text)

        bench.type("ик")
        assertEquals("Приветик", field.text)
    }
}
