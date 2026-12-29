@file:Suppress("DEPRECATION")

package dev.tabgroups

import com.intellij.ide.actions.CloseAction
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions
import com.intellij.openapi.fileEditor.impl.tabActions.CloseTab
import com.intellij.openapi.keymap.ex.KeymapManagerEx
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.XmlSerializer
import com.intellij.testFramework.FileEditorManagerTestCase
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.InplaceButton
import com.intellij.util.ui.UIUtil
import com.intellij.ide.ui.UISettings
import com.intellij.ui.tabs.impl.ActionPanel
import com.intellij.ui.tabs.impl.JBTabsImpl
import java.awt.Component
import java.awt.Container
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JRootPane
import javax.swing.KeyStroke
import javax.swing.SwingConstants

/** Runs against the platform's real editor manager. Any error the platform logs fails the test. */
class TabGroupServiceTest : FileEditorManagerTestCase() {
    private lateinit var service: TabGroupService
    private val window: EditorWindow get() = manager!!.windows.first()

    override fun setUp() {
        super.setUp()
        configure("h, cpp")
        Disposer.register(testRootDisposable) { configure("h, cpp") }
        // The project's own service: its startup activity runs here too, and two services would fight over the tabs.
        service = TabGroupService.getInstance(project)
        service.start()
    }

    private fun configure(text: String) = TabGroupSettings.getInstance().update(true, ExtensionGroups.parse(text))
    private fun file(path: String): VirtualFile = myFixture.addFileToProject(path, "").virtualFile
    private fun settle() {
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }
    private fun open(vararg files: VirtualFile) = files.forEach { manager!!.openFile(it, true); settle() }
    private fun select(file: VirtualFile) { window.setSelectedComposite(file, true); settle() }
    private fun close(file: VirtualFile) { manager!!.closeFile(file, window); settle() }
    private fun visible(w: EditorWindow = window) =
        w.tabbedPane.tabs.tabs.filter { !it.isHidden }.map { (it.`object` as VirtualFile).name }
    private fun assertState(selected: String, vararg tabs: String) {
        assertEquals(tabs.toList(), visible())
        assertEquals(selected, window.selectedFile?.name)
        assertEquals(selected, (window.tabbedPane.tabs.selectedInfo?.`object` as VirtualFile).name)
        // The selected editor, and only that one, is attached to the tab area.
        val attached = window.tabbedPane.tabs.tabs.filter { it.component.parent != null }
        assertEquals(listOf(selected), attached.map { (it.`object` as VirtualFile).name })
    }

    fun testPairSharesATab() {
        open(file("a/Foo.h"), file("a/Foo.cpp"))
        assertState("Foo.cpp", "Foo.cpp")
        assertEquals(2, window.tabCount)
        assertEquals(2, service.groupedFiles.size)
    }

    fun testSwapKeepsPosition() {
        val h = file("a/Foo.h"); val cpp = file("a/Foo.cpp")
        open(file("a/A.txt"), h, cpp, file("a/B.txt"))
        select(h)
        assertState("Foo.h", "A.txt", "Foo.h", "B.txt")
        repeat(3) {
            select(cpp); assertState("Foo.cpp", "A.txt", "Foo.cpp", "B.txt")
            select(h); assertState("Foo.h", "A.txt", "Foo.h", "B.txt")
        }
    }

    fun testSwapKeepsPositionAfterEarlierTabCloses() {
        val a = file("a/A.txt"); val h = file("a/Foo.h"); val cpp = file("a/Foo.cpp")
        open(a, file("a/B.txt"), h, cpp, file("a/C.txt"))
        close(a)
        select(h)
        assertState("Foo.h", "B.txt", "Foo.h", "C.txt")
        select(cpp)
        assertState("Foo.cpp", "B.txt", "Foo.cpp", "C.txt")
    }

    fun testReopeningHiddenFileShowsIt() {
        val h = file("a/Foo.h")
        open(h, file("a/Foo.cpp"), file("a/B.txt"), h)
        assertState("Foo.h", "Foo.h", "B.txt")
    }

    fun testClosingVisibleMemberShowsTheOther() {
        val cpp = file("a/Foo.cpp")
        open(file("a/Foo.h"), cpp)
        close(cpp)
        assertState("Foo.h", "Foo.h")
        assertEmpty(service.groupedFiles)
    }

    fun testClosingHiddenMemberKeepsSelection() {
        val h = file("a/Foo.h")
        open(h, file("a/Foo.cpp"))
        close(h)
        assertState("Foo.cpp", "Foo.cpp")
    }

    fun testClosingNeighbourOfHiddenTab() {
        val b = file("a/B.txt")
        open(file("a/Foo.h"), file("a/Foo.cpp"), b)
        close(b)
        assertEquals(1, visible().size)
        assertEquals(visible().single(), window.selectedFile?.name)
    }

    fun testUnrelatedSameNameStaysSeparate() {
        open(file("M1/Public/Foo.h"), file("M2/Private/Foo.cpp"))
        assertEquals(listOf("Foo.h", "Foo.cpp"), visible())
    }

    fun testTurningOffShowsAllTabs() {
        open(file("a/Foo.h"), file("a/Foo.cpp"))
        TabGroupSettings.getInstance().update(enabled = false)
        try {
            service.regroup()
            assertEquals(setOf("Foo.h", "Foo.cpp"), visible().toSet())
        } finally {
            TabGroupSettings.getInstance().update(enabled = true)
        }
    }

    fun testSplitsAreIndependent() {
        val h = file("a/Foo.h"); val cpp = file("a/Foo.cpp")
        open(h, cpp)
        val second = window.split(SwingConstants.VERTICAL, true, cpp, true)!!
        settle()
        assertEquals(listOf("Foo.cpp"), visible(second))
        select(h)
        assertEquals(listOf("Foo.h"), visible())
        assertEquals(listOf("Foo.cpp"), visible(second))
    }

    private fun clickClose(name: String, place: String = ActionPlaces.EDITOR_TAB) {
        val info = window.tabbedPane.tabs.tabs.first { (it.`object` as VirtualFile).name == name }
        val action = (info.tabLabelActions as DefaultActionGroup).getChildren(ActionManager.getInstance())
            .filterIsInstance<CloseTab>().single()
        ActionUtil.performAction(action, event(action, info.`object` as VirtualFile, place))
        settle()
    }

    private fun event(action: AnAction, file: VirtualFile, place: String = ActionPlaces.KEYBOARD_SHORTCUT, target: EditorWindow = window): AnActionEvent {
        val context = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(CommonDataKeys.VIRTUAL_FILE, file)
            .add(CommonDataKeys.EDITOR, manager!!.selectedTextEditor)
            .add(EditorWindow.DATA_KEY, target)
            .add(CloseAction.CloseTarget.KEY, target.tabbedPane.tabs as CloseAction.CloseTarget)
            .build()
        return AnActionEvent.createEvent(action, context, null, place, ActionUiKind.NONE, null)
    }

    private fun perform(id: String, file: VirtualFile) {
        val action = ActionManager.getInstance().getAction(id)
        ActionUtil.performAction(action, event(action, file))
        settle()
    }

    fun testCloseButtonClosesBoth() {
        open(file("a/A.txt"), file("a/Foo.h"), file("a/Foo.cpp"))
        clickClose("Foo.cpp")
        assertState("A.txt", "A.txt")
        assertEquals(1, window.tabCount)
    }

    fun testCloseButtonOnBackgroundTabClosesBoth() {
        open(file("a/Foo.h"), file("a/Foo.cpp"), file("a/A.txt"))
        clickClose("Foo.cpp")
        assertState("A.txt", "A.txt")
        assertEquals(1, window.tabCount)
    }

    fun testCloseShortcutClosesBoth() {
        val cpp = file("a/Foo.cpp")
        open(file("a/A.txt"), file("a/Foo.h"), cpp)
        perform("CloseContent", cpp)
        assertState("A.txt", "A.txt")
        assertEquals(1, window.tabCount)
    }

    fun testClosingOtherTabKeepsPair() {
        open(file("a/Foo.h"), file("a/Foo.cpp"), file("a/A.txt"))
        clickClose("A.txt")
        assertEquals(2, window.tabCount)
        assertEquals(1, visible().size)
    }

    private fun clickSelected(button: Int, modifiers: Int = 0) {
        val tabs = window.tabbedPane.tabs
        // The platform finds the clicked tab by position, so the tabs need real bounds.
        tabs.component.setSize(800, 600)
        tabs.component.doLayout()
        val label = tabs.getTabLabel(tabs.selectedInfo!!)!!
        assertTrue(label.width > 10 && label.height > 10)
        for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
            label.dispatchEvent(MouseEvent(label, id, System.currentTimeMillis(), modifiers, 5, 5, 1, false, button))
        }
        settle()
    }

    fun testMiddleClickClosesBoth() {
        open(file("a/A.txt"), file("a/Foo.h"), file("a/Foo.cpp"))
        clickSelected(MouseEvent.BUTTON2)
        assertState("A.txt", "A.txt")
        assertEquals(1, window.tabCount)
    }

    private fun openNames() = window.fileList.map { it.name }.sorted()

    /** Opens A, the Foo pair, B, the Bar pair and C, leaving Foo.cpp selected. */
    private fun openTwoPairs(): VirtualFile {
        val foo = file("a/Foo.cpp")
        open(file("a/A.txt"), file("a/Foo.h"), foo, file("a/B.txt"), file("a/Bar.h"), file("a/Bar.cpp"), file("a/C.txt"))
        select(foo)
        assertEquals(listOf("A.txt", "Foo.cpp", "B.txt", "Bar.cpp", "C.txt"), visible())
        return foo
    }

    fun testCloseOthersKeepsWholePair() {
        perform("CloseAllEditorsButActive", openTwoPairs())
        assertState("Foo.cpp", "Foo.cpp")
        assertEquals(listOf("Foo.cpp", "Foo.h"), openNames())
    }

    fun testCloseOthersKeepsWholePairAfterSwap() {
        openTwoPairs()
        val h = window.fileList.first { it.name == "Foo.h" }
        select(h)
        perform("CloseAllEditorsButActive", h)
        assertState("Foo.h", "Foo.h")
        assertEquals(listOf("Foo.cpp", "Foo.h"), openNames())
    }

    fun testCloseOthersFromUnpairedTabClosesPairs() {
        openTwoPairs()
        val b = window.fileList.first { it.name == "B.txt" }
        select(b)
        perform("CloseAllEditorsButActive", b)
        assertEquals(listOf("B.txt"), openNames())
    }

    fun testCloseToTheLeft() {
        openTwoPairs()
        val bar = window.fileList.first { it.name == "Bar.cpp" }
        select(bar)
        perform("CloseAllToTheLeft", bar)
        assertEquals(listOf("Bar.cpp", "Bar.h", "C.txt"), openNames())
    }

    fun testCloseToTheRight() {
        perform("CloseAllToTheRight", openTwoPairs())
        assertEquals(listOf("A.txt", "Foo.cpp", "Foo.h"), openNames())
    }

    fun testCloseAllClosesHiddenFiles() {
        perform("CloseAllEditors", openTwoPairs())
        assertEmpty(manager!!.openFiles)
    }

    fun testCloseOthersInOneSplitIgnoresPairInAnother() {
        val h = file("a/Foo.h"); val cpp = file("a/Foo.cpp"); val a = file("a/A.txt")
        open(h, cpp)
        val first = window
        val second = first.split(SwingConstants.VERTICAL, true, h, true)!!
        settle()
        manager!!.openFile(a, second)
        settle()
        val action = ActionManager.getInstance().getAction("CloseAllEditorsButActive")
        ActionUtil.performAction(action, event(action, a, target = second))
        settle()
        assertEquals(listOf("A.txt"), second.fileList.map { it.name })
        assertEquals(2, first.tabCount)
    }

    fun testAltShiftClickClosesOthersAndKeepsWholePair() {
        openTwoPairs()
        clickSelected(MouseEvent.BUTTON1, InputEvent.ALT_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
        assertEquals(listOf("Foo.cpp", "Foo.h"), openNames())
        assertEmpty(service.groupClose.protectedFiles)
    }

    private fun buttonAction(index: Int) =
        (ActionManager.getInstance().getAction(SegmentGroup.ID) as SegmentGroup).getChildren(ActionManager.getInstance())[index]

    private fun button(index: Int, file: VirtualFile) =
        event(buttonAction(index), file).also(buttonAction(index)::update).presentation

    private fun performButton(index: Int, file: VirtualFile) {
        ActionUtil.performAction(buttonAction(index), event(buttonAction(index), file))
        settle()
    }

    private fun assertButton(index: Int, file: VirtualFile, state: SegmentState) {
        val presentation = button(index, file)
        assertTrue(presentation.isEnabledAndVisible)
        val extension = TabGroupSettings.getInstance().groups.groupOf(file.path)[index]
        assertEquals(SegmentIcon(".$extension", state), presentation.icon)
    }

    fun testUnopenedFileHasDimmedButtonThatOpensItInPlace() {
        val h = file("Mod/Public/UI/Foo.h"); val cpp = file("Mod/Private/UI/Foo.cpp")
        // The pair to the left has a hidden tab, which throws off where the platform puts new tabs.
        open(file("a/Bar.h"), file("a/Bar.cpp"), h, file("a/B.txt"), file("a/C.txt"))
        select(h)
        assertEquals("Foo", GroupTitleProvider().getEditorTabTitle(project, h))
        assertButton(HEADER, h, SegmentState.ACTIVE)
        assertButton(SOURCE, h, SegmentState.UNOPENED)

        performButton(SOURCE, h)
        assertState("Foo.cpp", "Bar.cpp", "Foo.cpp", "B.txt", "C.txt")
        assertButton(HEADER, cpp, SegmentState.OPEN)
        assertButton(SOURCE, cpp, SegmentState.ACTIVE)
    }

    /** Tab buttons only update inside a window, and test mode otherwise gives them an empty context. */
    private fun makeTabButtonsLive() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val top = generateSequence<Component>(window.tabbedPane.component) { it.parent }.last()
        val root = JRootPane().apply { contentPane.add(top) }
        Disposer.register(testRootDisposable) { root.contentPane.remove(top) }
    }

    /** Whether the button area of [name]'s tab draws anything. */
    private fun drawsButtons(name: String): Boolean {
        val tabs = window.tabbedPane.tabs as JBTabsImpl
        tabs.updateTabActions(false)
        val label = tabs.tabs.first { (it.`object` as VirtualFile).name == name }.tabLabel!!
        val panel = UIUtil.findComponentsOfType(label, ActionPanel::class.java).single()
        val size = panel.preferredSize
        if (size.width == 0) return false
        panel.setSize(size)
        UIUtil.uiTraverser(panel).filter(Container::class.java).forEach { it.doLayout() }
        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().let { panel.paint(it); it.dispose() }
        return (0 until size.width).any { x -> (0 until size.height).any { y -> image.getRGB(x, y) ushr 24 != 0 } }
    }

    fun testButtonsShowOnBackgroundTabs() {
        file("a/Bar.cpp")
        open(file("a/Foo.h"), file("a/Foo.cpp"), file("a/Bar.h"), file("a/A.txt"), file("a/B.txt"))
        makeTabButtonsLive()
        // Rider's own icons are blank in tests, so only the extension buttons can draw anything.
        assertFalse(drawsButtons("B.txt"))
        assertTrue(drawsButtons("Foo.cpp"))
        assertTrue(drawsButtons("Bar.h"))
    }

    fun testThreeExtensionsShareATab() {
        configure("h, cpp, inl")
        val h = file("M/Public/Foo.h"); val cpp = file("M/Private/Foo.cpp"); val inl = file("M/Public/Foo.inl")
        open(file("a/A.txt"), h, file("a/B.txt"))
        select(h)
        assertButton(0, h, SegmentState.ACTIVE)
        assertButton(1, h, SegmentState.UNOPENED)
        assertButton(2, h, SegmentState.UNOPENED)
        performButton(2, h)
        assertState("Foo.inl", "A.txt", "Foo.inl", "B.txt")
        performButton(1, inl)
        assertState("Foo.cpp", "A.txt", "Foo.cpp", "B.txt")
        assertButton(0, cpp, SegmentState.OPEN)
        assertEquals(5, window.tabCount)

        // Ctrl+O goes through them in the order of the settings.
        perform(SWITCH, cpp); assertState("Foo.inl", "A.txt", "Foo.inl", "B.txt")
        perform(SWITCH, inl); assertState("Foo.h", "A.txt", "Foo.h", "B.txt")
        perform(SWITCH, h); assertState("Foo.cpp", "A.txt", "Foo.cpp", "B.txt")

        clickClose("A.txt")
        assertState("Foo.cpp", "Foo.cpp", "B.txt")
        clickClose("Foo.cpp")
        assertEquals(listOf("B.txt"), openNames())
    }

    fun testSettingsChangeAppliesToOpenTabs() {
        val txt = file("a/Foo.txt"); val md = file("a/Foo.md")
        open(file("a/Foo.h"), file("a/Foo.cpp"), txt, md)
        makeTabButtonsLive()
        assertState("Foo.md", "Foo.cpp", "Foo.txt", "Foo.md")

        configure("h, cpp\ntxt, md, log")
        settle()
        assertState("Foo.md", "Foo.cpp", "Foo.md")
        assertTrue(drawsButtons("Foo.md"))
        assertButton(0, md, SegmentState.OPEN)
        assertFalse(button(2, md).isVisible)

        configure("txt, md")
        settle()
        assertState("Foo.md", "Foo.h", "Foo.cpp", "Foo.md")
        assertNull(GroupTitleProvider().getEditorTabTitle(project, window.fileList.first { it.name == "Foo.h" }))

        configure("")
        settle()
        assertEquals(4, visible().size)
        assertFalse(drawsButtons("Foo.md"))
    }

    fun testSettingsPage() {
        val page = TabGroupConfigurable()
        try {
            page.createComponent()
            page.reset()
            assertEquals("h, cpp", page.textArea.text)
            assertFalse(page.isModified)

            page.textArea.text = ".h, .cpp, .inl"
            assertTrue(page.isModified)
            page.apply()
            assertEquals(listOf(listOf("h", "cpp", "inl")), TabGroupSettings.getInstance().groups.groups)
            assertEquals("h, cpp, inl", page.textArea.text)
            assertFalse(page.isModified)

            page.textArea.text = "h"
            assertThrows(ConfigurationException::class.java) { page.apply() }
            assertEquals(listOf(listOf("h", "cpp", "inl")), TabGroupSettings.getInstance().groups.groups)
        } finally {
            page.disposeUIResources()
        }
    }

    fun testSettingsSurviveRestart() {
        configure("h, cpp, inl\nxaml, xaml.cs")
        val element = XmlSerializer.serialize(TabGroupSettings.getInstance().state)
        val loaded = TabGroupSettings()
        loaded.loadState(XmlSerializer.deserialize(element, TabGroupSettings.State::class.java))
        assertEquals(TabGroupSettings.getInstance().groups, loaded.groups)
        loaded.loadState(TabGroupSettings.State(true, "nonsense"))
        assertEquals(ExtensionGroups.DEFAULT, loaded.groups)
    }

    fun testNewTabOpensNextToSelectedTab() {
        val foo = openTwoPairs()
        open(file("a/New.txt"))
        assertState("New.txt", "A.txt", "Foo.cpp", "New.txt", "B.txt", "Bar.cpp", "C.txt")
        select(foo)
        open(file("a/New2.txt"))
        assertState("New2.txt", "A.txt", "Foo.cpp", "New2.txt", "New.txt", "B.txt", "Bar.cpp", "C.txt")
        select(window.fileList.first { it.name == "B.txt" })
        open(file("a/New3.txt"))
        assertEquals(listOf("A.txt", "Foo.cpp", "New2.txt", "New.txt", "B.txt", "New3.txt", "Bar.cpp", "C.txt"), visible())
        select(window.fileList.first { it.name == "A.txt" })
        open(file("a/New4.txt"))
        assertEquals("New4.txt", visible()[1])
    }

    fun testNewPairOpensNextToSelectedTab() {
        openTwoPairs()
        open(file("a/Baz.h"), file("a/Baz.cpp"))
        assertState("Baz.cpp", "A.txt", "Foo.cpp", "Baz.cpp", "B.txt", "Bar.cpp", "C.txt")
    }

    fun testNewTabPositionAfterSwapsAndCloses() {
        openTwoPairs()
        select(window.fileList.first { it.name == "Foo.h" })
        clickClose("A.txt")
        select(window.fileList.first { it.name == "Bar.h" })
        open(file("a/New.txt"))
        assertState("New.txt", "Foo.h", "B.txt", "Bar.h", "New.txt", "C.txt")
        select(window.fileList.first { it.name == "Foo.cpp" })
        open(file("a/New2.txt"))
        assertState("New2.txt", "Foo.cpp", "New2.txt", "B.txt", "Bar.h", "New.txt", "C.txt")
    }

    fun testClosingATabLeavesOtherPairsAlone() {
        openTwoPairs()
        clickClose("B.txt")
        assertState("Foo.cpp", "A.txt", "Foo.cpp", "Bar.cpp", "C.txt")
        // Closing the selected tab next to a pair must not flip that pair either.
        select(window.fileList.first { it.name == "C.txt" })
        clickClose("C.txt")
        assertEquals(listOf("A.txt", "Foo.cpp", "Bar.cpp"), visible())
        clickClose("A.txt")
        assertEquals(listOf("Foo.cpp", "Bar.cpp"), visible())
    }

    fun testReopenClosedTabReturnsToItsPlace() {
        openTwoPairs()
        val b = window.fileList.first { it.name == "B.txt" }
        select(b)
        clickClose("B.txt")
        assertEquals(listOf("A.txt", "Foo.cpp", "Bar.cpp", "C.txt"), visible())
        perform("ReopenClosedTab", b)
        assertEquals(listOf("A.txt", "Foo.cpp", "B.txt", "Bar.cpp", "C.txt"), visible())
    }

    fun testPreviewTabKeepsItsPlace() {
        openTwoPairs()
        val settings = UISettings.getInstance()
        val before = settings.openInPreviewTabIfPossible
        settings.openInPreviewTabIfPossible = true
        try {
            for (name in listOf("P1.txt", "P2.txt")) {
                manager!!.openFile(file("a/$name"), window, FileEditorOpenOptions(requestFocus = false, usePreviewTab = true))
                settle()
                assertEquals(listOf("A.txt", "Foo.cpp", name, "B.txt", "Bar.cpp", "C.txt"), visible())
            }
        } finally {
            settings.openInPreviewTabIfPossible = before
        }
    }

    fun testNewTabOpensAtEndWhenSetTo() {
        val settings = UISettings.getInstance()
        openTwoPairs()
        settings.openTabsAtTheEnd = true
        try {
            open(file("a/New.txt"))
            assertState("New.txt", "A.txt", "Foo.cpp", "B.txt", "Bar.cpp", "C.txt", "New.txt")
        } finally {
            settings.openTabsAtTheEnd = false
        }
    }

    fun testFirstOpenShowsButtonsAndTitleAtOnce() {
        val h = file("a/Foo.h"); file("a/Foo.cpp")
        open(h)
        makeTabButtonsLive()
        val action = buttonAction(SOURCE)
        ActionUtil.performAction(action, event(action, h))
        // No settle(): this is what the first repaint after the click would show.
        val info = window.tabbedPane.tabs.selectedInfo!!
        assertEquals("Foo.cpp", (info.`object` as VirtualFile).name)
        val buttons = UIUtil.findComponentsOfType(info.tabLabel, InplaceButton::class.java)
            .filter { it.isVisible }.mapNotNull { it.toolTipText }
        assertTrue("$buttons", buttons.any { "Foo.h" in it } && buttons.any { "Foo.cpp" in it })
        assertEquals("Foo", info.text)
    }

    fun testNoButtonsWithoutOtherFile() {
        val h = file("a/Alone.h")
        open(h)
        assertFalse(button(HEADER, h).isVisible)
        assertFalse(button(SOURCE, h).isVisible)
        assertNull(GroupTitleProvider().getEditorTabTitle(project, h))
    }

    fun testButtonFollowsFileCreationAndDeletion() {
        val h = file("a/Foo.h")
        open(h)
        assertFalse(button(SOURCE, h).isVisible)
        val cpp = file("a/Foo.cpp")
        settle()
        assertButton(SOURCE, h, SegmentState.UNOPENED)
        WriteAction.runAndWait<Throwable> { cpp.delete(this) }
        settle()
        assertFalse(button(SOURCE, h).isVisible)
    }

    fun testNoButtonsWhenTurnedOff() {
        val h = file("a/Foo.h")
        file("a/Foo.cpp")
        open(h)
        TabGroupSettings.getInstance().update(enabled = false)
        try {
            service.regroup()
            assertFalse(button(SOURCE, h).isVisible)
        } finally {
            TabGroupSettings.getInstance().update(enabled = true)
        }
    }

    fun testSwitchFileTogglesOpenPair() {
        val h = file("a/Foo.h"); val cpp = file("a/Foo.cpp")
        open(h, cpp)
        perform(SWITCH, cpp)
        assertState("Foo.h", "Foo.h")
        perform(SWITCH, h)
        assertState("Foo.cpp", "Foo.cpp")
    }

    fun testSwitchFileAsksRiderWhenOtherIsNotOpen() {
        val cpp = file("a/Foo.cpp")
        open(cpp)
        var asked: VirtualFile? = null
        val actions = ActionManager.getInstance()
        actions.registerAction(SwitchFileAction.RIDER_SWITCH_ACTION, object : AnAction() {
            override fun actionPerformed(e: AnActionEvent) { asked = e.getData(CommonDataKeys.VIRTUAL_FILE) }
        })
        try {
            perform(SWITCH, cpp)
            assertEquals(cpp, asked)
        } finally {
            actions.unregisterAction(SwitchFileAction.RIDER_SWITCH_ACTION)
        }
    }

    fun testSwitchFileOnlyEnabledForCpp() {
        val txt = file("a/A.txt"); val h = file("a/Foo.h")
        open(txt, h)
        val action = ActionManager.getInstance().getAction(SWITCH)
        fun enabled(file: VirtualFile) = event(action, file).also(action::update).presentation.isEnabled
        assertTrue(enabled(h))
        assertFalse(enabled(txt))
    }

    fun testCtrlOReachesSwitchFileWhenKeymapUsesItForOpenFile() {
        val ctrlO = KeyboardShortcut(KeyStroke.getKeyStroke("control O"), null)
        // Same shape as the Visual Studio keymap: a child of $default that binds Ctrl+O to OpenFile.
        val keymap = KeymapManagerEx.getInstanceEx().getKeymap("\$default")!!.deriveKeymap("test")
        keymap.addShortcut("OpenFile", ctrlO)
        val ids = keymap.getActionIdList(ctrlO)
        assertContainsElements(ids, "OpenFile", SWITCH)
        val actions = listOf("OpenFile", SWITCH).map { ActionManager.getInstance().getAction(it) }
        assertEquals(listOf(actions[1]), SwitchFilePromoter().promote(actions, DataContext.EMPTY_CONTEXT))
    }
}

private const val SWITCH = "CppTabGroups.SwitchFile"
private const val HEADER = 0
private const val SOURCE = 1
