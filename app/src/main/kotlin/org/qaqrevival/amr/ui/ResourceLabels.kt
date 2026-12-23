package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.unity.ark.LogicalPath

private fun resourceKind(path: String): Int? = when {
    path.startsWith("skinpack/token_") || path.startsWith("chararts/token_") || path.endsWith("/[uc]tokens.ab") -> R.string.resource_kind_summons
    "/trap_" in path || "/trap/" in path -> R.string.resource_kind_devices
    path.startsWith("pkgrps/btl_pfb_fx_enemy") -> R.string.resource_kind_enemy_effects
    "/enemy_" in path || path.startsWith("battle/enm_pfb") -> R.string.resource_kind_enemies
    path.startsWith("scenes/") -> when {
        path.endsWith("/lightingdata.ab") || "/lightingsettings" in path -> R.string.resource_kind_lighting
        path.startsWith("scenes/activities/") -> R.string.resource_kind_event_scenes
        path.startsWith("scenes/obt/roguelike/") -> R.string.resource_kind_rogue_scenes
        path.startsWith("scenes/obt/memory/") -> R.string.resource_kind_memory_scenes
        path.startsWith("scenes/obt/sandbox/") -> R.string.resource_kind_sandbox_scenes
        else -> R.string.resource_kind_main_scenes
    }
    path.startsWith("building/diy/") || path.startsWith("arts/shop/furngroup/") || path.startsWith("spritepack/fur_") -> R.string.resource_kind_furniture
    path.startsWith("building/") || path.startsWith("arts/building/") -> R.string.resource_kind_base_rooms
    path.startsWith("arts/shop") || path.startsWith("arts/") && "gacha" in path -> R.string.resource_kind_shop
    path.startsWith("arts/maps/") || "maptestassets" in path -> R.string.resource_kind_maps
    path == "arts/rglktopic.ab" -> R.string.resource_kind_rogue_scenes
    path.startsWith("activity/") || path.startsWith("retro/") || path.startsWith("arkvent/") ||
        path.startsWith("akvt/") || path.startsWith("crisisv2longterm/") -> R.string.resource_kind_events
    path.startsWith("avg/effects/") || path.startsWith("avg/fx/") -> R.string.resource_kind_story_effects
    path.startsWith("avg/") || path.startsWith("arts/avg/") || path.startsWith("cutin/") -> R.string.resource_kind_story_assets
    path.startsWith("arts/loading") -> R.string.resource_kind_loading
    path.startsWith("arts/guidebook") -> R.string.resource_kind_guide
    path.startsWith("arts/items/") || path.startsWith("arts/ui_item_icons_") -> R.string.resource_kind_items
    path.startsWith("arts/") && (path.endsWith("_hub.ab") || path.startsWith("arts/skills/") ||
        path.startsWith("arts/enemies/") || path.startsWith("arts/dynavatars_")) -> R.string.resource_kind_icons
    path.startsWith("battle/prefabs/levelprefabs/") -> R.string.resource_kind_stage_props
    "/effects/" in path || "/fx/" in path || "_fx_" in path -> R.string.resource_kind_effects
    path.startsWith("charpack/") || path.startsWith("npcpack/") -> R.string.resource_kind_characters
    path.startsWith("battle/") || path.startsWith("pkgrps/") -> R.string.resource_kind_battle
    path.startsWith("spritepack/") -> R.string.resource_kind_sprites
    path.startsWith("shaders/") || path.startsWith("graphics/") || path.endsWith("shaders.ab") || "_shader_" in path -> R.string.resource_kind_shaders
    path.startsWith("refs/") || path.startsWith("prefabs/") || path.startsWith("config/") || "common" in path || path.endsWith("lipsync.ab") -> R.string.resource_kind_common
    else -> null
}

@StringRes
fun subjectSection(subject: Subject): Int = when {
    subject.type in Category.OTHER.types -> resourceKind(subject.key) ?: R.string.resource_kind_misc
    subject.key.startsWith("arts/ui/hometheme/") -> R.string.resource_theme
    subject.key.startsWith("arts/charportraits/") -> R.string.resource_portrait
    subject.key.startsWith("avg/effects/") -> R.string.resource_story_effect
    subject.key.startsWith("battle/prefabs/effects/") -> R.string.resource_battle_effect
    subject.key.startsWith("activity/") -> R.string.story_activity
    subject.type == ContentTypes.SOUND -> soundSection(subject.key)
    else -> ContentTypes.label(subject.type)
}

/** Whose sounds a sound bank holds, by where the game keeps it and what it calls it. */
@StringRes
private fun soundSection(key: String): Int {
    val name = key.substringAfterLast('/')
    return when {
        name.startsWith("avg_se_") -> R.string.resource_story_sound
        "/enemy/" in key || name.startsWith("enmy_") -> R.string.resource_enemy_sound
        "/player/" in key -> R.string.resource_operator_sound
        "/custom_se/" in key -> R.string.resource_activity_sound
        else -> ContentTypes.label(ContentTypes.SOUND)
    }
}

@Composable
fun subjectName(subject: Subject): String = resourceName(subject.logical ?: subject.key.removePrefix("?"))

private val cgNumber = Regex("""^(?:pic_rogue_\d+_|\d+_(?:i|mini))(\d+(?:_\d+)*)$""")
/** Main-story pictures are numbered by chapter, then within it: `avg_0_2` and `avg_2_2` are two pictures. */
private val chapterCg = Regex("""^avg_(\d+(?:_\d+)+)$""")

/** What is left of a story background's name, by its picture or by where its bundle is; null for anything else. */
fun storyBackground(stem: String, path: String = ""): String? = when {
    stem.startsWith("bg_") -> stem.removePrefix("bg_")
    path.startsWith("avg/bg/") || path.startsWith("avg/backgrounds/") -> stem
    else -> null
}
private val rogueAlbum = Regex("""asp_rl\d+_(\d+)_\d+""")
private val activity = Regex("""(?:^|[/_])(act\d+(?:side|mini|d\d+)|rogue_\d+)(?=[/_.]|$)""")

/** Use game labels only where the file identifies the resource. Keep unlabelled stems intact. */
@Composable
fun resourceName(logical: String, delta: List<Long>? = null): String {
    val amr = LocalAmr.current
    val catalog = amr.resources
    // The game marks some bundles `[uc]` in their file names. The mark says nothing to a reader:
    // it is dropped from what is shown, and from what the game's names are looked up by.
    val original = resourceStem(logical).removePrefix("[uc]")
    val stem = original.lowercase()
    val path = logical.lowercase()
    val type = ContentTypes.classify(path)
    catalog.gameName(path)?.let { title ->
        return if (path.endsWith("/lightingdata.ab")) title + " · " + stringResource(R.string.resource_kind_lighting) else title
    }
    catalog.packNumber(path)?.let { return stringResource(R.string.resource_numbered_pack, it) }
    if (type == ContentTypes.STORY) {
        val op = catalog.portraitOwner(stem)?.let { amr.operator(it) }
        val name = op?.let { operatorName(it) } ?: StoryPortraits.npcNames[StoryPortraits.identity(stem)] ?: return original
        val variant = stem.substringAfterLast('_').toIntOrNull()
        val suffix = when {
            "_summer" in stem -> stringResource(R.string.resource_summer)
            stem.startsWith("avgnew_") -> stringResource(R.string.resource_new_portrait)
            else -> null
        }
        return listOfNotNull(name, suffix, variant?.toString()).joinToString(" · ")
    }
    if (type == ContentTypes.CG) {
        storyBackground(stem, path)?.let { return stringResource(R.string.resource_scene, it) }
        val ids = catalog.pictureStories(stem, delta)
        if (ids.isEmpty()) return original
        val title = ids.singleOrNull()?.let { catalog.titles[it] }
        val number = (cgNumber.matchEntire(stem) ?: chapterCg.matchEntire(stem))?.groupValues?.get(1)
        val album = rogueAlbum.matchEntire(stem)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            number != null -> stringResource(R.string.resource_cg, number.replace("_", "-"))
            album != null -> stringResource(R.string.resource_album) + " " + (album + 1)
            stem in catalog.albums -> stringResource(R.string.resource_album) + " · " +
                (title ?: stringResource(R.string.story_shared_count, ids.size))
            else -> original
        }
    }
    if (type == ContentTypes.CHIBI || type == ContentTypes.AVATAR || type == ContentTypes.VOICE) {
        val operator = LogicalPath.characterIds(stem).singleOrNull()?.let { amr.operator(it) }
        if (operator != null) return operatorName(operator)
    }
    val event = activity.find(path)?.groupValues?.get(1)?.let { catalog.titles[it] }
    return when (type) {
        ContentTypes.HOME -> when {
            stem == "common" && "/hometheme/" in path -> stringResource(R.string.resource_theme_common)
            stem == "common" -> stringResource(R.string.resource_background_common)
            "/hometheme/" in path -> catalog.themeName(stem)
            else -> catalog.backgroundName(stem)
        }
        ContentTypes.NAMECARD -> catalog.cardName(stem)
        ContentTypes.ENEMY -> catalog.enemyName(stem)
        ContentTypes.MUSIC -> {
            val bank = stem.removeSuffix("_intro").removeSuffix("_loop")
            val track = catalog.musicName(bank)
            val scene = when (bank) {
                "m_sys_title" -> stringResource(R.string.resource_login)
                "m_sys_void" -> stringResource(R.string.resource_home)
                "m_sys_science" -> stringResource(R.string.resource_base)
                else -> event
            }
            val part = when {
                stem.endsWith("_intro") -> stringResource(R.string.resource_intro)
                stem.endsWith("_loop") -> stringResource(R.string.resource_loop)
                else -> null
            }
            if (scene == null && track == null) null else listOfNotNull(scene, track ?: original.takeIf { event != null }, part).joinToString(" · ")
        }
        ContentTypes.UI, ContentTypes.OTHER -> event?.let { if (it == catalog.titles[stem]) it else "$it · $original" }
        else -> null
    }?.takeIf { it.isNotBlank() } ?: original
}
