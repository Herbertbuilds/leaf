package io.herbert.leaf

import android.content.Context
import android.net.Uri
import io.herbert.leaf.core.Csv
import io.herbert.leaf.core.Markdown
import io.herbert.leaf.core.Rtf
import io.herbert.leaf.core.TextCodec
import io.herbert.leaf.format.Chapter
import io.herbert.leaf.format.Docx
import io.herbert.leaf.format.Odt
import io.herbert.leaf.format.Ooxml
import io.herbert.leaf.format.Pptx
import io.herbert.leaf.reader.PageKind
import io.herbert.leaf.reader.PageSource
import io.herbert.leaf.reader.PdfSource
import java.io.File
import java.util.zip.ZipFile

/** HTML a single Word/OpenDocument chapter is allowed to reach. */
private const val DOC_CHARS = 200_000

/** Everything an opened document produced, ready for the UI thread. */
data class Opened(
    val name: String,
    val format: Fmt,
    val size: Long,
    val path: String,
    val prepared: Prepared,
)

/**
 * Turns a picker URI into a renderable document: copies, sniffs, parses and unpacks on
 * whatever thread calls [open]. Keeping this out of the activity means the reader screen
 * owns only views and state, and the whole open path is one testable seam.
 */
class DocumentOpener(private val ctx: Context) {

    fun open(uri: Uri, nameHint: String?): Opened {
        val name = nameHint?.takeIf { it.isNotBlank() } ?: Docs.displayName(ctx, uri)

        // Only the formats Leaf renders are copied at all. Checking the name first means
        // picking a video or an archive costs nothing.
        if (!Sniff.supportedName(name)) {
            val size = try {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
            } catch (_: Exception) {
                0L
            }
            return Opened(name, Fmt.UNKNOWN, size, "", unsupported(name, wrongContents = false))
        }

        val file = Docs.materialize(ctx, uri, name)
        // The name decides Markdown and code-font handling, and the bytes decide the
        // rest; a file whose name lost its extension is still recognised if its bytes
        // say PDF, ZIP or text.
        val fmt = Sniff.detect(file, name)
        // A .txt that is really an EPUB, or a .pdf that is really a ZIP, is reported
        // instead of being handed to a renderer the user did not ask for.
        if (!Sniff.renderable(fmt)) {
            return Opened(
                name, fmt, file.length(), file.absolutePath,
                unsupported(name, wrongContents = true)
            )
        }
        if (file.length() > 0) Docs.remember(ctx, uri, name)

        val prepared = when (fmt) {
            Fmt.PDF -> Prepared.Pager(PdfSource(file))

            // Word and OpenDocument text get a white page with pictures, tables and the
            // paragraph layout the file asks for.
            Fmt.DOCX -> {
                val media = File(ctx.cacheDir, "docx/" + Docs.shortHash(file.absolutePath))
                Prepared.Web(
                    ZipFile(file).use { z -> parts(name, Docx.html(z, media, DOC_CHARS)) },
                    "file://" + media.absolutePath + "/",
                    PageKind.DOC,
                )
            }

            Fmt.ODT -> {
                val media = File(ctx.cacheDir, "odt/" + Docs.shortHash(file.absolutePath))
                Prepared.Web(
                    ZipFile(file).use { z -> parts(name, Odt.html(z, media, DOC_CHARS)) },
                    "file://" + media.absolutePath + "/",
                    PageKind.DOC,
                )
            }

            Fmt.XLSX -> Prepared.Web(
                ZipFile(file).use { Ooxml.xlsx(it) }, null
            )

            // Slides are drawn as white canvases with position, pictures and text kept,
            // so a deck looks like the deck instead of a list of sentences.
            Fmt.PPTX -> {
                val media = File(ctx.cacheDir, "slides/" + Docs.shortHash(file.absolutePath))
                Prepared.Web(
                    ZipFile(file).use { Pptx.load(it, media) },
                    "file://" + media.absolutePath + "/",
                    PageKind.DECK,
                )
            }

            Fmt.MARKDOWN -> {
                val (text, cut) = readText(file)
                Prepared.Web(listOf(Chapter(name, Markdown.toHtml(text) + truncated(cut))), null)
            }

            // CSV gets the same grid a spreadsheet does instead of a wall of text.
            Fmt.CSV -> {
                val (text, cut) = readText(file)
                Prepared.Web(
                    listOf(Chapter(name, Csv.toHtml(text) + truncated(cut))),
                    null,
                    PageKind.TEXT,
                )
            }

            Fmt.RTF -> {
                val (text, cut) = readText(file)
                Prepared.Plain(Rtf.toText(text) + truncated(cut), false)
            }

            Fmt.TEXT -> {
                val (text, cut) = readText(file)
                if (text.isBlank()) Prepared.Plain("This file is empty.", false)
                else Prepared.Plain(text + truncated(cut), looksLikeCode(name))
            }

            // Kept exhaustive without offering EPUB, MOBI, comic or archive rendering.
            else -> unsupported(name, wrongContents = true)
        }

        return Opened(name, fmt, file.length(), file.absolutePath, prepared)
    }

    /**
     * What the reader shows for a file outside the supported set. [wrongContents] means
     * the extension was fine but the bytes were not, which usually means a renamed or
     * damaged file.
     */
    fun unsupported(name: String, wrongContents: Boolean): Prepared.Plain {
        val ext = Sniff.extension(name)
        val what = if (ext.isEmpty()) "This file" else "This .$ext file"
        val message = if (wrongContents) {
            "$what does not contain a document Leaf can read.\n\n" +
                "It may be damaged, or renamed from another format."
        } else {
            "$what is not a format Leaf opens.\n\n" +
                "Leaf reads PDF (.pdf), DOCX (.docx), TXT (.txt), XLSX (.xlsx), " +
                "PPTX (.pptx), ODT (.odt), RTF (.rtf), Markdown (.md) and CSV (.csv)."
        }
        return Prepared.Plain(message, false)
    }

    /**
     * Word and OpenDocument files are cut into screen-sized parts by the parser. Name
     * them so Contents lists "Part 2 of 17" instead of seventeen copies of the file name.
     */
    private fun parts(name: String, bodies: List<String>): List<Chapter> =
        if (bodies.size <= 1) bodies.map { Chapter(name, it) }
        else bodies.mapIndexed { i, body -> Chapter("Part ${i + 1} of ${bodies.size}", body) }

    private fun readText(file: File, cap: Int = 12 * 1024 * 1024): Pair<String, Boolean> {
        val take = minOf(file.length(), cap.toLong()).toInt()
        val bytes = ByteArray(take)
        var off = 0
        try {
            file.inputStream().use { ins ->
                while (off < take) {
                    val n = ins.read(bytes, off, take - off)
                    if (n < 0) break
                    off += n
                }
            }
        } catch (_: Throwable) {
        }
        val slice = if (off == bytes.size) bytes else bytes.copyOf(off)
        return TextCodec.decode(slice) to (file.length() > cap)
    }

    private fun truncated(cut: Boolean): String =
        if (cut) "\n\n[Leaf shows the first 12 MB of this file.]" else ""

    private fun looksLikeCode(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf(
            "json", "xml", "yml", "yaml", "toml", "ini", "cfg", "conf", "tsv",
            "log", "kt", "java", "py", "js", "ts", "tsx", "jsx", "c", "h", "cpp", "hpp",
            "rs", "go", "rb", "sh", "bash", "css", "scss", "sql", "gradle", "properties"
        )
    }
}

/** What [DocumentOpener] hands to a reader implementation. */
sealed class Prepared {
    class Pager(val source: PageSource) : Prepared() {
        override fun release() = source.close()
    }

    class Web(
        val chapters: List<Chapter>,
        val base: String?,
        val kind: PageKind = PageKind.TEXT,
    ) : Prepared()

    class Plain(val text: String, val mono: Boolean) : Prepared()

    /** Frees anything that must be closed when the result is thrown away. */
    open fun release() {}
}
