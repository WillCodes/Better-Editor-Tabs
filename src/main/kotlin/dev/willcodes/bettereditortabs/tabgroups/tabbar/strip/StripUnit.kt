package dev.willcodes.bettereditortabs.tabgroups.tabbar.strip

import com.intellij.openapi.vfs.VirtualFile
import java.awt.Rectangle

/**
 * One visible element of the tab strip, in strip order (what the user sees: left to right, or top to bottom in the side placements;
 * in a multi-row strip row by row). See [TabBarAdapter.stripUnits].
 *
 * A pill is a unit of its own, even though its layout space is borrowed from a tab label (see [TabLabelSpace]): its [rect] is the
 * pill's own slot, and the [Tab.rect] of the host tab does not include it.
 *
 * A partly shown group is, in strip order: its [Pill] (collapsed, with the [Pill.peek]), the peek's [Tab] and the [Count] (in
 * Left / Right strips the count has a row of its own right below the peek, like the pill has one above it). The drag layer sees the three as one
 * unit, like a collapsed group's.
 */
internal sealed class StripUnit {
    /** The element's own area in tab-component coordinates, cut to the visible part of the strip. Empty when scrolled out of view. */
    abstract val rect: Rectangle

    /** [groupId] is the group the tab belongs to for pill placement and tint, i.e. with a drag preview applied; null = no group. */
    data class Tab(val file: VirtualFile, override val rect: Rectangle, val groupId: String?, val pinned: Boolean) : StripUnit()

    /**
     * The pill of a group; a collapsed group is exactly one pill ([collapsed] = true) at the place of the group.
     *
     * In Left / Right strips the pill has a row of its own: [rect] is that whole row (what the drag layer orders, drops on and merges by
     * width), [slot] only the part the pill takes in it (its length wide, one row high, at the row's leading edge), which is what a
     * placeholder for the pill covers. In Top / Bottom strips the two are the same.
     */
    data class Pill(
        val groupId: String,
        override val rect: Rectangle,
        val collapsed: Boolean,
        val header: GroupHeader,
        /** An empty instance: the group has no tab here and its pill stands alone ([collapsed] is true then). */
        val empty: Boolean = false,
        /** The member a partly shown group shows beside its pill (a collapsed pill with a peek), else null. */
        val peek: VirtualFile? = null,
        /** The pill's own slot, cut to the visible part of the strip like [rect]; see above. */
        val slot: Rectangle = rect,
    ) : StripUnit()

    /** The "+N" count of a partly shown group: its own slot behind the peek (Top / Bottom) or a row of its own below it (Left / Right). */
    data class Count(val groupId: String, override val rect: Rectangle) : StripUnit()
}
