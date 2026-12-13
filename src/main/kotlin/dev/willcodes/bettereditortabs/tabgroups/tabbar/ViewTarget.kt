package dev.willcodes.bettereditortabs.tabgroups.tabbar

import com.intellij.openapi.vfs.VirtualFile

/** What [TabBar.keepInView] keeps in view in a strip that is longer than its window. */
sealed class ViewTarget {
    /** A group's header and, if not null, [file], one of its tabs (both if they fit, else the tab). */
    class Group(val groupId: String, val file: VirtualFile? = null) : ViewTarget()

    /**
     * The tabs of [files] that are open in the split, from the first in strip order on, as many as fit (at least the first). Follows
     * them wherever they stand, so a re-order (an alphabetically sorted strip) does not lose them.
     */
    class Tabs(val files: List<VirtualFile>) : ViewTarget()

    /**
     * The strip's current scroll position: what stands there afterwards is shown, also when tabs in view close (whatever stood behind
     * them moves up into their place; a strip that got shorter stops at its end).
     */
    object CurrentPlace : ViewTarget()
}
