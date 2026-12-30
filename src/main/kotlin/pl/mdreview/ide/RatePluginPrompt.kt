package pl.mdreview.ide

import com.intellij.ide.BrowserUtil
import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * A balloon that asks a regular user to rate the plugin on JetBrains Marketplace. It counts rendered diffs and appears
 * only after [MIN_DIFFS] of them, spread over at least [MIN_DAYS_SINCE_FIRST_DIFF] days, so a new user never sees it.
 * Rate and Don't ask again end it for good; Later, or closing the balloon, asks again after [REMIND_AFTER_DAYS] days, at
 * most [MAX_TIMES_SHOWN] times in all. It shares one "last asked" day with SMART Diff, so the two plugins together ask at
 * most once in [SHARED_GAP_DAYS] days (FR-29).
 */
object RatePluginPrompt {

    const val REVIEWS_URL = "https://plugins.jetbrains.com/plugin/35246-markdown-review/reviews"
    const val MIN_DIFFS = 15
    const val MIN_DAYS_SINCE_FIRST_DIFF = 7L
    const val REMIND_AFTER_DAYS = 30L
    const val MAX_TIMES_SHOWN = 3

    /** Days after a rating request from Markdown Review or SMART Diff before either asks again (FR-29). */
    const val SHARED_GAP_DAYS = 30L

    /**
     * The application property, read and written by Markdown Review and SMART Diff alike, that holds the local epoch day
     * of the last rating request from either (FR-29). Neither plugin depends on the other: each finds it by this name.
     */
    const val SHARED_LAST_ASKED_KEY = "agadek.plugins.lastRatingRequestDay"

    /** Counts a rendered diff that was just opened and shows the balloon when it is due. */
    fun onRenderedDiffOpened(
        project: Project?,
        settings: MarkdownReviewSettings = MarkdownReviewSettings.getInstance(),
        now: Long = System.currentTimeMillis(),
    ) {
        recordRenderedDiff(settings, now)
        if (project?.isDisposed == true || !isDue(settings, now)) return
        markShown(settings, now)
        show(project, settings)
    }

    internal fun recordRenderedDiff(settings: MarkdownReviewSettings, now: Long) {
        if (settings.renderedDiffCount < Int.MAX_VALUE) settings.renderedDiffCount++
        if (settings.firstRenderedDiffAt <= 0) settings.firstRenderedDiffAt = now
    }

    internal fun isDue(settings: MarkdownReviewSettings, now: Long): Boolean =
        !settings.ratePromptDone &&
            settings.ratePromptShownCount < MAX_TIMES_SHOWN &&
            settings.renderedDiffCount >= MIN_DIFFS &&
            settings.firstRenderedDiffAt > 0 &&
            now - settings.firstRenderedDiffAt >= TimeUnit.DAYS.toMillis(MIN_DAYS_SINCE_FIRST_DIFF) &&
            now >= settings.ratePromptNextAt &&
            sharedGapPassed(now)

    /**
     * Whether [SHARED_GAP_DAYS] have passed since the last rating request from either plugin, or there was none. A day after
     * today, left by a clock that was set back, counts as none.
     */
    private fun sharedGapPassed(now: Long): Boolean {
        val last = PropertiesComponent.getInstance().getValue(SHARED_LAST_ASKED_KEY)?.toLongOrNull() ?: return true
        val today = epochDay(now)
        return last > today || today - last >= SHARED_GAP_DAYS
    }

    /** The local calendar day of [millis], as SMART Diff stores it. */
    internal fun epochDay(millis: Long): Long =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    /** Showing schedules the next reminder at once, so a balloon closed without a choice counts as Later. */
    internal fun markShown(settings: MarkdownReviewSettings, now: Long) {
        settings.ratePromptShownCount++
        settings.ratePromptNextAt = now + TimeUnit.DAYS.toMillis(REMIND_AFTER_DAYS)
        PropertiesComponent.getInstance().setValue(SHARED_LAST_ASKED_KEY, epochDay(now).toString())
    }

    private fun show(project: Project?, settings: MarkdownReviewSettings) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(ExportRenderedDiffAction.NOTIFICATION_GROUP)
            .createNotification(
                MarkdownReviewBundle.message("rate.prompt.title"),
                MarkdownReviewBundle.message("rate.prompt.message"),
                NotificationType.INFORMATION,
            )
            .addAction(NotificationAction.createSimpleExpiring(MarkdownReviewBundle.message("rate.prompt.rate")) {
                settings.ratePromptDone = true
                BrowserUtil.browse(REVIEWS_URL)
            })
            .addAction(NotificationAction.createSimpleExpiring(MarkdownReviewBundle.message("rate.prompt.later")) {})
            .addAction(NotificationAction.createSimpleExpiring(MarkdownReviewBundle.message("rate.prompt.never")) {
                settings.ratePromptDone = true
            })
            .notify(project)
    }
}
