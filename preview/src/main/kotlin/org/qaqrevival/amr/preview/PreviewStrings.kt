package org.qaqrevival.amr.preview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.qaqrevival.amr.RNames
import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The app's `strings.xml` files, read from the classpath and looked up by the generated ids. */
object PreviewStrings {
    private class Table(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    /** `en`, `zh` or `zh-Hant`; changing it recomposes everything that reads a string. */
    var language by mutableStateOf("zh")

    private val tables = HashMap<String, Table>()

    private fun folder(language: String) = when (language) {
        "zh" -> "values-zh"
        "zh-Hant" -> "values-b+zh+Hant"
        else -> "values"
    }

    private fun table(language: String): Table = synchronized(tables) {
        tables.getOrPut(language) { load(folder(language)) }
    }

    private fun load(folder: String): Table {
        val stream = PreviewStrings::class.java.getResourceAsStream("/$folder/strings.xml") ?: return Table(emptyMap(), emptyMap())
        val root = stream.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement }
        val strings = HashMap<String, String>()
        val plurals = HashMap<String, Map<String, String>>()
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            when (element.tagName) {
                "string" -> strings[element.getAttribute("name")] = unescape(element.textContent)
                "plurals" -> {
                    val items = HashMap<String, String>()
                    val children = element.getElementsByTagName("item")
                    for (j in 0 until children.length) {
                        val item = children.item(j) as Element
                        items[item.getAttribute("quantity")] = unescape(item.textContent)
                    }
                    plurals[element.getAttribute("name")] = items
                }
            }
        }
        return Table(strings, plurals)
    }

    /** Android's resource escapes: backslash sequences and optional surrounding quotes. */
    private fun unescape(raw: String): String {
        val text = raw.trim().removeSurrounding("\"")
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                out.append(if (text[i + 1] == 'n') '\n' else text[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun locale(): Locale = if (language == "en") Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE

    private fun format(template: String, args: Array<out Any>): String =
        if (args.isEmpty()) template else runCatching { String.format(locale(), template, *args) }.getOrDefault(template)

    fun string(id: Int, vararg args: Any): String {
        val name = RNames.strings.getOrNull(id - 1) ?: return "?$id"
        val template = table(language).strings[name] ?: table("en").strings[name] ?: name
        return format(template, args)
    }

    fun plural(id: Int, count: Int, vararg args: Any): String {
        val name = RNames.plurals.getOrNull(id - 100_000) ?: return "?$id"
        val items = table(language).plurals[name] ?: table("en").plurals[name] ?: return name
        val quantity = if (language == "en" && count == 1) "one" else "other"
        return format(items[quantity] ?: items["other"] ?: name, args)
    }
}
