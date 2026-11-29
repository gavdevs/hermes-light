package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import dev.loosewire.hermeslight.ModelOption
import dev.loosewire.hermeslight.ModelSelectorState
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.isCurrentModel
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.WheelScroll

/** Composer-owned overlay, not another navigation destination. Back keeps the draft untouched. */
@Composable
internal fun ModelSelectorSheet(
    state: ModelSelectorState,
    onSelect: (ModelOption) -> Unit,
    onRefresh: () -> Unit,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    val confirmation = state.confirmation
    val list = rememberLazyListState()
    var focused by remember(state.options, confirmation) {
        mutableIntStateOf(
            if (confirmation != null) {
                1 // Cancel is the safe initial choice; confirmation always requires an explicit action.
            } else {
                state.options.indexOfFirst(state::isCurrentModel).coerceAtLeast(0)
            },
        )
    }
    val last = if (confirmation != null) 1 else state.options.size
    val busy = state.loading || state.saving

    fun activate() {
        if (busy) return
        when {
            confirmation != null && focused == 0 -> onConfirm()
            confirmation != null -> onClose()
            focused == state.options.size -> onRefresh()
            else -> state.options.getOrNull(focused)?.let(onSelect)
        }
    }

    LaunchedEffect(focused, confirmation, state.options) {
        val index = focused + if (confirmation != null) 1 else 0
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    WheelScroll(
        turnSensitivity = if (confirmation != null) WheelTurnSensitivity.Deliberate else WheelTurnSensitivity.Row,
        onUp = { if (!busy) focused = (focused - 1).coerceAtLeast(0) },
        onDown = { if (!busy) focused = (focused + 1).coerceAtMost(last) },
        onClick = { activate() },
        onBack = onClose,
    ) {
        Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
            CompactTopBar(title = "Model", onBack = onClose)
            HintLine("For this session")
            state.current?.let { HintLine("Current: ${it.label}") }
            if (state.loading) HintLine("loading models…")
            if (state.saving) HintLine("setting model…")
            state.error?.let { HintLine(it) }
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (confirmation != null) {
                    item { LightText(confirmation, LightTextVariant.Detail, modifier = Modifier.padding(8.dp)) }
                    items(2) { index ->
                        FocusRow(
                            focused = focused == index,
                            enabled = !busy,
                            onClick =
                                when {
                                    busy -> null
                                    index == 0 -> onConfirm
                                    else -> onClose
                                },
                        ) {
                            LightText(if (index == 0) "Confirm model change" else "Cancel", LightTextVariant.Detail)
                        }
                    }
                } else {
                    itemsIndexed(state.options) { index, option ->
                        FocusRow(
                            focused = focused == index,
                            enabled = !busy,
                            onClick = if (busy) null else ({ onSelect(option) }),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            LightText(
                                option.label,
                                LightTextVariant.Detail,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.isCurrentModel(option)) LightText("current", LightTextVariant.Superfine, lighten = true)
                        }
                    }
                    item {
                        if (state.options.isEmpty() && !busy) HintLine("No models available")
                        FocusRow(
                            focused = focused == state.options.size,
                            enabled = !busy,
                            onClick = if (busy) null else onRefresh,
                        ) {
                            LightText("Refresh models", LightTextVariant.Detail)
                        }
                    }
                }
            }
        }
    }
}
