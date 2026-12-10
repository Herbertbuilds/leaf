package io.herbert.leaf

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The one title bar used by the reader and settings screens. Both used to build their
 * own copy, which drifted in height (52 vs 56 dp) and glyph size; one class keeps the
 * back target, title centring and theme colours identical.
 */
class TopBar(
    context: Context,
    dark: Boolean,
    title: String,
    onBack: () -> Unit,
    trailing: View? = null,
) : LinearLayout(context) {

    val titleView: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Ui.surface(dark))
        setPadding(Ui.dp(context, 4), 0, Ui.dp(context, 4), 0)

        val back = TextView(context).apply {
            text = "\u2039"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Ui.text(dark))
            isClickable = true
            isFocusable = true
            // Circular ripple keeps the back target tactile without a new dependency.
            background = Ui.round(android.graphics.Color.TRANSPARENT, 24f, context)
            foreground = Ui.borderlessRipple(context, dark)
            contentDescription = "Back"
            setOnClickListener { onBack() }
        }
        titleView = TextView(context).apply {
            text = title
            textSize = 16f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setTextColor(Ui.text(dark))
            setTypeface(Typeface.DEFAULT_BOLD)
        }

        addView(back, LayoutParams(Ui.dp(context, 48), MATCH_PARENT))
        addView(titleView, LayoutParams(0, MATCH_PARENT, 1f))
        // The empty view opposite the back arrow keeps the title in the bar's centre.
        addView(trailing ?: View(context), LayoutParams(Ui.dp(context, 48), MATCH_PARENT))

        setDark(dark)
    }

    /** Repaints the bar after the reader flips theme without recreating the activity. */
    fun setDark(dark: Boolean) {
        setBackgroundColor(Ui.surface(dark))
        titleView.setTextColor(Ui.text(dark))
        val back = getChildAt(0) as? TextView
        back?.setTextColor(Ui.text(dark))
        (getChildAt(2) as? TextView)?.setTextColor(Ui.text(dark))
    }
}
