package dev.tabgroups

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.ui.tabs.TabInfo
import com.intellij.ui.tabs.TabsListener
import com.intellij.ui.tabs.impl.JBTabsImpl
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.Collections
import java.util.WeakHashMap

/** A group shown as one tab in [window]: the [visible] file and the [others] hidden behind it. */
data class OpenGroup(val window: EditorWindow, val visible: VirtualFile, val others: List<VirtualFile>)

/**
 * Keeps one visible tab per group of related files in each split.
 *
 * Every open file keeps its own platform tab; the inactive ones are hidden with [TabInfo.isHidden].
 * All use of platform internals for that belongs in this class. Call it on the EDT only.
 */
@Service(Service.Level.PROJECT)
class TabGroupService(private val project: Project) : Disposable {
    private val watchedTabs = Collections.newSetFromMap(WeakHashMap<JBTabsImpl, Boolean>())

    /** Tabs hidden by us. The platform also hides a tab while it is dragged, and those must be left alone. */
    private val hiddenByUs = Collections.newSetFromMap(WeakHashMap<TabInfo, Boolean>())
    private var closing = false
    val groupClose = GroupClose(project, this)

    /** Tabs that were hidden when the current close began. */
    private val hiddenBeforeClose = Collections.newSetFromMap(WeakHashMap<TabInfo, Boolean>())

    /** Where closed files were, counting visible tabs only. */
    private val closedPositions = WeakHashMap<VirtualFile, Int>()
    private var started = false

    /** Files whose tab holds another open file. */
    var groupedFiles: Set<VirtualFile> = emptySet()
        private set

    /**
     * Read by the title provider on background threads.
     * Files whose tab shows extension buttons: grouped ones, and those whose other file exists but is not open.
     */
    @Volatile
    var labelledFiles: Set<VirtualFile> = emptySet()
        private set

    /** The other files of each open file's group that exist on disk, by extension. */
    private var counterparts: Map<VirtualFile, Map<String, VirtualFile>> = emptyMap()

    private val settings get() = TabGroupSettings.getInstance()

    fun start() {
        if (started) return
        started = true
        val connection = project.messageBus.connect(this)
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
                regroup()
                refreshCounterparts()
            }

            override fun selectionChanged(event: FileEditorManagerEvent) = regroup()
            override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                for (window in windows()) tabsOf(window)?.let(::selectShownMember)
                closing = false
                regroup()
                hiddenBeforeClose.clear()
            }
        })
        connection.subscribe(FileEditorManagerListener.Before.FILE_EDITOR_MANAGER, object : FileEditorManagerListener.Before {
            override fun beforeFileClosed(source: FileEditorManager, file: VirtualFile) {
                // The platform may pick any tab to select next, and logs an error if that tab is hidden.
                closing = true
                windows().filter { it.isFileOpen(file) }.forEach { prepareClose(it, file) }
            }
        })
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { it !is VFileContentChangeEvent && affectsCounterparts(it) }) refreshCounterparts()
            }
        })
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(AnActionListener.TOPIC, CloseActionListener(project, this, groupClose))
        rebuildButtons()
        regroup()
        refreshCounterparts()
    }

    // A folder can bring in or take away any number of files.
    private fun affectsCounterparts(event: VFileEvent) =
        settings.groups.extensionOf(event.path) != null || event is VFilePropertyChangeEvent || event.file?.isDirectory == true

    /** Looks for the other files of each open file's group, in the background because it reads the disk. */
    private fun refreshCounterparts() {
        if (project.isDisposed) return
        val groups = settings.groups
        ReadAction.nonBlocking<Map<VirtualFile, Map<String, VirtualFile>>> {
            FileEditorManager.getInstance(project).openFiles.filter { it.isValid }.associateWith { file ->
                (groups.groupOf(file.path) - setOfNotNull(groups.extensionOf(file.path))).mapNotNull { extension ->
                    groups.counterpartPaths(file.path, extension).firstNotNullOfOrNull(file.fileSystem::findFileByPath)
                        ?.let { extension to it }
                }.toMap()
            }.filterValues { it.isNotEmpty() }
        }
            .expireWith(this)
            .coalesceBy(this)
            .finishOnUiThread(ModalityState.any()) {
                counterparts = it
                regroup()
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    /** Whether [file] has another file in its group on disk, open or not. */
    private fun hasCounterpart(file: VirtualFile) = counterparts[file].orEmpty().values.any { it.isValid }

    /** Applies changed settings to the open tabs. */
    fun settingsChanged() {
        if (!started) return
        counterparts = emptyMap()
        rebuildButtons()
        regroup()
        refreshCounterparts()
    }

    /** Recreates the buttons of all open tabs, because a tab fixes their number when it is created. */
    private fun rebuildButtons() {
        (ActionManager.getInstance().getAction(SegmentGroup.ID) as? SegmentGroup)?.sync()
        for (window in windows()) {
            tabsOf(window)?.tabs?.forEach { info -> info.tabLabel?.setTabActions(info.tabLabelActions) }
        }
    }

    fun open(window: EditorWindow, file: VirtualFile) {
        if (window.isFileOpen(file)) window.setSelectedComposite(file, true)
        else FileEditorManagerEx.getInstanceEx(project).openFile(file, window, FileEditorOpenOptions(requestFocus = true))
    }

    fun openGroups(): List<OpenGroup> = windows().flatMap { window ->
        val tabs = tabsOf(window)?.tabs.orEmpty()
        tabs.filter { it !in hiddenByUs }.mapNotNull { info ->
            val others = tabs.filter { it in hiddenByUs && sameGroup(it, info) }.mapNotNull { it.file }
            info.file?.takeIf { others.isNotEmpty() }?.let { OpenGroup(window, it, others) }
        }
    }

    /** Closes the hidden files, except pinned ones, of every group in [before] whose visible file has been closed since. */
    fun closeRestOf(before: List<OpenGroup>) {
        val manager = FileEditorManagerEx.getInstanceEx(project)
        for (group in before) {
            if (group.window.isDisposed || group.window.isFileOpen(group.visible)) continue
            group.others.filter { group.window.isFileOpen(it) && !group.window.isFilePinned(it) }.forEach { manager.closeFileWithChecks(it, group.window) }
        }
    }

    fun regroup() {
        if (closing || project.isDisposed) return
        val grouped = HashSet<VirtualFile>()
        for (window in windows()) {
            val tabs = tabsOf(window) ?: continue
            if (watchedTabs.add(tabs)) watch(window, tabs)

            val groups = tabs.tabs.groupBy { info -> if (settings.enabled) info.file?.let { settings.groups.keyOf(it.path) } else null }
            for ((key, members) in groups) {
                if (key == null || members.size < 2) {
                    members.forEach(::show)
                    continue
                }
                members.mapNotNullTo(grouped) { it.file }
                val keep = members.firstOrNull { it == tabs.selectedInfo } ?: members.firstOrNull { !it.isHidden && it !in hiddenBeforeClose }
                    ?: members.firstOrNull { !it.isHidden } ?: members.first()
                show(keep)
                members.forEach { if (it != keep) hide(it) }
            }
        }
        groupedFiles = grouped
        val labelled = HashSet(grouped)
        if (settings.enabled) windows().flatMap { it.fileList }.filterTo(labelled, ::hasCounterpart)
        val changed = (labelled - labelledFiles) + (labelledFiles - labelled)
        labelledFiles = labelled
        val manager = FileEditorManager.getInstance(project)
        changed.filter { it.isValid }.forEach(manager::updateFilePresentation)
        windows().mapNotNull(::tabsOf).forEach(::refreshLabels)
    }

    /** Applies titles and buttons now. The platform does it a moment after a tab opens, which shows as a flicker. */
    private fun refreshLabels(tabs: JBTabsImpl) {
        for (info in tabs.tabs) {
            val file = info.file?.takeIf { it in labelledFiles } ?: continue
            val title = settings.groups.baseName(file.path)
            if (info.text != title) info.setText(title)
        }
        tabs.updateTabActions(false)
    }

    /**
     * The file with [extension] in [file]'s group: the one open in [window] if there is one, otherwise the one on disk.
     * This is [file] itself for its own extension.
     */
    fun member(window: EditorWindow, file: VirtualFile, extension: String): VirtualFile? {
        val groups = settings.groups
        if (groups.extensionOf(file.path) == extension) return file
        val key = groups.keyOf(file.path) ?: return null
        return window.fileList.firstOrNull { groups.extensionOf(it.path) == extension && groups.keyOf(it.path) == key }
            ?: counterparts[file]?.get(extension)?.takeIf { it.isValid }
    }

    /** The next existing file in [file]'s group, in the order of the settings and wrapping around. */
    fun next(window: EditorWindow, file: VirtualFile): VirtualFile? {
        if (!settings.enabled) return null
        val extensions = settings.groups.groupOf(file.path)
        val own = extensions.indexOf(settings.groups.extensionOf(file.path))
        return (1 until extensions.size).firstNotNullOfOrNull { member(window, file, extensions[(own + it) % extensions.size]) }
    }

    private fun watch(window: EditorWindow, tabs: JBTabsImpl) {
        tabs.addTabMouseListener(CloseClickListener(project, window, groupClose))
        tabs.addListener(object : TabsListener {
            // Not in beforeSelectionChanged: changing visibility there makes the platform restore the old selection.
            override fun selectionChanged(oldSelection: TabInfo?, newSelection: TabInfo?) {
                if (newSelection != null) reveal(tabs, newSelection)
                regroup()
            }
        })
    }

    /**
     * Shows [info] in the place of its visible group member. The platform places tabs without regard to hidden ones,
     * so both new and previously hidden tabs can be somewhere else.
     */
    private fun reveal(tabs: JBTabsImpl, info: TabInfo) {
        show(info)
        val visible = visibleTabs(tabs)
        val replaced = visible.firstOrNull { it != info && sameGroup(it, info) } ?: return
        applyOrder(tabs, visible.apply { remove(info); add(indexOf(replaced) + 1, info) })
    }

    /** Unhides every tab in [window] in a stable order: each hidden tab right after the one that stood for it. */
    private fun prepareClose(window: EditorWindow, file: VirtualFile) {
        val tabs = tabsOf(window) ?: return
        val hidden = tabs.tabs.filter { it in hiddenByUs }
        val visible = visibleTabs(tabs)
        val order = visible.flatMapTo(ArrayList()) { shown -> listOf(shown) + hidden.filter { sameGroup(it, shown) } }

        val closed = tabs.tabs.firstOrNull { it.file == file }
        val position = visible.indexOfFirst { it == closed || closed != null && sameGroup(it, closed) }
        if (position >= 0) closedPositions[file] = position
        if (closed != null && window.getComposite(file)?.isPreview == true) {
            // A new preview tab replaces the old one, but the platform counted hidden tabs when placing it.
            val replacement = order.firstOrNull { it != closed && it.file?.let(window::getComposite)?.isPreview == true }
            if (replacement != null) order.apply { remove(replacement); add(indexOf(closed) + 1, replacement) }
        }

        hiddenBeforeClose.addAll(hidden)
        hidden.forEach(::show)
        applyOrder(tabs, order)
    }

    /** If closing a tab selected the hidden half of a pair, selects the half that was showing instead. */
    private fun selectShownMember(tabs: JBTabsImpl) {
        val selected = tabs.selectedInfo?.takeIf { it in hiddenBeforeClose } ?: return
        val shown = tabs.tabs.firstOrNull { it !in hiddenBeforeClose && sameGroup(it, selected) } ?: return
        tabs.select(shown, false)
    }

    /** Puts a reopened file back where it was. The platform's own position counts hidden tabs. */
    fun restorePosition(window: EditorWindow) {
        val tabs = tabsOf(window) ?: return
        val info = tabs.selectedInfo ?: return
        val position = closedPositions.remove(info.file ?: return) ?: return
        val visible = visibleTabs(tabs)
        if (visible.remove(info)) applyOrder(tabs, visible.apply { add(position.coerceAtMost(size), info) })
    }

    private fun visibleTabs(tabs: JBTabsImpl) = tabs.tabs.filterTo(ArrayList()) { !it.isHidden }

    private fun applyOrder(tabs: JBTabsImpl, order: List<TabInfo>) {
        if (visibleTabs(tabs) == order) return
        val indexes = order.withIndex().associate { (index, tab) -> tab to index }
        tabs.sortTabs(compareBy { indexes[it] ?: Int.MAX_VALUE })
    }

    private fun sameGroup(a: TabInfo, b: TabInfo): Boolean {
        val key = a.file?.let { settings.groups.keyOf(it.path) } ?: return false
        return key == b.file?.let { settings.groups.keyOf(it.path) }
    }

    private fun hide(info: TabInfo) {
        if (info.isHidden) return
        hiddenByUs.add(info)
        info.isHidden = true
    }

    private fun show(info: TabInfo) {
        if (hiddenByUs.remove(info)) info.isHidden = false
    }

    private fun windows(): Array<EditorWindow> = FileEditorManagerEx.getInstanceEx(project).windows

    private fun tabsOf(window: EditorWindow): JBTabsImpl? = window.tabbedPane.tabs as? JBTabsImpl

    private val TabInfo.file: VirtualFile? get() = `object` as? VirtualFile

    override fun dispose() {}

    companion object {
        fun getInstance(project: Project): TabGroupService = project.service()
    }
}
