package dev.tabgroups

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.LabelPosition
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows

/** Settings | Tools | Tab Groups. */
class TabGroupConfigurable : BoundConfigurable("Tab Groups") {
    private val settings get() = TabGroupSettings.getInstance()
    private var enabled = true
    private var text = ""
    lateinit var textArea: JBTextArea
        private set

    override fun createPanel(): DialogPanel {
        load()
        return panel {
            row { checkBox("Show related files as one tab").bindSelected(::enabled) }
            row {
                textArea()
                    .label("Extensions that share a tab, one group per line:", LabelPosition.TOP)
                    .rows(8)
                    .align(AlignX.FILL)
                    .bindText(::text)
                    .comment("List as many extensions as you like, separated by commas. Buttons appear in this order.<br>Example: h, cpp, inl")
                    .validationOnInput { area -> errorIn(area.text)?.let { error(it) } }
                    .applyToComponent { textArea = this }
            }
            row { link("Restore default") { textArea.text = ExtensionGroups.DEFAULT.toString() } }
        }
    }

    override fun reset() {
        load()
        super.reset()
    }

    override fun apply() {
        errorIn(textArea.text)?.let { throw ConfigurationException(it) }
        super.apply()
        settings.update(enabled, ExtensionGroups.parse(text))
        // Show the text as it was understood, for example without leading dots.
        reset()
    }

    private fun load() {
        enabled = settings.enabled
        text = settings.groups.toString()
    }

    private fun errorIn(text: String): String? = runCatching { ExtensionGroups.parse(text) }.exceptionOrNull()?.message
}
