package name.alexwayfer.preglide.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualCapitalsTest {
    private val capitals = ManualCapitals()

    @Test
    fun aManualCapitalFollowsInsertedTextAndStopsBelongingToAReplacement() {
        capitals.edited(0, 0, " Москва", manual = true)
        capitals.edited(0, 0, "город", manual = false)

        assertTrue(capitals.contains(6))
        assertFalse(capitals.contains(1))
        capitals.edited(6, 12, "ООО", manual = false)
        assertFalse(capitals.erased(6, 9))
    }

    @Test
    fun erasingAGroupRestoresShiftAtItsStartOnly() {
        capitals.edited(0, 0, "ну ", manual = false)
        capitals.edited(3, 3, "Москва", manual = true)

        assertFalse(capitals.erased(0, 9))
        assertFalse(capitals.contains(3))
    }
}
