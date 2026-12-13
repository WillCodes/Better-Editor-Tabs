package dev.willcodes.bettereditortabs.tabgroups.tabbar.drag

import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.tabs.TabInfo
import com.intellij.ui.tabs.impl.JBTabsImpl
import dev.willcodes.bettereditortabs.tabgroups.tabbar.platform.PlatformInternals
import java.awt.event.MouseEvent
import javax.swing.SwingConstants

/**
 * Hands a tab drag over to the platform's drag-out when the pointer leaves the tab strip, so that dropping on another split's
 * strip, on a split edge, or outside the window (new window) works exactly as it does without us.
 *
 * Internal APIs wrapped, and why: `TabInfo.dragOutDelegate` is what the platform's `DragHelper` calls when a drag leaves the
 * strip. For editor tabs it is `EditorTabbedContainerDragOutDelegate` (`EditorTabbedContainer.kt`), which on `dragOutStarted` hides
 * the source tab and starts a `DockManager` drag session (drag image, drop target highlighting), on `dragOutFinished` closes the
 * source tab (unless Ctrl is held) and lets the session drop it, and on `dragOutCancelled` shows the tab again. The delegate is
 * public API on `TabInfo`, so the hand-over is just the same four calls `DragHelper` would have made, with the same events.
 *
 * `DragHelper` itself never saw the gesture (its drag events are consumed by [DragObserver]), so none of its drag state has to be
 * undone; only the press it recorded is cleared by [resetPlatformHelper].
 */
internal class DragHandOff(private val info: TabInfo) {
    private val delegate: TabInfo.DragOutDelegate? = info.dragOutDelegate

    /** False if the tab cannot be dragged out (no delegate); nothing was started then. */
    val available: Boolean get() = delegate != null

    fun start(event: MouseEvent) {
        val d = delegate ?: return
        d.dragOutStarted(event, info)
        d.processDragOut(event, info)
    }

    fun process(event: MouseEvent) {
        delegate?.processDragOut(event, info)
    }

    fun finish(event: MouseEvent) {
        delegate?.dragOutFinished(event, info)
    }

    fun cancel() {
        delegate?.dragOutCancelled(info)
    }

    companion object {
        /** When the platform's drop of the file was started ([markDropped]), `System.nanoTime`. */
        private val DROPPED_AT = Key.create<Long>("BetterEditorTabs.droppedByPlatformDrag")

        /** How long after [markDropped] the file's arrival in a split still counts as that drop. */
        private const val DROP_WINDOW_NS = 5_000_000_000L

        /**
         * The platform's drop of [file] is about to run ([finish]): `dragOutFinished` closes the source tab and
         * `DockableEditorTabbedContainer.add` opens the file again where it was dropped (in a coroutine, so later). That tab is the
         * dragged one arriving, not a newly opened file, and is told apart by this mark ([takeDropped]).
         */
        fun markDropped(file: VirtualFile) {
            file.putUserData(DROPPED_AT, System.nanoTime())
        }

        /**
         * True if [file] just arrived in a split by the platform's drop of a tab drag ([markDropped], at most a few seconds ago); the mark
         * is used up. A mark that no arrival took (the platform refused the drop) runs out, so a later open of the file is an open again.
         */
        fun takeDropped(file: VirtualFile): Boolean {
            val at = file.getUserData(DROPPED_AT) ?: return false
            file.putUserData(DROPPED_AT, null)
            return System.nanoTime() - at < DROP_WINDOW_NS
        }

        /**
         * True if the platform's drop of the tab is left out and the tab stays where it is, as if it had not moved: released on its own
         * split's editor ([dropSide]: `JBTabsEx.dropSide` of the tab's own strip, -1 when the drop is not over it), in the middle (the
         * platform would close the tab and open it again in the same place, which takes it out of its group), or on any part of it when
         * the split has no other tab ([tabCount], hidden ones included: the close would close the split first).
         */
        fun staysPut(dropSide: Int, tabCount: Int): Boolean = dropSide == SwingConstants.CENTER || (dropSide != -1 && tabCount <= 1)

        /**
         * `MouseDragHelper.mousePressed` is final and records the press point of every gesture that starts on a tab label; only its
         * own `mouseReleased` forgets it again. Our drag consumes the release, so `DragHelper` is told about it here (with no
         * drag in progress, it just forgets the press and consumes nothing). Without this a stale press could start a platform
         * drag from a later drag event. See [PlatformInternals.resetDragHelper].
         */
        fun resetPlatformHelper(tabs: JBTabsImpl, release: MouseEvent) {
            PlatformInternals.resetDragHelper(tabs, release)
        }
    }
}
