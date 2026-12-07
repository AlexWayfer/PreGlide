package name.alexwayfer.preglide.engine.glide

import name.alexwayfer.preglide.engine.layout.KeyPoint
import java.util.Locale

private const val ROW_HEIGHT = "rowHeight="
private const val FIRST_KEY = " firstKey="
private const val PUNCTUATION = " punctuation="
private const val EARLIER = " earlier="
private const val TRACE = " trace="

/**
 * The points of [glide] in key widths across and rows down, and how tall a row is, as text a test reads the glide
 * back from with [glideOfTrace]: for tuning glides on the user's real paths.
 */
fun glideTrace(glide: Glide): String {
    val points = tracePoints(glide, glide.line.size)
    val first = glide.singleLetterBeforeSpace?.let { "$FIRST_KEY$it" }.orEmpty()
    val punctuation = glide.punctuationAfter?.let { "$PUNCTUATION$it" }.orEmpty()
    val earlier = glide.earlierStart?.let { EARLIER + tracePoints(it, it.line.size - glide.line.size) }.orEmpty()
    return String.format(Locale.ROOT, "%s%.3f%s%s%s%s%s", ROW_HEIGHT, glide.rowHeight, first, punctuation, earlier,
        TRACE, points)
}

private fun tracePoints(glide: Glide, count: Int): String = (0 until count).joinToString(";") {
    String.format(Locale.ROOT, "%.2f,%.2f", glide.line.xs[it], glide.line.ys[it] / glide.rowHeight)
}

/** The glide [text], made by [glideTrace], holds. */
fun glideOfTrace(text: String): Glide {
    val rowHeight = text.substringAfter(ROW_HEIGHT).substringBefore(' ').toFloat()
    val points = parseTracePoints(text.substringAfter(TRACE))
    val header = text.substringBefore(TRACE)
    val first = header.substringAfter(FIRST_KEY, "").substringBefore(' ').singleOrNull()
    val earlier = header.substringAfter(EARLIER, "").takeIf { it.isNotEmpty() }?.let {
        Glide(parseTracePoints(it) + points, rowHeight)
    }
    val punctuation = header.substringAfter(PUNCTUATION, "").substringBefore(' ').singleOrNull()
    return Glide(points, rowHeight, first, earlier, punctuation)
}

private fun parseTracePoints(text: String): List<KeyPoint> = text.trim().split(';').map { point ->
    val (x, y) = point.split(',').map(String::toFloat)
    KeyPoint(x, y)
}
