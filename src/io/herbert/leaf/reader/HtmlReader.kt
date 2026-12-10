package io.herbert.leaf.reader

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.herbert.leaf.Reader
import io.herbert.leaf.SearchSink
import io.herbert.leaf.Ui
import io.herbert.leaf.format.Chapter
import java.io.File
import kotlin.math.roundToInt

/**
 * Everything that is naturally HTML: Word/ODT conversions, spreadsheets as grids,
 * slide decks. One WebView with JavaScript off, our own stylesheet, and a
 * chapter strip when the document has sections. Search uses WebView's native find, so
 * hits are highlighted and scrolled to exactly, with no JavaScript involved.
 */
class HtmlReader(
    private val ctx: Context,
    private val chapters: List<Chapter>,
    private val baseUrl: String?,
    private var dark: Boolean,
    private var fontPx: Int,
    private val kind: PageKind = PageKind.TEXT,
) : Reader {

    /** Slide canvases get pinch zoom instead of the text-size menu. */
    private val deck: Boolean get() = kind == PageKind.DECK

    private val web = WebView(ctx)
    private var index = 0
    private var pendingScroll = -1
    private var bar: LinearLayout? = null
    private var label: TextView? = null

    private var sink: SearchSink? = null
    private var query = ""

    /** Bumped per load so a rewritten page file is never served from the URL cache. */
    private var loadSeq = 0

    init {
        applyWebSettings(web)
        web.setBackgroundColor(if (kind.paper) Color.WHITE else Ui.bg(dark))
        web.isVerticalScrollBarEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url ?: return true
                val scheme = target.scheme?.lowercase() ?: return true
                // In-page anchors and the current page keep working.
                if (target.toString().startsWith("#")) return false
                val current = web.url
                if (current != null && target.toString().substringBefore('#') ==
                    current.substringBefore('#')
                ) {
                    return false
                }
                if (scheme == "http" || scheme == "https" || scheme == "mailto") {
                    openExternally(target)
                }
                // Everything else (content, file, intent) stays inside the reader.
                return true
            }

            /**
             * The page is a file:// origin and its pictures are file:// too, so the
             * WebView needs file access to draw them. Only the flat media files Leaf
             * itself unpacked may load; every other request (remote images, content or
             * arbitrary file paths a document tries to point at) is answered empty.
             * Unknown schemes are denied too: the default is nothing, not everything.
             */
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return deny()
                val allowed = HtmlSafety.allowsRequest(
                    isMainFrame = request.isForMainFrame,
                    scheme = url.scheme,
                    name = url.lastPathSegment,
                    rawUrl = url.toString(),
                )
                return if (allowed) null else deny()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (pendingScroll >= 0) {
                    web.scrollTo(0, pendingScroll)
                    pendingScroll = -1
                }
                // Re-apply the search after a reload (theme change, font size, chapter).
                if (query.isNotEmpty()) runSearch(query)
            }
        }
        web.setFindListener { active, total, done ->
            if (!done) return@setFindListener
            val current = if (total <= 0) 0 else active + 1
            sink?.report(current, total)
        }

        if (chapters.size > 1) buildBar()
        load()
    }

    private fun buildBar() {
        val strip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.surface(dark))
            setPadding(Ui.dp(ctx, 8), 0, Ui.dp(ctx, 8), 0)
        }
        val prev = navButton("\u2039", "Previous chapter") { jump(-1) }
        val next = navButton("\u203a", "Next chapter") { jump(1) }
        val mid = TextView(ctx).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Ui.dim(dark))
        }
        label = mid
        strip.addView(prev, LinearLayout.LayoutParams(Ui.dp(ctx, 48), MATCH_PARENT))
        strip.addView(mid, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        strip.addView(next, LinearLayout.LayoutParams(Ui.dp(ctx, 48), MATCH_PARENT))
        bar = strip
    }

    private fun navButton(text: String, label: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Ui.text(dark))
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }

    private fun jump(delta: Int) {
        val next = (index + delta).coerceIn(0, chapters.size - 1)
        if (next == index) return
        index = next
        pendingScroll = -1
        load()
        web.scrollTo(0, 0)
    }

    private fun load() {
        val chapter = chapters.getOrNull(index) ?: return
        val html = kind.html(chapter.body, dark, fontPx)
        // The document is loaded from a file:// page inside the media directory, not
        // from a data: URL. A data: page has an opaque origin and modern Chromium then
        // refuses to fetch file:// pictures for it, so pictures never even reach
        // shouldInterceptRequest. A file:// page and its file:// pictures share an
        // origin, which is what lets the unpacked media load.
        val dir = baseUrl?.let { File(it.removePrefix("file://")) }
        val page = if (dir != null && dir.isDirectory) File(dir, "page.html") else null
        val wrote = try {
            page?.writeText(html, Charsets.UTF_8)
            true
        } catch (_: Throwable) {
            false
        }
        if (wrote && page != null) {
            loadSeq++
            // The query keeps each rewrite out of the URL cache; it does not change how
            // the relative picture names resolve.
            web.loadUrl("file://" + page.absolutePath + "?v=" + loadSeq)
        } else {
            web.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
        }
        label?.text = "${index + 1} / ${chapters.size}  \u00b7  ${chapter.title}"
    }

    override val view: View = web
    override val controls: View? get() = bar
    override val searchable: Boolean = true
    // Slide text is sized in vw so it scales with the canvas; pinch zoom does the rest.
    override val textScalable: Boolean get() = !deck

    override fun contents(): List<String> = chapters.map { it.title }

    override fun goToContents(index: Int) {
        if (index !in chapters.indices) return
        this.index = index
        pendingScroll = -1
        load()
        web.scrollTo(0, 0)
    }

    override fun textScale(delta: Int) {
        fontPx = (fontPx + delta).coerceIn(11, 34)
        pendingScroll = web.scrollY
        load()
    }

    override fun themeChanged(dark: Boolean) {
        this.dark = dark
        pendingScroll = web.scrollY
        web.setBackgroundColor(if (kind.paper) Color.WHITE else Ui.bg(dark))
        bar?.setBackgroundColor(Ui.surface(dark))
        label?.setTextColor(Ui.dim(dark))
        load()
    }

    // ---- search ----------------------------------------------------------------

    override fun search(query: String, sink: SearchSink) {
        this.sink = sink
        this.query = query.trim()
        if (this.query.isEmpty()) {
            runCatching { web.clearMatches() }
            sink.report(0, 0)
            return
        }
        runSearch(this.query)
    }

    private fun runSearch(q: String) {
        try {
            web.findAllAsync(q)
        } catch (_: Throwable) {
            sink?.report(0, 0)
        }
    }

    override fun findNext(forward: Boolean) {
        if (query.isEmpty()) return
        try {
            web.findNext(forward)
        } catch (_: Throwable) {
        }
    }

    override fun clearSearch() {
        query = ""
        sink = null
        try {
            web.clearMatches()
        } catch (_: Throwable) {
        }
    }

    override fun position(): Int = index

    override fun positionOffset(): Int = if (pendingScroll >= 0) pendingScroll else web.scrollY

    override fun restorePosition(pos: Int, offset: Int) {
        val next = pos.coerceIn(0, chapters.size - 1)
        pendingScroll = offset
        if (next != index) {
            index = next
            load()
            web.scrollTo(0, 0)
        } else if (offset > 0) {
            // Already on the chapter: the page may be laid out, so scroll now as well as
            // on the next onPageFinished.
            web.scrollTo(0, offset)
        }
    }

    private fun deny(): WebResourceResponse = WebResourceResponse(null, null, null)

    /** User-tapped links leave the reader; documents themselves never navigate the app. */
    private fun openExternally(uri: Uri) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "No app can open this link", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(ctx, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyWebSettings(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = false
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = true
            allowContentAccess = false
            // Pictures are fetched from the page's own media directory only. Scripts are
            // off, so cross-file access would only matter to a script that cannot run; it
            // is still turned off, and the request gate below is the real fence.
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            loadsImagesAutomatically = true
            builtInZoomControls = deck
            setSupportZoom(deck)
            displayZoomControls = false
            setSupportMultipleWindows(false)
            databaseEnabled = false
            domStorageEnabled = false
            // CSS px are density-independent, like dp; TextView sizes are in sp. Match
            // the system font scale so "Bigger text" steps the same in every format.
            val metrics = ctx.resources.displayMetrics
            textZoom = if (metrics.density > 0f) {
                (metrics.scaledDensity / metrics.density * 100f).roundToInt().coerceIn(50, 200)
            } else {
                100
            }
            defaultTextEncodingName = "utf-8"
        }
    }

    override fun close() {
        try {
            web.stopLoading()
            web.destroy()
        } catch (_: Throwable) {
        }
    }
}
