package org.qaqrevival.amr.ui.viewer

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassTabRowDefaults
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Resource tabs keep their names; a small green dot marks sources replaced by mods. */
@Composable
fun PreviewTabs(
    pages: List<PreviewPage>,
    selected: Int,
    modded: Map<String, List<LibraryMod>>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlassTabRowDefaults.primaryColors()
    val shape = GlassTabRowDefaults.shape(34.dp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val normalStyle = MiuixTheme.textStyles.body2
    val selectedStyle = MiuixTheme.textStyles.subtitle
    val backdrop = LocalPageBackdrop.current
    val scroll = rememberScrollState()
    var viewportWidth by remember { mutableIntStateOf(0) }
    val shadowPadding = 20.dp
    Row(
        modifier.fillMaxWidth().onSizeChanged { viewportWidth = it.width }
            .layout { measurable, constraints ->
                // Let the scroll layer contain the whole shadow without making the header taller.
                val extra = shadowPadding.roundToPx()
                val placeable = measurable.measure(constraints.copy(minHeight = 0).offset(vertical = extra * 2))
                layout(placeable.width, (placeable.height - extra * 2).coerceAtLeast(0)) { placeable.placeRelative(0, -extra) }
            }
            .horizontalScroll(scroll).padding(horizontal = AmrDimens.Page, vertical = shadowPadding)
            .height(34.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        pages.forEachIndexed { index, page -> key(page.key) {
            val active = selected == index
            val changed = page.sources.mapNotNull { modded[it.lowercase()] }.filter { it.isNotEmpty() }
            val marked = changed.isNotEmpty()
            val status = if (marked) stringResource(if (changed.any { it.size > 1 }) R.string.modded_conflict else R.string.modded_title) else null
            // Keep width stable when selection changes the text weight.
            val textWidth = remember(measurer, page.label, normalStyle, selectedStyle) {
                maxOf(
                    measurer.measure(page.label, normalStyle, maxLines = 1, softWrap = false).size.width,
                    measurer.measure(page.label, selectedStyle, maxLines = 1, softWrap = false).size.width,
                )
            }
            val width = maxOf(56.dp, with(density) { textWidth.toDp() } + 32.dp + if (marked) 11.dp else 0.dp)
            val requester = remember { BringIntoViewRequester() }
            LaunchedEffect(active, viewportWidth, width, density) {
                if (active && viewportWidth > 0) {
                    withFrameNanos { }
                    val margin = with(density) { AmrDimens.Page.toPx() }
                    requester.bringIntoView(Rect(-margin, 0f, with(density) { width.toPx() } + margin, with(density) { 34.dp.toPx() }))
                }
            }
            val fill by animateColorAsState(if (active) colors.selectedContainerColor else Color.Transparent, label = "previewTabFill")
            val textColor by animateColorAsState(if (active) colors.selectedContentColor else colors.contentColor, label = "previewTabText")
            GlassFloatingActionButton(
                onClick = { onSelect(index) },
                modifier = Modifier.width(width).height(34.dp).bringIntoViewRequester(requester).clearAndSetSemantics {
                    role = Role.Tab
                    this.selected = active
                    contentDescription = page.label
                    if (status != null) stateDescription = status
                    onClick { onSelect(index); true }
                },
                backdrop = backdrop,
                size = 34.dp,
                shape = shape,
                fill = colors.restingContainerColor,
                material = GlassTabRowDefaults.material(),
                stroke = if (active) null else GlassTabRowDefaults.stroke(),
                shadow = GlassShadows.Float,
            ) {
                Box(Modifier.fillMaxSize().background(fill, shape), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (marked) {
                            Box(Modifier.size(5.dp).background(AmrColors.Success, CircleShape))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(page.label, style = if (active) selectedStyle else normalStyle, color = textColor, maxLines = 1)
                    }
                }
            }
        } }
    }
}
