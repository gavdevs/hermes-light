package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightTapAndLongPress
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadNoticeKind
import dev.loosewire.hermeslight.ui.ThreadNoticeUi
import dev.loosewire.hermeslight.ui.ThreadPosition
import dev.loosewire.hermeslight.ui.toolCaption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Wheel focus, long-message paging, expansion and position reporting for a transcript.
 *
 * The reader keeps a message id as its focus, not an index: when older messages are prepended
 * the marker and the user's place survive. A turn pages inside a message that is taller than
 * the viewport before it moves the focus, so a long reply is never skipped by one detent.
 */
class ThreadReader internal constructor(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val heights: MutableMap<String, Int>,
) {
    var focusId by mutableStateOf<String?>(null)
        private set

    /** Content is revealed only after the initial bottom alignment has completed. */
    var restorationCompleted by mutableStateOf(false)
        private set

    var followingLatest by mutableStateOf(true)
        private set

    private var atBottom by mutableStateOf(true)
    val showLatest: Boolean get() = messages.isNotEmpty() && !followingLatest && !atBottom
    private var positioning = 0

    internal fun updateMessages(value: List<ThreadMessageUi>) {
        if (messages == value) return
        messages = value
        if (followingLatest && value.isNotEmpty()) {
            focusId = value.lastOrNull { it.wheelFocusable }?.id
            listState.requestScrollToItem(value.lastIndex)
        } else {
            ensureFocus()
        }
    }

    internal fun observeScroll(
        atBottom: Boolean,
        scrolling: Boolean,
    ) {
        this.atBottom = atBottom
        if (positioning > 0) return
        if (atBottom || scrolling) followingLatest = atBottom
    }

    internal fun detach() {
        followingLatest = false
    }

    /** Retained with the reader, so covering the transcript never loses its card or scroll anchor. */
    var openFile by mutableStateOf<ThreadMessageUi?>(null)
        private set

    fun closeFile() {
        openFile?.let { focusId = it.id }
        openFile = null
    }

    internal var messages: List<ThreadMessageUi> = emptyList()
    internal var onPositionChanged: (ThreadPosition) -> Unit = {}
    internal var onActivate: ((ThreadMessageUi) -> Unit)? = null

    /** Long-press (touch) and wheel-click owner for a deletable failed prompt row. */
    internal var onLongPress: ((ThreadMessageUi) -> Unit)? = null

    private val expanded = mutableStateMapOf<String, Boolean>()
    private val measuredLineCounts = mutableStateMapOf<String, Int>()
    private val timestamps = mutableStateMapOf<String, Boolean>()
    internal var onAction: (String) -> Unit = {}

    fun focusedMessage(): ThreadMessageUi? {
        val current = messages
        if (current.isEmpty()) return null
        val id = focusId
        return current.firstOrNull { it.id == id && it.wheelFocusable } ?: current.lastOrNull { it.wheelFocusable }
    }

    fun ensureFocus() {
        val current = messages
        if (current.none { it.id == focusId && it.wheelFocusable }) {
            focusId = current.lastOrNull { it.wheelFocusable }?.id
        }
    }

    fun focusOn(id: String) {
        if (messages.any { it.id == id && it.wheelFocusable }) focusId = id
    }

    /** Explicit composer exit; never restore a stale earlier selection or page history. */
    fun focusLast() {
        focusId = messages.lastOrNull { it.wheelFocusable }?.id
        scrollToBottom()
    }

    /** Select the first option, but scroll from its question so the block is not clipped above. */
    internal fun focusDecision(id: String): Int? {
        val target = decisionRestoreTarget(messages, id) ?: return null
        focusId = target.id
        return target.index
    }

    /**
     * The block's explicit collapse state, or null while the measured default applies. Blocks
     * read this in composition so a user toggle survives every later measurement.
     */
    fun expansionOverride(id: String): Boolean? = expanded[id]

    /** Records the SDK's measured line count for a block; explicit toggles are untouched. */
    fun recordBlockLines(
        id: String,
        lineCount: Int,
    ) {
        if (lineCount <= 0 || measuredLineCounts[id] == lineCount) return
        measuredLineCounts[id] = lineCount
    }

    /** Tool blocks always start collapsed; reasoning follows its real measured height. */
    fun isExpanded(message: ThreadMessageUi): Boolean =
        expanded[message.id] ?: defaultBlockExpanded(message.kind, measuredLineCounts[message.id] ?: 0)

    fun showsTimestamp(id: String): Boolean = timestamps[id] == true

    internal fun recordHeight(
        id: String,
        heightPx: Int,
    ) {
        if (heightPx > 0) heights[id] = heightPx
    }

    fun moveUp(): Boolean {
        val current = messages
        if (current.isEmpty()) return false
        ensureFocus()
        val index = current.indexOfFirst { it.id == focusId }
        if (index < 0) return false
        val info = visibleInfo(index)
        if (info == null) {
            detach()
            scope.launch { listState.scrollToItem(index) }
            return true
        }
        if (info.offset < -1) {
            detach()
            val distance = minOf(pagePixels(), -info.offset)
            scope.launch { listState.scrollBy(-distance.toFloat()) }
            return true
        }
        return moveFocus(forward = false)
    }

    fun moveDown(): Boolean {
        val current = messages
        if (current.isEmpty()) return false
        ensureFocus()
        val index = current.indexOfFirst { it.id == focusId }
        if (index < 0) return false
        val info = visibleInfo(index)
        if (info == null) {
            scope.launch { listState.scrollToItem(index) }
            return true
        }
        val viewportEnd = listState.layoutInfo.viewportEndOffset
        val below = info.offset + info.size - viewportEnd
        if (below > 1) {
            val distance = minOf(pagePixels(), below)
            scope.launch { listState.scrollBy(distance.toFloat()) }
            return true
        }
        return moveFocus(forward = true)
    }

    /** Wheel selection step, after paging within the current row has finished. */
    internal fun moveFocus(forward: Boolean): Boolean {
        val current = messages
        val index = current.indexOfFirst { it.id == focusId }
        if (index < 0) return false
        val step = if (forward) 1 else -1
        var next = index + step
        while (next in current.indices && !current[next].wheelFocusable) next += step
        if (next !in current.indices) return false
        if (!forward) followingLatest = false
        focusId = current[next].id
        scope.launch { scrollToAligned(current, next, alignBottom = !forward) }
        return true
    }

    fun activate(includePromptActions: Boolean = true): Boolean {
        val message = focusedMessage() ?: return false
        if (message.file != null) {
            openFile = message
            return true
        }
        // A failed prompt row's wheel click opens the same actions sheet as its long-press; the
        // wheel's hold gesture stays voice push-to-talk. A touch tap passes
        // includePromptActions = false so it keeps the row's default activation.
        if (includePromptActions && message.promptLongPress && message.action == null) {
            onLongPress?.invoke(message)
            return true
        }
        message.action?.let {
            onAction(it)
            return true
        }
        if (message.decisionOption) return true
        // A bordered tool/reasoning block is itself the control. Expansion must win over a
        // screen-level "open this row" hook, or Home would never let the user read the block.
        if (message.kind == ThreadMessageKind.Tool || message.kind == ThreadMessageKind.Reasoning) {
            expanded[message.id] = !isExpanded(message)
            return true
        }
        val external = onActivate
        if (external != null) {
            external(message)
            return true
        }
        when (message.kind) {
            ThreadMessageKind.Approval,
            ThreadMessageKind.Clarify,
            -> Unit

            else -> {
                if (message.timestamp != null) {
                    timestamps[message.id] = !(timestamps[message.id] == true)
                }
            }
        }
        return true
    }

    internal suspend fun restore() {
        val target = threadRestoreTarget(messages) ?: return
        focusId = target.id
        alignLatest()
    }

    internal fun markRestorationCompleted() {
        restorationCompleted = true
    }

    fun jumpToLatest() {
        followingLatest = true
        focusId = messages.lastOrNull { it.wheelFocusable }?.id
        if (messages.isNotEmpty()) listState.requestScrollToItem(messages.lastIndex)
        scrollToBottom()
    }

    internal fun scrollToBottom() {
        followingLatest = true
        scope.launch { alignLatest() }
    }

    internal suspend fun alignLatest() {
        positioning++
        try {
            scrollToBottomInternal()
        } finally {
            positioning--
        }
    }

    private fun visibleInfo(index: Int) = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }

    private fun pagePixels(): Int {
        val info = listState.layoutInfo
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
        return (viewport * 0.8f).toInt().coerceAtLeast(1)
    }

    private suspend fun scrollToAligned(
        current: List<ThreadMessageUi>,
        index: Int,
        alignBottom: Boolean,
    ) {
        listState.scrollToItem(index)
        if (!alignBottom) return
        val id = current[index].id
        var height = heights[id] ?: 0
        if (height <= 0) {
            withFrameNanos { }
            height = heights[id] ?: 0
        }
        val info = listState.layoutInfo
        val measured = info.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: height
        val viewport = info.viewportEndOffset - info.viewportStartOffset
        val extra = measured - viewport
        if (extra > 0) {
            withFrameNanos { }
            listState.scrollBy(extra.toFloat())
        }
    }

    private suspend fun scrollToBottomInternal() {
        val current = messages
        if (current.isEmpty()) return
        scrollToAligned(current, current.lastIndex, alignBottom = true)
        listState.scrollBy(listState.layoutInfo.afterContentPadding.toFloat())
    }
}

internal data class ThreadRestoreTarget(
    /** Scroll anchor; a decision starts at its caption/question, not its first option. */
    val index: Int,
    /** Wheel selection, independent of the scroll anchor. */
    val id: String?,
    val offsetPx: Int = 0,
    val alignBottom: Boolean = false,
)

internal fun decisionRestoreTarget(
    messages: List<ThreadMessageUi>,
    id: String,
): ThreadRestoreTarget? {
    val option = messages.indexOfFirst { it.id == id && it.decisionOption }
    if (option < 0) return null
    var header = option - 1
    while (header >= 0 && messages[header].decisionOption) header--
    val block = messages.getOrNull(header) ?: return null
    if (block.kind != ThreadMessageKind.Approval && block.kind != ThreadMessageKind.Clarify) return null
    if (messages[option].action == null && block.decisionFocusId != id) return null
    return ThreadRestoreTarget(header, id)
}

internal fun threadRestoreTarget(messages: List<ThreadMessageUi>): ThreadRestoreTarget? =
    if (messages.isEmpty()) {
        null
    } else {
        ThreadRestoreTarget(messages.lastIndex, messages.lastOrNull { it.wheelFocusable }?.id, alignBottom = true)
    }

@Composable
fun rememberThreadReader(
    sessionId: String?,
    messages: List<ThreadMessageUi>,
    onPositionChanged: (ThreadPosition) -> Unit,
    onActivate: ((ThreadMessageUi) -> Unit)? = null,
    onAction: (String) -> Unit = {},
    onLongPress: ((ThreadMessageUi) -> Unit)? = null,
    initialFocusId: String? = null,
): ThreadReader {
    val listState = remember(sessionId) { LazyListState(messages.lastIndex.coerceAtLeast(0)) }
    val scope = rememberCoroutineScope()
    val heights = remember(sessionId) { mutableMapOf<String, Int>() }
    val reader = remember(sessionId) { ThreadReader(listState, scope, heights) }
    val currentMessages = rememberUpdatedState(messages)
    val currentPositionCallback = rememberUpdatedState(onPositionChanged)
    val currentActivate = rememberUpdatedState(onActivate)
    val currentAction = rememberUpdatedState(onAction)
    val currentLongPress = rememberUpdatedState(onLongPress)
    var restored by remember(sessionId) { mutableStateOf(false) }
    var restoreSettled by remember(sessionId) { mutableStateOf(false) }
    var anchorId by remember(sessionId) { mutableStateOf<String?>(null) }
    var anchorOffset by remember(sessionId) { mutableStateOf(0) }
    var knownFirstId by remember(sessionId) { mutableStateOf<String?>(null) }
    var seenDecisionId by remember(sessionId) { mutableStateOf<String?>(null) }

    SideEffect {
        reader.updateMessages(currentMessages.value)
        reader.onPositionChanged = currentPositionCallback.value
        reader.onActivate = currentActivate.value
        reader.onAction = currentAction.value
        reader.onLongPress = currentLongPress.value
    }

    // One scroll owner handles entry, tail replacement, decisions and prepends.
    LaunchedEffect(sessionId, messages, initialFocusId) {
        if (messages.isEmpty()) return@LaunchedEffect
        val previousFirst = knownFirstId
        knownFirstId = messages.first().id
        val decisionChanged = initialFocusId != seenDecisionId
        seenDecisionId = initialFocusId
        if (!restored) {
            reader.restore()
            restored = true
            reader.markRestorationCompleted()
            restoreSettled = true
        } else if (decisionChanged && initialFocusId != null) {
            reader.focusDecision(initialFocusId)?.let {
                reader.observeScroll(atBottom = false, scrolling = true)
                listState.scrollToItem(it)
            }
        } else if (reader.followingLatest) {
            reader.alignLatest()
        } else if (previousFirst != null && messages.first().id != previousFirst) {
            val index = messages.indexOfFirst { it.id == anchorId }
            if (index >= 0) listState.scrollToItem(index, anchorOffset)
        }
    }

    // Remember the first visible row before a prepend so the reading anchor can be restored.
    LaunchedEffect(listState, sessionId) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            val id = reader.messages.getOrNull(index)?.id
            if (id != null) {
                anchorId = id
                anchorOffset = offset
            }
        }
    }

    LaunchedEffect(listState, sessionId, messages, restoreSettled) {
        if (!restoreSettled) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress }
            .filter { !it }
            .collect {
                val current = reader.messages
                if (current.isEmpty()) return@collect
                val index = listState.firstVisibleItemIndex.coerceIn(0, current.lastIndex)
                currentPositionCallback.value(
                    ThreadPosition(
                        messageId = current[index].id,
                        offsetPx = listState.firstVisibleItemScrollOffset,
                    ),
                )
            }
    }

    LaunchedEffect(listState, sessionId) {
        snapshotFlow {
            !listState.canScrollForward to listState.isScrollInProgress
        }.collect { (atBottom, scrolling) ->
            reader.observeScroll(atBottom, scrolling)
        }
    }

    LaunchedEffect(listState, sessionId) {
        listState.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) reader.detach()
        }
    }

    return reader
}

/** The read-only not-actionable approval/clarify strip above a transcript. */
@Composable
fun ThreadNotices(
    notices: List<ThreadNoticeUi>,
    modifier: Modifier = Modifier,
) {
    if (notices.isEmpty()) return
    // Pinned above the reader, so it must never eat the 472dp panel: the two newest fit, the
    // rest are summarised. The desktop remains the only place to answer them.
    val shown = notices.takeLast(2)
    val hidden = notices.size - shown.size
    Column(modifier = modifier.fillMaxWidth()) {
        shown.forEach { notice ->
            val label =
                when (notice.kind) {
                    ThreadNoticeKind.Approval -> "APPROVAL"
                    ThreadNoticeKind.Clarify -> "CLARIFY"
                }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 0.8f.gridUnitsAsDp(),
                            end = 1f.gridUnitsAsDp(),
                            top = 0.25f.verticalGridUnitsAsDp(),
                            bottom = 0.25f.verticalGridUnitsAsDp(),
                        ),
            ) {
                LightText(
                    text = "$label · ${notice.title}",
                    variant = LightTextVariant.Detail,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val origin = notice.origin?.takeIf { it.isNotBlank() }
                val detail = notice.detail?.takeIf { it.isNotBlank() }
                val line =
                    buildString {
                        append("awaiting desktop")
                        if (origin != null) append(" · ").append(origin)
                        if (detail != null) append(" · ").append(detail)
                    }
                LightText(
                    text = line,
                    variant = LightTextVariant.Superfine,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hidden > 0) {
            LightText(
                text = "+$hidden more awaiting desktop",
                variant = LightTextVariant.Superfine,
                maxLines = 1,
                modifier =
                    Modifier.padding(
                        start = 0.8f.gridUnitsAsDp(),
                        end = 1f.gridUnitsAsDp(),
                        bottom = 0.25f.verticalGridUnitsAsDp(),
                    ),
            )
        }
        RuleLine()
    }
}

@Composable
fun ThreadView(
    messages: List<ThreadMessageUi>,
    emptyText: String,
    reader: ThreadReader,
    agentLabel: String = "Agent",
    modifier: Modifier = Modifier,
    showFocus: Boolean = true,
) {
    if (messages.isEmpty()) {
        Box(modifier = modifier.fillMaxSize()) {
            LightText(
                text = emptyText,
                variant = LightTextVariant.Paragraph,
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 2f.gridUnitsAsDp()),
            )
        }
        return
    }

    LazyColumn(
        state = reader.listState,
        modifier = modifier.fillMaxSize().alpha(if (reader.restorationCompleted) 1f else 0f),
        contentPadding =
            PaddingValues(
                start = 0.2f.gridUnitsAsDp(),
                end = 0.2f.gridUnitsAsDp(),
                top = 0.5f.verticalGridUnitsAsDp(),
                bottom = 0.5f.verticalGridUnitsAsDp(),
            ),
        verticalArrangement =
            Arrangement.spacedBy(
                0.45f.verticalGridUnitsAsDp(),
                Alignment.Bottom,
            ),
    ) {
        items(items = messages, key = { it.id }) { message ->
            ThreadMessageRow(
                message = message,
                reader = reader,
                agentLabel = agentLabel,
                focused = showFocus && message.wheelFocusable && reader.focusId == message.id,
                modifier =
                    Modifier.onGloballyPositioned {
                        reader.recordHeight(message.id, it.size.height)
                    },
            )
        }
    }
}

@Composable
private fun ThreadMessageRow(
    message: ThreadMessageUi,
    reader: ThreadReader,
    agentLabel: String,
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val expanded = reader.isExpanded(message)
    val expandedOverride = reader.expansionOverride(message.id)
    val showsTimestamp = reader.showsTimestamp(message.id)
    val activate: () -> Unit = {
        reader.focusOn(message.id)
        reader.activate()
    }

    val file = message.file
    if (file != null) {
        FileCard(
            file = file,
            caption = message.toolCaption(),
            focused = focused,
            onOpen = activate,
            modifier = modifier,
        )
        return
    }

    // A failed prompt row proven never to have started: long-press and wheel click open its
    // actions sheet; the touch tap keeps the row's default activation (transcript expansion or
    // Home's open-thread). Every other row keeps single-click behavior. FocusRow keeps
    // onClick = null here: lightTapAndLongPress must be the row's only tap owner, otherwise a
    // touch tap would fire activate() twice (FocusRow would add lightClickable).
    if (message.promptLongPress) {
        val longPress: () -> Unit = {
            reader.focusOn(message.id)
            reader.onLongPress?.invoke(message)
        }
        FocusRow(
            focused = focused && message.kind != ThreadMessageKind.Clarify,
            onClick = null,
            enabled = message.wheelFocusable,
            modifier =
                modifier.lightTapAndLongPress(
                    onTap = {
                        reader.focusOn(message.id)
                        reader.activate(includePromptActions = false)
                    },
                    onLongPress = longPress,
                    // The label follows the gate, not the rendered text: every deletable row's
                    // sheet offers `Delete message`, including attachment bind failures.
                    onLongClickLabel = if (message.promptDeletable) "Delete failed message" else "Message options",
                ),
        ) {
            ThreadMessageRowContent(message, reader, agentLabel, focused, expanded, expandedOverride, showsTimestamp)
        }
        return
    }

    FocusRow(
        focused = focused && message.kind != ThreadMessageKind.Clarify,
        onClick = activate,
        enabled = message.wheelFocusable && (!message.decisionOption || message.action != null),
        modifier = modifier,
    ) {
        ThreadMessageRowContent(message, reader, agentLabel, focused, expanded, expandedOverride, showsTimestamp)
    }
}

@Composable
private fun ThreadMessageRowContent(
    message: ThreadMessageUi,
    reader: ThreadReader,
    agentLabel: String,
    focused: Boolean,
    expanded: Boolean,
    expandedOverride: Boolean?,
    showsTimestamp: Boolean,
) {
    val colors = LightThemeTokens.colors
    when (message.kind) {
        ThreadMessageKind.Tool -> {
            ToolBlock(
                message = message,
                expandedOverride = expandedOverride,
                onMeasuredLines = { reader.recordBlockLines(message.id, it) },
            )
            if (expanded) ExpandedTimestamp(message)
        }

        ThreadMessageKind.Reasoning -> {
            ReasoningBlock(
                message = message,
                expandedOverride = expandedOverride,
                onMeasuredLines = { reader.recordBlockLines(message.id, it) },
            )
            if (expanded) ExpandedTimestamp(message)
        }

        ThreadMessageKind.Clarify -> {
            FramedBlock(borderColor = colors.content, focused = focused) {
                LightText(text = message.title ?: "CLARIFY", variant = LightTextVariant.Superfine)
                LightText(text = message.body, variant = LightTextVariant.Detail)
                message.origin?.let { LightText(text = it, variant = LightTextVariant.Superfine) }
                if (message.toolName != null && message.origin?.startsWith("tool:") != true) {
                    LightText(text = "· tool: ${message.toolName}", variant = LightTextVariant.Superfine)
                }
            }
        }

        ThreadMessageKind.Approval -> {
            // The request reads as one card above its answer buttons, like a clarify prompt.
            FramedBlock(borderColor = colors.content, focused = focused) {
                LightText(text = "APPROVAL", variant = LightTextVariant.Superfine)
                LightText(
                    text = message.body,
                    variant = LightTextVariant.Detail,
                )
                message.origin?.let { LightText(text = it, variant = LightTextVariant.Superfine) }
            }
        }

        ThreadMessageKind.Error -> {
            LightText(
                text = "ERROR",
                variant = LightTextVariant.Superfine,
                color = colors.content,
            )
            LightText(
                text = message.body,
                variant = LightTextVariant.Paragraph,
                color = colors.content,
            )
        }

        ThreadMessageKind.System -> {
            if (message.decisionOption) {
                // An answer to a question the agent asked is a button, not a transcript line.
                DecisionButtonRow(
                    label = message.body,
                    focused = focused,
                    enabled = message.action != null,
                )
            } else {
                LightText(text = "· ${message.body}", variant = LightTextVariant.Detail)
            }
        }

        ThreadMessageKind.User,
        ThreadMessageKind.Assistant,
        -> {
            val label = if (message.kind == ThreadMessageKind.User) "YOU" else agentLabel.uppercase()
            LightText(
                text = label,
                variant = LightTextVariant.Superfine,
            )
            if (message.body.isNotBlank()) {
                MarkdownText(text = message.body)
            }
        }
    }

    val media = message.mediaLabel?.takeIf { it.isNotBlank() }
    if (media != null) {
        LightText(
            text = media,
            variant = LightTextVariant.Detail,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (showsTimestamp && message.timestamp != null) {
        LightText(
            text = message.timestamp,
            variant = LightTextVariant.Superfine,
        )
    }
}

@Composable
private fun ExpandedTimestamp(message: ThreadMessageUi) {
    val timestamp = message.timestamp ?: return
    LightText(
        text = timestamp,
        variant = LightTextVariant.Superfine,
    )
}
