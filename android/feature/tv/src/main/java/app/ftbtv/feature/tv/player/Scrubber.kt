package app.ftbtv.feature.tv.player

/**
 * D-pad scrubbing with acceleration (pure, unit-tested).
 *
 * Each Left/Right press moves a *pending* target by [stepMs]; holding the key (auto-repeat) speeds up: 10 s steps
 * for the first presses, then 30 s, 60 s and 2 min. The player seeks once, when the user stops ([commit]), instead
 * of on every key repeat, which keeps seeking cheap on a slow network/CDN.
 */
class Scrubber {
    /** Pending target position, or null when not scrubbing. */
    var targetMs: Long? = null
        private set

    val isScrubbing: Boolean get() = targetMs != null

    /**
     * Applies one key event. [direction] is -1 (left/rewind) or +1 (right/forward); [repeatCount] is the key's
     * auto-repeat count (0 for a fresh press). Returns the new target.
     */
    fun step(direction: Int, repeatCount: Int, currentMs: Long, durationMs: Long): Long {
        val base = targetMs ?: currentMs
        val raw = base + direction * stepMs(repeatCount)
        val max = if (durationMs > 0) (durationMs - END_GUARD_MS).coerceAtLeast(0) else Long.MAX_VALUE
        val t = raw.coerceIn(0, max)
        targetMs = t
        return t
    }

    /** Ends scrubbing and returns the position to seek to (null if nothing pending). */
    fun commit(): Long? = targetMs.also { targetMs = null }

    fun cancel() {
        targetMs = null
    }

    companion object {
        const val COMMIT_DELAY_MS = 650L
        private const val END_GUARD_MS = 2_000L

        fun stepMs(repeatCount: Int): Long = when {
            repeatCount < 6 -> 10_000L
            repeatCount < 16 -> 30_000L
            repeatCount < 30 -> 60_000L
            else -> 120_000L
        }
    }
}
