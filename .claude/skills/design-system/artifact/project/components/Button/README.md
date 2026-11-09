# Button

One `filled` primary per view or dialog; `accent` only where gold means "the one thing to do here" (sign-in, approve).

Loading shows a spinner and disables. Icon buttons require `ariaLabel`. Labels are verbs in sentence case ("Guardar cambios", never "OK"). Navigation is a link (`routerLink`), not a click handler. Raw `mat-*-button` only inside `shared` and for menu triggers

**Variants:** `filled` (primary, navy), `accent` (gold), `outlined`, `text`, `icon`; `tone: warn` for destructive; sizes md and sm; `[loading]`; `fullWidth`; `[dialogClose]`; `routerLink` for navigation

**Wraps:** `MatButton`

**Replaces in the prototype:** ~14 button families (`.sec .oro .rojo .mini`, `.coa22-btn`, `.p38-btn`, ...)

Angular component `bba-button` is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.
