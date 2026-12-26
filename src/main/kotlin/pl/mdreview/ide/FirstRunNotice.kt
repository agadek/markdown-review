package pl.mdreview.ide

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project

/**
 * A one-time balloon on the first rendered diff: says what the window is, how to move between changes and how to go
 * back to the text diff, with buttons for the two choices people ask about most. Shown once per installation.
 */
object FirstRunNotice {

    fun showOnce(project: Project?, settings: MarkdownReviewSettings = MarkdownReviewSettings.getInstance()) {
        if (settings.firstRunNoticeShown || project?.isDisposed == true) return
        settings.firstRunNoticeShown = true
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(
                MarkdownReviewBundle.message("first.run.title"),
                message(),
                NotificationType.INFORMATION,
            )
            .addAction(NotificationAction.createSimpleExpiring(MarkdownReviewBundle.message("first.run.text.diff")) {
                settings.defaultViewer = DefaultViewer.TEXT
                DefaultViewerOrder.syncWithSettings(settings)
            })
            .addAction(NotificationAction.createSimple(MarkdownReviewBundle.message("first.run.settings")) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, MarkdownReviewConfigurable::class.java)
            })
            .addAction(NotificationAction.createSimpleExpiring(MarkdownReviewBundle.message("first.run.got.it")) {})
            .notify(project)
    }

    /** The balloon text, with the user's own shortcuts for the next and previous change. */
    internal fun message(): String {
        fun shortcut(actionId: String, fallback: String) =
            KeymapUtil.getFirstKeyboardShortcutText(actionId).ifEmpty { fallback }
        return MarkdownReviewBundle.message(
            "first.run.message",
            shortcut(IdeActions.ACTION_NEXT_DIFF, "F7"),
            shortcut(IdeActions.ACTION_PREVIOUS_DIFF, "Shift+F7"),
        )
    }

    private const val NOTIFICATION_GROUP = "Markdown Review"
}
