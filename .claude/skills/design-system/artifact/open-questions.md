## Open questions for this round

Decide these on this page (a comment on the token, card or paragraph); the repository is updated from the decision and the page republished.

1. **Type scale in px or rem.** The scale is Arial 15 px body in `px` (ADR-0020). ResidentialView moved to `rem` with a user text-size setting. Keep px (fixed, dense) or move to rem (user-scalable)?
2. **One density or two.** Today: forms comfortable (40 px controls), tables compact (32 px rows), both on one screen, no user switch. Add a user-level density setting?
3. **Corner radius.** Closed by ADR-0020 (2026-12-07): V136's roles, control 10, button 11, card 18, dialog 20, hero 30.
4. **The dark palette.** Every dark value is new (the prototype had no dark mode) and has only been seen on this page. Navy-black surfaces, the action blue brightened for contrast, the hero unchanged: approve, or change the direction?
5. **Gold.** Closed by ADR-0020: gold is gone; the action blue takes its roles and the `accent` button is an alias of `filled`.
6. **Side navigation width.** Closed by ADR-0020: 276 px expanded (V136's measured rail), 56 px collapsed.
7. **Dialog widths.** Closed by stage 3 of ADR-0020: sm 440 / md 640 / lg 760 / xl 1060; long documents stay routed pages.
8. **Spanish register.** «usted» ("Revise su conexión") or impersonal ("No se pudo guardar") for instructions and errors?
9. **Charts library.** Decided by the user on 2026-12-01 (ADR-0008, amendment of 2026-12-01): no library; our own SVG components `bba-column-chart` and `bba-bar-chart`, with the chart tokens `chart-*`. Closed.
