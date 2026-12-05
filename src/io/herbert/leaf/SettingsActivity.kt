package io.herbert.leaf

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale

/**
 * The app's one settings screen: appearance, reading behaviour, storage and the
 * about section. Grouped cards, the way One UI lays settings out, built from plain
 * platform views so the app still adds no libraries.
 */
class SettingsActivity : Activity() {

    private var dark = true
    private lateinit var cacheValue: TextView
    /** Set when Settings is opened over a document; its cache survives the clear. */
    private var keepDoc: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = Prefs.dark(this)
        keepDoc = intent?.getStringExtra(EXTRA_KEEP_DOC)?.takeIf { it.isNotBlank() }
        Ui.systemBars(this, dark)
        build()
    }

    private fun d(v: Int) = Ui.dp(this, v)

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.bg(dark))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(4), 0, d(4), 0)
        }

        val back = TextView(this).apply {
            text = "\u2039"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Ui.text(dark))
            isClickable = true
            setOnClickListener { finish() }
            contentDescription = "Back"
        }

        val title = TextView(this).apply {
            text = "Settings"
            textSize = 17f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Ui.text(dark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        // The empty view opposite the back arrow keeps the title in the bar's centre.
        topBar.addView(back, LinearLayout.LayoutParams(d(48), MATCH_PARENT))
        topBar.addView(title, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        topBar.addView(View(this), LinearLayout.LayoutParams(d(48), MATCH_PARENT))

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, d(8), 0, d(32))
        }

        column.addView(sectionHeader("Appearance"))
        column.addView(
            card(
                row("Theme", value = themeLabel(), chevron = true) { chooseTheme() }
            )
        )

        column.addView(sectionHeader("Reading"))
        column.addView(card(keepAwakeRow()))

        column.addView(sectionHeader("Storage"))
        val cacheRow = row("Clear cached files", value = size(cacheBytes()), chevron = true) {
            confirmClearCache()
        }
        cacheValue = cacheRow.getChildAt(1) as TextView
        column.addView(card(cacheRow))
        column.addView(
            note(
                if (keepDoc == null) {
                    "Cached copies let recent files open even when the original is gone."
                } else {
                    "Cached copies let recent files open even when the original is gone. " +
                        "The document you have open is kept."
                }
            )
        )

        column.addView(sectionHeader("About"))
        column.addView(card(aboutHero()))
        column.addView(linkPills())
        column.addView(note("No network access, no tracking, no libraries."))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(column, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        root.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, d(56)))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        setContentView(root)
        Ui.insets(this, root)
    }

    // ---- building blocks ---------------------------------------------------------

    private fun cardColor(): Int = if (dark) 0xFF161A1D.toInt() else 0xFFFFFFFF.toInt()

    private fun cardBackground(): GradientDrawable = Ui.round(cardColor(), 26f, this).apply {
        setStroke(maxOf(1, d(1)), if (dark) 0x14FFFFFF else 0x0F000000)
    }

    private fun sectionHeader(text: String): TextView =
        Ui.bold(this, 13f, Ui.accent(dark), text).apply {
            setPadding(d(22), d(22), d(22), d(8))
        }

    private fun note(text: String): TextView =
        Ui.label(this, 12f, Ui.dim(dark), text).apply {
            setPadding(d(22), d(8), d(22), 0)
        }

    private fun card(vararg children: View): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            clipToOutline = true
        }
        children.forEachIndexed { index, child ->
            if (index > 0) box.addView(divider())
            box.addView(child)
        }
        box.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(d(16), 0, d(16), 0)
        }
        return box
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(if (dark) 0x14FFFFFF else 0x0F000000)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, d(1))).apply {
            setMargins(d(18), 0, 0, 0)
        }
    }

    @Suppress("DEPRECATION")
    private fun tap(view: View, onClick: () -> Unit) {
        view.isClickable = true
        // The platform drawable has a mask, so the ripple stays inside the tapped row
        // instead of spreading over the rest of the card.
        val ctx = Ui.chromeContext(this, dark)
        val out = TypedValue()
        if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            // Foreground keeps the pill's own card background underneath the ripple.
            view.foreground = ctx.getDrawable(out.resourceId)
        }
        view.setOnClickListener { onClick() }
    }

    /** One line in a card: title, optional value and chevron. */
    private fun row(
        title: String,
        value: String? = null,
        chevron: Boolean = false,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = d(58)
            setPadding(d(18), d(12), d(16), d(12))
        }
        line.addView(
            Ui.label(this@SettingsActivity, 16f, Ui.text(dark), title),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        )

        if (value != null) {
            line.addView(
                Ui.label(this@SettingsActivity, 14f, Ui.dim(dark), value).apply {
                    setPadding(d(8), 0, 0, 0)
                }
            )
        }
        if (chevron) {
            line.addView(
                Ui.label(this@SettingsActivity, 19f, Ui.dim(dark), "\u203A").apply {
                    setPadding(d(6), 0, 0, 0)
                }
            )
        }
        if (onClick != null) tap(line, onClick)
        return line
    }

    /** The two ways to reach the author, as separate pills side by side. */
    private fun linkPills(): LinearLayout {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(d(16), d(12), d(16), 0)
            }
        }
        val github = pill("GitHub", "github.com/Herbertbuilds") {
            openLink("https://github.com/Herbertbuilds")
        }
        val email = pill("Email", "Herbertbuilds@gmail.com") {
            openLink("mailto:Herbertbuilds@gmail.com")
        }
        line.addView(github, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginEnd = d(6)
        })
        line.addView(email, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = d(6)
        })
        return line
    }

    private fun pill(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = d(82)
            setPadding(d(16), d(12), d(14), d(12))
            background = cardBackground()
            clipToOutline = true
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            Ui.bold(this@SettingsActivity, 15f, Ui.text(dark), title),
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        )
        head.addView(Ui.label(this@SettingsActivity, 18f, Ui.dim(dark), "\u203A"))
        box.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        box.addView(
            Ui.label(this@SettingsActivity, 11f, Ui.dim(dark), subtitle).apply {
                setPadding(0, d(4), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        tap(box, onClick)
        return box
    }

    private fun keepAwakeRow(): LinearLayout {
        val line = row("Keep screen on")
        val toggle = Switch(this).apply {
            isChecked = Prefs.keepAwake(this@SettingsActivity)
            val on = Ui.accent(dark)
            val off = Ui.dim(dark)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(on, off)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf((on and 0x00FFFFFF) or 0x66000000, (off and 0x00FFFFFF) or 0x33000000)
            )
            setOnCheckedChangeListener { _, checked ->
                Prefs.setKeepAwake(this@SettingsActivity, checked)
            }
        }
        line.addView(toggle, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        tap(line) { toggle.isChecked = !toggle.isChecked }
        return line
    }

    /** About opens with the app's real icon and name, then links to the author. */
    private fun aboutHero(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(20), d(24), d(20), d(22))

            addView(
                ImageView(this@SettingsActivity).apply {
                    setImageDrawable(packageManager.getApplicationIcon(packageName))
                    contentDescription = "Leaf"
                },
                LinearLayout.LayoutParams(d(56), d(56))
            )
            addView(
                Ui.bold(this@SettingsActivity, 20f, Ui.text(dark), "Leaf").apply {
                    setPadding(0, d(10), 0, 0)
                }
            )
            addView(
                Ui.label(
                    this@SettingsActivity, 13f, Ui.dim(dark),
                    "Version ${versionName()} \u00B7 MIT licence"
                ).apply { setPadding(0, d(4), 0, 0) }
            )
        }

    // ---- appearance --------------------------------------------------------------

    private fun themeLabel(): String = when (Prefs.theme(this)) {
        Prefs.THEME_SYSTEM -> "Follow system"
        Prefs.THEME_LIGHT -> "Light"
        else -> "Dark"
    }

    private fun chooseTheme() {
        val labels = arrayOf("Follow system", "Light", "Dark")
        val dlg = Ui.dialogContext(this, dark)
        AlertDialog.Builder(dlg, Ui.dialogTheme(dark))
            .setTitle("Theme")
            .setSingleChoiceItems(labels, Prefs.theme(this)) { dialog, which ->
                Prefs.setTheme(this, which)
                dialog.dismiss()
                // Re-read the palette and redraw this screen immediately; home and the
                // reader notice the change themselves when they come back to the front.
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- storage -----------------------------------------------------------------

    private val cacheDirs = arrayOf("docs", "docx", "odt", "slides", "epub")

    private fun cacheBytes(): Long =
        cacheDirs.sumOf { name -> sizeOf(File(cacheDir, name)) }

    /** Cache belonging to the open document is not up for clearing. */
    private fun kept(file: File): Boolean {
        val doc = keepDoc ?: return false
        if (file.absolutePath == doc) return true
        val parent = file.parentFile?.name ?: return false
        return file.isDirectory && parent in arrayOf("docx", "odt", "slides") &&
            file.name == Docs.shortHash(doc)
    }

    private fun sizeOf(file: File): Long =
        if (kept(file)) 0L
        else if (file.isDirectory) file.listFiles()?.sumOf { sizeOf(it) } ?: 0L
        else file.length()

    private fun deleteCache(file: File) {
        if (kept(file)) return
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteCache(it) }
            file.delete()
        } else {
            file.delete()
        }
    }

    private fun size(bytes: Long): String = when {
        bytes <= 0 -> "Empty"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    }

    private fun confirmClearCache() {
        val bytes = cacheBytes()
        if (bytes <= 0) {
            Toast.makeText(this, "Nothing cached", Toast.LENGTH_SHORT).show()
            return
        }
        val dlg = Ui.dialogContext(this, dark)
        AlertDialog.Builder(dlg, Ui.dialogTheme(dark))
            .setTitle("Clear cached files?")
            .setMessage(
                "Frees ${size(bytes)}. Cached copies let recent files open even when the " +
                    "original is gone; they are made again the next time you open a file." +
                    if (keepDoc != null) " The document you have open stays cached." else ""
            )
            .setPositiveButton("Clear") { _, _ ->
                for (name in cacheDirs) deleteCache(File(cacheDir, name))
                cacheValue.text = size(cacheBytes())
                // The reader re-reads its open document when the cache it was using
                // disappears, so pictures and the page file are rebuilt.
                setResult(RESULT_OK, Intent().putExtra(EXTRA_CACHE_CLEARED, true))
                Toast.makeText(this, "Cached files cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- about -------------------------------------------------------------------

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        /** Set on the result so the reader reloads after a clear. */
        const val EXTRA_CACHE_CLEARED = "io.herbert.leaf.EXTRA_CACHE_CLEARED"

        /** Absolute path of the document on screen; its cached copy is kept. */
        const val EXTRA_KEEP_DOC = "io.herbert.leaf.EXTRA_KEEP_DOC"
    }
}
