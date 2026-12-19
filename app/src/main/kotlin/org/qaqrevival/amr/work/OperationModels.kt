package org.qaqrevival.amr.work

data class OperationProgress(val title: String, val step: String = "", val done: Int = 0, val total: Int = 0) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    val percent: Int get() = (fraction * 100).toInt()
}

data class OperationResult(
    val title: String,
    val message: String,
    val success: Boolean,
    val details: List<String> = emptyList(),
)

data class PasswordRequest(val sessionId: String, val archive: String, val wrong: Boolean)
