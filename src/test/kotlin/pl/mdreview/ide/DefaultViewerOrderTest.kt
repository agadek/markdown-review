package pl.mdreview.ide

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffManagerEx
import com.intellij.diff.DiffTool
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.impl.DiffRequestProcessor
import com.intellij.diff.impl.DiffSettingsHolder.DiffSettings
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffTool
import com.intellij.diff.tools.simple.SimpleDiffTool
import com.intellij.diff.util.DiffPlaces
import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class DefaultViewerOrderTest : BasePlatformTestCase() {

    private val sideBySide = RenderedSideBySideTool::class.java.canonicalName
    private val merged = RenderedMergedTool::class.java.canonicalName
    private val simple = SimpleDiffTool::class.java.canonicalName
    private val unified = UnifiedDiffTool::class.java.canonicalName

    /** Another plugin's text viewer, registered before the built-in ones as plugin tools are. */
    private val otherPlugin = "com.example.OtherPluginDiffTool"
    private val registered = listOf(sideBySide, merged, otherPlugin, simple, unified)
    private val builtInOnly = listOf(sideBySide, merged, simple, unified)

    private lateinit var savedOrders: Map<String, List<String>>
    private lateinit var savedViewer: Pair<DefaultViewer, DefaultViewer?>

    override fun setUp() {
        super.setUp()
        savedOrders = DefaultViewerOrder.KNOWN_PLACES.associateWith { DiffSettings.getSettings(it).diffToolsOrder }
        val settings = MarkdownReviewSettings.getInstance()
        savedViewer = settings.defaultViewer to settings.appliedDefaultViewer
    }

    override fun tearDown() {
        try {
            savedOrders.forEach { (place, order) -> DiffSettings.getSettings(place).diffToolsOrder = order }
            val settings = MarkdownReviewSettings.getInstance()
            settings.defaultViewer = savedViewer.first
            settings.appliedDefaultViewer = savedViewer.second
        } finally {
            super.tearDown()
        }
    }

    /** The tools in the order a diff window at [place] tries them, as `DiffRequestProcessor` computes it. */
    private fun effectiveOrder(place: String): List<DiffTool> =
        DiffRequestProcessor.getToolOrderFromSettings(DiffSettings.getSettings(place), DiffManagerEx.getInstance().diffTools)

    private fun firstOf(place: String, vararg candidates: Class<*>): DiffTool =
        effectiveOrder(place).first { tool -> candidates.any { it.isInstance(tool) } }

    fun `test rendered side by side moves to the front`() {
        assertEquals(listOf(sideBySide, simple, unified), DefaultViewerOrder.reorder(listOf(simple, unified), DefaultViewer.RENDERED_SIDE_BY_SIDE))
        assertEquals(listOf(sideBySide, merged, simple), DefaultViewerOrder.reorder(listOf(merged, sideBySide, simple), DefaultViewer.RENDERED_SIDE_BY_SIDE))
    }

    fun `test rendered merged moves to the front`() {
        assertEquals(listOf(merged, sideBySide, simple), DefaultViewerOrder.reorder(listOf(sideBySide, simple), DefaultViewer.RENDERED_MERGED))
    }

    fun `test text puts a text viewer before the rendered ones`() {
        // Empty saved order: the place tries the registered tools in registration order.
        assertEquals(listOf(simple, unified, sideBySide, merged), DefaultViewerOrder.textOrder(builtInOnly))
        // Saved order [sideBySide, unified].
        assertEquals(listOf(unified, simple, sideBySide, merged), DefaultViewerOrder.textOrder(listOf(sideBySide, unified, merged, simple)))
    }

    fun `test text keeps another plugin's viewer ahead of the built-in text viewer`() {
        // Another plugin's viewer that the place leaves unlisted wins over the built-in one; text must not change that.
        // Saved order [sideBySide]: the place tries the registered tools in registration order.
        val text = DefaultViewerOrder.textOrder(registered)
        assertEquals(listOf(otherPlugin, simple, unified, sideBySide, merged), text)
        // Switching back to rendered keeps it ahead of the built-in viewer for other files.
        assertEquals(listOf(sideBySide, otherPlugin, simple, unified, merged), DefaultViewerOrder.reorder(text, DefaultViewer.RENDERED_SIDE_BY_SIDE))
        // A built-in viewer the user picked before (saved order [sideBySide, simple]) stays ahead of it.
        assertEquals(listOf(simple, otherPlugin, unified, sideBySide, merged), DefaultViewerOrder.textOrder(listOf(sideBySide, simple, merged, otherPlugin, unified)))
    }

    fun `test Show Rendered Diff keeps the rendered viewer last chosen in its window`() {
        assertEquals(listOf(merged, simple, sideBySide), DefaultViewerOrder.preferRendered(listOf(simple, merged, sideBySide), DefaultViewer.RENDERED_SIDE_BY_SIDE))
        assertEquals(listOf(sideBySide, simple, merged), DefaultViewerOrder.preferRendered(listOf(simple, sideBySide, merged), DefaultViewer.RENDERED_MERGED))
    }

    fun `test Show Rendered Diff starts with the rendered default viewer`() {
        assertEquals(listOf(sideBySide), DefaultViewerOrder.preferRendered(emptyList(), DefaultViewer.TEXT))
        assertEquals(listOf(sideBySide, simple), DefaultViewerOrder.preferRendered(listOf(simple), DefaultViewer.RENDERED_SIDE_BY_SIDE))
        assertEquals(listOf(merged, simple), DefaultViewerOrder.preferRendered(listOf(simple), DefaultViewer.RENDERED_MERGED))
    }

    fun `test plugin viewers are registered`() {
        val tools = DiffManagerEx.getInstance().diffTools
        assertTrue(tools.any { it is RenderedSideBySideTool })
        assertTrue(tools.any { it is RenderedMergedTool })
    }

    fun `test rendered viewer class names stay stable for the stored order`() {
        // ADR 0001 stores the order by class name; the format-neutral display names must not change them.
        assertEquals("pl.mdreview.ide.RenderedSideBySideTool", sideBySide)
        assertEquals("pl.mdreview.ide.RenderedMergedTool", merged)
    }

    fun `test FR-32 a place opens rendered only while a rendered viewer is first in its order`() {
        assertTrue(DefaultViewerOrder.opensRendered(listOf(sideBySide, SimpleDiffTool::class.java.canonicalName)))
        assertTrue(DefaultViewerOrder.opensRendered(listOf(merged)))
        assertFalse(DefaultViewerOrder.opensRendered(listOf(SimpleDiffTool::class.java.canonicalName, sideBySide)))
        assertFalse(DefaultViewerOrder.opensRendered(listOf("io.github.agadek.smartdiff.ui.FilteringDiffTool", sideBySide)))
        assertFalse(DefaultViewerOrder.opensRendered(emptyList()))
    }

    fun `test each setting decides the first viewer of every known place`() {
        val viewers = arrayOf(RenderedSideBySideTool::class.java, RenderedMergedTool::class.java, SimpleDiffTool::class.java, UnifiedDiffTool::class.java)
        for (place in DefaultViewerOrder.KNOWN_PLACES) {
            DefaultViewerOrder.apply(DefaultViewer.TEXT)
            assertTrue(place, firstOf(place, *viewers) is SimpleDiffTool || firstOf(place, *viewers) is UnifiedDiffTool)

            DefaultViewerOrder.apply(DefaultViewer.RENDERED_SIDE_BY_SIDE)
            assertInstanceOf(firstOf(place, *viewers), RenderedSideBySideTool::class.java)

            DefaultViewerOrder.apply(DefaultViewer.RENDERED_MERGED)
            assertInstanceOf(firstOf(place, *viewers), RenderedMergedTool::class.java)
        }
    }

    fun `test text and back to rendered keep the viewer every other file opens with`() {
        // Another plugin's viewer that no order lists, as SMART Diff's is until the user picks it.
        ApplicationManager.getApplication().extensionArea.getExtensionPoint(DiffTool.EP_NAME)
            .registerExtension(OtherPluginDiffTool(), testRootDisposable)
        assertTrue(DiffManagerEx.getInstance().diffTools.any { it is OtherPluginDiffTool })
        val isRendered = { tool: DiffTool -> tool is RenderedSideBySideTool || tool is RenderedMergedTool }
        for (place in DefaultViewerOrder.KNOWN_PLACES) {
            DefaultViewerOrder.apply(DefaultViewer.RENDERED_SIDE_BY_SIDE)
            val others = effectiveOrder(place).filterNot(isRendered)

            DefaultViewerOrder.apply(DefaultViewer.TEXT)
            assertEquals(place, others, effectiveOrder(place).filterNot(isRendered))

            DefaultViewerOrder.apply(DefaultViewer.RENDERED_SIDE_BY_SIDE)
            assertEquals(place, others, effectiveOrder(place).filterNot(isRendered))
        }
    }

    fun `test the user's choice in a diff window is kept until the setting changes`() {
        val settings = MarkdownReviewSettings.getInstance()
        settings.defaultViewer = DefaultViewer.RENDERED_SIDE_BY_SIDE
        settings.appliedDefaultViewer = null
        DefaultViewerOrder.syncWithSettings(settings)
        assertEquals(sideBySide, DiffSettings.getSettings(DiffPlaces.COMMIT_DIALOG).diffToolsOrder.first())

        // What the diff window does when the user picks the text viewer for a Markdown file: in the order it tries the
        // tools, the picked one takes the position of the one it replaces (the rendered viewer, first here), and that
        // order is saved.
        val commit = DiffSettings.getSettings(DiffPlaces.COMMIT_DIALOG)
        val tried = effectiveOrder(DiffPlaces.COMMIT_DIALOG).map { it.javaClass.canonicalName }.filter { it != simple }.toMutableList()
        tried.add(tried.indexOf(sideBySide), simple)
        commit.diffToolsOrder = tried

        DefaultViewerOrder.syncWithSettings(settings)
        assertEquals(simple, DiffSettings.getSettings(DiffPlaces.COMMIT_DIALOG).diffToolsOrder.first())

        settings.defaultViewer = DefaultViewer.RENDERED_MERGED
        DefaultViewerOrder.syncWithSettings(settings)
        assertEquals(merged, DiffSettings.getSettings(DiffPlaces.COMMIT_DIALOG).diffToolsOrder.first())
        assertEquals(DefaultViewer.RENDERED_MERGED, settings.appliedDefaultViewer)
    }
}

/** A viewer of another plugin: its canonical name is stable, and it shows nothing. */
private class OtherPluginDiffTool : FrameDiffTool {
    override fun getName() = "Other plugin's viewer"

    override fun canShow(context: DiffContext, request: DiffRequest) = false

    override fun createComponent(context: DiffContext, request: DiffRequest): FrameDiffTool.DiffViewer =
        throw UnsupportedOperationException("never shown")
}
