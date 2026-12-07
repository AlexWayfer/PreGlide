package name.alexwayfer.preglide.ime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.alexwayfer.preglide.diagnostics.AppLog
import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlideStrokeTrace
import name.alexwayfer.preglide.engine.glide.GlidedWord
import name.alexwayfer.preglide.engine.glide.glideIsSure
import name.alexwayfer.preglide.engine.layout.KeyAction
import name.alexwayfer.preglide.engine.layout.Language
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

private const val GLIDE_TAG = "Glide"

/**
 * The log line of a read of a lifted glide [length] key widths long that took [nanos]: how long and how far alone,
 * nothing of the word.
 */
internal fun glideReadLine(nanos: Long, length: Float): String {
    val millis = TimeUnit.NANOSECONDS.toMillis(nanos)
    return "Glide of ${length.roundToInt()} key widths read in $millis ms"
}

/**
 * Glide typing at the keys: while the finger goes, the strip previews the stroke so far. Once
 * the finger lifts, [contexts] reads the whole stroke off the keys' thread. Its words go into the field through
 * [suggestions] there and are learned by [learning] as chosen suggestions. What the user does meanwhile waits
 * for the stroke ([afterGlides]). Right after it, a word from the strip swaps in for the last word, or goes after
 * it where the strip offers the next words. A backspace may erase the last word whole (see [GlideOptions]).
 */
class GlideTyping(
    private val keyboard: KeyboardState,
    private val suggestions: WordSuggestions,
    private val learning: Learning,
    private val contexts: GlideContexts,
    private val options: GlideOptions,
    private val hooks: GlideHooks = GlideHooks(),
) : GlideListener {
    private val glides get() = suggestions.glides
    private val previews = GlidePreviews(keyboard, suggestions, contexts)

    /** How many glides typed a word since the keyboard started. */
    private var typedGlides = 0

    /** The shift the glide that typed a word last typed it with. */
    private var typedShift = ShiftState.Off

    /** The glides typed in this field by where each word starts, for recording a later swap or erase. */
    private val slips = LinkedHashMap<Int, GlideSlip>()

    internal val bringsBackWords: Boolean get() = options.bringsBackWords()

    /** What waits for a lifted glide's word, the user's keys included (see [AfterGlides.whenRead]). */
    val afterGlides = AfterGlides()

    /**
     * Before the user's key with [action]: typing puts the glided word past immediate swapping while keeping it for
     * [GlideOptions.bringsBackWords] once deleting returns to its end, and Shift or page switches leave it in place.
     * Returns whether the key comes right after a glided word, which autocorrect leaves as it is.
     */
    fun beforeKey(action: KeyAction): Boolean {
        val afterGlide = glides.last() != null
        when {
            action == KeyAction.Backspace -> glides.backspacing(options.bringsBackWords())
            !glideComesBackAfter(action) -> Unit
            options.bringsBackWords() -> glides.passOver()
            else -> glides.forget()
        }
        return afterGlide
    }

    override fun preview(stroke: List<Glide>) = previews.show(stroke)

    override val tracesStrokes: Boolean get() = hooks.strokeRecorded != null

    override fun cancelPreview() {
        previews.cancel()
        keyboard.glideWordShift = null
    }

    /**
     * The finger lifted after gliding: read and type the words along its [stroke]. If an earlier stroke is still
     * being read, gather the reading after its words go in (see [AfterGlides.whenRead]).
     */
    override fun glided(stroke: List<Glide>, trace: GlideStrokeTrace?) {
        val strokeId = trace?.let { hooks.strokeRecorded?.invoke(it, keyboard.language) }
        suggestions.periodSpace.forget()
        suggestions.choiceSpace.forget()
        keyboard.removing = null
        val reading = if (afterGlides.reading) null else previews.reading()
        val shown = keyboard.glidePhrase
        val shift = keyboard.glideWordShift
        previews.stop()
        afterGlides.whenRead {
            val ready = reading ?: glides.reading()?.let(::GlidePhraseRead)
            read(stroke, ready, shown, shift, strokeId)
        }
    }

    /** Reads every word of [stroke] off the keys' thread before typing any of them. */
    private fun read(
        stroke: List<Glide>,
        reading: GlidePhraseRead?,
        shown: StripContent.GlidePhrase?,
        shift: GlideWordShift?,
        strokeId: String?,
    ) {
        if (reading == null) {
            // Nothing to read it with here: it types nothing.
            hooks.stageRecorded?.invoke("finish stroke=$strokeId result=noReader")
            previews.hide(shown)
            keyboard.clearGlideWordShift(shift)
            hooks.afterGlide()
            return
        }
        val job = contexts.scope.launch {
            val result = withContext(contexts.read) { reading.read(stroke, hooks.log) }
            val scores = result.wholeScores()
            hooks.stageRecorded?.invoke("read stroke=$strokeId candidates=${result.scores().map { it.size }}")
            previews.hide(shown)
            suggestions.log.awaitStrip(StripTrigger.Glide)
            if (scores.isEmpty()) {
                // With no phrase typed, the strip suggests as it did before the glide.
                suggestions.update()
            } else {
                learning.recentGlide.track(scores.size) {
                    stroke.zip(scores).forEach { (glide, words) -> typeWord(words, glide, strokeId) }
                }
            }
            val outcome = if (scores.isEmpty()) "noPhrase" else "sent"
            hooks.stageRecorded?.invoke("finish stroke=$strokeId result=$outcome words=${scores.size}")
            keyboard.clearGlideWordShift(shift)
            hooks.afterGlide()
            afterGlides.done()
        }
        // A read that finished at once has typed its word already.
        afterGlides.started(job)
    }

    /**
     * The user tapped [word] in the strip: one the glide may have meant swaps in for its word, and the glided word
     * itself, in the middle, stays; either way with a space after it, as a chosen suggestion. Returns whether. Where
     * the strip shows the next words, none swaps in.
     */
    fun swap(word: String): Boolean {
        val glide = glides.last()
            ?.takeIf { !glides.nextWords.showing() && (word == it.word || word in it.alternatives) }
            ?: return false
        if (word != glide.word) {
            learning.tookBackGlide(glide.start, word)
            slips.remove(glide.start)?.let { hooks.recorded(it.swappedFor(word)) }
        }
        glides.swap(word)?.let(learning::expectEdit)
        return true
    }

    /**
     * Before a word the user tapped in the strip goes in: remembers or forgets any active glide, and right after a
     * glide whose strip shows the next words, types a space after it first.
     */
    fun beforeNextWord() {
        val afterNextWords = glides.nextWords.showing()
        if (options.bringsBackWords()) glides.passOver() else glides.forget()
        if (!afterNextWords) return
        learning.beforeTyping(' ')
        learning.expectEdit(suggestions.ownSpace.type(' '))
    }

    /**
     * A backspace: right after a glide, while [GlideOptions.erasesWord], its word goes whole, but not once a
     * backspace brought it back (see [Glided.broughtBack]). Returns the shift the word was typed with, for a glide
     * made again if it used manual Shift, or null when no word went.
     */
    fun erase(): ShiftState? {
        val glide = (if (options.erasesWord()) glides.last() else null)?.takeUnless { it.broughtBack } ?: return null
        learning.tookBackGlide(glide.start, instead = null)
        val slip = slips.remove(glide.start)
        slip?.let { hooks.recorded(it.erased()) }
        glides.erase()?.let { learning.erasedGlide(it, slip) }
        return typedShift
    }

    /**
     * The field is left: a glide still being read types nothing, as its field may be gone, and what waited for it
     * (see [AfterGlides.whenRead]) is not done either.
     */
    fun drop() {
        afterGlides.drop()
        previews.stop()
        slips.clear()
        keyboard.glidePhrase = null
        keyboard.glideWordShift = null
    }

    /**
     * Types the first of the words in [scores], read from [glide], and offers the others in its place, or the words
     * likely after it, as [GlideOptions.strip] tells for a glide as sure of its word as the scores make it.
     */
    private fun typeWord(scores: List<GlidedWord>, glide: Glide, strokeId: String?) {
        keyboard.showing.typed()
        val words = scores.map { it.word }
        val cased = glides.cased(words, onShift = hooks.stageRecorded?.let { record ->
            { shift ->
                val cause = glideCapitalCause(words.first(), keyboard.shift, shift, keyboard.manualShift)
                record("glide-case stroke=$strokeId glide=${typedGlides + 1} cause=$cause")
            }
        })
        val typed = cased.first()
        val slip = GlideSlip(
            ++typedGlides, hooks.clock(), keyboard.language, typed, typed, cased, scores, glide, strokeId,
        )
        hooks.recorded(slip)
        // The taps before it typed no part of it, and nothing is left for autocorrect to undo.
        suggestions.taps.clear()
        suggestions.corrections.forget()
        // A hyphen typed after the keyboard's own space goes on the word before it, and the glide on the hyphen.
        suggestions.ownSpace.glueHyphen(typed.first())?.let(learning::expectEdit)
        // Learned first: it reads the word the glide ends.
        val start = learning.glided(typed)
        slips[start] = slip
        if (slips.size > REMEMBERED_GLIDES) slips.remove(slips.keys.first())
        val sure = glideIsSure(scores.take(STRIP_SLOTS))
        val edit = glides.type(
            cased, start, nextWords = options.strip().showsNextWords(sure), bringsBack = options.bringsBackWords(),
        )
        learning.expectEdit(edit, manualCapital = keyboard.manualShift)
        typedShift = if (keyboard.manualShift) ShiftState.Once else ShiftState.Off
        if (keyboard.shift == ShiftState.Once) keyboard.setShift(ShiftState.Off, "glideTyped")
        glide.punctuationAfter?.let { typePunctuation(it) }
    }

    private fun typePunctuation(mark: Char) {
        beforeKey(KeyAction.Letter(mark))
        learning.beforeTyping(mark)
        learning.expectEdit(suggestions.ownSpace.type(mark))
    }
}

private fun glideCapitalCause(word: String, shift: ShiftState, effective: ShiftState, manual: Boolean): String = when {
    casedForShift(word, effective).firstOrNull()?.isUpperCase() != true -> "none"
    effective == ShiftState.Locked -> "capsLock"
    word.first().isUpperCase() -> "candidateSpelling"
    manual -> "manualShift"
    shift == ShiftState.Once -> "automaticShift"
    else -> "afterPunctuation"
}

/**
 * Where glides run: on [scope], the thread of the keys and the field, and read off it, a [preview] of the words as
 * the finger goes, and the [read] of the whole glide as it lifts, apart, so the read of the whole glide never waits
 * behind a preview.
 */
class GlideContexts(val scope: CoroutineScope, val preview: CoroutineContext, val read: CoroutineContext) {
    constructor(scope: CoroutineScope, both: CoroutineContext) : this(scope, both, both)
}

/**
 * What follows a glide, as the user chose: right after it, while [erasesWord], a backspace erases the glided word
 * whole; while [bringsBackWords], one that erases the space or mark typed right after the word brings the glide back,
 * so the strip offers its words again and one swaps in for it; and [strip] tells whether the strip offers the glide's
 * words or the next ones right after it.
 */
class GlideOptions(
    val erasesWord: () -> Boolean,
    val bringsBackWords: () -> Boolean,
    val strip: () -> GlideStrip = { GlideStrip.GlideWords },
)

/**
 * What hears of glides besides the field: [log] gets a line of how long each read of a lifted glide took, to tell how
 * fast reading runs on a phone; [recorded] gets each glided word as it goes in, and again as it is swapped or erased
 * whole, at the time [clock] tells, for tuning glides in a debug build. [strokeRecorded] gives its raw path a
 * journal ID before recognition. [stageRecorded] adds recognition and insertion events to that journal.
 * [afterGlide] runs once a glide is done, whether a word went in or not.
 */
class GlideHooks(
    val log: (String) -> Unit = { AppLog.i(GLIDE_TAG, it) },
    val recorded: (GlideSlip) -> Unit = {},
    val afterGlide: () -> Unit = {},
    val clock: () -> Long = System::currentTimeMillis,
    val strokeRecorded: ((GlideStrokeTrace, Language) -> String)? = null,
    val stageRecorded: ((String) -> Unit)? = null,
)
