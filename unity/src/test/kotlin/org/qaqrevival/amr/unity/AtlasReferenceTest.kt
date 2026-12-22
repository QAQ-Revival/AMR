package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.unity.merge.*
import org.qaqrevival.amr.unity.spine.SpineAtlas

class AtlasReferenceTest {
    @Test fun unrotateMatchingTilesAndKeepLocalPaint() {
        fun layout(w: Int, x: Int, side: Int, angle: Int) = SpineAtlas.parse(
            "page.png\nsize: $w, $w\npart\nrotate: $angle\nxy: $x, 0\nsize: $side, $side\norig: $side, $side\noffset: 0, 0\n")
        val atlas = layout(32, 0, 16, 0)
        val dense = layout(64, 16, 32, 90)
        val grey = 0xff888888.toInt()
        val red = 0xffff0000.toInt()
        val src = Surface(32,32,IntArray(1024) { grey },false)
        src.data[10*32+10] = red
        val out = Surface(64,64,IntArray(4096) { grey },false)
        out.data[20*64+20] = red
        val original = Surface(64,64,IntArray(4096) { if (it%64%2 == 0) 0xff686868.toInt() else 0xffa8a8a8.toInt() },false)
        AtlasReference.transfer(src,out,atlas,original,dense)
        assertEquals(0xff686868.toInt(),out.data[2*64+3])
        assertEquals(0xffa8a8a8.toInt(),out.data[3*64+3])
        assertEquals(red,out.data[20*64+20])
        assertEquals(grey,out.data[42])
        original.data.fill(red)
        out.data.fill(grey)
        AtlasReference.transfer(src,out,atlas,original,dense)
        assertTrue(out.data.all { it == grey })
    }
}
