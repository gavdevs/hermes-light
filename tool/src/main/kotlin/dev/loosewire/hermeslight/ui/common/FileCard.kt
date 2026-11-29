package dev.loosewire.hermeslight.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.lightClickable
import dev.loosewire.hermeslight.ui.FileResult
import dev.loosewire.hermeslight.ui.formatFileSize

/** The whole card is the open target; focus changes its one shared square frame. */
@Composable
internal fun FileCard(
    file: FileResult,
    caption: String,
    focused: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FramedBlock(
        borderColor = LightThemeTokens.colors.content,
        focused = focused,
        modifier = modifier.lightClickable(onClick = onOpen),
    ) {
        LightText(
            text = file.name,
            variant = LightTextVariant.Detail,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        LightText(
            text = "${file.extension} · ${formatFileSize(file.size)} · $caption",
            variant = LightTextVariant.Superfine,
            color = LightThemeTokens.colors.contentSecondary,
        )
        LightText(text = "open", variant = LightTextVariant.Detail, underline = true)
    }
}
