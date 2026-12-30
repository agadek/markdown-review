package pl.mdreview.ide

import com.intellij.openapi.diff.DiffColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import pl.mdreview.api.DocumentFormat
import pl.mdreview.api.RenderedDiff
import pl.mdreview.render.Theme
import java.awt.Color
import java.util.Base64
import java.util.UUID

/**
 * Wraps the renderer's fragment into a full page: theme variables from the current editor scheme,
 * a CSP that blocks every script but ours, and the bridge script that talks back to Kotlin.
 */
object HtmlPage {

    /**
     * @param queryJs JS expression from `JBCefJSQuery.inject("msg")`, with `msg` as the payload variable.
     * @param remoteImages also allow `http:` / `https:` images (NFR-8, off by default).
     * @param actions block buttons to add to every block with an edit region (FR-12).
     * @param renderMath draw formulas with the bundled KaTeX (P2.8); off, they stay monospace source.
     * @param userCss the custom stylesheet ([UserStylesheet]), applied after every other style (P3.6).
     * @param restoreOffset how far, in CSS pixels, the page was scrolled past the top of block [restoreIdx].
     * @param currentIdx the block that change navigation marked current on the page this one replaces, or -1.
     * @param legend show the legend of change markers and block gestures above the diff, until dismissed.
     */
    fun build(
        diff: RenderedDiff,
        queryJs: String,
        restoreIdx: Int,
        remoteImages: Boolean = false,
        actions: BlockActions = BlockActions.NONE,
        renderMath: Boolean = true,
        userCss: String? = null,
        restoreOffset: Int = 0,
        currentIdx: Int = -1,
        legend: Boolean = false,
    ): String {
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val math = renderMath && diff.bodyHtml.contains(MATH_CLASS)
        // KaTeX's fonts are inlined as data: URIs, the only fonts the page may load.
        val fonts = if (math) " font-src data:;" else ""
        return """
            <!DOCTYPE html>
            <html class="mdr-theme-${if (isDark()) "dark" else "light"}"><head><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src ${imgSources(remoteImages)}; style-src 'unsafe-inline';$fonts script-src 'nonce-$nonce'">
            <style>${themeCss()}</style>
            <style>${diff.css}</style>
            <style>$PANEL_CSS</style>
            ${if (userCss.isNullOrBlank()) "" else "<style id=\"mdr-user-css\">$userCss</style>"}
            </head><body>
            ${diff.bodyHtml}
            <script nonce="$nonce">
            window.mdrSend = function(msg) { $queryJs };
            $BRIDGE_JS
            mdr.restore($restoreIdx, $restoreOffset);
            mdr.markCurrent($currentIdx);
            mdr.setStamp(${jsString(actions.stamp)});
            ${overviewJs()}
            ${hintsJs(actions, legend)}
            ${actionsJs(diff, actions)}
            </script>
            </body></html>
        """.trimIndent().let { page ->
            // Appended after trimIndent: the library is large and has no indentation to trim.
            val scripts = mermaidScripts(diff, nonce, restoreIdx) + if (math) mathScripts(nonce, restoreIdx) else ""
            if (scripts.isEmpty()) page else page.removeSuffix("</body></html>") + scripts + "\n</body></html>"
        }
    }

    /**
     * KaTeX's stylesheet with its fonts inlined, the bundled `katex.min.js` and the script that draws every
     * `.mdr-math` element, for pages that have one. The scripts run under the page's nonce.
     */
    private fun mathScripts(nonce: String, restoreIdx: Int): String =
        "<style>" + katexCss + "</style>\n" +
            "<script nonce=\"$nonce\">" + katexJs + "</script>\n" +
            "<script nonce=\"$nonce\">" + MATH_RUN_JS + "mdrDrawMath($restoreIdx);</script>"

    private fun resource(path: String): ByteArray =
        HtmlPage::class.java.getResourceAsStream(path)?.use { it.readBytes() } ?: error("Missing resource $path")

    /** A bundled script ready to inline in a `<script>`: no string in it can end that element early. */
    private fun inlineScript(path: String): String =
        resource(path).toString(Charsets.UTF_8).replace("</script", "<\\/script")

    /** `katex.min.js`, pinned in `src/main/resources/pl/mdreview/katex` (see THIRD_PARTY_NOTICES.md). */
    private val katexJs: String by lazy { inlineScript("$KATEX_DIR/katex.min.js") }

    /**
     * `katex.min.css` with each font's `src` replaced by its bundled WOFF2 file as a data: URI. A page loaded with
     * `loadHTML` has no base URL for the stylesheet's relative font paths, and the CSP allows no other source.
     */
    private val katexCss: String by lazy {
        val css = resource("$KATEX_DIR/katex.min.css").toString(Charsets.UTF_8)
        KATEX_FONT_SRC.replace(css) { match ->
            val font = Base64.getEncoder().encodeToString(resource("$KATEX_DIR/fonts/${match.groupValues[1]}.woff2"))
            "src:url(data:font/woff2;base64,$font) format(\"woff2\")"
        }
    }

    /**
     * The bundled `mermaid.js` and the script that draws every `.mdr-mermaid` block, only for pages
     * that have one. Both run under the page's nonce, so the CSP needs nothing beyond `script-src 'nonce-…'`.
     */
    private fun mermaidScripts(diff: RenderedDiff, nonce: String, restoreIdx: Int): String {
        if (!diff.bodyHtml.contains(MERMAID_CLASS)) return ""
        val theme = if (isDark()) "dark" else "default"
        return "<script nonce=\"$nonce\">" + mermaidJs + "</script>\n" +
            "<script nonce=\"$nonce\">" + MERMAID_RUN_JS + MERMAID_COMPARE_JS +
            "mdrDrawDiagrams('$theme', $restoreIdx, ${diagramLabelsJs()});</script>"
    }

    /** Texts for the line over a changed diagram; `{0}` is the count. */
    internal fun diagramLabelsJs(): String =
        listOf("added", "removed", "changed", "title", "none")
            .joinToString(", ", "{", "}") { "$it: ${jsString(MarkdownReviewBundle.message("diagram.summary.$it"))}" }

    /** `mermaid.min.js`, pinned in `src/main/resources/pl/mdreview/mermaid` (see THIRD_PARTY_NOTICES.md). */
    private val mermaidJs: String by lazy { inlineScript(MERMAID_JS) }

    private fun isDark() = ColorUtil.isDark(EditorColorsManager.getInstance().globalScheme.defaultBackground)

    /**
     * The overview strip on the page's right edge: one mark per change, named by its type in the tooltip, and a thumb
     * for the part on screen. While no change is on screen, a pill says how many are below or above.
     */
    fun overviewJs(): String {
        fun text(key: String) = jsString(MarkdownReviewBundle.message(key))
        val types = listOf("added", "removed", "modified", "moved").map { "$it: ${text("change.$it")}" }
        val pill = listOf("one", "many").map { "$it: ${text("overview.changes.$it")}" } +
            listOf("below", "above").map { "$it: ${text("overview.$it")}" }
        return (types + pill).joinToString(", ", "mdr.overview({", "});")
    }

    /**
     * The labels of the block toolbar that hover shows (edit source, go to source, more actions) and, while
     * [legend], the change summary above the diff: a count per change type, with the block gestures behind a ? button.
     */
    fun hintsJs(actions: BlockActions, legend: Boolean): String {
        val click = if (SystemInfo.isMac) "Cmd" else "Ctrl"
        fun text(key: String, vararg params: Any) = jsString(MarkdownReviewBundle.message(key, *params))
        val hints = buildList {
            if (actions.edits) add(MarkdownReviewBundle.message("legend.hint.edit"))
            add(MarkdownReviewBundle.message("legend.hint.source", click))
            add(MarkdownReviewBundle.message("legend.hint.menu"))
        }.joinToString(" \u00B7 ")
        return "mdr.hints({legend: $legend, edit: ${text("hover.edit")}, source: ${text("hover.source", click)}, " +
            "more: ${text("hover.more")}, editLabel: ${text("hover.edit.label")}, sourceLabel: ${text("hover.source.label")}, " +
            "moreLabel: ${text("hover.more.label")}, added: ${text("status.count.added")}, removed: ${text("status.count.removed")}, " +
            "modified: ${text("status.count.modified")}, moved: ${text("status.count.moved")}, " +
            "placeholder: ${text("legend.placeholder")}, step: ${text("legend.step")}, help: ${text("legend.help")}, " +
            "hints: ${jsString(hints)}, dismiss: ${text("legend.dismiss")}});"
    }

    /** The calls that add the block buttons and turn on source editing, or nothing when the page has neither. */
    fun actionsJs(diff: RenderedDiff, actions: BlockActions): String = buttonsJs(diff, actions) + editingJs(diff, actions)

    /** Double-click editing of the sides [actions] allows (FR-13), with the editor's label and hints. */
    private fun editingJs(diff: RenderedDiff, actions: BlockActions): String {
        if (!actions.edits) return ""
        val save = (if (SystemInfo.isMac) "Cmd" else "Ctrl") + "+Enter"
        val label = MarkdownReviewBundle.message(
            if (diff.format == DocumentFormat.ASCIIDOC) "block.editor.label.asciidoc" else "block.editor.label.markdown",
        )
        return "mdr.editing({left: ${actions.editLeft}, right: ${actions.editRight}}, ${jsString(actions.stamp)}, " +
            "${jsString(MarkdownReviewBundle.message("block.editor.hint", save))}, " +
            "${jsString(MarkdownReviewBundle.message("block.editor.refused"))}, ${jsString(label)});"
    }

    private fun buttonsJs(diff: RenderedDiff, actions: BlockActions): String {
        if (!actions.any) return ""
        val blocks = diff.blocks.filter { it.edit != null }.joinToString(",") { it.idx.toString() }
        fun button(action: BlockAction, enabled: Boolean): String {
            if (!enabled) return "null"
            return "{action: ${jsString(action.id)}, " +
                "label: ${jsString(MarkdownReviewBundle.message("block.${action.id}.text"))}, " +
                "arrow: ${jsString(MarkdownReviewBundle.message("block.${action.id}.arrow"))}, " +
                "title: ${jsString(MarkdownReviewBundle.message("block.${action.id}.description"))}}"
        }
        return "mdr.actions([$blocks], [${button(BlockAction.APPLY, actions.apply)}, " +
            "${button(BlockAction.REVERT, actions.revert)}], ${jsString(actions.stamp)});"
    }

    /** [text] as a JavaScript string literal that is also safe inside `<script>`. */
    fun jsString(text: String): String = buildString {
        append('"')
        for (c in text) {
            if (c.isLetterOrDigit() && c.code < 0x80 || c in " .,:;!?()-_") append(c)
            else append("\\u").append(String.format("%04x", c.code))
        }
        append('"')
    }

    fun imgSources(remoteImages: Boolean) = if (remoteImages) "file: data: https: http:" else "file: data:"

    fun themeCss(): String {
        val scheme = EditorColorsManager.getInstance().globalScheme
        val bg = scheme.defaultBackground
        val fg = scheme.defaultForeground
        val dark = isDark()
        fun diffBg(key: TextAttributesKey, fallback: Color) =
            scheme.getAttributes(key)?.backgroundColor ?: fallback
        val removed = diffBg(DiffColors.DIFF_DELETED, if (dark) Color(0x484A4A) else Color(0xD6D6D6))
        val added = diffBg(DiffColors.DIFF_INSERTED, if (dark) Color(0x294436) else Color(0xBEE6BE))
        val modified = diffBg(DiffColors.DIFF_MODIFIED, if (dark) Color(0x385570) else Color(0xC2D8F2))
        // Removed blocks are red per spec, regardless of IntelliJ's grey "deleted" color.
        val removedRed = if (dark) Color(0x5C2B2B) else Color(0xF7D4D4)
        val derivedRemovedBg = if (isGrey(removed)) removedRed else removed
        // Dark schemes give "modified" and "inserted" about the same lightness, so a green word inside a blue
        // block barely stands out (Darcula: 1.04:1). In dark mode the block only gets a tint (its marker bar
        // already says "modified") and the word marks get a saturated color of their own.
        fun wordBg(c: Color) = if (dark) vivid(c) else ColorUtil.mix(c, fg, 0.15)
        // Colors the user set under Editor | Color Scheme | Markdown Review win over the derived ones.
        // Next come SMART Diff's colors, when it is installed (FR-28); a SMART Diff color is used as it is.
        fun custom(key: TextAttributesKey) = MarkdownReviewColors.background(scheme, key)
        val smartDiffEnabled = SmartDiffColors.enabled()
        fun smartDiff(kind: SmartDiffColors.Kind) = if (smartDiffEnabled) SmartDiffColors.background(scheme, kind) else null
        val removedBase = smartDiff(SmartDiffColors.Kind.REMOVED) ?: derivedRemovedBg
        val addedBase = smartDiff(SmartDiffColors.Kind.ADDED) ?: added
        val removedBg = custom(MarkdownReviewColors.REMOVED_BLOCK) ?: removedBase
        val addedBg = custom(MarkdownReviewColors.ADDED_BLOCK) ?: addedBase
        val modifiedBg = custom(MarkdownReviewColors.MODIFIED_BLOCK) ?: smartDiff(SmartDiffColors.Kind.CHANGED)
            ?: if (dark) ColorUtil.mix(bg, modified, 0.4) else modified
        val movedBg = custom(MarkdownReviewColors.MOVED_BLOCK) ?: smartDiff(SmartDiffColors.Kind.MOVED)
        val removedWordBg = custom(MarkdownReviewColors.REMOVED_WORDS) ?: wordBg(removedBase)
        val addedWordBg = custom(MarkdownReviewColors.ADDED_WORDS) ?: wordBg(addedBase)
        val vars = mapOf(
            "--md-bg" to css(bg),
            "--md-fg" to css(fg),
            "--md-muted" to css(UIUtil.getContextHelpForeground()),
            "--md-border" to css(JBColor.border()),
            "--md-link" to css(JBUI.CurrentTheme.Link.Foreground.ENABLED),
            "--md-code-bg" to css(ColorUtil.mix(bg, fg, 0.06)),
            "--md-removed-bg" to css(removedBg),
            "--md-added-bg" to css(addedBg),
            "--md-modified-bg" to css(modifiedBg),
            "--md-placeholder-bg" to css(ColorUtil.mix(bg, fg, 0.03)),
            "--md-removed-word-bg" to css(removedWordBg),
            "--md-added-word-bg" to css(addedWordBg),
            "--md-font" to "'${UIUtil.getLabelFont().family}', system-ui, sans-serif",
            "--md-font-size" to "${UIUtil.getLabelFont().size}px",
            "--md-mono-font" to "'${scheme.editorFontName}', monospace",
        ) + movedBg?.let { mapOf("--md-moved-bg" to css(it)) }.orEmpty() + Theme.alertVariables(dark)
        return ":root { color-scheme: ${if (dark) "dark" else "light"}; " +
            vars.entries.joinToString(" ") { "${it.key}: ${it.value};" } + " }"
    }

    private fun isGrey(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) < 16

    /** [c]'s hue, saturated and lightened enough to read as a word mark on a dark tinted block. */
    internal fun vivid(c: Color): Color {
        val hsb = Color.RGBtoHSB(c.red, c.green, c.blue, null)
        return Color(Color.HSBtoRGB(hsb[0], maxOf(hsb[1], 0.6f), maxOf(hsb[2], 0.42f)))
    }

    private fun css(c: Color) = "#" + ColorUtil.toHex(c)

    private const val MERMAID_JS = "/pl/mdreview/mermaid/mermaid.min.js"
    private const val MERMAID_CLASS = "mdr-mermaid"

    /** The start of a formula element's class attribute; escaped document text cannot contain the quote. */
    private const val MATH_CLASS = "\"mdr-math mdr-math-"
    private const val KATEX_DIR = "/pl/mdreview/katex"

    /** A KaTeX `@font-face` source list: WOFF2, WOFF and TrueType files under `fonts/`. */
    private val KATEX_FONT_SRC = Regex("""src:url\(fonts/([\w-]+)\.woff2\) format\("woff2"\)[^;}]*""")

    /**
     * Draws every formula with KaTeX, in batches so a long document does not block scrolling for long. A formula
     * KaTeX cannot parse keeps its source, marked `.mdr-math-failed` with KaTeX's message as its tooltip (and below a
     * block formula); for a changed block formula the row's source diff opens instead, with the message on top.
     * Drawing changes row heights, so the restored position is applied again at the end unless the user scrolled.
     */
    private const val MATH_RUN_JS = """
        function mdrDrawMath(restoreIdx) {
          var moved = false;
          ['wheel', 'keydown', 'mousedown', 'touchstart'].forEach(function(t) {
            window.addEventListener(t, function() { moved = true; }, {once: true, passive: true});
          });
          var all = Array.prototype.slice.call(document.querySelectorAll('.mdr-math:not(.mdr-math-failed)'));
          var n = 0;
          function draw(el) {
            var tex = el.getAttribute('data-tex') || el.textContent;
            var source = el.getAttribute('data-source');
            var display = el.classList.contains('mdr-math-display');
            try {
              katex.render(tex, el, {displayMode: display, throwOnError: true, trust: false, strict: 'ignore'});
              el.classList.add('mdr-math-drawn');
            } catch (err) {
              el.textContent = source || tex;
              var text = String((err && err.message) || err);
              el.classList.add('mdr-math-failed');
              el.title = text;
              if (!display) return;
              var msg = document.createElement('div');
              msg.className = 'mdr-math-error';
              msg.textContent = text;
              el.after(msg);
              var row = el.closest('.mdr-math-row');
              var source = row && row.querySelector(':scope > details.mdr-math-source');
              if (source) {
                source.querySelector('summary').after(msg.cloneNode(true));
                source.open = true;
              }
            }
          }
          function next() {
            var end = Math.min(n + 50, all.length);
            for (; n < end; n++) draw(all[n]);
            if (n < all.length) setTimeout(next, 0);
            else if (!moved) mdr.restore(restoreIdx);
          }
          next();
        }
    """

    /**
     * Draws the diagrams one at a time, so a large one does not block scrolling for long. A diagram that
     * Mermaid cannot parse keeps its source with Mermaid's message above it; for a changed diagram the
     * row's source diff opens instead, with the message on top. Drawing changes row heights, so the
     * restored position is applied again at the end unless the user has scrolled meanwhile.
     */
    private const val MERMAID_RUN_JS = """
        function mdrDrawDiagrams(theme, restoreIdx, labels) {
          var moved = false;
          ['wheel', 'keydown', 'mousedown', 'touchstart'].forEach(function(t) {
            window.addEventListener(t, function() { moved = true; }, {once: true, passive: true});
          });
          var font = getComputedStyle(document.documentElement).getPropertyValue('--md-font');
          mermaid.initialize({startOnLoad: false, securityLevel: 'strict', suppressErrorRendering: true, theme: theme, fontFamily: font});
          var blocks = Array.prototype.slice.call(document.querySelectorAll('.mdr-mermaid'));
          var n = 0;
          function next() {
            if (n >= blocks.length) {
              mdrCompareDiagrams(labels);
              if (!moved) mdr.restore(restoreIdx);
              return;
            }
            var el = blocks[n];
            var id = 'mdr-mermaid-' + n++;
            var code = el.querySelector('.mdr-mermaid-code');
            mermaid.render(id, code.textContent).then(function(out) {
              var box = document.createElement('div');
              box.className = 'mdr-mermaid-svg';
              box.innerHTML = out.svg;
              el.insertBefore(box, code);
              el.classList.add('mdr-mermaid-drawn');
            }, function(err) {
              var stray = document.getElementById('d' + id);
              if (stray) stray.remove();
              var msg = document.createElement('div');
              msg.className = 'mdr-mermaid-error';
              msg.textContent = String((err && err.message) || err);
              el.insertBefore(msg, code);
              el.classList.add('mdr-mermaid-failed');
              var row = el.closest('.mdr-mermaid-row');
              var source = row && row.querySelector(':scope > details.mdr-mermaid-source');
              if (source) {
                // The drawings are hidden while the source diff is open: repeat the message there.
                var note = msg.cloneNode(true);
                source.querySelector('summary').after(note);
                source.open = true;
              }
            }).then(function() { setTimeout(next, 0); });
          }
          next();
        }
    """

    /**
     * Marks what changed between the old and the new drawing of each changed diagram: a node, edge, actor
     * or message only in the new drawing gets `mdr-shape-added`, one only in the old drawing gets
     * `mdr-shape-removed`, and a node whose text changed gets `mdr-shape-changed` in both. Nodes and edges
     * are matched by the id Mermaid derives from the diagram source (`flowchart-A`, `L_A_B`, `classId-Foo`,
     * `state-Idle`, `entity-USER`), with the per-drawing prefix and counter removed; actors and messages of
     * a sequence diagram by their text, and by how many there are when a label repeats. A line above the
     * row counts the changes.
     */
    private const val MERMAID_COMPARE_JS = """
        function mdrShapeKey(el, svgId) {
          var id = el.id || '';
          if (svgId && id.indexOf(svgId + '-') === 0) id = id.slice(svgId.length + 1);
          return id.replace(/-\d+$/, '').replace(/^(L_.*)_\d+$/, '$1');
        }
        function mdrShapes(drawing) {
          var svg = drawing.querySelector('.mdr-mermaid-svg > svg');
          if (!svg) return null;
          var shapes = {};
          function add(key, el, text) {
            var s = shapes[key] || (shapes[key] = {els: [], text: text});
            s.els.push(el);
          }
          svg.querySelectorAll('g.node[id]').forEach(function(g) { add('n:' + mdrShapeKey(g, svg.id), g, g.textContent.trim()); });
          svg.querySelectorAll('path.flowchart-link[id]').forEach(function(p) { add('e:' + mdrShapeKey(p, svg.id), p, ''); });
          svg.querySelectorAll('text.actor, text.messageText').forEach(function(t) { add('t:' + t.textContent.trim(), t, ''); });
          return shapes;
        }
        function mdrCompareDiagrams(labels) {
          document.querySelectorAll('.mdr-mermaid-row').forEach(function(row) {
            var drawings = row.querySelectorAll(':scope > .mdr-side .mdr-mermaid, :scope > .mdr-mermaid-pair .mdr-mermaid');
            if (drawings.length !== 2) return;
            var before = mdrShapes(drawings[0]), after = mdrShapes(drawings[1]);
            if (!before || !after) return;
            var count = {added: 0, removed: 0, changed: 0};
            function mark(els, cls) { els.forEach(function(el) { el.classList.add(cls); }); }
            Object.keys(after).forEach(function(k) {
              if (!before[k]) { mark(after[k].els, 'mdr-shape-added'); count.added++; }
              else if (before[k].text !== after[k].text) {
                mark(before[k].els, 'mdr-shape-changed'); mark(after[k].els, 'mdr-shape-changed'); count.changed++;
              } else {
                // Messages and actors are keyed by text, so a repeated label shares a key: compare how many there are.
                var extra = after[k].els.length - before[k].els.length;
                if (extra > 0) { mark(after[k].els.slice(-extra), 'mdr-shape-added'); count.added += extra; }
                if (extra < 0) { mark(before[k].els.slice(extra), 'mdr-shape-removed'); count.removed -= extra; }
              }
            });
            Object.keys(before).forEach(function(k) {
              if (!after[k]) { mark(before[k].els, 'mdr-shape-removed'); count.removed++; }
            });
            var line = document.createElement('div');
            line.className = 'mdr-diagram-summary';
            var title = document.createElement('span');
            title.textContent = count.added + count.removed + count.changed ? labels.title : labels.none;
            line.appendChild(title);
            ['added', 'removed', 'changed'].forEach(function(kind) {
              if (!count[kind]) return;
              var part = document.createElement('span');
              part.className = 'mdr-diagram-summary-' + kind;
              part.textContent = labels[kind].replace('{0}', count[kind]);
              line.appendChild(part);
            });
            // "Show source changes" moves into the band, as a button that opens the row's details.
            var source = row.querySelector(':scope > details.mdr-mermaid-source');
            if (source) {
              var toggle = document.createElement('button');
              toggle.type = 'button';
              toggle.className = 'mdr-diagram-toggle';
              toggle.textContent = source.querySelector('summary').textContent;
              function sync() { toggle.setAttribute('aria-expanded', String(source.open)); }
              toggle.addEventListener('click', function() { source.open = !source.open; });
              source.addEventListener('toggle', sync);
              sync();
              line.appendChild(toggle);
              row.classList.add('mdr-mermaid-banded');
            }
            row.insertBefore(line, row.firstChild);
          });
        }
    """

    private const val PANEL_CSS = """
        .mdr-current, .mdr-current > [data-side] { outline: 2px solid var(--md-link); outline-offset: -2px; }
        [data-side][data-line] { cursor: text; }
        .mdr-merged .mdr-item { position: relative; }
        .mdr-item:hover > .mdr-actions { opacity: 1; }
        .mdr-editing > :not(.mdr-editor) { display: none; }
        .mdr-editor { padding: 4px 0; }
        .mdr-editor-label { margin-bottom: 2px; font-size: 0.75em; font-weight: 600; letter-spacing: 0.04em; color: var(--md-muted); text-transform: uppercase; }
        .mdr-editor textarea {
          box-sizing: border-box; width: 100%; resize: vertical; padding: 6px 8px; border-radius: 4px;
          border: 1px solid var(--md-link); background: var(--md-bg); color: var(--md-fg);
          font-family: var(--md-mono-font, monospace); font-size: 0.9em; line-height: 1.45; outline: none;
        }
        .mdr-editor-hint { margin-top: 2px; font-size: 0.8em; color: var(--md-muted); }
        .mdr-editor-refused { color: var(--md-alert-caution); }
        /* The overview strip: where the changes are in the whole document, like the editor's error stripe. */
        .mdr-overview {
          position: fixed; top: 0; right: 0; bottom: 0; width: 9px; z-index: 4;
          background: color-mix(in srgb, var(--md-fg) 5%, transparent);
        }
        .mdr-overview-tick { position: absolute; left: 1px; right: 1px; min-height: 6px; border-radius: 1px; cursor: pointer; }
        .mdr-overview-thumb {
          position: absolute; left: 0; right: 0; min-height: 12px; pointer-events: none;
          background: color-mix(in srgb, var(--md-fg) 22%, transparent); border-radius: 2px;
        }
        .mdr-overview-pill {
          position: fixed; right: 16px; bottom: 8px; z-index: 4; padding: 2px 10px; font: 12px/1.4 var(--md-font);
          color: var(--md-muted); background: var(--mdr-button-bg); border: 1px solid var(--mdr-button-border);
          border-radius: 10px; cursor: pointer;
        }
        .mdr-overview-pill:hover { background: var(--mdr-button-hover); }
        .mdr-overview-pill[hidden] { display: none; }
        .mdr-overview-tick:hover { left: 0; right: 0; }
        .mdr-overview-added { background: var(--mdr-added-marker); }
        .mdr-overview-removed { background: var(--mdr-removed-marker); }
        .mdr-overview-modified { background: var(--mdr-modified-marker); }
        .mdr-overview-moved { background: var(--mdr-moved-marker); }
        /* The block toolbar that hover shows (edit source, go to source, more actions) and the hovered block's outline. */
        .mdr-hover {
          position: absolute; bottom: calc(100% - 2px); inset-inline-end: 4px; z-index: 3; display: flex; gap: 2px;
          padding: 2px; background: var(--mdr-button-bg); border: 1px solid var(--mdr-button-border); border-radius: 6px;
          box-shadow: 0 1px 4px rgba(0, 0, 0, 0.18); font: 12px/1 var(--md-font);
        }
        .mdr-hover.mdr-hover-inside { bottom: auto; top: 2px; }
        [data-side]:not(:hover) > .mdr-hover { display: none; }
        [data-side]:hover:has(> .mdr-hover) { box-shadow: 0 0 0 1px var(--mdr-button-border); border-radius: 3px; }
        .mdr-hover button {
          display: inline-flex; align-items: center; gap: 4px; height: 20px; padding: 0 6px; border: 0;
          border-radius: 4px; background: transparent; color: var(--mdr-button-fg); font: inherit;
          white-space: nowrap; cursor: pointer;
        }
        .mdr-hover-icon { font-family: var(--md-mono-font, monospace); color: var(--md-muted); }
        .mdr-hover button:hover { background: var(--mdr-button-hover); }
        .mdr-hover button:focus-visible { outline: 2px solid var(--md-link); outline-offset: -2px; }
        .mdr-hover button[hidden] { display: none; }
        /*
         * The change summary above the diff, sticky at the top: a count per change type (a click steps through them),
         * what a striped gap means, and a ? button for the block gestures. The column header sticks under it.
         */
        .mdr-legend {
          position: sticky; top: 0; z-index: 4; display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px;
          padding: 5px var(--mdr-gap, 16px); background: var(--md-bg); border-bottom: 1px solid var(--md-border);
          color: var(--md-muted); font-family: var(--md-font); font-size: 0.85em; line-height: 1.4;
        }
        .mdr-sbs-header { top: var(--mdr-sticky-top, 0); }
        /* Anchor links and jumps to a change land below the bar, not under it. */
        html { scroll-padding-top: var(--mdr-sticky-top, 0); }
        .mdr-legend-chip {
          padding: 1px 9px; font: inherit; font-weight: 600; background: var(--md-bg); border: 1px solid currentColor;
          border-radius: 10px; cursor: pointer;
        }
        .mdr-legend-chip:hover { background: color-mix(in srgb, currentColor 12%, var(--md-bg)); }
        .mdr-legend-chip:focus-visible, .mdr-legend-help:focus-visible { outline: 2px solid var(--md-link); outline-offset: 1px; }
        /* The change color mixed toward the text, so the count stays readable on the page background. */
        .mdr-legend-added { color: color-mix(in srgb, var(--mdr-added-marker) 60%, var(--md-fg)); }
        .mdr-legend-removed { color: color-mix(in srgb, var(--mdr-removed-marker) 60%, var(--md-fg)); }
        .mdr-legend-modified { color: color-mix(in srgb, var(--mdr-modified-marker) 60%, var(--md-fg)); }
        .mdr-legend-moved { color: color-mix(in srgb, var(--mdr-moved-marker) 60%, var(--md-fg)); }
        .mdr-legend-gap { display: inline-flex; align-items: center; gap: 5px; padding: 1px 8px; border: 1px dashed var(--md-border); border-radius: 10px; }
        .mdr-legend-swatch {
          width: 12px; height: 12px; border-radius: 2px; opacity: 0.6;
          background: repeating-linear-gradient(-45deg, transparent 0 3px, var(--md-muted) 3px 4px);
        }
        .mdr-legend-tip { flex: 1 1 auto; }
        .mdr-legend-help {
          width: 22px; height: 22px; padding: 0; font: inherit; color: var(--mdr-button-fg); background: var(--mdr-button-bg);
          border: 1px solid var(--mdr-button-border); border-radius: 50%; cursor: pointer;
        }
        .mdr-legend-help:hover, .mdr-legend-dismiss:hover { background: var(--mdr-button-hover); }
        .mdr-legend-hints { flex: 1 0 100%; display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; }
        .mdr-legend-hints[hidden] { display: none; }
        .mdr-legend-dismiss {
          padding: 2px 10px; font: inherit; color: var(--mdr-button-fg); background: var(--mdr-button-bg);
          border: 1px solid var(--mdr-button-border); border-radius: 4px; cursor: pointer;
        }
        /* Printing (PDF export) keeps the diff colors and leaves out what only works in the IDE. */
        * { -webkit-print-color-adjust: exact; print-color-adjust: exact; }
        @media print { .mdr-actions, .mdr-editor, .mdr-overview, .mdr-overview-pill, .mdr-hover, .mdr-legend { display: none !important; } .mdr-current, .mdr-current > [data-side] { outline: none; } }
    """

    /**
     * Messages to Kotlin are `action|arg|arg` strings:
     * `scroll|<idx>|<offset>` topmost visible block and how many CSS pixels of it are scrolled past the top,
     * `source|<side>|<line>` Ctrl/Cmd+click on a block, `link|<href>` external link click, `edit|<revert|apply>|<idx>|<stamp>` a block button click,
     * `open|<side>|<idx>|<stamp>` a double-click that asks for a block's source (answered with `mdr.openEditor`),
     * `edit|edit-<side>|<idx>|<stamp>|<markdown>` saving the editor, `closed` the editor closed without saving,
     * `menu|<side>|<idx>|<stamp>|<x>|<y>` a right-click on a block, at the given point of the page,
     * `export|<html>` the page as drawn, without scripts and block controls, for [HtmlExport] (P3.6),
     * `goto|<idx>` a click on a change's mark in the overview strip, after the page scrolled to it.
     * `legend|hide` the legend's dismiss button was clicked.
     */
    private const val BRIDGE_JS = """
        var mdr = (function() {
          function block(idx) { return document.querySelector('[data-idx="' + idx + '"]'); }
          function box(el) { return el.getClientRects().length ? el : (el.firstElementChild || el); }
          function reveal(el) {
            for (var p = el.parentElement; p; p = p.parentElement) if (p.tagName === 'DETAILS') p.open = true;
          }
          var scrollTimer = null, restoreAt = null;
          window.addEventListener('scroll', function() {
            clearTimeout(scrollTimer);
            scrollTimer = setTimeout(function() {
              var blocks = document.querySelectorAll('[data-idx]');
              for (var i = 0; i < blocks.length; i++) {
                var r = box(blocks[i]).getBoundingClientRect();
                if (r.bottom > 0) {
                  mdrSend('scroll|' + blocks[i].getAttribute('data-idx') + '|' + Math.max(0, Math.round(-r.top)));
                  return;
                }
              }
            }, 150);
          });
          var stamp = '';
          var editSides = {}, editHint = '', editRefused = '', editLabel = '', asked = null, editor = null;
          var hintText = null, hover = null;
          function changeKind(el) {
            if (el.classList.contains('mdr-moved')) return 'moved';
            var m = /\bblk-(added|removed|modified)\b/.exec(el.className);
            return m && m[1];
          }
          // The rows of one change type, in page order; a move by its new place only, so it counts once.
          function ofKind(type) {
            return Array.prototype.filter.call(document.querySelectorAll('[data-idx]'), function(el) {
              return changeKind(el) === type && !(type === 'moved' && el.hasAttribute('data-moved-to'));
            });
          }
          // The next of [list] after the current change, or after the top of the window when none is current.
          function step(list) {
            var cur = document.querySelector('[data-idx].mdr-current');
            var next = list.filter(function(el) {
              return cur ? cur.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING
                : box(el).getBoundingClientRect().top > stickyTop() + 1;
            })[0] || list[0];
            if (next) jump(next.getAttribute('data-idx'));
          }
          // Marks a change current and scrolls to it, and tells Kotlin, so F7 goes on from there.
          function jump(idx) {
            mdr.goTo(idx);
            mdrSend('goto|' + idx);
          }
          // Where the page's sticky bars (the change summary, the side-by-side column header) end.
          function stickyTop() {
            var bottom = 0;
            document.querySelectorAll('.mdr-legend, .mdr-sbs-header').forEach(function(el) {
              bottom = Math.max(bottom, el.getBoundingClientRect().bottom);
            });
            return bottom;
          }
          function editable(cell) {
            return !!(cell && cell.closest('[data-idx]') && editSides[cell.getAttribute('data-side')]);
          }
          function askEdit(cell) {
            if (editor || !editable(cell)) return;
            asked = {cell: cell, side: cell.getAttribute('data-side'), idx: cell.closest('[data-idx]').getAttribute('data-idx')};
            mdrSend('open|' + asked.side + '|' + asked.idx + '|' + stamp);
          }
          function sendSource(cell) {
            mdrSend('source|' + cell.getAttribute('data-side') + '|' + cell.getAttribute('data-line'));
          }
          function sendMenu(cell, x, y) {
            mdrSend('menu|' + cell.getAttribute('data-side') + '|' + cell.closest('[data-idx]').getAttribute('data-idx') + '|' +
              stamp + '|' + Math.round(x) + '|' + Math.round(y));
          }
          function hoverBar() {
            if (hover) return hover;
            hover = document.createElement('div');
            hover.className = 'mdr-hover';
            [['edit', '\u270E'], ['source', '</>'], ['more', '\u22EF']].forEach(function(spec) {
              var b = document.createElement('button');
              b.type = 'button';
              b.setAttribute('data-hover', spec[0]);
              var icon = document.createElement('span');
              icon.className = 'mdr-hover-icon';
              icon.setAttribute('aria-hidden', 'true');
              icon.textContent = spec[1];
              b.appendChild(icon);
              b.appendChild(document.createTextNode(hintText[spec[0] + 'Label']));
              b.title = hintText[spec[0]];
              b.setAttribute('aria-label', b.title);
              hover.appendChild(b);
            });
            return hover;
          }
          // One toolbar, moved into the block cell under the pointer; CSS hides it once the pointer leaves.
          // The toolbar floats above the block, so it covers none of its text. Placed on each entry into a block,
          // since the page may have scrolled since the toolbar last sat there.
          document.addEventListener('mouseover', function(e) {
            if (!hintText || editor || e.target.closest('.mdr-hover')) return;
            var cell = e.target.closest('[data-side][data-line]');
            if (!cell || (e.relatedTarget && cell.contains(e.relatedTarget))) return;
            if (!cell.closest('[data-idx]') || cell.querySelector(':scope > .mdr-placeholder')) return;
            var bar = hoverBar();
            if (bar.parentElement !== cell) {
              bar.querySelector('[data-hover="edit"]').hidden = !editable(cell);
              cell.appendChild(bar);
            }
            // With no room above (the page top or a sticky bar) it sits in the block's top corner,
            // where the merged view's revert and apply buttons are: then it keeps left of them.
            var inside = cell.getBoundingClientRect().top - bar.offsetHeight < stickyTop();
            var buttons = inside && !document.querySelector('.mdr-sbs') ? cell.querySelector('.mdr-actions') : null;
            var right = buttons ? (buttons.offsetWidth + 8) + 'px' : '';
            bar.classList.toggle('mdr-hover-inside', inside);
            bar.style.right = right;
          });
          function closeEditor() {
            if (!editor) return;
            editor.cell.classList.remove('mdr-editing');
            editor.box.remove();
            editor = null;
            mdrSend('closed');
          }
          document.addEventListener('dblclick', function(e) {
            if (editor || e.ctrlKey || e.metaKey || e.target.closest('a, button, summary, .mdr-editor')) return;
            var cell = e.target.closest('[data-side][data-line]');
            if (!editable(cell)) return;
            e.preventDefault();
            var sel = window.getSelection();
            if (sel) sel.removeAllRanges();
            askEdit(cell);
          });
          document.addEventListener('click', function(e) {
            var tool = e.target.closest('.mdr-hover button[data-hover]');
            if (tool) {
              e.preventDefault();
              var at = tool.closest('[data-side][data-line]');
              var kind = tool.getAttribute('data-hover');
              if (kind === 'edit') { hover.remove(); askEdit(at); return; }
              if (kind === 'source') { sendSource(at); return; }
              var r = tool.getBoundingClientRect();
              sendMenu(at, r.left, r.bottom);
              return;
            }
            var button = e.target.closest('.mdr-actions button[data-action]');
            if (button) {
              e.preventDefault();
              if (button.disabled) return;
              var row = button.closest('[data-idx]');
              var all = row.querySelectorAll('.mdr-actions button');
              for (var i = 0; i < all.length; i++) all[i].disabled = true;
              mdrSend('edit|' + button.getAttribute('data-action') + '|' + row.getAttribute('data-idx') + '|' + stamp);
              return;
            }
            var moved = e.target.closest('a.mdr-moved-link[data-goto]');
            if (moved) {
              e.preventDefault();
              mdr.goTo(moved.getAttribute('data-goto'));
              return;
            }
            var a = e.target.closest('a[href]');
            if (a) {
              var href = a.getAttribute('href');
              if (href.charAt(0) === '#') return;
              e.preventDefault();
              mdrSend('link|' + href);
              return;
            }
            if (e.ctrlKey || e.metaKey) {
              var cell = e.target.closest('[data-side][data-line]');
              if (cell) { e.preventDefault(); sendSource(cell); }
            }
          });
          document.addEventListener('contextmenu', function(e) {
            if (e.target.closest('textarea, a[href]')) return;
            var cell = e.target.closest('[data-side][data-line]');
            if (!cell || !cell.closest('[data-idx]')) return;
            e.preventDefault();
            sendMenu(cell, e.clientX, e.clientY);
          });
          return {
            setStamp: function(pageStamp) { stamp = pageStamp; },
            overview: function(labels) {
              var strip = document.createElement('div');
              strip.className = 'mdr-overview';
              strip.setAttribute('aria-hidden', 'true');
              document.body.appendChild(strip);
              var thumb = document.createElement('div');
              thumb.className = 'mdr-overview-thumb';
              var pill = document.createElement('button');
              pill.type = 'button';
              pill.className = 'mdr-overview-pill';
              pill.hidden = true;
              document.body.appendChild(pill);
              // Each change's place in the document, in page pixels, for the thumb and the pill.
              var changes = [], next = null;
              function where() {
                var total = document.documentElement.scrollHeight, top = window.scrollY, bottom = top + window.innerHeight;
                thumb.style.top = (top / total * 100) + '%';
                thumb.style.height = (window.innerHeight / total * 100) + '%';
                var above = [], below = [];
                for (var i = 0; i < changes.length; i++) {
                  var c = changes[i];
                  if (c.bottom <= top) above.push(c); else if (c.top >= bottom) below.push(c); else { pill.hidden = true; return; }
                }
                var down = below.length > 0, ahead = down ? below : above;
                next = down ? below[0] : above[above.length - 1];
                pill.hidden = !next;
                if (!next) return;
                // Both ends of a move share a key, so a move counts once, as in the status bar.
                var keys = {};
                ahead.forEach(function(c) { keys[c.key] = true; });
                var n = Object.keys(keys).length;
                var count = n === 1 ? labels.one : labels.many.replace('{0}', n);
                pill.textContent = count + ' \u00B7 ' + (down ? labels.below : labels.above);
              }
              pill.addEventListener('click', function() { if (next) jump(next.idx); });
              var moving = false;
              window.addEventListener('scroll', function() {
                if (moving) return;
                moving = true;
                requestAnimationFrame(function() { moving = false; where(); });
              }, {passive: true});
              window.addEventListener('resize', where);
              function draw() {
                strip.textContent = '';
                strip.appendChild(thumb);
                changes = [];
                var total = document.documentElement.scrollHeight;
                var rows = document.querySelectorAll('[data-idx]');
                for (var i = 0; i < rows.length; i++) {
                  var type = changeKind(rows[i]);
                  var el = box(rows[i]);
                  if (!type || !el.getClientRects().length) continue;
                  var r = el.getBoundingClientRect();
                  var idx = rows[i].getAttribute('data-idx'), top = r.top + window.scrollY;
                  var other = rows[i].getAttribute('data-moved-to') || rows[i].getAttribute('data-moved-from');
                  changes.push({
                    top: top, bottom: top + r.height, idx: idx,
                    key: other ? 'm' + Math.min(+idx, +other) : idx,
                  });
                  var tick = document.createElement('div');
                  tick.className = 'mdr-overview-tick mdr-overview-' + type;
                  tick.style.top = (top / total * 100) + '%';
                  tick.style.height = (r.height / total * 100) + '%';
                  tick.title = labels[type] + ': ' + (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60);
                  tick.setAttribute('data-goto', idx);
                  strip.appendChild(tick);
                }
                where();
              }
              strip.addEventListener('click', function(e) {
                var tick = e.target.closest('[data-goto]');
                if (tick) jump(tick.getAttribute('data-goto'));
              });
              // Diagrams, formulas, images and folds change the page's height after the first layout.
              var pending = null;
              new ResizeObserver(function() {
                clearTimeout(pending);
                pending = setTimeout(draw, 100);
              }).observe(document.body);
              draw();
            },
            hints: function(spec) {
              hintText = spec;
              if (!spec.legend || document.querySelector('.mdr-legend')) return;
              var bar = document.createElement('div');
              bar.className = 'mdr-legend';
              bar.setAttribute('role', 'note');
              // One count per change type that occurs; a click steps through the changes of that type.
              [['added', '+'], ['removed', '\u2212'], ['modified', '~'], ['moved', '\u21C5']].forEach(function(k) {
                var list = ofKind(k[0]);
                if (!list.length) return;
                var chip = document.createElement('button');
                chip.type = 'button';
                chip.className = 'mdr-legend-chip mdr-legend-' + k[0];
                chip.textContent = k[1] + ' ' + spec[k[0]].replace('{0}', list.length);
                chip.title = spec.step;
                chip.addEventListener('click', function() { step(list); });
                bar.appendChild(chip);
              });
              if (document.querySelector('.mdr-placeholder')) {
                var gap = document.createElement('span');
                gap.className = 'mdr-legend-gap';
                var swatch = document.createElement('span');
                swatch.className = 'mdr-legend-swatch';
                gap.appendChild(swatch);
                gap.appendChild(document.createTextNode(spec.placeholder));
                bar.appendChild(gap);
              }
              var tip = document.createElement('span');
              tip.className = 'mdr-legend-tip';
              if (bar.querySelector('.mdr-legend-chip')) tip.textContent = spec.step;
              bar.appendChild(tip);
              // The block gestures and Got It sit behind the ? button, on a line of their own.
              var help = document.createElement('button');
              help.type = 'button';
              help.className = 'mdr-legend-help';
              help.textContent = '?';
              help.title = spec.help;
              help.setAttribute('aria-label', spec.help);
              help.setAttribute('aria-expanded', 'false');
              bar.appendChild(help);
              var more = document.createElement('div');
              more.className = 'mdr-legend-hints';
              more.hidden = true;
              more.appendChild(document.createTextNode(spec.hints));
              var ok = document.createElement('button');
              ok.type = 'button';
              ok.className = 'mdr-legend-dismiss';
              ok.textContent = spec.dismiss;
              ok.addEventListener('click', function() {
                sticky.disconnect();
                bar.remove();
                document.documentElement.style.removeProperty('--mdr-sticky-top');
                mdrSend('legend|hide');
              });
              more.appendChild(ok);
              bar.appendChild(more);
              var sticky = new ResizeObserver(function() {
                document.documentElement.style.setProperty('--mdr-sticky-top', bar.offsetHeight + 'px');
              });
              help.addEventListener('click', function() {
                more.hidden = !more.hidden;
                help.setAttribute('aria-expanded', String(!more.hidden));
              });
              var root = document.querySelector('.mdr-root');
              if (root) root.parentNode.insertBefore(bar, root); else document.body.insertBefore(bar, document.body.firstChild);
              // The bar sticks to the top; the side-by-side column header sticks right under it.
              sticky.observe(bar);
            },
            editing: function(sides, pageStamp, hint, refused, label) {
              editSides = sides; stamp = pageStamp; editHint = hint; editRefused = refused; editLabel = label;
            },
            openEditor: function(side, idx, text) {
              if (editor || !asked || asked.side !== side || String(asked.idx) !== String(idx) || !asked.cell.isConnected) return false;
              var cell = asked.cell;
              asked = null;
              var box = document.createElement('div');
              box.className = 'mdr-editor';
              var label = document.createElement('div');
              label.className = 'mdr-editor-label';
              label.textContent = editLabel;
              var area = document.createElement('textarea');
              area.value = text;
              area.spellcheck = false;
              area.setAttribute('aria-label', editLabel);
              area.rows = Math.max(2, text.split('\n').length + 1);
              var note = document.createElement('div');
              note.className = 'mdr-editor-hint';
              note.textContent = editHint;
              box.appendChild(label);
              box.appendChild(area);
              box.appendChild(note);
              cell.appendChild(box);
              cell.classList.add('mdr-editing');
              editor = {cell: cell, box: box, area: area, note: note};
              area.addEventListener('keydown', function(e) {
                if (e.key === 'Escape') { e.preventDefault(); closeEditor(); return; }
                if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
                  e.preventDefault();
                  if (area.readOnly) return;
                  area.readOnly = true;
                  mdrSend('edit|edit-' + side + '|' + idx + '|' + stamp + '|' + area.value);
                }
              });
              area.focus();
              return true;
            },
            editorRefused: function() {
              if (!editor) return;
              editor.area.readOnly = false;
              editor.note.textContent = editRefused;
              editor.note.classList.add('mdr-editor-refused');
            },
            goTo: function(idx) {
              var el = block(idx);
              if (!el) return;
              reveal(el);
              var cur = document.querySelectorAll('.mdr-current');
              for (var i = 0; i < cur.length; i++) cur[i].classList.remove('mdr-current');
              el.classList.add('mdr-current');
              box(el).scrollIntoView({block: 'center'});
            },
            actions: function(blocks, buttons, pageStamp) {
              stamp = pageStamp;
              // Side by side, the buttons are arrows in a gutter between the sides, like the IDE's own diff.
              var sbs = document.querySelector('.mdr-sbs');
              if (sbs && blocks.length) {
                sbs.classList.add('mdr-gutter');
                if (buttons.filter(Boolean).length > 1) sbs.classList.add('mdr-gutter-wide');
              }
              for (var i = 0; i < blocks.length; i++) {
                var el = block(blocks[i]);
                if (!el) continue;
                var box = document.createElement('div');
                box.className = 'mdr-actions';
                for (var j = 0; j < buttons.length; j++) {
                  var spec = buttons[j];
                  if (!spec) continue;
                  var b = document.createElement('button');
                  b.className = 'mdr-' + spec.action;
                  b.textContent = sbs ? spec.arrow : spec.label;
                  b.title = spec.title;
                  b.setAttribute('aria-label', b.title);
                  b.setAttribute('data-action', spec.action);
                  b.setAttribute('data-block-id', 'b' + blocks[i]);
                  box.appendChild(b);
                }
                el.appendChild(box);
              }
            },
            snapshot: function() {
              var doc = document.documentElement.cloneNode(true);
              doc.style.removeProperty('--mdr-sticky-top');
              var drop = doc.querySelectorAll('script, .mdr-actions, .mdr-editor, .mdr-overview, .mdr-overview-pill, .mdr-hover, .mdr-legend');
              for (var i = 0; i < drop.length; i++) drop[i].remove();
              ['mdr-current', 'mdr-editing', 'mdr-gutter', 'mdr-gutter-wide'].forEach(function(cls) {
                var marked = doc.querySelectorAll('.' + cls);
                for (var j = 0; j < marked.length; j++) marked[j].classList.remove(cls);
              });
              mdrSend('export|' + '<!DOCTYPE html>\n' + doc.outerHTML);
            },
            // Called again after diagrams and formulas change row heights, with only the block: the offset stays.
            restore: function(idx, offset) {
              if (offset === undefined) offset = restoreAt && restoreAt[0] === idx ? restoreAt[1] : 0;
              else restoreAt = [idx, offset];
              var el = idx > 0 || offset > 0 ? block(idx) : null;
              if (!el) return;
              reveal(el);
              // Measured from the window's top, as the scroll message is, so the sticky bars' scroll padding stays out.
              window.scrollTo(0, box(el).getBoundingClientRect().top + window.scrollY + offset);
            },
            // Keeps the change navigation outline across a re-render, without scrolling, while the block is a change.
            markCurrent: function(idx) {
              var el = idx >= 0 ? block(idx) : null;
              if (el && /\bblk-(added|removed|modified)\b/.test(el.className)) el.classList.add('mdr-current');
            }
          };
        })();
    """
}
