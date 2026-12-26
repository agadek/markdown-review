package pl.mdreview.ide

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.asciidoctor.Asciidoctor
import pl.mdreview.api.DocumentFormat
import pl.mdreview.api.RenderRequest
import pl.mdreview.api.ViewMode
import pl.mdreview.engine.asciidoc.AsciiDocBlockSource
import pl.mdreview.engine.asciidoc.AsciidoctorProvider
import pl.mdreview.render.CoreMarkdownDiffRenderer
import java.awt.Color
import java.awt.Font

class HtmlPageTest : BasePlatformTestCase() {

    private fun page(left: String, right: String): String =
        HtmlPage.build(CoreMarkdownDiffRenderer().render(RenderRequest(left, right, ViewMode.SIDE_BY_SIDE)), "void 0", 0)

    private val diagram = "```mermaid\nflowchart LR\n    A --> B\n```\n"

    fun `test page with a diagram inlines the bundled mermaid under the page nonce`() {
        val html = page(diagram, diagram.replace("B", "C"))
        val nonce = Regex("script-src 'nonce-([0-9a-f]+)'").find(html)!!.groupValues[1]
        val scripts = Regex("<script nonce=\"([0-9a-f]+)\">").findAll(html).map { it.groupValues[1] }.toList()
        assertEquals(3, scripts.size)
        assertTrue(scripts.all { it == nonce })
        assertTrue(html.contains("globalThis[\"mermaid\"]"))
        assertTrue(html.contains("mdrDrawDiagrams("))
        // The CSP itself is unchanged: no remote or eval sources for the library.
        assertTrue(html.contains("default-src 'none'; img-src file: data:; style-src 'unsafe-inline'; script-src 'nonce-$nonce'\""))
        // Nothing in the inlined library closes its <script> early.
        assertEquals(3, Regex("</script>").findAll(html).count())
        assertTrue(html.endsWith("</body></html>"))
    }

    fun `test a page with a diagram compares the drawings and counts the changes`() {
        val html = page(diagram, diagram.replace("B", "C"))
        assertTrue(html.contains("function mdrCompareDiagrams(labels)"))
        assertTrue(Regex("""mdrDrawDiagrams\('\w+', 0, \{added: """).containsMatchIn(html))
        assertTrue(html.contains("{added: " + HtmlPage.jsString("{0} added") + ", "))
        assertTrue(html.contains("title: \"In the drawing:\""))
        // "Show source changes" moves into the summary band as a button.
        assertTrue(html.contains("mdr-diagram-toggle"))
    }

    fun `test a re-rendered page restores the scroll offset inside the block and the current change`() {
        val diff = CoreMarkdownDiffRenderer().render(RenderRequest("# Title\n", "# Other title\n", ViewMode.SIDE_BY_SIDE))
        val html = HtmlPage.build(diff, "void 0", 5, restoreOffset = 120, currentIdx = 3)
        assertTrue(html.contains("mdr.restore(5, 120);"))
        assertTrue(html.contains("mdr.markCurrent(3);"))
        // A first page starts at the top with nothing marked.
        assertTrue(Regex("""mdr\.restore\(0, 0\);\s*mdr\.markCurrent\(-1\);""").containsMatchIn(page("a\n", "b\n")))
    }

    fun `test every page draws the overview strip of its changes`() {
        val html = page("# Title\n", "# Other title\n")
        assertTrue(html.contains("mdr.overview({added: ${HtmlPage.jsString("Added")}, removed: ${HtmlPage.jsString("Removed")}"))
        // The pill shown while no change is on screen.
        assertTrue(html.contains("one: ${HtmlPage.jsString("1 change")}, many: ${HtmlPage.jsString("{0} changes")}, " +
            "below: ${HtmlPage.jsString("below \u2193")}, above: ${HtmlPage.jsString("above \u2191")}});"))
        assertTrue(html.contains(".mdr-overview-thumb"))
    }

    fun `test the hover toolbar has one-word labels and a fallback inside the block`() {
        val html = page("# Title\n", "# Other title\n")
        assertTrue(html.contains("editLabel: \"Edit\", sourceLabel: \"Source\", moreLabel: \"More\""))
        assertTrue(html.contains(".mdr-hover.mdr-hover-inside"))
    }

    fun `test page without diagrams does not load mermaid`() {
        val html = page("# Title\n", "# Other title\n")
        assertFalse(html.contains("mdrDrawDiagrams("))
        assertEquals(1, Regex("<script nonce=").findAll(html).count())
    }

    private val formula = "Area: \$A = \\pi r^2\$\n\n\$\$\nE = mc^2\n\$\$\n"

    fun `test page with a formula inlines the bundled KaTeX under the page nonce (P2_8)`() {
        val html = page(formula, formula.replace("mc^2", "mc^3"))
        val nonce = Regex("script-src 'nonce-([0-9a-f]+)'").find(html)!!.groupValues[1]
        val scripts = Regex("<script nonce=\"([0-9a-f]+)\">").findAll(html).map { it.groupValues[1] }.toList()
        assertTrue(scripts.size > 1)
        assertTrue(scripts.all { it == nonce })
        assertTrue(html.contains("katex.render("))
        assertTrue(html.contains("mdrDrawMath("))
        // Offline: nothing in the page's policy reaches the network for the library or its fonts.
        val csp = Regex("Content-Security-Policy\" content=\"([^\"]+)\"").find(html)!!.groupValues[1]
        assertFalse(csp, csp.contains("http"))
        assertFalse(csp, csp.contains("unsafe-eval"))
        assertEquals(scripts.size, Regex("</script>").findAll(html).count())
        assertTrue(html.endsWith("</body></html>"))
    }

    fun `test page without formulas does not load KaTeX (P2_8)`() {
        for (text in listOf("# Title\n", "Plans cost \$5 a month, or \$10 with support.\n", "Code: `\$x\$`\n")) {
            val html = page(text, text.replace("Title", "Other title"))
            assertFalse(text, html.contains("mdrDrawMath("))
            assertFalse(text, html.contains("katex.render("))
        }
    }

    fun `test with math rendering off formulas stay source and KaTeX is not loaded (P2_8)`() {
        val diff = CoreMarkdownDiffRenderer().render(RenderRequest(formula, formula.replace("mc^2", "mc^3"), ViewMode.SIDE_BY_SIDE))
        val html = HtmlPage.build(diff, "void 0", 0, renderMath = false)
        assertTrue(html.contains("<div class=\"mdr-math mdr-math-display\">E = mc^3</div>"))
        assertFalse(html.contains("katex.render("))
        assertFalse(html.contains("font-src"))
    }

    fun `test page with diagrams and formulas loads both libraries (P2_8)`() {
        val html = page(diagram + "\n" + formula, diagram.replace("B", "C") + "\n" + formula)
        assertTrue(html.contains("mdrDrawDiagrams("))
        assertTrue(html.contains("mdrDrawMath("))
    }

    private val adocDiagram = """
        = Diagrams

        [mermaid]
        ----
        flowchart LR
            A --> B
        ----
    """.trimIndent()

    private val adocFormula = """
        = Formulas
        :stem: latexmath

        Area: latexmath:[A = \pi r^2].

        [latexmath]
        ++++
        E = mc^2
        ++++
    """.trimIndent()

    private fun adocPage(left: String, right: String, renderMath: Boolean = true): String {
        val provider = object : AsciidoctorProvider {
            override fun asciidoctor(): Asciidoctor = adocInstance
        }
        val diff = CoreMarkdownDiffRenderer(AsciiDocBlockSource(provider)).render(
            RenderRequest(left, right, ViewMode.SIDE_BY_SIDE, format = DocumentFormat.ASCIIDOC),
        )
        return HtmlPage.build(diff, "void 0", 0, renderMath = renderMath)
    }

    fun `test page with an AsciiDoc diagram inlines the bundled mermaid (P4_7)`() {
        val html = adocPage(adocDiagram, adocDiagram.replace("B", "C"))
        assertTrue(html.contains("mdrDrawDiagrams("))
        assertTrue(html.contains("mdr-mermaid-source"))
        assertFalse(html.contains("mdrDrawMath("))
    }

    fun `test page with an AsciiDoc formula inlines the bundled KaTeX (P4_7)`() {
        val html = adocPage(adocFormula, adocFormula.replace("mc^2", "mc^3"))
        assertTrue(html.contains("mdrDrawMath("))
        assertTrue(html.contains("katex.render("))
        assertTrue(html.contains("mdr-math-source"))
        // AsciiMath is converted to LaTeX for KaTeX; the element keeps the source for a failed draw.
        val ascii = adocPage(
            "$adocFormula\n\nAn AsciiMath formula: asciimath:[a+b].\n",
            "$adocFormula\n\nAn AsciiMath formula: asciimath:[a+b].\n",
        )
        assertTrue(ascii.contains(".mdr-math:not(.mdr-math-failed)"))
        assertTrue(ascii.contains("data-tex=\"a + b\""))
        assertTrue(ascii.contains("data-source=\"a+b\""))
        assertTrue(ascii.contains("mdrDrawMath("))
    }

    fun `test a page whose only formula is AsciiMath still inlines KaTeX`() {
        val text = "= T\n\nOnly asciimath:[a+b].\n"
        val html = adocPage(text, text)
        assertTrue(html.contains("mdrDrawMath("))
        assertTrue(html.contains("katex.render("))
        assertTrue(html.contains("data-tex=\"a + b\""))
        assertTrue(html.contains("data-source=\"a+b\""))
    }

    fun `test with math rendering off AsciiDoc formulas stay source and KaTeX is not loaded (P4_7)`() {
        val html = adocPage(adocFormula, adocFormula.replace("mc^2", "mc^3"), renderMath = false)
        assertTrue(html.contains("<div class=\"mdr-math mdr-math-display\">E = mc^3</div>"))
        assertFalse(html.contains("katex.render("))
        assertFalse(html.contains("font-src"))
    }

    fun `test a plain AsciiDoc page loads neither library (P4_7)`() {
        val text = "= Title\n\nA plain paragraph.\n"
        val html = adocPage(text, text.replace("plain", "other"))
        assertFalse(html.contains("mdrDrawDiagrams("))
        assertFalse(html.contains("mdrDrawMath("))
    }

    fun `test dark word marks are saturated and keep their hue`() {
        val inserted = java.awt.Color(0x294436)
        val word = HtmlPage.vivid(inserted)
        val hsb = java.awt.Color.RGBtoHSB(word.red, word.green, word.blue, null)
        val old = java.awt.Color.RGBtoHSB(inserted.red, inserted.green, inserted.blue, null)
        assertEquals(old[0], hsb[0], 0.01f)
        assertTrue(hsb[1] >= 0.59f && hsb[2] >= 0.41f)
        // A color that is already vivid enough stays as it is.
        val bright = java.awt.Color(0x2EA043)
        assertEquals(bright.rgb and 0xF0F0F0, HtmlPage.vivid(bright).rgb and 0xF0F0F0)
    }

    fun `test colors set in the color scheme replace the derived ones`() {
        val scheme = EditorColorsManager.getInstance().globalScheme
        val custom = mapOf(
            MarkdownReviewColors.ADDED_BLOCK to ("--md-added-bg" to "#123456"),
            MarkdownReviewColors.REMOVED_BLOCK to ("--md-removed-bg" to "#234567"),
            MarkdownReviewColors.MODIFIED_BLOCK to ("--md-modified-bg" to "#345678"),
            MarkdownReviewColors.ADDED_WORDS to ("--md-added-word-bg" to "#456789"),
            MarkdownReviewColors.REMOVED_WORDS to ("--md-removed-word-bg" to "#56789a"),
        )
        try {
            for ((key, value) in custom) {
                scheme.setAttributes(key, TextAttributes(null, Color.decode(value.second), null, null, Font.PLAIN))
            }
            val css = HtmlPage.themeCss()
            for ((name, color) in custom.values) assertTrue(css, css.contains("$name: $color;"))
        } finally {
            for (key in custom.keys) scheme.setAttributes(key, TextAttributes())
        }
        val css = HtmlPage.themeCss()
        for ((name, color) in custom.values) assertFalse(css, css.contains("$name: $color;"))
    }

    fun `test color settings page demo uses every color`() {
        val page = MarkdownReviewColorSettingsPage()
        val tags = page.additionalHighlightingTagToDescriptorMap
        assertEquals(page.attributeDescriptors.map { it.key }.toSet(), tags.values.toSet())
        for (tag in tags.keys) assertTrue(tag, page.demoText.contains("<$tag>"))
    }

    fun `test custom stylesheet comes after every other style and the page names its theme (P3_6)`() {
        val diff = CoreMarkdownDiffRenderer().render(RenderRequest("# A\n", "# B\n", ViewMode.SIDE_BY_SIDE))
        val html = HtmlPage.build(diff, "void 0", 0, userCss = UserStylesheet.inline("h1 { color: red; } /* </style> */"))
        val user = html.indexOf("<style id=\"mdr-user-css\">h1 { color: red; } /* <\\/style> */</style>")
        assertTrue(user > 0)
        assertTrue(user > html.lastIndexOf("<style>", user))
        assertEquals(-1, html.indexOf("<style>", user))
        assertTrue(html.contains("<html class=\"mdr-theme-light\">") || html.contains("<html class=\"mdr-theme-dark\">"))
        assertFalse(HtmlPage.build(diff, "void 0", 0).contains("mdr-user-css"))
        assertFalse(HtmlPage.build(diff, "void 0", 0, userCss = "  ").contains("mdr-user-css"))
    }

    fun `test every page gets the block toolbar labels and the legend only when asked`() {
        val diff = CoreMarkdownDiffRenderer().render(RenderRequest("# Title\n", "# Other title\n", ViewMode.SIDE_BY_SIDE))
        fun quoted(text: String) = HtmlPage.jsString(text).removeSurrounding("\"")
        val plain = HtmlPage.build(diff, "void 0", 0)
        assertTrue(plain.contains("mdr.hints({legend: false, edit: ${HtmlPage.jsString("Edit source (double-click)")}"))
        val legend = HtmlPage.build(diff, "void 0", 0, legend = true)
        assertTrue(legend.contains("mdr.hints({legend: true"))
        assertTrue(legend.contains(HtmlPage.jsString("Not on this side")))
        // Counts per change type, a click steps through them; the gestures sit behind the ? button.
        assertTrue(legend.contains("added: ${HtmlPage.jsString("{0} added")}, removed: ${HtmlPage.jsString("{0} removed")}"))
        assertTrue(legend.contains("help: ${HtmlPage.jsString("Mouse gestures")}"))
        // The double-click hint only where a double-click edits.
        assertFalse(legend.contains(quoted("Double-click a block to edit it")))
        val editable = HtmlPage.build(diff, "void 0", 0, actions = BlockActions(revert = false, apply = false, stamp = "s", editRight = true), legend = true)
        assertTrue(editable.contains(quoted("Double-click a block to edit it")))
    }

    companion object {
        private val adocInstance: Asciidoctor by lazy { Asciidoctor.Factory.create() }
    }
}
