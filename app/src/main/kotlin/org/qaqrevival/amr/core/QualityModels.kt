package org.qaqrevival.amr.core

import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.unity.ark.LogicalPath

private fun owners(path: String) = if (path.startsWith("avg/characters/", true))
    LogicalPath.characterIds(path) + setOfNotNull(StoryPortraits.operatorId(path))
else LogicalPath.characterIds(path)

/** An empty scope means the master switch. Store only the user's exceptions, never
 * the effective value inherited from a parent. Part keys are stable across AB updates. */
data class QualityScope(
    val operators: Set<String> = emptySet(),
    val logical: String? = null,
    val part: String? = null,
) {
    val global get() = operators.isEmpty() && logical == null
    val token get() = "${logical?.lowercase()}|${part ?: "*"}"
    fun matches(path: String) = when {
        logical != null -> logical.equals(path, true)
        operators.isNotEmpty() -> owners(path).any { it in operators }
        else -> true
    }
}

data class ArtworkQuality(
    val enabled: Boolean = true,
    val disabledOperators: Set<String> = emptySet(),
    val disabledParts: Set<String> = emptySet(),
) {
    fun with(scope: QualityScope, on: Boolean): ArtworkQuality = when {
        scope.global -> copy(enabled = on)
        scope.operators.isNotEmpty() -> copy(disabledOperators = if (on) disabledOperators - scope.operators else disabledOperators + scope.operators)
        else -> copy(disabledParts = if (on) disabledParts - scope.token else disabledParts + scope.token)
    }

    fun permits(logical: String) = enabled && owners(logical).none { it in disabledOperators } &&
        QualityScope(logical = logical).token !in disabledParts

    fun parentEnabled(scope: QualityScope) = scope.global || enabled && (scope.logical == null ||
        owners(scope.logical).none { it in disabledOperators } && (scope.part == null || permits(scope.logical)))

    fun active(scope: QualityScope): Boolean = parentEnabled(scope) && when {
        scope.global -> enabled
        scope.operators.isNotEmpty() -> scope.operators.none { it in disabledOperators }
        else -> scope.token !in disabledParts
    }

    fun excluded(logical: String): Set<String> {
        val prefix = logical.lowercase() + "|"
        return disabledParts.filter { it.startsWith(prefix) }.mapTo(hashSetOf()) { it.removePrefix(prefix) }
    }

    companion object {
        fun supports(path: String) = ContentTypes.classify(path) in types
        fun supportsMod(path: String) = ContentTypes.classify(path) !in audio
        private val audio = setOf(ContentTypes.VOICE, ContentTypes.SOUND, ContentTypes.MUSIC)
        private val types = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.CG,
            ContentTypes.STORY, ContentTypes.CHIBI, ContentTypes.ENEMY, ContentTypes.HOME, ContentTypes.NAMECARD, ContentTypes.AVATAR)
    }
}
