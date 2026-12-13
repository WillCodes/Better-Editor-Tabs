package dev.willcodes.bettereditortabs.tabgroups.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import dev.willcodes.bettereditortabs.tabgroups.service.TabGroupsService

/**
 * Apply Auto-Group Rules (Find Action, Window > Editor Tabs > Tab Groups): the ungrouped open tabs of every split go into the groups
 * whose rules match them ([TabGroupsService.applyRulesToOpenTabs]). Not tied to a split or a tab.
 *
 * Enabled while a live group has an active rule. Whether any tab matches is not checked here: that means asking every open tab's
 * module and path for every rule, too much for an update that runs on every menu and toolbar refresh, and a run that finds nothing
 * simply changes nothing.
 */
class ApplyAutoGroupRulesAction : AnAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        if (hideOutsideNewUi(e)) return
        e.presentation.isEnabled = service(e)?.hasActiveRules() == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val service = service(e) ?: return
        if (service.hasActiveRules()) service.applyRulesToOpenTabs()
    }

    /** The group service if it exists (it is created with the first group: without it there is no rule). */
    private fun service(e: AnActionEvent): TabGroupsService? = e.project?.getServiceIfCreated(TabGroupsService::class.java)
}
