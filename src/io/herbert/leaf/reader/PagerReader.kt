package io.herbert.leaf.reader

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import io.herbert.leaf.Reader
import io.herbert.leaf.Ui

/**
 * Vertical page pager. A ListView does the flinging and recycling; each row is a
 * [PageView] that asks the shared [PageCache] for its bitmap.
 */
class PagerReader(
    private val ctx: Context,
    private val source: PageSource,
    private var dark: Boolean,
) : Reader {

    private val cache: PageCache
    private val list = ListView(ctx)
    private val bar = LinearLayout(ctx)
    private val counter = TextView(ctx)
    private val seek: SeekBar
    private var dragging = false

    init {
        val budget = (Runtime.getRuntime().maxMemory() / 6).toInt().coerceIn(16 * 1024 * 1024, 96 * 1024 * 1024)
        cache = PageCache(source, budget)

        list.adapter = PageAdapter()
        list.divider = null
        list.dividerHeight = 0
        list.setBackgroundColor(Ui.bg(dark))
        list.cacheColorHint = Ui.bg(dark)
        list.isVerticalScrollBarEnabled = true

        counter.textSize = 12f
        counter.setTextColor(Ui.dim(dark))
        counter.minWidth = Ui.dp(ctx, 56)
        counter.gravity = Gravity.CENTER

        seek = SeekBar(ctx)
        val accent = ColorStateList.valueOf(Ui.accent(dark))
        seek.progressTintList = accent
        seek.thumbTintList = accent
        seek.max = (source.pageCount - 1).coerceAtLeast(0)
        seek.isEnabled = source.pageCount > 1
        seek.contentDescription = "Page slider"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) list.setSelection(progress)
            }

            override fun onStartTrackingTouch(sb: SeekBar) {
                dragging = true
            }

            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                list.setSelection(sb.progress)
            }
        })

        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(Ui.surface(dark))
        bar.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0)
        bar.addView(counter, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        bar.addView(seek, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        list.setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView, state: Int) = Unit
            override fun onScroll(view: android.widget.AbsListView, first: Int, visible: Int, total: Int) {
                updateLabel(visiblePage())
            }
        })
        list.setRecyclerListener { view ->
            (view as? PageView)?.release()
        }

        if (source.pageCount <= 0) {
            counter.text = "empty"
        } else {
            updateLabel(0)
        }
    }

    private fun updateLabel(page: Int) {
        counter.text = "${(page + 1).coerceAtMost(maxOf(source.pageCount, 1))}/${source.pageCount}"
        if (!dragging) seek.progress = page.coerceIn(0, seek.max)
    }

    /**
     * The page being read, not merely the topmost row: a page taller than the viewport
     * keeps the previous one visible above it, which used to leave the counter one page
     * behind at the end of a document.
     */
    private fun visiblePage(): Int {
        val count = list.childCount
        val tops = IntArray(count)
        val bottoms = IntArray(count)
        for (i in 0 until count) {
            val child = list.getChildAt(i)
            tops[i] = child.top
            bottoms[i] = child.bottom
        }
        return Paging.pageAtCentre(tops, bottoms, list.height / 2, list.firstVisiblePosition)
    }

    override val view: View = list
    override val controls: View = bar
    override val pager: Boolean = true
    override val pageCount: Int = source.pageCount
    override val currentPage: Int get() = visiblePage()

    override fun goToPage(index: Int) {
        val p = index.coerceIn(0, (source.pageCount - 1).coerceAtLeast(0))
        list.setSelection(p)
        updateLabel(p)
    }

    override fun position(): Int = list.firstVisiblePosition.coerceIn(0, (source.pageCount - 1).coerceAtLeast(0))

    override fun restorePosition(pos: Int, offset: Int) {
        val p = pos.coerceIn(0, (source.pageCount - 1).coerceAtLeast(0))
        list.setSelection(p)
        updateLabel(p)
    }

    override fun themeChanged(dark: Boolean) {
        this.dark = dark
        list.setBackgroundColor(Ui.bg(dark))
        list.cacheColorHint = Ui.bg(dark)
        bar.setBackgroundColor(Ui.surface(dark))
        counter.setTextColor(Ui.dim(dark))
        val accent = ColorStateList.valueOf(Ui.accent(dark))
        seek.progressTintList = accent
        seek.thumbTintList = accent
        for (i in 0 until list.childCount) (list.getChildAt(i) as? PageView)?.setPlaceholder(Ui.bg(dark))
        list.invalidateViews()
    }

    override fun close() = cache.close()

    private inner class PageAdapter : BaseAdapter() {
        override fun getCount(): Int = source.pageCount
        override fun getItem(position: Int): Any = position
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView as? PageView ?: PageView(ctx)
            v.setPlaceholder(Ui.bg(dark))
            v.bind(source, cache, position)
            return v
        }
    }
}
