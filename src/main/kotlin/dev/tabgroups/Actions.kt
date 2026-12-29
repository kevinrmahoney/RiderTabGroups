package dev.tabgroups

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.ui.tabs.impl.JBEditorTabs

/** The extension buttons on every tab: as many as the largest group needs. Tabs hide those they do not use. */
class SegmentGroup : DefaultActionGroup(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    /** Matches the number of buttons to the settings. Existing tabs keep their old buttons until rebuilt. */
    fun sync() {
        val needed = TabGroupSettings.getInstance().groups.groups.maxOfOrNull { it.size } ?: 0
        if (childrenCount == needed) return
        removeAll()
        repeat(needed) { add(SegmentAction(it)) }
    }

    companion object {
        const val ID = "CppTabGroups.Buttons"
    }
}

/** The button for the extension at [index] in a tab's group. It opens the file if it is not open yet. */
class SegmentAction(private val index: Int) : DumbAwareAction() {
    // Tab buttons are only allowed to update on the EDT.
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = false
        val service = e.project?.let(TabGroupService::getInstance) ?: return
        val window = e.getData(EditorWindow.DATA_KEY) ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { it in service.labelledFiles } ?: return
        val extension = TabGroupSettings.getInstance().groups.groupOf(file.path).getOrNull(index) ?: return
        val target = service.member(window, file, extension) ?: return
        val state = when {
            target == file -> SegmentState.ACTIVE
            window.isFileOpen(target) -> SegmentState.OPEN
            else -> SegmentState.UNOPENED
        }
        e.presentation.isEnabledAndVisible = true
        // Without this mark, meant for the unsaved-changes dot, buttons are not drawn on background tabs.
        e.presentation.putClientProperty(JBEditorTabs.MARK_MODIFIED_KEY, true)
        e.presentation.setText(if (state == SegmentState.UNOPENED) "Open ${target.name}" else target.name, false)
        e.presentation.icon = SegmentIcon(".$extension", state)
        e.presentation.hoveredIcon = SegmentIcon(".$extension", SegmentState.ACTIVE)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val service = e.project?.let(TabGroupService::getInstance) ?: return
        val window = e.getData(EditorWindow.DATA_KEY) ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val extension = TabGroupSettings.getInstance().groups.groupOf(file.path).getOrNull(index) ?: return
        service.open(window, service.member(window, file, extension) ?: return)
    }
}

class ToggleGroupingAction : ToggleAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun isSelected(e: AnActionEvent) = TabGroupSettings.getInstance().enabled

    override fun setSelected(e: AnActionEvent, state: Boolean) = TabGroupSettings.getInstance().update(enabled = state)
}
