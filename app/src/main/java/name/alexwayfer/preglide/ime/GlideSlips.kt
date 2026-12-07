package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.diagnostics.AppLog
import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlideSpaceVisit
import name.alexwayfer.preglide.engine.glide.GlideStrokeTrace
import name.alexwayfer.preglide.engine.glide.GlidedWord
import name.alexwayfer.preglide.engine.glide.glideTrace
import name.alexwayfer.preglide.engine.layout.Language
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executor

private const val SLIPS_TAG = "GlideSlips"
internal const val GLIDE_SLIPS_FILE = "glide-slips.txt"

/** The most the journal can hold, a few thousand glides of 3 to 7 KB. */
private const val MAX_SLIPS_BYTES = 16L * 1024 * 1024

/** Reclaim about a quarter of the journal so the next few hundred writes are just appends. */
private const val RECLAIM_DIVISOR = 4

/** A recreated keyboard service can start writing while its previous writer finishes. */
private val slipWrites = Any()

/**
 * A glided word and what the user made of it: what [GlideSlips] keeps of it. A glide is kept as it typed its word,
 * and again with a later line of the same [number] and [at] each time the user swaps it or erases it whole: the
 * last line tells what the user meant.
 */
data class GlideSlip(
    /** Which glide it was since the keyboard started. */
    val number: Int,
    /** When the glide typed its word, in milliseconds since the epoch: which start of the keyboard it was in. */
    val at: Long,
    val language: Language,
    /** The word the glide typed. */
    val typed: String,
    /** The word the user swapped in for it, [typed] while none was, empty once the user erased it whole. */
    val chosen: String,
    /** The words the strip offered for the glide, the typed one first. */
    val offered: List<String>,
    /** What each of [offered], in order, was scored by. */
    val scores: List<GlidedWord>,
    val glide: Glide,
    val strokeId: String? = null,
) {
    /** The same glide with [word] chosen for it. */
    fun swappedFor(word: String): GlideSlip = copy(chosen = word)

    /** The same glide erased whole. */
    fun erased(): GlideSlip = swappedFor("")
}

/**
 * The line [slip] is kept as: when, its words, what each offered word was scored by (see [glidedScoreText]), and the
 * glide as [glideTrace] tells it, for a test to read back. The time is the phone's own, to the second.
 */
internal fun glideSlipLine(slip: GlideSlip): String = with(slip) {
    val stroke = strokeId?.let { "stroke=$it " }.orEmpty()
    String.format(Locale.ROOT, "glide=%d at=%tFT%<tT ", number, at) +
        "language=${language.tag} typed=$typed chose=$chosen offered=${offered.joinToString(",")} " +
        "scores=${scores.joinToString(";", transform = ::glidedScoreText)} " + stroke + glideTrace(glide)
}

private fun strokeLine(id: String, at: Long, language: Language, trace: GlideStrokeTrace): String = with(trace) {
    val visits = separators.spaces.joinToString(",").ifEmpty { "-" }
    val marks = separators.punctuation.entries.joinToString(",") { (range, mark) -> "$range:$mark" }
    val marked = if (marks.isEmpty()) "" else "marks=$marks "
    val timed = sampleTimes?.takeIf { it.isNotEmpty() }?.let { times ->
        "timeMs=${times.joinToString(",") { (it - times.first()).toString() }} "
    }.orEmpty()
    val spaceDetails = separators.spaceVisits.takeIf { it.isNotEmpty() }?.joinToString(
        separator = ",", prefix = " spaceVisits=", transform = ::spaceVisitText,
    ).orEmpty()
    val raw = points.joinToString(";") { "${it.x},${it.y}" }
    String.format(Locale.ROOT, "stroke=%s at=%tFT%<tT ", id, at) +
        "language=${language.tag} rowHeight=$rowHeight $marked${timed}" +
        "cuts=${cuts.joinToString(",")} spaces=$visits$spaceDetails raw=$raw"
}

private fun spaceVisitText(visit: GlideSpaceVisit): String =
    String.format(Locale.ROOT, "%s:%.3f:%s:%s", visit.range, visit.peakDepth,
        visit.duration?.inWholeMilliseconds?.toString() ?: "-", visit.confirmation?.name ?: "Rejected")

/**
 * What [word] was scored by, as numbers alone: its frequency per billion, its likelihood by the context per billion
 * or "-" without the model, the user's uses of it, and the cost of reading the glide as it, in nats; with the model,
 * also what the context was mixed from: the model's likelihood alone per billion, and at each context the user typed
 * next words after, the shortest first, how many times this word and any word came there ("1:5+0:2"). An optional
 * useBoostWeight gives the share of the use boost kept after comparing the fits.
 */
internal fun glidedScoreText(word: GlidedWord): String = with(word) {
    val byContext = context?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "-"
    val parts = contextParts?.let { parts ->
        String.format(Locale.ROOT, "/%.0f/", parts.model) + parts.levels.joinToString("+") { "${it.count}:${it.total}" }
    }.orEmpty()
    val weight = if (useBoostWeight < 1.0) String.format(Locale.ROOT, "/useBoostWeight=%.3f", useBoostWeight) else ""
    String.format(Locale.ROOT, "%d/%s/%d/%.2f", frequency, byContext, uses, cost) + parts + weight
}

/**
 * Keeps the glides and what the user made of them (see [GlideSlip]) in [file], a line each (see [glideSlipLine]),
 * written on [writer]'s thread. Once the file would grow past [maxBytes], the oldest lines are dropped together
 * to make room for new ones. For tuning glides on the user's real paths in a local build only: the lines hold the
 * words he typed, so they never go to AppLog or a report.
 */
class GlideSlips(
    private val file: File,
    private val writer: Executor,
    private val maxBytes: Long = MAX_SLIPS_BYTES,
) {
    fun recordStroke(trace: GlideStrokeTrace, language: Language): String {
        val at = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        writer.execute { append(strokeLine(id, at, language, trace)) }
        return id
    }

    fun record(slip: GlideSlip) {
        writer.execute { append(glideSlipLine(slip)) }
    }

    /** An editor or recognizer event for the local trace, including a specifically tracked retyped word. */
    fun recordStage(event: String) {
        val at = System.currentTimeMillis()
        writer.execute { append(String.format(Locale.ROOT, "glide-stage at=%tFT%<tT.%<tL %s", at, event)) }
    }

    private fun append(line: String) {
        val record = "$line\n".encodeToByteArray()
        val room = maxBytes - record.size
        if (room < 0) return
        try {
            synchronized(slipWrites) {
                if (file.length() <= room) file.appendBytes(record) else compact(record)
            }
        } catch (error: IOException) {
            AppLog.w(SLIPS_TAG, "slip not kept: ${error.javaClass.simpleName}")
        }
    }

    /** Writes the tail and the new record together, leaving the old file readable until the replacement is ready. */
    private fun compact(record: ByteArray) {
        val keep = (maxBytes - maxBytes / RECLAIM_DIVISOR - record.size).coerceAtLeast(0)
        val next = File(file.path + ".next")
        try {
            file.inputStream().use { source ->
                // Starting one byte earlier keeps a line aligned exactly with the retained suffix.
                source.channel.position(source.channel.size() - keep - 1)
                val input = source.buffered()
                var byte: Int
                do {
                    byte = input.read()
                } while (byte != -1 && byte != '\n'.code)
                next.outputStream().buffered().use { output ->
                    input.copyTo(output)
                    output.write(record)
                }
            }
            Files.move(next.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            next.delete()
        }
    }
}
