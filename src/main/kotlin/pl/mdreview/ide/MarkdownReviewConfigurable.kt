package pl.mdreview.ide

import com.intellij.ide.DataManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.options.ex.Settings
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.bindValue
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.toNullableProperty
import com.intellij.ui.dsl.listCellRenderer.textListCellRenderer
import pl.mdreview.api.DiffOptions
import java.awt.Component
import java.util.Hashtable
import java.util.Locale
import javax.swing.JLabel

/** Settings | Tools | Markdown Review (FR-11). */
class MarkdownReviewConfigurable : BoundConfigurable(MarkdownReviewBundle.message("settings.display.name")) {

    private val settings get() = MarkdownReviewSettings.getInstance()

    override fun createPanel(): DialogPanel = panel {
        if (SmartDiffColors.enabled()) {
            // FR-31: point to the plugin that owns the code side of the diff window.
            row(MarkdownReviewBundle.message("settings.smart.diff")) {
                link(MarkdownReviewBundle.message("settings.smart.diff.link")) { event -> openSmartDiffSettings(event.source as? Component) }
            }
        }
        row(MarkdownReviewBundle.message("settings.default.viewer")) {
            comboBox(DefaultViewer.entries, textListCellRenderer<DefaultViewer?> { it?.let { viewer -> MarkdownReviewBundle.message(viewer.messageKey) } })
                .bindItem(settings::defaultViewer.toNullableProperty())
                .comment(MarkdownReviewBundle.message("settings.default.viewer.comment"))
        }
        row(MarkdownReviewBundle.message("settings.formats")) {
            checkBox(MarkdownReviewBundle.message("settings.formats.markdown")).bindSelected(settings::renderMarkdown)
            checkBox(MarkdownReviewBundle.message("settings.formats.asciidoc")).bindSelected(settings::renderAsciiDoc)
        }.rowComment(MarkdownReviewBundle.message("settings.formats.comment"))
        row {
            val asciiDocAvailable = AsciiDocSupport.isAvailable()
            label(MarkdownReviewBundle.message(if (asciiDocAvailable) "settings.asciidoc.available" else "settings.asciidoc.missing"))
            if (!asciiDocAvailable) {
                browserLink(MarkdownReviewBundle.message("settings.asciidoc.install"), ASCIIDOC_MARKETPLACE_URL)
            }
        }.rowComment(MarkdownReviewBundle.message("settings.asciidoc.comment"))
        group(MarkdownReviewBundle.message("settings.group.diff")) {
            row {
                checkBox(MarkdownReviewBundle.message("toggle.ignore.whitespace")).bindSelected(settings::ignoreWhitespace)
            }
            row {
                checkBox(MarkdownReviewBundle.message("toggle.collapse.unchanged")).bindSelected(settings::collapseUnchanged)
            }
            row {
                checkBox(MarkdownReviewBundle.message("settings.show.block.actions")).bindSelected(settings::showBlockActions)
                    .comment(MarkdownReviewBundle.message("settings.show.block.actions.comment"))
            }
            row {
                checkBox(MarkdownReviewBundle.message("settings.show.legend")).bindSelected(settings::showLegend)
                    .comment(MarkdownReviewBundle.message("settings.show.legend.comment"))
            }
        }
        collapsibleGroup(MarkdownReviewBundle.message("settings.group.advanced")) {
            row(MarkdownReviewBundle.message("settings.pairing.threshold")) {
                slider(percent(DiffOptions.MIN_PAIRING_THRESHOLD), percent(DiffOptions.MAX_PAIRING_THRESHOLD), 5, 10)
                    .applyToComponent {
                        labelTable = Hashtable<Int, JLabel>().apply {
                            for (value in percent(DiffOptions.MIN_PAIRING_THRESHOLD)..percent(DiffOptions.MAX_PAIRING_THRESHOLD) step 10) {
                                put(value, JLabel("%.1f".format(Locale.ROOT, value / 100.0)))
                            }
                        }
                        paintLabels = true
                    }
                    .bindValue({ percent(settings.pairingThreshold) }, { settings.pairingThreshold = it / 100.0 })
                    .comment(MarkdownReviewBundle.message("settings.pairing.threshold.comment", DiffOptions.DEFAULT_PAIRING_THRESHOLD))
            }
            row {
                checkBox(MarkdownReviewBundle.message("settings.load.remote.images")).bindSelected(settings::loadRemoteImages)
                    .comment(MarkdownReviewBundle.message("settings.load.remote.images.comment"))
            }
            row {
                checkBox(MarkdownReviewBundle.message("settings.render.mermaid")).bindSelected(settings::renderMermaid)
                    .comment(MarkdownReviewBundle.message("settings.render.mermaid.comment"))
            }
            row {
                checkBox(MarkdownReviewBundle.message("settings.render.math")).bindSelected(settings::renderMath)
                    .comment(MarkdownReviewBundle.message("settings.render.math.comment"))
            }
            row(MarkdownReviewBundle.message("settings.custom.css")) {
                textFieldWithBrowseButton(
                    FileChooserDescriptorFactory.singleFile()
                        .withExtensionFilter("css")
                        .withTitle(MarkdownReviewBundle.message("settings.custom.css.choose")),
                )
                    .bindText(settings::customCssPath)
                    .align(AlignX.FILL)
                    .comment(MarkdownReviewBundle.message("settings.custom.css.comment"))
            }
        }.apply { expanded = hasAdvancedChanges() }
        group(MarkdownReviewBundle.message("settings.group.large.files")) {
            row(MarkdownReviewBundle.message("settings.large.file.lines")) {
                intTextField(1..Int.MAX_VALUE).bindIntText(settings::largeFileLines)
            }
            row(MarkdownReviewBundle.message("settings.large.file.size")) {
                intTextField(1..Int.MAX_VALUE).bindIntText(settings::largeFileKilobytes)
            }.comment(MarkdownReviewBundle.message("settings.large.file.comment"))
        }
        group(MarkdownReviewBundle.message("settings.group.support")) {
            row {
                icon(MarkdownReviewIcons.SPONSORS).gap(RightGap.SMALL)
                browserLink(MarkdownReviewBundle.message("settings.support.sponsors"), MarkdownReviewIcons.SPONSORS_URL)
                icon(MarkdownReviewIcons.KO_FI).gap(RightGap.SMALL)
                browserLink(MarkdownReviewBundle.message("settings.support.kofi"), MarkdownReviewIcons.KO_FI_URL)
            }.rowComment(MarkdownReviewBundle.message("settings.support.comment"))
            row {
                browserLink(MarkdownReviewBundle.message("settings.support.commercial"), MarkdownReviewIcons.COMMERCIAL_LICENSE_URL)
            }.rowComment(MarkdownReviewBundle.message("settings.support.commercial.comment"))
        }
    }

    /**
     * The Advanced section starts collapsed, so the page shows the everyday options first; it opens by itself when
     * one of its options was changed, so nothing set there is out of sight.
     */
    internal fun hasAdvancedChanges(): Boolean {
        val defaults = MarkdownReviewSettings.SettingsState()
        return settings.pairingThreshold != defaults.pairingThreshold ||
            settings.loadRemoteImages != defaults.loadRemoteImages ||
            settings.renderMermaid != defaults.renderMermaid ||
            settings.renderMath != defaults.renderMath ||
            settings.customCssPath != defaults.customCssPath
    }

    /** Selects SMART Diff's page in the open Settings dialog, or opens the dialog on it. */
    private fun openSmartDiffSettings(source: Component?) {
        val dialog = source?.let { Settings.KEY.getData(DataManager.getInstance().getDataContext(it)) }
        val page = dialog?.find(SMART_DIFF_SETTINGS_ID)
        if (dialog != null && page != null) {
            dialog.select(page)
        } else {
            ShowSettingsUtil.getInstance().showSettingsDialog(null, MarkdownReviewBundle.message("settings.smart.diff.link"))
        }
    }

    /** The slider works in hundredths of the threshold. */
    private fun percent(threshold: Double) = Math.round(threshold * 100).toInt()

    override fun apply() {
        super.apply()
        DefaultViewerOrder.syncWithSettings(settings)
        ApplicationManager.getApplication().messageBus.syncPublisher(MarkdownReviewSettings.TOPIC).settingsChanged()
    }

    private companion object {
        /** The AsciiDoc plugin's Marketplace page, opened from the missing-plugin line (NFR-11). */
        const val ASCIIDOC_MARKETPLACE_URL = "https://plugins.jetbrains.com/plugin/7391-asciidoc"

        /** The id of SMART Diff's main settings page, which SMART Diff keeps fixed. */
        const val SMART_DIFF_SETTINGS_ID = "io.github.agadek.smartdiff.settings"
    }
}
