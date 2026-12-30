package pl.mdreview.ide

import com.intellij.ide.util.PropertiesComponent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import java.util.concurrent.TimeUnit

class RatePluginPromptTest : BasePlatformTestCase() {

    private val day = TimeUnit.DAYS.toMillis(1)
    private val start = 1_000_000_000_000L
    private val properties get() = PropertiesComponent.getInstance()
    private var savedShared: String? = null

    override fun setUp() {
        super.setUp()
        savedShared = properties.getValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY)
        properties.unsetValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY)
    }

    override fun tearDown() {
        try {
            properties.setValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY, savedShared)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** A user who opened [count] rendered diffs, the first at [start]. */
    private fun settingsWith(count: Int): MarkdownReviewSettings = MarkdownReviewSettings().apply {
        renderedDiffCount = count
        firstRenderedDiffAt = start
    }

    fun `test a new user is not asked`() {
        val settings = MarkdownReviewSettings()
        RatePluginPrompt.recordRenderedDiff(settings, start)
        assertEquals(1, settings.renderedDiffCount)
        assertEquals(start, settings.firstRenderedDiffAt)
        assertFalse(RatePluginPrompt.isDue(settings, start + 30 * day))
    }

    fun `test the prompt needs enough diffs and enough days`() {
        assertFalse(RatePluginPrompt.isDue(settingsWith(RatePluginPrompt.MIN_DIFFS - 1), start + 30 * day))
        assertFalse(RatePluginPrompt.isDue(settingsWith(RatePluginPrompt.MIN_DIFFS), start + 6 * day))
        assertTrue(RatePluginPrompt.isDue(settingsWith(RatePluginPrompt.MIN_DIFFS), start + 7 * day))
    }

    fun `test the first diff time is kept`() {
        val settings = settingsWith(3)
        RatePluginPrompt.recordRenderedDiff(settings, start + 5 * day)
        assertEquals(4, settings.renderedDiffCount)
        assertEquals(start, settings.firstRenderedDiffAt)
    }

    fun `test FR-29 it waits 30 days after a rating request from either plugin`() {
        val settings = settingsWith(50)
        val now = start + 10 * day
        val today = RatePluginPrompt.epochDay(now)
        properties.setValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY, (today - 29).toString())
        assertFalse("SMART Diff asked 29 days ago", RatePluginPrompt.isDue(settings, now))
        properties.setValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY, (today - 30).toString())
        assertTrue("30 days after SMART Diff's request", RatePluginPrompt.isDue(settings, now))

        properties.setValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY, (today + 100).toString())
        assertTrue("a day after today, left by a clock set back, counts as none", RatePluginPrompt.isDue(settings, now))

        RatePluginPrompt.markShown(settings, now)
        assertEquals("records the request for SMART Diff", today.toString(), properties.getValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY))
    }

    fun `test FR-29 a request that waits for SMART Diff's uses up no ask`() {
        val settings = settingsWith(RatePluginPrompt.MIN_DIFFS)
        val now = start + 10 * day
        properties.setValue(RatePluginPrompt.SHARED_LAST_ASKED_KEY, (RatePluginPrompt.epochDay(now) - 29).toString())
        RatePluginPrompt.onRenderedDiffOpened(project, settings, now)
        assertEquals(0, settings.ratePromptShownCount)
        assertEquals(0L, settings.ratePromptNextAt)
    }

    fun `test FR-29 the balloon reads like SMART Diff's`() {
        assertEquals("Rate Markdown Review", MarkdownReviewBundle.message("rate.prompt.title"))
        assertEquals(
            "If Markdown Review helps your reviews, a rating or a review on JetBrains Marketplace helps other developers find it.",
            MarkdownReviewBundle.message("rate.prompt.message"),
        )
        assertEquals(
            listOf("Rate", "Later", "Don't ask again"),
            listOf("rate.prompt.rate", "rate.prompt.later", "rate.prompt.never").map { MarkdownReviewBundle.message(it) },
        )
    }

    fun `test a shown prompt waits before asking again and stops after the last time`() {
        val settings = settingsWith(50)
        var now = start + 10 * day
        repeat(RatePluginPrompt.MAX_TIMES_SHOWN) {
            assertTrue(RatePluginPrompt.isDue(settings, now))
            RatePluginPrompt.markShown(settings, now)
            assertFalse(RatePluginPrompt.isDue(settings, now + 29 * day))
            now += RatePluginPrompt.REMIND_AFTER_DAYS * day
        }
        assertFalse(RatePluginPrompt.isDue(settings, now + 365 * day))
    }

    fun `test rating or declining ends the prompt`() {
        val settings = settingsWith(50)
        settings.ratePromptDone = true
        assertFalse(RatePluginPrompt.isDue(settings, start + 365 * day))
    }

    fun `test opening a diff counts it and shows the prompt once when due`() {
        val settings = settingsWith(RatePluginPrompt.MIN_DIFFS - 1)
        val now = start + 8 * day
        RatePluginPrompt.onRenderedDiffOpened(project, settings, now)
        assertEquals(RatePluginPrompt.MIN_DIFFS, settings.renderedDiffCount)
        assertEquals(1, settings.ratePromptShownCount)
        RatePluginPrompt.onRenderedDiffOpened(project, settings, now)
        assertEquals(1, settings.ratePromptShownCount)
    }

    fun `test the prompt state is saved with the settings`() {
        val settings = settingsWith(20)
        RatePluginPrompt.markShown(settings, start)
        settings.ratePromptDone = true
        val copy = XmlSerializer.deserialize(XmlSerializer.serialize(settings.state), MarkdownReviewSettings.SettingsState::class.java)
        assertEquals(20, copy.renderedDiffCount)
        assertEquals(start, copy.firstRenderedDiffAt)
        assertEquals(1, copy.ratePromptShownCount)
        assertEquals(start + RatePluginPrompt.REMIND_AFTER_DAYS * day, copy.ratePromptNextAt)
        assertTrue(copy.ratePromptDone)
    }

    fun `test the reviews link points at the plugin page`() {
        assertTrue(RatePluginPrompt.REVIEWS_URL.startsWith("https://plugins.jetbrains.com/plugin/35246-markdown-review"))
    }
}
