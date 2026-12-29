package com.mykboard

import android.app.AlertDialog
import android.content.Intent
import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsetsController
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import com.mykboard.core.Action
import com.mykboard.core.Engine
import com.mykboard.core.GlideLog
import com.mykboard.core.Key
import com.mykboard.core.Lang
import com.mykboard.core.Layouts
import com.mykboard.core.Touches
import com.mykboard.core.ZWNJ
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class KeyboardService : InputMethodService(), KeyboardView.Listener, PanelView.Listener {
    private lateinit var prefs: Prefs
    private var view: KeyboardView? = null
    private var panel: PanelView? = null
    private lateinit var clips: ClipHistory
    private val main = Handler(Looper.getMainLooper())
    private lateinit var worker: ExecutorService

    private var lang = Lang.EN
    private var page = Action.LETTERS

    // What the current text field allows.
    private var composes = true // false for passwords and raw terminals: keys go straight in
    private var corrects = true
    private var spaces = true
    private var learns = true

    private var theme = Theme.PHONE // of the views on screen

    /** The word being entered; underlined in the text field and not final yet. */
    private var word = ""
    private val touches = Touches.Recorder()
    private var glided = false

    /** What came before [word], see [Engine.context]. */
    private var previous: String? = null
    private var glidePrevious: String? = null

    /** The last glide, until the user keeps or rejects its word. Only while recording is on. */
    private var glideRecord: GlideLog.Entry? = null

    /** The strip shows likely next words rather than versions of [word]. */
    private var predicting = false

    /** Text removed by sliding left from backspace, to put back if the finger returns. */
    private val deleted = ArrayList<String>()

    /** Auto-capitalisation of a glided word, reapplied when another suggestion is picked. */
    private var glideShift = Shift.OFF
    private var suggestions = emptyList<String>()
    private var tapResult: Engine.TapResult? = null

    private class Correction(val typed: String, val committed: String)

    /** Set right after an autocorrection, so that backspace can undo it. */
    private var undo: Correction? = null

    private class Learned(val word: String, val times: Int, val previous: String?)

    /** A word made final with a space after it. Its [glide] is recorded once the user goes on. */
    private class Finished(
        val word: String, val previous: String?, val suggestions: List<String>, val learned: Learned?, val glide: GlideLog.Entry?,
    )

    /** Set right after a word and its space, so that backspace can take the word up again. */
    private var finished: Finished? = null

    /**
     * The word as it was when backspace returned to it, and how often it still has to be learned. It was fine
     * before, so it isn't corrected unless it changes.
     */
    private class Resumed(val word: String, val times: Int)
    private var resumed: Resumed? = null

    /** The space before the cursor was added by the keyboard, so punctuation may replace it. */
    private var autoSpace = false
    private var lastSpaceAt = 0L
    private var lastShiftAt = 0L
    @Volatile private var generation = 0

    private val engine get() = Dictionaries.engine(lang)
    private val ic: InputConnection? get() = currentInputConnection

    // --- Lifecycle --------------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        lang = prefs.lang
        worker = Executors.newSingleThreadExecutor()
        clips = ClipHistory(this) { prefs.clipboard }
        clips.start()
        Dictionaries.load(this, lang) { main.post { if (word.isEmpty()) predictNext() else if (!glided) requestSuggestions() } }
    }

    override fun onDestroy() {
        clips.stop()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        theme = prefs.theme
        val keys = KeyboardView(this, theme).also { it.listener = this }
        view = keys
        val over = PanelView(this, prefs, this).also { it.visibility = View.GONE }
        panel = over
        showPage(page)
        // Exactly as tall as the keys, also while a panel covers them.
        val root = object : FrameLayout(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                keys.measure(widthSpec, heightSpec)
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(keys.measuredHeight, View.MeasureSpec.EXACTLY))
            }
        }
        return root.apply {
            addView(keys, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(over, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        if (!restarting) justTyped = null
        super.onStartInput(info, restarting)
        resetWord()
        val type = info.inputType
        val kind = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        val text = kind == InputType.TYPE_CLASS_TEXT
        val password = text && variation in PASSWORDS ||
            kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val address = text && variation in ADDRESSES
        composes = text && !password
        spaces = composes && !address
        corrects = spaces && type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0
        learns = corrects && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        page = if (kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE || kind == InputType.TYPE_CLASS_DATETIME)
            Action.SYMBOLS else Action.LETTERS
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (theme != prefs.theme) setInputView(onCreateInputView())
        view?.let {
            it.haptics = prefs.haptics
            it.heightPercent = prefs.heightPercent
            it.longPressMs = prefs.longPressMs.toLong()
            it.side = prefs.side
            it.oneLanguage = prefs.languages.size == 1
            it.enterIcon = when (enterAction(info)) {
                EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search
                EditorInfo.IME_ACTION_DONE -> R.drawable.ic_done
                EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_SEND -> R.drawable.ic_go
                else -> R.drawable.ic_enter
            }
            // Dark or light icons on the navigation bar under the keys.
            val light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.window?.insetsController?.setSystemBarsAppearance(if (it.dark) 0 else light, light)
            it.shift = Shift.OFF
            it.requestApplyInsets()
            it.requestLayout()
        }
        lang = prefs.lang // may have been turned off in settings
        onPanelClose()
        showPage(page)
        updateAutoShift()
        predictNext()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        forgetDialog?.dismiss()
        forgetDialog = null
        super.onFinishInputView(finishingInput)
        finishWord(correct = false)
        settle()
        Dictionaries.save(this)
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, composingStart: Int, composingEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, composingStart, composingEnd)
        // The user moved the cursor away from the word being entered. Late reports of our own edits
        // always have the cursor at the end of the composing text, so they don't match.
        if (word.isNotEmpty() && composingStart >= 0 && (newStart != composingEnd || newEnd != composingEnd)) {
            ic?.finishComposingText()
            resetWord()
        }
        if (word.isEmpty()) {
            updateAutoShift()
            predictNext()
        }
    }

    /** Call [predictNext] after this. */
    private fun resetWord() {
        word = ""
        glided = false
        resumed = null
        settle()
        autoSpace = false
        glideRecord = null
        dropSuggestions()
    }

    /** The user went on, so backspace no longer returns to the last word. */
    private fun settle() {
        undo = null
        finished?.glide?.let { Dictionaries.record(this, it) }
        finished = null
    }

    // --- Context --------------------------------------------------------------------------------------

    /** The words before the cursor, for a new word starting there. */
    private fun contextHere(insideWord: Boolean): String? {
        val before = ic?.getTextBeforeCursor(64, 0)?.toString() ?: return null
        return if (!insideWord && before.lastOrNull()?.isLetterOrDigit() == true) null else Engine.context(before)
    }

    /** Offers likely next words when nothing is being typed. */
    private fun predictNext() {
        main.removeCallbacks(prediction)
        main.postDelayed(prediction, 30)
    }

    /** The context after a word just finished with a space. Some apps report their text late, or not at all. */
    private var justTyped: String? = null
    private var justTypedAt = 0L

    private fun rememberTyped(text: String?) {
        justTyped = text
        justTypedAt = SystemClock.uptimeMillis()
    }

    private val prediction = Runnable {
        if (word.isNotEmpty()) return@Runnable
        val engine = engine
        if (!spaces || !prefs.nextWords || engine == null) return@Runnable clearSuggestions()
        val before = ic?.getTextBeforeCursor(64, 0)?.toString()
        val typed = justTyped?.takeIf { before.isNullOrEmpty() || SystemClock.uptimeMillis() - justTypedAt < 300 }
        if (typed == null && before?.lastOrNull()?.isLetterOrDigit() == true) return@Runnable clearSuggestions()
        val context = typed ?: before?.let { Engine.context(it) }
        engine.mixSecondary = prefs.mixEnglish
        val request = ++generation
        worker.execute {
            if (request != generation) return@execute
            val next = engine.next(context, STRIP)
            main.post {
                if (request != generation || word.isNotEmpty()) return@post
                predicting = next.isNotEmpty()
                suggestions = if (view?.shift == Shift.OFF) next else next.map { w -> w.replaceFirstChar { it.uppercase() } }
                view?.setSuggestions(suggestions, emphasise = false)
            }
        }
    }

    // --- Keys ---------------------------------------------------------------------------------------

    override fun onKey(key: Key, x: Float, y: Float) {
        when (key.action) {
            Action.TEXT -> type(if (view?.shift != Shift.OFF && key.isLetter) key.text.uppercase() else key.text, x, y)
            Action.SPACE -> space()
            Action.BACKSPACE -> backspace()
            Action.ENTER -> enter()
            Action.SHIFT -> toggleShift()
            Action.SYMBOLS, Action.SYMBOLS2, Action.LETTERS -> showPage(key.action)
            Action.LANGUAGE -> nextLanguage()
        }
    }

    override fun onLongPress(key: Key) = showKeyboardPicker()

    private fun showKeyboardPicker() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

    override fun onRepeat(key: Key) {
        if (key.action == Action.BACKSPACE) backspace()
    }

    override fun onText(text: String) = type(text, Float.NaN, Float.NaN)

    private fun type(text: String, x: Float, y: Float) {
        justTyped = null
        val ic = ic ?: return
        settle()
        if (!composes) {
            ic.commitText(text, 1)
        } else if (text[0].isLetter() || word.isNotEmpty() && !glided && isWordPart(text)) {
            ic.beginBatchEdit()
            if (glided) {
                finishWord(correct = false)
                ic.commitText(" ", 1)
            }
            autoSpace = false
            glideRecord = null // no longer the glided word
            if (word.isEmpty()) previous = contextHere(insideWord = false)
            touches.add(word.length, x, y)
            word += text
            tapResult = null
            ic.setComposingText(word, 1)
            ic.endBatchEdit()
            requestSuggestions()
        } else {
            ic.beginBatchEdit()
            finishWord(correct = text in ENDS_WORD)
            if (autoSpace && text in ENDS_WORD && ic.getTextBeforeCursor(1, 0) == " ") {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$text ", 1)
            } else {
                autoSpace = false
                ic.commitText(text, 1)
            }
            ic.endBatchEdit()
            dropSuggestions()
            predictNext()
        }
        afterCharacter()
    }

    /** Characters that belong to a word but can't start one. */
    private fun isWordPart(text: String) = text == "'" || text == ZWNJ || text[0].isDigit()

    private fun afterCharacter() {
        if (view?.shift == Shift.ON) view?.shift = Shift.OFF
        if (word.isEmpty()) updateAutoShift()
    }

    private fun space() {
        val ic = ic ?: return
        val now = SystemClock.uptimeMillis()
        ic.beginBatchEdit()
        val hadWord = word.isNotEmpty()
        settle()
        val corrected = finishWord(correct = true, spaceFollows = true)
        val before = if (hadWord || !spaces || now - lastSpaceAt > 600) "" else ic.getTextBeforeCursor(2, 0) ?: ""
        if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
        } else {
            ic.commitText(" ", 1)
        }
        ic.endBatchEdit()
        undo = corrected
        autoSpace = false
        lastSpaceAt = now
        rememberTyped(if (hadWord) previous else null)
        dropSuggestions()
        if (page != Action.LETTERS && composes) showPage(Action.LETTERS)
        updateAutoShift()
        predictNext()
    }

    private fun backspace() {
        justTyped = null
        val ic = ic ?: return
        val undoing = undo
        val last = finished
        undo = null
        finished = null
        autoSpace = false
        when {
            undoing != null && ic.getTextBeforeCursor(undoing.committed.length + 1, 0)?.toString() == undoing.committed + " " -> {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(undoing.committed.length + 1, 0)
                ic.commitText(undoing.typed + " ", 1)
                ic.endBatchEdit()
                if (learns) engine?.rejectCorrection(undoing.typed)
            }
            glided -> {
                ic.commitText("", 1)
                resetWord()
            }
            word.isNotEmpty() -> {
                glideRecord = null
                word = word.dropLast(1)
                if (word.isEmpty()) {
                    ic.commitText("", 1)
                    dropSuggestions()
                } else {
                    ic.setComposingText(word, 1)
                    requestSuggestions()
                }
            }
            !ic.getSelectedText(0).isNullOrEmpty() -> {
                last?.glide?.let { Dictionaries.record(this, it) }
                ic.commitText("", 1)
            }
            else -> {
                val before = ic.getTextBeforeCursor(128, 0)?.toString().orEmpty()
                val typing = view?.visibility == View.VISIBLE // rather than in a panel
                val returns = last != null && typing && before.endsWith(last.word + " ")
                if (!returns) last?.glide?.let { Dictionaries.record(this, it) }
                if (before.isEmpty()) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                } else {
                    val length = lastCharacterLength(before)
                    ic.beginBatchEdit()
                    ic.deleteSurroundingText(length, 0)
                    if (returns) resume(ic, last!!) else if (typing) resumeWordBefore(ic, before.dropLast(length))
                    ic.endBatchEdit()
                }
            }
        }
        if (word.isEmpty()) {
            updateAutoShift()
            predictNext()
        }
    }

    /** Takes up the word just finished, with the suggestions it had, as if it had not been chosen yet. */
    private fun resume(ic: InputConnection, last: Finished) {
        last.learned?.let { engine?.unlearn(it.word, it.times, it.previous) }
        resume(ic, last.word, last.previous, last.learned?.times ?: 1)
        glideRecord = last.glide
        if (last.suggestions.isEmpty()) return requestSuggestions()
        dropSuggestions()
        // The word itself first, as that is what space will commit.
        suggestions = (listOf(last.word) + last.suggestions.take(STRIP)).distinct()
        view?.setSuggestions(suggestions.take(STRIP), emphasise = true)
    }

    /** Takes up an earlier word if the cursor, with [before] in front of it, is now right after it. */
    private fun resumeWordBefore(ic: InputConnection, before: String) {
        if (!composes || ic.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetterOrDigit() == true) return
        val text = LAST_WORD.find(before)?.value ?: return
        resume(ic, text, Engine.context(before.dropLast(text.length)), times = 0)
        requestSuggestions()
    }

    /** Makes [text], which must be right before the cursor, the word being entered again. */
    private fun resume(ic: InputConnection, text: String, context: String?, times: Int) {
        ic.deleteSurroundingText(text.length, 0)
        ic.setComposingText(text, 1)
        word = text.replace('’', '\'')
        previous = context
        touches.clear()
        resumed = Resumed(word, times)
        updateAutoShift()
    }

    override fun onDeleteWords(total: Int) {
        justTyped = null
        val ic = ic ?: return
        if (word.isNotEmpty()) {
            ic.finishComposingText()
            resetWord()
        }
        settle()
        autoSpace = false
        while (deleted.size < total) {
            val before = ic.getTextBeforeCursor(128, 0)?.toString().orEmpty()
            val chunk = LAST_CHUNK.find(before)?.value.orEmpty()
            if (chunk.isEmpty()) break
            ic.deleteSurroundingText(chunk.length, 0)
            deleted += chunk
        }
        while (deleted.size > total) ic.commitText(deleted.removeAt(deleted.size - 1), 1)
    }

    override fun onDeleteWordsEnd() {
        deleted.clear()
        dropSuggestions()
        updateAutoShift()
        predictNext()
    }

    /** Emoji and combined letters take several chars but should go in one press. */
    private fun lastCharacterLength(text: String): Int {
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val end = it.last()
        return end - it.previous().coerceAtLeast(0)
    }

    private fun enterAction(info: EditorInfo): Int =
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE
        else info.imeOptions and EditorInfo.IME_MASK_ACTION

    private fun enter() {
        justTyped = null
        val ic = ic ?: return
        finishWord(correct = false)
        settle()
        autoSpace = false
        dropSuggestions()
        when (val action = currentInputEditorInfo?.let(::enterAction) ?: EditorInfo.IME_ACTION_NONE) {
            EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED -> sendKeyChar('\n')
            else -> ic.performEditorAction(action)
        }
        updateAutoShift()
        predictNext()
    }

    override fun onMoveCursor(steps: Int) {
        justTyped = null
        finishWord(correct = false)
        settle()
        autoSpace = false
        dropSuggestions()
        val key = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(key) }
        predictNext()
    }

    // --- Shift, pages, languages --------------------------------------------------------------------

    private fun toggleShift() {
        val view = view ?: return
        val now = SystemClock.uptimeMillis()
        view.shift = when {
            view.shift == Shift.CAPS -> Shift.OFF
            now - lastShiftAt < 350 -> Shift.CAPS
            view.shift == Shift.ON -> Shift.OFF
            else -> Shift.ON
        }
        lastShiftAt = now
    }

    private fun updateAutoShift() {
        val view = view ?: return
        if (view.shift == Shift.CAPS || SystemClock.uptimeMillis() - lastShiftAt < 350) return
        val type = currentInputEditorInfo?.inputType ?: 0
        val caps = !lang.rtl && type != 0 && (ic?.getCursorCapsMode(type) ?: 0) != 0
        view.shift = if (caps) Shift.ON else Shift.OFF
    }

    private fun showPage(target: Action) {
        page = target
        val view = view ?: return
        view.lang = lang
        val digits = prefs.numberRow
        view.letterRows = if (digits) 5 else 4
        view.layout = when (target) {
            Action.SYMBOLS -> Layouts.symbols(lang, second = false)
            Action.SYMBOLS2 -> Layouts.symbols(lang, second = true)
            else -> if (digits) Layouts.lettersWithDigits(lang) else Layouts.letters(lang)
        }
        view.glideEnabled = composes && target == Action.LETTERS
    }

    /** With only one language turned on, the globe key offers Android's other keyboards instead. */
    private fun nextLanguage() {
        val next = Lang.after(lang, prefs.languages)
        if (next == lang) return showKeyboardPicker()
        finishWord(correct = false)
        settle()
        dropSuggestions()
        lang = next
        prefs.lang = next
        view?.shift = Shift.OFF
        showPage(Action.LETTERS)
        updateAutoShift()
        predictNext()
    }

    // --- Tools and panels ---------------------------------------------------------------------------

    override fun onTool(tool: Tool) {
        val view = view ?: return
        when (tool) {
            Tool.EMOJI -> showPanel { showEmoji(view.bottomInset) }
            Tool.CLIPBOARD -> showPanel { showClips(clips.list(), prefs.clipboard, view.bottomInset) }
            Tool.VOICE -> startVoice()
            Tool.ONE_HANDED -> moveKeys(if (view.side == Side.FULL) Side.RIGHT else Side.FULL)
            Tool.FULL_WIDTH -> moveKeys(Side.FULL)
            Tool.OTHER_SIDE -> moveKeys(if (view.side == Side.LEFT) Side.RIGHT else Side.LEFT)
            Tool.SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Tool.MORE -> Unit
        }
    }

    private fun moveKeys(side: Side) {
        prefs.side = side
        view?.side = side
    }

    private fun showPanel(show: PanelView.() -> Unit) {
        finishWord(correct = false)
        settle()
        dropSuggestions()
        panel?.show()
        view?.visibility = View.INVISIBLE
    }

    override fun onPanelClose() {
        panel?.visibility = View.GONE
        view?.visibility = View.VISIBLE
        predictNext()
    }

    override fun onPanelText(text: String) {
        justTyped = null
        settle()
        autoSpace = false
        ic?.commitText(text, 1)
    }

    override fun onPanelBackspace() = backspace()

    override fun onClearClips() {
        clips.clear()
        view?.let { panel?.showClips(clips.list(), prefs.clipboard, it.bottomInset) }
    }

    /** Hands over to the phone's voice keyboard, which returns here by itself when done. */
    private fun startVoice() {
        val manager = getSystemService(InputMethodManager::class.java)
        for (method in manager.enabledInputMethodList) {
            val voice = manager.getEnabledInputMethodSubtypeList(method, true).firstOrNull { it.mode == "voice" } ?: continue
            finishWord(correct = false)
            clearSuggestions()
            switchInputMethod(method.id, voice)
            return
        }
        Toast.makeText(this, "No voice typing is turned on in Android's keyboard settings", Toast.LENGTH_LONG).show()
    }

    // --- Words --------------------------------------------------------------------------------------

    /** Makes the current word final. Returns the correction if autocorrect changed it. */
    private fun finishWord(correct: Boolean, spaceFollows: Boolean = false): Correction? {
        if (word.isEmpty()) return null
        val typed = word
        val returned = resumed?.takeIf { it.word == typed }
        var result = typed
        if (correct && !glided && returned == null && corrects && prefs.autocorrect) {
            val tap = tapResult?.takeIf { it.typed == typed } ?: engine?.tap(typed, previous, touches = touches.of(typed.length))
            tap?.correction?.let { result = it }
        }
        // An unchanged word is already in the field. Committing it would write it twice if the app or
        // Android has finalised it in the meantime, as happens when the keyboard closes.
        if (result == typed) ic?.finishComposingText() else ic?.commitText(result, 1)
        val learned = learn(result, returned?.times ?: 1)
        if (spaceFollows && result == typed && returned?.times != 0) {
            // Suggestions for fewer letters may still be on show.
            val current = glided || returned != null || tapResult?.typed == typed
            finished = Finished(result, previous, if (current) suggestions else emptyList(), learned, chosen(result))
        } else {
            keepRecord(result)
        }
        previous = contextAfter(result)
        word = ""
        glided = false
        resumed = null
        tapResult = null
        return if (result != typed) Correction(typed, result) else null
    }

    private fun learn(text: String, times: Int = 1): Learned? {
        val engine = engine ?: return null
        if (times == 0 || !learns || text.none { it.isLetter() } || text.any { it.isDigit() || it.isWhitespace() } || text.length < 2 && !lang.rtl && !isWord(text)) return null
        return Learned(learnable(text), times, previous).also { engine.learn(it.word, times, previous) }
    }

    /** The context once [text] follows [previous]. A correction can be two words, as in «فکر کردم». */
    private fun contextAfter(text: String) = Engine.context(previous, text.split(' ').joinToString(" ", transform = ::learnable))

    private fun isWord(text: String) = engine?.isKnown(text) == true

    private fun keepRecord(text: String) {
        chosen(text)?.let { Dictionaries.record(this, it) }
    }

    /** Takes the last glide, with the word the user settled on. */
    private fun chosen(text: String): GlideLog.Entry? =
        glideRecord?.let { GlideLog.Entry(it.lang, text, it.first, it.previous, it.xs, it.ys) }.also { glideRecord = null }

    /** "Hello" at the start of a sentence teaches "hello"; unknown capitalised words stay names. */
    private fun learnable(text: String) = engine?.usualForm(text) ?: text

    override fun onGlideStart() {
        glidePrevious = if (word.isNotEmpty()) contextAfter(word) else contextHere(insideWord = true)
    }

    override fun onGlide(xs: FloatArray, ys: FloatArray, count: Int): Boolean {
        generation++ // drops a progress result that is still on its way
        val engine = engine ?: return false
        engine.mixSecondary = prefs.mixEnglish
        val found = engine.glide(xs, ys, count, glidePrevious)
        val ic = ic ?: return false
        if (found.isEmpty()) {
            clearSuggestions()
            return false
        }
        ic.beginBatchEdit()
        val hadWord = word.isNotEmpty()
        finishWord(correct = true)
        val before = ic.getTextBeforeCursor(1, 0)?.lastOrNull()
        if (spaces && before != null && (hadWord || before.isLetterOrDigit() || before in ".,!?;:،؛؟)")) ic.commitText(" ", 1)
        glideShift = view?.shift ?: Shift.OFF
        suggestions = found.map(::applyGlideShift).distinct()
        word = suggestions[0]
        glided = true
        previous = glidePrevious
        predicting = false
        glideRecord = if (prefs.recordGlides && learns) GlideLog.Entry(lang, word, word, previous, xs, ys) else null
        settle()
        autoSpace = false
        ic.setComposingText(word, 1)
        ic.endBatchEdit()
        view?.setSuggestions(suggestions.take(STRIP), emphasise = true)
        if (view?.shift == Shift.ON) view?.shift = Shift.OFF
        return true
    }

    override fun onGlideProgress(xs: FloatArray, ys: FloatArray, count: Int) {
        val engine = engine ?: return
        engine.mixSecondary = prefs.mixEnglish
        val request = ++generation
        val context = glidePrevious
        worker.execute {
            if (request != generation) return@execute
            val found = engine.glide(xs, ys, count, context)
            main.post { if (request == generation && found.isNotEmpty()) view?.setSuggestions(found.take(STRIP), emphasise = true) }
        }
    }

    private fun applyGlideShift(text: String) = when (glideShift) {
        Shift.OFF -> text
        Shift.ON -> text.replaceFirstChar { it.uppercase() }
        Shift.CAPS -> text.uppercase()
    }

    private fun requestSuggestions() {
        val engine = engine ?: return clearSuggestions()
        engine.mixSecondary = prefs.mixEnglish
        val typed = word
        val context = previous
        val touched = touches.of(typed.length)
        val request = ++generation
        worker.execute {
            if (request != generation) return@execute
            val result = engine.tap(typed, context, touches = touched)
            main.post {
                if (request == generation && word == typed) {
                    tapResult = result
                    predicting = false
                    showTapResult(result)
                }
            }
        }
    }

    private fun showTapResult(result: Engine.TapResult) {
        val replaces = corrects && prefs.autocorrect && result.correction != null && result.typed != resumed?.word
        // First what space will commit, then the literal text, then the rest.
        val words = (if (replaces) listOf(result.correction!!, result.typed) else listOf(result.typed)) + result.words
        suggestions = words.distinct()
        view?.setSuggestions(suggestions.take(STRIP), emphasise = true)
    }

    /**
     * Forgets the suggestions, but leaves the old words in the strip until [predictNext] or [requestSuggestions]
     * has new ones, a moment later. An empty strip shows the tools, which would flash up after every word.
     */
    private fun dropSuggestions() {
        generation++
        suggestions = emptyList()
        predicting = false
        tapResult = null
    }

    private fun clearSuggestions() {
        dropSuggestions()
        view?.setSuggestions(emptyList(), emphasise = false)
    }

    override fun onSuggestion(index: Int) {
        val picked = suggestions.getOrNull(index) ?: return
        val ic = ic ?: return
        if (word.isEmpty() && !predicting) return
        val literal = !predicting && !glided && picked == word
        // Choosing the text as typed is a deliberate "this is a word".
        val times = resumed?.takeIf { it.word == picked && it.times > 0 }?.times ?: if (literal) 2 else 1
        ic.beginBatchEdit()
        if (predicting) {
            previous = contextHere(insideWord = true)
            val last = ic.getTextBeforeCursor(1, 0)?.lastOrNull()
            if (last != null && !last.isWhitespace() && last !in OPENING) ic.commitText(" ", 1)
        }
        ic.commitText(picked, 1)
        if (spaces) ic.commitText(" ", 1)
        ic.endBatchEdit()
        val last = Finished(picked, previous, suggestions, learn(picked, times), chosen(picked))
        val next = contextAfter(picked)
        resetWord()
        finished = last
        autoSpace = spaces
        rememberTyped(if (spaces) next else null)
        if (view?.shift == Shift.ON) view?.shift = Shift.OFF
        updateAutoShift()
        predictNext()
    }

    /** Offers to forget a learned word. */
    override fun onSuggestionHeld(word: String) {
        val token = view?.windowToken ?: return
        val engine = engine ?: return
        if (!engine.user.remembers(word)) {
            val text = if (engine.isOffered(word)) "“$word” comes from the dictionary" else "“$word” hasn't been learned"
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
            return
        }
        val lang = lang
        val dialog = AlertDialog.Builder(ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_DayNight))
            .setMessage(forgetMessage(word, !engine.isOffered(word)))
            .setPositiveButton("Forget") { _, _ -> Dictionaries.forget(this, lang, word, ::refreshAfterForgetting) }
            .setNegativeButton("Cancel", null)
            .create()
        // A dialog of the keyboard itself, which leaves the text field focused.
        dialog.window!!.apply {
            attributes = attributes.also { it.token = token }
            setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
            addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        }
        forgetDialog = dialog
        dialog.show()
    }

    private var forgetDialog: AlertDialog? = null

    private fun refreshAfterForgetting() {
        tapResult = null
        when {
            word.isEmpty() -> predictNext()
            !glided -> requestSuggestions()
        }
    }

    private companion object {
        const val STRIP = 3

        /** Characters that a word follows without a space. */
        const val OPENING = "([{<«“‘\"'/\\-–—_@#"

        /** The last word with the spaces after it, or a run of anything else. */
        val LAST_CHUNK = Regex("""\S+\s*$|\s+$""")

        /** A word at the end, with letters, marks, digits, apostrophes and half-spaces, starting with a letter. */
        val LAST_WORD = Regex("(?<![\\p{L}\\p{M}\\p{N}'’\u200C])\\p{L}[\\p{L}\\p{M}\\p{N}'’\u200C]*$")
        val ENDS_WORD = setOf(".", ",", "!", "?", ";", ":", "،", "؛", "؟", "…", ")")
        val PASSWORDS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )
        val ADDRESSES = setOf(
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )
    }
}
