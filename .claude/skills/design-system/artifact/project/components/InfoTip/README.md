# InfoTip

An ⓘ icon button (`icon: info`, `--icon-md`, 24 px target, `text-secondary`) that opens a click / focus popover.

Inputs: `text` (a translation key, required), `params`, `topic` (an already translated name of what it explains: the button's accessible name is "Más información: {topic}", else "Más información"). Opens on click, Enter or Space; closes on Escape (focus returns to the button), a click outside or when focus leaves the button and the panel; touch works as a click. The panel is a CDK overlay on `tooltip-bg` / `tooltip-text` (a verified pair), caption size, at most 20 rem, `role="status"` so a reader announces it when it opens, `aria-expanded` and `aria-controls` on the button. Text only (no links or lists); a longer explanation is a section on the page.

**Wraps:** CDK Overlay

**Replaces in the prototype:** `title=`, `matTooltip`, the unbuilt `bba-tooltip`, 28 ad hoc info icons

Angular component `bba-info-tip` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
