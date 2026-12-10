package io.herbert.leaf.format

import io.herbert.leaf.core.Magic
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** One relationship in an OOXML/ODF package. */
internal class Rel(val type: String, val target: String)

/**
 * Per-document extraction budget. A document can reference thousands of pictures (or one
 * entry that unpacks to gigabytes), so every media part is counted before it is written.
 * The limits are generous for real decks and documents and stop a zip bomb long before
 * the cache or the open thread is exhausted.
 */
internal class MediaBudget(
    private val maxFiles: Int = 512,
    private val maxFileBytes: Long = 32L * 1024 * 1024,
    private val maxTotalBytes: Long = 96L * 1024 * 1024,
) {
    private var files = 0
    private var bytes = 0L

    fun allows(size: Long): Boolean =
        files < maxFiles && size <= maxFileBytes && bytes + size <= maxTotalBytes

    fun take(size: Long) {
        files++
        bytes += size
    }
}

/**
 * Shared package plumbing for the zip-based formats: relationship maps, part paths and
 * media extraction. Kept in one place so Word, slides and OpenDocument agree on how a
 * `Target="../media/image1.png"` is resolved and named.
 */
internal object Parts {

    fun rels(z: ZipFile, path: String): Map<String, Rel> {
        val entry = z.getEntry(path) ?: return emptyMap()
        val out = HashMap<String, Rel>()
        try {
            z.getInputStream(entry).use { ins ->
                val xp = Xmls.parser(ins)
                var ev = xp.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && Xmls.local(xp) == "Relationship") {
                        val id = Xmls.attr(xp, "Id")
                        val target = Xmls.attr(xp, "Target")
                        if (id != null && !target.isNullOrEmpty()) {
                            out[id] = Rel(Xmls.attr(xp, "Type") ?: "", target)
                        }
                    }
                    ev = xp.next()
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** Resolves a relationship target against the part's directory ("word", "ppt/slides", ""). */
    fun resolve(baseDir: String, target: String): String? {
        var t = target.replace('\\', '/')
        if (t.contains("://") || t.startsWith("#")) return null
        val parts = ArrayList<String>()
        if (t.startsWith("/")) {
            t = t.removePrefix("/")
        } else {
            parts.addAll(baseDir.split('/').filter { it.isNotEmpty() })
        }
        for (seg in t.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    /** Unpacks a media part next to the chapters and returns its flat file name. */
    fun extract(z: ZipFile, path: String, dir: File, budget: MediaBudget = MediaBudget()): String? {
        // Only pictures are ever extracted. A package that names an HTML or script part
        // as a "picture" has no business being written next to the page.
        if (!Magic.isImageName(path)) return null
        val entry = z.getEntry(path) ?: return null
        // Flat names keep the src a single path segment; the reader's base URL is the dir.
        // Restrict the characters too, so a crafted entry name cannot escape the media
        // naming rule the WebView allows.
        val name = path.replace('/', '_').replace(' ', '_')
            .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
            .take(120)
        if (name.isEmpty()) return null
        val dest = File(dir, name)
        val size = entry.size
        if (size > 0 && !budget.allows(size)) return null

        if (dest.isFile && size > 0 && dest.length() == size) {
            if (!budget.allows(dest.length())) return null
            budget.take(dest.length())
            return name
        }
        // Write beside the final name, then move it into place: a failed or interrupted
        // extraction must not delete a good picture from an earlier open, and the WebView
        // must never see a half-written file.
        val tmp = File(dir, "$name.part")
        var written = 0L
        try {
            dest.parentFile?.mkdirs()
            z.getInputStream(entry).use { ins ->
                tmp.outputStream().use { outs ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        written += n
                        // The central directory can lie about the size; count the bytes
                        // actually produced before the disk or the budget is exhausted.
                        if (!budget.allows(written)) throw IOException("media budget exceeded")
                        outs.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, true)
                tmp.delete()
            }
        } catch (_: Throwable) {
            tmp.delete()
            return null
        }
        budget.take(written)
        return name
    }
}
