package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import dev.loosewire.hermeslight.RETRY_TRANSCRIPT_ACTION
import dev.loosewire.hermeslight.Route
import dev.loosewire.hermeslight.blockingDecisionFocusId
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.ThreadNotices
import dev.loosewire.hermeslight.ui.common.ThreadPane
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberThreadReader

/**
 * A full session transcript with explicit prompt and blocking-decision actions.
 *
 * Wheel-up at the oldest loaded row asks for an older window only while more exist. Wheel-down
 * at the newest row enters the pinned composer; up from the composer selects the newest row.
 * Neither boundary transition reloads or wraps the transcript.
 *
 * A live voice take replaces the transcript and composer with the listening panel while keeping
 * the same [WheelScroll] binding, so release and turn-to-cancel are never lost mid-gesture.
 */
@Composable
internal fun ThreadScreen(
    state: ThreadUi,
    actions: ThreadActions,
    wheelState: ConversationWheelFocus,
) {
    val colors = LightThemeTokens.colors
    val error = state.error
    // Yes (or the first clarify option) is the blocking decision target; restore must not bury it
    // under the saved reading position.
    val decisionFocusId = state.messages.blockingDecisionFocusId()
    var focus by wheelState.thread
    val rows = remember(state.messages) { state.messages.readerRows() }
    val reader =
        rememberThreadReader(
            sessionId = state.sessionId,
            messages = rows,
            onPositionChanged = actions.onPositionChanged,
            onAction = actions.onAction,
            onLongPress = actions.onPromptActions,
            initialFocusId = decisionFocusId,
        )

    // The reader owns scrolling; the screen only transfers wheel control to its selection.
    LaunchedEffect(decisionFocusId, reader.restorationCompleted) {
        if (reader.restorationCompleted && decisionFocusId != null) {
            // Disabled expired options can receive attention, never activation.
            focus = ThreadWheelFocus.Thread
        }
    }

    var seenComposer by remember(state.sessionId) { mutableStateOf(state.composer) }
    LaunchedEffect(state.composer) {
        if (state.composer != seenComposer) {
            seenComposer = state.composer
            if (decisionFocusId == null && state.composer.isNotBlank()) focus = ThreadWheelFocus.Send
        }
    }

    val voiceActive = state.voicePhase != VoicePhase.Idle
    val listening = state.voicePhase == VoicePhase.Listening
    LaunchedEffect(state.attachments.isEmpty()) {
        if (state.attachments.isEmpty() && focus == ThreadWheelFocus.Attachments) focus = ThreadWheelFocus.Composer
    }
    // The stop target only exists while a turn runs; never strand focus on a control that is gone.
    LaunchedEffect(state.running) {
        if (!state.running && focus == ThreadWheelFocus.Stop) focus = ThreadWheelFocus.Send
    }

    fun sendDraft() {
        // The running flag never turns Send into Stop: a running turn queues the same arrow.
        if (state.canSendDraft()) actions.onSubmit(state.composer)
    }
    // A stop target that no longer exists never keeps focus: fall back to Send immediately.
    val wheelFocus =
        when {
            focus == ThreadWheelFocus.Stop && !state.running -> ThreadWheelFocus.Send
            focus == ThreadWheelFocus.Latest && !reader.showLatest -> ThreadWheelFocus.Composer
            else -> focus
        }

    val openFile = reader.openFile?.file
    val fileState by rememberFileReadState(openFile?.path, actions.readFile)
    openFile?.let { file ->
        FileViewerScreen(file, fileState) {
            reader.closeFile()
            focus = ThreadWheelFocus.Thread
        }
        return
    }

    // The failed-row actions sheet replaces the transcript like every other overlay; the wheel's
    // hold stays voice push-to-talk because this screen is not mounted while it is open.
    state.promptActions?.let { sheet ->
        PromptActionsSheet(
            body = sheet.body,
            deletable = sheet.deletable,
            withheldReason = sheet.withheldReason,
            retryable = sheet.retryable,
            onDelete = {
                sheet.sessionId?.let { actions.onAction("dismissFailed:${sheet.promptId}") }
                actions.onClosePromptActions()
            },
            onRetry = {
                actions.onAction("retry:${sheet.promptId}")
                actions.onClosePromptActions()
            },
            onClose = actions.onClosePromptActions,
        )
        return
    }

    WheelScroll(
        turnSensitivity =
            when {
                voiceActive -> WheelTurnSensitivity.Immediate
                wheelFocus == ThreadWheelFocus.Thread -> WheelTurnSensitivity.Row
                else -> WheelTurnSensitivity.Deliberate
            },
        onUp = {
            when {
                voiceActive -> if (listening) actions.onHoldCancel()
                wheelFocus == ThreadWheelFocus.Thread ->
                    if (loadsOlderOnWheelUp(reader.moveUp(), state.hasOlder)) {
                        actions.onLoadOlder()
                    }
                wheelFocus == ThreadWheelFocus.Composer && state.messages.isNotEmpty() -> {
                    reader.focusLast()
                    focus = wheelFocus.previous(hasMessages = true)
                }
                else ->
                    focus =
                        wheelFocus.previous(
                            hasMessages = state.messages.isNotEmpty(),
                            hasAttachments = state.attachments.isNotEmpty(),
                            running = state.running,
                        )
            }
        },
        onDown = {
            when {
                voiceActive -> if (listening) actions.onHoldCancel()
                wheelFocus == ThreadWheelFocus.Thread -> {
                    if (!reader.moveDown()) focus = wheelFocus.next(hasMessages = state.messages.isNotEmpty())
                }
                else ->
                    focus =
                        wheelFocus.next(
                            hasMessages = state.messages.isNotEmpty(),
                            hasAttachments = state.attachments.isNotEmpty(),
                            running = state.running,
                            hasLatest = reader.showLatest,
                        )
            }
        },
        onClick = {
            if (!voiceActive) {
                when (wheelFocus) {
                    ThreadWheelFocus.Thread -> {
                        val focused = reader.focusedMessage()
                        val action = focused?.action
                        when {
                            focused?.promptLongPress == true || focused?.file != null ||
                                action != null || focused?.decisionOption == true -> reader.activate()
                            reader.focusedMessage()?.kind == ThreadMessageKind.Tool ||
                                reader.focusedMessage()?.kind == ThreadMessageKind.Reasoning -> reader.activate()
                            state.canSendDraft() -> actions.onSubmit(state.composer)
                            else -> actions.onAction("compose")
                        }
                    }
                    ThreadWheelFocus.Attach -> actions.onAction("attach")
                    ThreadWheelFocus.Attachments -> state.attachments.forEach { actions.onRemoveAttachment(it.id) }
                    ThreadWheelFocus.Model -> actions.onOpenModels()
                    ThreadWheelFocus.Stop -> actions.onAction("stop")
                    ThreadWheelFocus.Composer -> actions.onAction("compose")
                    ThreadWheelFocus.Send -> sendDraft()
                    ThreadWheelFocus.Latest -> {
                        reader.jumpToLatest()
                        focus = ThreadWheelFocus.Composer
                    }
                }
            }
        },
        onBack = actions.onBack,
        onLongBack = actions.onLongBack,
        onHoldStart = actions.onHoldStart,
        onHoldEnd = actions.onHoldEnd,
        onHoldCancel = actions.onHoldCancel,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.background),
        ) {
            CompactTopBar(
                title = state.botName.ifBlank { state.title.ifBlank { "Thread" } },
                modelLabel = state.modelSelector.ambientModelLabel(),
                backLabel = Route.Thread.leadingLabel,
                onBack = actions.onMenu,
                status = state.status,
                onStatusLongPress = actions.onDiagnostics,
            )
            if (voiceActive) {
                ListeningPanel(
                    phase = state.voicePhase,
                    level = state.voiceLevel,
                    partial = state.voicePartial,
                    modifier = Modifier.weight(1f),
                )
            } else {
                state.voiceFeedback?.let { HintLine(it) }

                // The failed-load transcript carries its own error and retry rows.
                val loadFailureShown = state.messages.any { it.action == RETRY_TRANSCRIPT_ACTION }
                when {
                    state.loading && state.messages.isEmpty() -> HintLine("loading transcript…")
                    state.loadingOlder -> HintLine("loading older…")
                    error != null && !loadFailureShown -> HintLine(error)
                }
                if (state.loadingOlder && error != null) {
                    HintLine("older load failed — turn at the top to retry")
                }

                ThreadNotices(notices = state.notices)
                ThreadPane(
                    messages = rows,
                    emptyText = state.emptyText,
                    reader = reader,
                    agentLabel = state.botName,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 0.3f.gridUnitsAsDp()),
                    showFocus = focus == ThreadWheelFocus.Thread,
                    latestFocused = wheelFocus == ThreadWheelFocus.Latest,
                    onLatest = {
                        reader.jumpToLatest()
                        if (focus == ThreadWheelFocus.Latest) focus = ThreadWheelFocus.Composer
                    },
                )
                MessageComposer(
                    state = state,
                    fieldFocused = wheelFocus == ThreadWheelFocus.Composer,
                    modelFocused = wheelFocus == ThreadWheelFocus.Model,
                    sendFocused = wheelFocus == ThreadWheelFocus.Send,
                    stopFocused = wheelFocus == ThreadWheelFocus.Stop,
                    attachFocused = wheelFocus == ThreadWheelFocus.Attach,
                    attachmentsFocused = wheelFocus == ThreadWheelFocus.Attachments,
                    onOpenEditor = {
                        focus = ThreadWheelFocus.Composer
                        actions.onAction("compose")
                    },
                    onSend = { sendDraft() },
                    onStop = { actions.onAction("stop") },
                    onAttach = { actions.onAction("attach") },
                    onOpenModels = actions.onOpenModels,
                    onRemove = actions.onRemoveAttachment,
                )
            }
        }
    }
}
