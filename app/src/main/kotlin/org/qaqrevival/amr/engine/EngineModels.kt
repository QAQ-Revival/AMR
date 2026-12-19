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
    /** `modId:fileSha1` of every layer, lowest priority first. */
    val layers: List<String>,
    val versionId: String,
    val appliedAt: Long,
    val conflicts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
data class AppliedState(
    val server: String = "",
    val versionId: String = "",
    val apkVersionCode: Long = 0,
    val bundles: Map<String, AppliedBundle> = emptyMap(),
    val checkedAt: Long = 0,
)

data class UpdateReport(
    val oldVersion: String,
    val newVersion: String,
    val apkChanged: Boolean,
    /** Bundles the game replaced since this app wrote them. */
    val overwritten: List<String>,
    /** Enabled mods whose files are not in effect. */
    val affectedMods: List<String>,
    /** Bundles this app manages that the current game no longer lists. */
    val missing: List<String>,
) {
    val versionChanged: Boolean get() = oldVersion.isNotEmpty() && oldVersion != newVersion
    val needsRepair: Boolean get() = overwritten.isNotEmpty() || affectedMods.isNotEmpty()
}
