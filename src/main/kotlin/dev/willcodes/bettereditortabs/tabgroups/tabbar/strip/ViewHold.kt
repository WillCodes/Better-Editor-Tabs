package dev.willcodes.bettereditortabs.tabgroups.tabbar.strip

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.tabs.JBTabsPosition
import com.intellij.ui.tabs.TabInfo
import com.intellij.ui.tabs.impl.JBEditorTabs
import com.intellij.ui.tabs.impl.LayoutPassInfo
import com.intellij.ui.tabs.impl.TabLabel
import com.intellij.ui.tabs.impl.TabLayout
import dev.willcodes.bettereditortabs.tabgroups.model.strip.AutoScroll
import dev.willcodes.bettereditortabs.tabgroups.model.strip.RevealScroll
import dev.willcodes.bettereditortabs.tabgroups.tabbar.ViewTarget
import dev.willcodes.bettereditortabs.tabgroups.tabbar.platform.PlatformInternals
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.JScrollBar
import javax.swing.SwingUtilities

private val LOG = logger<ViewHold>()

/**
 * Keeps what the user is looking at in a strip that is longer than its window in view after a group command, without selecting
 * anything: a group's header and a tab just put into it, the tabs of a group that was ungrouped, or the place of a group whose tabs
 * closed ([ViewTarget]).
 *
 * Scrolling once is not enough: the platform scrolls a scrollable strip back to the *selected* tab on every layout pass unless it
 * believes the mouse is inside the tab area (`ScrollableSingleRowLayout.doScrollToSelectedTab`, called from `recomputeToLayout`, and
 * `ScrollableMultiRowLayout.layoutTable`; see [PlatformInternals.setMouseInsideTabsArea]), and is not "recently active". Such passes
 * keep coming while the pointer is outside the strip (in a popup, a menu, a dialog): every change of the scroll offset in `doLayout`
 * goes through the scroll bar model (`updateScrollBarModel`), whose listener (`updateTabsOffsetFromScrollBar`) marks the strip
 * "recently active" and lays it out again two seconds later with that mark gone (`JBTabsImpl.ScrollBarActivityTracker`); the
 * pointer leaving the strip does the same; and a popup or dialog that takes or gives back the focus makes the editor tabs clear
 * the mark and lay out again at once (`EditorTabs.checkActive` → `resetScrollBarActivity`). Every one of these is an ordinary
 * `revalidate`, so it ends in `validateTree` of the tab component and the layout hook runs right after the platform's `doLayout`,
 * before anything is painted. So the target stays *held*: after every layout pass ([afterLayout]) the strip is put back.
 *
 * Put back *exactly*: once the target is in view, the place where it stands is remembered, and a pass that moved it is undone by
 * moving it back to that place, so the user sees no movement at all. Only a target that is not in view (a tab put into a group
 * far from the visible part, a strip whose content changed) is brought in with the smallest step, and its new place is remembered.
 * The first pass after [keep] starts from the scroll position taken at [keep], so a pass that ran in between does not count.
 * Laying out again for that runs with the "mouse inside" flag set, so that pass does not scroll back itself; the flag gets its own
 * value back right after.
 *
 * The hold ends when the selected tab changes (the platform's own rule, show the selected tab, applies again: also when the command
 * closed the selected tab; a selection that comes back within the same event is not a change), when the user scrolls the strip
 * (a wheel event over it, a press or drag on its scroll bar or a drag in it; seen from the events themselves, not guessed from
 * the offset, which also changes when the strip gets shorter or longer), when a drag starts, when nothing of the target is left in
 * the strip, or when another target is held. Why a hold ended is logged at debug level.
 *
 * Positions are where the labels are drawn, after the hook has opened a side strip's pill rows ([VerticalRows]); in a Top / Bottom
 * strip a header's space is a border inset of its host label, in a side strip the pill's row in front of the label is added. A
 * label behind the visible part has no bounds (the layout stops at the label that does not fit); its place is worked out from the
 * last laid-out label and the preferred lengths in between, and checked against the real one after the next pass (a side strip's
 * rows in between are not counted in that estimate, so it may take another step).
 *
 * Wraps `JBTabsImpl.effectiveLayout` and `isMouseInsideTabsArea` (reflection, [PlatformInternals]), `TabLayout.scroll` /
 * `getScrollOffset` / `isScrollable`, `JBTabsImpl.lastLayoutPass` (`moreRect`, `entryPointRect`, `headerRectangle`, `rowCount`,
 * `requiredLength`, `scrollExtent`), `headerFitSize`, `tabHGap`, `JBTabsImpl.doLayout`, an AWT event listener. EDT only.
 */
internal class ViewHold(
    private val tabs: JBEditorTabs,
    private val alive: () -> Boolean,
    private val layout: PillLayout,
    /** Where a group's pill is, as the labels are placed now (in a side strip, the row above its host label); null if it has none. */
    private val pillRect: (String) -> Rectangle?,
    /** A drag of ours or of the platform runs on this strip: nothing is held then. */
    private val dragging: () -> Boolean,
) {
    private class Hold(val target: ViewTarget, val selected: VirtualFile?, place: Int) {
        /** Where the target's reference label started when it was last in view (along the strip); null before the first bring. */
        var anchor: Int? = null

        /** The scroll offset the strip was left at by the last [bring] (at first: when the hold was made). */
        var lastOffset = place

        /** A pass saw another selected tab; whether it stays is decided once the current event is over. */
        var selectionCheck = false
    }

    /** Where the target is in the strip as laid out now. [reference] is the label whose place is kept. */
    private class Spans(val primary: RevealScroll.Span?, val secondary: RevealScroll.Span?, val reference: RevealScroll.Span?, val end: Int)

    private var hold: Hold? = null
    private var bringing = false
    private var userScrollListener: AWTEventListener? = null

    /** What the strip holds in view, null if nothing (tests). */
    internal val held: ViewTarget? get() = hold?.target

    /**
     * Brings [target] into view and holds it there (see the class comment). The selected tab and the scroll position are taken now,
     * so call it before a command that may close the selected tab. Runs in the next layout pass of the strip, which this call starts
     * if the strip is showing.
     */
    fun keep(target: ViewTarget) {
        if (!alive()) return
        hold = Hold(target, StripReader.selectedFile(tabs), PlatformInternals.tabLayout(tabs)?.scrollOffset ?: 0)
        LOG.debug { "hold ${describe(target)} at offset ${hold?.lastOffset}" }
        listenForUserScroll()
        tabs.component.invalidate()
        tabs.component.revalidate()
        if (tabs.component.isShowing) tabs.component.validate()
    }

    /** The strip is going away. */
    fun dispose() = end("disposed")

    /** Lets go of what is held (the strip's groups are being replaced); the scroll position stays where it is. */
    fun release() {
        if (hold != null) end("released")
    }

    /**
     * Called by the layout hook after every platform layout pass, once the labels are where they are drawn (pill space reserved, side
     * strip rows opened). [relayout] lays the strip out again the same way: the platform's `doLayout` and what the hook does to the
     * labels after it.
     */
    fun afterLayout(relayout: () -> Unit) {
        val h = hold ?: return
        if (bringing) return
        when {
            !alive() -> return end("strip disposed")
            dragging() -> return end("a drag started")
            tabs.isHideTabs -> return end("the strip is hidden")
        }
        if (StripReader.selectedFile(tabs) != h.selected) checkSelectionLater(h)
        val tabLayout = PlatformInternals.tabLayout(tabs) ?: return end("no layout")
        if (!tabLayout.isScrollable) return end("the strip does not scroll")
        bring(h, tabLayout, relayout)
    }

    /**
     * The selected tab differs from the one the hold was made with. Closing tabs may make the strip report another one for a moment,
     * so the hold ends only if it is still different once the current event is over; meanwhile it keeps holding.
     */
    private fun checkSelectionLater(h: Hold) {
        if (h.selectionCheck) return
        h.selectionCheck = true
        ApplicationManager.getApplication().invokeLater {
            if (hold !== h) return@invokeLater
            h.selectionCheck = false
            if (!alive() || StripReader.selectedFile(tabs) == h.selected) return@invokeLater
            end("the selected tab changed")
            // the platform shows the newly selected tab in the next pass
            tabs.component.revalidate()
            tabs.component.repaint()
        }
    }

    private fun bring(h: Hold, tabLayout: TabLayout, relayout: () -> Unit) {
        bringing = true
        try {
            // first back to the remembered place; then, only if the target is not in view there, the smallest step
            var restoring = true
            repeat(MAX_STEPS) {
                val pass = tabs.lastLayoutPass ?: return
                val spans = spansFor(h.target, pass) ?: return end("nothing of ${describe(h.target)} is left in the strip")
                val ref = spans.reference
                val anchor = h.anchor
                val step = when {
                    !restoring -> RevealScroll.step(spans.primary, spans.secondary, 0, spans.end)
                    anchor != null && ref != null -> ref.start - anchor
                    else -> h.lastOffset - tabLayout.scrollOffset
                }
                if (step == 0 || !scrollBy(step, tabLayout, pass)) {
                    if (restoring) {
                        restoring = false
                        return@repeat
                    }
                    // in view (or as close as the strip allows): this is the place to keep
                    ref?.let { h.anchor = it.start }
                    return
                }
                layOutAgain(relayout)
            }
        }
        finally {
            h.lastOffset = tabLayout.scrollOffset
            bringing = false
        }
    }

    /** Scrolls by [step]; false if the offset did not change (the strip's end or start). */
    private fun scrollBy(step: Int, tabLayout: TabLayout, pass: LayoutPassInfo): Boolean {
        val before = tabLayout.scrollOffset
        val move = if (PlatformInternals.layoutClampsOffset(tabLayout)) step
        else AutoScroll.clampedStep(before, step, pass.requiredLength, pass.scrollExtent)
        if (move != 0) tabLayout.scroll(move)
        if (tabLayout.scrollOffset == before) return false
        LOG.debug { "held view: offset $before -> ${tabLayout.scrollOffset}" }
        return true
    }

    /** The platform lays the strip out with the new offset; with "mouse inside" set, it does not scroll back to the selected tab. */
    private fun layOutAgain(relayout: () -> Unit) {
        val before = PlatformInternals.mouseInsideTabsArea(tabs)
        if (before == false) PlatformInternals.setMouseInsideTabsArea(tabs, true)
        try {
            relayout()
        }
        finally {
            if (before == false) PlatformInternals.setMouseInsideTabsArea(tabs, false)
        }
    }

    private fun end(why: String) {
        val h = hold ?: return
        LOG.debug { "hold of ${describe(h.target)} ended: $why" }
        hold = null
        userScrollListener?.let { Toolkit.getDefaultToolkit().removeAWTEventListener(it) }
        userScrollListener = null
    }

    // ---- the user's own scrolling ------------------------------------------------------------------------------------------

    private fun listenForUserScroll() {
        if (userScrollListener != null) return
        val listener = AWTEventListener { e -> if (hold != null && isUserScroll(e)) end("the user scrolled the strip (${e.paramString()})") }
        userScrollListener = listener
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_WHEEL_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)
    }

    /** A wheel event over the strip, a press on its scroll bar, or a drag that starts in the strip (the thumb, our own drags). */
    internal fun isUserScroll(e: AWTEvent): Boolean {
        val source = (e as? MouseEvent)?.component ?: return false
        if (!SwingUtilities.isDescendingFrom(source, tabs.component)) return false
        return when {
            e is MouseWheelEvent -> true
            e.id == MouseEvent.MOUSE_DRAGGED -> true
            e.id == MouseEvent.MOUSE_PRESSED -> onScrollBar(source)
            else -> false
        }
    }

    private fun onScrollBar(c: Component): Boolean = c is JScrollBar || SwingUtilities.getAncestorOfClass(JScrollBar::class.java, c) != null

    // ---- where the target is -----------------------------------------------------------------------------------------------

    /** Where [target] is in the strip as last laid out; null if nothing of it is left in the strip. */
    private fun spansFor(target: ViewTarget, pass: LayoutPassInfo): Spans? {
        val horizontal = tabs.isHorizontalTabs
        // With a separate pinned row only the unpinned row scrolls, and pinned tabs are never group members.
        val row = tabs.getVisibleInfos().filter { pass.rowCount <= 1 || !it.isPinned }
        val labels = row.mapNotNull { info -> tabs.getTabLabel(info)?.let { info to it } }
        // The row starts at the component's edge; a label scrolled out in front of it is laid out at a negative position.
        val end = visibleEnd(pass, labels, horizontal)
        return when (target) {
            is ViewTarget.Group -> {
                val assignment = layout.assignments.firstOrNull { it.header.groupId == target.groupId } ?: return null
                val host = assignment.label
                val hostSpan = host?.let { spanOf(it, labels, horizontal) }
                val header = hostSpan?.let { span ->
                    // in a side strip the pill has a row of its own in front of its host label
                    val pill = pillRect(target.groupId)?.takeIf { !it.isEmpty && !host.bounds.isEmpty }
                    if (pill == null) span
                    else RevealScroll.Span(minOf(span.start, start(pill, horizontal)), maxOf(span.end, start(pill, horizontal) + length(pill, horizontal)))
                }
                val tab = target.file?.let { file -> labels.firstOrNull { it.first.`object` == file } }?.let { spanOf(it.second, labels, horizontal) }
                // a pill in the empty strip is always in view: nothing to scroll to, but the place is still kept
                Spans(tab ?: header, if (tab != null) header else null, hostSpan ?: tab, end)
            }
            is ViewTarget.Tabs -> {
                val wanted = target.files.toHashSet()
                val members = labels.filter { it.first.`object` in wanted }
                if (members.isEmpty()) {
                    // tabs of a collapsed group are hidden for a moment before an ungroup shows them; only closed tabs are gone
                    return if (StripReader.allFiles(tabs).any { it in wanted }) Spans(null, null, null, end) else null
                }
                val first = spanOf(members.first().second, labels, horizontal)
                Spans(first, spanOf(members.last().second, labels, horizontal), first, end)
            }
            ViewTarget.CurrentPlace -> Spans(null, null, null, end)
        }
    }

    /** Where [label] is along the strip (its whole preferred length, also for the label cut at the end), or null if it cannot be told. */
    private fun spanOf(label: TabLabel, labels: List<Pair<TabInfo, TabLabel>>, horizontal: Boolean): RevealScroll.Span? {
        val bounds = label.bounds
        if (!bounds.isEmpty) return RevealScroll.Span(start(bounds, horizontal), start(bounds, horizontal) + lengthOf(label, horizontal))
        val index = labels.indexOfFirst { it.second === label }
        if (index < 0) return null
        val last = (index - 1 downTo 0).firstOrNull { !labels[it].second.bounds.isEmpty } ?: return null
        val gap = tabs.tabHGap
        var position = start(labels[last].second.bounds, horizontal) + lengthOf(labels[last].second, horizontal) + gap
        for (i in last + 1 until index) position += lengthOf(labels[i].second, horizontal) + gap
        return RevealScroll.Span(position, position + lengthOf(label, horizontal))
    }

    /**
     * The end of the visible part of the scrolling row. The more button or the entry point toolbar ends it, else the strip's end; but
     * the platform stops laying out labels somewhat before that (its own room for the more button, the toolbar's insets), so if the row
     * has labels that are not wholly shown, it ends where the last wholly shown label ends: a label that ends there is laid out for sure.
     */
    private fun visibleEnd(pass: LayoutPassInfo, labels: List<Pair<TabInfo, TabLabel>>, horizontal: Boolean): Int {
        val base = if (horizontal) tabs.width else tabs.height
        val rowHeight = tabs.headerFitSize?.height ?: 0
        val band = AutoScroll.scrollingBand(pass.headerRectangle, pass.rowCount, rowHeight, horizontal, tabs.tabsPosition == JBTabsPosition.top)
        val end = if (band == null) base
        else AutoScroll.spanEnd(base, listOf(pass.moreRect, pass.entryPointRect), band.first, band.last + 1, horizontal)
        var lastWhole: Int? = null
        var cut = false
        for ((_, label) in labels) {
            val b = label.bounds
            val length = lengthOf(label, horizontal)
            val whole = !b.isEmpty && length(b, horizontal) >= length && start(b, horizontal) + length <= end
            if (whole) lastWhole = start(b, horizontal) + length else cut = true
        }
        return if (cut && lastWhole != null) minOf(end, lastWhole) else end
    }

    private fun start(r: Rectangle, horizontal: Boolean) = if (horizontal) r.x else r.y

    private fun length(r: Rectangle, horizontal: Boolean) = if (horizontal) r.width else r.height

    private fun lengthOf(label: TabLabel, horizontal: Boolean): Int = label.preferredSize.let { if (horizontal) it.width else it.height }

    private fun describe(target: ViewTarget): String = when (target) {
        is ViewTarget.Group -> "group ${target.groupId}" + (target.file?.let { " and ${it.name}" } ?: "")
        is ViewTarget.Tabs -> "tabs ${target.files.joinToString { it.name }}"
        ViewTarget.CurrentPlace -> "the current place"
    }

    private companion object {
        /** Layout passes one bring may take (an estimated place is checked against the real one after the first). */
        const val MAX_STEPS = 6
    }
}
