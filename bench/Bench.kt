import io.herbert.leaf.core.Html
import io.herbert.leaf.core.Markdown
import io.herbert.leaf.format.Docx
import io.herbert.leaf.format.Ooxml
import io.herbert.leaf.format.Pptx
import io.herbert.leaf.format.Xmls
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Manual desktop-JVM benchmarks for the pure parsers. These timings compare changes on
 * the same machine; they are not device measurements and not a CI gate.
 *
 *   ./bench.sh
 */

private var failures = 0
private var sink: Any? = null

private fun check(name: String, ok: Boolean) {
    if (ok) {
        println("  ok    $name")
    } else {
        println("  FAIL  $name")
        failures++
    }
}

private fun time(label: String, reps: Int, body: () -> Any?) {
    repeat(3) { sink = body() }
    var best = Long.MAX_VALUE
    repeat(reps) {
        val t0 = System.nanoTime()
        sink = body()
        val dt = System.nanoTime() - t0
        if (dt < best) best = dt
    }
    println(String.format(Locale.US, "%-32s %8.1f ms", label, best / 1_000_000.0))
}

// ---- reference copies of the old implementations -----------------------------

private fun oldEsc(s: String): String = s
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun oldSplitTopLevel(content: String, maxChars: Int): List<String> {
    val ends = ArrayList<Int>()
    val stack = ArrayList<String>()
    var i = 0
    while (i < content.length) {
        if (content[i] != '<') { i++; continue }
        if (content.startsWith("<!--", i)) {
            val end = content.indexOf("-->", i + 4)
            if (end < 0) break
            i = end + 3
            continue
        }
        val close = content.indexOf('>', i)
        if (close < 0) break
        val tag = content.substring(i, close + 1)
        i = close + 1
        if (tag.endsWith("/>")) continue
        val raw = tag.substring(1, tag.length - 1)
        val isClose = raw.startsWith("/")
        val name = raw.trimStart('/').substringAfterLast(':').substringBefore(' ').trim().lowercase()
        if (name.isEmpty()) continue
        if (!isClose) {
            if (oldIsBlock(name) && name !in oldVoid) stack.add(name)
        } else {
            var idx = stack.lastIndex
            while (idx >= 0 && stack[idx] != name) idx--
            if (idx >= 0) stack.removeAt(idx)
            if (stack.isEmpty()) ends.add(close + 1)
        }
    }
    val chunks = ArrayList<String>()
    var start = 0
    fun addBlock(end: Int) {
        val block = content.substring(start, end)
        start = end
        val last = chunks.lastOrNull()
        if (last != null && last.length + block.length <= maxChars) {
            chunks[chunks.size - 1] = last + block
        } else {
            chunks.add(block)
        }
    }
    for (end in ends) addBlock(end)
    if (start < content.length) addBlock(content.length)
    return if (chunks.isEmpty()) listOf(content) else chunks
}

private fun oldIsBlock(name: String): Boolean = when (name) {
    "p", "div", "ul", "ol", "li", "table", "tr", "blockquote", "pre", "hr" -> true
    else -> name.length in 2..3 && name[0] == 'h'
}

private val oldVoid = setOf(
    "hr", "br", "img", "meta", "link", "input", "wbr",
    "source", "area", "base", "col", "embed", "param", "track",
)

private fun oldAttr(xp: XmlPullParser, name: String): String? {
    for (i in 0 until xp.attributeCount) {
        if (xp.getAttributeName(i).substringAfter(':').equals(name, ignoreCase = true)) {
            return xp.getAttributeValue(i)
        }
    }
    return null
}

// ---- synthetic inputs --------------------------------------------------------

private fun startTag(xml: String): XmlPullParser {
    val xp = Xmls.parser(xml.byteInputStream())
    var ev = xp.eventType
    while (ev != XmlPullParser.END_DOCUMENT && ev != XmlPullParser.START_TAG) ev = xp.next()
    return xp
}

private fun zipTo(file: File, entries: List<Pair<String, String>>) {
    ZipOutputStream(file.outputStream()).use { out ->
        for ((name, data) in entries) {
            out.putNextEntry(ZipEntry(name))
            out.write(data.toByteArray())
            out.closeEntry()
        }
    }
}

private fun buildDeck(dir: File, count: Int): File {
    val file = File(dir, "deck.pptx")
    val entries = ArrayList<Pair<String, String>>()
    entries.add(
        "ppt/presentation.xml" to
            """<p:presentation xmlns:p="p"><p:sldSz cx="12192000" cy="6858000"/></p:presentation>"""
    )
    entries.add(
        "ppt/slideLayouts/slideLayout1.xml" to
            """<p:sldLayout xmlns:p="p" xmlns:a="a"><p:cSld><p:spTree>
               <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr>
                   <p:ph type="title"/></p:nvPr></p:nvSpPr>
                 <p:spPr><a:xfrm><a:off x="457200" y="274320"/><a:ext cx="8229600" cy="1143000"/></a:xfrm></p:spPr>
               </p:sp>
               </p:spTree></p:cSld></p:sldLayout>"""
    )
    entries.add(
        "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to
            """<Relationships><Relationship Id="rId1"
               Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster"
               Target="../slideMasters/slideMaster1.xml"/></Relationships>"""
    )
    entries.add(
        "ppt/slideMasters/slideMaster1.xml" to
            """<p:sldMaster xmlns:p="p"><p:cSld><p:spTree/></p:cSld></p:sldMaster>"""
    )
    for (i in 1..count) {
        entries.add(
            "ppt/slides/slide$i.xml" to
                """<p:sld xmlns:p="p" xmlns:a="a"><p:cSld><p:spTree>
                   <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr>
                       <p:ph type="title"/></p:nvPr></p:nvSpPr>
                     <p:spPr/>
                     <p:txBody><a:bodyPr/><a:p><a:r><a:rPr sz="3200"/><a:t>Slide $i</a:t></a:r></a:p></p:txBody>
                   </p:sp>
                   <p:sp><p:nvSpPr><p:cNvPr id="3" name="Box"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                     <p:spPr><a:xfrm><a:off x="914400" y="1828800"/><a:ext cx="5486400" cy="914400"/></a:xfrm></p:spPr>
                     <p:txBody><a:bodyPr/><a:p><a:r><a:t>Body text for slide $i</a:t></a:r></a:p></p:txBody>
                   </p:sp>
                   </p:spTree></p:cSld></p:sld>"""
        )
        entries.add(
            "ppt/slides/_rels/slide$i.xml.rels" to
                """<Relationships><Relationship Id="rId1"
                   Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout"
                   Target="../slideLayouts/slideLayout1.xml"/></Relationships>"""
        )
    }
    zipTo(file, entries)
    return file
}

private fun buildWorkbook(dir: File, sheets: Int, rows: Int): File {
    val file = File(dir, "sheet.xlsx")
    val entries = ArrayList<Pair<String, String>>()
    val workbook = StringBuilder("""<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""")
    val rels = StringBuilder("""<Relationships>""")
    for (s in 1..sheets) {
        workbook.append("""<sheet name="Sheet $s" sheetId="$s" r:id="rId$s"/>""")
        rels.append("""<Relationship Id="rId$s"
            Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet"
            Target="worksheets/sheet$s.xml"/>""")
    }
    workbook.append("</sheets></workbook>")
    rels.append("</Relationships>")
    entries.add("xl/workbook.xml" to workbook.toString())
    entries.add("xl/_rels/workbook.xml.rels" to rels.toString())
    entries.add(
        "xl/styles.xml" to
            """<styleSheet><fonts><font><sz val="11"/></font><font><b/><sz val="11"/></font></fonts>
               <fills/><borders/><cellStyleXfs count="1"><xf numFmtId="0" fontId="0"/></cellStyleXfs>
               <cellXfs count="4"><xf numFmtId="0" fontId="0"/><xf numFmtId="0" fontId="1"/>
                 <xf numFmtId="14" fontId="0"/><xf numFmtId="2" fontId="1"/></cellXfs>
               </styleSheet>"""
    )
    entries.add(
        "xl/sharedStrings.xml" to
            """<sst><si><t>Ada</t></si><si><t>Grace</t></si><si><t>Linus</t></si><si><t>Margaret</t></si></sst>"""
    )
    for (s in 1..sheets) {
        val sheet = StringBuilder(rows * 512)
        sheet.append("""<worksheet><cols><col min="1" max="3" width="16"/></cols><sheetData>""")
        for (r in 1..rows) {
            val date = 45000 + (r % 1000)
            sheet.append("""<row r="$r">""")
            sheet.append("""<c r="A$r" s="2"><v>$date</v></c>""")
            sheet.append("""<c r="B$r" t="s"><v>${r % 4}</v></c>""")
            sheet.append("""<c r="C$r" t="inlineStr"><is><t>Inline $r</t></is></c>""")
            sheet.append("""<c r="D$r"><f>${r}+1</f><v>${r + 1}</v></c>""")
            sheet.append("""<c r="E$r"/>""")
            sheet.append("""<c r="F$r" s="1"><v>${r * 7}</v></c>""")
            sheet.append("""<c r="G$r" s="3"><v>3.14159</v></c>""")
            for (k in 0 until 4) {
                val col = ('H' + k)
                sheet.append("""<c r="$col$r"><v>${r + k * 11}</v></c>""")
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData></worksheet>")
        entries.add("xl/worksheets/sheet$s.xml" to sheet.toString())
    }
    zipTo(file, entries)
    return file
}

fun main() {
    val tmp = File(System.getProperty("java.io.tmpdir"), "leaf-bench-" + System.nanoTime())
    tmp.mkdirs()
    try {
        // ---- Markdown ---------------------------------------------------------
        val block = "# Heading\n\n" +
            "Some **bold** and *italic* and `code` text with " +
            "[a link](https://example.com/a?x=1&y=2) and <tag> & \"quotes\".\n\n" +
            "- first\n- second\n\n"
        val markdownSrc = block.repeat(4000)

        // ---- Html.esc ---------------------------------------------------------
        val plain = buildString(8_600_000) {
            val unit = "The quick brown fox jumps over the lazy dog. "
            while (length < 8_600_000) append(unit)
            setLength(8_600_000)
        }
        val light = buildString(3_200_000) {
            for (i in 0 until 3_200_000) append(if (i % 64 == 63) '&' else 'a')
        }
        val specials = charArrayOf('&', '<', '>', '"')
        val heavy = buildString(620_000) {
            for (i in 0 until 620_000) append(specials[i % specials.size])
        }

        // ---- Docx.splitTopLevel ----------------------------------------------
        val splitContent = buildString(4_000_100) {
            var n = 0
            while (length < 4_000_000) {
                append("<p>Paragraph ").append(n++).append(" with filler text</p>")
            }
        }
        val splitChunks = Docx.splitTopLevel(splitContent, 200_000)
        val splitSample = buildString {
            repeat(3000) { append("<p>Paragraph $it with filler text</p>") }
        }
        val oldSplit = oldSplitTopLevel(splitSample, 5000)

        // ---- Xmls.attr --------------------------------------------------------
        val attrXml = """<r xmlns:w="w" xmlns:a="a" w:val="a" w:rsidR="b" w:paraId="c"
            w:textId="d" val="e" VAL="f" w:value="g" a:b:val="h" lang="en"
            noProof="1" dirty="0" w:author="Leaf"/>"""
        val attrParser = startTag(attrXml)
        val attrNames = arrayOf(
            "val", "rsidR", "paraId", "textId", "value", "lang", "noProof", "dirty",
            "author", "missing",
        )

        // ---- Pptx -------------------------------------------------------------
        val deck = buildDeck(tmp, 100)
        val deckMedia = File(tmp, "deck-media")

        // ---- Ooxml ------------------------------------------------------------
        val workbook = buildWorkbook(tmp, 3, 3000)

        println("equality")
        check("Html.esc matches old (plain)", Html.esc(plain) == oldEsc(plain))
        check("Html.esc matches old (light)", Html.esc(light) == oldEsc(light))
        check("Html.esc matches old (heavy)", Html.esc(heavy) == oldEsc(heavy))
        check("splitTopLevel matches old", Docx.splitTopLevel(splitSample, 5000) == oldSplit)
        check("splitTopLevel lossless", splitChunks.joinToString("") == splitContent)
        var attrSame = true
        for (name in attrNames) {
            if (oldAttr(attrParser, name) != Xmls.attr(attrParser, name)) attrSame = false
        }
        check("Xmls.attr matches old", attrSame)
        val deckChapters = ZipFile(deck).use { z -> Pptx.load(z, deckMedia) }
        check(
            "pptx deck loaded",
            deckChapters.isNotEmpty() &&
                deckChapters.joinToString("") { it.body }.contains("Slide 100"),
        )
        val bookChapters = ZipFile(workbook).use { z -> Ooxml.xlsx(z) }
        check("xlsx cells loaded", bookChapters.size == 3 && bookChapters[0].body.contains("15/03/2023"))

        println()
        println("timings (best of reps, desktop JVM)")
        time("Markdown.toHtml 4000 blocks", 3) { Markdown.toHtml(markdownSrc) }
        time("Html.esc 8.6MB plain", 5) { Html.esc(plain) }
        time("Html.esc 3.2MB light", 5) { Html.esc(light) }
        time("Html.esc 620KB heavy", 5) { Html.esc(heavy) }
        time("Docx.splitTopLevel 4MB", 3) { Docx.splitTopLevel(splitContent, 200_000) }
        time("Xmls.attr 2M lookups", 5) {
            var hits = 0
            repeat(200_000) {
                for (name in attrNames) if (Xmls.attr(attrParser, name) != null) hits++
            }
            hits
        }
        time("Pptx.load 100 slides", 3) {
            ZipFile(deck).use { z -> Pptx.load(z, deckMedia) }
        }
        time("Ooxml.xlsx 100k cells", 3) {
            ZipFile(workbook).use { z -> Ooxml.xlsx(z) }
        }
    } finally {
        tmp.deleteRecursively()
    }

    if (failures > 0) {
        println("\n$failures benchmark check(s) failed")
        kotlin.system.exitProcess(1)
    }
}
