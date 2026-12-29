package dev.tabgroups

import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/** Drops the extension from tabs with extension buttons, because the buttons show it. */
class GroupTitleProvider : EditorTabTitleProvider {
    override fun getEditorTabTitle(project: Project, file: VirtualFile): String? =
        if (file in TabGroupService.getInstance(project).labelledFiles) TabGroupSettings.getInstance().groups.baseName(file.path) else null
}
