package org.qaqrevival.amr.library

import org.qaqrevival.amr.unity.assets.BundleSummary

/** Content labels shown on mods, derived from the bundle path and what the bundle holds. */
object ContentTypes {
    const val ILLUSTRATION = "illustration"
    const val SKIN = "skin"
    const val DYNAMIC = "dynamic"
    const val CHIBI = "chibi"
    const val STORY = "story"
    const val CG = "cg"
    const val VOICE = "voice"
    const val MUSIC = "music"
    const val SOUND = "sound"
    const val HOME = "home"
    const val NAMECARD = "namecard"
    const val AVATAR = "avatar"
    const val ENEMY = "enemy"
    const val EFFECT = "effect"
    const val UI = "ui"
    const val OTHER = "other"

    val ALL = listOf(ILLUSTRATION, SKIN, DYNAMIC, CHIBI, STORY, CG, VOICE, MUSIC, SOUND, HOME, NAMECARD, AVATAR, ENEMY, EFFECT, UI, OTHER)

    @androidx.annotation.StringRes
    fun label(key: String): Int = when (key) {
        ILLUSTRATION -> org.qaqrevival.amr.R.string.content_illustration
        SKIN -> org.qaqrevival.amr.R.string.content_skin
        DYNAMIC -> org.qaqrevival.amr.R.string.content_dynamic
        CHIBI -> org.qaqrevival.amr.R.string.content_chibi
        STORY -> org.qaqrevival.amr.R.string.content_story
        CG -> org.qaqrevival.amr.R.string.content_cg
        VOICE -> org.qaqrevival.amr.R.string.content_voice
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

    private val chibiName = Regex("""^(front_|back_|build_)?char_\d+_""", RegexOption.IGNORE_CASE)

    fun classify(logical: String?, summary: BundleSummary?): Set<String> {
        val path = logical?.lowercase().orEmpty()
        val out = LinkedHashSet<String>()
        fun hasIllust() = summary?.containers?.any { it.contains("/illust_") || it.substringAfterLast('/').startsWith("illust_") } == true
        fun hasChibi() = summary?.textAssets?.any { name ->
            name.endsWith(".skel", true) || name.endsWith(".atlas", true) || chibiName.containsMatchIn(name)
        } == true || summary?.textures?.any { it.name.startsWith("build_", true) } == true
        when {
            path.startsWith("chararts/") -> {
                if (hasIllust() || summary == null) out += ILLUSTRATION
                if (hasChibi()) out += CHIBI
            }
            path.startsWith("skinpack/") -> {
                out += SKIN
                if (hasIllust()) out += ILLUSTRATION
                if (hasChibi()) out += CHIBI
            }
            path.startsWith("arts/dynchars/effect") -> out += EFFECT
            path.startsWith("arts/dynchars/") -> out += DYNAMIC
            path.startsWith("avg/characters/") -> out += STORY
            path.startsWith("avg/imgs/") || path.startsWith("avg/images/") || path.startsWith("avg/bg/") -> out += CG
            path.startsWith("audio/") -> out += when {
                "/voice" in path -> VOICE
                "/music" in path || "/bgm" in path -> MUSIC
                else -> SOUND
            }
            path.startsWith("arts/ui/homebackground/") -> out += HOME
            path.startsWith("arts/ui/namecardskin/") -> out += NAMECARD
            path.startsWith("arts/charavatars/") || path.startsWith("arts/charportraits/") -> out += AVATAR
            path.startsWith("battle/prefabs/enemies/") -> out += ENEMY
            path.startsWith("battle/prefabs/effects/") || path.startsWith("refs/fx") || path.startsWith("avg/effects/") -> out += EFFECT
            path.startsWith("battle/prefabs/") -> out += CHIBI
            path.startsWith("ui/") || path.startsWith("arts/ui/") || path.startsWith("spritepack/") || path.startsWith("activity/") -> out += UI
            else -> out += OTHER
        }
        return out
    }
}
