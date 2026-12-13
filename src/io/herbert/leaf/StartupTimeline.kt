package io.herbert.leaf

/**
 * Every duration of the cold-start intro in one place, expressed as 0–1 progress so
 * the timing can be checked on the desktop JVM without Android.
 *
 * | window | what |
 * |---|---|
 * |   0–330 | leaf outline, stem to tip |
 * | 240–470 | centre vein |
 * | 400–640 | wordmark |
 * | 560–700 | one soft pulse on the leaf |
 * | 680–850 | whole overlay fades out |
 */
object StartupTimeline {

    const val TOTAL: Long = 850
    const val SKIP_FADE: Long = 120

    private const val OUTLINE_START = 0L
    private const val OUTLINE_END = 330L
    private const val VEIN_START = 240L
    private const val VEIN_END = 470L
    private const val WORD_START = 400L
    private const val WORD_END = 640L
    private const val PULSE_START = 560L
    private const val PULSE_END = 700L
    private const val FADE_START = 680L
    private const val FADE_END = 850L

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
