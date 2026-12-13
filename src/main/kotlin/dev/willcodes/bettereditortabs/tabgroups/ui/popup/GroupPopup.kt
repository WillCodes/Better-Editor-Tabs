package dev.willcodes.bettereditortabs.tabgroups.ui.popup

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.Condition
import com.intellij.util.BooleanFunction
import dev.willcodes.bettereditortabs.tabgroups.model.groups.DeleteTrigger
import dev.willcodes.bettereditortabs.tabgroups.service.TabGroupsService
import dev.willcodes.bettereditortabs.tabgroups.tabbar.HeaderRef
import dev.willcodes.bettereditortabs.tabgroups.tabbar.SplitHandle
import dev.willcodes.bettereditortabs.tabgroups.tabbar.TabBar
import dev.willcodes.bettereditortabs.tabgroups.tabbar.ViewTarget
import java.awt.event.KeyEvent
import java.util.WeakHashMap

/**
 * The group popup: the only place a group is renamed, recoloured, ungrouped or deleted from. Opens next to its header (below it for a strip on top; see
 * [PopupPlacement]) with the name field focused, all text selected. Closes on Enter, Escape or a click outside; name and
 * colour are applied while editing, the auto-group rule (Advanced) is committed when the popup closes (see [create]). See
 * [GroupPopupContent] for the layout and the keyboard navigation.
 *
 * **The popup and its own child windows.** The platform closes a popup on a click outside it (`StackingPopupDispatcherImpl.dispatchMouseEvent`)
 * and when focus leaves the IDE (`IdePopupManager.maybeCloseAllPopups`). A click in a window that is a descendant of the popup's own window
 * (the heavyweight drop-down list of a combo box, whose owner is the popup window) is not "outside" there (`SwingUtilities.isDescendingFrom(window,
 * popup.getPopupWindow())`), a list that stays inside the popup window is within the content bounds, and `IdePopupManager` only closes popups
 * when focus leaves the IDE frame's window tree, which a chooser owned by the popup's window does not. The one thing that could still close
 * the popup behind the folder chooser's back is another route through `AbstractPopup.canClose`, so [create] sets a cancel callback that
 * refuses while [GroupPopupContent.childWindowOpen]. A real click outside the popup still closes it: nothing else is changed.
 */
object GroupPopup {
    /** Per project, how to close its open group popup without applying anything (at most one is open: it takes the focus). */
    private val discards = WeakHashMap<Project, () -> Unit>()

    /**
     * Closes [project]'s group popup, if one is open, without committing: no rule is applied and no empty-group question follows, and
     * the rule preview ends. For a working context switch, which replaces the group the popup edits; edits of the name and colour were
     * applied while typing, before the switch.
     */
    fun discard(project: Project) {
        discards.remove(project)?.invoke()
    }

    /** The popup for the group of [header] (a right click on it), next to the header. */
    fun show(project: Project, header: HeaderRef) {
        val popup = create(project, header.split, header.groupId) ?: return
        // The user is looking at this group, maybe scrolled away from the selected tab: the popup taking the focus, the pointer
        // leaving the strip for it and the focus coming back would each scroll the strip back to the selected tab.
        project.service<TabBar>().keepInView(header.split, ViewTarget.Group(header.groupId))
        popup.show(PopupPlacement.beside(header, popup))
    }

    /**
     * The popup for the group [groupId] of [split], with the name field focused and its text selected
     * (a group that was just created, or the current group renamed by the action). The header is placed by a layout pass, which
     * [TabBar.header] runs; if it is still not showing, one more try follows in `invokeLater`, then the best position for [dataContext]
     * (or the middle of the window without one).
     */
    fun showForGroup(project: Project, split: SplitHandle, groupId: String, dataContext: DataContext?) {
        val tabBar = project.service<TabBar>()
        val header = tabBar.header(split, groupId)
        val popup = create(project, split, groupId) ?: return
        if (header != null) {
            popup.show(PopupPlacement.beside(header, popup))
            return
        }
        ApplicationManager.getApplication().invokeLater(
            {
                val late = tabBar.header(split, groupId)
                when {
                    late != null -> popup.show(PopupPlacement.beside(late, popup))
                    dataContext != null -> popup.showInBestPositionFor(dataContext)
                    else -> popup.showCenteredInCurrentWindow(project)
                }
            },
            Condition<Any?> { project.isDisposed },
        )
    }

    private fun keepInView(project: Project, split: SplitHandle, target: ViewTarget) = project.service<TabBar>().keepInView(split, target)

    private fun create(project: Project, split: SplitHandle, groupId: String): JBPopup? {
        val service = project.service<TabGroupsService>()
        val group = service.group(groupId) ?: return null
        // the rule the edits are compared with on close: the group's rule, or the one Apply to Open Tabs set while the popup was open
        var previousRule = group.rule
        var popup: JBPopup? = null
        var committed = false
        var discard: () -> Unit = {}
        lateinit var content: GroupPopupContent

        // The rule is committed exactly once, when the popup closes; the service asks about the matching open tabs
        // in a dialog, which must not open on a closing popup, hence invokeLater. offerMatching is false when the popup
        // closed because one of its actions was chosen.
        // The preview ends with the popup. After a close by Enter / Escape / a click outside, the service asks
        // whether to keep the group if it is empty and has no enabled rule (groupPopupClosed, after the rule is applied).
        // The offer to move matching tabs is made again on every normal close while Advanced is open, also with the rule
        // unchanged; with Advanced collapsed only when the rule changed.
        fun commit(closedNormally: Boolean) {
            if (committed) return
            committed = true
            val rule = content.editedRule()
            val changed = rule != previousRule
            val offer = closedNormally && (changed || content.advanced.expanded)
            if (!closedNormally) service.previewRule(groupId, null)
            ApplicationManager.getApplication().invokeLater(
                {
                    if (changed || offer) service.applyRule(groupId, rule, offer)
                    if (closedNormally) service.groupPopupClosed(split, groupId)
                },
                Condition<Any?> { project.isDisposed },
            )
        }

        // The rule is applied first (so Stash Group snapshots the edited rule), then the popup closes, then the action runs, so a
        // confirmation dialog never opens on top of a closing popup. Both run in invokeLater, in this order.
        fun closeThen(action: () -> Unit) {
            commit(false)
            popup?.closeOk(null)
            ApplicationManager.getApplication().invokeLater(action, Condition<Any?> { project.isDisposed })
        }

        // PopupPlacement: a popup opened above its header (Bottom placement) or beside it would grow downwards when re-packed, over the
        // header and past the screen's end, where packing cuts it off. So it is moved first, to where its new size fits
        // next to the header as it is now (a new group's header may have been placed late), and packed afterwards; the content is
        // laid out before either, so no half-laid-out frame shows.
        fun repack() {
            val current = popup ?: return
            content.component.revalidate()
            content.component.validate()
            if (current.isVisible) {
                project.service<TabBar>().header(split, groupId)?.let { header ->
                    current.setLocation(PopupPlacement.beside(header, current).screenPoint)
                }
            }
            current.pack(true, true)
        }

        content = GroupPopupContent(
            project,
            group,
            service,
            GroupPopupActions(
                close = { popup?.closeOk(null) },
                splitRight = { closeThen { service.splitGroup(split, groupId, down = false) } },
                splitDown = { closeThen { service.splitGroup(split, groupId, down = true) } },
                // a split needs a tab: an empty group cannot be split
                canSplit = project.service<TabBar>().let { bar -> bar.logicalOrder(split).any { bar.groupIdOf(split, it) == groupId } },
                // What the user was looking at stays in view, taken before the popup closes (the focus coming back lays the strip
                // out): the former members of an ungrouped group, and the place of a group whose tabs close.
                ungroup = {
                    keepInView(project, split, ViewTarget.Tabs(project.service<TabBar>().let { bar ->
                        bar.logicalOrder(split).filter { bar.groupIdOf(split, it) == groupId }
                    }))
                    closeThen { service.ungroup(split, groupId) }
                },
                stashGroup = {
                    keepInView(project, split, ViewTarget.CurrentPlace)
                    closeThen { service.stashGroup(split, groupId) }
                },
                delete = {
                    keepInView(project, split, ViewTarget.CurrentPlace)
                    closeThen { service.requestDelete(split, groupId, DeleteTrigger.MENU) }
                },
                repack = ::repack,
                ruleApplied = { previousRule = it },
            ),
        )
        val created: JBPopup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(content.component, content.nameField)
            .setRequestFocus(true)
            .setFocusable(true)
            .setMovable(false)
            .setResizable(false)
            .setCancelOnClickOutside(true)
            .setCancelKeyEnabled(true)
            // not while the folder chooser is open (see the class comment)
            .setCancelCallback(Computable { !content.childWindowOpen })
            // Escape closes an open drop-down list first, not the popup
            .setKeyEventHandler(BooleanFunction<KeyEvent> { e -> e.id == KeyEvent.KEY_PRESSED && e.keyCode == KeyEvent.VK_ESCAPE && e.modifiersEx == 0 && content.rules.hideOpenList() })
            .addListener(object : JBPopupListener {
                override fun onClosed(event: LightweightWindowEvent) {
                    discards.remove(project, discard)
                    commit(true)
                }
            })
            .createPopup()
        popup = created
        discard = {
            committed = true
            service.previewRule(groupId, null)
            created.cancel()
        }
        discards[project] = discard
        content.previewNow() // A group that has a rule shows what it matches as soon as Advanced is open
        return created
    }
}
