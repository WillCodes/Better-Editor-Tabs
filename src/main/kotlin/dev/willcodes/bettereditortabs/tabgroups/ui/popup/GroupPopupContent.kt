package dev.willcodes.bettereditortabs.tabgroups.ui.popup

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.DocumentAdapter
import dev.willcodes.bettereditortabs.tabgroups.model.groups.AutoGroupRule
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import dev.willcodes.bettereditortabs.BetterEditorTabsBundle
import dev.willcodes.bettereditortabs.tabgroups.model.groups.TabGroup
import dev.willcodes.bettereditortabs.tabgroups.service.RuleFiles
import dev.willcodes.bettereditortabs.tabgroups.service.TabGroupsService
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.border.Border
import javax.swing.border.EmptyBorder
import javax.swing.event.DocumentEvent

/** What the popup content asks its owner to do; the owner closes the popup first and runs the action afterwards. */
internal class GroupPopupActions(
    val close: () -> Unit,
    val ungroup: () -> Unit,
    val stashGroup: () -> Unit,
    val delete: () -> Unit,
    val repack: () -> Unit,
    /** Split Right / Split Down: a new split with a linked copy of the group. */
    val splitRight: () -> Unit = {},
    val splitDown: () -> Unit = {},
    /** False for a group without an open tab in this split (a split needs a tab): the split rows are disabled. */
    val canSplit: Boolean = true,
    /**
     * *Apply to Open Tabs* set [AutoGroupRule] as the group's rule (and moved its matches): from now on that is the rule the popup
     * started from, so closing it without further edits does not commit or offer it again as a change.
     */
    val ruleApplied: (AutoGroupRule) -> Unit = {},
)

/**
 * The content of the group popup, top to bottom: the name field and the colour swatches, the actions (Ungroup, Stash Group,
 * Delete Group), the Advanced section; native popup separators between the blocks. Name and colour changes are applied to
 * [service] at once (nothing to commit). The auto-group rule is the exception: it is edited in [rules] and committed
 * by the owner when the popup closes, from [editedRule].
 *
 * Under the rule editor, the *Apply to Open Tabs* button ([applyButton]) moves the ungrouped open tabs that the rule as shown matches into the group
 * at once, without the question the close may ask: the user asked for exactly this. The rule as shown may not be the group's rule yet
 * (it is committed on close), so the button sets it first, then moves the matches, and tells the owner ([GroupPopupActions.ruleApplied]).
 * The tabs it moved are grouped now, so the close-time question no longer counts them, and with nothing left it is not asked. The
 * button is enabled while the rule as shown is ticked and valid and at least one ungrouped open tab matches it; enabled, it has the
 * default-button look ([PrimaryButton]).
 *
 * Layout: the swatch row defines the width, the field stretches to it (the rule fields too: they have the swatch row's width, not a
 * width of their own). The field, the first swatch and the row texts start at the same x (the selection inset plus the inner inset of
 * a list popup). Up / Down walk through field, swatches, the enabled rows and the enabled rule controls ([PopupFocusRing]); Tab does
 * the same through Swing's focus traversal.
 *
 * Advanced opens as the user left it in this IDE session, or (before any toggle) expanded for a group with a rule.
 * [resolveDirectory] finds the directory a path names (tests replace it; see [RuleEditor]).
 */
internal class GroupPopupContent(
    project: Project,
    group: TabGroup,
    service: TabGroupsService,
    actions: GroupPopupActions,
    resolveDirectory: (String) -> VirtualFile? = { path -> RuleEditor.resolveOnDisk(path) },
) {
    val nameField: JBTextField = JBTextField(1)
    val component: JComponent

    /** The rule editor in the Advanced section. */
    val rules: RuleEditor

    /** The Advanced section (disclosure row and body). */
    val advanced: AdvancedSection

    /** True while a modal child window (the folder chooser) is open: closing the popup then would take the chooser's owner away. */
    val childWindowOpen: Boolean get() = rules.chooserOpen

    /** The rule to commit when the popup closes; see [RuleEditor.edited]. */
    fun editedRule(): AutoGroupRule? = rules.edited()

    /** *Apply to Open Tabs* (see the class comment). */
    val applyButton: PrimaryButton

    private val previewGroupId = group.id
    private val previewService = service

    /**
     * Shows which open tabs (and Project view files) the rule being edited matches, while Advanced is expanded; clears the
     * preview otherwise. Called when the popup opens, on every rule edit and when Advanced is toggled; the owner clears it on close.
     */
    fun previewNow() {
        previewService.previewRule(previewGroupId, if (advanced.expanded) rules.previewRule() else null)
    }

    init {
        val groupId = group.id
        nameField.text = group.name
        nameField.emptyText.text = BetterEditorTabsBundle.message("popup.name.placeholder")
        nameField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = service.rename(groupId, nameField.text)
        })
        nameField.addActionListener { actions.close() } // Enter
        nameField.selectAll()

        val swatches = ColorSwatches(group.color) { service.recolor(groupId, it) }
        val splitRight = PopupMenuRow(BetterEditorTabsBundle.message("popup.action.splitRight"), actions.canSplit, onActivate = actions.splitRight)
        val splitDown = PopupMenuRow(BetterEditorTabsBundle.message("popup.action.splitDown"), actions.canSplit, onActivate = actions.splitDown)
        splitRight.toolTipText = BetterEditorTabsBundle.message("popup.action.splitRight.tooltip")
        splitDown.toolTipText = BetterEditorTabsBundle.message("popup.action.splitDown.tooltip")
        val ungroup = PopupMenuRow(BetterEditorTabsBundle.message("popup.action.ungroup"), true, onActivate = actions.ungroup)
        val stashGroup = PopupMenuRow(BetterEditorTabsBundle.message("popup.action.stashGroup"), true, onActivate = actions.stashGroup)
        val delete = PopupMenuRow(BetterEditorTabsBundle.message("popup.action.deleteGroup"), true, danger = true, onActivate = actions.delete)
        advanced = AdvancedSection(true, AdvancedSection.startExpanded(group.rule != null)) {
            previewNow()
            actions.repack()
        }
        // what each action does with the tabs, and whether it can be undone
        ungroup.toolTipText = BetterEditorTabsBundle.message("popup.action.ungroup.tooltip")
        stashGroup.toolTipText = BetterEditorTabsBundle.message("popup.action.stashGroup.tooltip")
        delete.toolTipText = BetterEditorTabsBundle.message("popup.action.deleteGroup.tooltip")

        val textInset = textInset()
        val swatchInset = textInset - (JBUI.scale(ColorSwatches.CELL) - JBUI.scale(ColorSwatches.CIRCLE)) / 2
        // the swatch row defines the popup's width; the rule fields get what is left of it beside the text insets
        val fieldWidth = swatches.preferredSize.width + 2 * swatchInset - 2 * textInset
        rules = RuleEditor(
            project, group.rule, textInset, fieldWidth, actions.repack, actions.close, resolveDirectory,
            onRuleChanged = {
                previewNow()
                updateApplyButton()
            },
            matchingTabs = { rule ->
                service.previewMatches(rule).values.flatten().distinct().map { file ->
                    MatchHint.Entry(file.name, RuleFiles.of(project, file).let { it.projectRelativePath ?: it.absolutePath })
                }
            },
        )
        advanced.body.add(rules.component)
        applyButton = PrimaryButton(BetterEditorTabsBundle.message("popup.rule.applyNow"))
        applyButton.toolTipText = BetterEditorTabsBundle.message("popup.rule.applyNow.tooltip")
        applyButton.getAccessibleContext().accessibleName = BetterEditorTabsBundle.message("popup.rule.applyNow")
        applyButton.isOpaque = false
        applyButton.addActionListener { applyToOpenTabs(service, groupId, actions.ruleApplied) }
        // Space presses a Swing button; Enter only presses a dialog's default button, and the popup has none
        applyButton.bindKey("ENTER") { if (applyButton.isEnabled) applyButton.doClick() }
        advanced.body.add(buttonRow(applyButton, textInset))
        updateApplyButton()
        advanced.prepareLayout()

        val ring = PopupFocusRing()
        listOf(nameField, swatches, splitRight, splitDown, ungroup, stashGroup, delete, advanced.focusTarget, rules.autoGroupBox, rules.directoryField.textField, rules.regexField, applyButton)
            .forEach(ring::register)
        ring.registerCombo(rules.kindCombo)
        ring.registerCombo(rules.moduleCombo)
        val root = JPanel()
        root.layout = BoxLayout(root, BoxLayout.Y_AXIS)
        root.background = JBUI.CurrentTheme.Popup.BACKGROUND
        root.border = JBUI.Borders.empty(
            JBUI.CurrentTheme.Popup.bodyTopInsetNoHeader(), 0, JBUI.CurrentTheme.Popup.bodyBottomInsetNoAd(), 0,
        )
        root.add(wrap(nameField, emptyBorder(0, textInset, JBUI.scale(FIELD_GAP), textInset)))
        root.add(wrap(swatches, emptyBorder(0, swatchInset, 0, swatchInset)))
        root.add(PopupSeparator())
        root.add(splitRight.aligned())
        root.add(splitDown.aligned())
        root.add(PopupSeparator())
        root.add(ungroup.aligned())
        root.add(stashGroup.aligned())
        root.add(delete.aligned())
        root.add(PopupSeparator())
        root.add(advanced.component)
        component = root
    }

    /** Enables [applyButton] while the rule as shown is ticked, valid and matches at least one ungrouped open tab. */
    private fun updateApplyButton() {
        val rule = rules.previewRule()
        applyButton.isEnabled = rule != null && previewService.previewMatches(rule).isNotEmpty()
    }

    /**
     * Sets the rule as shown and moves its matches into the group (see the class comment). Afterwards nothing matches any more, so the
     * button disables itself; the keyboard focus it had goes to the field of the rule, so Up / Down keep working.
     */
    private fun applyToOpenTabs(service: TabGroupsService, groupId: String, ruleApplied: (AutoGroupRule) -> Unit) {
        val rule = rules.previewRule() ?: return
        val hadFocus = applyButton.isFocusOwner
        service.applyRule(groupId, rule, false)
        service.moveRuleMatches(groupId)
        ruleApplied(rule)
        rules.matchesChanged()
        previewNow()
        updateApplyButton()
        if (hadFocus && !applyButton.isEnabled) rules.shownField.requestFocusInWindow()
    }

    /**
     * The row of [button]: at its preferred size (it never widens the popup), its right edge in line with the right edge of the rule's
     * fields (the same inset), followed by the gap the rule editor leaves under each of its rows.
     */
    private fun buttonRow(button: JButton, textInset: Int): JComponent =
        JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
            isOpaque = false
            background = JBUI.CurrentTheme.Popup.BACKGROUND // Islands: the rounded button fills its corners with this
            alignmentX = Component.LEFT_ALIGNMENT
            border = EmptyBorder(0, textInset, JBUI.scale(BUTTON_GAP), textInset)
            add(button)
        }

    private fun wrap(child: JComponent, border: Border): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            background = JBUI.CurrentTheme.Popup.BACKGROUND // Islands: rounded fields fill their corners with the parent's background
            this.border = border
            alignmentX = Component.LEFT_ALIGNMENT
            add(child, BorderLayout.CENTER)
        }

    /** Pixel insets that are already scaled (the popup selection insets come scaled from the platform). */
    private fun emptyBorder(top: Int, left: Int, bottom: Int, right: Int): Border =
        EmptyBorder(top, left, bottom, right)

    private fun JComponent.aligned(): JComponent = also { alignmentX = Component.LEFT_ALIGNMENT }

    private companion object {
        const val FIELD_GAP = 8

        /** Under the button: the rule editor's gap under its rows. */
        const val BUTTON_GAP = 6

        /** Left edge of field, first swatch and row texts: the selection inset plus the inner inset of a list popup (scaled). */
        fun textInset(): Int =
            JBUI.CurrentTheme.Popup.Selection.LEFT_RIGHT_INSET.get() + JBUI.CurrentTheme.Popup.Selection.innerInsets().left
    }
}

/** The thin line between popup blocks, painted like a list popup's separator (`Popup.separatorColor`, `Popup.separatorInsets`). */
private class PopupSeparator : JComponent() {
    init {
        alignmentX = Component.LEFT_ALIGNMENT
        isOpaque = false
    }

    override fun getPreferredSize(): Dimension {
        val insets = JBUI.CurrentTheme.Popup.separatorInsets()
        return Dimension(0, insets.top + 1 + insets.bottom)
    }

    override fun getMaximumSize(): Dimension = Dimension(Int.MAX_VALUE, preferredSize.height)

    override fun paintComponent(g: Graphics) {
        val insets = JBUI.CurrentTheme.Popup.separatorInsets()
        g.color = JBUI.CurrentTheme.Popup.separatorColor()
        g.fillRect(insets.left, insets.top, width - insets.left - insets.right, 1)
    }
}
