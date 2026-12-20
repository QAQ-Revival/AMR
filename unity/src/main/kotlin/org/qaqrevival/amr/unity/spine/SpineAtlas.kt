package org.qaqrevival.amr.unity.spine

/** One texture of an atlas. */
class AtlasPage(val name: String, val width: Int, val height: Int, val pma: Boolean)

/**
 * One packed picture. [width] and [height] are the size before the packer turned it, as the
 * atlas file states them; [degrees] is how far the packer turned it: 0, 90, 180 or 270.
 */
class AtlasRegion(
    val name: String,
    val page: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val originalWidth: Int,
    val originalHeight: Int,
    val offsetX: Int,
    val offsetY: Int,
    val degrees: Int,
    val index: Int,
    val pageWidth: Int,
    val pageHeight: Int,
) {
    /** Turned a quarter either way, so it lies on its side in the texture. */
    val sideways: Boolean get() = degrees == 90 || degrees == 270
    val u: Float = x.toFloat() / pageWidth
    val v: Float = y.toFloat() / pageHeight
    val u2: Float = (x + if (sideways) height else width).toFloat() / pageWidth
    val v2: Float = (y + if (sideways) width else height).toFloat() / pageHeight
}

/** A libGDX / Spine texture atlas (`.atlas`), in the 3.x layout and the 4.x one. */
class SpineAtlas(val pages: List<AtlasPage>, val regions: List<AtlasRegion>) {
    private val byName: Map<String, AtlasRegion> = buildMap { regions.forEach { putIfAbsent(it.name, it) } }

    fun find(name: String): AtlasRegion? = byName[name] ?: byName[name.trim()]

    companion object {
        fun parse(text: String): SpineAtlas {
            val pages = ArrayList<AtlasPage>()
            val regions = ArrayList<AtlasRegion>()
            val lines = text.replace("\r", "").split('\n')
            var i = 0

            fun entry(line: String): Pair<String, List<String>>? {
                val colon = line.indexOf(':')
                if (colon < 0) return null
                return line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).split(',').map { it.trim() }
            }

            var page: AtlasPage? = null
            while (i < lines.size) {
                val line = lines[i]
                if (line.isBlank()) {
                    page = null
                    i++
                    continue
                }
                if (page == null) {
                    val name = line.trim()
                    i++
                    var width = 0
                    var height = 0
                    var pma = false
                    while (i < lines.size) {
                        val (key, values) = entry(lines[i]) ?: break
                        when (key) {
                            "size" -> {
                                width = values.getOrNull(0)?.toIntOrNull() ?: 0
                                height = values.getOrNull(1)?.toIntOrNull() ?: 0
                            }
                            "pma" -> pma = values.firstOrNull() == "true"
                        }
                        i++
                    }
                    page = AtlasPage(name, width, height, pma)
                    pages += page
                    continue
                }
                val name = line.trim()
                i++
                var x = 0
                var y = 0
                var w = 0
                var h = 0
                var ow = -1
                var oh = -1
                var ox = 0
                var oy = 0
                var degrees = 0
                var index = -1
                while (i < lines.size) {
                    val raw = lines[i]
                    if (raw.isBlank()) break
                    val (key, values) = entry(raw) ?: break
                    fun int(n: Int) = values.getOrNull(n)?.toIntOrNull() ?: 0
                    when (key) {
                        "xy" -> { x = int(0); y = int(1) }
                        "size" -> { w = int(0); h = int(1) }
                        "bounds" -> { x = int(0); y = int(1); w = int(2); h = int(3) }
                        "orig" -> { ow = int(0); oh = int(1) }
                        "offset" -> { ox = int(0); oy = int(1) }
                        "offsets" -> { ox = int(0); oy = int(1); ow = int(2); oh = int(3) }
                        "rotate" -> degrees = when (val v = values.firstOrNull()) {
                            "true" -> 90
                            "false", null -> 0
                            else -> ((v.toIntOrNull() ?: 0) % 360 + 360) % 360
                        }
                        "index" -> index = int(0)
                    }
                    i++
                }
                if (ow < 0) { ow = w; oh = h }
                val pageIndex = pages.lastIndex
                regions += AtlasRegion(name, pageIndex, x, y, w, h, ow, oh, ox, oy, degrees, index, page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
            }
            return SpineAtlas(pages, regions)
        }
    }
}
