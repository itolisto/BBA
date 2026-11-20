# Review: the prototype against what is built (2026-11-20)

**Why.** The question was whether the database schema, the backend and the web implement the whole prototype correctly. Nothing had compared the frozen file with the use cases since each slice was designed: the gate (`scripts/verify.sh`) ties a use case to its endpoint and tests, and the `db-reviewer` reads SQL, but neither opens the prototype.

**How.** Eight `prototype-scout` runs inventoried the frozen file without being told what to expect: the final menu, sign-in and users, the chart of accounts, periods and numbering, journal entries, the three books, the four statements, the audit log and the home. Every prototype line this record cites was then re-read in the file by the reviewer; line numbers are from that reading. Nothing was run in a browser: where a conclusion depends on the order in which patches execute, the text says so. Our side was read from the live schema (migration `20261119110000`), `backend/openapi.json`, the use cases and the web's routes and catalogues. The chart of accounts was compared mechanically, account by account.

Each difference got one label: **same**; **deliberate and recorded** (a use case, rule or ADR says so); **dropped with no record**; **not built**; **defect**. Only the last three are findings. How a screen looks is out of scope (ADR-0008 replaced the prototype's styles).

Result in one line: **what is built follows the prototype where it says it does, and no defect was found; but it is 9 of the prototype's 55 screens, and inside those 9, one piece promised for later was never delivered (P1) and seven were left out without a record, the largest being the reference of a manual entry (P2).**

The gate (`scripts/verify.sh --e2e`, 2026-11-20) failed on its first run and passed on the second, after one fix to a spec helper. `loadAll` in `web/e2e/fin.reports.spec.ts` asked for the "Cargar más" button before the first page had arrived and, when the answer was slow, stopped at page one. The product was right (the entry was in the book, on a later page); the helper now waits for the first page. On the passing run 42 browser specs passed and one was skipped (opening the next year, which is already opened on the local stack). The backend's Gradle tasks were all up to date, so its tests were not executed again: their inputs have not changed since the run of 2026-11-19.

## Coverage

The final menu is `MENU22` (L6368-6381) plus the links later patches insert: 60 links to 55 distinct screens in 12 groups. Three more screens are reached from buttons (Facturación Masiva, Configuración de Clientes, Aprobación de Clientes). The patches that would add their links look for a group titled "Ventas y Clientes" (L6977, L8689), which a later patch renames to "Ventas y Facturación" (L11096), so by reading the code the links are not added; this was not run.

| Group | Screens | Built |
|---|---|---|
| Dashboards (5) | Inicio Ejecutivo, Panel de Control, Junta Directiva, Gerencia, Rentabilidad por Cliente | 0. Our home shows the session only |
| Finanzas y Contabilidad (12) | **Partida de Diario, Libro Diario, Mayor General, Balance General, Estado de Resultados, Balance de Comprobación, Cambios en el Patrimonio, Plan de Cuentas, Períodos Contables**; Partidas Masivas SAT/FEL, Tipo de Cambio Banguat, Dimensiones y Centros de Costo | 9 |
| Socios de Negocio (4) | Proveedores, Configuración de Proveedores, Aprobación de Proveedores, Plan de Autorización | 0 |
| Compras (5) | Órdenes de Compra, Facturas de Proveedor, Cuentas por Pagar, Retenciones ISR, Gastos y Servicios | 0 |
| Ventas y Facturación (6) | Facturación y Ventas, Facturación Tienda POS, Cotizaciones, Clientes, Cuentas por Cobrar, Notas de Crédito / Débito | 0 |
| Tesorería y Bancos (3) | Caja y Bancos, Conciliación Bancaria, Flujo de Efectivo | 0 |
| Inventarios y Activos (6) | Artículos / Productos, Existencias, Libro de Inventarios, Traslados, Activos Fijos, Libro de Activos Fijos | 0 |
| Nómina y Operación (1) | Nómina y Operación de Guardias | 0 |
| Integraciones (2) | Centro de Integraciones, SAT / FEL / DTE | 0 |
| Reportería (10, five repeat Finanzas) | Centro de Reportería, Libro de Compras, Libro de Ventas, Resultado por Región, Resultado por Línea de Negocio | 0 new |
| Auditoría y Control (2) | Centro de Control, Bitácora de Auditoría | 0 |
| Configuración (4) | Usuarios y Perfiles, Planes de Autorización, Organización y Centros, Configuración y Respaldos | 0 |

Screens we have that the prototype's final menu does not: the entries register with its detail and the void action (the prototype's list `VISTAS.partidas` L2157 exists, no link reaches it, and it has no manual void), the list of number series (the prototype shows its counters nowhere) and the company chooser at sign-in.

By use-case prefix: 7 of 23 have code (UC-AUTH for sign-in and the session only, UC-COA, UC-PER, UC-JRN, UC-NUM, UC-FIN; `audit` writes events and has no use case of its own yet). The other 16 have no use case, table, endpoint or screen. What they do have: an empty Gradle module each, 118 written rules between them and the tax rules (116 Draft), and permission codes in the registry that grant nothing until a module declares them.

## What is built, module by module

### Sign-in and session (UC-AUTH-001..004)

- **Same:** one refusal message for an unknown user, an inactive one and a wrong password (L6900; BR-AUTH-004); the rail shows the user, the profile and the sign-out; the eight profiles of `PROFILES27` (L6769-6776) with their permissions under the names of `PERMISSIONS.md`.
- **Deliberate, recorded** (`UseCase-AUTH.md:112, 437, 517`): only the email signs in (the prototype also takes the code or the name, L6897); hashed passwords; a lock after five failures; a session that expires and survives a reload; sign-in, its failures and sign-out are audited (the prototype's winning code logs none of them); no fallback to `ADMIN` when a profile is missing (L6800); the menu shows only what the profile may open (the prototype shows all 60 links to everybody and checks inside some screens).
- **Not built, recorded:** administration of users and profiles (the prototype's "Usuarios y Perfiles", L6817: create, edit, deactivate, profile, default branch), password change and reset. Users exist only through `db/seeds/`.
- No finding.

### Chart of accounts (UC-COA-001..004)

- **Same:** the catalogue itself. All 364 accounts of `astraNomenclaturaOficialV41` (L11235) match the seed field by field (code, name, role, status, parent, and the four source fields); the only five differences are the ones `db/seeds/README.md` lists (four names with an encoding error, one parent). The live database holds 124, 56, 20, 57, 27 and 80 accounts per family with 86, 35, 7, 41, 11 and 71 posting ones, as the prototype does. Also the same: seven drawers with their counts, the tree with expand and collapse, the search inside a drawer, the "Auto" and "Baja" marks, "N sub.", the card's identification, "Cuenta presupuestable" and the three "Exigir" settings, editable only on a posting account.
- **Deliberate, recorded:** the counts are shown (V52 hides them, L12544); saving needs a permission, is audited and refuses a stale card; the search ignores accents; opening the chart writes nothing (the prototype can empty its transactional data there, L11415-11428). The prototype stores the three "Exigir" settings and nothing ever reads them when posting; here an account that requires a dimension is refused until lines can carry one (BR-JRN-009).
- **Not built, recorded:** "+ Nueva subcuenta" (L11717, `createAccount41` L11728), the annual budget amount, the default branch, cost centre, business line and project of an account, the account's nature, and the map of system accounts `MAP41` (L11377: cash, bank, receivables, IVA, inventory, suppliers, sales, returns, cost of sales) that every automatic posting reads.
- Findings: P1, P4, P5.

### Periods (UC-PER-001..004)

- **Same:** twelve months per year, open or closed; close; reopen with a required motive; both logged as critical (L2340, L2354); a closed period refuses an entry and a reversal (L2849); no year-end closing entry (the prototype has none: no code produces a `CI` entry).
- **Deliberate, recorded:** a year is opened by an action and a date with no period is refused, where the prototype creates the month on first use (L2838-2842; still "to confirm" in `UseCase-PER.md`); a confirmation before closing; separate permissions; one year per screen.
- **Not built, recorded:** the number of entries of each period (column "Partidas", L2913) and the approval plan for a close (UC-APR).
- No finding.

### Journal entries (UC-JRN-001..004)

- **Same:** every check of the engine (L2848-2854): posting accounts only, one side per line, two lines at least, debits equal to credits to the cent, an open period. The number `TIPO-AAAA-NNNNNN` per type and year. A void is a new `AJ` entry on the original's date with the sides swapped, and the original stays, marked with its reason and linked both ways (L758-774). The concept falls back to the first line's description (L9008). The screen shows the difference and enables the save only when the entry balances.
- **Deliberate, recorded** (`UseCase-JRN.md:21-27, 84, 327, 422, 483`): a counter row instead of counting entries; a line with no amount is refused instead of dropped; an inactive account is refused; permission, idempotency key and audit; a manual void with a reason (the prototype voids only through a sale); the register's filters and pages.
- **Not built, recorded:** dimensions on a line (cost centre, business line, project) and the branch of the entry (L9016); the choice of entry type among the 18 of `LEDGER_DOCS` (L2773-2792), so a manual entry is always `DI` and opening balances would be posted as `DI`, not `AP`; drafts and approvals; the partner of an entry.
- Finding: P2. Record to correct: D3.

### Number series (UC-NUM-001)

The prototype has no screen for its counters. Its journal numbers restart per type and year, as here. Its other documents are `PREFIJO-NNNNNN` with no year (L705-708); here every type restarts each year (user decision, 2026-11-18). No finding.

### Books (UC-FIN-001..003)

- **Same:** which entries count: posted and voided, so an original and its reversal net to zero (L12096, BR-FIN-001), on posting accounts only. Trial balance: the seven columns, levels 1 to 6 with 4 as default, a row only for an account with something to show, deeper accounts added into their ancestor, the three equalities (L12219-12237). General ledger: the columns, "Saldo anterior", a signed running balance with debit positive, the closing (L12267-12290). Journal book: each entry with its lines (L12239-12266).
- **Deliberate, recorded:** income, cost and expense accounts open each year at zero (BR-FIN-007, confirmed; the prototype sums everything since 1900, L12220, L12268); whole months for the trial balance; pages by cursor instead of folios of 28 rows (L12240); 366 days per request; CSV download (the prototype only prints); voided entries and reversals are marked (the prototype shows them unmarked).
- **Recorded, not confirmed by the user yet:** one account per general-ledger request, where the prototype offers "Todas las cuentas" (L12333); the order inside a day (P7).
- **Not built, recorded:** folios and the legal format; the sales and purchases registers that the same prototype screen offers ("REGISTRO DE VENTAS", "REGISTRO DE COMPRAS", L12292, L12309; BR-REP-002).
- Finding: P6.
- One small difference with the same totals: at level 5 the account `113020201` shows as itself; the prototype adds it into `11302`, because its level-5 ancestor is not in the catalogue.

### Statements (UC-FIN-004..006)

- **Same:** the income statement's arithmetic and subtotals are the prototype's `finance()` (L12109-12122): gross sales with the discount accounts `4110105` and `4110205` apart, net sales, cost of sales (5), gross profit, operating expenses (6 without `6130101` and `6130102`), operating result, other income, financial income (`6130102`) and expenses (`6130101`), result before ISR, and no ISR computed. The rows inside those subtotals are not the prototype's (P9). The balance sheet has the prototype's five groups (11; 12 and 13; 21; 22 and 23; 3; L12196), the result of the year on its own line, both totals and the difference. Changes in equity has its four rows: opening, direct movements, result of the period, closing (L3826-3827).
- **Deliberate, recorded:** whole months and month ends; the result of earlier years is a line of equity, where the prototype leaves it as an unexplained difference; the comparison with the year before (L12160, L12191) and the cash flow statement (L3829) are left to UC-REP.
- Findings: P3, P8, P9.
- Nothing to port as it is: the prototype's cash flow reads four legacy 6-digit cash accounts (L3833) that the V41 catalogue does not have, so with the official chart it shows zeros (open conflict #1, BR-TRE-001).

### Audit events of the built flows

| Flow | Prototype | Here |
|---|---|---|
| Sign-in | Nothing on the form's path (`login28` L6900) | `auth.sign_in`, `auth.sign_in_failed`, `auth.sign_in_locked` |
| Sign-out | Nothing (`window.salir` L5472) | `auth.sign_out` |
| Save an account's settings | Nothing (L11622-11655) | `account.update`, with before and after |
| Open a year | Nothing (L2914) | `fiscal_year.open` |
| Close, reopen a period | `PERIODO_CERRADO`, `PERIODO_REABIERTO`, CRITICO (L2340, L2354) | `period.close`, `period.reopen`, `CRITICAL` |
| Post a manual entry | Nothing from the form the menu opens (L9008); `PARTIDA_CONTABILIZADA`, INFO, from the page form no link reaches (L7457) | `journal_entry.post`, INFO |
| Void an entry | No manual void; voiding a sale is `VENTA_ANULADA`, CRITICO (L1040) | `journal_entry.void`, INFO (an open point of UC-JRN) |
| Download a report | No download | `report.export` |

Every event here also carries the entity, the actor, the address and the trace id; the prototype stores a date, a user code, a code, a text and a severity (L710). Nobody can read our events yet: the audit log screen is UC-AUD.

## Findings

| # | Severity | Kind | Finding | Where | What it takes |
|---|---|---|---|---|---|
| P1 | MEDIUM | Promised, not delivered | The account card and the tree show no balance and no count of entries, and have no way to the ledger, the journal book or the trial balance. The prototype has all five: "Saldo" and "Partidas registradas" on the card (L11672), a balance on each row (L11563-11573), "Ver Mayor" and "Libro Diario" (L11705), "Balance de Comprobación" (L11717). | `backend/usecase/UseCase-COA.md:12` says they "arrive with UC-JRN". The journal and the books exist since 2026-11-19 and the card was not revisited: `web/projects/areas/ledger/src/chart/`, `AccountResponse` | The three links are one URL each (`/reportes/libro-mayor?cuenta=<id>`). The balance needs a decision: read it from the stored balances through `reporting` (then `report.read` decides who sees it) or return it with the account |
| P2 | MEDIUM | Dropped, no record | A manual entry cannot carry a reference. The prototype has the field "Referencia" (L9016), stores it (L9008, L2853) and prints it in the journal book ("Referencia …", L12239-12266). | `journal_entry.reference` exists but `journal_entry_reversal_ck` (`db/migrations/V20261117110300__jrn_journal_entry.sql:54`) forces it empty unless the entry is a reversal; UC-JRN-001 has no such field and `UseCase-JRN.md:84` does not list it among the differences | A decision. If kept: the use case first, a migration that relaxes the check, the field on the screen, the book and the CSV |
| P3 | LOW | Dropped, no record | The balance sheet has no presentation level. In the prototype "Nivel de presentación" 1 to 6 (default 4) applies to it (L12197, L12200, L12332). | Fixed at level 3: `Statements.kt:331`; the endpoint takes only `asOf`; `UseCase-FIN.md:470` does not list it | A `level` parameter like the trial balance's, or a line in the use case saying it was left out |
| P4 | LOW | Dropped, no record | The catalogue's own note on an account is stored and never shown. The prototype shows "Observación del catálogo: …" on the card (L11701) and a mark on the row (L11562-11569). Three accounts have one. | `account.source_note` is loaded by the seed and is not in `AccountResponse` | One field in the response and one line on the card |
| P5 | LOW | Dropped, no record | The prototype's default account rules were not carried over, and nothing says so. `META41` (L11378-11382) gives six accounts a default cost centre and business line, and turns on "exigir centro de costo" and "exigir línea de negocio" for `411010101` (Ventas) and `511010101` (Costo de ventas). | Every account starts with the settings off (0 of 728 rows set); `db/seeds/README.md` lists what was changed and left, without this | Leaving them off is right today, because BR-JRN-009 would make sales and cost of sales impossible to post to. Record it in the seeds README and bring the rules back with UC-DIM |
| P6 | LOW | Dropped, no record | The journal book shows no sums per entry. The prototype closes each entry with "SUMAS IGUALES · n" (L12256). | `web/projects/areas/reporting/src/journal-book/journal-book-page.html`: totals of the range only. The entry's total is already in the answer | A row per entry on screen and in print |
| P7 | DECISION | Recorded, not confirmed | Order inside a day. The prototype orders the books by date and then by creation (L12103). Here it is date and then number. A reversal always carries the date of the entry it reverses and `AJ-` sorts before `DI-`, so in the journal book and the general ledger every reversal is listed before the entry it reverses. When more modules post their own types, a day will read grouped by type (`AJ`, `CO`, `DI`, `EG`, `VE`) instead of in the order things happened. | `UseCase-FIN.md` (one of the points "to confirm"); indexes `journal_entry_register_idx` and `journal_entry_line_account_book_idx` | Changing it means new sort keys and cursors: cheaper now than after more modules post |
| P8 | LOW | Dropped, no record | Changes in equity has no filter by dimension. The prototype filters it by company, region, agency, branch, cost centre and business line, and the filters change the figures (L3823, L3689-3692). | `UseCase-FIN.md`, "Not written yet", does not mention it | Needs UC-DIM and dimensions on lines first; add the line to the use case now |
| P9 | LOW | Dropped, no record | The income statement does not have the prototype's rows inside each subtotal: goods apart from services ("Ventas de bienes y productos", "Ingresos por servicios y arrendamientos"), the costs of products, of services and other costs, and "Gastos de operación (612)" apart from "Otros gastos clasificados en 6" (`resultRows`, L12162-12179). Here each section lists its accounts at level 5 (seven digits), so the split can be read from the codes but has no row or sum of its own. | `Statements.kt:330` (`INCOME_DETAIL_LEVEL`); `UseCase-FIN.md:383` lists only "whole months" and the way the result is computed | A decision for the accountant along with BR-FIN-004: named rows as in the prototype, or accounts as now |

Not findings, because they are recorded and wait for another module: creating a sub-account, the entry type, the partner and the dimensions of an entry, the count of entries per period, the comparison with the year before, the cash flow statement, the sales and purchases registers, folios.

## Records that drifted

No behaviour is wrong in any of these; the text is.

| # | Where | What it says | What is true |
|---|---|---|---|
| D1 | `backend/usecase/UseCase-COA.md:12` | The balance, the count and the two links "arrive with UC-JRN" | UC-JRN and UC-FIN are built and they did not arrive (P1) |
| D2 | `backend/usecase/UseCase-COA.md:12` | The prototype's balance "includes voided entries; that is a defect and will not be ported" | BR-FIN-001 and every book and statement count a voided entry and its reversal, which net to zero. A balance that left out the voided entry and kept its reversal would be wrong |
| D3 | `backend/usecase/UseCase-JRN.md:16` | A partner on a line is "not in the winning prototype code for entries" | It is: the form the menu opens passes the partner (L9008) and the engine stores it on the entry and on each line (L2851, L2853). Line 84 of the same file has it right ("not in this slice") |
| D4 | `backend/usecase/UseCase-COA.md:14`, `backend/rules/BR-COA.md:50` | Which classification the statements use is "decided with UC-FIN" / "undecided (UC-FIN)" | UC-FIN decided it: sections by code prefix (BR-FIN-004..006). The account's nature (BR-COA-003) is still not on the card |
| D5 | `backend/usecase/UseCase-AUTH.md:590` | The purge jobs are "not built yet" | Built on 2026-11-18 (`backend/modules/auth/.../Housekeeping.kt`) |
| D6 | `backend/usecase/UseCase-PER.md:12` | Checks before a close "belong with UC-FIN and UC-APR" | UC-FIN is built without them; they wait for UC-APR alone or for a decision |
| D7 | `backend/usecase/README.md:74` | "the books are UC-REP" | The journal book and the general ledger are UC-FIN-002 and UC-FIN-003 |
| D8 | `web/projects/areas/ledger/i18n/es.json:185` | The entries register calls itself "Libro diario del ejercicio" | The journal book is now its own screen under Reportes |
| D9 | `backend/rules/BR-AUD.md` (BR-AUD-003) | "Enforced by: none yet" | The six conditions the prototype's `audit()` reports (L12124) cannot exist here: the database refuses each at write time (unique number, the two-line and balance check at commit, the posting-account guard, the amount and one-side checks). That is also why the prototype's "Validación de movimientos" box over each report (L12338-12340) has no counterpart |
| D10 | `docs/prototype-map.md` | Lists key screens only, and `VISTAS.partidas` without saying no link reaches it | The full menu is in "Coverage" above; the map should carry it |

## Schema

Seventeen tables, all of the seven built prefixes. Every tenant table has row-level security enabled and forced with one policy; the three tables outside it (`auth_identity`, `auth_membership`, `auth_sign_in_throttle`) are the platform-level sign-in data of ADR-0004. No table exists for any of the other 16 prefixes.

### The prototype's records against our columns

| Prototype record | Table | Carried | Not carried, and where it belongs |
|---|---|---|---|
| Account: `codigo`, `nombre`, `tipoFuente`, `rol`, `centro`, `moneda`, `estatus`, `pagina`, `padre`, `observacion` | `account` | All ten, 364 of 364 rows equal | Nothing |
| Account, derived: `tipo`, `naturaleza`, `nivel` | `account.level`, `account.family` (generated) | Level and family | Nature (BR-COA-003, Draft). The prototype makes 17 contra-asset accounts creditor (`12101018*`, `12101019*`, `12102018*`, `112010199`) |
| Account rules: default cost centre, business line, branch and project; three "exigir" | `account.require_*` | The three "exigir" | The four defaults (UC-DIM) |
| Account budget: flag, amount, year | `account.budgetable` | The flag | Amount and year (budgets, UC-REP) |
| Account created by the tenant (`fuente` `ASTRA-USUARIO-V41`) | none | Nothing | Creating accounts will need a way to tell an official account from a tenant's own |
| Period: `num`, `nombre`, `ini`, `fin`, `estado`, `year` | `accounting_period` | All, plus who closed it and when | Nothing |
| Entry: `numero`, `fecha`, `concepto`, `tipo`, `periodo`, `debe`, `haber`, `estado`, `origen`, `referencia`, `autor`, `motivo`, `reversaDe`, `reversaId`, `dim`, `partner`, `createdAt` | `journal_entry` | Number, date, concept, type, period, total, status, origin, author, void reason, both reversal links, creation time | `referencia` of a manual entry (P2); `dim` (the company does not apply: one company per tenant; the branch is UC-DIM); `partner` |
| Line: `cuenta`, `nombre`, `desc`, `debe`, `haber`, `dim`, `partner` | `journal_entry_line` | Account, description, debit, credit | `dim` (cost centre, business line, project), `partner` |
| Counters `S.correlativos[tipo]` | `number_sequence` | Per type and year | Nothing |
| Log entry: `fecha`, `usuario`, `evento`, `desc`, `sev` | `audit_event` | All, as structured fields | Nothing |
| User: `code`, `name`, `email`, `profile`, `active`, `defaultBranch` | `app_user`, `auth_identity` | Name, email, profile, active | `code` (deliberate: the email signs in); `defaultBranch` (UC-DIM) |
| Profile: `name`, `area`, `level`, permissions | `profile`, `profile_permission` | Code, name, permissions | `area` and `level`, which the prototype's users table shows (L6810). Display only |

### What the next modules will ask of the ledger tables

These are costs to know about, not defects.

1. **Dimensions.** Adding nullable columns for cost centre, business line, project and branch to `journal_entry_line` needs no backfill: old lines had none. But `account_period_balance` is keyed by tenant, period and account, so a statement filtered by a dimension (P8, "Resultado por Región", "Resultado por Línea de Negocio") cannot be answered from it. It will need a second stored balance or a sum over lines.
2. **Other modules posting.** `journal_entry.type` accepts `DI` and `AJ` and `origin` accepts `MANUAL` and `REVERSAL`: each module that posts adds values by migration. `journal_entry_reversal_ck` forces `reference` empty for every origin but a reversal, and no column points an automatic entry at the document that made it (the prototype keeps `origen` and `referencia`).
3. **Series codes.** `number_sequence.type` accepts two to four capital letters. The prototype's `RETISR` class (L5939) would not fit; settle the code when UC-PAY is written.
4. **Order inside a day** (P7) is built into two indexes and two cursors.
5. **System accounts.** Nothing stores which account is cash, bank, receivables, IVA or sales (`MAP41`, L11377). Every automatic posting needs it, and open conflict #1 (legacy 4-digit accounts in the posting maps) has to be closed first.

## Open decisions on what is built

Already known; restated so they are in one place.

- The eight design points of UC-FIN and of migration `V20261119110000` that were taken without asking: whole months for the trial balance and the statements; one account and one fiscal year per general-ledger request; the size limits (366 days, 50 000 CSV lines, 5 000 lines per page); CSV answered in the request; the order inside a day (P7); statements marked "Preliminar"; the entry number copied onto the lines; `FileDownload` as the one hand-written path in the web.
- `UseCase-PER.md`: periods are opened in advance instead of created on first posting; the year range.
- `UseCase-JRN.md`: posting on save; the rules of a manual void; the severity of `journal_entry.void` (INFO today, while the prototype logs the void of a sale as CRITICO).
- `PERMISSIONS.md`: `account.update` for `CONTADOR`; the three sales profiles `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`.
- Rules: of the 36 rules in the six rule files of the built modules, 10 are Confirmed and 26 are Draft, among them all five of the chart of accounts and the three that compose the statements (BR-FIN-004..006, waiting for ASTRA's accountant).

## Not built: the other 46 screens

| Prefix | Prototype screens | Backend module, and what it needs first |
|---|---|---|
| UC-AUTH (rest) | Usuarios y Perfiles | `auth`. Nothing |
| UC-AUD | Bitácora de Auditoría, Centro de Control | `audit`. Nothing: the events are already written |
| UC-ORG | Organización y Centros, Configuración y Respaldos | `org`. Nothing |
| UC-DIM | Dimensiones y Centros de Costo | `org`. Nothing |
| Tax parameters (BR-TAX) | No screen of its own (the ISR regime of a branch, the payroll's "Reglas Guatemala") | `tax`. ADR-0012 is still Proposed |
| UC-APR | Planes de Autorización, Plan de Autorización | `approval`. Nothing |
| UC-SUP | Proveedores, Configuración de Proveedores, Aprobación de Proveedores | `partners`. `org`, `tax`, `approval`. Open conflict #5 |
| UC-CLI | Clientes, Cuentas por Cobrar (and by button: Configuración and Aprobación de Clientes) | `partners`. The same. Open conflict #7 |
| UC-INV | Artículos / Productos, Existencias, Libro de Inventarios, Traslados | `inventory`. `org`, `approval` |
| UC-TRE | Conciliación Bancaria, Flujo de Efectivo | `treasury`. `org` |
| UC-PUR | Órdenes de Compra, Facturas de Proveedor, Gastos y Servicios | `purchasing`. `partners`, `inventory`, `treasury` |
| UC-PAY | Cuentas por Pagar, Retenciones ISR | `purchasing`. The same. Open conflict #1 (the ISR account) |
| UC-SAL | Facturación y Ventas, Cotizaciones, Notas de Crédito / Débito | `sales`. `partners`, `inventory`, `treasury`. Open conflicts #3, #4, #6 |
| UC-POS | Facturación Tienda POS, Caja y Bancos (a till session) | `sales`. The same |
| UC-BIL | Facturación Masiva (by button) | `sales`. Also `payroll` for the hours |
| UC-PRL | Nómina y Operación de Guardias | `payroll`. `partners`, `tax`. Open conflicts #9, #10, #11 (labour lawyer) |
| UC-AST | Activos Fijos, Libro de Activos Fijos | `assets`. `purchasing` |
| UC-INT | Centro de Integraciones, SAT / FEL / DTE, Partidas Masivas SAT/FEL, Tipo de Cambio Banguat | `integrations`. `purchasing`, `sales` |
| UC-REP | Inicio Ejecutivo, Panel de Control, Junta Directiva, Gerencia, Rentabilidad por Cliente, Centro de Reportería, Libro de Compras, Libro de Ventas, Resultado por Región, Resultado por Línea de Negocio | `reporting`. Everything it reads |

Dependencies are the table of ADR-0013.

## Proposed order

A proposal for the user to change; each step starts with its use cases, as always.

1. **Close what is open in the built part:** P1 to P6, P8 and P9, the drifted records, and the decision of P7 before anything else posts.
2. **The base nothing else can do without:** users and profiles (today a user is created by SQL), the audit log screen, then organisation and dimensions. Dimensions unlock the lines' cost centre, business line and project, the account defaults (P5) and lift BR-JRN-009.
3. **Ledger leftovers that the next modules need:** creating a sub-account, the system accounts map, the entry type and the reference and partner of an entry, the entries per period.
4. **Tax parameters and approval plans.**
5. **Partners:** suppliers and customers with their approval queues.
6. **Inventory and treasury.**
7. **Purchasing and payables.**
8. **Sales and the point of sale**, with FEL certification from the integrations.
9. **Payroll, then batch billing and fixed assets.**
10. **The rest of the integrations and of the reporting:** DTE import, Banguat, dashboards, the sales and purchases books, cash flow, results by region and by business line.
