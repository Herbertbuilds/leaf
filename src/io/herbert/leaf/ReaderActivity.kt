package io.herbert.leaf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import io.herbert.leaf.core.Chunker
import io.herbert.leaf.reader.HtmlReader
import io.herbert.leaf.reader.PagerReader
import io.herbert.leaf.reader.TextReader
import java.util.concurrent.Executors

/**
 * The reading screen. Parsing and copying happen on a background thread; only the
 * finished, lightweight views are built on the UI thread.
 */
class ReaderActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var bottomHost: FrameLayout
    private lateinit var topBar: TopBar
    private val titleView: TextView get() = topBar.titleView
    private lateinit var menuView: TextView

    private var reader: Reader? = null
    private var dark = true
    private var fontPx = 17

    private var docName = ""
    private var docFormat: Fmt = Fmt.UNKNOWN
    private var docSize = 0L
    private var docPath = ""

    /** Name supplied by the recents list, used when the provider can no longer tell us. */
    private var nameHint: String? = null

    /** Bumped for every open; a result that arrives late is discarded, not shown. */
    private var generation = 0
    private var destroyed = false

    private lateinit var searchBar: SearchBar

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "leaf-open") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = Prefs.dark(this)
        fontPx = Prefs.fontPx(this)
        Ui.systemBars(this, dark)

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        // Remember files opened from other apps too, when the provider allows it.
        rememberGrant(uri)
        nameHint = intent?.getStringExtra(EXTRA_NAME)
        buildChrome()
        open(uri)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                object : OnBackInvokedCallback {
                    override fun onBackInvoked() = handleBack()
                },
            )
        }
    }

    /**
     * Back closes the find bar when it is open and leaves the document otherwise. The
     * platform only routes Back through [OnBackInvokedCallback] on API 33+ (and only
     * when the manifest enables it), so API 26-32 come through [onBackPressed] instead.
     */
    private fun handleBack() {
        if (::searchBar.isInitialized && searchBar.isOpen) {
            closeSearch()
            hideKeyboard()
            return
        }
        finish()
    }

    @Deprecated("Superseded by the OnBackInvokedCallback registered on API 33+")
    override fun onBackPressed() {
        handleBack()
    }

    private fun d(v: Int) = Ui.dp(this, v)

    private fun buildChrome() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bg(dark))
        }

        menuView = TextView(this).apply {
            text = "\u22ee"
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(Ui.text(dark))
            background = Ui.round(android.graphics.Color.TRANSPARENT, 24f, this@ReaderActivity)
            foreground = Ui.borderlessRipple(this@ReaderActivity, dark)
            isClickable = true
            isFocusable = true
            setOnClickListener { showMenu() }
            contentDescription = "Menu"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        topBar = TopBar(this, dark, "", { finish() }, menuView)

        content = FrameLayout(this)

        bottomHost = FrameLayout(this)

        searchBar = buildSearchBar()

        root.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, d(56)))
        root.addView(searchBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(bottomHost, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        setContentView(root)
        Ui.insets(this, root)
    }

    // ---- search bar ------------------------------------------------------------

    private fun buildSearchBar(): SearchBar =
        SearchBar(
            this,
            dark,
            onQuery = { q -> runSearch(q) },
            onNext = { forward -> reader?.findNext(forward) },
            onClose = {
                closeSearch()
                hideKeyboard()
            },
        )

    private fun runSearch(query: String) {
        val r = reader ?: return
        if (query.trim().isEmpty()) {
            r.clearSearch()
            searchBar.report(0, 0)
            return
        }
        r.search(query) { current, total -> searchBar.report(current, total) }
    }

    private fun openSearch() {
        val r = reader ?: return
        if (!r.searchable) return
        searchBar.open()
    }

    private fun closeSearch() {
        searchBar.close()
        reader?.clearSearch()
    }

    private fun hideKeyboard() = searchBar.hideKeyboard()

    // ---- opening ---------------------------------------------------------------

    private fun open(uri: Uri) {
        val gen = ++generation
        titleView.text = "Opening\u2026"
        io.execute {
            val outcome = try {
                Result.success(DocumentOpener(this).open(uri, nameHint))
            } catch (t: Throwable) {
                Log.w(TAG, "Could not open $uri", t)
                Result.failure<Opened>(t)
            }
            runOnUiThread {
                // Leaving the screen (or opening another file) while the copy/parse is
                // still running must not build a reader that nobody can close.
                if (destroyed || gen != generation) {
                    outcome.getOrNull()?.prepared?.release()
                    return@runOnUiThread
                }
                outcome.fold({ show(it) }, { fail(it) })
            }
        }
    }

    private fun show(opened: Opened) {
        docName = opened.name
        docFormat = opened.format
        docSize = opened.size
        docPath = opened.path
        val prepared = opened.prepared

        val r: Reader = when (prepared) {
            is Prepared.Pager -> PagerReader(this, prepared.source, dark)
            is Prepared.Web -> HtmlReader(
                this, prepared.chapters, prepared.base, dark, fontPx, prepared.kind
            )
            is Prepared.Plain -> TextReader(
                this, Chunker.split(prepared.text), dark, fontPx, prepared.mono
            )
        }

        // A new document starts with a clean search state, and resumes where it left off.
        if (docPath.isNotEmpty()) r.positionKey = "leaf/" + Docs.shortHash(docPath)
        val key = r.positionKey
        val saved = key?.let { Prefs.position(this, it) } ?: -1
        val offset = if (saved >= 0) key?.let { Prefs.positionOffset(this, it) } ?: 0 else 0

        releaseReader()
        reader = r

        content.addView(r.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        r.controls?.let {
            // A little air below the page bar so it does not sit on the gesture area.
            bottomHost.addView(
                it,
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = d(16)
                }
            )
        }

        if (key != null) r.restorePosition(if (saved >= 0) saved else r.position(), offset)

        titleView.text = docName
        // A new document starts with a clean search state.
        if (::searchBar.isInitialized && searchBar.isOpen) {
            closeSearch()
            hideKeyboard()
        }
    }

    /**
     * Detach views before tearing the reader down: destroying a WebView while it is
     * still in the hierarchy is a known source of crashes.
     */
    private fun releaseReader() {
        content.removeAllViews()
        bottomHost.removeAllViews()
        val old = reader
        savePositionNow()
        reader = null
        old?.close()
    }

    /** Remember where the reader was, so the next open resumes here. */
    private fun savePositionNow() {
        val old = reader ?: return
        val key = old.positionKey ?: return
        Prefs.savePosition(this, key, old.position())
        Prefs.savePositionOffset(this, key, old.positionOffset())
    }

    private fun fail(t: Throwable) {
        val message = friendlyError(t)
        titleView.text = docName.ifEmpty { "Could not open" }
        releaseReader()
        content.addView(
            TextView(this).apply {
                text = "Could not open this file.\n\n$message"
                textSize = 15f
                setTextColor(Ui.dim(dark))
                setPadding(d(24), d(32), d(24), d(24))
            },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        )
    }

    /** User-facing wording for the failures the open path can actually produce. */
    private fun friendlyError(t: Throwable): String {
        if (t is OutOfMemoryError) {
            return "This document is too large for the memory available on this phone. " +
                "Try a smaller file, or close other apps and open it again."
        }
        val raw = t.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("too large") ->
                "This file is larger than Leaf can open. The limit is 512 MB."
            lower.contains("cannot be opened") ->
                "There is no stored copy left, and the app that owns the file can no " +
                    "longer open it. The file may have been moved or deleted, or Android " +
                    "may have cleared Leaf's cache of it.\n\nPick the file again from the " +
                    "home screen."
            lower.contains("password") ->
                "This PDF is password-protected. Leaf cannot open encrypted PDFs."
            lower.contains("drm") ->
                "This document is protected by DRM, so Leaf cannot read it."
            lower.contains("huff") || lower.contains("damaged") ->
                "This file is damaged or uses a compression Leaf cannot read."
            else ->
                "The document could not be read. It may be damaged, or use a feature " +
                    "Leaf does not support. Pick the file again, or try another copy."
        }
    }

    // ---- menu ------------------------------------------------------------------

    private fun showMenu() {
        val r = reader
        // The activity theme is Material (dark); a light-theme reader needs a light menu.
        val menu = PopupMenu(Ui.chromeContext(this, dark), menuView)
        if (r != null) {
            // Search lives here rather than in the toolbar: one icon fewer, and it is
            // the first thing in the menu because it is the thing people reach for.
            if (r.searchable) menu.menu.add(0, 7, 0, "Search")
            if (r.textScalable) {
                menu.menu.add(0, 1, 1, "Bigger text")
                menu.menu.add(0, 2, 2, "Smaller text")
            }
            val contents = r.contents()
            if (!contents.isNullOrEmpty() && contents.size > 1) menu.menu.add(0, 4, 4, "Contents")
            if (r.pager && r.pageCount > 1) menu.menu.add(0, 5, 5, "Go to page\u2026")
        }
        menu.menu.add(0, 8, 6, "Settings")
        menu.menu.add(0, 6, 7, "File info")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> changeText(1)
                2 -> changeText(-1)
                4 -> showContents()
                5 -> askPage()
                6 -> showInfo()
                7 -> openSearch()
                8 -> openSettings()
            }
            true
        }
        menu.show()
    }

    private fun changeText(delta: Int) {
        val next = (fontPx + delta).coerceIn(11, 34)
        if (next == fontPx) return
        fontPx = next
        Prefs.setFontPx(this, fontPx)
        reader?.textScale(delta)
    }

    private fun openSettings() {
        startActivityForResult(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_KEEP_DOC, docPath),
            REQ_SETTINGS
        )
    }

    /** A theme changed on the settings screen is applied here without losing the page. */
    private fun applyTheme() {
        Ui.systemBars(this, dark)
        root.setBackgroundColor(Ui.bg(dark))
        topBar.setDark(dark)
        val fg = Ui.text(dark)
        menuView.setTextColor(fg)
        if (::searchBar.isInitialized) {
            searchBar.setDark(dark)
        }
        reader?.themeChanged(dark)
    }

    private fun showContents() {
        val titles = reader?.contents() ?: return
        Ui.dialogBuilder(this, dark)
            .setTitle("Contents")
            .setItems(titles.toTypedArray()) { _, which -> reader?.goToContents(which) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun askPage() {
        val r = reader ?: return
        // Build the field with the dialog's theme so its text colour matches the dialog.
        val dlg = Ui.dialogContext(this, dark)
        val field = EditText(dlg).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "1 \u2013 ${r.pageCount}"
            setText((r.currentPage + 1).toString())
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(dlg, Ui.dialogTheme(dark))
            .setTitle("Go to page")
            .setView(field)
            .setPositiveButton("Go") { _, _ ->
                val n = field.text.toString().toIntOrNull() ?: return@setPositiveButton
                r.goToPage(n - 1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showInfo() {
        val message = buildString {
            append(docName).append("\n\n")
            append("Format: ").append(docFormat.label).append('\n')
            append("Size: ").append(humanSize(docSize)).append('\n')
            append("Pages: ").append(reader?.pageCount?.takeIf { it > 0 } ?: "\u2014").append('\n')
            if (docPath.isNotEmpty()) append("Cached copy: ").append(docPath)
        }
        Ui.dialogBuilder(this, dark)
            .setTitle("File info")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    // ---- helpers ---------------------------------------------------------------

    private fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format("%.1f MB", bytes / 1048576.0)
    }

    override fun onResume() {
        super.onResume()
        if (Prefs.keepAwake(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val next = Prefs.dark(this)
        if (next != dark) {
            dark = next
            applyTheme()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SETTINGS) return
        if (data?.getBooleanExtra(SettingsActivity.EXTRA_CACHE_CLEARED, false) != true) return
        // Other cached files were deleted. Read the open document again so its page
        // file is rebuilt; its own copy and media were kept for exactly this reason.
        val uri = intent?.data ?: return
        releaseReader()
        open(uri)
    }

    override fun onPause() {
        super.onPause()
        // Process death can skip onDestroy; save the exact position whenever the reader
        // leaves the foreground.
        savePositionNow()
    }

    override fun onDestroy() {
        destroyed = true
        generation++
        super.onDestroy()
        releaseReader()
        io.shutdownNow()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val uri = intent?.data ?: return
        // Keep the intent in step with what is on screen for the system back stack.
        setIntent(intent)
        // A document opened while the reader is already showing (singleTop) brings a
        // fresh grant; persist it too, or its recents entry would only reach the cache.
        rememberGrant(uri)
        nameHint = intent?.getStringExtra(EXTRA_NAME)
        releaseReader()
        open(uri)
    }

    /** Keeps the provider's read grant across restarts when the provider allows it. */
    private fun rememberGrant(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Throwable) {
            // Not persistable (a one-shot grant) or already held: the cached copy covers it.
        }
    }

    companion object {
        /** Display name carried from the recents list; optional for every other caller. */
        const val EXTRA_NAME = "io.herbert.leaf.EXTRA_NAME"

        private const val REQ_SETTINGS = 1002
        private const val TAG = "LeafReader"
    }
}
