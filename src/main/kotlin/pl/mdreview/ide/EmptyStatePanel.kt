package pl.mdreview.ide

import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.FlowLayout
import java.awt.GridBagLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingConstants

/**
 * A notice shown in place of the rendered page, centered in the viewer: an icon, a bold title, gray details,
 * a row of buttons and an optional link. Used for a file over the size limit, a failed render, the AsciiDoc
 * runtime starting and a runtime without JCEF.
 *
 * @param details plain text; each line is shown on its own line.
 */
internal class EmptyStatePanel(
    icon: Icon?,
    title: String,
    details: String? = null,
    buttons: List<Pair<String, () -> Unit>> = emptyList(),
    link: Pair<String, () -> Unit>? = null,
) : JPanel(GridBagLayout()) {

    /** The title label, so a test can read what the notice says. */
    internal val titleLabel = JBLabel(title).apply { font = JBFont.label().asBold() }

    init {
        val column = JPanel(VerticalLayout(JBUI.scale(8), SwingConstants.CENTER)).apply { isOpaque = false }
        if (icon != null) column.add(JBLabel(icon))
        column.add(titleLabel)
        if (!details.isNullOrBlank()) {
            for (line in details.lines()) {
                column.add(JBLabel(line).apply {
                    foreground = UIUtil.getContextHelpForeground()
                    setCopyable(true)
                })
            }
        }
        if (buttons.isNotEmpty()) {
            val row = JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(8), 0)).apply { isOpaque = false }
            for ((text, action) in buttons) row.add(JButton(text).apply { addActionListener { action() } })
            column.add(row)
        }
        if (link != null) column.add(ActionLink(link.first) { link.second() })
        add(column)
    }
}
