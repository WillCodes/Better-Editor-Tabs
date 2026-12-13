package dev.willcodes.bettereditortabs.tabgroups.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredGroup
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredGroups
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredInstance
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredSplit

/**
 * A working context being switched (the IDE clears the current one and loads another, a branch switch for example): the time from
 * the first [clear] or [load] until the editors of the loaded context are back and its groups are on them.
 *
 * The IDE calls every context provider's clear, then the load of every provider whose data the context holds, all in one EDT event and
 * in the extension order, which is not ours to control: the editors may already be closed when [clear] comes, and their tabs may not
 * exist yet when [load] comes (the editors provider reopens them under a modal progress, detached windows later still). So nothing is
 * applied during that loop. The first call starts the switch and queues [finish] for a later EDT turn of the modality the switch began
 * in, which comes only after the whole loop (and the editors' modal progress) is over; a [clear] that no [load] follows ends there too.
 *
 * While the switch runs ([isActive]):
 * - the live groups are gone: [clear] removes them all at once ([dropLive]), nothing asked, recorded for Reopen Closed Tab or stashed;
 * - the tabs that open are restored tabs, not files the user opened: the service hands no report of them to the linked-file rule or
 *   the auto-group rules (it asks [isActive]), and [finish] marks the tabs open then as known ([acknowledge]), so the reports still
 *   queued for them reach nobody either;
 * - the startup restore is over for good ([endStartup]): what it was waiting for belonged to the editors being replaced.
 *
 * [finish] restores the loaded groups ([restore]) and ends the switch. A context saved without group data (before the plugin was
 * installed) has no [load]: its tabs stay ungrouped, and the identities that had an enabled auto-group rule before the [clear] come back
 * as empty groups, so the user can apply their rules to those tabs (rules never run on restored tabs by themselves).
 *
 * Owned by [TabGroupsService]; EDT only.
 */
internal class ContextSwitch(
    private val project: Project,
    /** Removes every live group silently and refreshes the strips. */
    private val dropLive: () -> Unit,
    /** Ends the startup restore and whatever it is still waiting for. */
    private val endStartup: () -> Unit,
    /** Restores stored groups onto the splits there are now (not animated, no rules). */
    private val restore: (StoredGroups) -> Unit,
    /** The tabs open now are known: no report of them as opened reaches the host any more. */
    private val acknowledge: () -> Unit,
) {
    /** True from the first [clear] or [load] until [finish] has run. */
    var isActive = false
        private set

    /** The groups of the context being loaded; null while none was loaded. */
    var loading: StoredGroups? = null
        private set

    /** The identities with an enabled rule that the [clear] removed, for a context without group data. */
    private var ruled: List<StoredGroup> = emptyList()

    /** The current context is cleared; [ruledGroups] are the live identities that have an enabled rule (taken before they go). */
    fun clear(ruledGroups: List<StoredGroup>) {
        begin()
        if (ruledGroups.isNotEmpty()) ruled = ruledGroups
        loading = null
        dropLive()
    }

    /** A context holding [groups] is being loaded (with or without a [clear] before it). */
    fun load(groups: StoredGroups) {
        begin()
        loading = groups
    }

    private fun begin() {
        if (isActive) return
        isActive = true
        endStartup()
        // The modality the switch runs in: the editors' modal progress is deeper, so this waits for it, but not for a dialog that was
        // open before the switch began.
        ApplicationManager.getApplication().invokeLater({ finish() }, ModalityState.current(), project.disposed)
    }

    /** Restores what was loaded and ends the switch. Internal for tests; runs on its own after the switch. */
    fun finish() {
        if (!isActive) return
        val groups = loading ?: ruledOnly()
        loading = null
        ruled = emptyList()
        try {
            if (groups != null && !project.isDisposed) restore(groups)
        }
        finally {
            if (!project.isDisposed) acknowledge()
            isActive = false
        }
    }

    /** The ruled identities as empty groups that no split claims, which the restore puts at the end of the main area's first split. */
    private fun ruledOnly(): StoredGroups? {
        if (ruled.isEmpty()) return null
        return StoredGroups(ruled, listOf(StoredSplit("", emptyList(), ruled.map { StoredInstance(it.id, emptyList(), false) })))
    }
}
