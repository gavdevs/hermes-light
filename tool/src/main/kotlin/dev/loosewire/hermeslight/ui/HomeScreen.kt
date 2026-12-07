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
import dev.loosewire.hermeslight.blockingDecisionFocusId
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.ThreadPane
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberThreadReader

/**
 * Home: a single Menu action, conditional attention strip, transcript, composer and connection
 * status. The thread's position and older/newer callbacks are shared with the full Thread screen.
 *
 * While a voice take is live the whole content area is the listening panel; the wheel bindings
 * stay on [WheelScroll], so release and turn-to-cancel keep reaching their handlers.
 */
@Composable
internal fun HomeScreen(
    state: HomeUi,
    actions: HomeActions,
    wheelState: ConversationWheelFocus,
) {
    val colors = LightThemeTokens.colors
    val thread = state.thread
    val decisionFocusId = thread.messages.blockingDecisionFocusId()
    var focus by wheelState.home
    val rows = remember(thread.messages) { thread.messages.readerRows() }
    val reader =
        rememberThreadReader(
            sessionId = thread.sessionId,
            messages = rows,
            onPositionChanged = actions.threadActions.onPositionChanged,
            onActivate = { message -> actions.onOpenThread(message.id) },
            onAction = actions.threadActions.onAction,
            onLongPress = { message ->
                if (message.promptLongPress) actions.threadActions.onPromptActions(message)
            },
            initialFocusId = decisionFocusId,
        )
    val wheelFocus =
        when {
            focus == HomeWheelFocus.Status && state.statusStrip == null -> HomeWheelFocus.Menu
            focus == HomeWheelFocus.Stop && !thread.running -> HomeWheelFocus.Send
            focus == HomeWheelFocus.Latest && !reader.showLatest -> HomeWheelFocus.Composer
            else -> focus
        }
    LaunchedEffect(state.statusStrip == null, thread.running) {
        if (state.statusStrip == null && focus == HomeWheelFocus.Status) focus = HomeWheelFocus.Menu
        if (!thread.running && focus == HomeWheelFocus.Stop) focus = HomeWheelFocus.Send
    }
    // Never let restoration or a late decision leave the wheel on a scrolled-away row: the first
    // click on Home must answer, and the press is still explicit.
    LaunchedEffect(decisionFocusId, reader.restorationCompleted) {
        if (reader.restorationCompleted && decisionFocusId != null) {
            focus = HomeWheelFocus.Thread
        }
    }

    LaunchedEffect(thread.attachments.isEmpty()) {
        if (thread.attachments.isEmpty() && focus == HomeWheelFocus.Attachments) focus = HomeWheelFocus.Composer
    }
    // A completed voiced take or fresh draft focuses Send while Home is mounted. Editor return
    // keeps the retained Composer selection, even when SAVE leaves a nonblank draft.
    var seenComposer by remember(thread.sessionId) { mutableStateOf(thread.composer) }
    LaunchedEffect(thread.composer) {
        if (thread.composer != seenComposer) {
            seenComposer = thread.composer
            if (decisionFocusId == null && thread.composer.isNotBlank()) focus = HomeWheelFocus.Send
        }
    }

    val voiceActive = thread.voicePhase != VoicePhase.Idle
    val listening = thread.voicePhase == VoicePhase.Listening

    fun sendDraft() {
        // Running only adds a Stop target; this arrow always submits, and the backend queues it.
        if (thread.canSendDraft()) actions.threadActions.onSubmit(thread.composer)
    }

    val openFile = reader.openFile?.file
    val fileState by rememberFileReadState(openFile?.path, actions.threadActions.readFile)
    openFile?.let { file ->
        FileViewerScreen(file, fileState) {
            reader.closeFile()
            focus = HomeWheelFocus.Thread
        }
        return
    }

    // Home shares the thread's failed-row sheet; opening it must not also route into the Thread.
    state.thread.promptActions?.let { sheet ->
        PromptActionsSheet(
            body = sheet.body,
            deletable = sheet.deletable,
            withheldReason = sheet.withheldReason,
            retryable = sheet.retryable,
            onDelete = {
                sheet.sessionId?.let { actions.threadActions.onAction("dismissFailed:${sheet.promptId}") }
                actions.threadActions.onClosePromptActions()
            },
            onRetry = {
                if (sheet.sessionId != null) actions.onOpenThread(sheet.sessionId)
                actions.threadActions.onAction("retry:${sheet.promptId}")
                actions.threadActions.onClosePromptActions()
            },
            onClose = actions.threadActions.onClosePromptActions,
        )
        return
    }

    WheelScroll(
        turnSensitivity =
            when {
                voiceActive -> WheelTurnSensitivity.Immediate
                wheelFocus == HomeWheelFocus.Thread -> WheelTurnSensitivity.Row
                else -> WheelTurnSensitivity.Deliberate
            },
        onUp = {
            if (voiceActive) {
                if (listening) actions.threadActions.onHoldCancel()
            } else if (wheelFocus == HomeWheelFocus.Thread) {
                if (loadsOlderOnWheelUp(reader.moveUp(), thread.hasOlder)) {
                    actions.threadActions.onLoadOlder()
                }
            } else if (wheelFocus == HomeWheelFocus.Composer && thread.messages.isNotEmpty()) {
                reader.focusLast()
                focus = wheelFocus.previous(hasMessages = true)
            } else {
                focus =
                    wheelFocus.previous(
                        hasMessages = thread.messages.isNotEmpty(),
                        hasAttachments = thread.attachments.isNotEmpty(),
                        running = thread.running,
                    )
            }
        },
        onDown = {
            if (voiceActive) {
                if (listening) actions.threadActions.onHoldCancel()
            } else if (wheelFocus == HomeWheelFocus.Thread) {
                if (!reader.moveDown()) {
                    focus = wheelFocus.next(hasMessages = thread.messages.isNotEmpty(), hasStatus = state.statusStrip != null)
                }
            } else {
                focus =
                    wheelFocus.next(
                        hasMessages = thread.messages.isNotEmpty(),
                        hasStatus = state.statusStrip != null,
                        hasAttachments = thread.attachments.isNotEmpty(),
                        running = thread.running,
                        hasLatest = reader.showLatest,
                    )
            }
        },
        onClick = {
            if (!voiceActive) {
                when (wheelFocus) {
                    HomeWheelFocus.Thread -> reader.activate()
                    HomeWheelFocus.Attach -> actions.threadActions.onAction("attach")
                    HomeWheelFocus.Attachments -> thread.attachments.forEach { actions.threadActions.onRemoveAttachment(it.id) }
                    HomeWheelFocus.Model -> actions.threadActions.onOpenModels()
                    HomeWheelFocus.Stop -> actions.threadActions.onAction("stop")
                    HomeWheelFocus.Composer -> actions.threadActions.onAction("compose")
                    HomeWheelFocus.Send -> sendDraft()
                    HomeWheelFocus.Latest -> {
                        reader.jumpToLatest()
                        focus = HomeWheelFocus.Composer
                    }
                    HomeWheelFocus.Menu -> actions.onOpenMenu()
                    HomeWheelFocus.Status -> state.statusStrip?.let { actions.onOpenStatus(it.sessionId) }
                }
            }
        },
        onBack = actions.onBack,
        onLongBack = actions.onLongBack,
        onHoldStart = actions.threadActions.onHoldStart,
        onHoldEnd = actions.threadActions.onHoldEnd,
        onHoldCancel = actions.threadActions.onHoldCancel,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.background),
        ) {
            CompactTopBar(
                title = thread.title.ifBlank { thread.botName.ifBlank { "Hermes" } },
                modelLabel = thread.modelSelector.ambientModelLabel(),
                onBack = actions.onOpenMenu,
                backLabel = "Menu",
                leadingFocused = !voiceActive && wheelFocus == HomeWheelFocus.Menu,
                status = thread.status,
                onStatusLongPress = actions.threadActions.onDiagnostics,
            )
            if (voiceActive) {
                ListeningPanel(
                    phase = thread.voicePhase,
                    level = thread.voiceLevel,
                    partial = thread.voicePartial,
                    modifier = Modifier.weight(1f),
                )
            } else {
                HomeStatusStrip(
                    state.statusStrip,
                    focused = wheelFocus == HomeWheelFocus.Status,
                    onOpen = actions.onOpenStatus,
                )
                ThreadPane(
                    messages = rows,
                    emptyText = thread.emptyText,
                    reader = reader,
                    agentLabel = thread.botName,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 0.3f.gridUnitsAsDp()),
                    showFocus = wheelFocus == HomeWheelFocus.Thread,
                    latestFocused = wheelFocus == HomeWheelFocus.Latest,
                    onLatest = {
                        reader.jumpToLatest()
                        if (focus == HomeWheelFocus.Latest) focus = HomeWheelFocus.Composer
                    },
                )
                thread.voiceFeedback?.let { HintLine(it) }
                MessageComposer(
                    state = thread,
                    fieldFocused = wheelFocus == HomeWheelFocus.Composer,
                    modelFocused = wheelFocus == HomeWheelFocus.Model,
                    sendFocused = wheelFocus == HomeWheelFocus.Send,
                    stopFocused = wheelFocus == HomeWheelFocus.Stop,
                    attachFocused = wheelFocus == HomeWheelFocus.Attach,
                    attachmentsFocused = wheelFocus == HomeWheelFocus.Attachments,
                    onOpenEditor = {
                        focus = HomeWheelFocus.Composer
                        actions.threadActions.onAction("compose")
                    },
                    onSend = { sendDraft() },
                    onStop = { actions.threadActions.onAction("stop") },
                    onAttach = { actions.threadActions.onAction("attach") },
                    onOpenModels = actions.threadActions.onOpenModels,
                    onRemove = actions.threadActions.onRemoveAttachment,
                )
            }
        }
    }
}
