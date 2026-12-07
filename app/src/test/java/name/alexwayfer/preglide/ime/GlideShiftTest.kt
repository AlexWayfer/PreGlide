package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.layout.KeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GlideShiftTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bench = KeyboardBench { folder.root }

    @Test
    fun aGlidedWordErasedWholeGivesItsShiftBackForTheGlideMadeAgain() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.type("ну ")
        bench.press(KeyAction.Shift)
        bench.glide("привет")
        assertEquals("Ну Привет", bench.field.text)
        assertEquals(ShiftState.Off, bench.keyboard.shift)

        bench.press(KeyAction.Backspace)

        assertEquals("Ну ", bench.field.text)
        assertEquals(ShiftState.Once, bench.keyboard.shift)
    }

    @Test
    fun theJournalDistinguishesAShiftPressFromAnAutomaticCapital() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.glide("привет")
        bench.press(KeyAction.Shift)
        bench.glide("как")

        assertTrue(bench.glideStages.any { "cause=automaticShift" in it })
        assertTrue(bench.glideStages.any { it == "shift-press from=Off to=Once" })
        assertTrue(bench.glideStages.any { "cause=manualShift" in it })
    }

    @Test
    fun theJournalShowsWhatClearedManualShiftBeforeTheNextPress() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.type("ну ")
        bench.press(KeyAction.Shift)
        bench.session.selectionChanged(0, 1)

        assertTrue(bench.glideStages.any {
            it == "shift-change source=selectionChanged from=Once to=Off manualFrom=true manualTo=false"
        })
    }

    @Test
    fun aGlidedWordTypedWithoutShiftLeavesTheShiftToTheField() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.type("ну ")
        bench.glide("привет")

        bench.press(KeyAction.Backspace)

        assertEquals(ShiftState.Off, bench.keyboard.shift)
    }

    @Test
    fun automaticShiftIsNotRestoredWhenAGlideIsErasedMidSentence() {
        bench.session.start(bench.field.inputType, 0, 0)
        bench.type("ну ")
        bench.keyboard.shift = ShiftState.Once
        bench.glide("привет")
        assertEquals("Ну Привет", bench.field.text)

        bench.press(KeyAction.Backspace)
        bench.glide("как")

        assertEquals("Ну как", bench.field.text)
    }
}
