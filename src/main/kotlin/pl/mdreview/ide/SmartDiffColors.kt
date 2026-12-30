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

    /** Whether SMART Diff is installed and enabled; tests replace it, as SMART Diff is not in the test sandbox. */
    internal var enabled: () -> Boolean = { PluginManagerCore.isPluginInstalled(PLUGIN) && !PluginManagerCore.isDisabled(PLUGIN) }

    /** The background SMART Diff gives [kind] in [scheme], or null without SMART Diff or without a value there. */
    fun background(scheme: EditorColorsScheme, kind: Kind): Color? =
        if (!enabled()) null else scheme.getAttributes(key(kind))?.backgroundColor

    internal fun key(kind: Kind): TextAttributesKey = TextAttributesKey.find("SMARTDIFF_KIND_${kind.name}")
}
