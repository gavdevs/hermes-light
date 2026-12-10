package dev.loosewire.hermeslight.ui

import dev.loosewire.hermeslight.ComposerAttachment
import dev.loosewire.hermeslight.ModelOption
import dev.loosewire.hermeslight.ModelSelectorState
import dev.loosewire.hermeslight.net.DashboardFile

/*
 * The complete, immutable surface the screens need from the application layer.
 *
 * Screens never reach into networking, storage or the SDK. The parent screen/wrapper owns all
 * state and supplies one of these models plus the matching actions. Reported thread positions
 * identify the first visible message and pixel offset; they are read markers, not entry anchors.
 */

/** Tone of the one connection line shown on every screen. */
enum class StatusTone {
    Idle,
    Busy,
    Ok,
    Warn,
    Error,
}

/** Honest link state: connecting, connected, reconnecting (n), or the error text. */
data class StatusLineModel(
    val text: String,
    val tone: StatusTone = StatusTone.Idle,
)

// -- Home -----------------------------------------------------------------------------------------

data class StatusStripUi(
    val summary: String,
    /** Null opens the current thread, which also displays unscoped dashboard notices. */
    val sessionId: String?,
)

data class HomeUi(
    val statusStrip: StatusStripUi? = null,
    val thread: ThreadUi,
)

data class HomeActions(
    val onOpenStatus: (String?) -> Unit = {},
    /** Opens the full Thread at a message id, or at the newest message when null. */
    val onOpenThread: (String?) -> Unit = {},
    val onOpenMenu: () -> Unit = {},
    /** Home and the full Thread share the same read position and older paging. */
    val threadActions: ThreadActions = ThreadActions(),
    val onBack: () -> Unit = {},
    val onLongBack: () -> Unit = {},
)

// -- Sessions -------------------------------------------------------------------------------------

data class SessionRowUi(
    val id: String,
    val title: String,
    val source: String,
    /** Already formatted by the application: "now", "4m", "2h", "Tue". */
    val age: String,
    val live: Boolean = false,
    val profileId: String? = null,
    val detail: String? = null,
)

/** One bot header in Chats, with its chats nested beneath and its persisted collapse state. */
data class ChatBotUi(
    val profile: String,
    val name: String,
    val chatCount: Int,
    val collapsed: Boolean = false,
    val hasMore: Boolean = false,
    val chats: List<SessionRowUi> = emptyList(),
)

/**
 * The bot whose next page a wheel step down from flattened focus [index] requests: the focused
 * bot's header when no chat is loaded, or its last loaded chat, provided the bot still has more and
 * is expanded. Every other row moves focus normally; a collapsed bot never pages from its header.
 */
internal fun List<ChatBotUi>.pagingBotAt(index: Int): String? {
    var row = 0
    for (bot in this) {
        val last = row + if (bot.collapsed) 0 else bot.chats.size
        if (index in row..last) {
            return bot.profile.takeIf { !bot.collapsed && bot.hasMore && index == last }
        }
        row = last + 1
    }
    return null
}

/** One focusable bot row; a header and the chats nested under it share the wheel list. */
internal sealed interface ChatRow {
    val bot: ChatBotUi

    data class Header(
        override val bot: ChatBotUi,
    ) : ChatRow

    data class Chat(
        override val bot: ChatBotUi,
        val chat: SessionRowUi,
    ) : ChatRow
}

internal fun List<ChatBotUi>.focusRows(): List<ChatRow> =
    buildList {
        this@focusRows.forEach { bot ->
            add(ChatRow.Header(bot))
            if (!bot.collapsed) bot.chats.forEach { add(ChatRow.Chat(bot, it)) }
        }
    }

internal fun ChatRow.key(): String =
    when (this) {
        is ChatRow.Header -> "bot:${bot.profile}"
        is ChatRow.Chat -> "chat:${chat.id}"
    }

/** One focusable stop on Chats, in wheel order. */
internal sealed interface ChatsFocusStop {
    data object Search : ChatsFocusStop

    data object NewChat : ChatsFocusStop

    /** A bot row addressed by its index in the flattened header/chat list. */
    data class Bot(
        val row: Int,
    ) : ChatsFocusStop

    data object BotsFooter : ChatsFocusStop
}

/** Search first, then New chat, every bot row, and the Bots footer last. */
internal fun chatsFocusStops(rows: List<ChatRow>): List<ChatsFocusStop> =
    buildList {
        add(ChatsFocusStop.Search)
        add(ChatsFocusStop.NewChat)
        rows.indices.forEach { add(ChatsFocusStop.Bot(it)) }
        add(ChatsFocusStop.BotsFooter)
    }

/** What activating a focus stop does. */
internal enum class ChatsRowAction {
    Search,
    NewChat,
    ToggleBot,
    OpenChat,
    Bots,
    None,
}

internal fun ChatsFocusStop.action(rows: List<ChatRow>): ChatsRowAction =
    when (this) {
        ChatsFocusStop.Search -> ChatsRowAction.Search
        ChatsFocusStop.NewChat -> ChatsRowAction.NewChat
        ChatsFocusStop.BotsFooter -> ChatsRowAction.Bots
        is ChatsFocusStop.Bot ->
            when (rows.getOrNull(row)) {
                is ChatRow.Header -> ChatsRowAction.ToggleBot
                is ChatRow.Chat -> ChatsRowAction.OpenChat
                null -> ChatsRowAction.None
            }
    }

enum class SessionActionMode {
    Actions,
    Rename,
    ConfirmDelete,
}

data class SessionActionUi(
    val id: String,
    val title: String,
    val mode: SessionActionMode = SessionActionMode.Actions,
)

data class SessionsUi(
    /** Bot headers in the phone's order, each carrying the chats nested under it. */
    val bots: List<ChatBotUi> = emptyList(),
    val profileId: String? = null,
    val selectedSessionId: String? = null,
    val loading: Boolean = false,
    val loadError: String? = null,
    val creating: Boolean = false,
    val query: String = "",
    val totalCount: Int = 0,
    val action: SessionActionUi? = null,
    val actionBusy: Boolean = false,
    val actionError: String? = null,
    val voicePhase: VoicePhase = VoicePhase.Idle,
    val voiceLevel: Float = 0f,
    val voicePartial: String = "",
    val voiceFeedback: String? = null,
    val status: StatusLineModel = StatusLineModel(""),
)

data class SessionsActions(
    val onOpenSession: (String) -> Unit = {},
    val onOpenBots: () -> Unit = {},
    /** Loads the next page for one bot; the app layer scopes the request to that profile. */
    val onLoadMore: (String) -> Unit = {},
    /** Creates a chat on [profile] when one is focused, else on the selected profile. */
    val onNewSession: (String?) -> Unit = {},
    val onToggleBot: (String) -> Unit = {},
    val onSaveBotOrder: (List<String>) -> Unit = {},
    val onQueryChange: (String) -> Unit = {},
    val onShowActions: (String) -> Unit = {},
    val onBeginRename: () -> Unit = {},
    val onBeginDelete: () -> Unit = {},
    val onDismissActions: () -> Unit = {},
    val onRename: (String) -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onHoldStart: ((String) -> Unit) -> Unit = {},
    val onHoldEnd: () -> Unit = {},
    val onHoldCancel: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onLongBack: () -> Unit = {},
)

// -- Thread ---------------------------------------------------------------------------------------

enum class ThreadMessageKind {
    User,
    Assistant,
    Tool,
    Reasoning,
    Approval,
    Clarify,
    Error,
    System,
}

/** A real text row within a decision; null action labels a question or locked answer. */
data class ThreadActionUi(
    val id: String,
    val label: String,
    val action: String?,
)

data class ThreadMessageUi(
    val id: String,
    val kind: ThreadMessageKind,
    /** Markdown-ish body. Ignored for collapsed Tool/Reasoning rows until expanded. */
    val body: String = "",
    /** Already formatted local time. Revealed on demand by the thread. */
    val timestamp: String? = null,
    val toolName: String? = null,
    /** "ok", "fail", or "unknown"; a tool result never implies the entire turn is done. */
    val toolOutcome: String? = null,
    val title: String? = null,
    val origin: String? = null,
    /** Full raw text shown when a Tool/Reasoning row is expanded. Defaults to [body]. */
    val expandableText: String? = null,
    /** Label for an unsupported attachment/media block, e.g. "image: diagram.png". */
    val mediaLabel: String? = null,
    /**
     * A failed prompt row proven never to have started: long-press (touch) and wheel click open
     * the row's actions sheet instead of the transcript's default activation.
     */
    val promptLongPress: Boolean = false,
    /** The gate's verdict for a long-press row; only a deletable row's sheet offers `Delete message`. */
    val promptDeletable: Boolean = false,
    /** Explicit row activation; null retains transcript expansion/timestamp behavior. */
    val action: String? = null,
    /** A request is one message; each choice becomes its own wheel/touch row in the reader. */
    val actions: List<ThreadActionUi> = emptyList(),
    /** Choice labels are verbatim text; null actions are genuinely disabled, not navigation. */
    val decisionOption: Boolean = false,
    /** First unanswered option needing attention, even when an undelivered result disables it. */
    val decisionFocusId: String? = null,
    /** A detected file result; opening it never expands or mutates the tool result. */
    val file: FileResult? = null,
    /** Expired decisions remain visible but never receive wheel selection or activation. */
    val wheelFocusable: Boolean = true,
)

/** Expand choices only at the reading surface, keeping request identity in application state. */
internal fun List<ThreadMessageUi>.readerRows(): List<ThreadMessageUi> {
    if (none { it.actions.isNotEmpty() }) return this
    return buildList {
        for (message in this@readerRows) {
            add(if (message.actions.isEmpty()) message else message.copy(actions = emptyList()))
            for (option in message.actions) {
                add(
                    ThreadMessageUi(
                        option.id,
                        ThreadMessageKind.System,
                        body = option.label,
                        action = option.action,
                        decisionOption = true,
                    ),
                )
            }
        }
    }
}

enum class ThreadNoticeKind {
    Approval,
    Clarify,
}

/** Read-only M0 notice. The phone must not offer a way to answer it. */
data class ThreadNoticeUi(
    val id: String,
    val kind: ThreadNoticeKind,
    val title: String,
    val origin: String? = null,
    val detail: String? = null,
)

/** Read marker for a transcript. [messageId] is the first visible row, never a restored entry. */
data class ThreadPosition(
    val messageId: String,
    val offsetPx: Int = 0,
)

/** Live voice state. Errors and empty takes stay in [ThreadUi.voiceFeedback], not here. */
enum class VoicePhase {
    Idle,
    Listening,
    Transcribing,
}

data class ThreadUi(
    val sessionId: String? = null,
    val title: String = "",
    val botName: String = "Hermes",
    /** Oldest first, newest last. The reader bottom-anchors the last row. */
    val messages: List<ThreadMessageUi> = emptyList(),
    /** Awaiting-desktop approval/clarify notices, newest last. Never actionable. */
    val notices: List<ThreadNoticeUi> = emptyList(),
    val hasOlder: Boolean = true,
    /** A restored window can sit in the middle of history; newer rows load on wheel-down. */
    val hasNewer: Boolean = false,
    val loading: Boolean = false,
    val loadingOlder: Boolean = false,
    val error: String? = null,
    val emptyText: String = "No messages yet.",
    val status: StatusLineModel = StatusLineModel(""),
    val composer: String = "",
    /** Current session model and the wheel picker's list, owned by the application layer. */
    val modelSelector: ModelSelectorState = ModelSelectorState(),
    val attachments: List<ComposerAttachment> = emptyList(),
    val attachmentFeedback: String? = null,
    val queued: Boolean = false,
    val running: Boolean = false,
    val voiceFeedback: String? = null,
    val voicePhase: VoicePhase = VoicePhase.Idle,
    /** Latest microphone RMS, 0..1. Only meaningful while [voicePhase] is Listening. */
    val voiceLevel: Float = 0f,
    /** Words decoded so far for the live take, empty until the first window returns. */
    val voicePartial: String = "",
    /** A newly created thread starts on Message, even when a recovered prompt is already visible. */
    val focusComposer: Boolean = false,
    /** Open actions sheet for one failed prompt row; null keeps the transcript mounted. */
    val promptActions: PromptActionsUi? = null,
)

data class PromptActionsUi(
    val sessionId: String?,
    val promptId: String,
    /** The failed row's visible text, as the transcript shows it. */
    val body: String,
    val deletable: Boolean,
    /** One-line reason when [deletable] is false; null when the row may be deleted. */
    val withheldReason: String? = null,
    /** Only where the row itself already offers Retry; never for a 4090 conflict row. */
    val retryable: Boolean = false,
)

data class ThreadActions(
    val onLoadOlder: () -> Unit = {},
    val onLoadNewer: () -> Unit = {},
    val onPositionChanged: (ThreadPosition) -> Unit = {},
    val onBack: () -> Unit = {},
    val onLongBack: () -> Unit = {},
    val onMenu: () -> Unit = {},
    val onDraftChange: (String) -> Unit = {},
    val onSubmit: (String) -> Unit = {},
    val onAction: (String) -> Unit = {},
    /** Opens the composer's model picker; the wheel list itself belongs to the app layer. */
    val onOpenModels: () -> Unit = {},
    val onSelectModel: (ModelOption) -> Unit = {},
    val onConfirmModel: () -> Unit = {},
    val onHoldStart: () -> Unit = {},
    val onHoldEnd: () -> Unit = {},
    val onHoldCancel: () -> Unit = {},
    val onDiagnostics: () -> Unit = {},
    /** Opens the failed-row actions sheet; the app layer owns which rows qualify. */
    val onPromptActions: (ThreadMessageUi) -> Unit = {},
    val onClosePromptActions: () -> Unit = {},
    val onPickAttachment: (Boolean) -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val readFile: suspend (String) -> DashboardFile = { error("Not connected to the dashboard") },
)

// -- Bots -----------------------------------------------------------------------------------------

data class BotRowUi(
    val id: String,
    val name: String,
    val source: String,
    val profileId: String? = null,
    val detail: String? = null,
    val error: String? = null,
)

data class BotsUi(
    val bots: List<BotRowUi> = emptyList(),
    val profileId: String? = null,
    val selectedBotId: String? = null,
    val loading: Boolean = false,
    val openingBotId: String? = null,
    val loadError: String? = null,
    val emptyText: String = "No bots yet.",
    val status: StatusLineModel = StatusLineModel(""),
)

data class BotsActions(
    val onOpenBotSessions: (String) -> Unit = {},
    val onLoadBots: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onLongBack: () -> Unit = {},
)

// -- Setup ----------------------------------------------------------------------------------------

enum class AuthModeUi {
    Token,
    Password,
}

data class ProviderUi(
    val id: String,
    val label: String,
    val available: Boolean = true,
)

data class SetupUi(
    val endpoint: String = DEFAULT_ENDPOINT,
    val mode: AuthModeUi = AuthModeUi.Token,
    val token: String = "",
    val username: String = "",
    val password: String = "",
    val providers: List<ProviderUi> = emptyList(),
    /** e.g. "Providers: password" or "Providers unavailable". */
    val providerStatus: String = "",
    val connection: StatusLineModel = StatusLineModel("not tested"),
    val testing: Boolean = false,
    val error: String? = null,
)

data class SetupActions(
    val onEndpointChange: (String) -> Unit = {},
    val onModeChange: (AuthModeUi) -> Unit = {},
    val onTokenChange: (String) -> Unit = {},
    val onUsernameChange: (String) -> Unit = {},
    val onPasswordChange: (String) -> Unit = {},
    val onTestConnection: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onLongBack: () -> Unit = {},
)
