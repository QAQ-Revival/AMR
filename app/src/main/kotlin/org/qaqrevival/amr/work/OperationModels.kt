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

/** Files of an import that are the game's own and were held back, until the user says whether to import them anyway. */
data class HeldImport(val sessionId: String, val files: List<String>)

/** Versions an import brought that are not in use yet, until the user says whether to use them all. */
data class UsableImport(val ids: List<String>)

/** Picked sources waiting to be imported: what each is called, and the name offered for its versions. */
data class ImportRequest(val sources: List<String>, val names: List<String>)
