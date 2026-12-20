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
import org.qaqrevival.amr.library.PartChange
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

val LocalStoryActions = staticCompositionLocalOf<StoryActions> { error("No story actions") }

/** One prompt per operation, even for a batch. The normal controller still applies the changes. */
class StoryActions(private val amr: AmrController) {
    private class Request(val ids: List<String>, val changes: Map<String, Boolean>, val commit: () -> Unit)
    private var request by mutableStateOf<Request?>(null)

    fun setEnabled(ids: Collection<String>, enabled: Boolean) = setEnabled(ids.associateWith { enabled })

    fun setEnabled(changes: Map<String, Boolean>) {
        val stories = amr.mods.value.asSequence()
            .filter { it.id in changes && (changes[it.id] != it.enabled || it.partial) }
            .map { amr.resources.storyIds(it.info) }
            .filter { it.size > 1 }.flatten().distinct().toList()
        if (stories.isEmpty()) amr.setEnabled(changes)
        else request = Request(stories, changes) { amr.setEnabled(changes) }
    }

    fun applyParts(changes: Map<String, PartChange>, stories: Set<String>, accepted: () -> Unit) {
        val commit = { amr.applyParts(changes); accepted() }
        if (stories.size < 2) commit() else request = Request(stories.toList(), emptyMap(), commit)
    }

    @Composable
    fun Dialog() {
        val current = request
        val changes = current?.changes
        val action = when (changes?.values?.distinct()?.singleOrNull()) {
            true -> R.string.action_enable
            false -> R.string.action_disable
            null -> R.string.action_ok
        }
        AmrDialog(
            show = current != null,
            title = stringResource(R.string.story_shared_title, current?.ids?.size ?: 0),
            summary = stringResource(R.string.story_shared_hint),
            onDismissRequest = { request = null },
            dismiss = if (changes != null) stringResource(R.string.action_cancel) else null,
            confirm = stringResource(action),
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
