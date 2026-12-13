package io.herbert.leaf

/**
 * Every duration of the cold-start intro in one place, expressed as 0–1 progress so
 * the timing can be checked on the desktop JVM without Android.
 *
 * | window | what |
 * |---|---|
 * |    0–460 | leaf outline, stem to tip |
 * |  340–660 | centre vein |
 * |  560–900 | wordmark |
 * |  780–980 | one soft pulse on the leaf |
 * | 950–1200 | whole overlay fades out |
 */
object StartupTimeline {

    const val TOTAL: Long = 1200
    const val SKIP_FADE: Long = 120

    private const val OUTLINE_START = 0L
    private const val OUTLINE_END = 460L
    private const val VEIN_START = 340L
    private const val VEIN_END = 660L
    private const val WORD_START = 560L
    private const val WORD_END = 900L
    private const val PULSE_START = 780L
    private const val PULSE_END = 980L
    private const val FADE_START = 950L
    private const val FADE_END = 1200L

    /** How much of the leaf outline is drawn: 0 = nothing, 1 = complete. */
    fun outline(elapsed: Long): Float =
        progress(elapsed, OUTLINE_START, OUTLINE_END)

    /** How much of the centre vein is drawn. */
    fun vein(elapsed: Long): Float =
        progress(elapsed, VEIN_START, VEIN_END)

    /** Wordmark opacity. */
    fun word(elapsed: Long): Float =
        progress(elapsed, WORD_START, WORD_END)

    /** Scale for the leaf: 1 at rest, one soft swell in the middle of its window. */
    fun pulse(elapsed: Long): Float {
        val p = progress(elapsed, PULSE_START, PULSE_END)
        if (p <= 0f || p >= 1f) return 1f
        return 1f + 0.035f * kotlin.math.sin(Math.PI * p).toFloat()
    }

    /** Opacity of the whole intro. */
    fun overlayAlpha(elapsed: Long): Float =
        1f - progress(elapsed, FADE_START, FADE_END)

    fun done(elapsed: Long): Boolean = elapsed >= TOTAL

    /** A fresh, animated launch only: never on a recreate, never with animations off. */
    fun shouldPlay(fresh: Boolean, animatorsEnabled: Boolean): Boolean =
        fresh && animatorsEnabled

    private fun progress(elapsed: Long, start: Long, end: Long): Float {
        if (elapsed <= start) return 0f
        if (elapsed >= end) return 1f
        return (elapsed - start).toFloat() / (end - start).toFloat()
    }
}
