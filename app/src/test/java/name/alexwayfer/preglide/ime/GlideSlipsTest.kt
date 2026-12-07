package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlideSpaceConfirmation
import name.alexwayfer.preglide.engine.glide.GlideSpaceVisit
import name.alexwayfer.preglide.engine.glide.GlideStrokeSeparators
import name.alexwayfer.preglide.engine.glide.GlideStrokeTrace
import name.alexwayfer.preglide.engine.glide.GlidedWord
import name.alexwayfer.preglide.engine.layout.KeyPoint
import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.suggest.ContextParts
import name.alexwayfer.preglide.engine.suggest.LevelCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import kotlin.time.Duration.Companion.milliseconds

class GlideSlipsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val glide = Glide(listOf(KeyPoint(1f, 0.5f), KeyPoint(2f, 0.5f)), rowHeight = 1.5f)
    private val scores = listOf(
        GlidedWord("привет", 120_000, 3_456.7, 0, 1.234f),
        GlidedWord("приват", 900, 12.4, 2, 2.5f),
        GlidedWord("пират", 4_000, null, 0, 6f),
    )
    // The phone's own time, whatever its zone.
    private val at = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 16, 15, 30, 12) }.timeInMillis
    private val slip = GlideSlip(3, at, Language.Russian, "привет", "привет", scores.map { it.word }, scores, glide)

    @Test
    fun aSlipLineTellsWhenTheWordsTheirScoresAndTheGlide() {
        assertEquals(
            "glide=3 at=2026-10-16T15:30:12 language=ru typed=привет chose=приват offered=привет,приват,пират " +
                "scores=120000/3457/0/1.23;900/12/2/2.50;4000/-/0/6.00 rowHeight=1.500 trace=1.00,0.50;2.00,0.50",
            glideSlipLine(slip.swappedFor("приват")),
        )
    }

    @Test
    fun aScoreWithTheModelTellsWhatItsContextWasMixedFrom() {
        val parts = ContextParts(2_100.4, listOf(LevelCount(1, 5), LevelCount(0, 2)))
        val word = GlidedWord("привет", 120_000, 3_456.7, 0, 1.234f, contextParts = parts)

        assertEquals("120000/3457/0/1.23/2100/1:5+0:2", glidedScoreText(word))
        assertEquals(
            "120000/3457/4/1.23/2100/1:5+0:2/useBoostWeight=0.400",
            glidedScoreText(word.copy(uses = 4, boostUses = 4, useBoostWeight = 0.4)),
        )
        // A context the user typed nothing after has no levels.
        val alone = GlidedWord("привет", 120_000, 2_100.4, 0, 1.234f, contextParts = ContextParts(2_100.4, emptyList()))
        assertEquals("120000/2100/0/1.23/2100/", glidedScoreText(alone))
    }

    @Test
    fun aGlideErasedWholeChoseNothing() {
        assertTrue(" chose= offered=" in glideSlipLine(slip.erased()))
    }

    @Test
    fun wordRecordsAreFormattedOnTheJournalWriter() {
        val file = File(folder.root, "slips.txt")
        val pending = mutableListOf<Runnable>()
        val slips = GlideSlips(file, { pending += it })
        var formattingOnWriter = false
        val deferredScores = object : AbstractList<GlidedWord>() {
            override val size: Int get() = scores.size
            override fun get(index: Int): GlidedWord {
                assertTrue(formattingOnWriter)
                return scores[index]
            }
        }

        slips.record(slip.copy(scores = deferredScores))

        formattingOnWriter = true
        pending.single().run()
        assertEquals(glideSlipLine(slip), file.readLines().single())
    }

    @Test
    fun aStrokeWritesItsRawPathOnceAndTheWordKeepsTheReferenceWhenEdited() {
        val file = File(folder.root, "slips.txt")
        val slips = GlideSlips(file, { it.run() })
        val points = listOf(KeyPoint(1.125f, 0.5f), KeyPoint(2f, 3.75f), KeyPoint(3f, 1f))
        val trace = GlideStrokeTrace(
            points, 1.5f, listOf(0..0, 2..2),
            GlideStrokeSeparators(
                spaces = listOf(1..1),
                spaceVisits = listOf(GlideSpaceVisit(1..1, 0.75f, 0.milliseconds, GlideSpaceConfirmation.Depth)),
            ),
            sampleTimes = listOf(42L, 50L, 63L),
        )
        val id = slips.recordStroke(trace, Language.Russian)
        val linked = slip.copy(strokeId = id)
        slips.record(linked)
        slips.record(linked.erased())

        val lines = file.readLines()
        assertEquals(3, lines.size)
        assertTrue(lines.first().startsWith("stroke=$id at="))
        assertTrue(lines.first().endsWith(
            "language=ru rowHeight=1.5 timeMs=0,8,21 cuts=0..0,2..2 spaces=1..1 " +
                "spaceVisits=1..1:0.750:0:Depth raw=1.125,0.5;2.0,3.75;3.0,1.0",
        ))
        assertTrue(lines.drop(1).all { " stroke=$id " in it && "raw=" !in it })
    }

    @Test
    fun aFullJournalPrunesTheOldestLinesAndKeepsAppending() {
        val file = File(folder.root, "slips.txt")
        val entries = (1..7).map { slip.copy(number = it) }
        val maxBytes = entries.take(4).sumOf(::recordSize)
        val slips = GlideSlips(file, { it.run() }, maxBytes)

        entries.take(4).forEach(slips::record)
        assertEquals(maxBytes, file.length())
        assertEquals(entries.take(4).map(::glideSlipLine), file.readLines())

        entries.drop(4).forEach(slips::record)

        assertEquals(entries.takeLast(3).map(::glideSlipLine), file.readLines())
        assertTrue(file.length() <= maxBytes)
    }

    @Test
    fun anInsertionStageGoesIntoTheSameJournalAsTheStroke() {
        val file = File(folder.root, "slips.txt")
        val slips = GlideSlips(file, { it.run() })

        slips.recordStage("finish stroke=abc result=noPhrase words=0")

        val line = file.readLines().single()
        assertTrue(line.startsWith("glide-stage at="))
        assertTrue(line.endsWith(" finish stroke=abc result=noPhrase words=0"))
    }

    @Test
    fun anOversizedJournalFromAnOlderBuildKeepsOnlyCompleteRecentLines() {
        val file = File(folder.root, "slips.txt")
        val entries = (1..6).map { slip.copy(number = it) }
        val maxBytes = entries.take(4).sumOf(::recordSize) + 1
        file.writeText(entries.dropLast(1).joinToString("\n", postfix = "\n", transform = ::glideSlipLine))
        val slips = GlideSlips(file, { it.run() }, maxBytes)

        slips.record(entries.last())

        assertEquals(entries.takeLast(3).map(::glideSlipLine), file.readLines())
        assertTrue(file.length() <= maxBytes)
    }

    @Test
    fun aRecordTooBigToFitLeavesTheExistingJournalIntact() {
        val file = File(folder.root, "slips.txt")
        val maxBytes = recordSize(slip)
        file.writeText(glideSlipLine(slip) + "\n")
        val slips = GlideSlips(file, { it.run() }, maxBytes)

        slips.record(slip.copy(typed = "привет".repeat(maxBytes.toInt())))

        assertEquals(listOf(glideSlipLine(slip)), file.readLines())
    }

    private fun recordSize(slip: GlideSlip): Long = (glideSlipLine(slip) + "\n").encodeToByteArray().size.toLong()
}
