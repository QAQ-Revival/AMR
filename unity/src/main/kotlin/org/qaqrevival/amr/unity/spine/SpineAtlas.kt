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

    /** Thousands of property lines can belong to one page. Consume each
     * comma-separated field once instead of building two lists per line. */
    private class Fields {
        private var line = ""
        private var start = 0

        fun key(raw: String): String? {
            val colon = raw.indexOf(':')
            if (colon < 0) return null
            line = raw
            start = colon + 1
            return raw.substring(0, colon).trim().lowercase()
        }

        fun next(): String {
            while (start < line.length && line[start].isWhitespace()) start++
            val end = line.indexOf(',', start).let { if (it < 0) line.length else it }
            var stop = end
            while (stop > start && line[stop - 1].isWhitespace()) stop--
            val value = line.substring(start, stop)
            start = minOf(end + 1, line.length)
            return value
        }

        fun int() = next().toIntOrNull() ?: 0
    }

    companion object {
        fun parse(text: String): SpineAtlas {
            val pages = ArrayList<AtlasPage>()
            val regions = ArrayList<AtlasRegion>()
            val lines = text.replace("\r", "").split('\n')
            var i = 0

            val fields = Fields()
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
                        when (fields.key(lines[i]) ?: break) {
                            "size" -> {
                                width = fields.int()
                                height = fields.int()
                            }
                            "pma" -> pma = fields.next() == "true"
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
                    when (fields.key(raw) ?: break) {
                        "xy" -> { x = fields.int(); y = fields.int() }
                        "size" -> { w = fields.int(); h = fields.int() }
                        "bounds" -> { x = fields.int(); y = fields.int(); w = fields.int(); h = fields.int() }
                        "orig" -> { ow = fields.int(); oh = fields.int() }
                        "offset" -> { ox = fields.int(); oy = fields.int() }
                        "offsets" -> { ox = fields.int(); oy = fields.int(); ow = fields.int(); oh = fields.int() }
                        "rotate" -> degrees = when (val v = fields.next()) {
                            "true" -> 90
                            "false" -> 0
                            else -> ((v.toIntOrNull() ?: 0) % 360 + 360) % 360
                        }
                        "index" -> index = fields.int()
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
