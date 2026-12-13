# Round 1: the look and the shell (the ADR amending ADR-0020)

Drafted 2026-12-08 for the chat round (plan §4, Q-C). **Already decided by Q-C** (user, 2026-12-08): adopt V231's look, meaning the
splash landing, the Open Sans 800 rail titles, the navy rail footer and full-screen boards. The points below ask only what Q-C left open.
The answers become the ADR draft (`write-adr`) for the user's acceptance.

Every V231 look value here was **read from the CSS and still has to be rendered (L2)**. Per ADR-0020, exact values come from the rendered
V231. Line numbers were re-checked by grep in `docs/prototype3/ASTRA_V231.html` (29,291 lines).

---

## 1a. Landing page: the splash, and where Inicio's figures and "Por atender" go

**V231**
- After sign-in, `entrar` (L9296) calls `ir('bbaHome')` (L9305).
- The splash `VISTAS.bbaHome` (L29280–29285) shows a "Blue Business" signature, an image, "BBA CORE" and "Plataforma de gestión
  empresarial". It has no figures and no links, and it collapses the menu.
- The splash is not a menu entry (`MENU22` L14399–14414). Every "Menú principal" returns to it (boards L28974, journal L17203).
- The figures move to the board **"Inicio ejecutivo"**, the first entry of Dashboards (L14400; `home()` L28938–28944). It shows tiles to
  the other boards, Ventas netas, Resultado operativo, Saldo de clientes, Saldo de proveedores and a table by business line.
- V231 has **no "Por atender"** of any kind (grep: none).

**Ours**
- UC-REP-003 (built 11a-2): "The home page "Inicio" is the landing after sign-in for every user (user, 2026-11-30)." It is
  `@AuthenticatedOnly`, with each tile gated by its permission (BR-REP-008, Draft).
- UC-REP-004 "Por atender" (BR-REP-009, Draft) is "a card of the home page" and counts each person's own work. A cashier sees it with no
  `report.read`.
- ADR-0020 (Accepted): "The home page gets V136's blue hero; other pages keep a plain header."

**Options.** In all three, the splash is the landing and UC-REP-003's figures move to "Inicio ejecutivo". They differ on where "Por
atender" goes.
- **a)** "Por atender" becomes its own page, the first rail entry for every signed-in user (where "Inicio" sits now). A cashier still
  reaches their work in one click, and the splash stays figure-free as V231 has it.
- **b)** "Por atender" sits on the splash under the brand, showing only lines above 0. Everyone sees their work on landing, but the splash
  is no longer V231's figure-free page.
- **c)** "Por atender" moves into "Inicio ejecutivo" with the figures. It is hidden inside an executive board, so a user who never opens
  Dashboards (a cashier, purchasing staff) loses it in practice.

**Recommendation: a.** It keeps V231's splash exactly, and nobody loses the to-do list BR-REP-009 built for them. The content of "Inicio
ejecutivo" is decided once, in round 7 (N-16).

**What it changes**
- UC-REP-003: Description, Trigger, step 1, "Web of slice 11a-2", and the parity row "The landing after sign-in | same".
- UC-REP-004: becomes its own page.
- ADR-0020: the hero decision is superseded.
- Web:
  - `web/projects/web/src/app/app.routes.ts`: the root route loads the splash;
  - `areas/reporting/src/home/home-page.ts` is split into the board and a "Por atender" page (`pending-card.ts`);
  - `web/projects/web/src/app/shell/rail.ts`: the `ALWAYS` entry `home` becomes "Por atender", and the brand opens the splash.
- e2e: TC-REP-003-01, TC-REP-003-12, TC-REP-004-01.
- The demo manual's first steps.

**Flag (client).** The splash image is the client's artwork, embedded as WebP in L29284. Ask the client for the source file and their
permission to ship it.

---

## 1b. Typeface: the Open Sans 800 titles, and the body text

**V231**
- Rail group titles (L29232–29240):
  - `"Open Sans Portada"` 800, `clamp(15px,1.12vw,17px)`, which gives 15 px at a width of 1280;
  - letter-spacing −0.022em;
  - a global selector (`#app .rail #railNav .v17-title b`), so it applies on every screen, not only the splash.
- The font is embedded as a base64 woff (L29201). The block before it carries the Apache 2.0 licence text (up to L29199).
- Rail sub-links are weight 650 (L29241).
- Body text:
  - the shell: the system stack `-apple-system,…,"Segoe UI",Roboto,Helvetica,Arial` at 14.5 px (L14324);
  - the boards and Cuentas por cobrar: 15 px `system-ui,Arial` (L28589, L27983);
  - the splash title: system-ui 730 (L29208, L29244).

**Ours**
- ADR-0020: "**Arial 15 px** (user decision, kept although V136's shell renders the system stack at 14 px). Inter is no longer loaded".
- `web/CLAUDE.md`: "Typeface Arial (a system font, nothing self-hosted)".
- tokens: `font-weight` medium 400 and semibold 700 ("Arial has only regular and bold").

**Options.** All three adopt the Open Sans titles (decided by Q-C).
- **a)** Open Sans 800 only for the rail titles and the splash signature, self-hosted as one Latin-subset woff2. The body stays Arial 15.
  Costs:
  - one small file in the initial bundle (`check-initial`);
  - `web/CLAUDE.md` changes its "nothing self-hosted";
  - a licence notice goes in the repo;
  - weight 650 has no Arial face, so it renders as bold (700).
- **b)** As a, and the body moves to V231's system stack at the rendered size.
  - It matches V231 on each OS: Segoe UI on Windows, SF on Mac.
  - The same screen then looks different on the client's machines and in our e2e shots.
  - It reverses the user's Arial choice of 2026-12-07.
- **c)** Open Sans for all text (titles 800, body 400/600). It is not V231 either (its body is the system stack) and needs 2–3 more font
  files.

**Recommendation: a.** The user chose Arial 15 a day ago knowing that V136's shell rendered the system stack. V231 changed the titles,
not the body. The title size should be a fixed 15 px token (V231's value at 1280), not a fluid clamp.

**What it changes**
- New ADR (typography part).
- `.claude/skills/design-system/references/tokens.json`: a `font-family.display` token.
- `foundations.md`.
- `web/projects/ui/src/lib/sidenav.ts`: the group heading style.
- `web/CLAUDE.md`: the "Decided" line.
- `angular.json` assets.

**Licence note.** V231's copy cites Apache 2.0 (L29186–29198), and current upstream Open Sans releases are SIL OFL 1.1. Both allow
self-hosting with the notice. Confirm which release we ship.

---

## 1c. The navy rail footer

**V231**
- `#app > .rail > .rail-pie` (L12923–12938):
  - background `--astra-inventario-azul` `#103759`, set in `:root` (L27425–27427), so it applies on every screen;
  - white text; top border `#47647a`;
  - an outlined button with border `#8ca6b7`, hover `#19496e`, active `#0b2942`, and a white focus outline.
- Content (L8486–8489): the user's name, their role and "Cerrar sesión".

**Ours**
- The footer is `background: var(--bg-surface)`, which is white (`web/projects/ui/src/lib/sidenav.ts` L311–315).
- Content (`shell-layout.html`): name, profile, "Cambiar contraseña", "Cerrar sesión" and the version.

**Options.** Both adopt the navy footer (decided by Q-C).
- **a)** A navy footer with our content (name, profile, change password, sign out, version), plus the theme toggle (1f). Costs: new
  `nav-footer-*` tokens and their contrast pairs. White on `#103759` is 12.3:1.
- **b)** A navy footer with V231's content only. Then the password change, which only the person may do (BR-AUTH-006), needs another home.

**Recommendation: a.** Same look, and nothing we built loses its place.

**What it changes**
- `tokens.json`: light and dark values.
- `contrast-check.py` pairs.
- `sidenav.ts` `.footer`.
- `shell-layout.html` / `.scss`.

---

## 1d. Full-screen workspaces vs routed pages with the rail

**V231**
- The boards `#ex214` hide the rail (L28585–28588). Their header carries "Imprimir / PDF" and "Menú principal", which goes to the splash
  (L28966–28974).
- Cuentas por cobrar `#ar207` is a fixed overlay over everything, with "← Regresar al ERP" (L27983, L28512).
- Ajustes `#ajustes177` hides every other element of the page (L27432–27434).
- The POS (`#bba38`, L19094–19102) and V136's look-B apps (Compras, Tesorería, Inventarios, Precios) stay full screen.

**Ours**
- ADR-0020 kept "the permission-filtered menu, routed pages". Look B: "module workspaces were declined (the pages stay routed)".
- Every page is a child of `ShellLayout` (`app.routes.ts`).

**Options.** The boards are full screen in all three (decided by Q-C), and every full-screen page stays a **route**, never an overlay:
deep links, the back button, guards and focus all work as they do now.
- **a)** Only the boards are full screen: a second parent route beside `ShellLayout`, with no rail or topbar and with "Menú principal"
  back to the splash. All other pages keep the rail.
- **b)** The boards, Cuentas por cobrar and Ajustes (V231's three new workspaces) are full screen. Those modules then need in-page
  navigation (tabs) to replace their rail entries.
- **c)** Every V231 workspace is full screen, including Compras, Tesorería, Inventarios, Precios and the POS. This reverses ADR-0020's "workspaces
  declined" outright, and every module needs its own sub-navigation. It is the largest rework.

**Recommendation: a now.** Take b module by module when rounds 5 and 6 design Cuentas por cobrar and Ajustes. That keeps the shell
change to one layout.

**What it changes**
- `app.routes.ts`: one new parent route, a single edit to the shell.
- A board layout component.
- ADR-0020's "routed pages" sentence: amended, not dropped.

---

## 1e. Orange inside the boards

**V231** `#ex214 --warm:#f2a249` (L28589) is used for:
- the 3 px rule under the navy header (L28591);
- the "Menú principal" button, filled orange with text `#173349` (L28599);
- the focus outline `#bc6316` (L28596).

The board's loss bars are red `#a64538`, not orange (L28656).

**Ours**
- ADR-0020: "Orange is not part of the palette."
- The one orange token is `chart-negative` `#EB6834`, the loss arm of diverging bars (tokens.json, line 59).

**Options**
- **a)** A scoped token `board-accent` `#F2A249`, only for the boards' header rule and their "Menú principal" button. It is never an
  action colour elsewhere and never a status. Contrast: `#173349` on it is 6.25:1, and it reaches 5.9:1 against the navy header.
- **b)** The rule only. The button keeps our secondary style.
- **c)** No orange.

**Recommendation: a.** It is V231's look, confined to one frame.
- The focus ring stays our `focus-ring` token: V231's `#bc6316` is 4.26:1 on white, which is fine for a ring but adds a second ring
  colour.
- The boards' charts should then draw losses in a non-orange red, so a loss never echoes the frame's accent. That is a change to
  `chart-negative` on the boards only, or for every chart (say which).

**What it changes**
- `tokens.json` (light and dark).
- `foundations.md` (meaning of the token).
- The charts amendment of ADR-0008, if `chart-negative` changes.

---

## 1f. Our dark theme (V231 has none)

**V231**
- No dark mode anywhere: no `prefers-color-scheme` and no theme attribute.
- The splash is dark by design (L29208). The boards are light `#f1f5f7`.
- There is no topbar at all.

**Ours**
- ADR-0008: "light and dark from day one".
- ADR-0020: "Kept although V136 lacks them: the dark theme …, the topbar".
- The toggle sits in the topbar (`shell-layout.html`).

**Options**
- **a)** Keep dark. The toggle moves to the navy footer (1c), and the topbar goes (a menu button stays at narrow widths). The full-screen
  boards follow the chosen theme with no toggle of their own. Every new V231 token needs a dark value and a contrast pair.
- **b)** Keep dark and keep the topbar on routed pages. This is one more departure from V231's chrome.
- **c)** Drop the dark theme. That amends ADR-0008 and removes about half of `tokens.json`, the toggle and the dark checks, so each later
  screen is cheaper.

**Recommendation: a.** It is already built and tested, and the splash reads the same in both themes.

**What it changes**
- `shell-layout.html` (topbar, toggle).
- `tokens.json` dark values for the new tokens.
- ADR-0008 untouched.

---

## 1g. The menu: 15 groups, the new "Cuentas por cobrar", renamed and new entries, and our entries with no V231 slot

**V231 (final menu).** The base is `MENU22` (L14399–14414), and later patches change it:
- Configuración de proveedores is removed, Maestro de proveedores moves first, and "Aprobación de proveedores" becomes "Solicitudes y
  autorizaciones" (L27147).
- "Base única SAT/FEL" is added first in Finanzas (L14671) and opens the central DTE base (L25978).
- "Tipo de Cambio · Banguat" is added (L15323).
- "Dimensiones" is added (L18276).
- "Facturación Tienda · POS" is added after Facturación y Ventas (L19774–19782).

The 15 groups:
1. Dashboards (Inicio ejecutivo, Panel, Junta, Gerencia, **Rentabilidad por línea de negocio**).
2. Finanzas y Contabilidad.
3. Cuentas por pagar.
4. Compras.
5. Ventas y Facturación (Facturación y Ventas, POS, Cotizaciones, Notas).
6. **Cuentas por cobrar** (new, L14405): Maestro de clientes, Saldos y vencimientos, Solicitudes y autorizaciones, **Descuentos por
   segmento**.
7. Tesorería (Posición bancaria, Conciliación, Flujo de caja).
8. Inventarios (with **Ajustes de inventario**, L14407).
9. Fijación de precios (5 entries, L14408).
10. Activos Fijos.
11. Nómina.
12. Integraciones.
13. Reportería (Resultado por Línea de Negocio now opens the matrix: `VISTAS.resultBL=VISTAS.rentabilidadClientes`, L28991).
14. Auditoría y Control.
15. Configuración.

**Ours**
- `RAIL_GROUP_IDS` is closed at 14 (`web/projects/core/src/lib/access/menu.ts` L31–47).
- `RAIL` follows V136 (`rail.ts` L28–123): customers, receivables and their approvals sit in `sales`.
- ADR-0020: "The menu follows V136's groups, order and labels."
- Our built entries with no V231 slot:
  - Partidas (`journal-register`);
  - Pagos a proveedores, Facturas de proveedor;
  - Cobros;
  - Caja, Sesiones de caja;
  - Movimientos bancarios, Liquidaciones de tarjetas;
  - Clases y familias;
  - Series de numeración;
  - Cambios de precio (`price-changes`, group `sales`).

  Each of these lives inside a V231 workspace (Compras, Tesorería, the POS "Caja y cierre" tab, the pricing tabs).

**Options**
- **a)** Adopt the 15 groups, their order and labels; V231's new entries show as "Próximamente" until their rounds; our 11 extras stay at
  the end of the nearest V231 group, and Cobros moves to Cuentas por cobrar. Every built screen stays one click away, but the rail is
  longer than V231's.
- **b)** As a, but our extras leave the rail and are reached from a parent page. Examples:
  - Partidas from Libro diario;
  - Pagos and Facturas from Saldos y vencimientos;
  - Caja and Sesiones from the POS;
  - Movimientos and Liquidaciones from Posición bancaria;
  - Clases y familias from Artículos;
  - Series from Configuración;
  - Cambios de precio from Bitácora de precios.

  The rail then matches V231, but each parent page needs those links first, or the screens become unreachable.
- **c)** Do a now, and b module by module as each workspace is reworked.

**Recommendation: c.**
- Labels that depend on a later round stay as they are until it is answered: Rentabilidad por línea (round 7), Descuentos por segmento
  (round 5), Ajustes (round 6), the pricing group's 5 entries (round 4), the scope of Base única (round 3).
- The renames with no scope question are taken now: Solicitudes y autorizaciones, Maestro first, Base única SAT/FEL.

**What it changes**
- `menu.ts` `RAIL_GROUP_IDS`: adds `receivables`.
- `rail.ts`: `RAIL`, `COMING_SOON`, and the header comment that cites V136.
- `rail.spec.ts`.
- The areas' `*.menu.ts`: `group` for the moved entries.
- The i18n labels: `web`, `sales`, `partners`, `integrations`.
- ADR-0020's menu sentence.
- The demo manual's menu paths.

---

## 1h. The pricing group filtered by profile vs our permission-filtered menu

**V231**
- The pricing group is built only with `PRICE67.allowed` (L14417).
- `canSee` requires profile ADMIN, FIN_GER or CONTADOR (and the company EMPRESA). "Modificar precios" requires `canEdit`, that is ADMIN or
  FIN_GER (L24393–24396).
- The check is on the profile name, not on a permission.

**Ours**
- The rail shows an entry only for "its permission and every one of `alsoRequires`" (`rail.ts` `buildRail`, L148–153).
- BR-APR-005 (Confirmed): "Access is granted through profiles of fine-grained permissions".
- The pricing entries need `product.read`, and Márgenes also needs `stock_cost.read` (`inventory.menu.ts` L24–48).
- `product.read` is held by COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, FIN_GER, AUDITOR, VENTAS_AUX and CAJERO (`PERMISSIONS.md`).

**Options**
- **a)** Keep filtering by permission, with codes chosen so the audience matches V231:
  - the group's entries need `stock_cost.read` (CONTADOR, FIN_GER, LOG_GER, AUDITOR, ADMIN);
  - "Modificar precios" needs `sale_price.update` (FIN_GER, ADMIN).

  LOG_GER and AUDITOR also see the group, which V231 does not allow. Sellers and cashiers lose "Listas de precios" from the menu; they
  still see prices in the sale form and the counter.
- **b)** Filter by profile name, as V231 does. This breaks BR-APR-005 and slice 23b's company-built profiles.
- **c)** Keep it as it is (`product.read`). Sellers and cashiers keep the price list page, which V231 hides from them.

**Recommendation: a.** It gives V231's audience through the permission model we already have. Server-side authorisation is unchanged:
this is the menu only.

**What it changes**
- `areas/inventory/src/inventory.menu.ts`: the permissions on the pricing entries.
- e2e for the menu per profile.
- `PERMISSIONS.md`: no new code.

---

**Answer template:** `1a _ · 1b _ · 1c _ · 1d _ · 1e _ (+ chart-negative: boards only / all) · 1f _ · 1g _ · 1h _`
