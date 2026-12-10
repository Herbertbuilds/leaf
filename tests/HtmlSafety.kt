import io.herbert.leaf.reader.HtmlSafety

/** Desktop checks for the HTML-gating rules the reader relies on. */
fun main() {
    var failures = 0
    fun check(name: String, ok: Boolean) {
        println((if (ok) "  ok    " else "  FAIL  ") + name)
        if (!ok) failures++
    }

    check("remote image not local", !HtmlSafety.isLocalMediaSrc("http://evil.example/x.png"))
    check("https image not local", !HtmlSafety.isLocalMediaSrc("https://x/y.png"))
    check("data url not local", !HtmlSafety.isLocalMediaSrc("data:image/png;base64,AAAA"))
    check("content url not local", !HtmlSafety.isLocalMediaSrc("content://media/1"))
    check("path with slash rejected", !HtmlSafety.isLocalMediaSrc("sub/image.png"))
    check("traversal rejected", !HtmlSafety.isLocalMediaSrc("../secret.png"))
    check("absolute file name rejected", !HtmlSafety.isLocalMediaSrc("/sdcard/x.png"))
    check("empty rejected", !HtmlSafety.isLocalMediaSrc(""))
    check("picture name with script extension rejected", !HtmlSafety.isLocalMediaSrc("word_media_x.svg"))
    check("picture name with html extension rejected", !HtmlSafety.isLocalMediaSrc("Pictures_x.html"))

    check("doc image allowed", HtmlSafety.isLocalMediaSrc("word_media_image1.png"))
    check("slide image allowed", HtmlSafety.isLocalMediaSrc("ppt_media_image2.jpeg"))
    check("odt picture allowed", HtmlSafety.isLocalMediaSrc("Pictures_10000000000000000000.png"))

    // Request gate: the page itself must always load; subresources follow the policy.
    check("main frame always loads", HtmlSafety.allowsRequest(true, "file", "page.html", "file:///x/page.html"))
    check("local doc image loads",
        HtmlSafety.allowsRequest(false, "file", "word_media_image1.png", "file:///x/word_media_image1.png"))
    check("png data image loads",
        HtmlSafety.allowsRequest(false, "data", null, "data:image/png;base64,AAAA"))
    check("jpeg data image loads",
        HtmlSafety.allowsRequest(false, "data", null, "data:image/jpeg;base64,AAAA"))
    check("svg data image denied",
        !HtmlSafety.allowsRequest(false, "data", null, "data:image/svg+xml;base64,AAAA"))
    check("remote image denied",
        !HtmlSafety.allowsRequest(false, "https", "x.png", "https://evil.example/x.png"))
    check("content url denied",
        !HtmlSafety.allowsRequest(false, "content", "1", "content://media/1"))
    check("other file path denied",
        !HtmlSafety.allowsRequest(false, "file", "secret.png", "file:///sdcard/secret.png"))
    check("file url without name denied",
        !HtmlSafety.allowsRequest(false, "file", null, "file:///sdcard/"))
    check("unknown scheme denied",
        !HtmlSafety.allowsRequest(false, "intent", null, "intent://x#Intent;end"))
    check("null scheme denied", !HtmlSafety.allowsRequest(false, null, null, "x"))

    if (failures > 0) {
        println("\n$failures HTML safety check(s) failed")
        kotlin.system.exitProcess(1)
    }
    println("\nall HTML safety checks passed")
}
