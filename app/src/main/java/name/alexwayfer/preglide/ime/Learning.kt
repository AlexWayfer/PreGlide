package name.alexwayfer.preglide.ime

import name.alexwayfer.preglide.engine.layout.Language
import name.alexwayfer.preglide.engine.suggest.AFTER_NUMBER
import name.alexwayfer.preglide.engine.suggest.LanguageModel
import name.alexwayfer.preglide.engine.suggest.LearningPolicy
import name.alexwayfer.preglide.engine.suggest.WordOccurrence
import name.alexwayfer.preglide.engine.suggest.isCandidate
import name.alexwayfer.preglide.engine.suggest.learnNumberEnding
import name.alexwayfer.preglide.engine.suggest.moveRecentOccurrence
import name.alexwayfer.preglide.engine.suggest.observe
import name.alexwayfer.preglide.engine.suggest.pendingSpelling
import name.alexwayfer.preglide.engine.suggest.undoOccurrence
import name.alexwayfer.preglide.engine.suggest.undoRecentOccurrence
import name.alexwayfer.preglide.engine.suggest.unlearnNumberEnding
import name.alexwayfer.preglide.engine.suggest.PersonalWords
import name.alexwayfer.preglide.engine.suggest.currentWord
import name.alexwayfer.preglide.engine.suggest.isLearnable
import name.alexwayfer.preglide.engine.suggest.learn
import name.alexwayfer.preglide.engine.suggest.learnedSpelling
import name.alexwayfer.preglide.engine.suggest.seen
import java.text.BreakIterator
import java.util.Locale

/** How much text before the cursor to read for the word a separator ends. */
private const val WORD_AROUND = 64

/** How many UTF-16 chars the delete key erases at the end of [before], whole for a multi-char emoji grapheme. */
internal fun deletedCharCount(before: CharSequence): Int {
    if (before.length <= 1) return 1
    val boundary = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(before.toString()) }
    val start = boundary.preceding(before.length)
    return if (start == BreakIterator.DONE) 1 else (before.length - start).coerceAtLeast(1)
}

/**
 * The words of [context], the nearest last, that a word is learned after in [model]: back to the nearest that is no
 * word to learn, as a letter of a smiley, which ends the context. A number before a hyphen, [AFTER_NUMBER], is one.
 */
fun learnableContext(context: List<String>, model: LanguageModel): List<String> =
    context.takeLastWhile { it == AFTER_NUMBER || isLearnable(it, model) && !model.personal.isCandidate(it) }

/**
 * Whether [char], typed after [textBefore], the text before the cursor, goes in the word there: a letter, a hyphen
 * or an apostrophe does, and a digit after a word with letters, as "3" of "топ-3" or "mp3"; a digit after a space or
 * another digit is a number, no word.
 */
fun goesInWord(char: Char, textBefore: () -> CharSequence): Boolean =
    char.isLetter() || char == '-' || char == '\'' || char.isDigit() && currentWord(textBefore()).isNotEmpty()

/**
 * Teaches the model of the language each word was typed in, the keyboard's [language] as its letters went in, what
 * the user types in [field], where the field allows it, and the [emails] typed in email fields, whole; [personal]
 * saves both. [models] gives a language's model, and [emails] the addresses, while they are loaded; both hold the
 * words [personal] loaded. The keyboard tells about its edits and the field's selection changes.
 */
class Learning(
    private val field: SuggestionField,
    language: () -> Language,
    models: (Language) -> LanguageModel?,
    private val emails: () -> PersonalWords?,
    private val personal: PersonalData,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var policy: () -> LearningPolicy = { LearningPolicy() }

    private val teacher = object : Teacher {
        override fun learn(
            word: String,
            context: List<String>,
            language: Language,
            kept: Boolean,
            beganField: Boolean,
        ): LearnedUse? {
            val model = teachable(language)?.takeIf { isLearnable(word, it) } ?: return null
            val now = clock()
            val rule = policy()
            val candidate = model.personal.pendingSpelling(word, now, rule)
            val spelling = learnedSpelling(word, sentenceStart = context.isEmpty(), model, kept, candidate)
            val after = learnableContext(context, model)
            log?.learnedAfter(model.personal.seen(spelling, after))
            val use = WordOccurrence(spelling, after, now, kept, beganField)
            model.personal.observe(use, rule)
            personal.changed(personalName(language))
            return LearnedUse(spelling, after, language, kept, beganField, use)
        }

        override fun learnNumberEnding(ending: String, kind: String, language: Language): LearnedUse? {
            val model = teachable(language)?.takeIf { language == Language.Russian } ?: return null
            model.personal.learnNumberEnding(kind, ending)
            personal.changed(personalName(language))
            return LearnedUse(ending, listOf(AFTER_NUMBER), language, numberKind = kind)
        }

        override fun unlearn(use: LearnedUse) {
            val words = models(use.language)?.personal
            val kind = use.numberKind
            if (kind != null) words?.unlearnNumberEnding(kind, use.spelling)
            else words?.undoOccurrence(use.spelling, use.context, use.kept, use.beganField)
            personal.changed(personalName(use.language))
        }

        override fun unlearnGlide(use: LearnedUse) {
            if (use.numberKind != null) return unlearn(use)
            val occurrence = use.occurrence ?: return
            models(use.language)?.personal?.undoRecentOccurrence(occurrence)
            personal.changed(personalName(use.language))
        }

        override fun moveGlideContext(use: LearnedUse, context: List<String>): LearnedUse {
            val occurrence = use.occurrence
            val model = models(use.language)
            if (occurrence == null || model == null) return use
            val updated = model.personal.moveRecentOccurrence(occurrence, learnableContext(context, model))
            if (updated !== occurrence) personal.changed(personalName(use.language))
            return use.copy(context = updated.context, occurrence = updated)
        }

        override fun learnNext(word: String, context: List<String>, language: Language) {
            val model = teachable(language)?.takeIf { isLearnable(word, it) } ?: return
            val after = learnableContext(context, model).ifEmpty { return }
            if (policy().uses == 1 || model.personal.learned(word) != null) {
                model.personal.learnNext(learnedSpelling(word, sentenceStart = false, model), after, clock())
                personal.changed(personalName(language))
            }
        }

        /** The model of [language] to teach: loaded, in a field that allows learning; or null. */
        private fun teachable(language: Language): LanguageModel? =
            models(language)?.takeIf { learnsFrom(field.inputType, field.imeOptions) }
    }
    private val learner = TypingLearner(field, teacher, language)
    internal val recentGlide: RecentGlidePhrase get() = learner.recentGlide
    internal val manualCapitals = ManualCapitals()

    /** Where the words the user ends and the contexts they are learned after are counted, if anywhere. */
    var log: TypingLog? = null
    internal var glideReplacements: GlideReplacementTrace? = null
    internal val expectations = EditExpectations()
    private var selectionStart = 0
    private var selectionEnd = 0

    /**
     * Where the keyboard's next edit goes: after its own edits the field has not reported yet, as when typing runs
     * ahead of the reports, or where the field last reported the cursor.
     */
    private val cursor: Int get() = expectations.cursor ?: selectionStart
    private val editEnd: Int get() = expectations.cursor ?: selectionEnd

    /**
     * What an email field held when last seen: when the field is left, the app may no longer give its text, so
     * it is kept as the user types.
     */
    private var address = ""

    /** A field starts, with the selection from [start] to [end]. */
    fun startField(start: Int, end: Int) {
        glideReplacements?.clear()
        selectionStart = minOf(start, end)
        selectionEnd = maxOf(start, end)
        expectations.clear()
        recentGlide.clear()
        manualCapitals.clear()
        address = ""
    }

    /**
     * The field's selection is now from [start] to [end], after the keyboard's edit or anything else. Returns
     * whether it was the keyboard's own edit.
     */
    fun selectionChanged(start: Int, end: Int): Boolean {
        val moved = minOf(start, end) != selectionStart || maxOf(start, end) != selectionEnd
        selectionStart = minOf(start, end)
        selectionEnd = maxOf(start, end)
        val ours = expectations.reported(selectionStart, selectionEnd)
        if (start != end || moved && !ours) glideReplacements?.clear()
        // With later edits of the keyboard still to be reported, the field's text holds them already and is ahead of
        // this cursor: the word at the cursor is read at the last one's report.
        if (expectations.cursor == null) learner.updated(selectionStart, ours)
        if (isEmailField(field.inputType)) {
            val before = field.textBeforeCursor(EMAIL_LENGTH) ?: ""
            address = "$before${field.textAfterCursor(EMAIL_LENGTH) ?: ""}".trim()
        }
        return ours
    }

    /**
     * Before the keyboard types [char]: one that goes in a word goes into the word at the cursor (see [goesInWord]),
     * any other char ends it.
     */
    fun beforeTyping(char: Char) {
        // The field is read for a digit alone: whether a word with letters is typed before it.
        val inWord = goesInWord(char) { field.textBeforeCursor(WORD_AROUND) ?: "" }
        if (inWord) {
            learner.beforeEdit(cursor, editEnd)
        } else {
            log?.wordEnded(currentWord(field.textBeforeCursor(WORD_AROUND) ?: ""))
            learner.beforeSeparator(char)
        }
    }

    /** Before backspace changes the word at the cursor. Returns whether it erases a manually shifted letter. */
    fun beforeBackspace(): Boolean {
        learner.beforeEdit(cursor, editEnd)
        val deleted = deletedCharCount(field.textBeforeCursor(WORD_AROUND) ?: "")
        val manual = manualCapitals.contains(cursorAfterEdit(cursor, editEnd, deleteBefore = deleted, inserted = 0))
        expectEdit(SuggestionEdit(deleteBefore = deleted, text = ""))
        return manual
    }

    /** Before a swipe from backspace selects words to erase: the word being typed is not learned. */
    fun beforeSelectingWords() {
        glideReplacements?.clear()
        learner.beforeSelecting()
    }

    /**
     * The keyboard made [edit] at the cursor, or in place of the selection: the field reports it next. [reverted] when
     * the edit puts back the word as the user typed it, its text, in place of autocorrect's word right before: the
     * user meant it so. [manualCapital] records a capital typed with one-shot Shift in this edit.
     */
    fun expectEdit(edit: SuggestionEdit, reverted: Boolean = false, manualCapital: Boolean = false) {
        if (reverted) learner.reverted(edit.text)
        val from = cursorAfterEdit(cursor, editEnd, edit.deleteBefore, inserted = 0)
        glideReplacements?.edited(from, editEnd + edit.deleteAfter, edit.text)
        manualCapitals.edited(from, editEnd + edit.deleteAfter, edit.text, manualCapital)
        expectations.expect(edit, selectionStart, selectionEnd)
    }

    internal fun erasedGlide(edit: SuggestionEdit, slip: GlideSlip?) {
        expectEdit(edit)
        val trace = glideReplacements ?: return
        if (slip != null && learnsFrom(field.inputType, field.imeOptions)) {
            trace.erased(slip, cursor)
        }
    }

    /**
     * Before the user's chosen [word] goes in place of the word being typed; [kept] when it is that word as typed,
     * which the user keeps on purpose although the keyboard did not know it.
     */
    fun chose(word: String, kept: Boolean = false) {
        log?.wordEnded(word)
        learner.chose(word, cursor, kept, selectionEnd = editEnd)
    }

    /** Before the glided [word] goes in at the cursor as a word of its own. Returns where it starts. */
    fun glided(word: String): Int {
        log?.wordEnded(word, glided = true)
        return learner.glided(word, cursor)
    }

    /**
     * Before the word glided last, which starts at [start], goes: erased whole, or with [instead] in its place.
     */
    fun tookBackGlide(start: Int, instead: String?) {
        learner.tookBackGlide(start, instead, cursor)
    }

    /**
     * The user left the field: the word being typed is learned, and so is the email address an email field held;
     * what was learned is saved now.
     */
    fun finishField() {
        glideReplacements?.finish()
        learner.finishField()
        val addresses = emails()
        if (addresses != null && isEmailAddress(address)) {
            addresses.learn(address, previous = null, clock())
            personal.changed(EMAILS)
        }
        address = ""
        personal.save()
    }
}

/**
 * Removes the words the user asks never to be suggested again from the model of the keyboard's [language], or the
 * [emails] in an email [field]; [models] gives a language's model while it is loaded. [personal] saves them once
 * [Learning] is done with the field.
 */
class WordRemoval(
    private val field: SuggestionField,
    private val language: () -> Language,
    private val models: (Language) -> LanguageModel?,
    private val emails: () -> PersonalWords?,
    private val personal: PersonalData,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Removes [word]: an address in an email field. */
    fun remove(word: String) {
        val email = isEmailField(field.inputType)
        val words = if (email) emails() else models(language())?.personal
        words?.remove(word, clock()) ?: return
        personal.changed(if (email) EMAILS else personalName(language()))
    }
}
