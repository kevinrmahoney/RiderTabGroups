package dev.tabgroups

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPromoter
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile

/** Goes to the next file in the current file's group, opening it if needed. For a header and source file, that is the other one. */
class SwitchFileAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    // Disabled where there is nothing to switch to, so the shortcut keeps its usual meaning there.
    override fun update(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible =
            e.project != null && e.getData(CommonDataKeys.EDITOR) != null && file != null &&
                (isCpp(file) || file in e.project!!.service<TabGroupService>().labelledFiles)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val window = e.getData(EditorWindow.DATA_KEY) ?: FileEditorManagerEx.getInstanceEx(project).currentWindow ?: return
        val service = TabGroupService.getInstance(project)
        val next = service.next(window, file)
        if (next != null) {
            service.open(window, next)
            return
        }
        if (!isCpp(file)) return
        // Rider knows the project, so it finds counterparts that a path rule would miss.
        val riderAction = ActionManager.getInstance().getAction(RIDER_SWITCH_ACTION) ?: return
        val event = AnActionEvent.createEvent(riderAction, e.dataContext, null, e.place, e.uiKind, e.inputEvent)
        ActionUtil.performAction(riderAction, event)
    }

    private fun isCpp(file: VirtualFile) = file.extension?.lowercase() in CPP_EXTENSIONS

    companion object {
        const val RIDER_SWITCH_ACTION = "SwitchHeaderSource"

        /** Files that Rider's own command handles. */
        private val CPP_EXTENSIONS = setOf("h", "hpp", "hh", "hxx", "inl", "c", "cc", "cpp", "cxx")
    }
}

/** Puts [SwitchFileAction] ahead of other actions on the same shortcut. It is skipped where it is disabled. */
class SwitchFilePromoter : ActionPromoter {
    override fun promote(actions: List<AnAction>, context: DataContext): List<AnAction> =
        actions.filterIsInstance<SwitchFileAction>()
}
