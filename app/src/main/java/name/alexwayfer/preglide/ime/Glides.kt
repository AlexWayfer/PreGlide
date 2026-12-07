package name.alexwayfer.preglide.ime

import kotlinx.coroutines.withContext
import name.alexwayfer.preglide.engine.glide.Glide
import name.alexwayfer.preglide.engine.glide.GlidedWord
import name.alexwayfer.preglide.engine.glide.WordsBefore
import name.alexwayfer.preglide.engine.glide.glidedScores
import name.alexwayfer.preglide.engine.layout.KeyboardLayout
import name.alexwayfer.preglide.engine.predict.NextTokens
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.Learned
import name.alexwayfer.preglide.engine.suggest.PersonalWords
import name.alexwayfer.preglide.engine.suggest.RANKED_CONTEXT
import name.alexwayfer.preglide.engine.suggest.rankedAfter
import name.alexwayfer.preglide.engine.suggest.wordContext
import kotlin.coroutines.CoroutineContext

/**
 * The words glided into [field] in the [keyboard]'s language, read with [model] and [prediction] when available.
 * The cursor follows the last word, which can be erased whole or replaced from the strip. Selecting it or another
 * candidate from the strip puts the keyboard's [ownSpace] after it.
 */
class Glides(
    private val keyboard: KeyboardState,
    private val field: SuggestionField,
    private val ownSpace: OwnSpace,
    private val model: () -> LanguageModel?,
    private val prediction: ContextPrediction?,
    private val keys: CoroutineContext,
) {
    /** The word a glide typed last, while the strip offers others in its place; null otherwise. */
    private var glided: Glided? = null
    private var glidedEnd = 0

    /** Earlier glided words in this field that deleting back to their end can bring back. */
    internal val history = GlideHistory()

    /** Whether the strip offers the next words after the word glided last, and shows them yet. */
    val nextWords = GlideNextWords(::last) { keyboard.nextWordsTurns++ }

    /**
     * The text before the cursor right after a glided word was erased with the space typed before it, while
     * nothing else happened since; null otherwise.
     */
    private var erasedTo: String? = null

    /**
     * What reading a glide at the cursor now takes, gathered on this thread, for another to read it with (see
     * [GlideReading]); null where the field gets no glides (see [glidesIn]), or while the language's model loads.
     */
    fun reading(): GlideReading? {
        val model = (if (glidesIn(field.inputType)) model() else null) ?: return null
        val before = textBeforeCursor.toString()
        // The text the glided word goes after, with the space put before it.
        val context = if (glideNeedsSpace(before)) "$before " else before
        val previous = wordContext(context, RANKED_CONTEXT)
        // The user's words change on this thread as they type; the reading gets them as they are now.
        val personal = PersonalWords.snapshot(model.personal, previous)
        val snapshot = LanguageModel(model.dictionary, model.nextWords, personal)
        val language = keyboard.language
        val wholeText = before.length < TEXT_BEFORE_CURSOR
        val answer = prediction?.nextFor(language, model.dictionary, context, wholeText) ?: Next.None
        val first = WordsBefore(
            previous, (answer as? Next.Ready)?.tokens, prefersWordCapital(context, keyboard.shift, field.inputType),
        )
        return GlideReading(
            snapshot,
            KeyboardLayout.of(language),
            GlideReading.Context(context, first),
            contextComing = answer == Next.Waiting,
            predict = prediction?.forGlide(language, wholeText),
            learnedAfter = { words -> withContext(keys) { model.personal.rankedAfter(words) } },
        )
    }

    internal val hasGlideModel: Boolean get() = prediction?.hasGlideModel(keyboard.language) == true

    /** [words] read from a glide, in the case [shift] sets or the field wants after [before]. */
    fun cased(
        words: List<String>,
        before: CharSequence = textBeforeCursor,
        shift: ShiftState = keyboard.shift,
        onShift: ((ShiftState) -> Unit)? = null,
    ): List<String> {
        val next = shiftForNextWord(shift, before, field.inputType)
        onShift?.invoke(next)
        return words.map { casedForShift(it, next) }
    }

    /**
     * Types the first of [words] at the cursor, as glided, and offers the rest in its place, or, with [nextWords],
     * the words likely after it; it starts at [start] in the field. Returns the edit made.
     */
    fun type(
        words: List<String>,
        start: Int,
        nextWords: Boolean = false,
        bringsBack: Boolean = true,
    ): SuggestionEdit {
        val before = textBeforeCursor
        val end = start + gluedPrefix(before).length + words.first().length
        val edit = glideEdit(before, words.first())
        if (bringsBack) last()?.let { history.remember(it, before, glidedEnd) } else history.clear()
        history.typedAt(end - edit.text.length)
        field.replace(edit.deleteBefore, edit.text)
        // No space of the keyboard's own follows the word until one is chosen from the strip.
        ownSpace.forget()
        glided = Glided(edit.text, words.first(), start, words.drop(1), nextWords)
        glidedEnd = end
        this.nextWords.typed()
        erasedTo = null
        return edit
    }

    /** The word a glide typed last, or one deleting just returned to the end of; null otherwise. */
    fun last(): Glided? {
        val before = textBeforeCursor
        val current = glided?.takeIf { it.isLast(before) }
        if (current != null) return current
        glided = null
        return history.takeAt(before)?.also {
            glided = it.glided
            glidedEnd = it.end
        }?.glided
    }

    /**
     * What the strip offers right after a glide, while the cursor [isPoint]: the glided word, in the middle as the
     * best, and the other words it may have meant beside it, as they showed while the finger went; null otherwise,
     * when the glide is forgotten, or while the strip offers the next words after it (see [GlideNextWords.due]).
     */
    fun offered(isPoint: Boolean): List<String>? {
        val last = if (isPoint) last() else null
        // The space an erased glide took stays owed: the strip suggests anew right after the erase.
        if (last == null) glided = null
        return last?.takeUnless(nextWords::dueAfter)?.let { listOf(it.word) + it.alternatives }
    }

    /**
     * Puts [word], one the strip offered, in place of the word glided last, with a space after it unless the
     * text after the cursor has one (see [swapNeedsSpace]); the strip then suggests the next word. Returns the edit
     * made, or null when there is no glided word to put it in place of.
     */
    fun swap(word: String): SuggestionEdit? {
        val current = last() ?: return null
        val edit = current.swappedFor(word, field.textAfterCursor(1) ?: "")
        history.pruneAfter(glidedEnd - current.text.length)
        field.replace(edit.deleteBefore, edit.text)
        ownSpace.placed(edit.text.takeIf { it.endsWith(' ') })
        glided = null
        return edit
    }

    /** Erases the word glided last whole. Returns the edit made, or null when there is none to erase. */
    fun erase(): SuggestionEdit? {
        val last = last() ?: return null
        val edit = last.erased()
        history.erasedTo(glidedEnd - last.text.length)
        field.replace(edit.deleteBefore, edit.text)
        ownSpace.forget()
        glided = null
        erasedTo = if (last.typedSpace) textBeforeCursor.toString() else null
        return edit
    }

    /**
     * Whether a letter typed now starts a word of its own, with a space before it: right after a glided word was
     * erased with the space typed before it, as the word before it is done and the user types the one they meant.
     */
    fun owesSpace(): Boolean = erasedTo?.let { it == textBeforeCursor.toString() } == true

    /** The cursor moved or the field changed outside normal typing: no glided words stay remembered. */
    fun forget() {
        glided = null
        erasedTo = null
        history.clear()
    }

    /**
     * Text goes in after a glided word: the strip moves on from the glide until deleting brings the cursor back to
     * the end of the glided word (see [backspacing]).
     */
    fun passOver() {
        val before = textBeforeCursor
        val current = last()
        glided = null
        erasedTo = null
        if (current != null) history.remember(current, before, glidedEnd) else history.passed(before)
    }

    /**
     * Before a backspace, or after a swipe erased words from [erasedFrom]: when [bringsBack] is on, deleting back to
     * the end of an earlier glided word brings its candidates back to the strip, while the next backspace erases a
     * char of it rather than the word whole.
     */
    fun backspacing(bringsBack: Boolean = true, erasedFrom: Int? = null) {
        if (erasedFrom == null) {
            history.backspacing(bringsBack)
        } else {
            glided = null
            erasedTo = null
            history.afterErasingWords(erasedFrom, bringsBack)
        }
    }

    // this.field: in a getter, a bare field is the property's own backing field.
    private val textBeforeCursor: CharSequence get() = this.field.textBeforeCursor(TEXT_BEFORE_CURSOR) ?: ""
}

/**
 * Whether the strip offers the words likely after the word glided [last], rather than the glide's others (see
 * [Glided.nextWords]), and whether it shows them yet: until the prediction for them comes, it shows the words it
 * showed as the finger went, and where no next word comes, the glide's others. As the strip turns to the next words,
 * once for each glide, [turned] hears of it.
 */
class GlideNextWords(private val last: () -> Glided?, private val turned: () -> Unit = {}) {
    private var shown = false

    /** Whether no next word came after the word glided last, so the strip offers the glide's others instead. */
    private var none = false

    /** A glide typed its word: the strip shows what it showed as the finger went. */
    fun typed() {
        shown = false
        none = false
    }

    /** Whether the strip offers the next words after the word glided last. */
    fun due(): Boolean = dueAfter(last())

    /** Whether the strip offers the next words after [glided], the word glided last, if any. */
    fun dueAfter(glided: Glided?): Boolean = !none && glided?.nextWords == true

    /**
     * The strip suggests [words]: the next words, when they are [due]. Returns whether it shows them: with none, it
     * offers the glide's others instead, from now on.
     */
    fun shown(words: List<String>): Boolean {
        val due = due()
        if (due && words.isEmpty()) {
            none = true
        } else {
            if (due && !shown) turned()
            shown = true
        }
        return !none
    }

    /** Whether the strip shows the next words, so a word from it goes after the glided one rather than in its place. */
    fun showing(): Boolean = shown && due()
}

/**
 * What reading a glide takes, apart from the keyboard's state: the [model] with a snapshot of the user's words,
 * the [layout], and the context [first] for its first word. [predict] and [learnedAfter] give the model's answer
 * and the user's learned next words for the growing context. [contextComing] tells that the first prediction
 * was still on its way, so a reading gathered again once it came reads with it.
 */
class GlideReading internal constructor(
    private val model: LanguageModel,
    private val layout: KeyboardLayout,
    internal val first: Context,
    val contextComing: Boolean,
    private val predict: (suspend (String) -> NextTokens)?,
    private val learnedAfter: suspend (List<String>) -> List<List<Learned>>,
) {
    internal class Context(val text: String, val before: WordsBefore)

    internal val canRevise: Boolean get() = predict != null

    /** The candidates for a glide read at the cursor. */
    fun words(glide: Glide): List<String> = scores(glide, first).map { it.word }

    internal suspend fun after(context: Context, word: String, punctuation: Char? = null): Context {
        val text = "${context.text}$word${punctuation?.toString().orEmpty()} "
        val before = wordContext(text, RANKED_CONTEXT)
        val next = predict?.invoke(text)
        return Context(text, WordsBefore(before, next, learnedAfter = learnedAfter(before)))
    }

    internal fun scores(glide: Glide, context: Context): List<GlidedWord> =
        glidedScores(model, layout, glide, STRIP_SLOTS + 1, context.before)
}
