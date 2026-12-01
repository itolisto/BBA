## Open questions for this round

Decide these on this page (a comment on the token, card or paragraph); the repository is updated from the decision and the page republished.

1. **Type scale in px or rem.** The scale is the prototype's dense 14 px body in `px`. ResidentialView moved to `rem` with a user text-size setting. Keep px (fixed, dense) or move to rem (user-scalable)?
2. **One density or two.** Today: forms comfortable (40 px controls), tables compact (32 px rows), both on one screen, no user switch. Add a user-level density setting?
3. **Corner radius.** The prototype's 3 and 4 px sharpness is kept (`radius-sm`, `radius-md`), dialogs 8 px. Keep the sharp character or soften?
4. **The dark palette.** Every dark value is new (the prototype had no dark mode) and has only been seen on this page. Navy-black surfaces with paper-coloured text, gold brightened for contrast: approve, or change the direction?
5. **Gold: fills or rules only.** The `accent` button variant (gold fill) exists for the one action a gold screen needs (sign-in, approve). Keep gold fills, or restrict gold to rules, selection and text?
6. **Side navigation width.** 240 px expanded, 56 px collapsed (the prototype used 240, 274, 304 and 276 across patches). Confirm 240 / 56.
7. **Dialog widths.** sm 400 / md 560 / lg 720 / xl 960 (the prototype used one 620 px modal, later 780, 1060 and 1500). Confirm, or follow the prototype's larger widths?
8. **Spanish register.** «usted» ("Revise su conexión") or impersonal ("No se pudo guardar") for instructions and errors?
9. **Charts library.** Decided by the user on 2026-12-01 (ADR-0008, amendment of 2026-12-01): no library; our own SVG components `bba-column-chart` and `bba-bar-chart`, with the chart tokens `chart-*`. Closed.
