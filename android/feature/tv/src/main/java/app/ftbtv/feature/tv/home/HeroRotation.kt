package app.ftbtv.feature.tv.home

import app.ftbtv.core.model.Card

/**
 * Home hero logic (pure, unit-tested).
 *
 * - The hero carousel advances every [intervalMs] while the hero is what's on screen (focus on the hero buttons or not
 *   yet in the rows). Any key press on the hero restarts the timer, so it never flips while the user is reading or
 *   about to press Play.
 * - Once focus is "in" the rows, the rotation pauses and the hero area shows the focused card instead,
 *   after a short debounce so fast scrolling doesn't thrash the backdrop.
 */
class HeroRotation(val size: Int, val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    fun next(index: Int): Int = if (size <= 0) 0 else (index + 1).mod(size)
    fun previous(index: Int): Int = if (size <= 0) 0 else (index - 1).mod(size)

    /** True if the carousel should advance now. */
    fun shouldAdvance(heroActive: Boolean, msSinceLastChangeOrInput: Long): Boolean =
        size > 1 && heroActive && msSinceLastChangeOrInput >= intervalMs

    companion object {
        const val DEFAULT_INTERVAL_MS = 8_000L

        /** Delay before a focused row card takes over the hero/backdrop. */
        const val FOCUS_DEBOUNCE_MS = 300L

        /**
         * What the hero area shows: the focused row card when focus is in the rows, otherwise the current hero item.
         * Falls back to the first row card when there is no hero at all.
         */
        fun displayed(hero: List<Card>, heroIndex: Int, focusedCard: Card?, focusInRows: Boolean, fallback: Card?): Card? =
            if (focusInRows && focusedCard != null) focusedCard
            else hero.getOrNull(heroIndex.coerceAtLeast(0)) ?: hero.firstOrNull() ?: focusedCard ?: fallback
    }
}
