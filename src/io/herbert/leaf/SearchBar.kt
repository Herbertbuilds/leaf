package io.herbert.leaf

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The reader's find bar: text field, match counter, previous/next and close. It owns the
 * debounce and the IME calls so the activity only has to answer [onQuery] with a result
 * count and move the reader's current match.
 */
class SearchBar(
    private val activity: Activity,
    private val dark: Boolean,
    private val onQuery: (String) -> Unit,
    private val onNext: (Boolean) -> Unit,
    private val onClose: () -> Unit,
) : LinearLayout(activity) {

    private val field: EditText
    private val count: TextView
    private val buttons = ArrayList<TextView>()
    private val delay = Handler(Looper.getMainLooper())

    private val runSearch = Runnable {
        onQuery(field.text?.toString().orEmpty())
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Ui.surface(dark))
        setPadding(Ui.dp(activity, 12), Ui.dp(activity, 2), Ui.dp(activity, 6), Ui.dp(activity, 2))
        visibility = GONE

        field = EditText(activity).apply {
            hint = "Search"
            textSize = 15f
            setSingleLine(true)
            background = null
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(Ui.text(dark))
            setHintTextColor(Ui.dim(dark))
            setPadding(0, Ui.dp(activity, 6), Ui.dp(activity, 8), Ui.dp(activity, 6))
        }

        count = TextView(activity).apply {
            textSize = 12f
            setTextColor(Ui.dim(dark))
            setPadding(Ui.dp(activity, 4), 0, Ui.dp(activity, 8), 0)
            minWidth = Ui.dp(activity, 44)
            gravity = Gravity.CENTER
        }

        val prev = button("\u2039", "Previous match") { onNext(false) }
        val next = button("\u203a", "Next match") { onNext(true) }
        val close = button("\u2715", "Close search") { onClose() }

        addView(field, LayoutParams(0, WRAP_CONTENT, 1f))
        addView(count, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        // 48 dp targets, per Material touch-target guidance.
        addView(prev, LayoutParams(Ui.dp(activity, 48), Ui.dp(activity, 48)))
        addView(next, LayoutParams(Ui.dp(activity, 48), Ui.dp(activity, 48)))
        addView(close, LayoutParams(Ui.dp(activity, 48), Ui.dp(activity, 48)))

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                delay.removeCallbacks(runSearch)
                delay.postDelayed(runSearch, 220)
            }
        })

        field.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                delay.removeCallbacks(runSearch)
                runSearch.run()
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    val isOpen: Boolean get() = visibility == View.VISIBLE

    fun open() {
        visibility = VISIBLE
        field.requestFocus()
        field.setSelection(field.text.length)
        // The bar was GONE a moment ago; post so the IME can attach to a laid-out view.
        field.post {
            val imm = activity.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Clears the UI without calling [onClose]; the activity decides what closing means. */
    fun close() {
        delay.removeCallbacks(runSearch)
        visibility = GONE
        field.setText("")
        // setText schedules a query through the watcher; cancel it after the clear.
        delay.removeCallbacks(runSearch)
        count.text = ""
    }

    fun report(current: Int, total: Int) {
        count.text = if (total <= 0) "0" else "$current/$total"
    }

    fun hideKeyboard() {
        val imm = activity.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
    }

    fun setDark(dark: Boolean) {
        setBackgroundColor(Ui.surface(dark))
        field.setTextColor(Ui.text(dark))
        field.setHintTextColor(Ui.dim(dark))
        count.setTextColor(Ui.dim(dark))
        for (b in buttons) b.setTextColor(Ui.text(dark))
    }

    private fun button(glyph: String, label: String, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = glyph
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Ui.text(dark))
            background = Ui.round(android.graphics.Color.TRANSPARENT, 24f, activity)
            foreground = Ui.borderlessRipple(activity, dark)
            isClickable = true
            isFocusable = true
            contentDescription = label
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { onClick() }
            buttons.add(this)
        }
}
