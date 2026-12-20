package org.qaqrevival.amr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R

/** A narrow marker and a faint wash keep the text readable. The parent card clips its corners. */
fun Modifier.conflictHighlight(conflict: Boolean): Modifier = if (!conflict) this else drawWithCache {
    val tint = Brush.horizontalGradient(listOf(AmrColors.Danger.copy(alpha = 0.065f), Color.Transparent), endX = minOf(size.width, 160.dp.toPx()))
    onDrawBehind {
        drawRect(tint)
        drawRect(AmrColors.Danger.copy(alpha = 0.85f), size = Size(3.dp.toPx(), size.height))
    }
}

@Composable
fun ConflictTags(conflict: Boolean, active: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (conflict) Tag(stringResource(R.string.mod_conflict_tag), color = AmrColors.Danger)
        Tag(stringResource(if (active) R.string.mod_active else R.string.mod_inactive), color = if (active) AmrColors.Success else AmrColors.Warning)
    }
}
