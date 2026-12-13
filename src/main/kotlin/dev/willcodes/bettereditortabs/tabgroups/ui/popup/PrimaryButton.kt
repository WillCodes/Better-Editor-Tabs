package dev.willcodes.bettereditortabs.tabgroups.ui.popup

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import java.awt.Dimension
import java.awt.Font
import javax.swing.JButton

/**
 * A button with the look of a dialog's default button (filled in the accent colour) while it is enabled, and the look of an ordinary
 * disabled button while it is not.
 *
 * The look comes from the IDE's button UI: [DarculaButtonUI.DEFAULT_STYLE_KEY] (public, the client property `JButton.styleDefault`)
 * paints a button as a default button without making it the root pane's default button, so Enter in the popup's other controls is
 * not taken. The style is switched off while the button is disabled: the UI paints a disabled default button in its own way, and it
 * must look exactly like the other disabled buttons.
 *
 * The UI paints a default button's text bold on Windows and Linux but measures the button with the regular font, so the preferred
 * width makes room for the bold text in both states: the button keeps its size when it is enabled or disabled, nothing beside or
 * below it moves, and the bold text is never cut.
 */
internal class PrimaryButton(text: String) : JButton(text) {
    init {
        updateStyle()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        updateStyle()
    }

    /** True while the default-button look is on (enabled). */
    val isPrimaryStyle: Boolean get() = getClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY) == java.lang.Boolean.TRUE

    private fun updateStyle() {
        putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, if (isEnabled) java.lang.Boolean.TRUE else null)
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        if (isPreferredSizeSet) return size
        val text = text ?: return size
        val regular = font ?: return size
        val extra = getFontMetrics(regular.deriveFont(Font.BOLD)).stringWidth(text) - getFontMetrics(regular).stringWidth(text)
        return if (extra > 0) Dimension(size.width + extra, size.height) else size
    }
}
