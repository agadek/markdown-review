# Changelog

All notable changes to Markdown Review. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and the version numbers follow [Semantic Versioning](https://semver.org/). The released sections below become the
change notes on JetBrains Marketplace, so write each entry for the plugin's users.

## [Unreleased]

## [1.7.0] - 2027-01-01

### Added

- **Rate the plugin:** after 15 rendered diffs, spread over at least a week, a balloon asks whether you would rate
  Markdown Review on JetBrains Marketplace. **Rate** opens the reviews page, **Later** (or closing the balloon) asks
  again in 30 days, and **Don't ask again** turns it off. It asks at most three times, and never within 30 days after
  SMART Diff asked for its own rating, so someone who uses both is asked at most once a month.

### Changed

- **Same words as SMART Diff:** a block whose words changed is now called *changed* instead of *modified*, in the
  change counts, the overview strip, the first-run balloon, the settings and Settings | Editor | Color Scheme |
  Markdown Review. An export calls a file that is gone *Removed* instead of *Deleted*.
- **Same colors as SMART Diff:** with SMART Diff installed, added, removed, changed and moved blocks use SMART Diff's
  colors from Settings | Editor | Color Scheme | SMART Diff, unless you set your own on the Markdown Review page, which
  now also has a Moved block color.
- **Same naming as the diff window:** the viewers are now called *Rendered side-by-side viewer* and *Rendered merged
  viewer*, the first-run balloon's links are in sentence case, and the rendered viewer's settings button says
  *Markdown Review Settings*.
- **Settings point to SMART Diff:** with SMART Diff installed and turned on, Settings | Tools | Markdown Review starts with a link to
  SMART Diff's page, which handles the code outline and review marks.
- **Show Rendered Diff only when it helps:** the Git log, file history and Commit window hide it while Show Diff
  already opens Markdown rendered in all three, with the file list. It is back with the Text default viewer, or after
  you switch one of those windows to another viewer.

### Fixed

- **Default viewer = Text no longer changes how other files open:** choosing Text in Settings | Tools | Markdown
  Review made IntelliJ's own text viewer the default for every file, so another plugin's viewer (such as SMART Diff's
  side-by-side viewer) stopped opening for code diffs, even after switching back to a rendered viewer. Now only
  Markdown and AsciiDoc diffs change. IntelliJ saves the viewer order for each kind of diff window, so if it already
  happened to you, pick the other plugin's viewer once in a code diff in each kind of window where it happened
  (Commit, Git log, file history and so on).

## [1.6.0] - 2026-12-26

### Added

- **Block toolbar on hover:** pointing at a block outlines it and shows labelled buttons for Edit (on a side that can
  be edited), Source and More, so these actions no longer depend on knowing the double-click, Ctrl/Cmd+click and
  right-click gestures. The toolbar floats just above the block, so it never covers the block's own text.
- **Change summary:** a bar that stays at the top of the rendered diff counts what changed ("+2 added", "−1 removed",
  "~6 modified"); click a count to step through the changes of that kind. It also says what a striped gap means, and
  its ? button shows the block gestures with Got It, which hides the bar; Settings | Tools | Markdown Review brings it
  back.
- **First-run tip:** the first rendered diff shows a one-time balloon that names the
  shortcuts for the next and previous change, and offers to open the text diff by default or the settings.
- **See where the changes are:** an overview strip on the right edge of the rendered view marks every change in its
  color, like the editor's error stripe, with a thumb for the part on screen. Click a mark to jump to that change; its
  tooltip names the change type. While no change is on screen, a small pill such as "1 change · below ↓" says where
  they are, and clicking it jumps to the next one.
- **Narrow windows show the merged view:** below about 800 pixels, the side-by-side viewer switches to the merged
  view on its own and says so in a line above the page. **Show Side by Side** in that line keeps the window in two
  columns; widening the window brings them back too.
- **Previous Change and Next Change on the toolbar,** with their shortcuts (F7 / Shift+F7 by default) in the tooltip.
- **Change summary in the status bar:** next to "Change 3 of 7" it counts what changed, for example "2 added · 1
  removed · 3 modified · 1 moved". A moved block counts once, not as a removal plus an addition.
- **Add Review Comment from the rendered view:** in a GitHub pull request diff, a block's right-click menu starts
  with **Add Review Comment...**. It opens the text diff at the block's last line and says where to click to write
  the comment, instead of making you find the line in the raw markup yourself.

### Changed

- **Removed paragraphs stay readable in the merged view:** a whole removed block is no longer struck through. Its
  text is muted and ends with a small "removed" tag; removed words inside a changed block are still struck through.
- **Commands stay on one line:** inline code of up to 30 characters, such as `kubectl apply -f k8s/`, no longer splits
  after a hyphen in a narrow pane; it moves to the next line as a whole. Longer inline code breaks only at spaces and
  after slashes.
- **Gap labels read in every theme:** the "Added on the right →" and "← Removed on the left" labels in striped gaps
  are now a solid pill, outlined and lettered in the change's color, instead of thin grey text over the stripes.
- **Alerts no longer look like changes:** GitHub alerts (`> [!NOTE]`) and AsciiDoc admonitions are drawn as one tinted,
  rounded box instead of with a colored left bar, so a Note's blue bar can't be mistaken for the bar of a modified
  block.
- **Changes no longer rely on color alone:** removed words are struck through and added words underlined in both
  views, and each changed block's bar carries a glyph: `+` added, `−` removed, `~` modified, `⇅` moved. The change type
  stays readable with red-green color blindness and in grayscale exports.
- **Shorter settings page:** the options most people change come first; Mermaid, math, remote images, the pairing
  threshold and the custom stylesheet moved to a collapsed **Advanced** section, which opens by itself when one of
  them was changed. The AsciiDoc status line now sits next to the format checkboxes.
- **Labelled gaps in the side-by-side view:** the empty space opposite an added, removed or moved block is now striped
  and outlined in that change's colour, and the first gap of a run says where the block went ("Added on the right →",
  "← Removed on the left"), so a gap no longer looks like a rendering glitch.
- **Clearer notices in place of the rendered view:** a file over the size limit now shows each side's actual size, a
  **Render Anyway** button for that window and a link to the limit in Settings. A runtime without JCEF and the AsciiDoc
  renderer starting up get the same centered notice, the latter with a spinner. While a page re-renders after an edit,
  the status shows "Updating...".
- **Changed alert types read cleanly:** when a `> [!NOTE]` becomes `> [!WARNING]`, both titles keep their own color
  instead of alert-colored text on a red or green word mark, which was hard to read. The change shows as one small
  "Note → Warning" pill after the new title instead of a second line under it. Alert titles also get GitHub's type
  icons.
- **Changed diagrams show what changed:** in a changed Mermaid diagram, nodes, edges, actors and messages that were
  added, removed or relabelled are outlined in green, red (dashed) or blue, a band across both drawings counts them
  with "Show source changes" at its right end, and the two drawings are captioned "Before" and "After".

### Fixed

- **Changes at the end of long code lines are visible:** each code line used to scroll on its own, so a change past
  the edge of the column did not show, and the two sides scrolled separately. Long code lines now wrap, with the
  continuation indented.
- **A failed render no longer leaves "Rendering..." forever:** the viewer says what failed and offers **Retry** and
  **Open Text Viewer**.
- **The view no longer jumps when it re-renders:** after an edit, a settings change or a theme switch, the rendered
  view comes back at the same line instead of the top of the block, inside long tables and code blocks too, and the
  change F7 last selected stays outlined.

### Fixed

- **Right-to-left text:** Hebrew, Arabic and other right-to-left paragraphs, headings and list items now run right to
  left, with their bullets, quote bars and change bars on the right. Code, diagrams, formulas and table rows keep the
  page direction.
- **Task items:** the change bar of a task-list item (`- [ ]`) lines up with the bars of the other items in the list
  instead of sitting about 3px to the right.

## [1.5.0] - 2026-12-11

### Added

- **Settings on the diff toolbar:** a gear button in the rendered diff window opens Settings | Tools | Markdown Review
  directly, so the viewer options no longer require the IDE settings dialog to be opened by hand.

### Changed

- **Merge arrows in the side-by-side view:** the per-block revert and apply buttons are now the `>>` and `<<` arrows
  in a gutter between the two sides, always visible, like in IntelliJ's text diff. Comparing local changes with an
  older revision shows `>>` to take a block from that revision. The merged view keeps its labeled buttons.

## [1.4.2] - 2026-11-26

### Fixed

- **Marketplace verification with AsciiDoc:** the plugin no longer fails JetBrains Marketplace verification for an
  IDE build where the AsciiDoc plugin is not available. AsciiDoc diffs work as before.

## [1.4.1] - 2026-11-10

### Added

- **Show rendered diffs for Markdown / AsciiDoc:** a new pair of checkboxes in Settings | Tools | Markdown Review
  turns the rendered diff off for one format, so its diffs open in IntelliJ's text viewer and Show Rendered Diff,
  Export Rendered Diff and Compare Rendered Files skip it. Both formats stay on by default.
- **Show Whole File:** a toggle on the rendered diff toolbar shows every unchanged block, so a commit diff can be
  expanded from the changed area to the full file comparison without opening the settings page.

### Fixed

- **AsciiDoc footnote source navigation:** Ctrl/Cmd+click on a footnote now opens the paragraph that contains its
  `footnote:[...]` macro, instead of jumping to the end of the file.

## [1.4.0] - 2026-11-08

### Added

- **AsciiDoc support:** `.adoc` and `.asciidoc` changes open in the same rendered side-by-side and merged viewers as
  Markdown, with block alignment, word diffs, per-block revert and apply, block source editing, moved blocks,
  navigation, HTML/PDF export and the block menu. AsciiDoc diffs need the free AsciiDoc plugin installed and enabled;
  Markdown Review does not bundle AsciidoctorJ, and Markdown diffs are unaffected.
- AsciiDoc blocks: sections, lists, tables, listing and source blocks, admonitions, containers, attribute entries with
  substitution, comments, `include::` directives (shown as rows, not resolved), conditionals, links and
  cross-references, images, block titles, footnotes, thematic and page breaks, `[mermaid]` diagrams and
  `latexmath` / AsciiMath formulas. AsciiMath is converted to LaTeX for the bundled KaTeX, and the original formula is shown if it
  cannot be converted. Asciidoctor extensions other than Mermaid and mixed Markdown/AsciiDoc pairs are not supported;
  such a pair keeps the text diff.

### Changed

- The rendered viewers are now **Rendered (side by side)** and **Rendered (merged)**, and **Compare Markdown Files...**
  is now **Compare Rendered Files...**, accepting Markdown or AsciiDoc files.

## [1.3.0] - 2026-10-28

### Added

- **Show Rendered Diff** in the context menu of the Git log's changed files, of file history and of the Commit window
  opens a Markdown change rendered, whichever viewer diffs open with by default.
- **Export** the rendered diff as a standalone HTML file (no scripts, images inlined) or a PDF, from the Export
  button on the viewer's toolbar or a block's right-click menu.
- **Custom stylesheet:** a CSS file of your own on top of the rendered view, set in Settings | Tools | Markdown Review.
- **Wiki links:** `[[page]]`, `[[page|label]]` and `[[page#section]]` are rendered as links, and a changed target is
  marked like any changed link.
- **Export Rendered Diff | HTML... / PDF...** in the same context menus as Show Rendered Diff saves every selected
  Markdown change, rendered, as one HTML file or PDF, with a table of contents and a section per file.
- Settings | Tools | Markdown Review links to the commercial license terms, next to the sponsorship links.

## [1.2.1] - 2026-10-28

### Fixed

- Compatibility with IntelliJ IDEA 2026.3: block history and crash reports no longer use API that 2026.3 deprecates or
  marks as internal.

## [1.2.0] - 2026-10-28

### Added

- **Math:** `$...$` and `$$...$$` formulas are drawn offline with KaTeX; a changed formula is highlighted as a whole,
  and a changed block formula can show its source diff. Turn it off with the new *Render math* setting.
- **Moved blocks** are labeled at both ends with a link to the other end, and reverting either end moves the block back
  in one Undo step.
- **Block source editing:** double-click a block to edit its raw Markdown in place; saving is one Undo step.
- **Block menu:** right-click a block to go to its source, open the text diff at its line or show the history of just
  that block.
- Plugin errors reported from the IDE open a prefilled crash report on GitHub.

## [1.1.1] - 2026-10-23

### Fixed

- Links in the rendered diff whose scheme is written in upper or mixed case, such as `HTTPS://`, now open in the
  browser.

## [1.1.0] - 2026-10-20

### Added

- Colors of added, removed and modified blocks and of changed words can be set per color scheme in Settings | Editor |
  Color Scheme | Markdown Review.

### Changed

- Expanded plugin description: why a rendered diff helps, navigation between changes and the supported IDE versions.

### Fixed

- The rendered viewers have their own icons in the viewer switcher, which IntelliJ 2026.2 turned from a drop-down into
  a row of icon buttons; before, they showed the text viewer's icon.

## [1.0.0] - 2026-10-19

First release on JetBrains Marketplace.

### Added

- Rendered side-by-side and merged diff viewers for Markdown files in IntelliJ's own diff window: Commit window, file
  history, branch comparison, pull requests and *Compare Markdown Files...*.
- Settings page (Settings | Tools | Markdown Review) with the default viewer for Markdown diffs, whitespace and
  collapse options, large-file limits, remote images, Mermaid and the pairing threshold.
- Pairing threshold: how similar a removed and an added block must be to show as one modified block with a word diff.
- Per-block revert and apply buttons on changed blocks of an editable side, each one Undo step.
- Mermaid diagrams drawn offline in the editor's theme, with a "Show source changes" toggle on a changed diagram.
- GitHub Flavored Markdown: tables, task lists, strikethrough, autolinks, footnotes and alerts.
- HTML blocks and inline HTML (sanitized), `<details>` sections, HTML comments, hard line breaks, thematic breaks and
  emoji shortcodes.
- A changed link target, heading level or alert type is marked as a change.
- Relative images resolve against the file; remote images load only when enabled.
- Very large files show a notice with an Open Text Viewer button instead of rendering.
- Plugin icon for light and dark themes.
