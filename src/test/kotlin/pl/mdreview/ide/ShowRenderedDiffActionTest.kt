package pl.mdreview.ide

import com.intellij.diff.DiffManagerEx
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.EmptyContent
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vcs.changes.CurrentContentRevision
import com.intellij.diff.impl.DiffRequestProcessor
import com.intellij.diff.impl.DiffSettingsHolder.DiffSettings
import com.intellij.diff.tools.simple.SimpleDiffTool
import com.intellij.diff.util.DiffPlaces
import com.intellij.diff.tools.fragmented.UnifiedDiffTool
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ContentRevision
import com.intellij.openapi.vcs.history.VcsRevisionNumber
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.vcsUtil.VcsUtil
import pl.mdreview.api.DocumentFormat

class ShowRenderedDiffActionTest : BasePlatformTestCase() {

    private class TestAction : ShowRenderedDiffAction() {
        val shown = mutableListOf<List<Change>>()

        override fun showDiff(project: Project, changes: List<Change>) {
            shown += changes
        }
    }

    private class Revision(private val path: FilePath, private val text: String) : ContentRevision {
        override fun getContent() = text
        override fun getFile() = path
        override fun getRevisionNumber(): VcsRevisionNumber = VcsRevisionNumber.NULL
    }

    private class FakeRuntime : AsciiDocSupport.Runtime {
        override fun isReady() = true
        override fun prepare(onReady: () -> Unit) = onReady()
    }

    private lateinit var savedOrder: List<String>
    private lateinit var savedViewer: Pair<DefaultViewer, DefaultViewer?>
    private val savedJcef = ShowRenderedDiffAction.jcefSupported
    private lateinit var savedShowDiffOrders: List<List<String>>

    override fun setUp() {
        super.setUp()
        savedOrder = DiffSettings.getSettings(DefaultViewerOrder.RENDERED_DIFF_PLACE).diffToolsOrder
        val settings = MarkdownReviewSettings.getInstance()
        savedViewer = settings.defaultViewer to settings.appliedDefaultViewer
        savedShowDiffOrders = DefaultViewerOrder.SHOW_DIFF_PLACES.map { DiffSettings.getSettings(it).diffToolsOrder }
        // Show Diff opens text, so only the selection and JCEF decide whether the action shows (FR-32).
        settings.defaultViewer = DefaultViewer.TEXT
        DefaultViewerOrder.apply(DefaultViewer.TEXT)
        ShowRenderedDiffAction.jcefSupported = { true }
    }

    override fun tearDown() {
        try {
            AsciiDocSupport.uninstall()
            ShowRenderedDiffAction.jcefSupported = savedJcef
            DiffSettings.getSettings(DefaultViewerOrder.RENDERED_DIFF_PLACE).diffToolsOrder = savedOrder
            DefaultViewerOrder.SHOW_DIFF_PLACES.zip(savedShowDiffOrders) { place, order -> DiffSettings.getSettings(place).diffToolsOrder = order }
            val settings = MarkdownReviewSettings.getInstance()
            settings.defaultViewer = savedViewer.first
            settings.appliedDefaultViewer = savedViewer.second
        } finally {
            super.tearDown()
        }
    }

    private fun <T> withAsciiDoc(block: () -> T): T {
        AsciiDocSupport.install(FakeRuntime())
        try {
            return block()
        } finally {
            AsciiDocSupport.uninstall()
        }
    }

    private fun path(name: String) = VcsUtil.getFilePath("/repo/$name", false)

    /** A change as the Git log shows it: [before] renamed or edited into [after]; `null` for an added or deleted file. */
    private fun change(before: String?, after: String?) =
        Change(before?.let { Revision(path(it), "# old\n") }, after?.let { Revision(path(it), "# new\n") })

    private fun event(action: ShowRenderedDiffAction, vararg selected: Change) = TestActionEvent.createTestEvent(
        action,
        SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, project)
            .add(VcsDataKeys.SELECTED_CHANGES, arrayOf(*selected))
            .build(),
    )

    fun `test only Markdown and AsciiDoc changes are shown, in selection order`() = withAsciiDoc {
        val readme = change("README.md", "README.md")
        val code = change("Main.kt", "Main.kt")
        val added = change(null, "docs/guide.markdown")
        val deleted = change("old.md", null)
        val adoc = change("docs/guide.adoc", "docs/guide.adoc")
        assertEquals(
            listOf(readme, added, deleted, adoc),
            ShowRenderedDiffAction.renderedChanges(listOf(readme, code, added, deleted, adoc)),
        )
    }

    fun `test AsciiDoc changes are ignored while support is unavailable`() {
        val adoc = change("docs/guide.adoc", "docs/guide.adoc")
        val mixed = change("README.md", "README.adoc")
        assertEmpty(ShowRenderedDiffAction.renderedChanges(listOf(adoc, mixed)))
    }

    fun `test formats turned off in the settings are ignored`() = withAsciiDoc {
        val settings = MarkdownReviewSettings.getInstance()
        val readme = change("README.md", "README.md")
        val adoc = change("docs/guide.adoc", "docs/guide.adoc")
        try {
            settings.renderMarkdown = false
            assertEquals(listOf(adoc), ShowRenderedDiffAction.renderedChanges(listOf(readme, adoc)))
            settings.renderMarkdown = true
            settings.renderAsciiDoc = false
            assertEquals(listOf(readme), ShowRenderedDiffAction.renderedChanges(listOf(readme, adoc)))
        } finally {
            settings.renderMarkdown = true
            settings.renderAsciiDoc = true
        }
    }

    fun `test a file renamed to or from Markdown counts`() {
        val toMarkdown = change("notes.txt", "notes.md")
        val fromMarkdown = change("notes.md", "notes.txt")
        val other = change("notes.txt", "notes.rst")
        assertEquals(listOf(toMarkdown, fromMarkdown), ShowRenderedDiffAction.renderedChanges(listOf(toMarkdown, fromMarkdown, other)))
    }

    fun `test a rename between Markdown and AsciiDoc does not count`() = withAsciiDoc {
        val toAsciiDoc = change("README.md", "README.adoc")
        val toMarkdown = change("README.adoc", "README.md")
        val adocRename = change("docs/old.adoc", "docs/new.adoc")
        assertEquals(listOf(adocRename), ShowRenderedDiffAction.renderedChanges(listOf(toAsciiDoc, toMarkdown, adocRename)))
        assertNull(ShowRenderedDiffAction.formatOf(toAsciiDoc))
        assertEquals(DocumentFormat.ASCIIDOC, ShowRenderedDiffAction.formatOf(adocRename))
    }

    fun `test action is hidden without a supported change`() {
        val action = ShowRenderedDiffAction()
        for (selected in listOf(emptyArray(), arrayOf(change("Main.kt", "Main.kt")), arrayOf(change("README.adoc", "README.adoc")))) {
            val e = event(action, *selected)
            action.update(e)
            assertFalse(selected.contentToString(), e.presentation.isEnabledAndVisible)
        }
    }

    fun `test action is shown for a Markdown or AsciiDoc change when JCEF is available`() = withAsciiDoc {
        val action = ShowRenderedDiffAction()
        for (selected in listOf(change("README.md", "README.md"), change("README.adoc", "README.adoc"))) {
            val e = event(action, selected)
            action.update(e)
            assertTrue(e.presentation.isEnabledAndVisible)
        }
    }

    fun `test FR-32 action is hidden while Show Diff opens rendered, and shown for Text`() {
        val action = ShowRenderedDiffAction()
        for (viewer in DefaultViewer.entries) {
            DefaultViewerOrder.apply(viewer)
            val e = event(action, change("README.md", "README.md"))
            action.update(e)
            assertEquals(viewer.name, viewer == DefaultViewer.TEXT, e.presentation.isEnabledAndVisible)
        }
    }

    fun `test FR-32 action shows again once one of the windows is switched to another viewer`() {
        val action = ShowRenderedDiffAction()
        DefaultViewerOrder.apply(DefaultViewer.RENDERED_SIDE_BY_SIDE)
        val log = DiffSettings.getSettings(DiffPlaces.VCS_LOG_VIEW)
        // What choosing the text viewer in a Git log diff does: it moves to the top of that place's order.
        log.diffToolsOrder = listOf(SimpleDiffTool::class.java.canonicalName) + log.diffToolsOrder
        val e = event(action, change("README.md", "README.md"))
        action.update(e)
        assertTrue(e.presentation.isEnabledAndVisible)
    }

    fun `test the Commit window's selection counts, which comes only as CHANGES`() {
        val readme = change("README.md", "README.md")
        val code = change("Main.kt", "Main.kt")
        val e = TestActionEvent.createTestEvent(
            ShowRenderedDiffAction(),
            SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(VcsDataKeys.CHANGES, arrayOf(readme, code)).build(),
        )
        assertEquals(listOf(readme), ShowRenderedDiffAction.renderedChanges(e))
    }

    fun `test the window opens rendered even when diffs default to the text viewer`() {
        val settings = MarkdownReviewSettings.getInstance()
        settings.defaultViewer = DefaultViewer.TEXT
        val place = DiffSettings.getSettings(DefaultViewerOrder.RENDERED_DIFF_PLACE)
        place.diffToolsOrder = listOf(SimpleDiffTool::class.java.canonicalName)

        val readme = change("README.md", "README.md")
        val action = TestAction()
        action.actionPerformed(event(action, change("Main.kt", "Main.kt"), readme))

        assertEquals(listOf(listOf(readme)), action.shown)
        val first = DiffRequestProcessor.getToolOrderFromSettings(place, DiffManagerEx.getInstance().diffTools).first { tool ->
            listOf(RenderedSideBySideTool::class.java, RenderedMergedTool::class.java, SimpleDiffTool::class.java, UnifiedDiffTool::class.java)
                .any { it.isInstance(tool) }
        }
        assertInstanceOf(first, RenderedSideBySideTool::class.java)
    }

    fun `test a local change diffs the revision against the file's own document`() {
        val file = myFixture.addFileToProject("README.md", "# new\n").virtualFile
        val local = VcsUtil.getFilePath(file)
        // The fixture's files live in a temp:// file system, which CurrentContentRevision does not look up by path.
        val current = object : CurrentContentRevision(local) {
            override fun getVirtualFile() = file
        }
        val change = Change(Revision(local, "# old\n"), current)
        val request = ShowRenderedDiffAction.ChangeRequestProducer(project, change)
            .process(UserDataHolderBase(), EmptyProgressIndicator()) as SimpleDiffRequest
        val (left, right) = request.contents
        assertEquals("# old\n", (left as DocumentContent).document.text)
        assertSame(FileDocumentManager.getInstance().getDocument(file), (right as DocumentContent).document)
        assertTrue(RenderedMarkdownDiffTool.accepts(request))
    }

    fun `test an added file diffs against nothing`() {
        val request = ShowRenderedDiffAction.ChangeRequestProducer(project, change(null, "docs/new.md"))
            .process(UserDataHolderBase(), EmptyProgressIndicator()) as SimpleDiffRequest
        assertInstanceOf(request.contents[0], EmptyContent::class.java)
        assertEquals("# new\n", (request.contents[1] as DocumentContent).document.text)
    }

    fun `test Git hashes are shortened in titles`() {
        assertEquals("0123abcd", ShowRenderedDiffAction.shortRevision("0123abcd" + "e".repeat(32)))
        assertEquals("1234", ShowRenderedDiffAction.shortRevision("1234"))
    }
}
