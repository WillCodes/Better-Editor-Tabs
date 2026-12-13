package dev.willcodes.bettereditortabs.tabgroups.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.willcodes.bettereditortabs.tabgroups.model.groups.GroupStash
import dev.willcodes.bettereditortabs.tabgroups.model.groups.GroupsState
import dev.willcodes.bettereditortabs.tabgroups.model.persist.StoredGroups
import dev.willcodes.bettereditortabs.tabgroups.model.persist.rewriteUrls
import dev.willcodes.bettereditortabs.tabgroups.model.persist.withPending
import dev.willcodes.bettereditortabs.tabgroups.tabbar.SplitHandle
import dev.willcodes.bettereditortabs.tabgroups.tabbar.TabBar
import dev.willcodes.bettereditortabs.tabgroups.tabbar.splits.SplitIdentity

/**
 * What [TabGroupsService.getState] hands to the platform, kept apart from the live state because of threads. The platform
 * reads the state on a background thread while saving (`ComponentStoreImpl.getStateForComponent`: a read action, not the EDT), but
 * the live [GroupsState] and the tab bar are EDT only. So [bean] is an immutable snapshot, replaced as a whole and never mutated once
 * published, rebuilt on the EDT ([capture]) after every change of the groups.
 *
 * Lifecycle:
 * - until the startup restore has run ([restored]) the bean is the loaded state (its splits and groups unchanged, so an early save
 *   loses nothing; file renames re-address them, [filesMoved]) with the live stash, which is usable before the restore;
 * - after it, every [capture] reflects the live state and the live stash, plus the stored splits that are still [pending] (no
 *   live split has claimed them yet, a detached window may still be restoring), so a save during that time loses nothing;
 * - [freeze] (project closing): the platform then closes every tab, which would empty the groups, so later captures are ignored.
 */
internal class SavedGroups(
    private val project: Project,
    private val state: GroupsState<SplitHandle, VirtualFile>,
    /** The live stash: always part of the saved state, restored or not. */
    private val stash: GroupStash,
) {
    @Volatile
    var bean: GroupsStateBean = GroupsStateBean()
        private set

    /** True once the startup restore has run; from then on the bean follows the live state. */
    var restored = false
        private set

    private var frozen = false

    /** True once the project is closing ([freeze]): nothing may be asked or changed for the saved state any more. */
    val isFrozen: Boolean get() = frozen
    private var captureQueued = false

    /** Stored splits (and their group identities) that no live split has claimed yet; empty once restored for good or expired. */
    var pending: StoredGroups = StoredGroups.EMPTY
        private set

    /** Sets what stays pending after a restore pass (or an empty state to end the waiting time) and captures. */
    fun setPending(value: StoredGroups) {
        pending = value
        capture()
    }

    /** The stored state as loaded by the platform; a later restore applies it. */
    fun loaded(loaded: GroupsStateBean) {
        bean = loaded
        restored = false
        frozen = false
        pending = StoredGroups.EMPTY
    }

    /** The loaded state in model form, for the restore planner. */
    fun stored(): StoredGroups = GroupsPersistence.toStored(bean)

    /** The startup restore has run: from now on [capture] replaces the loaded state. */
    fun markRestored() {
        restored = true
    }

    /**
     * Rebuilds [bean] from the live state and stash; before the restore only the stash is taken over (the loaded splits stay as they
     * are). A no-op while frozen. EDT only.
     */
    fun capture() {
        if (frozen || project.isDisposed) return
        if (!restored) {
            val loaded = stored()
            val withStash = loaded.copy(stash = GroupsPersistence.stashToStored(stash.entries))
            if (withStash != loaded) bean = GroupsPersistence.toBean(withStash)
            return
        }
        val live = live() ?: return
        bean = GroupsPersistence.toBean(live.copy(stash = GroupsPersistence.stashToStored(stash.entries)).withPending(pending))
    }

    /**
     * What a working context saves now: the groups without the stash (it is project-wide, never part of a context). Until the startup
     * restore has run that is the loaded state (the tabs open now are the ones it was stored for), afterwards a fresh capture of the
     * live state with what is still [pending]. A pure read: [bean] and everything else stay as they are (the IDE also saves a context
     * just to keep a snapshot of it). EDT only.
     */
    fun forContext(): StoredGroups {
        val groups = if (restored && !frozen) live()?.withPending(pending) ?: stored() else stored()
        return groups.copy(stash = emptyList())
    }

    /** The live state in stored form, without the stash; null (logged) if it could not be read. */
    private fun live(): StoredGroups? = try {
        val tabBar = project.getService(TabBar::class.java)
        GroupsPersistence.capture(
            state, SplitIdentity.allSplits(project), tabBar::logicalOrder, tabBar::manualOrder, tabBar::headerIndex, tabBar::manualPlaces,
        )
    }
    catch (e: Exception) {
        LOG.warn("Could not capture the tab groups for saving; keeping the last snapshot", e)
        null
    }

    /** [capture] once the current EDT event is done (drag results: the tab bar applies them after the host callback returns). */
    fun captureLater() {
        if (captureQueued) return
        captureQueued = true
        ApplicationManager.getApplication().invokeLater({
            captureQueued = false
            capture()
        }, project.disposed)
    }

    /** The project is about to be saved and closed: a last [capture], then no more (see the class comment). */
    fun freeze() {
        capture()
        frozen = true
    }

    /** Files or directories moved from the first URL to the second; the state not restored yet is re-addressed. EDT only. */
    fun filesMoved(moves: List<Pair<String, String>>) {
        for ((oldUrl, newUrl) in moves) stash.rewriteUrls(oldUrl, newUrl)
        if (!restored) {
            var stored = stored()
            for ((oldUrl, newUrl) in moves) stored = stored.rewriteUrls(oldUrl, newUrl)
            bean = GroupsPersistence.toBean(stored)
        }
        else {
            for ((oldUrl, newUrl) in moves) pending = pending.rewriteUrls(oldUrl, newUrl)
        }
        capture()
    }

    private companion object {
        val LOG = logger<SavedGroups>()
    }
}
