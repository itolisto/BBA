# ADR-0024: The look and the shell of the prototype V231

- **Status:** Accepted 2026-12-08 (the decisions are the user's, round 1 of the V231 parity; the user accepted the record on 2026-12-08 and answered deviations 8 and 11: see stage 5b)
- **Date:** 2026-12-08
- **Amended by:** ADR-0028 (accepted 2026-12-14): V270's menu: the side panel in place of 1g's accordion, V270's 16 groups in place of V231's 15, the rail's restyle (the group titles in Arial 700 at a fixed 13 px in place of 1b's Open Sans 800, which stays for the splash's signature only; the brand card). 1d stands. The rest of this ADR stands.; this ADR's own amendment of 2026-12-21 (the theme toggle on the rail's footer and on the entry card)
- **Amended again:** 2026-12-21 (the UX audit's UX-4 and UX-5: the landing is "Por atender" when something waits; one look per module), at the end of this file.
- **Deciders:** Mauricio Flores
- **Amends:** ADR-0020 (visual parity with V136): its landing ("the home page gets V136's blue hero"), its "Orange is not part of the palette", its typeface sentence (Open Sans 800 joins Arial for two places), its topbar, its "routed pages" (the boards get a full-screen parent route), and its menu ("The menu follows V136's groups, order and labels": V231's 15 groups since stage 1g). ADR-0008's charts amendment: `chart-negative` becomes a red, not an orange. Everything else in both stands (Look A, Arial 15 px, the dark theme, the permission-filtered menu, Material Symbols, our own SVG charts).
- **Number:** 0023 is slice 13a's (two open months, on `main` since 2026-12-08).

## Context

On 2026-12-08 V231 (`docs/prototype3/ASTRA_V231.html`) replaced V136 as the frozen reference. Rendering it in Chromium (1280×800, the same method as ADR-0020; values, shots and scripts in `~/.claude/plans/v231-parity/render/MEASUREMENTS.md`) shows four looks where V136 had three:

- **S, the splash**, the new landing after sign-in: a dark teal radial gradient with a dotted grid, the wordmark "Blue Business" in an embedded Open Sans ExtraBold, a 3-D image (the client's artwork, embedded as WebP), "BBA CORE" and "Plataforma de gestión empresarial". No figure, no link. The rail stays beside it.
- **A, the shell**, unchanged from ADR-0020, except the rail's group titles (Open Sans ExtraBold 15 px) and its footer (navy `#103759`, white text, an outlined "Cerrar sesión").
- **W, the navy workspace**, on the screens V231 restyled: the five boards (`#ex214`), Cuentas por cobrar, the suppliers (`#bp137`), the third parties and the stock adjustments (amended by UX-5, 2026-12-21: only the boards and Cuentas por cobrar are navy today; the suppliers, the stock adjustments and Cajas are light, see the last amendment). A flat navy header (the boards add a 3 px orange rule), a white tab bar with a navy active tab, an **orange** main action with dark text, corners of 6 to 8 px, **no shadows**, cards and dialogs with a navy title band. These screens open full screen, without the rail.
- **B, the fullscreen apps** (Tesorería, Compras, Precios), as in V136; still not copied (ADR-0020).

V231 has no dark mode and no topbar. Its boards draw no chart. The user's answers of round 1 (2026-12-08, `docs/decisions/sources/v231-parity/answers-2026-12-08.md`; analysis per point in `docs/decisions/sources/v231-parity/rounds/round-1-look-shell.md`) are the decision below.

## Options considered

The round offered two or three options per point (the round file keeps them with their costs). In short:

1. **1a, the landing** (amended by UX-4, 2026-12-21: "Por atender" when something waits for the person, the splash otherwise; the options below are the original ones). The splash with "Por atender" as its own page (a), on the splash (b), or inside "Inicio ejecutivo" (c). Cost of (b): the splash is no longer V231's; of (c): a cashier never opens a board, so loses the list.
2. **1b, the typeface.** Open Sans 800 for the rail titles and the splash only (a), also the body in the system stack (b), Open Sans everywhere (c). Cost of (b): the same screen differs per OS and reverses the Arial choice of 2026-12-07; of (c): it is not V231 either and loads two or three more files.
3. **1c, the footer.** Navy with our content (a) or V231's content only, the rest moved to a page (b).
4. **1d, full screen.** Only the boards (a), also CxC and Ajustes (b), every V231 workspace (c). Cost of (b)/(c): each module needs its own sub-navigation now.
5. **1e, orange.** A scoped accent for the boards only, the rule only, none; revised by the user to "the main action on every navy-workspace screen".
6. **1f, dark.** Keep it and drop the topbar (a), keep both (b), drop dark (c).
7. **1h, pricing in the menu.** Permissions chosen to match V231's audience (a), profile names (b, breaks BR-APR-005), as is (c).
8. **1i, components.** Two styles as V231 (a), or Look A everywhere.

## Decision

The user's choices of 2026-12-08: **1a a, 1b a, 1c b with a "Mi cuenta" page, 1d a, 1e a (revised) with losses in red on every chart, 1f a, 1g c (built last, after the rail's other tracks merge), 1h a, 1i a.**

**The shell**

- **Landing (1a).** After sign-in the app opens the splash at `/` (since UX-4, "Por atender" instead when it has lines to act on, and the same after a company switch): figure-free, dark in both themes, beside the rail (groups closed). Its texts are V231's: "Blue Business" (shown uppercase), the image, "BBA CORE", "Plataforma de gestión empresarial". The image is decorative (`alt=""`). "Menú principal" on a board and the rail's brand card return to it.
  - **"Por atender"** (UC-REP-004) becomes a page of its own, `/por-atender`, the first rail entry for every signed-in user, with no permission (it was the card of "Inicio").
  - **"Inicio ejecutivo"** is a board at `/tableros/inicio-ejecutivo` holding what "Inicio" showed (UC-REP-003's tiles, the monthly card, "Ver también"); its full content is round 7's (slice T-DASH). Its audience stays UC-REP-003's: every signed-in user who holds at least one permission, each tile by its own code (BR-REP-008), so a seller keeps the receivables tile (Claude's reading of "move": nothing narrowed).
  - **Where "Inicio"'s other parts go** (Claude's): the warning for a profile with no permission goes to "Por atender" (UC-REP-003 A1 moves with it); the card "Su sesión" (company, user, email, profile) goes to "Mi cuenta".
  - **The image is the client's artwork**, extracted from V231 (L29284) to `web/projects/web/assets/splash-core.webp` unchanged. **To ask the client:** their permission to ship it in the product, and the source file (a sharper export than the prototype's 830×510 WebP).
- **The rail's footer (1c).** Navy, with V231's content only: the user's name, the profile and "Cerrar sesión". A new page **"Mi cuenta"** (`/mi-cuenta`, last entry of Configuración, for every signed-in user with no permission, cashiers included) holds "Cambiar contraseña" (BR-AUTH-006: only the person), the light/dark switch, the version and "Su sesión".
- **No topbar (1f).** The topbar goes. Below `md` only the menu button stays (as built, a floating button: deviation 7), since the rail is then an overlay. The dark theme stays; its switch is on "Mi cuenta". The splash is dark in both themes; the boards follow the chosen theme.
- **Full screen (1d).** Only the boards: a second parent route `tableros` beside the shell's, with no rail and no topbar, guarded by the session like the shell. Its frame (`BoardLayout`, in the shell) is V231's `#ex214` header: the eyebrow "BBA CORE · {empresa}" (tenant-neutral: the signed-in company, ADR-0020), the board's title, "Imprimir / PDF" and "Menú principal" (orange, back to the splash), the orange 3 px rule, and a tab bar of the boards the user may open. The title is the board's only `h1` and "Imprimir / PDF" runs the board's own print (stage 5b, deviation 8). The boards built: "Inicio ejecutivo" and "Junta directiva" (UC-REP-005, moved from `/reportes/junta-directiva`, which redirects). Every other page keeps the rail; every full-screen page stays a route (deep links, back, guards, focus).
- **The menu (1g)**, V231's 15 groups, is the last stage of this track, written after `track/assets-19a-2`, `track/inventory-12f` and `track/ledger-13a` merged (they edit the rail). Built in stage 1g (2026-12-08) from V231's final rail (`MENU22` L14399 with the patches at L14671, L14871, L15323, L18276, L19729 and L27147):
  - the groups in V231's order, with the new **Cuentas por cobrar** (`receivables`) after Ventas y Facturación: Maestro de clientes, Saldos y vencimientos, Solicitudes y autorizaciones and "Descuentos por segmento";
  - V231's entries in V231's order and words: "Maestro de proveedores" first in Cuentas por pagar, both approval queues "Solicitudes y autorizaciones", "Base única SAT/FEL" (our received DTEs, its scope still round 3's), "Tesorería · Posición bancaria", "Flujo de caja histórico y proyectado", "Bitácora de precios";
  - V231's screens not built as "Próximamente": Panel de control, Gerencia, Rentabilidad por línea de negocio (customer profitability was dropped, R-16), Descuentos por segmento, Ajustes de inventario, Modificar precios and Integración de precios;
  - our screens with no V231 slot at the end of the nearest group (1g c): Partidas, Pagos a proveedores, Facturas de proveedor, Cobros (now in Cuentas por cobrar), Caja, Sesiones de caja, Cambios de precio, Movimientos bancarios, Liquidaciones de tarjetas, Clases y familias, Series de numeración, and those V231 had no screen for when 1g was asked: Depreciación, Carga inicial and Empresa. Each moves into its module's page as that module is reworked;
  - a "Próximamente" entry may name permission codes and then shows only to a user who holds them all: the pricing group's (1h), so the group stays hidden from whoever may open nothing in it.

  **Deviations of 1g** (Claude's, to the user with the stage): "Por atender" is first in Dashboards (1a); labels keep our sentence case ("Partida de diario", not "Partida de Diario"); the pricing group keeps "Listas de precios" where V231 says "Lista de venta", until round 4's sale list is built, since our screen is not that yet ("Márgenes de venta" gave way to "Rentabilidad ABC" when T-PRICE stage 3 built it, 2026-12-08: the entry `price-margins` opens it, 12d's margins a tab of its screen; the deviation closed on 2026-12-11, gap G-54: the entry says "Lista de venta", and "Integración de precios" opens the break-even sheet, V231's "Cédula de fijación de precios"); "Centro de reportería" and "Organización y centros" stay out (not ported, `docs/prototype-map.md`).
- **Pricing in the menu (1h).** The pricing group's entries need `stock_cost.read` besides their own code (`alsoRequires`); "Modificar precios" needs `sale_price.update`. The menu only: the server's checks are unchanged. V231's "Modificar precios", the batch price change (N-3), is built since T-PRICE stage 2 (2026-12-08) under the entry `price-batch`, which needs `product.read`, `stock_cost.read` and `sale_price.update`; "Rentabilidad ABC" (`price-margins`, T-PRICE stage 3) needs `stock_cost.read` and `report.read` besides `product.read`.

**Typography (1b)**

- `font-family.display`: **Open Sans 800**, self-hosted, one Latin-subset woff2 (`@fontsource/open-sans` 5.3.1, `open-sans-latin-800-normal.woff2`, 18,600 bytes, SHA-256 `fef878a0…8b4913`), only for the rail's group titles and the splash's signature. Its licence ships beside it (`web/projects/ui/fonts/OFL-open-sans.txt`, SIL OFL 1.1, the licence of that release; V231's embedded copy cites Apache 2.0, an older release, and is not what we ship). No npm dependency: the file is committed, as the icon font is.
- The body stays **Arial 15 px**. The rail title is a fixed 15 px token (`font-size.rail-title`, V231's value at 1280; not V231's fluid clamp); the splash's signature and title have tokens of their own (`splash-signature` 34 px, `splash-title` 78 px, V231's values at 1280), stepping down below `sm`. "BBA CORE" on the splash is Arial bold (V231 renders system-ui 730): the body face, per 1b.

**Colour (1e, 1i) and the navy workspace**

- **Orange `#F2A249` is the main action on every navy-workspace screen**, always with dark text `#173349` (6.25:1; white on it is 2.09:1 and is never used). Outside the navy workspace the primary stays blue (ADR-0020). Orange is never a status and never a chart colour.
- **Charts (ADR-0008's amendment, amended):** `chart-negative` becomes a red that is not the orange and not `danger` or `credit`: light `#B8433B`, dark `#E5675F`, on every chart (validated in stage 2 with the `dataviz` validator and `contrast-check.py`). The rule "red is not a pole, since it means danger" is replaced by "a loss is red; a status always carries its word, so the bar's red never stands alone".
- **Two component styles (1i).** Look A everywhere, and the **navy workspace** on the screens V231 restyled: the boards' frame and Cuentas por cobrar (UX-5, 2026-12-21; until then also the suppliers' list, page and approvals, and the stock adjustments, which are light now) with their dialogs. It is one class, `navy-workspace` (on a page's root, or a dialog's pane through `dialogSize(size, { look: 'navy' })`), that re-maps tokens and switches components to their navy variant (`:host-context(.navy-workspace)`): the page header a flat navy bar with white text, cards and KPI tiles flat with radius 8 and no shadow and a navy title band, buttons with radius 6 and the orange primary, the accent re-mapped to the navy (V231's workspace has no blue), tabs as outlined buttons with the active one filled, status pills square (radius 4), fields and selects 36 px high with V231's radius 11 (radius 6 on the boards), the table head `#174560` in sentence case at the body's size, dialogs with radius 8, a navy title band and a white footer with a hairline, and every confirmation asked on a navy screen in the same look. Inside a navy dialog the confirm is the accent, **navy** (V231's "Guardar solicitud"); the orange is the page's main action.
- **The navy workspace's suppliers stay routed with the rail** (1d took only the boards full screen; V231 opens `#bp137` full screen). Departure, until round 2's module rework.

**New tokens** (light / dark; every colour has a contrast pair in `tokens.json`, checked by `contrast-check.py`):

| Token | Light | Dark | Measured on (V231) | Pair, ratio (light) |
|---|---|---|---|---|
| `nav-footer-bg` | `#103759` | `#103759` | `.rail-pie` | `nav-footer-text` 12.26 |
| `nav-footer-text` | `#FFFFFF` | `#FFFFFF` | `#railUsr`, `#railRol` | |
| `nav-footer-border` | `#47647A` | `#47647A` | `.rail-pie` border-top | decorative |
| `nav-footer-control` | `#8CA6B7` | `#8CA6B7` | `.rail-pie button` border | on `nav-footer-bg` 4.82 (3:1) |
| `nav-footer-hover` | `#19496E` | `#19496E` | the button's hover (CSS, not rendered) | `nav-footer-text` |
| `ws-header-bg` | `#103759` | `#103759` | `#bp137` header (the boards' `#103754` is one step away) | `on-ws-header` 12.26 |
| `on-ws-header` | `#FFFFFF` | `#FFFFFF` | | |
| `ws-header-control` | `#92AFC1` | `#92AFC1` | `.ex-actions button` border | on `ws-header-bg` 5.33 (3:1) |
| `ws-action` | `#F2A249` | `#F2A249` | "Menú principal", the 3 px rule | `on-ws-action` 6.25 |
| `on-ws-action` | `#173349` | `#173349` | | |
| `ws-page-bg` | `#F1F5F7` | `#0A1628` | `#ex214` root | `text-primary`, `text-secondary` |
| `ws-border` | `#C5D3DC` | `#2A3D5C` | `.ex-metric`, `.ex-section` | decorative |
| `ws-table-head-bg` | `#174560` | `#12335C` | `.ex-section thead th` | `table-head-text` 10.2 |
| `ws-accent` (`ws-tab-active-bg` until stage 5b) | `#103759` | `#7DBBFF` | `.ex-nav button.on`, `.bp137-tabs button.on`, "Guardar solicitud" | re-mapped onto `accent` and `accent-text`; as text on `bg-surface`, `ws-page-bg`, `ws-selected-bg` (4.5); dark: the navy is 1.35:1 on the dark surface, hence the light blue |
| `on-ws-accent` (`on-ws-tab-active` until 5b) | `#FFFFFF` | `#0A1628` | its label | on `ws-accent` |
| `ws-selected-bg` (5b) | `#E3EEF7` | `#16315A` | `.bp137-item.on` | re-mapped onto `bg-selected`; `text-primary`, `text-secondary` (4.5), `focus-ring` (3:1) |
| `border-control` (changed) | `#758EA8` | unchanged | ours (was `#7A93AD`) | 3:1 on `ws-page-bg` too (was 2.90) |
| `splash-bg-1` … `splash-bg-4` | `#1D4A60`, `#14394F`, `#102D42`, `#0D2539` | same | `#bba-portada` radial stops | `splash-text` ≥ 9 |
| `splash-text` | `#F6FAFB` | same | `#titulo-portada` | |
| `splash-text-muted` | `#C2D5DD` | same | `.descriptor` | on `splash-bg-1` 6.3 |
| `splash-accent` | `#E9B073` | same | `.firma::before`, `.borde::before` (`#DBA970`, merged) | decorative |
| `splash-dots` | `#ADD0D8` | same | the dotted grid (drawn at 19 %) | decorative |
| `chart-negative` (changed) | `#B8433B` | `#E5675F` | ours (V231 has no chart) | on `bg-surface` 5.38 / 5.06 |

Scale tokens: `font-family.display` (Open Sans, falling back to Arial), `font-size.rail-title` 15 px, `font-size.splash-signature` 34 px, `font-size.splash-title` 78 px, `font-weight.extrabold` 800, `letter-spacing.display` -0.022em and `letter-spacing.splash` -0.045em, `radius.ws` 6 px (navy buttons, tabs, and the boards' controls; cards and dialogs use `radius.lg` 8 px), `radius.ws-control` 11 px and `layout.ws-control-height` 36 px (stage 5b: V231's fields, `.bp137` and its dialog), `shadow.ws-dialog` `0 15px 40px rgb(0 0 0 / 0.2)`.

**Deviations from V231 (Claude's, for the user's review):**

1. One navy, `#103759`, for every navy-workspace header and band; V231 mixes `#103754`, `#123754` and `#103759`.
2. The orange is one value, `#F2A249`; V231 has five (`#F2A249`, `#EFA34B`, `#F2A143`, `#F49A38`, `#F49B3B`).
3. An orange button's container is 2.09:1 on white. It is not a control boundary that must reach 3:1: its label, 6.25:1 on the orange, identifies it (WCAG 1.4.11 asks the boundary only where it is what identifies the control). Inputs keep `border-control` (ADR-0020's deviation 2); V231's input borders (`#CFDCE9`, 1.39:1) are not taken.
4. The KPI tile's left navy rule (V231's `.ex-metric`) is a frame, the same on every tile, never a state: the rule "never a left colour edge" (foundations) gets this one exception inside the navy workspace.
5. The focus ring stays `focus-ring` (V231's orange ring `#BC6316` would be a second ring colour).
6. The splash's title is Arial bold, not system-ui 730 (1b keeps one body face).

**As built (stages 2 to 5, 2026-12-08), where it differs from the text above:**

7. Below `md` there is no bar: one floating menu button at the page's corner (`shell-layout`), the product's name dropped (the rail's brand card carries it).
8. ~~The boards' frame names no board and has no "Imprimir / PDF".~~ Reversed by the user (2026-12-08, stage 5b): the frame shows the board's title, its only `h1` (the board's page header hands it over through `PageFrame` of `core` and draws no band), and "Imprimir / PDF", which runs the board's own print (its report header hands it over, so the legal name and NIT still head the paper); the board's own "Imprimir" is gone: one print path. "Inicio ejecutivo" prints too, as V231's board (the user's decision, 2026-12-08, stage 5c; UC-REP-003 A4): the same frame button, the same heading with the legal name and NIT.
9. The frame has two tabs, the boards built ("Inicio ejecutivo", "Junta directiva" for `report.read`); V231's "Panel de control", "Gerencia" and "Rentabilidad por línea de negocio" come with round 7.
10. The welcome line "Le damos la bienvenida, {nombre}" of "Inicio" is dropped: neither the splash nor "Inicio ejecutivo" has it in V231.
11. ~~The navy workspace re-maps no `accent`; tabs, pills, input heights, the table head and the confirmations keep Look A.~~ Reversed by the user (2026-12-08, "match V231", stage 5b): the accent is re-mapped to `ws-accent` (and `bg-selected` to `ws-selected-bg`); `bba-tabs` are V231's outlined tabs with the active one filled; status pills square (radius 4, the status colours kept); fields, selects and date inputs 36 px high, radius 11 (the boards' frame: radius 6, V231's boards); the table head at the body's size, bold, in sentence case; `ConfirmDialogService` gives the navy look to a confirmation asked on a navy screen. Still Look A, as V231 measured none: a select's open panel and the date picker's calendar (overlays reading the theme's primary); the field's label floats on its outline (V231 puts it above, 12 px bold); the fields' boundary stays `border-control` (deviation 3).
12. The focus ring stays blue (`focus-ring`) inside the navy workspace too (deviation 5).

**Accepted deviations (the user, 2026-12-08, stage 5c: "the remaining small differences stay as built"):** the status pill keeps 12 px text and 4/8 px padding (V231: 11 px, 3/7); the table head is the body's 15 px (V231: 14); tabs and the boards' fields use radius 6 (V231: 5); a field's label floats on its outline (V231: above it, 12 px bold); the fields' boundary is `border-control` (V231's `#CFDCE9` fails 3:1); a select's open list, the date picker's calendar and the toasts keep Look A. Stage 5c also turned the supplier approvals page ("Solicitudes y autorizaciones" in V231) navy, tabs included.

## Consequences

- `tokens.json` (0.3.0; 0.4.0 with stage 5b), `foundations.md` (roles, inventory, chart colours, the left-edge exception, typography), `components.md` (navy variants of page header, card, KPI tile, button, tabs, table, dialog; the board frame; the splash), `patterns.md` (the landing, the boards, "Mi cuenta"), `dialogs.md`, `prototype-audit.md` and `SKILL.md` are updated in the stages of `track/ui-v231`; `_tokens.scss` is regenerated. The Design System artifact is republished when the track merges.
- `web/CLAUDE.md`: its "Decided" line ("Typeface Arial (a system font, nothing self-hosted)") and its paragraph on the shell's root route change in the same track.
- `backend/usecase/UseCase-REP.md`: UC-REP-003 (no longer the landing; "Inicio ejecutivo", a board) and UC-REP-004 (a page of its own), the parity row "The landing after sign-in" and "Web of slice 11a-2". No endpoint changes: both stay `@AuthenticatedOnly`. No business rule changes (BR-REP-008 and BR-REP-009 hold as written).
- ADR-0020 gets a note pointing here; ADR-0008 a note on its charts amendment.
- e2e: the landing (TC-AUTH-001-01, TC-REP-003-01, -12, TC-REP-004-01, -11), the password change (TC-AUTH-013-01) and the board's URL (TC-REP-005) change with the screens.
- **Stale, left for the merge:** the root `CLAUDE.md` "Phase" paragraph says "the home page "Inicio" with the company's key figures"; other tracks edit that paragraph, so it is corrected when this track merges. `docs/architecture/arquitectura-tecnica.md` names neither the palette, the typeface nor the landing (checked 2026-12-08: "Inicio", "tipografía", "Arial"): not stale. The demo manual (`docs/demo/manual-demo.md`) starts from "Inicio": refreshed with the demo's next pass.
- **To ask the client:** the splash image (permission and source file).
- Harder: two component styles to keep in step. A new screen in a module V231 restyled takes the navy workspace; every other screen Look A.

## Amendment (2026-12-21, the user's request): the theme toggle on the rail's footer and on the entry card

Decision 1c had moved the light/dark switch out of the rail's footer to "Mi cuenta". The user asked for a quicker way: "an icon to change the theme on the side menu bar" and "in the login screen the same easy icon". So:

- The rail's navy footer holds a `bba-theme-toggle` (`tone="navy"`, `nav-footer-*` tokens) on the name's row, at its right; the footer gains no height and a long name wraps beside it. The footer's content is still the name, the profile and "Cerrar sesión", plus this one icon button.
- `bba-auth-card` (sign-in, "Elija la empresa", recovery and the two emailed links) holds the same component in the form panel's top-right corner, so the theme can be chosen before signing in; the choice is the same `ThemeService` one (`bba.theme` in `localStorage`) and carries into the app.
- "Mi cuenta" keeps its "Tema oscuro" switch; it follows the theme when the toggle changes it. Nothing else of 1c changes: the password change, the version and "Su sesión" stay there.
- Catalogue: `bba-theme-toggle` in `components.md`; the footer and the entry card in `patterns.md`. No new token, no new colour.

## Amendment (2026-12-21, the user's UX audit decisions UX-4 and UX-5)

The UX audit (`docs/reviews/2026-12-21-ux-audit.md`, themes 6 and 9; answers in `docs/decisions/register.md`, "UX audit") found two places where this ADR's V231 choices made the app uneven. Both answers are the user's, in chat, on 2026-12-21.

**UX-5, one look per module (amends 1i).** The navy workspace is a look of a **module**, not of a screen. Every page and every dialog of a module is navy or light, never a mix, so a person moving inside a module never changes look or primary colour (the orange main action belongs to the navy look only). 1i's rule "a new screen in a module V231 restyled takes the navy workspace; every other screen Look A" is replaced by "a screen takes its module's look". The unit of a module is the rail group (ADR-0028's 17 groups); a record page belongs to its list's group, a dialog to the page that opens it.

- **Which modules are navy: provisional, to be confirmed by the user** (register UX-5, "which modules is proposed for confirmation"). On the user's standing instruction to take the recommended option (2026-12-21) the working list is: **navy** for the boards (Dashboards group, the `/tableros` frame) and **Cuentas por cobrar**; **light** for every other group, including Cuentas por pagar (the suppliers), Inventarios (stock adjustments), Ventas y Facturación and Configuración (Cajas). Details per screen: the audit's `prep/navy.md` (about 6 pages go navy, about 8 files go light, the orange main action following the look). Until the user confirms, the list may change by amending this paragraph only.
- **Work, by the area tracks that own the files** (not part of this amendment's change): to navy, in Cuentas por cobrar: the receivables, statement, receipts (list, page, form) and payroll-deductions pages with their dialogs; to light: the three supplier pages and their dialogs, the three stock-adjustment pages and `adjustment-decisions.ts`, and `terminals-page.ts` with its dialog. Employees stay light (PARTNERS-08 is overridden).
- **Where the look is declared:** `rail.ts` is the one place that should say which groups are navy (a `look` on the group), each page's root and each dialog taking it from there; today each page sets its own host class, so the shell track decides how soon.
- The navy header's warn button takes its label and outline from a new token pair, `ws-danger` on `ws-header-bg` (5.08:1), since `danger` on the navy is 1.7:1 (needed by Cuentas por cobrar's "Rechazar" on notes and customers).
- `patterns.md` ("One look per module"), `dialogs.md` and `SKILL.md` carry the rule.

**UX-4, the landing (amends 1a).** 1a fixed the splash as the landing after sign-in, with "Por atender" a page of its own. The landing is now **"Por atender" when something waits for the person, the splash otherwise**, and the rail's "Por atender" entry carries a badge with the **total count** of what waits. The count and the landing's rule come from the same read as the page (UC-REP-004), so they never disagree; the badge's text is a number with an accessible name ("12 pendientes"), never colour alone. The shell implements it (`web/projects/web/`); `patterns.md` ("Landing") holds the design rule. UC-REP-004 and the e2e of the landing (TC-AUTH-001-01, TC-REP-003-01, TC-REP-004-01) change with it; no endpoint or rule changes.

**Stale after this amendment (not edited here, outside this change's files):** `web/CLAUDE.md` ("the splash as the landing", and "Every slice's actions, entities and fields have their labels in `projects/areas/audit/src/log/describe.ts`": since UX-6 the labels live in `widgets.event.*` and the action list in `@bba/widgets`); the root `CLAUDE.md` "Phase" paragraph if it names the landing; `docs/architecture/arquitectura-tecnica.md` (checked 2026-12-08: neither the palette nor the landing).
