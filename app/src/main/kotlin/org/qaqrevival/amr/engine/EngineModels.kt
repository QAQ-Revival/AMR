package org.qaqrevival.amr.engine

import kotlinx.serialization.Serializable

/** Where the pristine copy of a replaced bundle came from. */
@Serializable
enum class OriginalLocation { DOWNLOADED, APK }

@Serializable
data class AppliedBundle(
    val logical: String,
    /** File name under `Bundles/` at the time of writing (may carry a content tag). */
    val physical: String,
    val originalMd5: String,
    val originalSize: Long,
    val originalLocation: OriginalLocation = OriginalLocation.DOWNLOADED,
    val outputMd5: String,
    val outputSize: Long,
    val outputModified: Long = 0,
    /** `versionId:fileSha1` of every version the file was built from. */
    val layers: List<String>,
    val versionId: String,
    val appliedAt: Long,
    val warnings: List<String> = emptyList(),
    /** A per-bundle choice, independent of the versions laid over the file. */
    val enhancedPages: Int = 0,
    val enhancementVersion: Int = 0,
    val excludedParts: Set<String> = emptySet(),
)

@Serializable
data class AppliedState(
    val server: String = "",
    val versionId: String = "",
    val apkVersionCode: Long = 0,
    val bundles: Map<String, AppliedBundle> = emptyMap(),
    val checkedAt: Long = 0,
    /**
     * Originals this app put back, by logical path with the time the file was written. Such a
     * file is still owned by the app's helper rather than the game, like a replaced one; this
     * is how the two are told apart without reading the file again.
     */
    val returned: Map<String, Long> = emptyMap(),
    /** Originals explicitly prepared for HD, retained even while the master switch is off. */
    val qualityPaths: Set<String> = emptySet(),
)

data class UpdateReport(
    val oldVersion: String,
    val newVersion: String,
    val apkChanged: Boolean,
    /** Bundles the game replaced since this app wrote them. */
    val overwritten: List<String>,
    /** Versions in use whose files are not in effect. */
    val affectedMods: List<String>,
    /** Bundles this app manages that the current game no longer lists. */
    val missing: List<String>,
    /** Versions in use for a bundle the current game does not have at all; they cannot take effect. */
    val absent: List<String> = emptyList(),
    /** Identity of the check, so incremental checks cannot reuse another client's results. */
    val checkedServer: String? = null,
    val checkedApkVersion: Long? = null,
    /** Files whose installed combination differs from the user's current selection. */
    val selectionChanges: List<String> = emptyList(),
) {
    val versionChanged: Boolean get() = oldVersion.isNotEmpty() && oldVersion != newVersion
    val needsRepair: Boolean get() = overwritten.isNotEmpty() || affectedMods.isNotEmpty() || selectionChanges.isNotEmpty()
}
