package org.qaqrevival.amr.library

/**
 * What a bundle is, told from its game path. The Android client keeps one kind of content per
 * bundle: an operator's default look in `chararts/`, all of their outfits together in `skinpack/`,
 * one animated artwork per bundle in `arts/dynchars/`, one voice bundle per language.
 */
object ContentTypes {
    const val ORIGINAL = "original"
    const val SKIN = "skin"
    const val DYNAMIC = "dynamic"
    const val VOICE = "voice"
    const val CHIBI = "chibi"
    const val STORY = "story"
    const val CG = "cg"
    const val MUSIC = "music"
    const val SOUND = "sound"
    const val HOME = "home"
    const val NAMECARD = "namecard"
    const val AVATAR = "avatar"
    const val ENEMY = "enemy"
    const val EFFECT = "effect"
    const val UI = "ui"
    const val OTHER = "other"

    /** In the order lists show them. */
    val ALL = listOf(ORIGINAL, SKIN, DYNAMIC, VOICE, CHIBI, STORY, CG, MUSIC, SOUND, HOME, NAMECARD, AVATAR, ENEMY, EFFECT, UI, OTHER)

    @androidx.annotation.StringRes
    fun label(key: String): Int = when (key) {
        ORIGINAL -> org.qaqrevival.amr.R.string.content_original
        SKIN -> org.qaqrevival.amr.R.string.content_skin
        DYNAMIC -> org.qaqrevival.amr.R.string.content_dynamic
        VOICE -> org.qaqrevival.amr.R.string.content_voice
        CHIBI -> org.qaqrevival.amr.R.string.content_chibi
        STORY -> org.qaqrevival.amr.R.string.content_story
        CG -> org.qaqrevival.amr.R.string.content_cg
        MUSIC -> org.qaqrevival.amr.R.string.content_music
        SOUND -> org.qaqrevival.amr.R.string.content_sound
        HOME -> org.qaqrevival.amr.R.string.content_home
        NAMECARD -> org.qaqrevival.amr.R.string.content_namecard
        AVATAR -> org.qaqrevival.amr.R.string.content_avatar
        ENEMY -> org.qaqrevival.amr.R.string.content_enemy
        EFFECT -> org.qaqrevival.amr.R.string.content_effect
        UI -> org.qaqrevival.amr.R.string.content_ui
        else -> org.qaqrevival.amr.R.string.content_other
    }

    fun classify(logical: String?): String {
        val path = logical?.lowercase().orEmpty()
        return when {
            path.startsWith("skinpack/token_") || path.startsWith("chararts/token_") ||
                path.startsWith("chararts/trap_") -> OTHER
            path.startsWith("chararts/") -> ORIGINAL
            path.startsWith("skinpack/") -> SKIN
            path.startsWith("arts/dynchars/effect") -> EFFECT
            path.startsWith("arts/dynchars/") -> DYNAMIC
            path.startsWith("charpack/") || path.startsWith("npcpack/") -> CHIBI
            path.startsWith("avg/characters/") -> STORY
            path.startsWith("avg/imgs/") || path.startsWith("avg/images/") || path.startsWith("avg/bg/") || path.startsWith("avg/backgrounds/") -> CG
            path.startsWith("audio/") -> when {
                "/voice" in path -> VOICE
                "/music" in path || "/bgm" in path -> MUSIC
                else -> SOUND
            }
            path.startsWith("arts/ui/homebackground/") || path.startsWith("arts/ui/hometheme/") -> HOME
            path.startsWith("arts/ui/namecardskin/") -> NAMECARD
            path.startsWith("arts/charavatars/") || path.startsWith("arts/charportraits/") -> AVATAR
            path.startsWith("battle/prefabs/enemies/") || path.startsWith("battle/enm_pfb") -> ENEMY
            path.startsWith("battle/prefabs/effects/") || path.startsWith("refs/fx") || path.startsWith("avg/effects/") -> EFFECT
            path.startsWith("battle/prefabs/") -> CHIBI
            path.startsWith("ui/") || path.startsWith("arts/ui/") || path.startsWith("spritepack/ui_") || path.startsWith("spritepack/char_") -> UI
            else -> OTHER
        }
    }

    /** The types of [files], in display order. */
    fun of(files: List<ModFile>): List<String> = files.map { classify(it.logical) }.distinct().sortedBy { ALL.indexOf(it) }

    /** Folder of a voice bundle (`voice`, `voice_cn`, …), which names its language; null for other bundles. */
    fun voiceFolder(logical: String?): String? {
        val parts = logical?.lowercase()?.split('/') ?: return null
        return parts.dropLast(1).lastOrNull { it.startsWith("voice") }?.takeIf { parts.first() == "audio" }
    }
}
