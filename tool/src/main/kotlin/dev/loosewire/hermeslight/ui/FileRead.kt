package dev.loosewire.hermeslight.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.loosewire.hermeslight.net.DashboardFile
import dev.loosewire.hermeslight.net.FileReadState
import dev.loosewire.hermeslight.net.loadFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A null path means no viewer: cards and transcript refreshes never load file contents. */
@Composable
internal fun rememberFileReadState(
    path: String?,
    readFile: suspend (String) -> DashboardFile,
): State<FileReadState> {
    val state = remember(path) { mutableStateOf<FileReadState>(FileReadState.Loading) }
    // Only opening/changing the file starts a read; layout and callback changes cannot restart it.
    LaunchedEffect(path) {
        if (path != null) {
            state.value = withContext(Dispatchers.Default) { loadFile(path, readFile) }
        }
    }
    return state
}
