package dev.willcodes.bettereditortabs.tabgroups.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredGroup
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredGroups
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredInstance
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredSplit
import dev.willcodes.bettereditortabs.tabgroups.tabbar.splits.ContextEditorFiles

/**
 * A working context being switched (the IDE clears the current one and loads another, a branch switch for example): the time from
 * the first [clear] or [load] until the editors of the loaded context are back and its groups are on them.
 *
 * The IDE calls every context provider's clear, then the load of every provider whose data the context holds, all in one EDT event and
 * in the extension order, which is not ours to control: the editors may already be closed when [clear] comes, and their tabs may not
 * exist yet when [load] comes (the editors provider reopens them under a modal progress, detached windows later still). So nothing is
 * applied during that loop. The first call starts the switch and queues [finish] for a later EDT turn of the modality the switch began
 * in, which comes only after the whole loop (and the editors' modal progress) is over; a [clear] that no [load] follows ends there too.
 * A [load] without a [clear] (the Task Management plugin's "merge with the current context") is a switch as well: the groups whose
 * splits are still there stay.
 *
 * When the switch starts, whatever the user was doing with the groups stops ([interrupt]: drags cancelled, animations ended, the group
 * popup closed without applying anything). While the switch runs ([isActive]):
 * - the live groups are gone: [clear] removes them all at once ([dropLive]), nothing asked, recorded for Reopen Closed Tab or stashed;
 * - the tabs that open are restored tabs, not files the user opened: the service hands no report of them to the linked-file rule or
 *   the auto-group rules (it asks [isActive]), and the restore marks the tabs open then as known, so the reports still queued for them
 *   reach nobody either;
 * - the startup restore is over for good ([endStartup]): what it was waiting for belonged to the editors being replaced.
 *
 * [finish] hands the loaded groups and the files the context reopens (read from the editors data next to ours, null without it) to
 * [restore], and ends the switch. Tabs open then that the context does not list were opened by something else during the switch (the
 * IDE reopens the files opened during a checkout right after the load): the restore treats them as ordinary opens.
 *
 * Detached windows open their files after [finish]. Their tabs are restored tabs too, so for a while after it ([lateTabs]) the tabs that
 * appear in detached windows and that the context lists for detached windows are no opens; their groups come back through the late
 * restore. That period ends when every such file has appeared, after [LateSplitRestore.CONTEXT_PENDING_MS], or when the next switch
 * starts, whichever comes first; any other tab is an ordinary open throughout.
 *
 * A context saved without group data (before the plugin was installed) has no [load]: its tabs stay ungrouped, and the identities that
 * had an enabled auto-group rule before the [clear] come back as empty groups, so the user can apply their rules to those tabs (rules
 * never run on restored tabs by themselves).
 *
 * Owned by [TabGroupsService]; EDT only.
 */
internal class ContextSwitch(
    private val project: Project,
    /** Stops drags, animations and popups of the groups (see the class comment). */
    private val interrupt: () -> Unit,
    /** Removes every live group silently and refreshes the strips. */
    private val dropLive: () -> Unit,
    /** Ends the startup restore and whatever it is still waiting for. */
    private val endStartup: () -> Unit,
    /**
     * Restores stored groups (null: nothing to restore) onto the splits there are now, the tabs open now counting as restored except
     * those not among the files the context reopens (null: unknown, every tab counts as restored).
     */
    private val restore: (StoredGroups?, ContextEditorFiles?) -> Unit,
    /** The URLs of the tabs open in detached windows now. */
    private val openDetached: () -> Set<String>,
) {
    /** True from the first [clear] or [load] until [finish] has run. */
    var isActive = false
        private set

    /** The groups of the context being loaded; null while none was loaded. */
    var loading: StoredGroups? = null
        private set

    /** The files the context being loaded reopens; null while unknown. */
    private var files: ContextEditorFiles? = null

    /** The identities with an enabled rule that the [clear] removed, for a context without group data. */
    private var ruled: List<StoredGroup> = emptyList()

    /** The files of the last context the detached windows have not shown yet (see [lateTabs]), and until when they are expected. */
    private var late: MutableSet<String> = HashSet()
    private var lateUntil = 0L

    /** The current context is cleared; [ruledGroups] are the live identities that have an enabled rule (taken before they go). */
    fun clear(ruledGroups: List<StoredGroup>) {
        begin()
        if (ruledGroups.isNotEmpty()) ruled = ruledGroups
        loading = null
        files = null
        dropLive()
    }

    /** A context holding [groups] is being loaded (with or without a [clear] before it); [contextFiles] are the files it reopens. */
    fun load(groups: StoredGroups, contextFiles: ContextEditorFiles?) {
        begin()
        loading = groups
        files = contextFiles
    }

    private fun begin() {
        if (isActive) return
        isActive = true
        late = HashSet()
        lateUntil = 0L
        interrupt()
        endStartup()
        // The modality the switch runs in: the editors' modal progress is deeper, so this waits for it, but not for a dialog that was
        // open before the switch began.
        ApplicationManager.getApplication().invokeLater({ finish() }, ModalityState.current(), project.disposed)
    }

    /** Restores what was loaded and ends the switch. Internal for tests; runs on its own after the switch. */
    fun finish() {
        if (!isActive) return
        val groups = loading ?: ruledOnly()
        val reopened = files
        loading = null
        files = null
        ruled = emptyList()
        try {
            if (!project.isDisposed) {
                restore(groups, reopened)
                if (reopened != null && reopened.detached.isNotEmpty()) {
                    late = (reopened.detached - openDetached()).toHashSet()
                    lateUntil = System.currentTimeMillis() + LateSplitRestore.CONTEXT_PENDING_MS
                }
            }
        }
        finally {
            isActive = false
        }
    }

    /**
     * [files] appeared in a split, [detached] if in a detached window: the ones that are restored tabs of the last context's detached
     * windows (see the class comment) are taken out, the rest are returned, to be handled as files the user opened.
     */
    fun lateTabs(detached: Boolean, files: List<VirtualFile>): List<VirtualFile> {
        if (!detached || late.isEmpty()) return files
        if (System.currentTimeMillis() >= lateUntil) {
            late = HashSet()
            return files
        }
        return files.filter { !late.remove(it.url) }
    }

    /** The ruled identities as empty groups that no split claims, which the restore puts at the end of the main area's first split. */
    private fun ruledOnly(): StoredGroups? {
        if (ruled.isEmpty()) return null
        return StoredGroups(ruled, listOf(StoredSplit("", emptyList(), ruled.map { StoredInstance(it.id, emptyList(), false) })))
    }
}
