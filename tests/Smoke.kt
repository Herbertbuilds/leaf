import io.herbert.leaf.StartupTimeline
import io.herbert.leaf.core.Chunker
import io.herbert.leaf.core.Csv
import io.herbert.leaf.core.Finder
import io.herbert.leaf.core.Head
import io.herbert.leaf.core.Html
import io.herbert.leaf.core.Magic
import io.herbert.leaf.core.Markdown
import io.herbert.leaf.core.Rtf
import io.herbert.leaf.core.TextCodec
import io.herbert.leaf.reader.Paging

/**
 * Desktop smoke test for the pure parsers. No Android classes here on purpose, so this
 * runs on a plain JVM:
 *
 *   ./test.sh
 */

private var failures = 0

private fun check(name: String, ok: Boolean) {
    if (ok) {
        println("  ok    $name")
    } else {
        println("  FAIL  $name")
        failures++
    }
}

private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

fun main() {
    println("magic")
    check("pdf", Magic.head(("%PDF-1.7\n").toByteArray()) == Head.PDF)
    check("zip", Magic.head(bytes(0x50, 0x4B, 0x03, 0x04, 0, 0)) == Head.ZIP)
    check("png", Magic.head(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)) == Head.PNG)
    check("jpeg", Magic.head(bytes(0xFF, 0xD8, 0xFF, 0xE0)) == Head.JPEG)
    check("rtf", Magic.head(("{\\rtf1\\ansi test}").toByteArray()) == Head.RTF)
    check("html", Magic.head("<html><body>hi</body></html>".toByteArray()) == Head.HTML)
    check("text", Magic.head("hello world\nsecond line\n".toByteArray()) == Head.TEXT)
    check("binary", Magic.head(bytes(0, 0, 0, 0, 1, 2, 3, 0)) == Head.BINARY)
    check("mobi", Magic.head(ByteArray(80).also {
        "BOOKMOBI".toByteArray().copyInto(it, 60)
    }) == Head.MOBI)

    println("textcodec")
    val bom = bytes(0xEF, 0xBB, 0xBF) + "héllo".toByteArray()
    check("utf8 bom", TextCodec.decode(bom) == "héllo")
    check("latin1 fallback", TextCodec.decode(bytes(0xE9, 0x20, 0x78)) == "é x")
    check("ascii", TextCodec.decode("plain".toByteArray()) == "plain")

    println("chunker")
    val long = buildString { repeat(400) { append("line $it padding padding padding\n") } }
    val chunks = Chunker.split(long)
    check("lossless", chunks.joinToString("") == long)
    check("bounded", chunks.all { it.length <= Chunker.TARGET })
    check("multi", chunks.size > 1)

    println("markdown")
    val md = Markdown.toHtml("# Title\n\nSome **bold** and *it* text.\n\n- one\n- two\n\n```\ncode <x>\n```")
    check("heading", md.contains("<h1>Title</h1>"))
    check("strong", md.contains("<strong>bold</strong>"))
    check("em", md.contains("<em>it</em>"))
    check("list", md.contains("<ul><li>one</li><li>two</li></ul>"))
    check("code fence", md.contains("<pre><code>code &lt;x&gt;"))
    check(
        "link quotes cannot break the attribute",
        Markdown.toHtml("[a](x\"y)").contains("href=\"x&quot;y\"")
    )
    check("markdown code fixture", Markdown.toHtml("`x`") == "<p><code>x</code></p>")
    check(
        "markdown image fixture",
        Markdown.toHtml("![alt](pic.png)") == "<p><img alt=\"alt\" src=\"pic.png\"></p>"
    )
    check(
        "markdown link fixture",
        Markdown.toHtml("[text](https://e.com)") == "<p><a href=\"https://e.com\">text</a></p>"
    )
    check("markdown strong star fixture", Markdown.toHtml("**b**") == "<p><strong>b</strong></p>")
    check("markdown strong underscore fixture", Markdown.toHtml("__b__") == "<p><strong>b</strong></p>")
    check("markdown em star fixture", Markdown.toHtml("*i*") == "<p><em>i</em></p>")
    check("markdown em underscore fixture", Markdown.toHtml("_i_") == "<p><em>i</em></p>")
    check("markdown ordered dot list", Markdown.toHtml("1. one") == "<ol><li>one</li></ol>")
    check("markdown ordered paren list", Markdown.toHtml("2) two") == "<ol><li>two</li></ol>")
    check("markdown non-list year", Markdown.toHtml("2026 was a year") == "<p>2026 was a year</p>")
    val lfDoc = "# T\n\n- a\n\n```\ncode\n```\n"
    check(
        "markdown crlf matches lf",
        Markdown.toHtml(lfDoc.replace("\n", "\r\n")) == Markdown.toHtml(lfDoc)
    )
    check(
        "markdown crlf code fence fixture",
        Markdown.toHtml(lfDoc.replace("\n", "\r\n")) ==
            "<h1>T</h1><ul><li>a</li></ul><pre><code>code\n</code></pre>"
    )
    check("markdown star lookbehind", Markdown.toHtml("a*b*c") == "<p>a*b*c</p>")
    // Underscore emphasis only refuses a preceding underscore, so the middle pair in
    // snake_case_word still becomes emphasis exactly as before.
    check(
        "markdown underscore lookbehind",
        Markdown.toHtml("snake_case_word") == "<p>snake<em>case</em>word</p>"
    )
    check(
        "markdown strong vs em",
        Markdown.toHtml("**bold** vs *em*") == "<p><strong>bold</strong> vs <em>em</em></p>"
    )
    check("markdown double underscore", Markdown.toHtml("__strong__") == "<p><strong>strong</strong></p>")

    println("rtf")
    check("paragraphs", Rtf.toText("{\\rtf1\\ansi Hello\\par World}") == "Hello\nWorld")
    check("escaped brace", Rtf.toText("{\\rtf1 a\\{b\\}c}") == "a{b}c")
    check("ignored font table", Rtf.toText("{\\rtf1{\\fonttbl{\\f0 Arial;}}Body}").trim() == "Body")
    check(
        "unicode escape drops fallback",
        Rtf.toText("{\\rtf1\\ansi\\uc1 caf\\u233? na\\u239?ve}") == "caf\u00e9 na\u00efve"
    )
    check("unicode escape with uc0", Rtf.toText("{\\rtf1\\ansi\\uc0 caf\\u233}") == "caf\u00e9")
    check(
        "uc2 drops two fallbacks",
        Rtf.toText("{\\rtf1\\ansi\\uc2 a\\u26408??b") == "a\u6728b"
    )

    println("html")
    check("escape", Html.esc("a<b&c") == "a&lt;b&amp;c")
    check("escape quotes", Html.esc("say \"hi\"") == "say &quot;hi&quot;")
    check("escape empty", Html.esc("") == "")
    check("escape plain unchanged", Html.esc("plain") == "plain")
    val escPlain = "plain"
    check("escape plain reuses input", Html.esc(escPlain) === escPlain)
    check("escape ampersand", Html.esc("&") == "&amp;")
    check("escape angle brackets", Html.esc("<a>") == "&lt;a&gt;")
    check("escape quote", Html.esc("a\"b") == "a&quot;b")
    check("escape existing entity", Html.esc("&lt;") == "&amp;lt;")
    check("escape mixed specials", Html.esc("a&b<c>d\"e") == "a&amp;b&lt;c&gt;d&quot;e")
    check("escape repeated specials", Html.esc("&&<<>>\"\"") == "&amp;&amp;&lt;&lt;&gt;&gt;&quot;&quot;")
    check("escape only specials", Html.esc("<>&\"") == "&lt;&gt;&amp;&quot;")
    val escStart = "&" + "a".repeat(999)
    val escMiddle = "a".repeat(500) + "&" + "a".repeat(499)
    val escEnd = "a".repeat(999) + "&"
    check("escape 1000 chars start", Html.esc(escStart) == "&amp;" + "a".repeat(999))
    check("escape 1000 chars middle", Html.esc(escMiddle) == "a".repeat(500) + "&amp;" + "a".repeat(499))
    check("escape 1000 chars end", Html.esc(escEnd) == "a".repeat(999) + "&amp;")
    val oldEsc = { s: String ->
        s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
    val escCases = listOf(
        "", "plain", "&", "<a>", "a\"b", "&lt;", "a&b<c>d\"e", "&&<<>>\"\"", "<>&\"",
        escStart, escMiddle, escEnd,
        "\u0000a\r\nb\uD83D\uDE00&c", "\uFFFF\"\uD800\uDC00<", "'&\r\n",
    )
    check("escape matches four replaces", escCases.all { Html.esc(it) == oldEsc(it) })

    println("css safety")
    check("hex colour", Html.cssColor("#C00000") == "#C00000")
    check("rgb colour", Html.cssColor("rgb(1, 2, 3)") == "rgb(1, 2, 3)")
    check("css escape rejected", Html.cssColor("red;}body{display:none") == null)
    check("length kept", Html.cssLength("1.5em") == "1.5em")
    check("length escape rejected", Html.cssLength("1em;}</style><img src=x>") == null)
    check("non-hex rejected", Html.hexColor("C0000G") == null)
    check("align whitelisted", Html.cssAlign("both") == "justify" && Html.cssAlign("nonsense") == null)

    println("csv")
    val csv = Csv.toHtml("name,count\nada,7\n")
    check("csv header letters", csv.contains("<th>A</th><th>B</th>"))
    check("csv row numbers", csv.contains("<tr><th>1</th>") && csv.contains("<tr><th>2</th>"))
    check("csv numeric right aligned", csv.contains("""<td class="n">7</td>"""))
    check("csv quoted comma", Csv.toHtml("\"a,b\",2").contains("<td>a,b</td>"))
    check("csv escaped quote", Csv.toHtml("\"say \"\"hi\"\"\",2").contains("say &quot;hi&quot;"))
    check("csv newline inside quotes", Csv.toHtml("\"x\ny\",2").contains("x\ny"))
    check("csv semicolon", Csv.toHtml("a;b\n1;2").contains("<th>A</th><th>B</th>"))
    check("csv empty", Csv.toHtml("   ").contains("Empty sheet"))

    println("finder")
    val finderChunks = listOf("Hello world, hello.", "nothing here", "HELLO again")
    val hits = Finder.all(finderChunks, "hello")
    check("case insensitive count", hits.size == 3)
    check("chunk indexes", hits.map { it.chunk } == listOf(0, 0, 2))
    check("offsets", hits.map { it.offset } == listOf(0, 13, 0))
    check("offset lands on text", finderChunks[0].substring(13, 18) == "hello")
    check("no match", Finder.all(finderChunks, "zzz").isEmpty())
    check("empty query", Finder.all(finderChunks, "").isEmpty())
    check("limit respected", Finder.all(finderChunks, "l", 3).size == 3)
    check("all l's", Finder.all(finderChunks, "l").size == 7)
    check("accented text", Finder.all(listOf("café CAFÉ"), "café").size == 2)

    // Random input must never throw from the pure parsers. This is a cheap regression
    // fence for index/surrogate bugs that hand-written examples miss.
    println("fuzz")
    val rnd = java.util.Random(20261207L)
    var fuzzOk = true
    repeat(300) {
        val n = rnd.nextInt(400)
        val bytes = ByteArray(n) { rnd.nextInt(256).toByte() }
        val text = String(CharArray(n) { (rnd.nextInt(0x250)).toChar() })
        try {
            Magic.head(bytes)
            Markdown.toHtml(text)
            Rtf.toText(text)
            Chunker.split(text)
            Finder.all(listOf(text), "a")
            Csv.toHtml(text)
        } catch (_: Throwable) {
            fuzzOk = false
        }
    }
    check("random input never throws", fuzzOk)

    println("pager page under the centre")
    check("centre in the only page", Paging.pageAtCentre(intArrayOf(0), intArrayOf(1000), 500, 0) == 0)
    check(
        "centre in the second page",
        Paging.pageAtCentre(intArrayOf(0, 900), intArrayOf(900, 1900), 950, 2) == 3,
    )
    check("centre on a boundary picks the lower page", Paging.pageAtCentre(intArrayOf(0, 900), intArrayOf(900, 1900), 900, 0) == 1)
    check("centre past the last child keeps first", Paging.pageAtCentre(intArrayOf(0), intArrayOf(1000), 1200, 5) == 5)
    check("no children", Paging.pageAtCentre(IntArray(0), IntArray(0), 500, 7) == 7)
    check("ragged arrays do not throw", Paging.pageAtCentre(intArrayOf(0, 900), intArrayOf(900), 950, 0) == 0)

    println("startup timeline")
    check("outline idle at zero", StartupTimeline.outline(0) == 0f)
    check("outline halfway", StartupTimeline.outline(230) in 0.45f..0.55f)
    check("outline complete", StartupTimeline.outline(500) == 1f)
    check("outline clamps before start", StartupTimeline.outline(-20) == 0f)
    check("vein starts later", StartupTimeline.vein(340) == 0f)
    check("vein completes", StartupTimeline.vein(660) == 1f)
    check("word waits", StartupTimeline.word(560) == 0f)
    check("word completes", StartupTimeline.word(900) == 1f)
    check("pulse rests", StartupTimeline.pulse(0) == 1f)
    check("pulse peaks", StartupTimeline.pulse(880) in 1.03f..1.04f)
    check("pulse returns", kotlin.math.abs(StartupTimeline.pulse(980) - 1f) < 0.001f)
    check("overlay holds", StartupTimeline.overlayAlpha(950) == 1f)
    check("overlay gone", StartupTimeline.overlayAlpha(1200) == 0f)
    check("not done early", !StartupTimeline.done(1199))
    check("done at total", StartupTimeline.done(1200))
    check("plays on fresh animated launch", StartupTimeline.shouldPlay(true, true))
    check("skips on recreate", !StartupTimeline.shouldPlay(false, true))
    check("skips with animations off", !StartupTimeline.shouldPlay(true, false))

    if (failures > 0) {
        println("\n$failures check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall checks passed")
}
