package pl.mdreview.ide

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.extensions.PluginId
import java.awt.Color

/**
 * SMART Diff's colors of a change's kind (FR-28), read by key name so Markdown Review does not depend on that plugin.
 * SMART Diff keeps these names fixed (its spec 41, R28).
 */
internal object SmartDiffColors {
    enum class Kind { ADDED, REMOVED, CHANGED, MOVED }

    private val PLUGIN = PluginId.getId("io.github.agadek.smartdiff")

    /** The id of SMART Diff's main settings page, which SMART Diff keeps fixed (FR-31). */
    const val SETTINGS_ID = "io.github.agadek.smartdiff.settings"

    /** Whether SMART Diff is installed and enabled; tests replace it, as SMART Diff is not in the test sandbox. */
    internal var enabled: () -> Boolean = { PluginManagerCore.isPluginInstalled(PLUGIN) && !PluginManagerCore.isDisabled(PLUGIN) }

    /**
     * SMART Diff's background for [kind] in [scheme], or null when the scheme has no value of SMART Diff's own: the
     * keys fall back to IntelliJ's Diff colors, and a color that only comes from that fallback counts as missing.
     * Call only while [enabled] is true.
     */
    fun background(scheme: EditorColorsScheme, kind: Kind): Color? {
        val key = key(kind)
        val color = MarkdownReviewColors.background(scheme, key) ?: return null
        val fallback = key.fallbackAttributeKey ?: return color
        return if (color == MarkdownReviewColors.background(scheme, fallback)) null else color
    }

    internal fun key(kind: Kind): TextAttributesKey = TextAttributesKey.find("SMARTDIFF_KIND_${kind.name}")
}
