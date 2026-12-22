package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.engine.AppliedBundle
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.AppliedStore
import org.qaqrevival.amr.engine.ApplyEngine
import org.qaqrevival.amr.engine.BackupStore
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.library.ModLibrary
import java.io.File
import kotlin.io.path.createTempDirectory

/** A version that is known by another name must stay the one in the record of what is in the game. */
class LayerRenameTest {
    @Test
    fun layersAreRenamedInPlaceAndOtherRecordsLeftAlone() {
        val tmp = createTempDirectory("amr-layers").toFile()
        try {
            val store = AppliedStore(File(tmp, "state"))
            val engine = ApplyEngine(
                ModLibrary(File(tmp, "library"), File(tmp, "state/parts.json")),
                BackupStore(File(tmp, "backups")),
                store,
                OperationLog(File(tmp, "log.txt")),
            ) { id, _ -> "text$id" }
            fun bundle(vararg layers: String) =
                AppliedBundle("a.ab", "a.ab", "o", 1, outputMd5 = "x", outputSize = 2, layers = layers.toList(), versionId = "v", appliedAt = 0)
            store.save(GameServer.OFFICIAL, AppliedState(bundles = mapOf("a.ab" to bundle("other:s0", "old:s1"), "b.ab" to bundle("old:s2"))))

            engine.rewriteLayers { logical, layers -> if (logical == "b.ab") layers.map { it.replace("old", "new") } else null }

            val after = store.load(GameServer.OFFICIAL).bundles
            assertEquals(listOf("other:s0", "old:s1"), after.getValue("a.ab").layers)
            assertEquals(listOf("new:s2"), after.getValue("b.ab").layers)
            assertTrue(store.load(GameServer.BILIBILI).bundles.isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }
}
