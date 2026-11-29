package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.RectangleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp

/**
 * The one frame used by transcript blocks and the composer. Keeping the width and radius here
 * means a bordered field and a bordered tool row cannot drift apart.
 */
internal val FRAMED_BLOCK_BORDER_WIDTH = 1.dp

/** Square corners by owner direction: the Light look is a hard-edged white rule, not a rounded card. */
internal val FRAMED_BLOCK_CORNER_RADIUS = 0.dp

internal val FRAMED_BLOCK_SHAPE: Shape = RectangleShape

/** A full-width bordered surface. [borderColor] carries the block's hierarchy, not its size. */
@Composable
internal fun FramedBlock(
    borderColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .border(FRAMED_BLOCK_BORDER_WIDTH, borderColor, FRAMED_BLOCK_SHAPE)
                .padding(
                    horizontal = 0.5f.gridUnitsAsDp(),
                    vertical = 0.35f.verticalGridUnitsAsDp(),
                ),
        verticalArrangement = Arrangement.spacedBy(0.15f.verticalGridUnitsAsDp()),
        content = content,
    )
}
