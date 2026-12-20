package org.qaqrevival.amr.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Line icons drawn for AMR itself, in the stroke the miuix symbols use. */
object AmrIcons {
    /**
     * The app's mark: three layers, the mod on top of the game's own files. The same drawing as the
     * launcher icon, at the 24 dp grid; tint it like any icon.
     */
    val Logo: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder("AmrLogo", 24.dp, 24.dp, 24f, 24f).apply {
            line(alpha = 0.45f) { moveTo(3.5f, 16f); lineTo(12f, 21f); lineTo(20.5f, 16f) }
            line(alpha = 0.7f) { moveTo(3.5f, 12f); lineTo(12f, 17f); lineTo(20.5f, 12f) }
            line { moveTo(12f, 3f); lineTo(20.5f, 8f); lineTo(12f, 13f); lineTo(3.5f, 8f); close() }
        }.build()
    }

    /** Two straight arrows past each other: what it sits beside can be exchanged for another. */
    val Swap: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder("AmrSwap", 24.dp, 24.dp, 24f, 24f).apply {
            line { moveTo(4f, 9f); lineTo(20f, 9f); moveTo(16f, 5f); lineTo(20f, 9f) }
            line { moveTo(20f, 15f); lineTo(4f, 15f); moveTo(8f, 19f); lineTo(4f, 15f) }
        }.build()
    }

    private fun ImageVector.Builder.line(alpha: Float = 1f, width: Float = 1.8f, block: PathBuilder.() -> Unit) {
        path(
            stroke = SolidColor(Color.Black),
            strokeAlpha = alpha,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }
}
