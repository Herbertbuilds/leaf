package io.herbert.leaf

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View

/**
 * The leaf mark drawing itself over the already-built home screen, then fading out.
 * Purely decorative: it never delays the list underneath and a tap leaves early.
 *
 * Geometry is the launcher icon's 108-unit artwork, scaled so the mark is 120 dp tall.
 */
class StartupView(ctx: Context, private val dark: Boolean) : View(ctx) {

    private val accent = Ui.accent(dark)
    private val bg = Ui.bg(dark)

    private val unit = Ui.dp(ctx, 120) / 60f

    // Stem from its base, then the leaf outline: right side up to the tip, left side down.
    private val mark = Path().apply {
        moveTo(54f, 92f)
        lineTo(54f, 83f)
        cubicTo(62f, 83f, 69f, 79f, 71f, 68f)
        cubicTo(73f, 55f, 66f, 42f, 54f, 32f)
        cubicTo(42f, 42f, 35f, 55f, 37f, 68f)
        cubicTo(39f, 79f, 46f, 83f, 54f, 83f)
    }
    private val vein = Path().apply {
        moveTo(54f, 36f)
        lineTo(54f, 80f)
    }
    private val markMeasure = PathMeasure(mark, false)
    private val veinMeasure = PathMeasure(vein, false)
    private val markLength = markMeasure.length
    private val veinLength = veinMeasure.length
    private val segment = Path()

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = accent
        strokeWidth = 3.5f * unit
    }
    private val veinStroke = Paint(stroke).apply { strokeWidth = 2.6f * unit }

    private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.text(dark)
        typeface = Typeface.DEFAULT_BOLD
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 20f, ctx.resources.displayMetrics
        )
    }
    private val spacing = word.textSize * 0.22f
    private val glyphs = "LEAF"

    private var started = false
    private var finished = false
    private var skipping = false
    private var onDone: (() -> Unit)? = null
    private var startMs = 0L

    private val animator = ValueAnimator.ofFloat(0f, StartupTimeline.TOTAL.toFloat()).apply {
        duration = StartupTimeline.TOTAL
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = complete()
        })
    }

    init {
        // The overlay is scenery: it must not take focus from the home screen behind it.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = true
        setOnClickListener { skip() }
    }

    fun start(onDone: () -> Unit) {
        if (started) return
        started = true
        this.onDone = onDone
        startMs = SystemClock.uptimeMillis()
        animator.start()
    }

    /** Jump to the fade-out; used when the surface is tapped. */
    fun skip() {
        if (!started || finished || skipping) return
        skipping = true
        animator.removeAllListeners()
        animator.cancel()
        animate().alpha(0f).setDuration(StartupTimeline.SKIP_FADE).withEndAction { complete() }
    }

    private fun complete() {
        if (finished) return
        finished = true
        animator.cancel()
        animate().cancel()
        onDone?.invoke()
    }

    private fun elapsed(): Long = SystemClock.uptimeMillis() - startMs

    override fun onDetachedFromWindow() {
        animator.cancel()
        animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val t = elapsed()
        val alpha = StartupTimeline.overlayAlpha(t)
        if (alpha <= 0f) return

        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255).toInt())
        canvas.drawColor(bg)

        val cx = width / 2f
        // Lift the lockup a little so the wordmark sits optically centred with the mark.
        val cy = height / 2f - Ui.dp(context, 20)

        // The mark, in icon units, with the pulse applied around its centre.
        canvas.save()
        canvas.translate(cx, cy)
        val pulse = StartupTimeline.pulse(t)
        if (pulse != 1f) canvas.scale(pulse, pulse)
        canvas.scale(unit, unit)
        canvas.translate(-54f, -62f)
        drawReveal(canvas, mark, markMeasure, markLength, StartupTimeline.outline(t), stroke)
        drawReveal(canvas, vein, veinMeasure, veinLength, StartupTimeline.vein(t), veinStroke)
        canvas.restore()

        drawWord(canvas, cx, cy, StartupTimeline.word(t))
        canvas.restoreToCount(layer)
    }

    private fun drawReveal(
        canvas: Canvas,
        path: Path,
        measure: PathMeasure,
        length: Float,
        progress: Float,
        paint: Paint,
    ) {
        if (progress <= 0f) return
        if (progress >= 1f) {
            canvas.drawPath(path, paint)
            return
        }
        segment.reset()
        measure.getSegment(0f, length * progress, segment, true)
        canvas.drawPath(segment, paint)
    }

    private fun drawWord(canvas: Canvas, cx: Float, cy: Float, progress: Float) {
        if (progress <= 0f) return
        var width = spacing * (glyphs.length - 1)
        for (ch in glyphs) width += word.measureText(ch.toString())

        val alpha = (progress * 255).toInt()
        val baseline = cy + Ui.dp(context, 92) + (1f - progress) * Ui.dp(context, 7)
        word.alpha = alpha
        var x = cx - width / 2f
        for (ch in glyphs) {
            val s = ch.toString()
            canvas.drawText(s, x, baseline, word)
            x += word.measureText(s) + spacing
        }
    }
}
