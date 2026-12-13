package dev.willcodes.bettereditortabs.tabgroups.tabbar.splits

import com.intellij.openapi.diagnostic.logger
import org.jdom.Element

private val LOG = logger<ContextEditors>()

/**
 * The files a working context reopens, by URL: [main] in the main editor area, [detached] in detached editor windows. Safe to hand
 * outside `tabbar/`.
 */
data class ContextEditorFiles(val main: Set<String>, val detached: Set<String>) {
    /** Every file the context reopens. */
    val all: Set<String> get() = main + detached
}

/**
 * Reads the part of a working context that the platform's editors provider (`OpenEditorsContextProvider`, id `editors`) wrote next to
 * ours: the IDE hands each provider only its own child element, but the children share one parent, the context.
 *
 * The format is the one of the editor layout (`EditorsSplitters.writeExternal`: a tree of `splitter` / `leaf` elements, one `file`
 * per tab with an `entry` whose `file` attribute is the URL), followed by the docking state (`DockManagerImpl.getState`: a `state`
 * element with one `window` per detached window, each embedding the same tree). Every tab of a split is written, hidden tabs included:
 * whether a file is written is up to `FileIdAdapter.shouldSaveEditorState`, an application service that says yes to every file
 * (262 sources, 263 bytecode), so there is no supported way to keep a tab out.
 *
 * Plain XML reading: anything unexpected gives null or changes nothing.
 */
internal object ContextEditors {
    /** The editors provider's element in the context that [own] (our provider's element) belongs to, if the context has one. */
    private fun editorsOf(own: Element): Element? = own.parentElement?.getChild(EDITORS_ID)

    /** The files the context of [own] reopens; null if it holds no editors data (the editors provider took no part). */
    fun filesOf(own: Element): ContextEditorFiles? {
        val editors = editorsOf(own) ?: return null
        val dock = editors.getChild(DOCK_STATE)
        val main = editors.children.filter { it !== dock }.flatMap(::urlsIn).toSet()
        val detached = dock?.let(::urlsIn)?.toSet() ?: emptySet()
        return ContextEditorFiles(main, detached)
    }

    /**
     * Removes the placeholder tabs of temporary splits ([placeholderUrl]) from the context of [own] before the editors provider reads
     * it: the platform writes every tab, and on loading it would log an error for a file it cannot find (a `mock://` URL) and rebuild the
     * split around nothing. A split left without tabs is not rebuilt (`EditorsSplitters.restoreEditors` drops windows without tabs), and a
     * detached window left without tabs is not reopened. The empty groups that split held are in our own data and come back as after a
     * restart. Returns how many tabs were removed.
     */
    fun dropPlaceholders(own: Element, placeholderUrl: String): Int {
        val editors = editorsOf(own) ?: return 0
        var removed = 0
        for (file in descendants(editors, FILE)) {
            if (file.parentElement?.name != LEAF || file.getChild(ENTRY)?.getAttributeValue(URL) != placeholderUrl) continue
            file.detach()
            removed++
        }
        if (removed == 0) return 0
        val dock = editors.getChild(DOCK_STATE)
        if (dock != null) for (window in dock.getChildren(DOCK_WINDOW).toList()) if (urlsIn(window).isEmpty()) window.detach()
        LOG.info("left $removed placeholder tab(s) of temporary splits out of the context being loaded")
        return removed
    }

    private fun urlsIn(element: Element): List<String> = descendants(element, ENTRY).mapNotNull { it.getAttributeValue(URL) }

    /** Every element named [name] below [root], in document order (a copy: the caller may detach them). */
    private fun descendants(root: Element, name: String): List<Element> {
        val result = ArrayList<Element>()
        fun walk(e: Element) {
            for (child in e.children) {
                if (child.name == name) result += child
                walk(child)
            }
        }
        walk(root)
        return result
    }

    private const val EDITORS_ID = "editors"
    private const val DOCK_STATE = "state"
    private const val DOCK_WINDOW = "window"
    private const val LEAF = "leaf"
    private const val FILE = "file"
    private const val ENTRY = "entry"
    private const val URL = "file"
}
