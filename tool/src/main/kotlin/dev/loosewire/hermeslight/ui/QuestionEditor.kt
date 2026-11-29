package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelStore
import com.thelightphone.lp3Keyboard.ui.LayoutOptions
import com.thelightphone.lp3Keyboard.ui.SpecialKey
import com.thelightphone.lp3Keyboard.ui.viewmodel.EnQwertyLp3KeyboardViewModel
import com.thelightphone.lp3Keyboard.ui.viewmodel.Lp3RepeatableKeyboardCallback
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightThemeTokens
import dev.loosewire.hermeslight.SecureEntryBuffer
import dev.loosewire.hermeslight.ui.common.BindScreenWheel
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.consumeBackKey
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * One private answer, entered with the real LP3 keyboard.
 *
 * [secure] keeps the answer out of Compose state and text: [TextFieldState] holds only one mask
 * character per code point, and the answer itself lives in [SecureEntryBuffer]. The state is made
 * with `remember { TextFieldState() }`, never `rememberTextFieldState`, so it cannot be restored
 * after process death. Normal text uses the same buffer and callback path but is displayed verbatim.
 *
 * The wheel click submits a non-empty answer; a hold starts dictation and the supplied callback
 * inserts the finished transcript at the cursor without touching a composer or draft. While the
 * host reports [voiceBusy] or the editor's own hold is active, submit is ignored and the hint is a
 * safe status line, never partial text. BACK and the SDK top-bar back discard the answer. No partial
 * transcript is shown, and a secure field only ever reveals bullets while typing.
 */
@Composable
fun QuestionEditor(
    title: String,
    secure: Boolean,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    onHoldStart: ((String) -> Unit) -> Unit,
    onHoldEnd: () -> Unit,
    onHoldCancel: () -> Unit,
    voiceBusy: Boolean = false,
) {
    val session = remember(secure) { QuestionEditorSession(secure, TextFieldState()) }
    val voiceActiveState = remember { mutableStateOf(false) }
    val voiceActive by voiceActiveState

    val currentOnSubmit by rememberUpdatedState(onSubmit)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentOnHoldCancel by rememberUpdatedState(onHoldCancel)
    val currentVoiceBusy by rememberUpdatedState(voiceBusy)

    val submitAction: () -> Unit =
        remember(session) {
            {
                if (session.active && !voiceActiveState.value && !currentVoiceBusy && !session.buffer.isEmpty) {
                    session.submit { answer -> currentOnSubmit(answer) }
                }
            }
        }
    val cancelAction: () -> Unit =
        remember(session) {
            {
                voiceActiveState.value = false
                session.cancel { currentOnCancel() }
            }
        }
    val holdStartAction: () -> Unit =
        remember(session) {
            {
                if (session.active) {
                    voiceActiveState.value = true
                    currentOnHoldStart { transcript -> session.insert(transcript) }
                }
            }
        }
    val holdEndAction: () -> Unit =
        remember(session) {
            {
                voiceActiveState.value = false
                if (session.active) currentOnHoldEnd()
            }
        }
    val holdCancelAction: () -> Unit =
        remember(session) {
            {
                voiceActiveState.value = false
                if (session.active) currentOnHoldCancel()
            }
        }

    val keyboardOptions = rememberKeyboardOptions()
    // Secure entry opts out of swipe prediction and the keyboard's voice key. Answers never enter
    // a dictionary or store; onSubmitWord only inserts the word the keyboard hands us.
    val secureKeyboardOptions =
        remember(keyboardOptions) {
            MutableStateFlow(keyboardOptions.value.copy(displayVoice = false, swipeEnabled = false))
        }
    if (secure) {
        LaunchedEffect(keyboardOptions) {
            keyboardOptions.collect { options ->
                secureKeyboardOptions.value = options.copy(displayVoice = false, swipeEnabled = false)
            }
        }
    }
    val activeKeyboardOptions = if (secure) secureKeyboardOptions else keyboardOptions

    val keyboardCallback =
        remember(session) {
            QuestionEditorKeyboardCallback(session, submitAction)
        }
    val keyboardViewModel =
        remember(keyboardCallback, activeKeyboardOptions) {
            EnQwertyLp3KeyboardViewModel<Unit>(
                keyboardCallback,
                keyboardOptionsFlow = activeKeyboardOptions,
                optionsForLayout = { LayoutOptions(!it.isRootLayout) },
            )
        }
    // A directly constructed ViewModel is not owned by a ViewModelStore, so its viewModelScope
    // would outlive the screen. Give it one and clear it on dispose; clear() runs onCleared,
    // which cancels held keys, while ViewModel itself closes viewModelScope through its closeables.
    val keyboardStore =
        remember(keyboardViewModel) {
            ViewModelStore().apply { put("question-keyboard", keyboardViewModel) }
        }

    DisposableEffect(keyboardStore) {
        onDispose {
            keyboardViewModel.cancelHeldKeys()
            keyboardStore.clear()
        }
    }
    DisposableEffect(session) {
        onDispose {
            voiceActiveState.value = false
            session.dispose()
            currentOnHoldCancel()
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background)
                .consumeBackKey(cancelAction),
    ) {
        if (voiceActive || voiceBusy) {
            // Safe status only: a secure take must never show partial plaintext.
            HintLine(if (voiceActive) "listening · release to insert" else "transcribing…")
        }
        LightTextInputEditor(
            title = title,
            state = session.state,
            onSubmit = { submitAction() },
            onBack = cancelAction,
            viewModel = keyboardViewModel,
            modifier = Modifier.weight(1f),
            submitLabel = "SUBMIT",
        )
    }

    BindScreenWheel(
        onClick = submitAction,
        onUp = { if (voiceActive) holdCancelAction() },
        onDown = { if (voiceActive) holdCancelAction() },
        onHoldStart = holdStartAction,
        onHoldEnd = holdEndAction,
        onHoldCancel = holdCancelAction,
    )
}

@OptIn(ExperimentalFoundationApi::class)
private class QuestionEditorSession(
    private val secure: Boolean,
    val state: TextFieldState,
) {
    val buffer = SecureEntryBuffer()
    var active: Boolean = true
        private set

    fun insert(text: CharSequence) {
        if (!active || text.isEmpty()) return
        syncSelection()
        buffer.insert(text)
        render()
    }

    fun backspace() {
        if (!active) return
        syncSelection()
        if (buffer.backspace()) render()
    }

    fun deleteWordBackward() {
        if (!active) return
        syncSelection()
        if (buffer.deleteWordBackward()) render()
    }

    fun submit(onValue: (String) -> Unit): Boolean {
        if (!active || buffer.isEmpty) return false
        active = false
        try {
            buffer.consume(onValue)
        } finally {
            clearUiText()
        }
        return true
    }

    fun cancel(onCancel: () -> Unit): Boolean {
        if (!active) return false
        active = false
        buffer.clear()
        clearUiText()
        onCancel()
        return true
    }

    fun dispose() {
        active = false
        buffer.clear()
        clearUiText()
    }

    private fun syncSelection() {
        val start = state.selection.min
        val end = state.selection.max
        if (secure) {
            buffer.setSelection(
                buffer.textOffsetForMaskOffset(start),
                buffer.textOffsetForMaskOffset(end),
            )
        } else {
            buffer.setSelection(start, end)
        }
    }

    private fun render() {
        if (!active) return
        val shown = buffer.displayText(secure)
        val selectionStart =
            if (secure) buffer.maskOffsetFor(buffer.selectionStart) else buffer.selectionStart
        val selectionEnd =
            if (secure) buffer.maskOffsetFor(buffer.selectionEnd) else buffer.selectionEnd
        state.edit {
            if (asCharSequence().toString() != shown) {
                replace(0, length, shown)
            }
            selection = TextRange(selectionStart, selectionEnd)
        }
        state.undoState.clearHistory()
    }

    private fun clearUiText() {
        state.edit {
            replace(0, length, "")
            selection = TextRange.Zero
        }
        state.undoState.clearHistory()
    }
}

private class QuestionEditorKeyboardCallback(
    private val session: QuestionEditorSession,
    private val submit: () -> Unit,
) : Lp3RepeatableKeyboardCallback {
    override fun onKeyPressed(code: Int) = Unit

    override fun onSpecialKeyPressed(key: SpecialKey) {
        if (key == SpecialKey.Space) session.insert(" ")
    }

    override fun onKeyReleased(code: Int) {
        insertCodePoint(code)
    }

    override fun onSpecialKeyReleased(key: SpecialKey) {
        when (key) {
            SpecialKey.Backspace -> session.backspace()
            SpecialKey.Return -> submit()
            else -> Unit
        }
    }

    override fun onKeyLongPressed(code: Int) = Unit

    override fun onSpecialKeyLongPressed(key: SpecialKey) {
        if (key == SpecialKey.Backspace) session.deleteWordBackward()
    }

    override fun onKeyRepeated(code: Int) {
        insertCodePoint(code)
    }

    override fun onSpecialKeyRepeated(key: SpecialKey) {
        if (key == SpecialKey.Space) session.insert(" ")
    }

    override fun onSubmitWord(word: CharSequence) {
        session.insert(word)
    }

    private fun insertCodePoint(code: Int) {
        if (!Character.isValidCodePoint(code)) return
        session.insert(String(Character.toChars(code)))
    }
}
