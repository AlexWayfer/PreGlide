package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.layout.KeyAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class KeyLatencyTest {
    @Test
    fun fastKeysLeaveNoJournalEntry() {
        assertNull(slowKeyLine(KeyAction.Shift, 20.milliseconds, 29.milliseconds))
    }

    @Test
    fun slowShiftSeparatesTheGlideQueueFromKeyHandling() {
        assertEquals(
            "Slow Shift: queued=20ms handling=30ms",
            slowKeyLine(KeyAction.Shift, 20.milliseconds, 30.milliseconds),
        )
    }

    @Test
    fun slowTextKeysKeepTheirContentOutOfTheJournal() {
        assertEquals(
            "Slow key: queued=0ms handling=80ms",
            slowKeyLine(KeyAction.Letter('x'), 0.milliseconds, 80.milliseconds),
        )
    }
}
