package dev.tabgroups

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionResult
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.fileEditor.impl.tabActions.CloseTab
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFilePreCloseCheck
import com.intellij.util.ui.UIUtil
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

/** Closes that treat a tab as a unit. "Close Unmodified" and "Close Read-Only" are about single files, so they are absent. */
private val CLOSE_ACTION_IDS = setOf(
    "CloseContent", "CloseEditor", "CloseAllEditors", "CloseAllEditorsButActive",
    "CloseAllUnpinnedEditors", "CloseAllToTheLeft", "CloseAllToTheRight",
)

/**
 * Makes the user's closes apply to whole groups.
 *
 * Hidden files may not close while the platform closes tabs. Afterwards each one follows its visible file:
 * it closes if that was closed, and stays if that stayed.
 *
 * Only explicit closes count. The platform also closes files when it moves a tab to another split,
 * and those must not take the other file with them.
 */
class GroupClose(private val project: Project, private val service: TabGroupService) {
    private var before: List<OpenGroup> = emptyList()

    /** Files that must stay open for now. */
    var protectedFiles: Set<VirtualFile> = emptySet()
        private set

    fun begin(window: EditorWindow?) {
        val target = window ?: FileEditorManagerEx.getInstanceEx(project).currentWindow
        before = service.openGroups()
        // Only this split: a file hidden here can be the visible one elsewhere.
        protectedFiles = before.filter { it.window == target }.flatMapTo(HashSet()) { it.others }
    }

    fun end() {
        val groups = before
        before = emptyList()
        protectedFiles = emptySet()
        service.closeRestOf(groups)
    }
}

class CloseActionListener(
    private val project: Project,
    private val service: TabGroupService,
    private val close: GroupClose,
) : AnActionListener {
    override fun beforeActionPerformed(action: AnAction, event: AnActionEvent) {
        if (applies(action, event)) close.begin(event.getData(EditorWindow.DATA_KEY))
    }

    override fun afterActionPerformed(action: AnAction, event: AnActionEvent, result: AnActionResult) {
        if (applies(action, event)) close.end()
        if (event.project == project && ActionManager.getInstance().getId(action) == "ReopenClosedTab") {
            FileEditorManagerEx.getInstanceEx(project).currentWindow?.let(service::restorePosition)
        }
    }

    private fun applies(action: AnAction, event: AnActionEvent) = event.project == project &&
        (action is CloseTab || ActionManager.getInstance().getId(action) in CLOSE_ACTION_IDS)
}

/** Handles middle-click and Shift+click, which run no action. With Alt, Shift+click closes the other tabs. */
class CloseClickListener(private val project: Project, private val window: EditorWindow, private val close: GroupClose) : MouseAdapter() {
    override fun mousePressed(e: MouseEvent) {
        if (UIUtil.isCloseClick(e, MouseEvent.MOUSE_PRESSED)) close.begin(window)
    }

    override fun mouseReleased(e: MouseEvent) {
        if (!UIUtil.isCloseClick(e, MouseEvent.MOUSE_RELEASED)) return
        // Later, so the platform's own listener has closed its tabs whatever the listener order.
        ApplicationManager.getApplication().invokeLater(close::end, project.disposed)
    }
}

class HiddenFileCloseCheck : VirtualFilePreCloseCheck {
    override fun canCloseFile(file: VirtualFile): Boolean =
        ProjectManager.getInstance().openProjects.none { file in it.serviceIfCreated<TabGroupService>()?.groupClose?.protectedFiles.orEmpty() }

    // The default lets one protected file block the whole batch.
    override fun filterFilesToClose(files: Collection<VirtualFile>): Collection<VirtualFile> = files.filter(::canCloseFile)
}
