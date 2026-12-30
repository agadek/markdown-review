package pl.mdreview.ide

import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** FR-27: the words the user reads for a kind of change are SMART Diff's. */
class ChangeWordingTest {

    private val messages = Properties().apply {
        ChangeWordingTest::class.java.getResourceAsStream("/messages/MarkdownReviewBundle.properties")!!.use(::load)
    }

    @Test
    fun `FR-27 a paired block is changed, and modified is only a file status`() {
        val modified = messages.stringPropertyNames().filter { key ->
            Regex("""\bmodified\b""", RegexOption.IGNORE_CASE).containsMatchIn(messages.getProperty(key).replace(Regex("<[^>]*>"), ""))
        }
        assertEquals(listOf("export.change.modified"), modified)
        assertEquals("{0} changed", messages.getProperty("status.count.modified"))
        assertEquals("Changed", messages.getProperty("change.modified"))
        assertEquals("Changed block", messages.getProperty("colors.modified.block"))
    }

    @Test
    fun `FR-27 an export calls a file that is gone removed`() {
        assertEquals("Removed", messages.getProperty("export.change.deleted"))
        assertTrue(messages.values.none { Regex("""\bdeleted\b""", RegexOption.IGNORE_CASE).containsMatchIn(it.toString()) })
    }
}
