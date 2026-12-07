package name.alexwayfer.preglide.ime

import android.view.inputmethod.EditorInfo
import name.alexwayfer.preglide.engine.layout.KeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GlideReplacementTraceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bench = KeyboardBench { folder.root }

    @Test
    fun recordsTheFinishedRetypeAtTheGlidesPosition() {
        eraseGlide()
        bench.type("прив")
        bench.press(KeyAction.Backspace)
        bench.type("вет")
        assertTrue(replacements().isEmpty())

        bench.type(" как ")

        assertEquals(listOf("glide-replacement glide=2 glideAt=42 word=привет"), replacements())
    }

    @Test
    fun recordsTheFinalChoiceAfterAnotherGlideAtTheSamePosition() {
        eraseGlide()
        bench.glide("привет")
        bench.typing.chose("приват")
        bench.reported()

        assertEquals(listOf("glide-replacement glide=2 glideAt=42 word=приват"), replacements())
    }

    @Test
    fun leavesTheReplacementUnknownWhenTheCursorMovesAway() {
        eraseGlide()
        bench.session.selectionChanged(0, 0)
        bench.reported()
        bench.type("привет ")

        assertTrue(replacements().isEmpty())
    }

    @Test
    fun recordsTheSameReplacementForTwoAttemptsErasedAtTheSamePosition() {
        eraseGlide()
        bench.glide("ну")
        bench.press(KeyAction.Backspace)
        bench.type("привет ")

        assertEquals(
            listOf(
                "glide-replacement glide=2 glideAt=42 word=привет",
                "glide-replacement glide=3 glideAt=42 word=привет",
            ),
            replacements(),
        )
    }

    @Test
    fun neverRecordsRetypedTextFromAFieldThatForbidsLearning() {
        bench.field.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        eraseGlide()
        bench.type("привет ")

        assertTrue(replacements().isEmpty())
    }

    @Test
    fun leavingTheFieldRecordsAnUnfinishedRetypeButNoWordFromTheNextField() {
        eraseGlide()
        bench.type("привет")
        bench.learning.finishField()
        bench.session.start(bench.field.inputType, 0, 0)
        bench.type("как ")

        assertEquals(listOf("glide-replacement glide=2 glideAt=42 word=привет"), replacements())
    }

    private fun eraseGlide() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.glide("ну")
        bench.glide("как")
        bench.press(KeyAction.Backspace)
    }

    private fun replacements(): List<String> = bench.glideStages.filter { it.startsWith("glide-replacement ") }
}
