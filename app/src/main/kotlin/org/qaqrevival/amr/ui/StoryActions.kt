package org.qaqrevival.amr.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

val LocalStoryActions = staticCompositionLocalOf<StoryActions> { error("No story actions") }

/** One prompt per choice, however much it changes: a picture several stories show changes in all of them. */
class StoryActions(private val amr: AmrController) {
    private class Request(val ids: List<String>, val conflicts: List<String>, val restores: Boolean, val commit: () -> Unit)
    private var request by mutableStateOf<Request?>(null)

    /** Uses the versions [use] for their parts, and the game's own files for the parts of [drop]. */
    fun choose(use: Collection<String>, drop: Collection<String> = emptyList()) {
        val mods = amr.mods.value
        val eligible = org.qaqrevival.amr.library.usableIds(mods, use)
        if (eligible.isEmpty() && drop.isEmpty()) return
        val next = org.qaqrevival.amr.library.choose(mods, eligible, drop)
        val stories = mods.asSequence().filter { it.inUse != (it.id in next) }
            .flatMap { mod -> mod.info.slots.asSequence().map { keyStories(amr, it.logical, it.key) } }
            .filter { it.size > 1 }.flatten().distinct().toList()
        val requested = eligible.toSet()
        val dropped = drop.toSet()
        val conflicts = mods.filter { (it.inUse || it.id in requested) && it.id !in next && it.id !in dropped }
        if (stories.isEmpty() && conflicts.isEmpty()) amr.choose(eligible, drop)
        else request = Request(stories, conflicts.map { it.info.name }, restores = eligible.isEmpty()) {
            // If another operation changed the selection, recheck before replacing anything else.
            if (amr.mods.value === mods) amr.choose(eligible, drop) else choose(use, drop)
        }
    }

    @Composable
    fun Dialog() {
        val current = request
        val switching = !current?.conflicts.isNullOrEmpty()
        AmrDialog(
            show = current != null,
            title = if (switching) stringResource(R.string.parts_conflict) else stringResource(R.string.story_shared_title, current?.ids?.size ?: 0),
            summary = stringResource(if (switching) R.string.parts_conflict_hint else R.string.story_shared_hint),
            onDismissRequest = { request = null },
            dismiss = stringResource(R.string.action_cancel),
            confirm = stringResource(when {
                switching -> R.string.parts_switch
                current?.restores == true -> R.string.parts_restore
                else -> R.string.parts_use
            }),
            onConfirm = {
                request = null
                current?.commit?.invoke()
            },
        ) {
            val height = LocalWindowInfo.current.containerDpSize.height
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = height * 0.4f)) {
                items(current?.conflicts.orEmpty()) { name ->
                    Text(name, style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(vertical = 7.dp))
                }
                if (switching && !current?.ids.isNullOrEmpty()) item {
                    Text(stringResource(R.string.story_shared_hint), style = MiuixTheme.textStyles.footnote1)
                }
                items(current?.ids.orEmpty(), key = { it }) { id ->
                    Text(storyTitle(id), style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(vertical = 7.dp))
                }
            }
        }
    }
}
