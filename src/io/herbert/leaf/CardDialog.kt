package io.herbert.leaf

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min

/**
 * The app's own popup card, replacing the platform AlertDialog. Same 26 dp surface,
 * hairline outline and accent actions as the settings cards, in both themes.
 *
 * Callers chain the pieces they need and finish with [show]:
 *
 *     CardDialog(this, dark)
 *         .title("File info")
 *         .message(text)
 *         .positive("OK") {}
 *         .show()
 */
class CardDialog(ctx: Context, private val dark: Boolean) :
    Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar) {

    private val card = LinearLayout(ctx)
    private val titleView = TextView(ctx)
    private val messageView = TextView(ctx)
    private val itemsBox = LinearLayout(ctx)
    private val itemsScroll = ScrollView(ctx)
    private val actions = LinearLayout(ctx)

    private var positive: Pair<String, () -> Unit>? = null
    private var negative: Pair<String, () -> Unit>? = null
    private var field: EditText? = null

    init {
        titleView.apply {
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Ui.text(dark))
            includeFontPadding = false
            setPadding(d(24), d(22), d(24), 0)
            visibility = View.GONE
        }
        messageView.apply {
            textSize = 14f
            setTextColor(Ui.dim(dark))
            setLineSpacing(d(4).toFloat(), 1f)
            setPadding(d(24), d(10), d(24), 0)
            visibility = View.GONE
        }
        itemsBox.orientation = LinearLayout.VERTICAL
        itemsBox.setPadding(0, d(6), 0, d(4))
        itemsScroll.addView(itemsBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        itemsScroll.visibility = View.GONE
        actions.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(d(10), d(6), d(12), d(10))
            visibility = View.GONE
        }

        card.apply {
            orientation = LinearLayout.VERTICAL
            background = panel()
            clipToOutline = true
            // Taps on the card must not reach the backdrop underneath it.
            isClickable = true
            addView(titleView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(messageView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(itemsScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val width = min(
            ctx.resources.displayMetrics.widthPixels - d(48),
            d(400),
        )
        val backdrop = FrameLayout(ctx).apply {
            setPadding(d(24), d(24), d(24), d(24))
            isClickable = true
            setOnClickListener { cancel() }
            addView(card, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.CENTER))
        }
        setContentView(backdrop)
    }

    fun title(text: String?): CardDialog = apply {
        if (text.isNullOrEmpty()) return@apply
        titleView.text = text
        titleView.visibility = View.VISIBLE
    }

    fun message(text: String?): CardDialog = apply {
        if (text.isNullOrEmpty()) return@apply
        messageView.text = text
        messageView.visibility = View.VISIBLE
    }

    /** Radio-style list. [selected] draws the accent check on that row; -1 draws none. */
    fun items(labels: List<String>, selected: Int = -1, onPick: (Int) -> Unit): CardDialog = apply {
        labels.forEachIndexed { index, label ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = d(50)
                setPadding(d(22), d(8), d(20), d(8))
                foreground = Ui.rowRipple(context, dark)
                isClickable = true
                isFocusable = true
                // The row is the touch target, so it is also the thing that is announced:
                // the bare check glyph alone would read as "check mark".
                contentDescription = if (index == selected) "$label, selected" else label
                setOnClickListener {
                    dismiss()
                    onPick(index)
                }
            }
            row.addView(
                Ui.label(context, 15f, Ui.text(dark), label),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            if (index == selected) {
                row.addView(Ui.bold(context, 16f, Ui.accent(dark), "\u2713"))
            }
            itemsBox.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        itemsScroll.visibility = View.VISIBLE
    }

    /** A single-line field styled like the rest of the card; the caller reads it back. */
    fun input(initial: String, hint: String, numeric: Boolean): EditText {
        val edit = EditText(context).apply {
            textSize = 16f
            setTextColor(Ui.text(dark))
            setHintTextColor(Ui.dim(dark))
            includeFontPadding = false
            isSingleLine = true
            setText(initial)
            this.hint = hint
            inputType = if (numeric) {
                InputType.TYPE_CLASS_NUMBER
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            background = fieldBackground()
            setPadding(d(14), d(12), d(14), d(12))
            setSelectAllOnFocus(true)
        }
        val host = FrameLayout(context).apply {
            setPadding(d(24), d(14), d(24), d(4))
            addView(edit, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        card.addView(host, card.childCount - 1, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        field = edit
        return edit
    }

    fun positive(label: String, onClick: () -> Unit): CardDialog = apply {
        positive = label to onClick
    }

    fun negative(label: String, onClick: () -> Unit): CardDialog = apply {
        negative = label to onClick
    }

    override fun show() {
        buildActions()
        if (itemsScroll.visibility == View.VISIBLE) {
            // Long contents lists scroll instead of pushing the card off screen.
            itemsBox.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val cap = (context.resources.displayMetrics.heightPixels * 0.55f).toInt()
            itemsScroll.layoutParams = itemsScroll.layoutParams.apply {
                height = min(itemsBox.measuredHeight, cap)
            }
        }
        super.show()
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            setLayout(MATCH_PARENT, MATCH_PARENT)
        }
        field?.requestFocus()
    }

    private fun buildActions() {
        val neg = negative
        val pos = positive
        if (neg == null && pos == null) return
        if (neg != null) actions.addView(button(neg))
        if (pos != null) actions.addView(button(pos))
        actions.visibility = View.VISIBLE
    }

    private fun button(spec: Pair<String, () -> Unit>): TextView =
        TextView(context).apply {
            text = spec.first
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Ui.accent(dark))
            minWidth = d(72)
            setPadding(d(18), d(10), d(18), d(10))
            foreground = Ui.rowRipple(context, dark)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dismiss()
                spec.second()
            }
        }

    private fun panel(): Drawable {
        val fill = Ui.round(Ui.surface(dark), 26f, context)
        val stroke = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
            cornerRadius = d(26).toFloat()
            setStroke(maxOf(1, d(1)), Ui.outline(dark))
        }
        return LayerDrawable(arrayOf(fill, stroke))
    }

    private fun fieldBackground(): Drawable {
        val fill = Ui.round(Ui.bg(dark), 14f, context)
        val stroke = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
            cornerRadius = d(14).toFloat()
            setStroke(maxOf(1, d(1)), Ui.outline(dark))
        }
        return LayerDrawable(arrayOf(fill, stroke))
    }

    private fun d(v: Int) = Ui.dp(context, v)
}
