package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.layout.KeyAction
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlin.time.measureTime

internal val SLOW_KEY = 50.milliseconds

internal fun AfterGlides.timedKey(action: KeyAction, log: TypingLog, handle: () -> Unit) {
    val requested = TimeSource.Monotonic.markNow()
    whenRead {
        val started = TimeSource.Monotonic.markNow()
        handle()
        log.keyFinished(action, started - requested, started.elapsedNow())
    }
}

internal inline fun TypingLog.timeSuggestions(update: () -> Unit) {
    stripUpdated(measureTime(update))
}

/** Slow input in the problem journal identifies Shift, never a typed character. */
internal fun slowKeyLine(action: KeyAction, queued: Duration, handling: Duration): String? {
    if (queued + handling < SLOW_KEY) return null
    val kind = if (action == KeyAction.Shift) "Shift" else "key"
    return "Slow $kind: queued=${queued.inWholeMilliseconds}ms handling=${handling.inWholeMilliseconds}ms"
}
