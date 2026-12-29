package dev.tabgroups

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JLabel

enum class SegmentState { ACTIVE, OPEN, UNOPENED }

/** Draws an extension as text, because tab buttons can only show icons. Equality avoids needless repaints. */
data class SegmentIcon(private val text: String, private val state: SegmentState) : Icon {
    private val font get() = JBUI.Fonts.smallFont()

    override fun getIconWidth() = JLabel().getFontMetrics(font).stringWidth(text) + JBUI.scale(6)

    override fun getIconHeight() = JBUI.scale(16)

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            if (state == SegmentState.ACTIVE) {
                g2.color = JBUI.CurrentTheme.ActionButton.pressedBackground()
                g2.fillRoundRect(x, y, iconWidth, iconHeight, JBUI.scale(6), JBUI.scale(6))
            }
            g2.font = font
            g2.color = if (state == SegmentState.UNOPENED) NamedColorUtil.getInactiveTextColor() else UIUtil.getLabelForeground()
            val metrics = g2.fontMetrics
            g2.drawString(text, x + (iconWidth - metrics.stringWidth(text)) / 2, y + (iconHeight - metrics.height) / 2 + metrics.ascent)
        } finally {
            g2.dispose()
        }
    }
}
