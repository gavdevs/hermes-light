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
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.ThreadView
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
fun HomeScreen(
    state: HomeUi,
    actions: HomeActions,
) {
    val colors = LightThemeTokens.colors
    val thread = state.thread
    val decisionFocusId = thread.messages.blockingDecisionFocusId()
    var focus by remember(thread.sessionId) {
        mutableStateOf(if (thread.messages.isEmpty()) HomeWheelFocus.Composer else HomeWheelFocus.Thread)
    }
    val rows = remember(thread.messages) { thread.messages.readerRows(includeComposerControls = true) }
    val reader =
        rememberThreadReader(
            sessionId = thread.sessionId,
            messages = rows,
            position = thread.position,
            onPositionChanged = actions.threadActions.onPositionChanged,
            onActivate = { message -> actions.onOpenThread(message.id) },
            onAction = { action ->
                if (action == COMPOSER_CONTROLS_ACTION) {
                    focus = HomeWheelFocus.Model
                } else {
                    actions.threadActions.onAction(action)
                }
            },
            initialFocusId = decisionFocusId,
        )
    val wheelFocus =
        when {
            focus == HomeWheelFocus.Status && state.statusStrip == null -> HomeWheelFocus.Menu
            focus == HomeWheelFocus.Stop && !thread.running -> HomeWheelFocus.Send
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
            reader.focusDecision(decisionFocusId)?.let { reader.listState.scrollToItem(it) }
            focus = HomeWheelFocus.Thread
        }
    }

    LaunchedEffect(thread.attachments.isEmpty()) {
        if (thread.attachments.isEmpty() && focus == HomeWheelFocus.Attachments) focus = HomeWheelFocus.Composer
    }
    // A saved editor draft, a completed voiced take, or a fresh draft focuses Send. Entering Home
    // with no draft change keeps the reader's current focus.
    var seenComposer by remember(thread.sessionId) { mutableStateOf(thread.composer) }
    LaunchedEffect(thread.composer) {
        if (thread.composer != seenComposer) {
            seenComposer = thread.composer
            if (decisionFocusId == null && thread.composer.isNotBlank()) focus = HomeWheelFocus.Send
        }
    }
    LaunchedEffect(thread.composerFocusRevision) {
        if (decisionFocusId == null && thread.composerFocusRevision > 0 && thread.composer.isNotBlank()) {
            focus = HomeWheelFocus.Send
        }
    }

    val voiceActive = thread.voicePhase != VoicePhase.Idle
    val listening = thread.voicePhase == VoicePhase.Listening

    fun sendDraft() {
        // Running only adds a Stop target; this arrow always submits, and the backend queues it.
        if (thread.canSendDraft()) actions.threadActions.onSubmit(thread.composer)
    }

    WheelScroll(
        onUp = {
            if (voiceActive) {
                if (listening) actions.threadActions.onHoldCancel()
            } else if (wheelFocus == HomeWheelFocus.Thread) {
                if (loadsOlderOnWheelUp(reader.moveUp(), thread.hasOlder)) {
                    actions.threadActions.onLoadOlder()
                }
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
                reader.moveDown()
            } else {
                focus =
                    wheelFocus.next(
                        hasMessages = thread.messages.isNotEmpty(),
                        hasStatus = state.statusStrip != null,
                        hasAttachments = thread.attachments.isNotEmpty(),
                        running = thread.running,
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
                ThreadView(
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
                    onOpenEditor = { actions.threadActions.onAction("compose") },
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
