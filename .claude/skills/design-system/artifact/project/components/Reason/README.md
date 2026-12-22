# Reason

A short line saying why an action is disabled or blocked (`states.md`, "Disabled with a reason").

Inputs: `text` (a translation key, or null: renders nothing), `params`, `tone` `default` or `warning`. An `info` (`warning`: `warning`) icon, `aria-hidden`, then the text in `text-secondary` (`warning`: `text-primary` beside the icon in `warning`) at the small size; `role="status"` only when the text changes while it is shown. In a dialog's action row it takes the free space at the start (`margin-inline-end: auto`) and wraps above the buttons on a phone.

**Replaces in the prototype:** `title=` on a disabled button, the unbuilt `bba-tooltip`

Angular component `bba-reason` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
