package io.herbert.leaf

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.TextView

/** Palette and the handful of view factories the two activities share. */
object Ui {

    // Fallback literals, used only before a Context has been bound. The real palette
    // lives in res/values/colors.xml, named by Material 3 role; keep the two in step.
    val DARK_BG = 0xFF0F1214.toInt()
    val DARK_SURFACE = 0xFF161A1D.toInt()
    val DARK_TEXT = 0xFFE8EAED.toInt()
    val DARK_DIM = 0xFF8B9297.toInt()
    val DARK_ACCENT = 0xFF66D9A8.toInt()
    val DARK_ON_ACCENT = 0xFF062018.toInt()
    val DARK_OUTLINE = 0x14FFFFFF
    val DARK_HIT_BG = 0xFF3C5A4C.toInt()

    val LIGHT_BG = 0xFFFBFAF7.toInt()
    val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
    val LIGHT_TEXT = 0xFF1B1B1B.toInt()
    val LIGHT_DIM = 0xFF5F6368.toInt()
    val LIGHT_ACCENT = 0xFF0F7B5F.toInt()
    val LIGHT_ON_ACCENT = 0xFFFFFFFF.toInt()
    val LIGHT_OUTLINE = 0x0F000000
    val LIGHT_HIT_BG = 0xFFFFE9A3.toInt()

    @Volatile
    private var appContext: Context? = null

    /**
     * Remember an application context so the role accessors below can resolve
     * res/values/colors.xml. Bound from [systemBars] (called first in every
     * activity) and from [dp] as a safety net; the accessors keep returning the
     * fallback literals until then.
     */
    fun bind(ctx: Context) {
        appContext = ctx.applicationContext
    }

    private fun role(darkRes: Int, lightRes: Int, darkFallback: Int, lightFallback: Int, dark: Boolean): Int {
        val ctx = appContext ?: return if (dark) darkFallback else lightFallback
        return ctx.getColor(if (dark) darkRes else lightRes)
    }

    fun dp(ctx: Context, v: Int): Int {
        bind(ctx)
        return Math.round(v * ctx.resources.displayMetrics.density)
    }

    /**
     * Dialog and popup colours come from the window theme, not from the colours this app
     * paints by hand. The activity theme is Material (dark), so a light-theme reader would
     * otherwise still get dark dialogs; these wrappers pick the matching platform theme.
     */
    fun dialogTheme(dark: Boolean): Int =
        if (dark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert

    fun dialogContext(ctx: Context, dark: Boolean): Context =
        ContextThemeWrapper(ctx, dialogTheme(dark))

    /**
     * The one way dialogs are built: themed context plus the matching platform
     * Material dialog theme, so a light reader never gets a dark dialog (or the
     * other way round). Platform M3 dialog themes need a library this app
     * deliberately does not ship; the themed M2 platform dialog is the closest
     * zero-dependency equivalent.
     */
    fun dialogBuilder(ctx: Context, dark: Boolean): AlertDialog.Builder {
        bind(ctx)
        return AlertDialog.Builder(dialogContext(ctx, dark), dialogTheme(dark))
    }

    /** For widgets the platform styles itself, such as a PopupMenu's item list. */
    fun chromeContext(ctx: Context, dark: Boolean): Context =
        ContextThemeWrapper(ctx, if (dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light)

    /** Background behind the current text-search hit. Kept muted so the text stays readable. */
    fun hitBg(dark: Boolean) =
        role(R.color.leaf_search_hit_dark, R.color.leaf_search_hit_light, DARK_HIT_BG, LIGHT_HIT_BG, dark)

    // Material 3 roles: background, surface, onSurface, onSurfaceVariant, primary,
    // onPrimary, outline. Short names kept so existing call sites stay readable.
    fun bg(dark: Boolean) =
        role(R.color.leaf_background_dark, R.color.leaf_background_light, DARK_BG, LIGHT_BG, dark)

    fun surface(dark: Boolean) =
        role(R.color.leaf_surface_dark, R.color.leaf_surface_light, DARK_SURFACE, LIGHT_SURFACE, dark)

    fun text(dark: Boolean) =
        role(R.color.leaf_on_surface_dark, R.color.leaf_on_surface_light, DARK_TEXT, LIGHT_TEXT, dark)

    fun dim(dark: Boolean) =
        role(
            R.color.leaf_on_surface_variant_dark, R.color.leaf_on_surface_variant_light,
            DARK_DIM, LIGHT_DIM, dark,
        )

    fun accent(dark: Boolean) =
        role(R.color.leaf_primary_dark, R.color.leaf_primary_light, DARK_ACCENT, LIGHT_ACCENT, dark)

    /** Text/icon colour drawn on an [accent] fill. */
    fun onPrimary(dark: Boolean) =
        role(R.color.leaf_on_primary_dark, R.color.leaf_on_primary_light, DARK_ON_ACCENT, LIGHT_ON_ACCENT, dark)

    /** Translucent hairline for card strokes and dividers. */
    fun outline(dark: Boolean) =
        role(R.color.leaf_outline_dark, R.color.leaf_outline_light, DARK_OUTLINE, LIGHT_OUTLINE, dark)

    fun round(color: Int, radiusDp: Float, ctx: Context): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        }

    /**
     * Ripple colour from the platform theme (colorControlHighlight) so touch feedback
     * follows the light/dark chrome instead of a hardcoded alpha. The resolved
     * alpha is floored at ~30%: under the platform Material theme it resolves
     * near-invisible on device (presses showed no feedback at all), so a bare
     * pass-through is not enough. Falls back to translucent white/black when
     * the attribute cannot be resolved.
     */
    fun rippleColor(ctx: Context, dark: Boolean): Int {
        val out = TypedValue()
        val themed = chromeContext(ctx, dark)
        return if (themed.theme.resolveAttribute(android.R.attr.colorControlHighlight, out, true)) {
            val resolved = out.data
            val alpha = resolved ushr 24
            if (alpha >= 0x4D) resolved else (resolved and 0x00FFFFFF) or (0x4D shl 24)
        } else {
            if (dark) 0x33FFFFFF else 0x33000000
        }
    }

    /**
     * Rounded filled button background with a bounded ripple inside the same corners.
     * A plain foreground ripple would spill square over the rounded fill.
     */
    /**
     * Platform ripple drawables, resolved from theme attributes. An attr id is
     * NOT a resource id: passing android.R.attr.* to getDrawable() crashes with
     * Resources.NotFoundException, so resolution must go through the theme.
     */
    fun selectableItemBackground(ctx: Context, dark: Boolean): Drawable? =
        resolveAttrDrawable(ctx, dark, android.R.attr.selectableItemBackground)

    fun borderlessRipple(ctx: Context, dark: Boolean): Drawable? =
        resolveAttrDrawable(ctx, dark, android.R.attr.selectableItemBackgroundBorderless)

    private fun resolveAttrDrawable(ctx: Context, dark: Boolean, attr: Int): Drawable? {
        val out = TypedValue()
        val themed = chromeContext(ctx, dark)
        return if (themed.theme.resolveAttribute(attr, out, true)) {
            themed.getDrawable(out.resourceId)
        } else {
            null
        }
    }

    fun rippleRound(color: Int, radiusDp: Float, ctx: Context, dark: Boolean): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
            cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        }
        return RippleDrawable(
            ColorStateList.valueOf(rippleColor(ctx, dark)),
            round(color, radiusDp, ctx),
            mask,
        )
    }

    /** Keeps the status bar in step with the reader theme, with the right icon tint. */
    @Suppress("DEPRECATION")
    fun systemBars(activity: Activity, dark: Boolean) {
        bind(activity)
        val w = activity.window
        w.statusBarColor = surface(dark)
        w.navigationBarColor = bg(dark)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            w.isStatusBarContrastEnforced = false
            w.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // Go through decorView: on newer releases Window.getInsetsController()
            // dereferences the decor view, which does not exist until the window has
            // one. Touching decorView first creates it and keeps onCreate crash-free.
            w.decorView.windowInsetsController
                ?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
        } else {
            var flags = w.decorView.systemUiVisibility
            flags = if (dark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.decorView.systemUiVisibility = flags
        }
    }

    /**
     * From Android 15 (targetSdk 35) the system draws the app edge to edge. Pad the
     * root column by the status bar on top and the navigation bar at the bottom so the
     * fixed-height toolbar and the page controls sit inside the safe area. Padding the
     * root (not the toolbar) keeps the toolbar's own height intact.
     */
    fun insets(activity: Activity, root: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        activity.window.setDecorFitsSystemWindows(false)
        val baseTop = root.paddingTop
        val baseBottom = root.paddingBottom
        root.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            ins
        }
    }

    fun label(ctx: Context, sizeSp: Float, color: Int, text: String = ""): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            includeFontPadding = false
        }

    fun bold(ctx: Context, sizeSp: Float, color: Int, text: String = ""): TextView =
        label(ctx, sizeSp, color, text).apply {
            // Use platform default bold instead of a hardcoded family so the app
            // follows Material type scale and the user's font scale.
            setTypeface(Typeface.DEFAULT_BOLD)
        }

    /** Transparent, used for list backgrounds. */
    val COLOR_NONE = Color.TRANSPARENT
}
