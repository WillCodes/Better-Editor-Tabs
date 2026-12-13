package dev.willcodes.bettereditortabs.tabgroups.context

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.tasks.context.WorkingContextProvider
import dev.willcodes.bettereditortabs.BetterEditorTabsBundle
import dev.willcodes.bettereditortabs.tabgroups.service.TabGroupsService
import org.jdom.Element

/**
 * The project's tab groups as part of the IDE's working context: saved with it and restored when it is loaded. Out of the box the IDE
 * does that on a VCS branch switch (when *Restore workspace on branch switching* is on); the Task Management plugin adds its own
 * commands. The IDE clears the current context before it loads another, and calls the providers in extension order; the editors
 * provider closes and reopens the tabs.
 *
 * Registered by the optional `bettereditortabs-tasks.xml`, so it exists only in an IDE that has working contexts, and the only class
 * that uses the tasks API. All the work is [TabGroupsService]'s. Registered first, so that the groups are gone before the editors
 * provider closes their tabs (otherwise each close would count as the user's); the service copes with any order.
 */
class TabGroupsContextProvider : WorkingContextProvider() {
    override fun getId(): String = ID

    override fun getDescription(): String = BetterEditorTabsBundle.message("context.provider.description")

    override fun saveContext(project: Project, toElement: Element) = project.service<TabGroupsService>().saveContext(toElement)

    override fun loadContext(project: Project, fromElement: Element) = project.service<TabGroupsService>().loadContext(fromElement)

    override fun clearContext(project: Project) = project.service<TabGroupsService>().clearContext()

    companion object {
        /** The element of the groups in a saved context; must stay the same, contexts are stored for a long time. */
        const val ID = "betterEditorTabsGroups"
    }
}
