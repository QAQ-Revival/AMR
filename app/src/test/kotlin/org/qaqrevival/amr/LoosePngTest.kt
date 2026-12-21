package org.qaqrevival.amr

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.library.LoosePng
import org.qaqrevival.amr.library.PngStock
import org.qaqrevival.amr.unity.merge.LooseArtwork

class LoosePngTest {
    @Test
    fun sidecarsKeepRoleStageAndCrop() {
        val key = "char_002_amiya_winter_1"
        val png = File("illust_char_002_amiya_winter#1.png")
        val explicit = File("char_002_amiya_winter@1[alpha].png")
        val legacy = File("char_002_amiya__texture_char_002_amiya_winter_1[alphe].png")
        for (file in listOf(png, explicit, legacy)) assertEquals(key, LoosePng.key(file))
        assertTrue(LoosePng.group(key, listOf(png, legacy)).inferred)
        assertFalse(LoosePng.group(key, listOf(png, legacy, explicit)).inferred)
        assertNotEquals(key, LoosePng.key(File("char_002_amiya_winter_1b_alpha.png")))
        assertThrows(IOException::class.java) { LoosePng.group(key, listOf(explicit)) }
        assertThrows(IOException::class.java) { LoosePng.group(key, listOf(png, File("$key.png"))) }
        assertNull(LoosePng.key(File("cover.png")))
        assertEquals("front_$key", LoosePng.key(File("front_$key.atlas.txt")))
        assertEquals("back_$key", LoosePng.key(File("back_$key.skel.bytes")))
        assertEquals("build_$key", LoosePng.key(File("build_$key.png")))
    }

    @Test
    fun onlyTheExactRgbaAndTargetMatchStock() {
        val rgba = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val pixels = LooseArtwork.Pixels(1, 2, intArrayOf(0x04010203, 0x08050607))
        val signature = "1x2:" + Hashes.hex(MessageDigest.getInstance("SHA-256").digest(rgba))
        val route = "chararts/demo.ab\u0000char_001_demo_2\u0000$signature"
        val stock = PngStock(MessageDigest.getInstance("SHA-256").digest(route.toByteArray()).copyOf(16))
        assertTrue(stock.matches("chararts/demo.ab", "char_001_demo_2", pixels))
        assertFalse(stock.matches("chararts/demo.ab", "char_001_demo_2b", pixels))
        pixels.argb[1]++
        assertFalse(stock.matches("chararts/demo.ab", "char_001_demo_2", pixels))
    }
}
