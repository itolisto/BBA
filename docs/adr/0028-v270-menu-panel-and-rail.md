# ADR-0028: The menu of the prototype V270: a side panel, the rail's restyle and 16 groups

- **Status:** Accepted 2026-12-14 (the user, in chat: "Accept", with Claude's choices as written; the round-1 points are the user's of 2026-12-13, option 6 of 2026-12-14)
- **Date:** 2026-12-14
- **Amended by:** amendment 1 below (2026-12-19, Accepted by V338:Q16: V338's second-level panel, the company row, the 17th group); amendment 2 below (2026-12-21, the UX audit: menu moves, one name per entry, search keywords, the landing and the count badge)
- **Deciders:** Mauricio Flores
- **Amends:** ADR-0024 (the look and the shell of V231): its menu (1g: the accordion and V231's 15 groups), the rail's group titles (1b: Open Sans 800 at a fixed 15 px) and the rail's brand card. Everything else in ADR-0024 stands, 1d (only the boards go full screen) included, re-decided by the user for V270 (R-49).

## Context

On 2026-12-13 V270 (`docs/prototype4/ASTRA_V270.html`) replaced V231 as the frozen reference (`docs/reviews/2026-12-13-prototype-v270.md`, §4a Q-A). Its shell differs from V231's in four ways (review §2.4; measured in Chromium, review §2.6):

- **The rail lists only the groups.** A click on a group's header opens its entries in a **side panel**, `#bbaSubmenu` (`astra-v63-menu-script`, V270 L21684; `bba-menu-columnas`, V270 L30104): fixed beside the rail, 324 px wide, full height, its own header with the group's name and "‹ Menú principal". On V270's start page the content shifts right to make room (`margin-left: 324px` from 1050 px wide); below the room for it, the panel goes full width (`bba-compacto`).
- **Full-screen work mode.** Every screen but the start page hides the rail and the panel and asks the browser for full screen.
- **The rail's restyle.** Group titles in system-ui at weight 650 (`clamp(13px, .95vw, 15px)`), headers 40 px with radius 4, the open header on `#165476` with a 3 px inset edge in `#EAB479`, a brand card 288×83 with radius 9 and no shadow.
- **16 groups.** "Presupuestos" is new, with two headings ("Preparación", "Después de la aprobación"); "Nómina y Operación" becomes "Nóminas" with six entries; Cuentas por cobrar gains "Descuentos por planilla" and Tesorería "Lotes de nómina". V270 gates the payroll and pricing entries by profile name.

V270's panel behaviour (V270 L21799-21850): a click on a header opens its panel and moves focus to the first entry; a second click, Escape, ArrowLeft, "‹ Menú principal", a pointer or focus outside, or choosing an entry closes it. Escape and the back button return focus to the header. ArrowUp and ArrowDown move between entries and wrap. Headers carry `aria-expanded` and `aria-controls`; the panel is a `section` labelled by its title. The rail's search stays at the rail's top; its results open in the panel, under one heading per group. **V270 has no dark theme and never shows the panel over a work screen with the rail beside it** (it hides the rail there), so neither case can be measured: this ADR decides them.

The user's answers of round 1 (2026-12-13, `docs/decisions/register.md`, "V270"; review §4b): **R-51 V270's side panel; R-49 ADR-0024 1d stands** (the rail stays on every work screen, only the boards go full screen, no full-screen request); **R-50 V270's restyle, measured values from the render; V270's 16 groups**, the entries filtered by permission codes (BR-APR-005), never by profile names.

Today's rail: `bba-sidenav` (`web/projects/ui/src/lib/sidenav.ts`, an accordion inside a `MatSidenav`, `side` from md, `over` below it), the groups in `web/projects/web/src/app/shell/rail.ts`, the e2e helper `web/e2e/support/menu.ts` that 80 specs open screens through.

## Options considered

The user chose among these in round 1 (the costs as put then):

1. **R-51, the menu.** V270's side panel (cost: the shell's navigation component is rebuilt, and every spec that opens a screen goes through a new helper) or ADR-0024's accordion (cost: a departure from the reference in its most visible place).
2. **R-49, full screen.** Keep 1d; hide the rail on work screens without the browser's full screen; V270 as is (cost of the last two: every module needs its own way back, and a browser full-screen request on a click surprises the user and breaks print and dialogs in some browsers).
3. **R-50, the rail.** V270's restyle or ADR-0024's Open Sans 800 titles.

Left to this ADR, since V270 never shows them:

4. **The panel over a work screen.** (a) **Over the content**, beside the rail, closing when an entry is chosen. (b) **Pushing the content** right by 324 px, as V270's start page does. Cost of (b): every group click reflows the screen under it, wide tables and forms included, and the panel is transient.
5. **Below md.** (a) **The panel replaces the group list inside the rail's overlay** (a drill-in with "‹ Menú principal" back). (b) A second overlay over the first. Cost of (b): two stacked overlays, two Escape levels, two focus returns.
6. **The rail's title face.** (a) V270's system-ui 650. (b) **Arial 700**, the body face. Cost of (a): the same screen renders differently on Windows, macOS and Linux, the cost ADR-0024 1b named when it rejected the system stack. Cost of (b): not V270's face (its weight 650 and its metrics differ).

## Decision

**The user's (round 1, 2026-12-13):** V270's side panel (R-51); ADR-0024 1d stands (R-49): no work mode, no browser full screen, the rail stays on every page but the boards; V270's rail restyle with the measured values (R-50); V270's 16 groups, filtered by permission codes.

**Claude's, proposed here for the user's review** (each marked as ours where V270 shows nothing or differs):

**The panel**

- **Opening and closing are V270's:** a click (or Enter, Space) on a group's header opens its panel and moves focus to its first entry; the header shows the open state; a second click on it, Escape, ArrowLeft inside the panel, "‹ Menú principal", a click or focus outside rail and panel, or choosing an entry closes it. Escape and "‹ Menú principal" return focus to the header (to the search box after a search). ArrowUp and ArrowDown move between the panel's entries and wrap.
- **Accessibility, a disclosure (ours where V270 is silent):** the header is a `button` with `aria-expanded` and `aria-controls` naming the panel; the panel is a `nav` region labelled by its title (a group's name); no focus trap (the panel is not modal), so Tab leaves it into the page. The active entry keeps `aria-current="page"`; "Próximamente" entries stay as today (not focusable, `aria-disabled`).
- **Over the content (option 4a), on every page.** The panel sits beside the rail, over the page, with V270's shadow; nothing shifts. **Departure from V270 on the splash**, where V270 shifts the start page: one behaviour everywhere, and the splash is decorative.
- **Its width** is V270's `min(324px, 100vw − rail)`.
- **Below md (option 5a)** the rail is already an overlay (`MatSidenav` `over`): there a group's header replaces the group list with that group's entries, under "‹ Menú principal". Choosing an entry closes the overlay, as today.
- **The search** stays at the rail's top, accent-insensitive as today; while it has text, the panel shows the matches under one heading per group (V270's "Resultados de búsqueda"), and no header is open; Escape clears it (today's behaviour).
- **The rail marks the group of the page you are on (ours).** With the accordion gone, a closed panel would leave no trace of where the user is; the header of the group holding the active entry carries a mark distinct from the open state (a text weight and a dot, values set in T-UI's stage with the contrast check). V270 has no such mark. An entry listed in two groups (the books in Finanzas and Reportería) marks the group it was opened from, else the first, as today.

**The rail (R-50)**

- **V270's measured values:** group headers 40 px high, radius 4, padding 7 px 10 px; hover `#153C59`; the open header `#165476` with a 3 px inset left edge; the group icon 25 px in `#A4D2EF`; titles in `#F7FBFF`, at a fixed size (ours: ADR-0024 kept a fixed `font-size.rail-title` over V231's fluid clamp, and V270's `clamp(13px, .95vw, 15px)` gives 13 px at 1280, the width ADR-0024 measured at, so the token becomes 13 px); the brand card 288×83, radius 9, no shadow (rail header 112 px). The footer is unchanged (identical in V270).
- **The open edge's orange is the existing `splash-accent` `#E9B073`**, one step from V270's `#EAB479` (ADR-0024 deviation 2: one value per role). Decorative: the open state is carried by `aria-expanded` and the header's background too.
- **The title face (option 6): Arial 700**, the user's choice of 2026-12-14 (register "ADR-0028 op. 6"), as ADR-0024 deviation 6 did for "BBA CORE" on the splash (V231's system-ui 730): one body face, the same on every OS.
- **Open Sans 800 stays for the splash's signature only.**
- **The panel's values (V270, light):** background `#123C57`, header `#10354F`, borders `#42627A` / `#33566D`, title 21 px weight 700 (V270's 720 is not a weight Arial has), "‹ Menú principal" 12 px, entries 14 px weight 400 (Arial has no 550; V270's 550 sits between, and the entries stay regular as today), 45 px tall, a hairline `#FFFFFF25` between them, hover and current `#215776`, the budget headings 11 px uppercase with 0.05em tracking (V270 L30687, which wins over the generic heading at L30104; the render agrees). The search results' group headings 13 px bold `#BEE0EF`.
- **Dark theme (ours; V270 has none).** The rail's tokens already have dark values (`nav-*`); the panel's new tokens get dark values of ours, darker than the rail's surface so the panel reads as a layer, each with its contrast pair in `tokens.json` and checked by `contrast-check.py`. The light values above are V270's.
- **The focus ring stays ours** (`focus-ring-on-dark` on the rail and panel), not V270's orange outline (ADR-0024 deviation 5).

**The groups**

- **V270's 16 groups in V270's order**, with V270's labels: Dashboards, Finanzas y Contabilidad, **Presupuestos** (new: "Preparación", then "Después de la aprobación"), Cuentas por pagar, Compras, Ventas y Facturación, Cuentas por cobrar (+ "Descuentos por planilla"), Tesorería y Bancos (+ "Lotes de nómina"), Inventarios de mercadería, Fijación de precios, Activos Fijos, **Nóminas** (V270's six entries), Integraciones, Reportería, Auditoría y Control, Configuración.
- **A group may hold headings** (a new, optional field of a rail group); only Presupuestos uses them now.
- **Existing entries move now:** the budgets (`budgets` and `budget-execution`, today at the end of Reportería through `MenuEntry.group`) go to Presupuestos; our payroll entries take V270's six slots where one matches and stay at the end of Nóminas where none does (ADR-0024 1g c).
- **V270's entries with no screen yet show as "Próximamente"** (as 1g did for V231's), each naming the permission codes it will need when they are known, so it shows only to who may open it; they give way to the real entry when its track builds it (T-BUD, T-PRL, T-AR).
- **Gating by permission codes, never profile names** (BR-APR-005; ADR-0024 1h b rejected profile names).

## Consequences

- **Built by T-UI** (`track/ui-v270`), after this ADR is accepted, as one slice with the usual stages: `bba-sidenav` rebuilt (the accordion gives way to the rail and the panel), `rail.ts` (16 groups, headings, the moves, the "Próximamente" entries), the shell's narrow mode, tokens and the design-system references.
- **e2e:** the helper's contract stays: `data-group-head`, `data-entries`, `aria-expanded` on the header and `data-menu` on an entry. `openMenuEntry` in `web/e2e/support/menu.ts` opens the panel instead of the accordion, so the 80 specs that open screens through it change only there; `menu.rail.spec.ts` is rewritten (the panel, the keys, the search, narrow widths, dark), and `reporting.home.spec.ts` and `coa.chart.spec.ts` (which read `aria-expanded` directly) are checked. The whole `verify.sh --e2e` runs before the merge.
- **Design system:** `tokens.json` (the panel's tokens with light and dark values and contrast pairs; the rail's header values; the title face), `foundations.md:89` (Open Sans for the splash's signature only, now stale), `components.md` (`bba-sidenav`'s row and the Navigation table: the panel, the disclosure, the drill-in below md, the group mark), `patterns.md` (navigation), `prototype-audit.md`; `_tokens.scss` regenerated; the Design System artifact republished at merge.
- **Docs:** ADR-0024 gets a note pointing here (1b, 1g); `web/CLAUDE.md`'s "Decided" line ("V231's 15 menu groups", Open Sans "only for the rail's group titles and the splash's signature") changes with the track; `docs/prototype-map.md` already holds V270's menu anchors. `docs/architecture/arquitectura-tecnica.md` (checked 2026-12-14) names neither the menu's form nor its groups, but its Presentación row (L33) says "la apariencia y el menú siguen el prototipo funcional V231 (ADR-0024)": true of what is built today, revised to V270 (ADR-0024, ADR-0028) at T-UI's merge, with its version line in `docs/status.md`.
- **No backend, endpoint or rule changes.** BR-APR-005 holds as written.
- Harder: a panel layered over the page must not hide a dialog or a toast (its z-order is set below the overlays'), and print hides it (as V270, `@media print`).
- **For the user's review with this ADR:** the panel over the splash (a departure) and the group mark (ours). Option 6 is answered (Arial 700).

## Amendment 1 (2026-12-19): V338's second-level panel, the company row and the 17th group

**Status of this amendment:** Accepted (the user, 2026-12-19, register V338:Q16: the T-UI list and the ADR amendments it carries were approved as recommended); proposed 2026-12-19 (V338 build, T-UI U1); the built part is the second panel and the 17th group (U1), the company row is U2's.

**Context:**
- **The prototype:** V338 (`docs/prototype5/BBA_CORE_V338.html`, the reference since V338:Q3) keeps V270's rail and panel unchanged and adds three things to the shell (measured in Chromium on 2026-12-19; the values are restated here, and the render is recorded with the review `docs/reviews/2026-12-19-prototype-v338.md`):
  - a second-level panel, `#bbaPayrollSubmenu` (ASTRA338 L22494-22760, CSS L31074-31102), opened from the first entry of Nóminas, "Proceso de grabación de nóminas";
  - a row "Cambiar empresa" under the brand card;
  - for the association, a 17th group "Atención al asociado".
- **V338's behaviour, measured at 1440:**
  - The trigger is a disclosure (`aria-expanded`, `aria-controls`).
  - A click, Enter, Space or ArrowRight on it (not during a search) opens the second panel beside the first and moves focus to its first entry.
  - ArrowUp and ArrowDown wrap.
  - Escape, ArrowLeft inside it, or "‹ Menú de nóminas" closes only the second panel and returns focus to the trigger; a second Escape closes the first panel and returns focus to the group header.
  - A pointer or focus outside the rail and both panels closes both, and so does choosing an entry.
  - The first panel stays operable; V338 makes it `inert` only when the second must cover it (under 238 px of room).
  - Values: 324 px wide, the same surface, header and entries as the first panel (entries 46 px), z 351 over 350; the trigger's open state is `#215776` with a 3 px inset `#E4AE69` edge.
  - **The shift:** V338's CSS asks a 648 px content shift on the start page from 1400 px, but a later rule wins, and the page moves 324 px as in V270 (measured: the 648 px rule is dead CSS).
  - **No dark theme.**

**Decision (Claude's, for the user's review with the T-UI list):**
1. **A group's panel may hold one disclosure entry**, a submenu, whose entries open in a second panel. Only Nóminas uses one now. A submenu holds no submenu.
   - It shows when at least one of its entries shows; each entry is filtered by permission codes, never by profile names (BR-APR-005).
   - Its entries are listed in the group's `data-entries` and found by the search under their group.
2. **Over the content, beside the first panel (4a holds):**
   - from md, at `left: rail + panel`, `min(nav-panel-width, 100vw − rail − panel)` wide, full height;
   - nothing shifts on any page, the splash included;
   - at md and up the room is always there (276 + 324 + 324 = 924 px < 960 px), so V338's covering mode is not built and the first panel is never inert.
3. **Below md (5a extended):** a second drill-in level inside the rail's overlay: the group list, then the group's entries, then the submenu's entries under "‹ Menú de nóminas". Escape goes back one level at a time: the submenu, the group, the list, then the overlay closes. Choosing an entry closes the overlay.
4. **Keys and focus are V338's** (the context above). The trigger and the back control are `button`s; the second panel is a `nav` labelled by its title ("Procesos de nómina"); there is no focus trap.
   - The trigger carries `data-current` when one of its entries is the active page, as the group header does.
   - Print hides both panels.
5. **Values:** the first panel's tokens, unchanged.
   - Entries `layout.nav-panel-entry-height` (45 px; V338's 46, one value per role).
   - The trigger's open state `nav-panel-hover-bg` with a 3 px inset edge in `splash-accent`, as the open group header.
   - A left border `nav-panel-border`; z `z-index.nav-panel`, above the first panel by DOM order.
   - The title Arial 700 21 px, the back control at `caption` (op. 6 holds).
   - No new colour token and no new contrast pair.
6. **Dark theme (ours):** the second panel takes the first panel's dark values; the two are told apart by `nav-panel-border` and the shadow, not by a new surface.
7. **"Cambiar empresa" (B):**
   - a full-width row of the rail between the brand card and the search, shown only when the person has more than one active company (the switch, U2), never by user code or profile;
   - on the footer's tokens (`nav-footer-bg`, `nav-footer-text`, `nav-footer-border` above), `control-height` high, the focus ring `focus-ring-on-dark`;
   - it opens the switch dialog (UC-AUTH-020).
8. **The 17th group (C):** "Atención al asociado" (`associates`), after Nóminas. Its entries are T-ASOC's, shown by their codes, so a company without ASOC codes never sees the group.

**Consequences:**
- **Built by T-UI** (U1, U2): `core` (`RailSubmenu`, `associates`), `rail.ts`, `bba-sidenav`, the helper `web/e2e/support/menu.ts` (it opens the second level when the entry is inside it), `menu.rail.spec.ts` (keys, drill-in, dark).
- **Design system:** `components.md:31`, `patterns.md`, `accessibility.md`, `prototype-audit.md`; the artifact is republished.
- **Docs:** `web/CLAUDE.md` "Decided"; `docs/architecture/arquitectura-tecnica.md:33` with its version line.
- No backend or rule change; BR-APR-005 holds as written.
- **For the user's review:** the second level below md (three drill-in levels), and the row "Cambiar empresa" on the footer's tokens.

**Measured values** (V338 rendered in Chromium at 1440 × 900, 2026-12-19; recorded with `docs/reviews/2026-12-19-prototype-v338.md`; fonts fell back to the macOS faces, so glyph widths are not V338's on Windows; ASTRA carries a 21 px leftover strip at its top, subtracted here):
- **Rail:** 316.8 px wide (22 % of the viewport; 308 at 1400, 281.6 at 1280); group headers 40 px, 13.68 px weight 650; open header `#165476` with a 3 px inset `#EAB479` edge.
- **First panel:** begins at the rail's edge (317), 324 px wide, z 350, `#123C57`, header `#10354F`, entries 44.6 px (14 px weight 550, a hairline `#FFFFFF25`, a "›" at the end), hover and current `#215776`, focus ring 2 px `#EAB479` inset. Nóminas lists ten entries; only the first is a disclosure.
- **Second panel (`#bbaPayrollSubmenu`):** begins where the first ends (641 at 1440; 632 at 1400; 606 at 1280), 324 px wide (`min(324, remaining)`, side by side while at least 238 px are free), z 351, the same surface, header, title (21 px) and entries as the first, but 46 px high; the back control "‹ Menú de nóminas", the title "Procesos de nómina"; its four entries are Altas, Bajas, Suspensiones del IGSS and Grabación de nóminas. In a container narrower than 275 px the entries drop to 13 px.
- **Trigger open state:** `#215776` with a 3 px inset `#E4AE69` edge; `aria-expanded` false then true.
- **Content shift:** the page moves 324 px with either panel open, never 648 (V338's 648 px rule is overridden by the later first-panel rule at every width: dead CSS, measured by deleting the later rule in the live page). It is not built: option 4a holds.
- **Keys (observed):** click or ArrowRight on the trigger opens the second panel and focuses "Altas"; ArrowUp and ArrowDown wrap; ArrowLeft and Escape close only the second and return focus to the trigger; a second Escape closes the first and returns focus to the group's header; a pointer or focus outside closes both.
- **Our values for these roles:** entry height `nav-panel-entry-height` 45 px (one value per role, between V338's 44.6 and 46), the edge `splash-accent` (`#E9B073`, one step from V338's `#EAB479` and `#E4AE69`), hover `nav-panel-hover-bg`; no new colour token and no new contrast pair.
- **Built (U1):** `RailSubmenu` in `web/projects/core/src/lib/access/menu.ts`; the catalogue in `web/projects/web/src/app/shell/rail.ts` (Nóminas' ten entries under V338's labels, the submenu's five children with "Control de personal" ours, the empty `associates` group, six "Próximamente" ids with the floor code `payroll.read`); `bba-sidenav` (the trigger `button[data-submenu]`, the second panel `nav[data-subpanel]` with `[data-subpanel-back]`, the keys above, the drill-in below md); the e2e helper opens the second level when the entry is inside it.

## Amendment 2 (2026-12-21): the UX audit's menu moves, one name per entry, search keywords, the landing and the badge

**Status of this amendment:** Accepted for the decisions UX-2, UX-3, UX-4, UX-10, UX-14, UX-16, UX-23, UX-25, UX-27 and UX-34 (the user, in chat, 2026-12-21: `docs/decisions/register.md`, "UX audit"); **provisional**, taken by the orchestrator under the user's standing instruction to take the recommended option (2026-12-21): the destination of the DTE entries (UX-27: Integraciones), the group of "Cajas" (UX-23: Configuración, with Dimensiones left in Finanzas), the six names marked "to confirm" in `names.md` of the audit.

**Context:** the audit (`docs/reviews/2026-12-21-ux-audit.md`, SHELL-01..SHELL-07) found 33 menu labels that differ from their page's title, a search that matched labels only, statements listed in two groups, entries in groups nobody expected, and a landing that shows no work.

**Decisions:**
1. **Moves (the rail's catalogue, `rail.ts`).** UX-10: every financial statement lives in Reportería only (balance sheet, income statement, trial balance, changes in equity, cash flow statement); Finanzas keeps its operational screens and still lists the two books (journal book, general ledger), which stay in both groups. UX-27: "Descuentos por segmento" goes last in Fijación de precios; the received-DTE inbox and the supplier equivalences go to Integraciones, between the centre and the FEL queue. UX-25: "Notas de cargo y abono" and "Notas de crédito y débito" sit side by side at the end of Cuentas por cobrar. UX-23: "Cajas" (`cash-terminals`) and, UX-16, "Cuentas del sistema" (`system-accounts`, a new entry of the ledger area) go in Configuración. UX-38: "Casos retenidos" (`payroll-held-cases`) is an entry of Nóminas, after V338's ten and "Reglas". UX-21 stays: `payroll-batches` is listed in Tesorería and in Nóminas. The ids V270 and V338 name keep their slots; this amends amendment 1 only where a slot's label changes (point 2).
2. **One name per entry (UX-3).** The page's title wins when it fits what the page holds: the rail shows it through `LabelledEntry` (`web.menu.label.*`, the shell's namespace, so no area file is edited), and the replaced label (the area's) stays a search keyword. Proposed names where the title misfit: "Saldos por pagar" and "Saldos por cobrar" (page and menu), "Cédula de fijación" and "Historial de precios" (the pricing tabs), "Partidas de planilla", "Parámetros de nómina" (for "Reglas Guatemala"; the page follows), "Bitácora de auditoría" (the page follows), "Rentabilidad por línea de negocio" for the Reportería entry that opens the board of that name. V338's labels in Nóminas follow the pages: "Planillas", "Reportes de nómina", "Lotes de nómina"; the submenu's trigger and panel are both "Proceso de nómina" (SHELL-07). UX-14: "Exportar datos de la empresa"; UX-34: "Junta Directiva de la Asociación"; UX-33 in the two association entries, "asociado".
3. **Search keywords (UX-3, SHELL-02).** `MenuEntry.keywords` is a translation key whose text lists terms separated by commas (the page's title, its tabs, acronyms, synonyms; `web.menu.keywords.*`, never shown). The rail's search matches an entry by its label or any keyword, ignoring case and accents, as before substring by substring; word-start matching, ranking and a shortcut stay open (SHELL-03).
4. **The landing and the badge (UX-4; amends ADR-0024 1a).** After signing in the person lands on "Por atender" when it has actionable work, and on the splash otherwise (also when the read fails); a `?volver=` path wins; the brand card, "Menú principal" of the boards and any unknown path still open the splash. The count is the sum of the lines of `GET /api/v1/reports/pending` (UC-REP-004) with something to do, leaving out the informational lines (`DTE_ALERTS`, `LOW_STOCK`); it shows as a badge on the "Por atender" entry and, since the entries sit in a closed panel, on the header of its group. The shell reads it with a lazily loaded client (the initial bundle keeps `AuthApi` only) when it starts, whenever "Por atender" opens, and when the tab returns after three minutes; UC-REP-004's "read when the home opens" holds for the page, and this is a second caller of the same read.
5. **Back (UX-2).** One API: `OriginNav` of `core` holds the router-state handling (`from()`, `open()`, `back(fallback)`) and `bba-page-header [back]` of `ui` draws the link "Volver a <page>"; the rule is in the design system's `patterns.md`. (The ds track's own `ui/origin.ts` was folded into it.)
6. **UX-22.** The "Bandeja de Tesorería" entry and its route open for `payment.read` or `bank.read`, as the endpoint does (UC-REP-025); each kind of document then shows by its own read code (BR-TRE-025). A cashier or a buyer who reads one kind of document no longer sees the entry.

**Consequences:** built by the nav track (`rail.ts`, the menu files, `web.menu.*`, `OriginNav`, the sidenav's search and badge, the page header's `back`); the e2e specs `auth.sign-in`, `menu.rail` and the headings of the screens renamed follow. Still to say: ADR-0024 1a and the header of `web/CLAUDE.md` read "the splash is the landing" and are stale by point 4.
