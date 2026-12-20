package io.herbert.leaf.format

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** One rendered section: a book chapter, a spreadsheet sheet, a slide. */
data class Chapter(val title: String, val body: String)

/** XML/ZIP helpers shared by the format parsers. */
object Xmls {

    fun parser(input: InputStream): XmlPullParser = Xml.newPullParser().apply { setInput(input, null) }

    /** Local element name, with any namespace prefix stripped. */
    fun local(xp: XmlPullParser): String = xp.name.substringAfter(':')

    /** Attribute lookup by local name, ignoring namespaces (w:val, opf:val, ...). */
    fun attr(xp: XmlPullParser, name: String): String? {
        val n = name.length
        for (i in 0 until xp.attributeCount) {
            val attrName = xp.getAttributeName(i)
            val colon = attrName.indexOf(':')
            val start = if (colon >= 0) colon + 1 else 0
            if (attrName.length - start == n &&
                attrName.regionMatches(start, name, 0, n, ignoreCase = true)
            ) {
                return xp.getAttributeValue(i)
            }
        }
        return null
    }

    fun isOn(xp: XmlPullParser): Boolean {
        val v = attr(xp, "val") ?: return true
        return !(v == "0" || v.equals("false", true) || v.equals("off", true))
    }

    /**
     * Text inside the current element, bounded. `nextText()` returns an arbitrarily large
     * string from a huge `<w:t>` or `<v>`; a damaged package should not be able to make
     * the reader allocate it all at once.
     */
    fun text(xp: XmlPullParser, max: Int = 1 shl 20): String {
        val sb = StringBuilder()
        var depth = 0
        while (true) {
            when (xp.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> {
                    if (depth == 0) break
                    depth--
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                    val raw = xp.text ?: continue
                    val room = max - sb.length
                    if (room > 0) sb.append(raw, 0, minOf(raw.length, room))
                }
                XmlPullParser.END_DOCUMENT -> throw IllegalStateException("truncated XML")
            }
        }
        return sb.toString()
    }

    /**
     * Shown at the end of a document a parser could only read part of. Without it a
     * damaged file silently looks like a short one.
     */
    const val PARTIAL =
        "<p class=\"note\">Leaf could not read all of this file; it may be damaged.</p>"
}
