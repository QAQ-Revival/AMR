package org.qaqrevival.amr.library

import org.qaqrevival.amr.unity.ark.LogicalPath

/**
 * Where a version is kept: `<category>/<item>/<part>/<version>`, by the game's own names. What
 * has no parts, such as a name card or a single picture, is kept as `<category>/<item>/<version>`.
 *
 * | category   | item                    | part                                  |
 * |------------|-------------------------|---------------------------------------|
 * | operators  | the operator            | artwork, model, portrait, voice, …    |
 * | npcs       | the character           | portrait                              |
 * | albums     | a bundle of pictures    | picture                               |
 * | pictures   | a picture or background |                                       |
 * | namecards, interface, audio, other | the game file |                         |
 *
 * The names only have to be stable and allowed on Android's shared storage. What a version is
 * for is read from its record, never from its folder.
 */
object Shelf {
    const val RECORD = "version.json"

    /** Folders a version can be under the library's root, its own included. */
    const val DEPTH = 4

    private val operatorTypes = setOf(
        ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.VOICE, ContentTypes.CHIBI, ContentTypes.STORY,
    )
    private val illegal = Regex("""[^\p{L}\p{N}._+#@-]""")
    /** `avg_npc_083_1` is an expression of `avg_npc_083`, whose own number stays. */
    private val variant = Regex("""(?<!npc)_\d+$""")

    /** The folder of [info] under the library's root, with its own name at the end. */
    fun path(info: ModInfo): String = (item(info) + name(info.id)).joinToString("/")

    private fun item(info: ModInfo): List<String> {
        val logical = info.file.logical?.lowercase()
            ?: return listOf("other", "unknown", name(info.file.origin.ifEmpty { info.file.path }.substringAfterLast('/')))
        val type = ContentTypes.classify(logical)
        val stem = logical.substringAfterLast('/').removeSuffix(".ab")
        val whole = logical.removeSuffix(".ab").replace('/', '.')
        val part = info.parts.firstOrNull()?.let(::name)
        if (type in operatorTypes) {
            val owner = info.characters.singleOrNull()
                ?: if (type == ContentTypes.STORY) null else LogicalPath.characterIds(logical).singleOrNull()
            if (owner != null) return listOf("operators", name(owner), part ?: name(ContentTypes.voiceFolder(logical) ?: whole))
        }
        return when (type) {
            ContentTypes.STORY -> listOf("npcs", name(stem.replace(variant, "")), part ?: name(stem))
            ContentTypes.CG -> if (onlyPart(logical) == null && part != null) listOf("albums", name(stem), part) else listOf("pictures", name(stem))
            ContentTypes.NAMECARD -> listOf("namecards", name(stem))
            ContentTypes.HOME, ContentTypes.AVATAR, ContentTypes.UI -> listOf("interface", name(whole))
            ContentTypes.MUSIC, ContentTypes.SOUND, ContentTypes.VOICE -> listOf("audio", name(whole))
            else -> listOfNotNull("other", name(whole), part)
        }
    }

    /** `art:char_002_amiya_1+` becomes `art-char_002_amiya_1+`; the game marks some names `[uc]`. */
    private fun name(id: String): String {
        val clean = id.removePrefix("[uc]").replace(':', '-').replace(illegal, "_").trimStart('.').trimEnd('.')
        return clean.take(120).ifEmpty { "_" }
    }
}
