package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Returning to a destination starts a fresh viewport, not a saved or selected-row anchor. */
@Composable
internal fun rememberTopListState(
    profileId: String?,
    entryRevision: Int,
): LazyListState = remember(profileId, entryRevision) { LazyListState() }
