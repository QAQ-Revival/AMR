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

    @Test fun shadowMaskCanPromptButNotSkipOrHideAnEdit() {
        val first=page(1024,0xff555577.toInt())
        val other=page(1024,0xff565678.toInt())
        for (y in 0 until 1024) for (x in 0 until 10) other.data[y*1024+x]=0xaa565678.toInt()
        assertEquals(ImportMatch.SIMILAR, VisualMatch.compare(first,other))
        for (y in 500..507) for (x in 500..507) other.data[y*1024+x]=0xffaa5511.toInt()
        assertEquals(ImportMatch.DISTINCT, VisualMatch.compare(first,other))
    }

    @Test fun distinguishHiddenColourAndLocalAlpha() {
        val first=page(64,0x00aaaaaa)
        val second=page(64,0x00111111)
        assertEquals(ImportMatch.SIMILAR,VisualMatch.compare(first,second))
        second.data[100]=0xff111111.toInt()
        assertEquals(ImportMatch.DISTINCT,VisualMatch.compare(first,second))
    }
}
