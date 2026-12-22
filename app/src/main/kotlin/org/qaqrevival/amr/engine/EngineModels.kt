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
    /** `modId:fileSha1` and optional sorted part keys, lowest priority first. */
    val layers: List<String>,
    val versionId: String,
    val appliedAt: Long,
    val conflicts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    /** Optional for old records; IDs involved in conflicts and IDs still contributing output. */
    val conflictMods: List<String>? = null,
    val activeMods: List<String>? = null,
    /** A per-bundle choice, independent of the enabled MOD layers. */
    val enhancedPages: Int = 0,
    val enhancementVersion: Int = 0,
    val excludedParts: Set<String> = emptySet(),
)

fun AppliedBundle.conflictingModIds(): List<String> = conflictMods
    ?: if (conflicts.isNotEmpty()) layers.map { it.substringBefore(':') }.distinct() else emptyList()

fun AppliedBundle.activeModIds(): List<String> = activeMods
    ?: if (conflicts.isNotEmpty()) layers.lastOrNull()?.substringBefore(':')?.let(::listOf).orEmpty()
    else layers.map { it.substringBefore(':') }.distinct()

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
    /** Enabled mods whose files are not in effect. */
    val affectedMods: List<String>,
    /** Bundles this app manages that the current game no longer lists. */
    val missing: List<String>,
    /** Switched-on mods for a bundle the current game does not have at all; they cannot take effect. */
    val absent: List<String> = emptyList(),
    /** Identity of the check, so incremental checks cannot reuse another client's results. */
    val checkedServer: String? = null,
    val checkedApkVersion: Long? = null,
) {
    val versionChanged: Boolean get() = oldVersion.isNotEmpty() && oldVersion != newVersion
    val needsRepair: Boolean get() = overwritten.isNotEmpty() || affectedMods.isNotEmpty()
}
