package pl.mdreview.ide

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffContext
import com.intellij.diff.DiffContextEx
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.project.Project
import pl.mdreview.api.LineRange
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.EmptyContent
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.HyperlinkLabel
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefApp
import com.intellij.util.ui.UIUtil
import pl.mdreview.api.BlockInfo
import pl.mdreview.api.BlockStatus
import pl.mdreview.api.DocumentFormat
import pl.mdreview.api.RenderedDiff
import pl.mdreview.api.ViewMode
import java.awt.event.ComponentEvent
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

class RenderedDiffViewerTest : BasePlatformTestCase() {

    private class FakeAsciiDocRuntime : AsciiDocSupport.Runtime {
        var ready = false
        val prepared = mutableListOf<() -> Unit>()

        override fun isReady() = ready
        override fun prepare(onReady: () -> Unit) {
            prepared += onReady
        }
    }

    override fun tearDown() {
        try {
            AsciiDocSupport.uninstall()
        } finally {
            super.tearDown()
        }
    }

    fun `test external link schemes are case insensitive`() {
        assertTrue(isExternalLink("HTTPS://example.com/path"))
        assertTrue(isExternalLink("HtTp://example.com/path"))
        assertTrue(isExternalLink("MAILTO:user@example.com"))
        assertFalse(isExternalLink("file:///tmp/readme.md"))
        assertFalse(isExternalLink("ftp://example.com/file"))
    }

    private class RecordingView : RenderedDiffView {
        val shown = mutableListOf<RenderedDiff>()
        val visited = mutableListOf<Int>()
        var actions: BlockActions? = null
        override val component: JComponent = JPanel()
        override fun show(diff: RenderedDiff) {
            shown += diff
        }
        override fun show(diff: RenderedDiff, actions: BlockActions) {
            this.actions = actions
            show(diff)
        }
        override fun refreshTheme() = Unit
        override fun goTo(blockIdx: Int) {
            visited += blockIdx
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for the viewer to render" }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(10)
        }
    }

    private fun content(name: String, text: String) =
        DiffContentFactory.getInstance().create(project, myFixture.addFileToProject(name, text).virtualFile) as DocumentContent

    private fun open(
        request: SimpleDiffRequest,
        mode: ViewMode,
        context: DiffContext = TestDiffContext(project),
    ): Pair<RenderedDiffViewer, RecordingView> {
        val view = RecordingView()
        val viewer = RenderedDiffViewer(context, request, mode) { _, _ -> view }
        Disposer.register(testRootDisposable, Disposable { viewer.dispose() })
        viewer.init()
        return viewer to view
    }

    fun `test viewer renders a simple diff request`() {
        val request = SimpleDiffRequest("test", content("old.md", "# Title\n\nold text\n"), content("new.md", "# Title\n\nnew text\n"), "old", "new")
        val (_, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        val diff = view.shown.last()
        assertEquals(listOf(BlockStatus.MODIFIED), diff.changes.map { it.status })
        assertTrue(diff.bodyHtml.contains("data-side=\"left\""))
    }

    fun `test the status counts each kind of change and a move once`() {
        fun block(idx: Int, status: BlockStatus, movedFrom: Int? = null, movedTo: Int? = null) =
            BlockInfo(idx, status, null, null, movedFrom = movedFrom, movedTo = movedTo)
        val changes = listOf(
            block(1, BlockStatus.ADDED),
            block(2, BlockStatus.ADDED),
            block(3, BlockStatus.MODIFIED),
            block(4, BlockStatus.REMOVED, movedTo = 7),
            block(7, BlockStatus.ADDED, movedFrom = 4),
        )
        assertEquals(listOf("2 added", "1 changed", "1 moved"), RenderedDiffViewer.changeSummary(changes))
        assertEmpty(RenderedDiffViewer.changeSummary(emptyList()))
    }

    fun `test a file over the size limit shows its size and renders anyway on request`() {
        val settings = MarkdownReviewSettings.getInstance()
        val lines = settings.largeFileLines
        settings.largeFileLines = 3
        try {
            val request = SimpleDiffRequest("test", content("old.md", "# A\n\none\n\ntwo\n"), content("new.md", "# A\n\none\n\nthree\n"), "old", "new")
            val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
            waitFor { UIUtil.findComponentOfType(viewer.component, EmptyStatePanel::class.java) != null }
            val notice = UIUtil.findComponentOfType(viewer.component, EmptyStatePanel::class.java)!!
            assertEquals("File too large to render", notice.titleLabel.text)
            val details = UIUtil.findComponentsOfType(notice, JBLabel::class.java).map { it.text.orEmpty() }
            assertTrue(details.toString(), details.any { it.contains("Left: 6 lines, 1 KB") && it.contains("Right: 6 lines, 1 KB") })
            assertTrue(details.toString(), details.any { it.contains("Limit: 3 lines") })
            assertEmpty(view.shown)

            UIUtil.findComponentsOfType(notice, JButton::class.java).single { it.text == "Render Anyway" }.doClick()
            waitFor { view.shown.isNotEmpty() }
        } finally {
            settings.largeFileLines = lines
        }
    }

    fun `test a failed render says what failed and offers a retry`() {
        val request = SimpleDiffRequest("test", content("old.md", "old\n"), content("new.md", "new\n"), "old", "new")
        val (viewer, _) = open(request, ViewMode.SIDE_BY_SIDE)
        val notice = viewer.createErrorNotice(IllegalStateException("unclosed table at line 214"))
        assertEquals("Could not render this diff", notice.titleLabel.text)
        val details = UIUtil.findComponentsOfType(notice, JBLabel::class.java).map { it.text.orEmpty() }
        assertTrue(details.toString(), details.contains("IllegalStateException: unclosed table at line 214"))
        assertTrue(UIUtil.findComponentsOfType(notice, JButton::class.java).any { it.text == "Retry" })
    }

    fun `test AsciiDoc waits for the renderer before the first render`() {
        val runtime = FakeAsciiDocRuntime()
        AsciiDocSupport.install(runtime)
        val request = SimpleDiffRequest(
            "test",
            content("old.adoc", "= Title\n\nold text\n"),
            content("new.adoc", "= Title\n\nnew text\n"),
            "old",
            "new",
        )
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { viewer.isPreparingAsciiDoc }
        assertEmpty(view.shown)
        assertEquals(DocumentFormat.ASCIIDOC, viewer.format)
        assertEquals(1, runtime.prepared.size)

        runtime.ready = true
        runtime.prepared.single().invoke()
        waitFor { view.shown.isNotEmpty() }
        assertFalse(viewer.isPreparingAsciiDoc)
    }

    fun `test AsciiDoc falls back to the raw text renderer while support is unavailable`() {
        AsciiDocSupport.uninstall()
        val request = SimpleDiffRequest(
            "test",
            content("old.adoc", "= Title\n\nold text\n"),
            content("new.adoc", "= Title\n\nnew text\n"),
            "old",
            "new",
        )
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        assertEquals(DocumentFormat.ASCIIDOC, viewer.format)
        assertEquals(listOf(BlockStatus.MODIFIED), view.shown.last().changes.map { it.status })
    }

    fun `test Markdown does not wait for the AsciiDoc renderer`() {
        val runtime = FakeAsciiDocRuntime()
        AsciiDocSupport.install(runtime)
        val request = SimpleDiffRequest("test", content("old.md", "# Title\n\nold\n"), content("new.md", "# Title\n\nnew\n"), "old", "new")
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        assertEquals(DocumentFormat.MARKDOWN, viewer.format)
        assertEmpty(runtime.prepared)
    }

    fun `test merged viewer renders an added file`() {
        val request = SimpleDiffRequest("test", EmptyContent(), content("new.md", "# New\n\ntext\n"), "old", "new")
        val (_, view) = open(request, ViewMode.MERGED)
        waitFor { view.shown.isNotEmpty() }
        assertTrue(view.shown.last().changes.all { it.status == BlockStatus.ADDED })
    }

    /** Gives the viewer [width] and tells its listeners, as the window does when the user resizes it. */
    private fun RenderedDiffViewer.resize(width: Int) {
        component.setSize(width, 600)
        val event = ComponentEvent(component, ComponentEvent.COMPONENT_RESIZED)
        component.componentListeners.forEach { it.componentResized(event) }
    }

    fun `test a narrow side-by-side window shows the merged view until the user keeps side by side`() {
        val request = SimpleDiffRequest("test", content("n1.md", "old text\n"), content("n2.md", "new text\n"), "old", "new")
        val context = TestDiffContext(project)
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE, context)
        waitFor { view.shown.isNotEmpty() }
        assertTrue(view.shown.last().bodyHtml.contains("mdr-sbs"))
        assertFalse(viewer.narrowBanner.isVisible)

        viewer.resize(RenderedDiffViewer.NARROW_WIDTH - 100)
        waitFor { view.shown.size >= 2 }
        assertTrue(view.shown.last().bodyHtml.contains("mdr-merged"))
        assertTrue(viewer.narrowBanner.isVisible)

        // A resize that stays narrow does not render again.
        viewer.resize(RenderedDiffViewer.NARROW_WIDTH - 50)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Thread.sleep(400)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(2, view.shown.size)

        UIUtil.findComponentsOfType(viewer.narrowBanner, HyperlinkLabel::class.java).single().doClick()
        waitFor { view.shown.size >= 3 }
        assertTrue(view.shown.last().bodyHtml.contains("mdr-sbs"))
        assertFalse(viewer.narrowBanner.isVisible)

        // The choice holds for the next file the same window shows.
        val next = SimpleDiffRequest("test", content("n3.md", "a\n"), content("n4.md", "b\n"), "old", "new")
        val (nextViewer, nextView) = open(next, ViewMode.SIDE_BY_SIDE, context)
        nextViewer.resize(RenderedDiffViewer.NARROW_WIDTH - 100)
        waitFor { nextView.shown.isNotEmpty() }
        assertEquals(ViewMode.SIDE_BY_SIDE, nextViewer.shownMode)
        assertTrue(nextView.shown.last().bodyHtml.contains("mdr-sbs"))
    }

    fun `test a click on the side-by-side page still works once the narrowed window shows the merged view`() {
        val left = content("c1.md", "old text\n")
        val request = SimpleDiffRequest("test", left, content("c2.md", "new text\n"), "old", "new")
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        val sideBySide = view.actions!!
        assertTrue(sideBySide.apply)
        viewer.resize(RenderedDiffViewer.NARROW_WIDTH - 100)
        waitFor { view.shown.size >= 2 }
        assertFalse(view.actions!!.apply)

        // The page on screen is still side by side, for example while a block editor holds the new one back.
        val idx = view.shown.last().changes.single().idx
        assertTrue(viewer.performBlockAction(BlockActionRequest(BlockAction.APPLY, idx, sideBySide.stamp)))
        assertEquals("new text\n", left.document.text)
    }

    fun `test a wide window goes back to side by side`() {
        val request = SimpleDiffRequest("test", content("w1.md", "old text\n"), content("w2.md", "new text\n"), "old", "new")
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        viewer.resize(RenderedDiffViewer.NARROW_WIDTH - 100)
        waitFor { view.shown.size >= 2 }
        viewer.resize(RenderedDiffViewer.NARROW_WIDTH + 100)
        waitFor { view.shown.size >= 3 }
        assertTrue(view.shown.last().bodyHtml.contains("mdr-sbs"))
        assertFalse(viewer.narrowBanner.isVisible)
    }

    fun `test a narrow merged window stays merged without a banner`() {
        val request = SimpleDiffRequest("test", content("m1.md", "old text\n"), content("m2.md", "new text\n"), "old", "new")
        val (viewer, view) = open(request, ViewMode.MERGED)
        waitFor { view.shown.isNotEmpty() }
        viewer.resize(RenderedDiffViewer.NARROW_WIDTH - 100)
        assertEquals(ViewMode.MERGED, viewer.shownMode)
        assertFalse(viewer.narrowBanner.isVisible)
    }

    fun `test viewer re-renders after a document change`() {
        val right = content("b.md", "same\n")
        val request = SimpleDiffRequest("test", content("a.md", "same\n"), right, "a", "b")
        val (_, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        assertTrue(view.shown.last().changes.isEmpty())

        WriteCommandAction.runWriteCommandAction(project) { right.document.setText("same\n\nadded\n") }
        waitFor { view.shown.size >= 2 }
        assertEquals(listOf(BlockStatus.ADDED), view.shown.last().changes.map { it.status })
    }

    fun `test tool creates a viewer for a simple diff request`() {
        if (JBCefApp.isSupported()) return // the default view needs a real browser; covered by the tests above
        val request = SimpleDiffRequest("test", content("x.md", "a\n"), content("y.md", "b\n"), "x", "y")
        val viewer = RenderedSideBySideTool().createComponent(TestDiffContext(project), request)
        try {
            assertInstanceOf(viewer, RenderedDiffViewer::class.java)
            viewer.init()
            assertNotNull(viewer.component)
        } finally {
            viewer.dispose()
        }
    }

    private fun AnAction.isEnabledNow(): Boolean = TestActionEvent.createTestEvent(this).also { update(it) }.presentation.isEnabled

    private fun AnAction.perform() = actionPerformed(TestActionEvent.createTestEvent(this))

    fun `test change navigation moves between changes and stops at the ends`() {
        val request = SimpleDiffRequest(
            "test",
            content("p.md", "one\n\ntwo\n\nthree\n"),
            content("q.md", "one changed\n\ntwo\n\nthree changed\n"),
            "p",
            "q",
        )
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        val changes = view.shown.last().changes.map { it.idx }
        assertEquals(2, changes.size)
        val (next, previous) = viewer.navigationActions

        assertTrue(next.isEnabledNow())
        assertFalse(previous.isEnabledNow())
        next.perform()
        next.perform()
        assertFalse(next.isEnabledNow())
        assertTrue(previous.isEnabledNow())
        previous.perform()
        assertEquals(listOf(changes[0], changes[1], changes[0]), view.visited)
    }

    fun `test the current change follows its block when the page re-renders`() {
        val right = content("q.md", "one changed\n\ntwo\n\nthree changed\n")
        val request = SimpleDiffRequest("test", content("p.md", "one\n\ntwo\n\nthree\n"), right, "p", "q")
        val (viewer, view) = open(request, ViewMode.SIDE_BY_SIDE)
        waitFor { view.shown.isNotEmpty() }
        val (next, _) = viewer.navigationActions
        next.perform()
        next.perform()
        assertFalse(next.isEnabledNow())

        // A new change before the current one: the current change is still the last block, now the third change.
        WriteCommandAction.runWriteCommandAction(project) { right.document.setText("one changed\n\ntwo changed\n\nthree changed\n") }
        waitFor { view.shown.size >= 2 }
        assertEquals(3, view.shown.last().changes.size)
        assertFalse(next.isEnabledNow())
    }

    fun `test change navigation is bound to the shortcuts of the diff actions`() {
        val request = SimpleDiffRequest("test", content("r.md", "a\n"), content("s.md", "b\n"), "r", "s")
        val (viewer, _) = open(request, ViewMode.SIDE_BY_SIDE)
        assertSameElements(ActionUtil.getActions(viewer.component), viewer.navigationActions)
    }

    /** A diff window's context that records each reopen and what the request carried at that moment. */
    private class ReopeningContext(private val project: Project) : DiffContextEx() {
        lateinit var request: SimpleDiffRequest
        val reopens = mutableListOf<Pair<Boolean?, com.intellij.openapi.util.Pair<Side, Int>?>>()
        override fun getProject() = project
        override fun isWindowFocused() = false
        override fun isFocusedInWindow() = false
        override fun requestFocusInWindow() = Unit
        override fun reopenDiffRequest() {
            reopens += getUserData(RenderedMarkdownDiffTool.TEXT_VIEWER_ONCE) to request.getUserData(DiffUserDataKeys.SCROLL_TO_LINE)
        }
        override fun reloadDiffRequest() = Unit
        override fun showProgressBar(enabled: Boolean) = Unit
        override fun setWindowTitle(title: String) = Unit
    }

    private fun names(actions: List<AnAction>) = actions.map { it.templatePresentation.text }

    fun `test a block's menu outside a diff window has go to source only (P3_4)`() {
        val request = SimpleDiffRequest("test", content("m1.md", "a\n"), content("m2.md", "b\n"), "m1", "m2")
        val (viewer, _) = open(request, ViewMode.SIDE_BY_SIDE)
        // Light test files are not under version control, so there is no history either.
        assertEquals(listOf("Go to Source"), names(viewer.blockMenuActions(1, LineRange(0, 1))))
    }

    fun `test export is on the toolbar, not only in the options menu (P3_6)`() {
        val request = SimpleDiffRequest("test", content("x1.md", "a\n"), content("x2.md", "b\n"), "x1", "x2")
        val viewer = RenderedDiffViewer(TestDiffContext(project), request, ViewMode.SIDE_BY_SIDE) { _, _ -> RecordingView() }
        Disposer.register(testRootDisposable, Disposable { viewer.dispose() })
        val toolbar = viewer.init()
        val actions = toolbar.toolbarActions!!
        // Previous and Next Change come first, then a separator.
        assertEquals(viewer.navigationActions.reversed(), actions.take(2))
        assertEquals(listOf("Previous Change", "Next Change"), names(actions.take(2)))
        assertTrue(actions[2] is Separator)
        assertEquals(
            listOf<AnAction>(viewer.showWholeFileAction, viewer.exportGroup, viewer.settingsAction),
            actions.drop(3),
        )
        assertEquals("Show Whole File", viewer.showWholeFileAction.templatePresentation.text)
        // FR-30: says whose settings, like SMART Diff's button.
        assertEquals("Markdown Review Settings", viewer.settingsAction.templatePresentation.text)
        assertEquals(
            "Open Settings | Tools | Markdown Review",
            viewer.settingsAction.templatePresentation.description,
        )
        assertNotNull(viewer.settingsAction.templatePresentation.icon)
        assertTrue(toolbar.popupActions.orEmpty().contains(viewer.settingsAction))
        assertTrue(viewer.exportGroup.isPopup)
        assertNotNull(viewer.exportGroup.templatePresentation.icon)
        assertEquals(listOf("Export as HTML...", "Export as PDF..."), names(viewer.exportActions))
        assertEquals(viewer.exportActions, viewer.exportGroup.childActionsOrStubs.toList())
    }

    fun `test show whole file persists and notifies other windows`() {
        val request = SimpleDiffRequest("test", content("w1.md", "# A\n\nold\n"), content("w2.md", "# A\n\nnew\n"), "w1", "w2")
        val (viewer, _) = open(request, ViewMode.SIDE_BY_SIDE)
        val settings = MarkdownReviewSettings.getInstance()
        val previous = settings.collapseUnchanged
        var notifications = 0
        val connection = ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
        connection.subscribe(MarkdownReviewSettings.TOPIC, MarkdownReviewSettingsListener { notifications++ })
        try {
            settings.collapseUnchanged = true
            val action = viewer.showWholeFileAction as ToggleAction
            val event = TestActionEvent.createTestEvent(action)
            action.setSelected(event, true)
            assertFalse(settings.collapseUnchanged)
            assertEquals(1, notifications)
            action.setSelected(event, false)
            assertTrue(settings.collapseUnchanged)
            assertEquals(2, notifications)
        } finally {
            settings.collapseUnchanged = previous
        }
    }

    fun `test in a pull request window a block's menu starts a review comment at the block's last line`() {
        val context = ReopeningContext(project)
        val request = SimpleDiffRequest("test", content("c1.md", "# A\n\nold\nline\n"), content("c2.md", "# A\n\nnew\nline\n"), "c1", "c2")
        context.request = request
        val viewer = RenderedDiffViewer(context, request, ViewMode.SIDE_BY_SIDE) { _, _ -> RecordingView() }
        Disposer.register(testRootDisposable, Disposable { viewer.dispose() })
        viewer.init()
        // An ordinary diff window has no comment entry.
        assertFalse(viewer.isReviewWindow())
        assertEquals(listOf("Go to Source", "Open in Text Diff Here"), names(viewer.blockMenuActions(1, LineRange(2, 4))))

        // A GitHub pull request window lists the plugin's Submit Review action among its context actions.
        // The test IDE may bundle the GitHub plugin; its own action is used then, otherwise a stand-in under its id.
        val manager = ActionManager.getInstance()
        val submit = manager.getAction("Github.PullRequest.Review.Submit") ?: object : DumbAwareAction("Submit Review") {
            override fun actionPerformed(e: AnActionEvent) = Unit
        }.also { standIn ->
            manager.registerAction("Github.PullRequest.Review.Submit", standIn)
            Disposer.register(testRootDisposable, Disposable { manager.unregisterAction("Github.PullRequest.Review.Submit") })
        }
        context.putUserData(DiffUserDataKeys.CONTEXT_ACTIONS, listOf<AnAction>(submit))
        assertTrue(viewer.isReviewWindow())
        assertEquals(
            listOf("Add Review Comment...", "Go to Source", "Open in Text Diff Here"),
            names(viewer.blockMenuActions(1, LineRange(2, 4))),
        )
        viewer.commentOn(1, LineRange(2, 4))
        assertEquals(listOf(true to com.intellij.openapi.util.Pair.create(Side.RIGHT, 3)), context.reopens)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun `test open in text diff reopens the window once in the text viewer at the block's line (P3_4)`() {
        val context = ReopeningContext(project)
        val request = SimpleDiffRequest("test", content("t1.md", "# A\n\nold\n"), content("t2.md", "# A\n\nnew\n"), "t1", "t2")
        context.request = request
        val view = RecordingView()
        val viewer = RenderedDiffViewer(context, request, ViewMode.SIDE_BY_SIDE) { _, _ -> view }
        Disposer.register(testRootDisposable, Disposable { viewer.dispose() })
        viewer.init()
        assertEquals(listOf("Go to Source", "Open in Text Diff Here"), names(viewer.blockMenuActions(1, LineRange(2, 3))))

        viewer.openTextDiffAt(1, 2)
        assertEquals(listOf(true to com.intellij.openapi.util.Pair.create(Side.RIGHT, 2)), context.reopens)
        assertFalse(RenderedSideBySideTool().canShow(context, request))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        // Right after, the rendered viewers are back in the switcher and the scroll target is gone.
        assertNull(context.getUserData(RenderedMarkdownDiffTool.TEXT_VIEWER_ONCE))
        assertNull(request.getUserData(DiffUserDataKeys.SCROLL_TO_LINE))
    }
}
