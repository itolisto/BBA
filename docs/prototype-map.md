# Prototype map: ASTRA V52

`docs/prototype/ASTRA_V52_CAJONES_LATERALES_CORREGIDOS.html`: frozen, 1.9 MB, ~12.5k lines, single offline HTML. Line numbers below are approximate (from the V52 inventory); confirm with the `prototype-scout` agent before citing one in a rule or use case.

## How it is built

- About 50 numbered IIFE patches (`<script id="bba-vNN-...">`). Each saves the previous global (`construirMenu`, `ir`, `entrar`, `persistCore`, `entSave`, `VISTAS.x`) and wraps or replaces it. **The last definition wins.** `construirMenu` is redefined ~20 times.
- MutationObservers (L7147, 8160, 8343, 10091, 11018, 11113) re-inject menu links after re-renders; many patches add a `setTimeout` re-render.
- Screens are functions in the global `VISTAS` registry; `ir(view)` (L1392) renders one in `#lienzo`. Final menu: `MENU22` (L6368).
- No CDNs and no base64 assets. `XLSX` is called for SAT Excel import (L7874) but never loaded, so that path errors. Printing uses `window.print` and pop-ups.

## State

- `S` (L653): users, products, clients, suppliers, stock (key `prod:suc`), kardex, entries (`partidas`), sales, purchases, expenses, collections, quotes, transfers, audit log, cash, periods, counters; later `pagosProveedores`, `ordenesCompra`.
- `ENT` (L2558): companies, regions, agencies, branches, cost/profit centers, budgets, report templates, assets, employees, payroll, members/loans, approvals, FEL, settings.
- localStorage: `BBA_CORE_ENTERPRISE`, `BBA_CORE_CORESTATE`, `BBA_CORE_ASTRA_V41_OFICIAL_ESTADO`, `bba28_users`, `bba_core_fx_rates_v32`, and demo-seed markers.
- Chart of accounts: JSON block `astraNomenclaturaOficialV41` (L11235). Port only this; the 4-digit legacy codes (L575) are dead.

## Quirks to remember when porting

- Demo "today" differs per patch (2026-03-15 vs 2026-09-05); fiscal year is hard-coded `ANIO=2026`.
- Plaintext demo credentials in the HTML and localStorage. Never copy them.
- Many views are defined several times; read the highest-line definition.

## Side drawers ("cajones laterales")

Right-hand panel of the chart of accounts (`#a41Side`, `renderSide41` L11520): one drawer per family (Catálogo, Activo, Pasivo, Patrimonio, Ingresos, Costos, Gastos) with account counts and posting-account counts. V52 is a CSS-only fix of those drawers (L12513). The same three-zone layout (record card, tree, drawers) is reused in Dimensiones (L10366).

## Design tokens

The prototype has no design system (72 style blocks, 1,910 hex colours). What it contains, what we keep and what was dropped: `.claude/skills/design-system/references/prototype-audit.md`. The new system: `.claude/skills/design-system/` (ADR-0008).
