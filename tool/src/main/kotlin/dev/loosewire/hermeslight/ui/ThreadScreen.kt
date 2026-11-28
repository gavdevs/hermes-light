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
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightTapAndLongPress
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.blockingDecisionFocusId
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.StatusLine
import dev.loosewire.hermeslight.ui.common.ThreadNotices
import dev.loosewire.hermeslight.ui.common.ThreadView
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberThreadReader

/**
 * A full session transcript with explicit prompt and blocking-decision actions.
 *
 * Wheel-up at the oldest loaded row asks for an older window only while more exist; wheel-down
 * at the newest loaded row asks for a newer window only while a restored window has one, then
 * stops at the true end. A failed load leaves the same boundary usable, so the next turn retries
 * honestly.
 *
 * A live voice take replaces the transcript and composer with the listening panel while keeping
 * the same [WheelScroll] binding, so release and turn-to-cancel are never lost mid-gesture.
 */
@Composable
fun ThreadScreen(
    state: ThreadUi,
    actions: ThreadActions,
) {
    val colors = LightThemeTokens.colors
    val error = state.error
    // Yes (or the first clarify option) is the blocking decision target; restore must not bury it
    // under the saved reading position.
    val decisionFocusId = state.messages.blockingDecisionFocusId()
    val reader =
        rememberThreadReader(
            sessionId = state.sessionId,
            messages = state.messages,
            position = state.position,
            onPositionChanged = actions.onPositionChanged,
            onAction = actions.onAction,
            initialFocusId = decisionFocusId,
        )
    var focus by remember(state.sessionId) {
        mutableStateOf(
            when {
                decisionFocusId != null -> ThreadWheelFocus.Thread
                state.focusComposer || state.messages.isEmpty() -> ThreadWheelFocus.Composer
                else -> ThreadWheelFocus.Thread
            },
        )
    }

    // Runs after restoration, so a later approval arrival (or a restore that had to scroll first)
    // still lands on the answer row. Recomposition alone does not move focus again.
    LaunchedEffect(decisionFocusId, reader.restorationCompleted) {
        if (reader.restorationCompleted && decisionFocusId != null) {
            reader.focusOn(decisionFocusId)
            val index = state.messages.indexOfFirst { it.id == decisionFocusId }
            if (index >= 0) reader.listState.scrollToItem(index)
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
    LaunchedEffect(state.composerFocusRevision) {
        if (decisionFocusId == null && state.composerFocusRevision > 0 && state.composer.isNotBlank()) {
            focus = ThreadWheelFocus.Send
        }
    }

    val voiceActive = state.voicePhase != VoicePhase.Idle
    val listening = state.voicePhase == VoicePhase.Listening
    LaunchedEffect(state.attachments.isEmpty()) {
        if (state.attachments.isEmpty() && focus == ThreadWheelFocus.Attachments) focus = ThreadWheelFocus.Composer
    }

    fun sendDraft() {
        when {
            state.running -> actions.onAction("stop")
            state.composer.isNotBlank() || state.attachments.isNotEmpty() -> actions.onSubmit(state.composer)
        }
    }

    WheelScroll(
        onUp = {
            when {
                voiceActive -> if (listening) actions.onHoldCancel()
                focus == ThreadWheelFocus.Thread ->
                    if (loadsOlderOnWheelUp(reader.moveUp(), state.hasOlder)) {
                        actions.onLoadOlder()
                    }
                else -> focus = focus.previous(hasMessages = state.messages.isNotEmpty(), hasAttachments = state.attachments.isNotEmpty())
            }
        },
        onDown = {
            when {
                voiceActive -> if (listening) actions.onHoldCancel()
                focus == ThreadWheelFocus.Thread -> reader.moveDown()
                else -> focus = focus.next(hasMessages = state.messages.isNotEmpty(), hasAttachments = state.attachments.isNotEmpty())
            }
        },
        onClick = {
            if (!voiceActive) {
                when (focus) {
                    ThreadWheelFocus.Thread -> {
                        val action = reader.focusedMessage()?.action
                        when {
                            action != null -> reader.activate()
                            reader.focusedMessage()?.kind == ThreadMessageKind.Tool ||
                                reader.focusedMessage()?.kind == ThreadMessageKind.Reasoning -> reader.activate()
                            state.running -> actions.onAction("stop")
                            state.composer.isNotBlank() || state.attachments.isNotEmpty() -> actions.onSubmit(state.composer)
                            else -> actions.onAction("compose")
                        }
                    }
                    ThreadWheelFocus.Attach -> actions.onAction("attach")
                    ThreadWheelFocus.Attachments -> state.attachments.forEach { actions.onRemoveAttachment(it.id) }
                    ThreadWheelFocus.Composer -> actions.onAction("compose")
                    ThreadWheelFocus.Send -> sendDraft()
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
            LightTopBar(
                leftButton =
                    LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = actions.onBack,
                    ),
                center =
                    LightTopBarCenter.Text(
                        state.botName.ifBlank { state.title.ifBlank { "Thread" } },
                    ),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            if (voiceActive) {
                ListeningPanel(
                    phase = state.voicePhase,
                    level = state.voiceLevel,
                    partial = state.voicePartial,
                    modifier = Modifier.weight(1f),
                )
            } else {
                StatusLine(
                    status = state.status,
                    modifier =
                        Modifier.lightTapAndLongPress(
                            onTap = { if (state.wheelDiagnostics != null) actions.onDiagnostics() },
                            onLongPress = actions.onDiagnostics,
                            onLongClickLabel = "Wheel diagnostics",
                        ),
                )
                state.voiceFeedback?.let { HintLine(it) }
                state.wheelDiagnostics?.let { HintLine(it) }

                when {
                    state.loading && state.messages.isEmpty() -> HintLine("loading transcript…")
                    state.loadingOlder -> HintLine("loading older…")
                    error != null -> HintLine(error)
                }
                if (state.loadingOlder && error != null) {
                    HintLine("older load failed — turn at the top to retry")
                }

                ThreadNotices(notices = state.notices)
                ThreadView(
                    messages = state.messages,
                    emptyText = state.emptyText,
                    reader = reader,
                    agentLabel = state.botName,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 0.3f.gridUnitsAsDp()),
                    showFocus = focus == ThreadWheelFocus.Thread,
                )
                MessageComposer(
                    state = state,
                    fieldFocused = focus == ThreadWheelFocus.Composer,
                    sendFocused = focus == ThreadWheelFocus.Send,
                    attachFocused = focus == ThreadWheelFocus.Attach,
                    attachmentsFocused = focus == ThreadWheelFocus.Attachments,
                    onOpenEditor = { actions.onAction("compose") },
                    onSend = { sendDraft() },
                    onAttach = { actions.onAction("attach") },
                    onRemove = actions.onRemoveAttachment,
                )
            }
        }
    }
}
