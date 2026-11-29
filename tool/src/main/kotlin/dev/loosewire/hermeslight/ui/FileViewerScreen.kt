package dev.loosewire.hermeslight.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import dev.loosewire.hermeslight.net.DashboardFile
import dev.loosewire.hermeslight.net.FileContents
import dev.loosewire.hermeslight.net.FileReadState
import dev.loosewire.hermeslight.net.loadFile
import dev.loosewire.hermeslight.ui.common.RuleLine
import dev.loosewire.hermeslight.ui.common.WheelScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A read-only cover of the retained thread reader, not another navigation destination. */
@Composable
internal fun FileViewerScreen(
    file: FileResult,
    readFile: suspend (String) -> DashboardFile,
    onClose: () -> Unit,
) {
    var state by remember(file.path) { mutableStateOf<FileReadState>(FileReadState.Loading) }
    var image by remember(file.path) { mutableStateOf<ImageBitmap?>(null) }
    var viewportWidth by remember { mutableIntStateOf(0) }
    var viewportHeight by remember { mutableIntStateOf(1) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(file.path, viewportWidth) {
        if (viewportWidth == 0) return@LaunchedEffect
        state = FileReadState.Loading
        val loaded = withContext(Dispatchers.Default) { loadFile(file.path, readFile) }
        if (loaded is FileReadState.Ready && loaded.contents is FileContents.Image) {
            image =
                withContext(Dispatchers.Default) {
                    decodeFileImage(loaded.contents.bytes, viewportWidth)
                }
            state = if (image == null) FileReadState.Failed(file.path) else loaded
        } else {
            state = loaded
        }
    }
    WheelScroll(
        onUp = { scope.launch { scroll.scrollBy(-viewportHeight * 0.8f) } },
        onDown = { scope.launch { scroll.scrollBy(viewportHeight * 0.8f) } },
        onClick = onClose,
        onBack = onClose,
        onLongBack = onClose,
    ) {
        Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
            LightTopBar(
                leftButton = LightBarButton.Text("X", contentDescription = "Close file", onClick = onClose),
                center = LightTopBarCenter.Text(file.name),
            )
            RuleLine()
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onSizeChanged {
                            viewportWidth = it.width
                            viewportHeight = it.height.coerceAtLeast(1)
                        }.verticalScroll(scroll)
                        .padding(0.5f.gridUnitsAsDp()),
            ) {
                when (val current = state) {
                    FileReadState.Loading -> LightText("loading…", LightTextVariant.Detail)
                    is FileReadState.Failed -> {
                        LightText("cannot read this file", LightTextVariant.Detail)
                        LightText(current.path, LightTextVariant.Detail, monospace = true)
                    }
                    is FileReadState.Ready ->
                        when (val contents = current.contents) {
                            is FileContents.Text ->
                                LightText(contents.text, LightTextVariant.Detail, monospace = true)
                            is FileContents.Image ->
                                image?.let { bitmap ->
                                    // The SDK has no image viewer; Foundation supplies only the pixels.
                                    Image(
                                        bitmap = bitmap,
                                        contentDescription = file.name,
                                        contentScale = ContentScale.FillWidth,
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(bitmap.width.toFloat() / bitmap.height),
                                    )
                                }
                            FileContents.Binary -> {
                                LightText(
                                    "binary · ${current.file.mimeType} · ${formatFileSize(current.file.size)}",
                                    LightTextVariant.Detail,
                                )
                                LightText(current.file.path, LightTextVariant.Detail, monospace = true)
                            }
                        }
                }
            }
        }
    }
}

/** Sample to the display width before allocating pixels; large photos need not fill phone RAM. */
private fun decodeFileImage(
    bytes: ByteArray,
    width: Int,
): ImageBitmap? =
    try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            null
        } else {
            options.inJustDecodeBounds = false
            while (options.outWidth / options.inSampleSize / 2 >= width) options.inSampleSize *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    } catch (_: IllegalArgumentException) {
        null
    }
