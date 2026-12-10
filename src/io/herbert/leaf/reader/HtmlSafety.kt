package io.herbert.leaf.reader

import io.herbert.leaf.core.Magic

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
            MEDIA_NAME.matches(src) &&
            // Parts.extract only ever writes image types; the extension check also keeps
            // an old cache file named like a picture from being served as markup.
            Magic.isImageName(src)

    /**
     * The WebView request policy, kept pure so it can be tested off-device. The page
     * itself always loads; every subresource must be either a flat file name Leaf
     * unpacked or a non-SVG inline data picture. Anything else — remote images,
     * content:// URLs, other file paths, unknown schemes — is denied.
     */
    fun allowsRequest(isMainFrame: Boolean, scheme: String?, name: String?, rawUrl: String): Boolean {
        if (isMainFrame) return true
        return when (scheme?.lowercase()) {
            "file" -> name != null && isLocalMediaSrc(name)
            "data" -> rawUrl.startsWith("data:image/") && !rawUrl.startsWith("data:image/svg")
            else -> false
        }
    }
}
