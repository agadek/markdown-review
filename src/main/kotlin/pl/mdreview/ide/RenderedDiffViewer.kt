package pl.mdreview.ide

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffContextEx
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.DiffUtil
import com.intellij.diff.util.LineCol
import com.intellij.diff.util.Side
import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefApp
import com.intellij.util.Alarm
import com.intellij.util.OpenSourceUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import pl.mdreview.api.BlockInfo
import pl.mdreview.api.BlockStatus
import pl.mdreview.api.DocumentFormat
import pl.mdreview.api.EditRegion
import pl.mdreview.api.LineRange
import pl.mdreview.api.RenderRequest
import pl.mdreview.api.RenderedDiff
import pl.mdreview.api.SizeLimit
import pl.mdreview.api.TextEdit
import pl.mdreview.api.ViewMode
import java.awt.BorderLayout
import java.awt.Point
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * One rendered diff inside IntelliJ's diff window. Recomputes off the EDT whenever a side's document
 * changes (debounced), keeps change navigation (F7 / Shift+F7, see [ChangeNavigation]),
 * Ctrl/Cmd+click navigation to the source (FR-14), the per-block revert and apply buttons (FR-12) and editing a
 * block's source on a double-click (FR-13).
 */
class RenderedDiffViewer(
    private val context: DiffContext,
    private val request: ContentDiffRequest,
    private val mode: ViewMode,
    viewFactory: (parent: Disposable, onSourceClick: (side: String, line: Int) -> Unit) -> RenderedDiffView = ::defaultView,
) : FrameDiffTool.DiffViewer {

    private val disposable = Disposer.newDisposable("Markdown Review viewer")
    private val contents: List<DiffContent> = request.contents
    /** The common format of the sides; `null` only for a pair the tool would not show. */
    internal val format: DocumentFormat? = RenderedMarkdownDiffTool.formatOf(contents)
    private val documents = contents.map { (it as? DocumentContent)?.document }
    private val baseUris = contents.map(::baseUri)
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, disposable)
    private val statusLabel = JBLabel(MarkdownReviewBundle.message("status.loading"))
    private val settings = MarkdownReviewSettings.getInstance()

    /** Toolbar toggle: selected means unchanged blocks stay visible, not folded. */
    internal val showWholeFileAction: AnAction = OptionToggle(
        "toggle.show.whole.file",
        { !settings.collapseUnchanged },
    ) { wholeFile ->
        settings.collapseUnchanged = !wholeFile
        // The setting is application-wide; let other open diff windows render the new choice too.
        ApplicationManager.getApplication().messageBus.syncPublisher(MarkdownReviewSettings.TOPIC).settingsChanged()
    }

    private val browserPanel = viewFactory(disposable) { side, line ->
        ApplicationManager.getApplication().invokeLater({ navigateToSource(side, line) }, ModalityState.any())
    }

    /**
     * Set by the narrow-window banner's link: this diff window stays side by side at any width. Kept on the window's
     * context, so it holds for the next file the window shows too.
     */
    private var keepSideBySide: Boolean
        get() = context.getUserData(KEEP_SIDE_BY_SIDE) == true
        set(value) = context.putUserData(KEEP_SIDE_BY_SIDE, value)

    /** Shown above the page while a side-by-side window is too narrow and shows the merged view instead. */
    internal val narrowBanner = EditorNotificationPanel(EditorNotificationPanel.Status.Info).apply {
        text(MarkdownReviewBundle.message("narrow.merged.notice"))
        createActionLabel(MarkdownReviewBundle.message("narrow.merged.keep.side.by.side")) {
            keepSideBySide = true
            scheduleRender(0)
        }
        isVisible = false
    }

    private val root = RootPanel()
    private val preparingAsciiDocNotice by lazy { createPreparingAsciiDocNotice() }

    /** Set by the large-file notice's Render Anyway button: this viewer renders above the limit from then on. */
    @Volatile
    private var ignoreSizeLimit = false

    private var changes: List<BlockInfo> = emptyList()

    /** True while the first AsciiDoc render waits for Asciidoctor; the panel shows [preparingAsciiDocNotice]. */
    @Volatile
    internal var isPreparingAsciiDoc: Boolean = false
        private set

    /** The diff on screen, with the document stamps and texts it was computed from; block actions edit against it. */
    @Volatile
    private var rendered: Rendered? = null
    private var currentChange = -1

    /** The view the latest render was started in; a resize that changes the view that fits renders again. */
    private var requestedMode: ViewMode? = null

    /**
     * The view the next render draws: a side-by-side window narrower than [NARROW_WIDTH] shows the merged view, unless
     * the user chose side by side for this window. A window not laid out yet has no width and keeps its own view.
     */
    internal val shownMode: ViewMode
        get() {
            val width = root.width
            val narrow = width in 1 until JBUI.scale(NARROW_WIDTH)
            return if (mode == ViewMode.SIDE_BY_SIDE && narrow && !keepSideBySide) ViewMode.MERGED else mode
        }

    override fun getComponent(): JComponent = root

    override fun getPreferredFocusedComponent(): JComponent = browserPanel.component

    override fun init(): FrameDiffTool.ToolbarComponents {
        for (document in documents.filterNotNull()) {
            document.addDocumentListener(object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) = scheduleRender(300)
            }, disposable)
        }
        ApplicationManager.getApplication().messageBus.connect(disposable)
            .subscribe(EditorColorsManager.TOPIC, EditorColorsListener { browserPanel.refreshTheme() })
        ApplicationManager.getApplication().messageBus.connect(disposable)
            .subscribe(MarkdownReviewSettings.TOPIC, MarkdownReviewSettingsListener { scheduleRender(0) })
        browserPanel.onBlockAction { action ->
            ApplicationManager.getApplication().invokeLater({
                if (!performBlockAction(action) && action.action.editSide != null) browserPanel.editRefused()
            }, ModalityState.any())
        }
        browserPanel.onSourceRequest(::blockSource)
        browserPanel.onBlockMenu(::showBlockMenu)
        // The page already scrolled to the change; only the counter follows.
        browserPanel.onChangeClicked { idx ->
            val index = changes.indexOfFirst { it.idx == idx }
            if (index >= 0) {
                currentChange = index
                updateStatus()
            }
        }
        // Re-render only when a resize crosses the narrow width, not on every pixel.
        root.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                val requested = requestedMode ?: return
                if (shownMode != requested) scheduleRender(200)
            }
        })
        for (action in navigationActions) {
            action.registerCustomShortcutSet(KeymapUtil.getActiveKeymapShortcuts(action.shortcutActionId), root, disposable)
        }
        scheduleRender(0)
        ApplicationManager.getApplication().invokeLater({
            FirstRunNotice.showOnce(context.project)
            RatePluginPrompt.onRenderedDiffOpened(context.project)
        }, ModalityState.any())
        return FrameDiffTool.ToolbarComponents().apply {
            popupActions = listOf<AnAction>(
                OptionToggle("toggle.ignore.whitespace", { settings.ignoreWhitespace }) {
                    settings.ignoreWhitespace = it
                },
                OptionToggle("toggle.collapse.unchanged", { settings.collapseUnchanged }) {
                    settings.collapseUnchanged = it
                },
                showWholeFileAction,
                settingsAction,
            )
            // On the toolbar itself: since 2026.2 the diff window shows no gear menu for popupActions.
            toolbarActions = buildList<AnAction> {
                addAll(navigationActions.reversed())
                add(Separator.getInstance())
                add(showWholeFileAction)
                add(exportGroup)
                add(settingsAction)
            }
            statusPanel = statusLabel.apply { border = JBUI.Borders.empty(0, 8) }
        }
    }

    override fun dispose() = Disposer.dispose(disposable)

    private fun scheduleRender(delayMs: Int) {
        alarm.cancelAllRequests()
        alarm.addRequest(::render, delayMs)
    }

    private fun render() {
        if (awaitAsciiDoc()) return
        val format = format ?: DocumentFormat.MARKDOWN
        val options = settings.options()
        val shown = shownMode
        requestedMode = shown
        // A page is on screen and about to be replaced: say so, the page may lag behind the documents for a moment.
        if (rendered != null) {
            statusLabel.icon = AnimatedIcon.Default.INSTANCE
            statusLabel.text = MarkdownReviewBundle.message("status.updating")
        }
        ReadAction.nonBlocking<RenderResult> {
            if (!ignoreSizeLimit && RenderedMarkdownDiffTool.isTooLarge(contents)) return@nonBlocking RenderResult.TooLarge
            val stamp = stamp()
            val texts = documents.map { it?.let { doc -> StringUtil.convertLineSeparators(doc.text) } }
            try {
                RenderResult.Done(
                    Rendered(
                        RendererProvider.renderer.render(RenderRequest(texts[0], texts[1], shown, options, baseUris[0], baseUris[1], format)),
                        stamp,
                        texts,
                        shown,
                    ),
                )
            } catch (e: Exception) {
                if (e is ControlFlowException || e is CancellationException) throw e
                LOG.warn("Rendering the diff failed", e)
                RenderResult.Failed(e)
            }
        }
            .expireWith(disposable)
            .coalesceBy(this)
            .finishOnUiThread(ModalityState.any(), ::showResult)
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun showResult(result: RenderResult) {
        when (result) {
            is RenderResult.Done -> show(result.rendered)
            RenderResult.TooLarge -> showNotice(createLargeFileNotice(), MarkdownReviewBundle.message("status.too.large"))
            is RenderResult.Failed -> showNotice(createErrorNotice(result.error), MarkdownReviewBundle.message("status.failed"))
        }
    }

    /** Shows [notice] in place of the page; there are no changes to navigate until a page is back. */
    private fun showNotice(notice: JComponent, status: String) {
        rendered = null
        narrowBanner.isVisible = false
        changes = emptyList()
        currentChange = -1
        root.showContent(notice)
        statusLabel.icon = null
        statusLabel.text = status
    }

    private fun show(result: Rendered) {
        rendered = result
        val (diff, _, _, shown) = result
        root.showContent(browserPanel.component)
        narrowBanner.isVisible = shown != mode
        // The current change follows its block, as the page's outline does (mdr.markCurrent), not its position.
        val currentIdx = changes.getOrNull(currentChange)?.idx
        changes = diff.changes
        currentChange = if (currentIdx == null) -1 else changes.indexOfFirst { it.idx == currentIdx }
        browserPanel.show(diff, blockActions(result.pageStamp, shown))
        updateStatus()
    }

    /** `left:right` modification stamps of the documents, `-1` for a side without one. */
    private fun stamp(): String = documents.joinToString(":") { (it?.modificationStamp ?: -1).toString() }

    /**
     * The block buttons and source editing for the page [stamp] names, drawn in [shown]: only for sides that can be
     * edited. The merged view shows the right side, apart from removed blocks, so only the right side is edited there.
     */
    private fun blockActions(stamp: String, shown: ViewMode): BlockActions {
        val editLeft = shown == ViewMode.SIDE_BY_SIDE && canEdit(0)
        val editRight = canEdit(1)
        val buttons = settings.showBlockActions
        return BlockActions(
            revert = buttons && editRight,
            apply = buttons && editLeft,
            stamp = stamp,
            editLeft = editLeft,
            editRight = editRight,
        )
    }

    /** False for VCS revisions, read-only files and requests marked read-only. */
    private fun canEdit(side: Int): Boolean {
        val content = contents[side] as? DocumentContent ?: return false
        if (DiffUtil.isUserDataFlagSet(DiffUserDataKeys.FORCE_READ_ONLY, content, request, context)) return false
        return DiffUtil.canMakeWritable(content.document)
    }

    /**
     * Replaces the block's lines on the target side with the other side's lines, or for a source edit with the
     * edited source, as one undoable command. Refused, with a re-render, when a document changed after the page was rendered. Returns whether it edited.
     */
    internal fun performBlockAction(request: BlockActionRequest): Boolean {
        val page = rendered ?: return false
        // The page may be the other view of the same documents, still on screen after a resize: check against it.
        val view = page.viewOf(request.stamp)
        if (view == null || stamp() != page.stamp) {
            scheduleRender(0)
            return false
        }
        val diff = page.diff
        if (!blockActions(request.stamp, view).allows(request.action)) return false
        val block = diff.blocks.getOrNull(request.idx) ?: return false
        request.action.editSide?.let { side -> return saveSource(block, side, request.source ?: return false) }
        val region = block.edit ?: return false
        // A moved block goes back as a whole: both ends' regions change in one command (FR-15).
        val regions = listOf(region) + listOfNotNull(block.movePartner?.let { diff.blocks.getOrNull(it)?.edit })
        val (target, source) = if (request.action == BlockAction.REVERT) 1 to 0 else 0 to 1
        val document = documents[target] ?: return false
        val sourceText = documents[source]?.charsSequence ?: ""
        fun edit(r: EditRegion): TextEdit {
            val (to, from) = if (target == 0) r.left to r.right else r.right to r.left
            return TextEdit.replaceLines(document.charsSequence, to, sourceText, from)
        }
        // Computed on the text before any of them applies, then applied from the end so earlier offsets stay valid.
        // Ends whose regions overlap cannot both apply: then only the clicked end changes, like any added or removed block.
        val both = regions.map(::edit).sortedByDescending { it.start }
        val overlap = both.zipWithNext().any { (later, earlier) -> earlier.end > later.start }
        val edits = if (overlap) listOf(edit(region)) else both
        val project = context.project
        if (!DiffUtil.makeWritable(project, document)) return false
        val name = MarkdownReviewBundle.message(if (request.action == BlockAction.REVERT) "command.revert.block" else "command.apply.block")
        WriteCommandAction.writeCommandAction(project).withName(name).run<RuntimeException> {
            // Global, so Undo works from the diff window, which has no editor for the document.
            if (project != null) CommandProcessor.getInstance().markCurrentCommandAsGlobal(project)
            for (edit in edits) document.replaceString(edit.start, edit.end, edit.replacement)
        }
        scheduleRender(0)
        return true
    }

    /**
     * The raw source of block [idx] on [side] (`left` or `right`) as it was when the page at [stamp] was rendered,
     * for the editor a double-click opens (FR-13); `null` when that page is stale. Called on the CEF thread, so it
     * reads only the rendered snapshot; whether the side may be edited is the page's [BlockActions], and saving
     * checks it again.
     */
    internal fun blockSource(side: String, idx: Int, stamp: String): String? {
        val shown = rendered ?: return null
        if (shown.viewOf(stamp) == null) return null
        val target = sideIndex(side)
        val block = shown.diff.blocks.getOrNull(idx) ?: return null
        val range = block.lines(target) ?: return null
        val text = shown.texts[target] ?: return null
        return text.split('\n').subList(range.start, range.end).joinToString("\n")
    }

    /** Replaces the lines of [block] on [side] with [edited], as one undoable command. */
    private fun saveSource(block: BlockInfo, side: Int, edited: String): Boolean {
        val range = block.lines(side) ?: return false
        val document = documents[side] ?: return false
        // Trailing line breaks would add blank lines after the block; an emptied editor removes the block's lines.
        val source = StringUtil.convertLineSeparators(edited).trimEnd('\n')
        val sourceLines = if (source.isBlank()) LineRange(0, 0) else LineRange(0, source.count { it == '\n' } + 1)
        val edit = TextEdit.replaceLines(document.charsSequence, range, source, sourceLines)
        val project = context.project
        if (!DiffUtil.makeWritable(project, document)) return false
        WriteCommandAction.writeCommandAction(project).withName(MarkdownReviewBundle.message("command.edit.block")).run<RuntimeException> {
            if (project != null) CommandProcessor.getInstance().markCurrentCommandAsGlobal(project)
            document.replaceString(edit.start, edit.end, edit.replacement)
        }
        scheduleRender(0)
        return true
    }

    /**
     * Waits for the optional Asciidoctor runtime before the first AsciiDoc render (NFR-12), showing the preparing
     * notice instead of a blank page. Markdown never enters here, and without a runtime the existing raw-text
     * fallback renders as before (NFR-11). Returns true when this render must wait.
     */
    internal fun awaitAsciiDoc(): Boolean {
        if (format != DocumentFormat.ASCIIDOC || !AsciiDocSupport.isAvailable() || AsciiDocSupport.isReady()) return false
        changes = emptyList()
        currentChange = -1
        root.showContent(preparingAsciiDocNotice)
        statusLabel.icon = null
        statusLabel.text = MarkdownReviewBundle.message("asciidoc.preparing")
        if (!isPreparingAsciiDoc) {
            isPreparingAsciiDoc = true
            AsciiDocSupport.prepare {
                isPreparingAsciiDoc = false
                scheduleRender(0)
            }
        }
        return true
    }

    /** Shown while Asciidoctor starts; the page follows when the runtime reports ready. */
    private fun createPreparingAsciiDocNotice(): JComponent =
        EmptyStatePanel(AnimatedIcon.Default.INSTANCE, MarkdownReviewBundle.message("asciidoc.preparing"))

    /**
     * Shown instead of the page when a side is above [LargeFiles.limit] (NFR-4), with each side's actual size, the
     * text viewer, a one-off render above the limit and the setting that holds the limit.
     */
    internal fun createLargeFileNotice(): EmptyStatePanel {
        val limit = LargeFiles.limit()
        val sizes = listOf(0, 1).mapNotNull { side ->
            val text = documents[side]?.immutableCharSequence ?: return@mapNotNull null
            MarkdownReviewBundle.message(
                if (side == 0) "large.file.left" else "large.file.right",
                StringUtil.countNewLines(text) + 1,
                (text.sumOf { SizeLimit.utf8Bytes(it).toLong() } + 1023) / 1024,
            )
        }
        val details = sizes.joinToString(" \u00B7 ") + "\n" +
            MarkdownReviewBundle.message("large.file.limit", limit.maxLines, limit.maxBytes / 1024)
        val buttons = buildList<Pair<String, () -> Unit>> {
            if (context is DiffContextEx) {
                add(MarkdownReviewBundle.message("large.file.open.text") to {
                    context.putUserData(RenderedMarkdownDiffTool.TEXT_VIEWER_FOR_LARGE_FILES, true)
                    context.reopenDiffRequest()
                })
            }
            add(MarkdownReviewBundle.message("large.file.render.anyway") to {
                ignoreSizeLimit = true
                scheduleRender(0)
            })
        }
        return EmptyStatePanel(
            AllIcons.General.Warning,
            MarkdownReviewBundle.message("large.file.title"),
            details,
            buttons,
            MarkdownReviewBundle.message("large.file.change.limit") to {
                ShowSettingsUtil.getInstance().showSettingsDialog(context.project, MarkdownReviewConfigurable::class.java)
            },
        )
    }

    /** Shown instead of the page when the renderer failed: what failed, a retry and the text viewer. */
    internal fun createErrorNotice(error: Throwable): EmptyStatePanel {
        val message = error.message?.lineSequence()?.firstOrNull()?.let { StringUtil.trimMiddle(it, 160) }
        val details = error.javaClass.simpleName + (if (message.isNullOrBlank()) "" else ": $message")
        val buttons = buildList<Pair<String, () -> Unit>> {
            add(MarkdownReviewBundle.message("render.failed.retry") to { scheduleRender(0) })
            if (context is DiffContextEx) add(MarkdownReviewBundle.message("large.file.open.text") to { openTextViewerOnce() })
        }
        return EmptyStatePanel(AllIcons.General.Error, MarkdownReviewBundle.message("render.failed.title"), details, buttons)
    }

    /**
     * Reopens this window in the text viewer, once: the next reopen picks the rendered viewer again. With [scrollTo],
     * the text viewer opens at that side and line.
     */
    private fun openTextViewerOnce(scrollTo: com.intellij.openapi.util.Pair<Side, Int>? = null) {
        val reopen = context as? DiffContextEx ?: return
        if (scrollTo != null) request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, scrollTo)
        context.putUserData(RenderedMarkdownDiffTool.TEXT_VIEWER_ONCE, true)
        try {
            reopen.reopenDiffRequest()
        } finally {
            ApplicationManager.getApplication().invokeLater({
                context.putUserData(RenderedMarkdownDiffTool.TEXT_VIEWER_ONCE, null)
                if (scrollTo != null) request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, null)
            }, ModalityState.any())
        }
    }

    /** The directory of a local file as a `file:` URI ending with `/`, for resolving relative images. */
    private fun baseUri(content: DiffContent): String? {
        val dir = (content as? DocumentContent)?.highlightFile?.takeIf { it.isInLocalFileSystem }?.parent ?: return null
        return runCatching { dir.toNioPath().toUri().toString() }.getOrNull()?.let { if (it.endsWith("/")) it else "$it/" }
    }

    private fun updateStatus() {
        statusLabel.icon = null
        val position = when {
            changes.isEmpty() -> MarkdownReviewBundle.message("status.no.differences")
            currentChange < 0 -> MarkdownReviewBundle.message("status.changes", changes.size)
            else -> MarkdownReviewBundle.message("status.change.of", currentChange + 1, changes.size)
        }
        statusLabel.text = (listOf(position) + changeSummary(changes)).joinToString(" \u00B7 ")
    }

    private fun goToChange(index: Int) {
        currentChange = index
        browserPanel.goTo(changes[index].idx)
        updateStatus()
    }

    /**
     * The right-click menu of block [idx] on [side] (P3.4), shown at [at] in the page's component, for the page
     * rendered at [stamp]; nothing for a stale page.
     */
    private fun showBlockMenu(side: String, idx: Int, stamp: String, at: Point) {
        val shown = rendered ?: return
        if (shown.viewOf(stamp) == null) return
        val block = shown.diff.blocks.getOrNull(idx) ?: return
        val target = sideIndex(side)
        val range = block.lines(target) ?: return
        val component = browserPanel.component
        JBPopupFactory.getInstance().createActionGroupPopup(
            null,
            DefaultActionGroup(blockMenuActions(target, range) + Separator.getInstance() + exportActions),
            DataManager.getInstance().getDataContext(component),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,
            false,
        ).show(RelativePoint(component, at))
    }

    /**
     * The actions of a block's menu: a review comment in a pull request window, its source, the text diff at its
     * line, and its history when it has one.
     */
    internal fun blockMenuActions(side: Int, range: LineRange): List<AnAction> = listOfNotNull(
        if (isReviewWindow()) menuAction("block.menu.comment") { commentOn(side, range) } else null,
        menuAction("block.menu.source") { navigateToSource(if (side == 0) "left" else "right", range.start) },
        if (context is DiffContextEx) menuAction("block.menu.text.diff") { openTextDiffAt(side, range.start) } else null,
        historyFile(side)?.let { file -> menuAction("block.menu.history") { showHistory(file, range) } },
    )

    private fun menuAction(key: String, perform: () -> Unit): AnAction =
        object : DumbAwareAction(MarkdownReviewBundle.message(key)) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = perform()
        }

    /**
     * Shows this request in the text viewer, scrolled to [line] of [side]. In a pull request window that viewer has
     * the review comment gutter, which is how a review comment starts from a rendered block. The rendered viewers
     * step aside for this one reopen only, so the viewer switcher offers them again right after.
     */
    internal fun openTextDiffAt(side: Int, line: Int) =
        openTextViewerOnce(com.intellij.openapi.util.Pair.create(if (side == 0) Side.LEFT else Side.RIGHT, line))

    /**
     * True in a pull request's diff window, where lines take review comments. The review plugins are optional, so
     * this looks for their review actions among the window's context actions by id instead of linking against them.
     */
    internal fun isReviewWindow(): Boolean {
        if (context !is DiffContextEx) return false
        val actions = context.getUserData(DiffUserDataKeys.CONTEXT_ACTIONS) ?: return false
        val manager = ActionManager.getInstance()
        return actions.any { action -> manager.getId(action) in REVIEW_ACTION_IDS }
    }

    /**
     * Starts a review comment on a block: opens the text diff, which has the review gutter, at the block's last line
     * (where GitHub attaches a comment on a range) and says where to click. The review plugins offer no API to open
     * their comment editor from here, so this is the one step left to the reviewer.
     */
    internal fun commentOn(side: Int, range: LineRange) {
        val line = maxOf(range.start, range.end - 1)
        openTextDiffAt(side, line)
        NotificationGroupManager.getInstance().getNotificationGroup(ExportRenderedDiffAction.NOTIFICATION_GROUP)
            .createNotification(MarkdownReviewBundle.message("block.comment.hint", line + 1), NotificationType.INFORMATION)
            .notify(context.project)
    }

    /** The local file under version control that [side] shows, for its history; `null` for revisions and other files. */
    private fun historyFile(side: Int): VirtualFile? {
        val project = context.project ?: return null
        val file = (contents[side] as? DocumentContent)?.highlightFile?.takeIf { it.isInLocalFileSystem } ?: return null
        if (FileDocumentManager.getInstance().getDocument(file) !== documents[side]) return null
        return file.takeIf { ProjectLevelVcsManager.getInstance(project).getVcsFor(it) != null }
    }

    /**
     * Opens [file] with the block's lines selected and runs the platform's "Show History for Selection" on them, so
     * the history lists only the commits that changed this block.
     */
    private fun showHistory(file: VirtualFile, range: LineRange) {
        val project = context.project ?: return
        // navigateInEditor rather than FileEditorManager.openTextEditor, which 2026.3 deprecates with the other
        // synchronous openFile calls.
        if (!OpenFileDescriptor(project, file, range.start, 0).navigateInEditor(project, true)) return
        val editor = (FileEditorManager.getInstance(project).getSelectedEditor(file) as? TextEditor)?.editor ?: return
        val document = editor.document
        val last = (range.end - 1).coerceIn(range.start, document.lineCount - 1)
        editor.selectionModel.setSelection(document.getLineStartOffset(range.start), document.getLineEndOffset(last))
        val action = ActionManager.getInstance().getAction(SHOW_HISTORY_FOR_SELECTION) ?: return
        ActionManager.getInstance().tryToExecute(action, null, editor.contentComponent, ActionPlaces.EDITOR_POPUP, true)
    }

    private fun navigateToSource(side: String, line: Int) {
        val content = contents[sideIndex(side)] as? DocumentContent ?: return
        content.getNavigatable(LineCol(line, 0))?.let { OpenSourceUtil.navigate(true, it) }
    }

    /**
     * Next and previous change, bound to the viewer's component under the shortcuts of the platform's actions, and
     * shown on the toolbar as Previous and Next Change, with the shortcut in their tooltips.
     */
    internal val navigationActions = listOf(ChangeNavigation(forward = true), ChangeNavigation(forward = false))

    /**
     * Moves between the changes of the rendered page. The diff window's own Next/Previous Difference actions only
     * reach a viewer through internal API, so the viewer binds their shortcuts (F7 / Shift+F7 by default) to these
     * actions on its component, which take precedence while focus is inside it. At the first or last change the
     * action is disabled and the shortcut falls through to the diff window, which moves on to the next file.
     */
    internal inner class ChangeNavigation(private val forward: Boolean) : DumbAwareAction(
        MarkdownReviewBundle.message(if (forward) "action.next.change" else "action.previous.change"),
        null,
        if (forward) AllIcons.Actions.NextOccurence else AllIcons.Actions.PreviousOccurence,
    ) {
        val shortcutActionId: String = if (forward) IdeActions.ACTION_NEXT_DIFF else IdeActions.ACTION_PREVIOUS_DIFF

        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = if (forward) currentChange < changes.size - 1 else currentChange > 0
        }

        override fun actionPerformed(e: AnActionEvent) {
            val target = currentChange + if (forward) 1 else -1
            if (target in changes.indices) goToChange(target)
        }
    }

    /** The index of [side] (`left` or `right`) in [contents] and [documents]. */
    private fun sideIndex(side: String): Int = if (side == "left") 0 else 1

    /** The block's source lines on side [side], 0 left and 1 right; `null` when it has none there. */
    private fun BlockInfo.lines(side: Int): LineRange? = if (side == 0) left else right

    /**
     * A diff on screen, the documents' stamps it was computed from, their texts, `\n`-separated, per side, and the
     * view it was drawn in.
     */
    private data class Rendered(val diff: RenderedDiff, val stamp: String, val texts: List<String?>, val mode: ViewMode) {
        /** What the page sends back with each click: the documents' [stamp] and the view, which allows other buttons. */
        val pageStamp: String get() = pageStamp(mode)

        private fun pageStamp(view: ViewMode) = "${view.name}:$stamp"

        /**
         * The view of the page [pageStamp] names, when it shows these documents; `null` for an older page. Its blocks
         * are this diff's blocks in either view.
         */
        fun viewOf(pageStamp: String): ViewMode? =
            ViewMode.entries.firstOrNull { pageStamp == pageStamp(it) }
    }

    /** What a render produced: a page, nothing because a side is too large, or the renderer's failure. */
    private sealed interface RenderResult {
        data class Done(val rendered: Rendered) : RenderResult
        data object TooLarge : RenderResult
        data class Failed(val error: Exception) : RenderResult
    }

    /** The narrow-window banner above whatever [showContent] last put in place: the page or a notice. */
    private inner class RootPanel : JPanel(BorderLayout()) {
        private var content: JComponent = browserPanel.component

        init {
            add(narrowBanner, BorderLayout.NORTH)
            add(content, BorderLayout.CENTER)
        }

        fun showContent(content: JComponent) {
            if (content === this.content) return
            remove(this.content)
            this.content = content
            add(content, BorderLayout.CENTER)
            revalidate()
            repaint()
        }
    }

    internal companion object {
        private val LOG = Logger.getInstance(RenderedDiffViewer::class.java)

        /** Below this width, in unscaled pixels, a side-by-side window shows the merged view (two columns get cramped). */
        internal const val NARROW_WIDTH = 800

        /** Set on a diff window's context once the user keeps it side by side although it is narrow. */
        private val KEEP_SIDE_BY_SIDE = Key.create<Boolean>("MarkdownReview.keepSideBySide")

        /**
         * Actions that only a pull request diff window puts among its context actions: the GitHub plugin's
         * "Submit Review" (see `GHPRDiffService.createDiffContext` in intellij-community).
         */
        val REVIEW_ACTION_IDS = setOf("Github.PullRequest.Review.Submit")

        /**
         * The count of each kind of change, for example `2 added`, `1 moved`; kinds with none are left out. Both ends
         * of a moved block count as one move, not as a removal and an addition.
         */
        fun changeSummary(changes: List<BlockInfo>): List<String> {
            val counts = listOf(
                "status.count.added" to changes.count { it.status == BlockStatus.ADDED && it.movedFrom == null },
                "status.count.removed" to changes.count { it.status == BlockStatus.REMOVED && it.movedTo == null },
                "status.count.modified" to changes.count { it.status == BlockStatus.MODIFIED },
                "status.count.moved" to changes.count { it.movedFrom != null },
            )
            return counts.filter { it.second > 0 }.map { (key, count) -> MarkdownReviewBundle.message(key, count) }
        }

        /** The platform's "Show History for Selection" action. */
        private const val SHOW_HISTORY_FOR_SELECTION = "Vcs.ShowHistoryForBlock"

        private fun defaultView(parent: Disposable, onSourceClick: (String, Int) -> Unit): RenderedDiffView =
            if (JBCefApp.isSupported()) MarkdownDiffPanel(parent, onSourceClick) else JcefUnavailableView()
    }

    /**
     * Asks where to save the rendered diff and writes it there: a standalone HTML file ([HtmlExport]) or a PDF printed
     * by the browser (P3.6). Shows a notification with the outcome.
     */
    private fun export(pdf: Boolean) {
        if (rendered == null || !browserPanel.canExport) return
        val ext = if (pdf) "pdf" else "html"
        val descriptor = FileSaverDescriptor(
            MarkdownReviewBundle.message("export.$ext.title"),
            MarkdownReviewBundle.message("export.$ext.description"),
            ext,
        )
        val name = HtmlExport.defaultFileName((contents.getOrNull(1) as? DocumentContent)?.highlightFile?.name, ext)
        val target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, context.project)
            .save(null as Path?, name)?.file?.toPath() ?: return
        val finished = { ok: Boolean -> ExportRenderedDiffAction.notifyExported(context.project, target, ok) }
        if (pdf) {
            browserPanel.printToPdf(target, finished)
            return
        }
        val title = request.title ?: name
        val remoteImages = settings.loadRemoteImages
        browserPanel.snapshot { snapshot ->
            ApplicationManager.getApplication().executeOnPooledThread {
                val ok = snapshot != null && runCatching {
                    Files.writeString(target, HtmlExport.finish(snapshot, title, remoteImages))
                }.isSuccess
                finished(ok)
            }
        }
    }

    /** Export as HTML and as PDF, in the block menu and behind [exportGroup]. */
    internal val exportActions: List<AnAction> = listOf(ExportAction(pdf = false), ExportAction(pdf = true))

    /** The toolbar's Export button, which opens [exportActions]. */
    internal val exportGroup: DefaultActionGroup =
        DefaultActionGroup(MarkdownReviewBundle.message("action.export.group"), exportActions).apply {
            isPopup = true
            templatePresentation.icon = AllIcons.ToolbarDecorator.Export
            templatePresentation.description = MarkdownReviewBundle.message("action.export.group.description")
        }

    /** The toolbar's Settings button: opens the plugin's page in the IDE settings dialog. */
    internal val settingsAction: AnAction = object : DumbAwareAction(
        MarkdownReviewBundle.message("action.settings"),
        MarkdownReviewBundle.message("action.settings.description"),
        AllIcons.General.Settings,
    ) {
        override fun getActionUpdateThread() = ActionUpdateThread.BGT
        override fun actionPerformed(e: AnActionEvent) {
            ShowSettingsUtil.getInstance().showSettingsDialog(context.project, MarkdownReviewConfigurable::class.java)
        }
    }

    private inner class ExportAction(private val pdf: Boolean) :
        DumbAwareAction(MarkdownReviewBundle.message(if (pdf) "action.export.pdf" else "action.export.html")) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = rendered != null && browserPanel.canExport
        }
        override fun actionPerformed(e: AnActionEvent) = export(pdf)
    }

    private inner class OptionToggle(
        key: String,
        private val get: () -> Boolean,
        private val set: (Boolean) -> Unit,
    ) : DumbAwareToggleAction(MarkdownReviewBundle.message(key)) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun isSelected(e: AnActionEvent) = get()
        override fun setSelected(e: AnActionEvent, state: Boolean) {
            set(state)
            scheduleRender(0)
        }
    }
}
