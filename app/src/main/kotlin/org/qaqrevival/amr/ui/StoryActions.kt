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
    private class Request(val ids: List<String>, val restores: Boolean, val commit: () -> Unit)
    private var request by mutableStateOf<Request?>(null)

    /** Uses the versions [use] for their parts, and the game's own files for the parts of [drop]. */
    fun choose(use: Collection<String>, drop: Collection<String> = emptyList()) {
        val mods = amr.mods.value
        val next = org.qaqrevival.amr.library.choose(mods, use, drop)
        val stories = mods.asSequence().filter { it.inUse != (it.id in next) }
            .flatMap { mod -> mod.info.slots.asSequence().map { keyStories(amr, it.logical, it.key) } }
            .filter { it.size > 1 }.flatten().distinct().toList()
        if (stories.isEmpty()) amr.choose(use, drop)
        else request = Request(stories, restores = use.isEmpty()) { amr.choose(use, drop) }
    }

    @Composable
    fun Dialog() {
        val current = request
        AmrDialog(
            show = current != null,
            title = stringResource(R.string.story_shared_title, current?.ids?.size ?: 0),
            summary = stringResource(R.string.story_shared_hint),
            onDismissRequest = { request = null },
            dismiss = stringResource(R.string.action_cancel),
            confirm = stringResource(if (current?.restores == true) R.string.parts_restore else R.string.parts_use),
            onConfirm = {
                request = null
                current?.commit?.invoke()
            },
        ) {
            val height = LocalWindowInfo.current.containerDpSize.height
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = height * 0.4f)) {
                items(current?.ids.orEmpty(), key = { it }) { id ->
                    Text(storyTitle(id), style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(vertical = 7.dp))
                }
            }
        }
    }
}
