package org.qaqrevival.amr.unity

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.unity.merge.*

class ImportMatchTest {
    private fun page(n: Int, value: Int) = Surface(n,n,IntArray(n*n){value},false)

    @Test fun distinguishSourcePixelsAndResizing() {
        val base=page(128,0xff234567.toInt())
        val same=page(128,0xff234567.toInt())
        assertEquals(ImportMatch.EXACT,VisualMatch.compare(base,same))
        same.data[3]++
        assertEquals(ImportMatch.SIMILAR,VisualMatch.compare(base,same))
        assertEquals(ImportMatch.SIMILAR,VisualMatch.compare(base,page(144,0xff234567.toInt())))
        for (i in 61..70) for (j in 64..73) same.data[i*128+j]=0xff103060.toInt()
        assertEquals(ImportMatch.DISTINCT,VisualMatch.compare(base,same))
    }

    @Test fun distinguishHiddenColourAndLocalAlpha() {
        val first=page(64,0x00aaaaaa)
        val second=page(64,0x00111111)
        assertEquals(ImportMatch.SIMILAR,VisualMatch.compare(first,second))
        second.data[100]=0xff111111.toInt()
        assertEquals(ImportMatch.DISTINCT,VisualMatch.compare(first,second))
    }
}
