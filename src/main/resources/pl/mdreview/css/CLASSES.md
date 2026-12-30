# Preview CSS classes (`diff.css`)

Contract between the HTML generator and the `diff.css` stylesheet for rendered Markdown and AsciiDoc diffs. All classes use the `mdr-` prefix, except the Asciidoctor inline classes listed under [AsciiDoc](#asciidoc). Full structure example: `demo.html` (open it in a browser; the button toggles the theme).

## Theme

| Class | Where | Meaning |
|---|---|---|
| `mdr-theme-light` / `mdr-theme-dark` | `<html>` or `.mdr-root` | IntelliJ Light / Darcula theme. The generator sets it from `JBColor.isBright()`. Without a class, `prefers-color-scheme` applies. |

Colors and fonts are CSS variables (`--mdr-bg`, `--mdr-fg`, `--mdr-added-bg`, `--mdr-removed-inline`, `--mdr-font`, `--mdr-mono`, `--mdr-font-size` etc., listed at the top of `diff.css`). The generator can override them with an inline style on `.mdr-root`, e.g. with the editor font.

## View containers

| Class | Element | Meaning |
|---|---|---|
| `mdr-root` | `div` | Document root, always present. |
| `mdr-sbs` | together with `mdr-root` | Side-by-side view (requirement 1). Removed block: red background, the block itself not struck through. |
| `mdr-merged` | together with `mdr-root` | Merged view (requirement 2). Removed block: red background, muted text and a "removed" tag after a prose block (`--mdr-removed-tag`); removed words are struck through. |
| `mdr-sbs-header` | `div` with two children | Sticky header with file names/revisions (left, right). |
| `mdr-row` | `div` in `.mdr-sbs` | Grid row: exactly two `.mdr-side` + optional `.mdr-actions`. Matching blocks share a row, so they stay aligned. Attribute `data-block-id`. |
| `mdr-side mdr-left` / `mdr-side mdr-right` | `div` in `.mdr-row` | Left (old) and right (new) cell of the row. Holding prose, it has `dir="auto"`, so right-to-left text runs right to left; the stylesheet uses logical properties (`padding-inline-start`, `inset-inline-start`), so bullets, quote bars and change bars move to the right with it. |
| `mdr-placeholder` | `div` in `.mdr-side` | Empty space on the side that lacks the block (added/removed). Hatched and outlined in the colour of the change on the other side (added, removed or moved). |
| `mdr-placeholder-label` | `span` in `.mdr-placeholder` | Says where the missing block went ("Added on the right →", "← Removed on the left"). Only the first placeholder of a run of plain added or removed rows has one; a moved block's gap has none, since the move note says it. |
| `mdr-empty` | `div` | "No differences" / empty document message. |
| `mdr-notice` | `div` | Boxed notice (e.g. JCEF unavailable, file too large). |

## Blocks

`mdr-block` marks one diff block: heading, paragraph, list item (`li`), table row (`tr`), code block, quote, front matter. Always with exactly one status class and a `data-block-id` attribute (the same id on both sides of the side-by-side view and on the buttons).

| Status class | Render |
|---|---|
| `mdr-equal` | no markers |
| `mdr-added` | green background + green bar on the left with a `+` glyph |
| `mdr-removed` | red background + red bar with a `−` glyph; in `.mdr-merged` muted, with a "removed" tag |
| `mdr-modified` | blue bar with a `~` glyph; details as inline changes |
| `mdr-moved` | purple bar with a `⇅` glyph and a light gradient; optional `data-moved-from` / `data-moved-to` with a block id |

Additional block classes:

| Class | Meaning |
|---|---|
| `mdr-meta-changed` | Change with no text difference (heading level, table alignment, code info string, checkbox state). Description text in the `data-change-note` attribute, shown under the block. |
| `mdr-current` | Currently selected change during navigation (F7 / Shift+F7): outline, buttons always visible. Can go on `.mdr-block` or `.mdr-row`. |
| `mdr-frontmatter` | YAML front matter block (on `.mdr-block`, with `<pre><code>` inside). Shows a "front matter" label. |
| `mdr-task` | Task list item (`li` with `<input type="checkbox" disabled>`). With `mdr-meta-changed` the checkbox is outlined. |
| `mdr-alert-title` | Title line of a GitHub alert (`p`, its own block), e.g. "Note", starting with an empty `span.mdr-alert-icon` that draws the type icon. The title has no word diff: a changed type carries `mdr-meta-changed`, drawn as a pill after the title. |
| `mdr-footnote` | Footnote definition (`div`, its own block) with `id="mdr-fn-<side>-<label>"`; children `.mdr-fn-label` and `.mdr-fn-body`. |
| `mdr-html` | Raw HTML block (`div`), sanitized; word marks on its visible text. A change only in the markup carries `mdr-meta-changed` ("HTML changed"). A single-block `<details>` inside renders `open` when the block changed. |
| `mdr-comment` | HTML comment block (`div`, `title="HTML comment"`), child `.mdr-comment-text` drawn as `<!-- text -->`. An unchanged comment's row has the `hidden` attribute. |
| `mdr-details-title` | Summary of a `<details>` spanning several blocks (`div`, its own block), with an empty `.mdr-details-marker` span drawing ▸ / ▾. |

## HTML `<details>`

A `<details>` element spanning several Markdown blocks is rendered as `<details class="mdr-details">`, `open` when anything inside changed, around its rows: the `<summary class="mdr-details-summary">` holds the `.mdr-details-title` row, the content rows follow. Unchanged rows inside fold separately (`details.mdr-fold`).

## GitHub alerts and footnotes

| Class | Where | Meaning |
|---|---|---|
| `mdr-alert` + `mdr-alert-<type>` | outermost `blockquote` around every block of an alert | Alert of type `note`, `tip`, `important`, `warning` or `caution`: a tinted, rounded box without a left bar, so the left edge only shows change bars. Tint, border and title use `--mdr-alert-<type>` (from `--md-alert-<type>`). |
| `mdr-alert-first` / `mdr-alert-last` | with `mdr-alert` | First / last row of that alert on that side (its title row, and the row before a block outside it or the next alert). They close the box. |
| `mdr-fnref` | `sup` around an `a href="#mdr-fn-<side>-<label>"` | Footnote reference; links to the definition on the same side. |
| `del` without `mdr-del` | inline | Strikethrough written in the Markdown (`~~text~~`): line-through, no background. |

## Inline changes

| Element / class | Meaning |
|---|---|
| `<ins class="mdr-ins">` | Added fragment (stronger green), underlined. |
| `<del class="mdr-del">` | Removed fragment (stronger red), struck through in both views. In the side-by-side view `del` is on the left and `ins` on the right; in the merged view they sit next to each other: `del` first, then `ins`. |
| `mdr-ws` | Whitespace-only change visible in the render (e.g. hard line break). |
| `mdr-ws-break` | Together with `mdr-ws`: empty `span` before `<br>`, draws a ↵ symbol. |
| `mdr-code-nowrap` | Inline `code` of at most 30 characters: never wraps, so a short command moves to the next line whole. |
| `mdr-nowrap` | `span` in longer inline `code` around a word with a hyphen (`-f`, `--force`), so the code only breaks at spaces and at the `<wbr>` after a slash. |
| `mdr-link-changed` | On `<a>`: same text, different URL. Old address in `title`. |
| `mdr-img-changed` | On `<img>`: changed `src`/`alt`/`title`. |
| `mdr-img-missing` | On an `<img>` whose file was not found (reserves space). |

## Tables and code

| Class | Where | Meaning |
|---|---|---|
| `mdr-block` + status | `tr` | Table row as a block; background on the cells, bar and glyph on the first cell. |
| `mdr-cell-added` / `mdr-cell-removed` | `td`, `th` | A single added/removed cell. |
| `mdr-col-added` / `mdr-col-removed` | `td`, `th`, `col` | Cells of an added/removed column. |
| `mdr-line` + `mdr-added` / `mdr-removed` / `mdr-modified` | `span` in `pre code` | One line of a code block or front matter. Each line is its own `span` (no `\n` between them, `display: block`). |

## Mermaid diagrams

| Class | Where | Meaning |
|---|---|---|
| `mdr-mermaid` | `div.mdr-block` with a `pre.mdr-mermaid-code` | A ` ```mermaid ` fence kept as one block. The source sits in `pre.mdr-mermaid-code`; without the page script it shows as code. |
| `mdr-mermaid-svg` | `div` in `.mdr-mermaid`, added by the page script | The drawn diagram (Mermaid's `svg`). |
| `mdr-mermaid-drawn` / `mdr-mermaid-failed` | on `.mdr-mermaid`, added by the page script | Drawn: the source is hidden. Failed: the source stays visible under a `.mdr-mermaid-error` with Mermaid's message. |
| `mdr-mermaid-row` | `.mdr-row` (side by side) or `.mdr-item` (merged) of a changed diagram | Starts with `details.mdr-mermaid-source`. In the merged view the drawings sit in `.mdr-mermaid-pair`: `.mdr-mermaid-old` (the old one, dimmed), then the new one. |
| `mdr-mermaid-source` | `details` with a `summary` ("Show source changes") | Its `.mdr-mermaid-lines` hold the source line diff as nested rows or items without `data-idx`. While open, the drawings are hidden. The page script opens it when a drawing fails. |
| `mdr-drawing-caption` | `div` before each drawing of a changed diagram or block formula | "Before" over the old drawing, "After" over the new one, in both views. |
| `mdr-diagram-summary` | `div`, first in a `.mdr-mermaid-row`, added by the page script | "In the drawing:" and one `span.mdr-diagram-summary-added`, `-removed` or `-changed` per kind of change, each with its count. |
| `mdr-shape-added`, `mdr-shape-removed`, `mdr-shape-changed` | SVG elements inside `.mdr-mermaid-svg`, added by the page script | A node, edge, actor or message only in the new drawing (added), only in the old one (removed), or a node whose text changed (changed, on both). Drawn as a coloured outline; removed ones are dashed. |

## Moved blocks

| Class | Where | Meaning |
|---|---|---|
| `mdr-moved` | `.mdr-row` / `.mdr-item` of either end of a move, next to `blk-removed` or `blk-added` | The block moved without changes (FR-15). The element also has `data-moved-to` (old place) or `data-moved-from` (new place) with the other end's `data-idx`. In the merged view the old place is dimmed, not struck through. In the plugin, when the IDE sets `--md-moved-bg` (FR-28), the element sets `--mdr-added-bg` and `--mdr-removed-bg` to it, so both ends are filled with the moved color. |
| `mdr-moved-note` | `div` at the end of the side (side by side) or item (merged) | Holds `a.mdr-moved-link` with `data-goto="<idx>"` and a label such as "Moved down"; the page script scrolls to that block on click. |

## Math

| Class | Where | Meaning |
|---|---|---|
| `mdr-math` + `mdr-math-inline` | `span` in text | An inline formula (`$...$`). It holds the TeX source; the page script draws it in place with KaTeX. Marked as a whole by `ins.mdr-ins` / `del.mdr-del` when it changed. |
| `mdr-math` + `mdr-math-display` | `div` in `div.mdr-block.mdr-math-block` | A block formula (`$$...$$`), drawn in display mode. A `$$...$$` inside a paragraph is a `span` with the same classes. |
| `mdr-math-drawn` / `mdr-math-failed` | on `.mdr-math`, added by the page script | Drawn: KaTeX's output replaced the source. Failed: the source stays, underlined, with KaTeX's message as its tooltip and, for a block formula, in a `.mdr-math-error` below it. Without the script the source shows as monospace text. |
| `mdr-math-row` | `.mdr-row` (side by side) or `.mdr-item` (merged) of a changed block formula | Starts with `details.mdr-math-source`. In the merged view the formulas sit in `.mdr-math-pair`: `.mdr-math-old` (the old one, dimmed), then the new one. |
| `mdr-math-source` | `details` with a `summary` ("Show source changes") | Its `.mdr-math-lines` hold the source line diff as nested rows or items without `data-idx`. While open, the formulas are hidden. The page script opens it when a formula fails to draw. |

## AsciiDoc

AsciiDoc reuses the rows, sides, blocks, status classes and change notes above. Only the structures below are new
(ADR 0006, P4.4). A delimited AsciiDoc block is a frame repeated on each side of every row, nested outermost first,
with the block itself innermost:

```html
<div class="mdr-row blk-modified" data-idx="7" data-block-id="b7">
  <div class="mdr-side mdr-left" data-side="left" data-line="12">
    <div class="mdr-container mdr-container-example mdr-container-first">
      <div class="mdr-container mdr-container-quote mdr-container-first mdr-container-last">
        <div class="mdr-block mdr-modified">…</div>
      </div>
    </div>
  </div>
  <div class="mdr-side mdr-right" data-side="right" data-line="12">
    <div class="mdr-container mdr-container-example mdr-container-first">
      <div class="mdr-block mdr-modified">…</div>
    </div>
  </div>
</div>
```

In the merged view the same wrappers sit inside `.mdr-item` instead of `.mdr-side`. The renderer builds them from
`BlockContext.containers`, one `.mdr-container` per depth.

- `mdr-container-first` goes on the first row of a container on that side, `mdr-container-last` on its last row. A
  container that starts and ends on the same row carries both; nested containers carry their own pair. Without the
  pair a bar or box still composes vertically, but a box has no top and bottom border and an admonition has no icon.
- A side with no block keeps its `.mdr-placeholder` and gets no container wrappers: a container that exists on one
  side never frames the other side's placeholder.
- The container's `.Title` is a normal `BLOCK_TITLE` block row (`div.mdr-block.mdr-block-title`), placed inside the
  container as its first row, so a changed title keeps its status and word diff.
- Containers never wrap `.mdr-actions`, `.mdr-moved-note` or a placeholder.

### Containers

| Class | Where | Meaning |
|---|---|---|
| `mdr-container` | `div` in `.mdr-side` (side by side) or `.mdr-item` (merged) | One depth of a delimited AsciiDoc block around one row's block. Outermost first; the block is the innermost child. |
| `mdr-container-example` | with `mdr-container` | `====` example block: a box filled with `--mdr-code-bg`. |
| `mdr-container-sidebar` | with `mdr-container` | `****` sidebar: a box with a thicker left rail. |
| `mdr-container-quote` | with `mdr-container` | `____` quote block: muted text behind a left bar. |
| `mdr-container-verse` | with `mdr-container` | `____` verse block: the quote bar, italic. |
| `mdr-container-open` | with `mdr-container` | `--` open block: a dashed rail, because AsciiDoc gives it no visible frame. |
| `mdr-container-admonition` | with `mdr-container`, `mdr-alert` and `mdr-alert-<type>` | `[NOTE] ====`, `[WARNING] ====` and the other admonition blocks: a tinted box without a left bar, with the type icon on the first row. Types are `note`, `tip`, `important`, `warning`, `caution`. |
| `mdr-container-first` / `mdr-container-last` | with `mdr-container` | First / last row of that container on that side. Closes example and sidebar boxes and draws the admonition icon. |

### AsciiDoc blocks

These are normal `mdr-block` elements with the usual status class and `data-block-id`, plus one of:

| Class | Element | Meaning |
|---|---|---|
| `mdr-block-title` | `div.mdr-block` | An AsciiDoc block title (`.Title`). Also the title row that opens a container. |
| `mdr-dlist` | `dl` with a `dt` (`DESCRIPTION_TERM`) or `dd` (`LIST_ITEM`) child | Description list entry. Two fixed grid columns align every term above its description across rows. |
| `mdr-callout` | `ol` (together with `mdr-li`, and `start` from `BlockContext.number`) | Callout list. Its `li` items are blocks; the marker draws `<1>`, `<2>` from the list item counter, and `start` keeps the number when each row has its own `ol`. |
| `mdr-include` | `div.mdr-block` | `include::target[]` row; the target is a link resolved against the side's base URI. Monospace and muted, like a front matter line. |
| `mdr-attribute` | `div.mdr-block` | Attribute entry (header or body), `:name: value`; monospace, muted and whitespace-preserving. |
| `mdr-image` | `figure.mdr-block` | Block image (`image::`), through the Markdown image path; a block title renders as `figcaption`. |
| `mdr-alert-body` | `div` inside an `ALERT` block | Body of an admonition paragraph (`NOTE: ...`); the type title is the `.mdr-alert-title` above it. |
| `mdr-page-break` | `hr` inside `div.mdr-block` | Page break (`<<<`); a dashed rule. A thematic break stays a plain `hr`. |

### Asciidoctor inline markup

| Element / class | Meaning |
|---|---|
| `span.menuseq`, `b.menuref` | A `menu:` path and its final item. Bold, and kept on one line. |
| `mark` | Highlighted text; background from `--md-modified-bg` (a tint of `--mdr-modified-marker` in the standalone demo). |
| `sup.mdr-fnref` | Footnote reference, as in Markdown: links to `#mdr-fn-<side>-<label>`. |
| `div.mdr-footnote` with `.mdr-fn-label` / `.mdr-fn-body` | Footnote definition, as in Markdown. Prefer these classes over Asciidoctor's `div.footnote` markup. |
| `sup.footnote` | Asciidoctor's converted footnote reference, if it survives sanitizing; styled like `mdr-fnref`. |

## Per-block actions

```html
<div class="mdr-actions">
  <button class="mdr-revert" data-block-id="b7" title="Revert block">⟲ Revert</button>
</div>
```

- In the merged view `.mdr-actions` is the last child of `.mdr-block`; in the side-by-side view it is the last child of `.mdr-row`.
- Absolutely positioned in the top right corner; visible on hover, on `:focus-within` and for `.mdr-current`.
- In the side-by-side view the IDE adds `mdr-gutter` to `.mdr-sbs` (and `mdr-gutter-wide` when both buttons show): the
  gap between the sides widens and `.mdr-actions` sits in it, always visible, with arrow labels (`»` for `mdr-revert`,
  `«` for `mdr-apply`).
- `mdr-revert` reverts the block on the right side, `mdr-apply` (side-by-side view only) copies the right version to the left side (P2.5). The IDE's page script adds them, only for sides that can be edited; other buttons in `.mdr-actions` would look the same. The block source editor (`.mdr-editor`, FR-13) is styled by the IDE page, not by this stylesheet. Click handling (JBCefJSQuery) belongs to the generator; the CSS does not assume it.
- In the merged view the IDE puts `.mdr-actions` as the last child of `.mdr-item` and styles it there.
- `button:disabled` is greyed out (e.g. a read-only file).
