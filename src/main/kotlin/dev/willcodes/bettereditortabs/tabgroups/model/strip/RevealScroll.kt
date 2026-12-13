package dev.willcodes.bettereditortabs.tabgroups.model.strip

/**
 * How far to scroll a strip so that what the user is looking at comes into view (a group's header and one of its tabs, the first
 * and the last of some tabs). Pure: positions along the strip's main axis, in the strip component's coordinates as the current
 * scroll offset lays them out (a span before the visible part has a negative or small start, one after it a start past the end).
 */
object RevealScroll {
    /** A stretch [start, end) along the strip. */
    class Span(val start: Int, val end: Int) {
        val length: Int get() = end - start
    }

    /**
     * The scroll step (added to the layout's scroll offset: positive moves the content toward the strip's start) that brings
     * [primary] and [secondary] into the visible part [visibleStart, visibleEnd): both, and everything between them, if that fits;
     * if it does not, [primary] alone. A null [secondary] is not asked for. 0 if what is asked for is in view already, or nothing is.
     * The step only goes as far as needed: a span before the visible part ends up at its start, one after it at its end (a span
     * longer than the visible part is shown from its start).
     */
    fun step(primary: Span?, secondary: Span?, visibleStart: Int, visibleEnd: Int): Int {
        val width = visibleEnd - visibleStart
        if (width <= 0 || primary == null) return 0
        val both = secondary?.let { Span(minOf(primary.start, it.start), maxOf(primary.end, it.end)) }
        val wanted = if (both != null && both.length <= width) both else primary
        return when {
            wanted.start < visibleStart -> wanted.start - visibleStart
            wanted.end > visibleEnd -> minOf(wanted.end - visibleEnd, wanted.start - visibleStart)
            else -> 0
        }
    }
}
