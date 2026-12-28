package pl.mdreview.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer
import java.util.concurrent.TimeUnit

class RatePluginPromptTest : BasePlatformTestCase() {

    private val day = TimeUnit.DAYS.toMillis(1)
    private val start = 1_000_000_000_000L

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
