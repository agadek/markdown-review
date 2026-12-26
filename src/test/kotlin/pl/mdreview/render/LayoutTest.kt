package pl.mdreview.render

import org.junit.Assume.assumeTrue
import pl.mdreview.api.ViewMode
import pl.mdreview.engine.MarkdownDiffEngine
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checks the laid-out page, not just its HTML: renders `fixtures/layout` with the real stylesheet in headless Chrome
 * and measures where the change bars end up. Skipped when no Chrome or Chromium is installed (set `CHROME` to its path
 * to pick one); GitHub's Ubuntu runners have Chrome, so CI runs it.
 */
class LayoutTest {

    private val chrome: String? = System.getenv("CHROME")?.takeIf { File(it).canExecute() }
        ?: listOf("google-chrome", "google-chrome-stable", "chromium", "chromium-browser")
            .firstNotNullOfOrNull { name ->
                System.getenv("PATH").orEmpty().split(File.pathSeparator)
                    .map { File(it, name) }.firstOrNull { it.canExecute() }?.path
            }

    private fun fixture(name: String): String {
        val url = javaClass.getResource("/fixtures/layout/$name") ?: error("Missing test resource $name")
        return File(url.toURI()).readText()
    }

    /**
     * Lays out the fixture diff in [mode] and returns what [MEASURE_JS] reports, one `key=value` per line. The page's
     * CSP has no `script-src`, so it is dropped for the measuring script.
     */
    private fun measure(mode: ViewMode, theme: Theme = Theme.LIGHT): Map<String, String> {
        assumeTrue("Chrome is not installed", chrome != null)
        val diff = MarkdownDiffEngine().diff(fixture("old.md"), fixture("new.md"))
        val page = DiffHtmlRenderer(RenderOptions(mode = mode, collapseUnchanged = false)).renderPage(diff, theme)
            .replace(Regex("<meta http-equiv=\"Content-Security-Policy\"[^>]*>"), "")
            .replace("</body></html>", "<script>$MEASURE_JS</script></body></html>")
        val dir = Files.createTempDirectory("mdr-layout").toFile()
        try {
            val file = File(dir, "page.html").apply { writeText(page) }
            val process = ProcessBuilder(
                chrome, "--headless", "--no-sandbox", "--disable-gpu", "--hide-scrollbars",
                "--user-data-dir=${File(dir, "profile").path}", "--window-size=1100,900",
                "--virtual-time-budget=2000", "--dump-dom", file.toURI().toString(),
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val dom = process.inputStream.bufferedReader().readText()
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "Chrome did not finish")
            val report = Regex("<pre id=\"mdr-layout\">(.*?)</pre>", RegexOption.DOT_MATCHES_ALL).find(dom)?.groupValues?.get(1)
                ?: error("No layout report in Chrome's output:\n${dom.takeLast(3000)}")
            return report.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a right-to-left paragraph runs right to left with its change bar on the right`() {
        for (mode in ViewMode.entries) {
            val m = measure(mode)
            assertEquals("rtl", m["rtl.direction"], "$mode: $m")
            assertEquals("right", m["rtl.bar"], "$mode: $m")
            assertEquals("ltr", m["ltr.direction"], "$mode: $m")
            assertEquals("left", m["ltr.bar"], "$mode: $m")
        }
    }

    @Test
    fun `code and table rows keep the page direction even with right-to-left text`() {
        for (mode in ViewMode.entries) {
            val m = measure(mode)
            assertEquals("ltr", m["code.direction"], "$mode: $m")
            assertEquals("ltr", m["table.direction"], "$mode: $m")
        }
    }

    @Test
    fun `task items' change bars line up with the other items of the list`() {
        for (mode in ViewMode.entries) {
            for (theme in listOf(Theme.LIGHT, Theme.DARK)) {
                val m = measure(mode, theme)
                val spread = m["list.barSpread"]?.toDouble() ?: error("$mode: no list items measured: $m")
                assertTrue(spread < 0.5, "$mode ${if (theme.dark) "dark" else "light"}: bars of plain and task items differ by ${spread}px: $m")
                assertEquals("4", m["list.items"], "$mode: $m")
            }
        }
    }

    private companion object {
        /**
         * Measures the newest side of the page. A bar's x is the block's edge plus the resolved `left` of its
         * `::before`, and its width that of the `::before` box; "left"/"right" says which edge of the block it touches.
         */
        const val MEASURE_JS = """
            (function() {
              var out = [];
              var scope = document.querySelector('.mdr-sbs') ? '[data-side="right"]' : '[data-side]';
              function blocks(sel) {
                return Array.prototype.slice.call(document.querySelectorAll(scope + ' ' + sel));
              }
              function barX(el) { return el.getBoundingClientRect().left + parseFloat(getComputedStyle(el, '::before').left); }
              function edge(el) {
                var r = el.getBoundingClientRect(), x = barX(el);
                if (Math.abs(x - r.left) < 1) return 'left';
                var cs = getComputedStyle(el, '::before');
                var parts = cs.boxSizing === 'border-box' ? ['width']
                  : ['width', 'paddingLeft', 'paddingRight', 'borderLeftWidth', 'borderRightWidth'];
                var w = parts.reduce(function(sum, p) { return sum + (parseFloat(cs[p]) || 0); }, 0);
                if (Math.abs(x + w - r.right) < 1) return 'right';
                return 'none(' + (x - r.left) + ' of ' + r.width + ')';
              }
              function byText(sel, text) { return blocks(sel).filter(function(b) { return b.textContent.indexOf(text) >= 0; })[0]; }
              var rtl = byText('.mdr-block', '\u05de\u05d3\u05e8\u05d9\u05da');
              var ltr = byText('.mdr-block', 'An English paragraph');
              if (rtl) { out.push('rtl.direction=' + getComputedStyle(rtl).direction); out.push('rtl.bar=' + edge(rtl)); }
              if (ltr) { out.push('ltr.direction=' + getComputedStyle(ltr).direction); out.push('ltr.bar=' + edge(ltr)); }
              var code = byText('.mdr-codeline', 'echo');
              if (code) out.push('code.direction=' + getComputedStyle(code).direction);
              var row = byText('tr', '\u05e9\u05dd');
              if (row) out.push('table.direction=' + getComputedStyle(row).direction);
              var items = blocks('li.mdr-block');
              var xs = items.map(barX);
              out.push('list.items=' + items.length);
              if (xs.length) out.push('list.barSpread=' + (Math.max.apply(null, xs) - Math.min.apply(null, xs)));
              var pre = document.createElement('pre');
              pre.id = 'mdr-layout';
              pre.textContent = out.join('\n');
              document.body.appendChild(pre);
            })();
        """
    }
}
