import io.herbert.leaf.core.Html
import io.herbert.leaf.reader.HtmlSafety

/** Desktop checks for the HTML-gating rules the reader relies on. */
fun main() {
    var failures = 0
    fun check(name: String, ok: Boolean) {
        println((if (ok) "  ok    " else "  FAIL  ") + name)
        if (!ok) failures++
    }

    val hostile = """<p>hi</p><img src="http://evil.example/x.png"><script>alert(1)</script>"""
    val body = Html.bodyOf(hostile)
    check("script removed", "alert(1)" !in body)

    check("remote image not local", !HtmlSafety.isLocalMediaSrc("http://evil.example/x.png"))
    check("https image not local", !HtmlSafety.isLocalMediaSrc("https://x/y.png"))
    check("data url not local", !HtmlSafety.isLocalMediaSrc("data:image/png;base64,AAAA"))
    check("content url not local", !HtmlSafety.isLocalMediaSrc("content://media/1"))
    check("path with slash rejected", !HtmlSafety.isLocalMediaSrc("sub/image.png"))
    check("traversal rejected", !HtmlSafety.isLocalMediaSrc("../secret.png"))
    check("absolute file name rejected", !HtmlSafety.isLocalMediaSrc("/sdcard/x.png"))
    check("empty rejected", !HtmlSafety.isLocalMediaSrc(""))

    check("doc image allowed", HtmlSafety.isLocalMediaSrc("word_media_image1.png"))
    check("slide image allowed", HtmlSafety.isLocalMediaSrc("ppt_media_image2.jpeg"))
    check("odt picture allowed", HtmlSafety.isLocalMediaSrc("Pictures_10000000000000000000.png"))

    if (failures > 0) {
        println("\n$failures HTML safety check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall HTML safety checks passed")
}
