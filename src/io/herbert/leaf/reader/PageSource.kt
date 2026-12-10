package io.herbert.leaf.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A thing that can draw page N as a bitmap. PDF is the only implementation; the interface
 * keeps the pager independent of the renderer.
 */
interface PageSource {
    val pageCount: Int

    /** height / width, used before the bitmap exists */
    fun aspect(index: Int): Float

    /** Called on a single background thread. */
    fun render(index: Int, widthPx: Int): Bitmap?

    fun close()
}

/** PDF via the platform renderer: no dependency, hardware-friendly, no PDF.js in a WebView. */
class PdfSource(file: File) : PageSource {

    private val fd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = PdfRenderer(fd)

    // aspect() runs on the UI thread while render() runs on the render thread, so the
    // page-size memo has to be safe for both.
    private val sizes = ConcurrentHashMap<Int, IntArray>()

    override val pageCount: Int = renderer.pageCount

    private fun size(index: Int): IntArray = sizes.getOrPut(index) {
        // PdfRenderer is not thread safe; aspect() runs on the UI thread while
        // render() runs on the render thread.
        synchronized(renderer) {
            try {
                renderer.openPage(index).use { p -> intArrayOf(p.width, p.height) }
            } catch (_: Throwable) {
                intArrayOf(612, 792)
            }
        }
    }

    override fun aspect(index: Int): Float {
        val s = size(index)
        return if (s[0] <= 0) 1.414f else s[1].toFloat() / s[0]
    }

    override fun render(index: Int, widthPx: Int): Bitmap? {
        if (index < 0 || index >= pageCount) return null
        synchronized(renderer) {
            val s = size(index)
            val w = widthPx.coerceIn(240, 2400)
            // PdfRenderer only renders into ARGB_8888 (anything else throws
            // "Unsupported pixel format"), so the memory saving has to come from the
            // page size: an extreme page (a poster, a strip) is scaled down to fit both
            // the requested width and the height ceiling. The aspect ratio is kept, so
            // the view still fills the width and simply upscales the bitmap.
            val scale = minOf(
                w.toFloat() / s[0].coerceAtLeast(1),
                MAX_PAGE_HEIGHT.toFloat() / s[1].coerceAtLeast(1),
            )
            val bw = (s[0] * scale).toInt().coerceIn(1, w)
            val bh = (s[1] * scale).toInt().coerceIn(1, MAX_PAGE_HEIGHT)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            try {
                renderer.openPage(index).use { page ->
                    page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            } catch (_: Throwable) {
                bmp.recycle()
                return null
            }
            return bmp
        }
    }

    override fun close() {
        synchronized(renderer) {
            try {
                renderer.close()
            } catch (_: Throwable) {
            }
        }
        try {
            fd.close()
        } catch (_: Throwable) {
        }
    }

    private companion object {
        /** Largest bitmap dimension Leaf will ask the renderer for, in pixels. */
        const val MAX_PAGE_HEIGHT = 4096
    }
}
