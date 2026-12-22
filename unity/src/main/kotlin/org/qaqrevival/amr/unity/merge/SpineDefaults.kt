package org.qaqrevival.amr.unity.merge

/** Cross-version Arknights bundles often add optional Spine fields. Ignore
 * absent defaults only. A present field changed by the author always wins. */
internal object SpineDefaults {
    private val point = Regex("""specialPoint(?:1[6-9]|2[0-3])""")
    private fun absent(field: String, value: Any?): Boolean = when (field) {
        "useAppliedLocalScale", "_isShadowFollowSlotAlpha", "_resetSkinToInitial" ->
            value == false || (value as? Number)?.toDouble() == 0.0
        "_baseMultiAlpha" -> (value as? Number)?.toDouble() == .5
        "_followSlotName", "illegalSourceAnimName", "illegalTargetAnimName" -> value == ""
        else -> (field == "_shadowTransform" || point.matches(field)) && value is Map<*, *> && value.size == 2 &&
            (value["m_FileID"] as? Number)?.toLong() == 0L && (value["m_PathID"] as? Number)?.toLong() == 0L
    }

    fun same(a: Any?, b: Any?): Boolean = when {
        a is Map<*, *> && b is Map<*, *> -> (a.keys + b.keys).all { key ->
            key is String && when {
                !a.containsKey(key) -> absent(key, b[key])
                !b.containsKey(key) -> absent(key, a[key])
                else -> same(a[key], b[key])
            }
        }
        a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        a is ByteArray && b is ByteArray -> a.contentEquals(b)
        else -> a == b
    }
}