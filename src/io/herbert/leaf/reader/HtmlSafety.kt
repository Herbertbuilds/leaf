package io.herbert.leaf.reader

/**
 * Decides whether an <img src> is a flat media file Leaf itself unpacked next to the
 * document. The WebView only fetches requests that pass here: document pictures are
 * single-segment names written by [io.herbert.leaf.format.Parts.extract] (e.g.
 * `word_media_image1.png`), so a name with a scheme, a path or `..` is never ours.
 */
object HtmlSafety {

    private val MEDIA_NAME = Regex("^(word_media_|ppt_media_|Pictures_)[A-Za-z0-9_.-]+$")

    /** True for a bare, flat media file name Leaf wrote; false for anything else. */
    fun isLocalMediaSrc(src: String): Boolean =
        src.isNotEmpty() &&
            !src.contains(':') &&
            !src.contains('/') &&
            !src.contains('\\') &&
            !src.startsWith("..") &&
            MEDIA_NAME.matches(src)
}
