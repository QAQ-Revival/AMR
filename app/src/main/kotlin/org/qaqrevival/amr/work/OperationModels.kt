package org.qaqrevival.amr.work

/**
 * @param detailed long work (an import) that gets a dialog of its own, which can be put away
 *   while the work goes on.
 */
data class OperationProgress(val title: String, val step: String = "", val done: Int = 0, val total: Int = 0, val detailed: Boolean = false) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    val percent: Int get() = (fraction * 100).toInt()
}

data class OperationResult(
    val title: String,
    val message: String,
    val success: Boolean,
    val details: List<String> = emptyList(),
)

data class LockedArchive(val id: Int, val name: String, val wrong: Boolean = false)
data class PasswordRequest(val sessionId: String, val archives: List<LockedArchive>, val imported: Int)

/** Only paths and labels live for the whole batch. Open the two bundles on demand. */
class SimilarImport(
    val id: String, val logical: String, val part: String, val existing: String, val incoming: String,
    val existingLayer: String? = null,
    val load: () -> org.qaqrevival.amr.unity.merge.TextureReview,
)

enum class ImportDecision { EXISTING, NEW, BOTH }

class HeldImport(
    val sessionId: String, val files: List<String>, val comparisons: List<SimilarImport> = emptyList(),
) {
    internal val decision = kotlinx.coroutines.CompletableDeferred<Map<String, ImportDecision>>()

    // A review can be put away without treating the unseen pages as declined.
    internal fun submit(answers: List<ImportDecision?>): Boolean {
        if (answers.size != comparisons.size || answers.any { it == null }) return false
        return decision.complete(comparisons.indices.associate { comparisons[it].id to checkNotNull(answers[it]) })
    }
}

/** Versions an import brought that are not in use yet, until the user says whether to use them all. */
data class UsableImport(val ids: List<String>, val imported: Int = ids.size, val absent: Int = 0)

/** Picked sources waiting to be imported: what each is called, and the name offered for its versions. */
data class ImportRequest(val sources: List<String>, val names: List<String>)
