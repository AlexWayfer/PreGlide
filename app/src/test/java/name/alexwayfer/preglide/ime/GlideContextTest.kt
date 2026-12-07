package name.alexwayfer.preglide.ime

import android.text.InputType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import name.alexwayfer.preglide.engine.glide.glidedScores
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.predict.Vocabulary
import name.alexwayfer.preglide.engine.suggest.Dictionary
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.LearningPolicy
import name.alexwayfer.preglide.engine.suggest.predictionOver
import name.alexwayfer.preglide.testDispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executor

class GlideContextTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** A field that holds its text, with the cursor at its end. */
    private class Field(var text: String) : SuggestionField {
        override val inputType = InputType.TYPE_CLASS_TEXT
        override val imeOptions = 0

        override fun textBeforeCursor(length: Int): CharSequence = text.takeLast(length)

        override fun textAfterCursor(length: Int): CharSequence = ""

        override fun replace(deleteBefore: Int, text: String, deleteAfter: Int) {
            this.text = this.text.dropLast(deleteBefore) + text
        }
    }

    private val now = testDispatchers.now

    // п, р and о are neighbors in a row: про glides as по does, and по, more frequent, wins without the context.
    private val dictionary = Dictionary.parse(sequenceOf("по\t100", "про\t50", "мама\t30", "ко\t100", "кот\t80"))
    private val vocabulary = Vocabulary(listOf("по", "про", "мама", "ко", "кот"))
    private val po = Vocabulary.FIXED.size
    private val pro = po + 1
    private val mama = pro + 1
    private val ko = mama + 1
    private val kot = ko + 1
    private var usePrediction = true
    private var preferred: (IntArray) -> Int = { pro }
    private var confidence: (IntArray) -> Float = { 9f }
    private val predictedFor = mutableListOf<List<Int>>()
    private val finalReads = mutableListOf<String>()
    private val predictions = PredictionModels(CoroutineScope(now), now) { _, over ->
        predictionOver(over, vocabulary, 4) { context ->
            predictedFor += context.toList()
            val best = preferred(context)
            FloatArray(vocabulary.size) { token -> if (token == best) confidence(context) else 0f }
        }
    }

    /** Runs of the prediction model, done when [runPredictions] runs them, as a background thread does later. */
    private val runs = ArrayDeque<Runnable>()
    private val later = Executor { runs.addLast(it) }.asCoroutineDispatcher()

    private fun runPredictions() {
        while (runs.isNotEmpty()) runs.removeFirst().run()
    }

    private val field = Field("Думаю ")
    private val keyboard = KeyboardState()
    private val models = LanguageModels(CoroutineScope(now), now) { LanguageModel(dictionary) }
    private val sources = WordSources(models, prediction = {
        ContextPrediction(predictions, { usePrediction }, CoroutineScope(now), later, it, timed = {})
    })
    private val suggestions = WordSuggestions(keyboard, field, KeyboardWork(CoroutineScope(now), now), sources)
    private val personal by lazy {
        PersonalData(PersonalStore { File(folder.root, "personal") }, CoroutineScope(now), now)
    }

    // Lazy: the user's words live in the folder, which the rule makes only once the test starts.
    private val typing by lazy {
        GlideTyping(
            keyboard,
            suggestions,
            learning(),
            GlideContexts(CoroutineScope(now), now),
            GlideOptions(erasesWord = { true }, bringsBackWords = { true }),
            GlideHooks(log = { finalReads += it }),
        )
    }

    private fun learning() =
        Learning(field, { Language.Russian }, { suggestions.model(it) }, { null }, personal, clock = { 0 }).apply {
            policy = { LearningPolicy(uses = 1) }
        }
    @Test
    fun aGlideBegunBeforeThePredictionCameReadsWithItOnceItCame() {
        // The first update loads the prediction model; the strip waits for its answer.
        suggestions.update()
        runPredictions()
        field.text = "Думаю, "
        suggestions.update()

        typing.preview(listOf(glideThrough("по")))
        runPredictions()
        typing.glided(listOf(glideThrough("по")))

        assertEquals("Думаю, про", field.text)
    }

    @Test
    fun aPredictionModelThatBecomesAvailableRefreshesThePreview() {
        usePrediction = false
        suggestions.update()
        val stroke = List(2) { glideThrough("по") }
        typing.preview(stroke)
        assertTrue(checkNotNull(keyboard.glidePhrase).text.startsWith("по "))

        usePrediction = true
        suggestions.update()
        runPredictions()
        typing.preview(stroke)
        runPredictions()

        assertTrue(checkNotNull(keyboard.glidePhrase).text.startsWith("про "))
    }

    @Test
    fun eachWordOfALiftedPhraseUsesTheWordsAlreadyReadBeforeAnyAreTyped() {
        preferred = { if (it.last() == pro) po else pro }
        suggestions.update()
        runPredictions()
        val prediction = checkNotNull(predictions[Language.Russian])
        predictedFor.clear()

        typing.glided(List(3) { glideThrough("по") })
        assertEquals("Думаю ", field.text)
        runs.removeFirst().run()
        assertEquals("Думаю ", field.text)
        runPredictions()

        assertEquals("Думаю про по про", field.text)
        assertEquals(
            listOf("Думаю про ", "Думаю про по ").map { prediction.contextOf(it, wholeText = true).toList() },
            predictedFor,
        )
    }

    @Test
    fun aPhraseGlidesWithoutPredictionWhenItIsTurnedOff() {
        usePrediction = false
        suggestions.update()
        typing.glided(List(2) { glideThrough("по") })

        assertEquals("Думаю по по", field.text)
        assertEquals(emptyList<List<Int>>(), predictedFor)
    }

    @Test
    fun theNextPathAloneDoesNotChangeAnEarlierWordWithASimilarShape() {
        preferred = { if (it.last() == pro) mama else po }
        confidence = { if (it.last() == po || it.last() == pro) 9f else 0f }
        suggestions.update()
        runPredictions()
        val model = checkNotNull(predictions[Language.Russian])
        predictedFor.clear()
        val stroke = listOf(glideThrough("по"), glideThrough("мама"))

        typing.preview(stroke)
        runPredictions()
        assertTrue(checkNotNull(keyboard.glidePhrase).text.startsWith("по "))
        assertEquals(
            listOf(model.contextOf("Думаю по ", wholeText = true).toList()),
            predictedFor,
        )
        predictedFor.clear()

        typing.glided(stroke)
        runPredictions()

        assertTrue(field.text.startsWith("Думаю по "))
        assertTrue(predictedFor.isEmpty())
    }

    @Test
    fun aClearEarlierWordDoesNotNeedAnotherPrediction() {
        preferred = { if (it.last() == pro) mama else po }
        suggestions.update()
        runPredictions()
        val model = checkNotNull(predictions[Language.Russian])
        predictedFor.clear()

        typing.glided(listOf(glideThrough("по"), glideThrough("мама")))
        runPredictions()

        assertTrue(field.text.startsWith("Думаю по "))
        assertEquals(listOf(model.contextOf("Думаю по ", wholeText = true).toList()), predictedFor)
    }

    @Test
    fun theLivePhraseGrowsAndReusesThePredictionForItsCurrentWord() {
        preferred = { if (it.last() == pro) po else pro }
        suggestions.update()
        runPredictions()
        predictedFor.clear()

        repeat(2) {
            typing.preview(List(2) { glideThrough("по") })
            runPredictions()
            assertEquals("про по", keyboard.glidePhrase?.text)
        }
        typing.preview(listOf(glideThrough("по"), glideThrough("про")))
        runPredictions()
        assertEquals(1, predictedFor.size)
        typing.preview(List(3) { glideThrough("по") })
        runPredictions()

        assertEquals("про по про", keyboard.glidePhrase?.text)
        assertEquals(2, predictedFor.size)
        assertEquals("Думаю ", field.text)
    }

    @Test
    fun liftingAtTheSamePointKeepsThePreviewRead() {
        suggestions.update()
        runPredictions()
        typing.preview(listOf(glideThrough("по")))
        runPredictions()

        typing.glided(listOf(glideThrough("по", endSamples = 2)))
        runPredictions()

        assertEquals("Думаю про", field.text)
        assertTrue(finalReads.isEmpty())
    }

    @Test
    fun aLiveRevisionIsReusedAtLiftAndOnlyTheInsertedWordsAndContextsAreLearned() {
        val cat = glideThrough("кот")
        val layout = KeyboardLayout.of(Language.Russian)
        val costs = glidedScores(LanguageModel(dictionary), layout, cat, vocabulary.size)
            .associate { it.word to it.cost }
        val firstMargin = costs.getValue("ко") - costs.getValue("кот") + 1f
        preferred = { when (it.last()) {
            kot -> mama
            ko, mama -> po
            else -> ko
        } }
        confidence = { if (it.last() in setOf(kot, ko, mama)) 12f else firstMargin }
        suggestions.update()
        runPredictions()
        val learned = checkNotNull(suggestions.model(Language.Russian)).personal
        val stroke = listOf(cat, glideThrough("мама"), glideThrough("по"))

        typing.preview(stroke.take(2))
        runPredictions()
        assertEquals("кот мама", keyboard.glidePhrase?.text)

        typing.preview(stroke)
        runPredictions()
        assertEquals("кот мама по", keyboard.glidePhrase?.text)
        val prediction = checkNotNull(predictions[Language.Russian])
        assertTrue(prediction.contextOf("Думаю кот мама ", wholeText = true).toList() in predictedFor)
        assertNull(learned.learned("кот"))
        assertEquals("Думаю ", field.text)

        predictedFor.clear()
        typing.glided(stroke)
        runPredictions()

        assertEquals(emptyList<List<Int>>(), predictedFor)
        assertEquals("Думаю кот мама по", field.text)
        assertEquals(1, learned.learned("кот")?.count)
        assertNull(learned.learned("ко"))
        assertEquals(1, learned.after(listOf("кот")).single { it.spelling == "мама" }.count)
        assertEquals(1, learned.after(listOf("кот", "мама")).single { it.spelling == "по" }.count)
    }

    @Test
    fun theNextWordOfAGlideUsesFollowersLearnedAfterItsRecognizedPrefix() {
        preferred = { if (it.last() == pro) po else pro }
        suggestions.update()
        runPredictions()
        val personal = checkNotNull(suggestions.model(Language.Russian)).personal
        repeat(64) { personal.learnNext("про", listOf("про"), time = it.toLong()) }
        val stroke = List(2) { glideThrough("по") }

        typing.preview(stroke)
        runPredictions()
        assertEquals("про про", keyboard.glidePhrase?.text)

        typing.glided(stroke)
        runPredictions()
        assertEquals("Думаю про про", field.text)
    }

    @Test
    fun leavingTheFieldDuringAPredictionDropsTheWholePhrase() {
        suggestions.update()
        runPredictions()
        typing.glided(List(3) { glideThrough("по") })
        assertEquals(1, runs.size)

        typing.drop()
        runPredictions()

        assertEquals("Думаю ", field.text)
    }
}
