package org.qaqrevival.amr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModImporter
import org.qaqrevival.amr.library.ModInfo

class PreviewRefreshTest {
    private val old = ModInfo("old", "Old skin", tags = listOf(ContentTypes.SKIN),
        file = ModFile("skinpack/char_1014_nearl2.ab", kind = FileKind.BUNDLE, size = 4_634_153),
        previews = listOf("render0.webp"))

    @Test
    fun migratesOldGeneratedArtworkWithoutTouchingSuppliedPictures() {
        for (type in listOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.STORY)) {
            assertTrue(ModImporter.needsPreviewRedraw(old.copy(tags = listOf(type))))
            assertTrue(ModImporter.needsPreviewRedraw(old.copy(tags = listOf(type), previewVersion = 3)))
        }
        assertFalse(ModImporter.needsPreviewRedraw(old.copy(previews = listOf("image0.webp"))))
        assertFalse(ModImporter.needsPreviewRedraw(old.copy(previews = listOf("image0.webp", "render0.webp"))))
        assertFalse(ModImporter.needsPreviewRedraw(old.copy(previewVersion = ModImporter.PREVIEW_VERSION)))
        // A cut version is drawn from its part when it is shown.
        assertFalse(ModImporter.needsPreviewRedraw(old.copy(cut = true, previews = emptyList())))
    }

    @Test
    fun missingAudioImagesDoNotKeepTriggeringRedraw() {
        for (type in listOf(ContentTypes.VOICE, ContentTypes.MUSIC, ContentTypes.SOUND)) {
            assertFalse(ModImporter.needsPreviewRedraw(old.copy(tags = listOf(type), previews = emptyList())))
        }
        assertTrue(ModImporter.needsPreviewRedraw(old.copy(previews = emptyList())))
    }

    @Test
    fun retainsEarlierModelMigrationWithoutRepeatingCompletedWork() {
        for (type in listOf(ContentTypes.DYNAMIC, ContentTypes.CHIBI, ContentTypes.ENEMY)) {
            assertTrue(ModImporter.needsPreviewRedraw(old.copy(tags = listOf(type), previewVersion = 2)))
            assertFalse(ModImporter.needsPreviewRedraw(old.copy(tags = listOf(type), previewVersion = 3)))
        }
        assertFalse(ModImporter.needsPreviewRedraw(old.copy(file = old.file.copy(size = 100L * 1024 * 1024))))
    }
}
