# UseCase-AST

## Module Overview

The company's fixed assets: the classes that set each asset's rate and accounts, the register of assets with their location, the opening load of the assets owned before the company starts on the system, the monthly depreciation, and the asset book at a date against the ledger. Backend module `assets` (package `assets.ast`); web area `assets` (`web/CLAUDE.md`, "Workspace layout"), menu group "Activos fijos".

Written 2026-12-07 from the slice 19 list approved by the user the same day (`~/.claude/plans/v136-parity/lists/19.md`, with the answers of plan §5f: decision 2 **no**, the class accounts stay open to other postings and the book's agreement stays a report; decision 3, the depreciation entry type DEP; decision 5, the per-class difference shown, not blocking; decision 8, the permissions; decision 9, a mistaken opening asset set `ANULADO`). Driving answers: c-118 b (a person generates the month's depreciation), c-119 b (one pending asset per unit of an invoice's asset line), c-120 a (the opening load without an entry; the book must agree with the opening balances), a-20 (no capitalisation threshold), a-21 a (no residual value). **Provisional until the accountant answers:** a-68 c (depreciation from the start month, full months, no proration), a-69 a (the nine V41 classes at the law's maximum rates, BR-AST-001) and a-76 (an opening asset keeps its own rate, at most its class's: BR-AST-002).

Slice 19a is built in stages. **Written here:** stage 1 (the classes, the register, an asset's page and its change: UC-AST-001, 002, 003, 005), stage 2 (an asset from a supplier invoice's `ACTIVO_FIJO` line and its completion: UC-AST-004, with UC-PAY-003/004, UC-PAY-012/014 and UC-PUR-003/004/011 revised; the invoice columns, the origin `FACTURA`, the status `PENDIENTE` (the tab "Por completar"), the `invoiceId` filter of UC-AST-002 and the origin invoice on UC-AST-003) stage 3 (the opening load UC-AST-006 and the book UC-AST-010) and stage 4 (the monthly depreciation: UC-AST-007..009, with UC-AST-003's months, UC-AST-010's accumulated depreciation, UC-AST-005's freeze and UC-PAY-004's refusal), with the web of stages 1 and 3 in stage 6, and since 2026-12-08 the web of stages 2 and 4 (the tab "Por completar" and the completion dialog; the screen "Depreciación" and an asset's months with their entries), and stage 5, built at slice 13a's merge (2026-12-08): the close check of BR-AST-010, `AST_DEPRECIATION_MISSING`, through `ledger.api.PeriodCloseChecks` (`DepreciationPeriodChecks`; `UseCase-PER.md`, "The close checks", check 6); what is built so far is in "Implementation Status". Decision 2 of the 19 list was answered **no** (plan §5f): the class accounts are not controlled, so stage 2 adds no check to bank accounts, bank movements, system roles or `GASTO` lines. **Slice 19b** (the 19b list, approved by the user 2026-12-08 with every recommendation, and its point 5 revised: an approved write-off may be voided by another person) is built in stages too: stage 1, written here, the asset's movement and its transfer (UC-AST-011..014, with UC-AST-002, 003 and 005 and UC-PAY-004 revised); stage 2 the write-off and its void; stage 3 the screens. Not written yet, with where each belongs:

- The write-off and its void (slice 19b stage 2) and the sale of an asset (slice 19c): their own stages and list.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `fixed_asset_class` | tenant, RLS (owner `assets`) | `code`, `name`, `rate_bp` (basis points), `asset_account_id`, `accumulated_account_id`, `expense_account_id`, `active`; seeded per company (`db/seeds/130_demo_fixed_asset_classes.sql`), read-only for the application (BR-AST-001: a change is a migration until a-69) |
| `depreciation_run` | tenant, RLS (owner `assets`) | One generation of a month's depreciation (stage 4): `year`, `month`, `entry_id` (its `journal_entry`, origin `ASSETS`, type `DEP`, document type `DEPRECIATION_RUN`), `asset_count`, `total` (cents, the entry's total), `status` (`CONTABILIZADA`, `ANULADA`), `void_reason`, `voided_at`, `voided_by`; several live runs per month (a later generation posts the assets still waiting) |
| `depreciation_line` | tenant, RLS (owner `assets`) | One asset's depreciation in a run: `run_id`, `asset_id`, `year`, `month`, `amount` (cents above 0), the expense and accumulated accounts, branch, cost centre and business line it posted to (copied at the generation), `live` (true while its run is `CONTABILIZADA`); at most one live line per asset and month (`depreciation_line_live_uq`) |
| `fixed_asset_movement` | tenant, RLS (owner `assets`) | One movement of an asset (slice 19b): `code` (`MAF-YYYY-NNNNNN`, BR-NUM-002), `asset_id`, `kind` (`TRASLADO`; `BAJA` since stage 2, `VENTA` since slice 19c stage 1, the authorisation of a sale), `status` (`PENDIENTE`, `APROBADO`, `RECHAZADO`; `ANULADO` since stage 2, a voided write-off or, since slice 19c, a voided sale; `APLICADO` since slice 19c, a sale authorisation a sale invoice has used), a sale authorisation's `price` (cents, IVA included, the lowest unit price), `authorized_until` (the last day of the month after its approval) and, once a sale used it, `sale_id`, `sale_line_no`, `sale_number`, `sale_date` and its amounts and entry as a write-off's, a write-off's `cause`, `occurred_on`, `evidence_reference`, and once approved its `cost`, `accumulated`, `book_value` and `entry_id` (its `journal_entry`, type `BAJ`, document type `FIXED_ASSET_MOVEMENT`), its void's `void_reason`, `voided_at`, `voided_by`, `reason`, `round_id` (its own `FIXED_ASSET_MOVEMENT` round), `requested_by`, `requested_at`, `from_branch_id`, `from_cost_center_id`, `from_custodian` (where the asset was when requested, every kind), a transfer's `to_branch_id`, `to_cost_center_id`, `to_custodian` (optional), the decision (`decided_by`, `decided_at`, a rejection's `reject_reason`, an approval's `effective_date`); one `PENDIENTE` per asset (`fixed_asset_movement_pending_uq`) |
| `fixed_asset` | tenant, RLS (owner `assets`) | `code` (`AF-YYYY-NNNNNN`, BR-NUM-002), `previous_code`, `description`, `serial`, `custodian`, `origin` (`CARGA_INICIAL`, `FACTURA`), `reference`, `invoice_id` and `invoice_line_no` (an invoice asset's supplier invoice line, stage 2), `acquisition_date`, `cost` (cents above 0), `asset_account_id` (its class's), `class_id`, `rate_bp` (its own, at most its class's), `branch_id`, `cost_center_id`, `business_line_id` (optional), `start_month` (the three `null` while `PENDIENTE`), `opening_accumulated` (0 to the cost; 0 for an invoice asset), `depreciated_through`, `status` (`PENDIENTE`, `ACTIVO`, `ANULADO`; `BAJA` since slice 19b stage 2; `VENDIDO` since slice 19c stage 1), `disposed_on` (a `BAJA` asset's write-off date), `void_reason`, `voided_at`, `voided_by`, and since slice 19b `last_movement_id` (the last approved movement applied to it, unique) |

Migration `V20261207230000__ast_fixed_asset` (header: what stages 2 and 4 add); stage 2's `V20261208140000__ast_fixed_asset_invoice` adds the invoice line, the origin `FACTURA` and the status `PENDIENTE`: an invoice asset starts `PENDIENTE` on its line's account, its class (the class whose asset account that is) and the class's rate, with no branch, cost centre, business line nor start month; it becomes `ACTIVO` by its completion (UC-AST-004) or `ANULADO` with its invoice; its line, cost, acquisition date and asset account never change; a deferred check proves at commit that it names an `ACTIVO_FIJO` line of whole units on its own account dated its invoice's date, that it is `ANULADO` exactly when its invoice is `ANULADA` and otherwise the invoice is `CONTABILIZADA`, and that a line's assets are at most its units with their costs summing to its base once all are there (BR-AST-005, BR-AST-007, BR-AST-013). That each unit of a posted line has its asset is the application's (purchasing calls `FixedAssetIntake.created` in the posting's transaction); the database proves only the asset's side, since purchasing's tests run without `assets`. The database refuses what the rules refuse whoever writes: a class names three active posting accounts and no two classes share an asset account (BR-AST-001); an `ACTIVO` asset sits on its class's asset account at a rate above 0 and at most its class's (BR-AST-006, BR-AST-002); the opening amounts are consistent (BR-AST-008); `ACTIVO` becomes `ANULADO` and nothing else, and an `ANULADO` asset never changes; an `ACTIVO` asset's branch and cost centre never change (a move is 19b's transfer; the application holds no grant on them). Nothing is deleted.

Stage 4's migrations: the ledger's `V20261208150000__jrn_depreciation_type` (origin `ASSETS`, type `DEP`, document type `DEPRECIATION_RUN` in `journal_entry`'s four checks) and `V20261208150100__ast_depreciation` (the two tables). The database proves what the depreciation's rules say whoever writes: a line is inserted only into a `CONTABILIZADA` run of its own month inserted by the same transaction and the same person, for an `ACTIVO` asset in or after its first month, on its class's accounts and the asset's dimensions, for exactly its quota, which is above 0 (`depreciation_line_guard`, the asset locked `FOR NO KEY UPDATE`); a run is inserted `CONTABILIZADA` and only becomes `ANULADA`, by someone other than its generator (BR-APR-007); a line only goes from live to not live, after its run's void, and never while the asset has a live line of a later month (BR-AST-011); at commit the run agrees with its entry (dated the month's last day, its total, its status following the run's, its lines the run's lines grouped by account and dimensions, `depreciation_run_entry_agrees`, deferred triggers on the run and on `journal_entry`); and an asset with a live line keeps its class, rate, start month, cost, acquisition date, asset account, business line and opening amounts, and is not voided (`fixed_asset_depreciated_tg`, BR-AST-006). Nothing is deleted.

Slice 19b stage 1's migrations: the approval's `V20261209001900__apr_fixed_asset_movement_subject` (the subject `FIXED_ASSET_MOVEMENT`, one step, one round per movement; ADR-0017 amendment 10, the number the coordinator set (7 BUDGET, 8 STOCK_ADJUSTMENT, 9 THIRD_PARTY)) and `V20261209002000__ast_fixed_asset_movement` (the table, its guard and `fixed_asset.last_movement_id`). The database proves whoever writes: a movement is inserted `PENDIENTE` at version 1 by its requester for an `ACTIVO` asset (read `FOR SHARE`), its `from` the asset's location and custodian, a transfer's destination active and somewhere else, with its own open round submitted by the requester; it is decided once, `APROBADO` only with its round `APPROVED` and `RECHAZADO` only with it `REJECTED`, by the person whose step closed the round, never its requester; nothing but the decision changes; an approved movement is its asset's `last_movement_id` at commit (`fixed_asset_movement_applied_tg`); an `ACTIVO` asset's branch and cost centre change only when `last_movement_id` moves in the same write to an approved transfer of this asset decided in the same transaction, from its origin to its destination; and an asset is not voided while a movement of it waits (`fixed_asset_guard` as replaced). A round closed by a direct step leaves its movement `PENDIENTE` (no assets trigger on the engine's table, as for `PERIOD_REOPEN`): the application decides both in one transaction. Nothing is deleted.

Slice 19b stage 2's migrations: the ledger's `V20261209002100__jrn_asset_write_off_type` (type `BAJ`, the branch `ASSETS` / `BAJ` / `FIXED_ASSET_MOVEMENT` in `journal_entry`'s type, origin and document checks, and the role `ASSET_WRITE_OFF` in `system_account_role_ck`, each restated from its live text, `NOT VALID` then `VALIDATE`) and `V20261209002200__ast_fixed_asset_write_off` (the write-off's and the void's columns and checks, `fixed_asset.disposed_on` and the status `BAJA`). The database proves whoever writes: a write-off occurred on or before its request's business date, never changes its cause, day or reference, is approved with its amounts and its entry (`fixed_asset_movement_amounts_ck`) and is voided once, nothing else changing, never by its requester; at commit (`fixed_asset_write_off_agrees`, on the movement and on `journal_entry`) its entry is its own (origin, type, document, date, reference, total the cost), `POSTED` while it is approved and `VOIDED` once it is voided, and while approved its asset is `BAJA` on its date by it, with its cost and accumulated depreciation, and the entry's lines are exactly BR-AST-015's; an asset becomes `BAJA` only by its approved write-off and changes then only back to `ACTIVO` by that write-off's void in the same transaction (`fixed_asset_guard`, replaced); a `BAJA` asset keeps its class's accounts (`fixed_asset_class_guard`, replaced) and its runs' lines live (`depreciation_line_disposed_tg`).

Slice 19c stage 1's migrations (2026-12-09, the asset's side of the sale of an asset; the 19c list, the user's answers of 2026-12-08, decision 1 option (b)): the ledger's `V20261209004000__coa_asset_sale_roles` (the roles `ASSET_SALE_REVENUE` and `ASSET_SALE_COST` in `system_account_role_ck`, restated whole from its live text) and `V20261209004100__ast_fixed_asset_sale` (the kind `VENTA`, the status `APLICADO`, `price`, `authorized_until` and the sale's id, line, number and date on `fixed_asset_movement`; the status `VENDIDO` on `fixed_asset`; the guards of the movement, the asset, its class and a depreciation line restated; the deferred sale to entry agreement `fixed_asset_sale_agrees`). The database proves whoever writes: an approved authorisation carries its approval's business date and `authorized_until` the last day of the month after it; it is applied once, on a day within them, with the sale's fields, its amounts and its entry, and voided once; its entry is its own (type `BAJ`, dated the sale's date, the sale's number as reference, the accumulated depreciation, the book value on `ASSET_SALE_COST` and the cost, as a multiset, with the asset's dimensions); the asset is `VENDIDO` on that date with the movement as its last, and no live depreciation of it falls in a month after. A foreign key to the sale's line and the proof that the sale agrees with its movement (its line of kind `ACTIVO_FIJO`, its unit price and its status) are stage 2's, with the sale line's new kind: until then the movement holds the sale's number and date as `FixedAssetSales.sold` gives them.

Months (`start_month`, `depreciated_through`) are stored as the first day of their month and travel as `YYYY-MM`. An asset's **first month** is the month after `depreciated_through`, else its start month: the first month the system depreciates. An asset is **fully depreciated** when its accumulated depreciation equals its cost. Its **accumulated depreciation** is its opening amount plus its live depreciation lines (since stage 4), and its **quota** for a month is round half-up of cost × rate ÷ 12 (in basis points: `(cost × rate_bp + 60 000) ÷ 120 000`), capped at its cost less its accumulated depreciation (BR-AST-002). An asset **waits for month M** when it is `ACTIVO`, its first month is M or earlier, it has no live depreciation for M and its quota is above 0: one query, `DepreciationQueue.waiting` (`DepreciationQueue.kt`), which UC-AST-007 and UC-AST-008 use and the close check of stage 5 (BR-AST-010) will share.

Read from lower modules: `ledger.api.Accounts` (the classes' accounts and the dimensions an expense account requires, BR-JRN-013), `ledger.api.Postings.checkPeriod` (an opening asset's first month open, BR-AST-008), `ledger.api.AccountLines.balance` (the book's ledger balances, BR-AST-012), `org.api.Dimensions` (branch, cost centre and business line by code or id), `numbering.api.NumberSequences` (the AF code, stage 3), `audit.api.AuditWriter` and `ActorDirectory`; and since stage 2 `purchasing`'s `supplier_invoice` and its lines (an invoice asset's origin, read by UC-AST-003 and the deferred check). `assets` depends on `kernel`, `platform`, `audit`, `org`, `numbering` (the 19 list's decision 4, added to `backend/CLAUDE.md`'s table), `ledger` and, since stage 2, `purchasing`, whose `purchasing.api.FixedAssetIntake` it implements (`InvoiceAssets.kt`): `assetAccountsAmong` (BR-AST-007, UC-PAY-003 step 5), `created` (BR-AST-005, in the transaction that posts the invoice's entry, never for an invoice that waits for authorisation), `checkVoid` and `voided` (BR-AST-013, UC-PAY-004). Since stage 4 it also posts and voids through `ledger.api.Postings` (`post`, `voidFor`, `states`, `checkPeriod`) and `ledger.api.refuseVoidByAuthor`, and reads the open months from the ledger's `accounting_period` directly (`DepreciationQueue.waitingMonths`; no `ledger.api` read of the open periods exists).

**Volume.** A company holds hundreds of assets, a few thousand at most (ASTRA's vehicles, radios, computers and furniture), so the lists are offset-paged or unpaged and counted with `COUNT` over `fixed_asset_class_idx` and the tenant's rows; no stored counter. UC-AST-002's total is an unbounded `COUNT` (not db/CLAUDE.md's bounded 1,000+ count) and its `location` sort is done in memory after the joins: both are cheap at that size, measured by no plan test; a company past about 5 000 assets revisits them (db-reviewer 2026-12-07, W5 and N1).

**Lock order.** A write of an asset takes the asset `FOR NO KEY UPDATE`, then the dimension values it names `FOR SHARE`, then the period of its first month (`Postings.checkPeriod`, shared) and last the AF counter (UC-AST-006); a completion (UC-AST-004) the same. An invoice's posting takes its own locks and counters and its entry first, then each asset's AF counter (`created`); an invoice's void takes the invoice, its order and its supplier, then the invoice's assets `FOR NO KEY UPDATE` in id order (`checkVoid`), then the entry's void (`Postings.voidFor`). The depreciation of stage 4 and the close check of stage 5 keep this order (assets before periods), so a run and a change never wait on each other in a cycle (db-reviewer 2026-12-07, N5): a generation (UC-AST-007) takes the company's depreciation lock (a transaction-level advisory lock), then the month's period shared (`Postings.checkPeriod`, which conflicts only with the period's close, db-reviewer 2026-12-08), then the waiting assets `FOR NO KEY UPDATE` in id order, then its entry; a run's void (UC-AST-009) the same lock, the run `FOR NO KEY UPDATE`, its assets in id order, then its entry's void. An invoice's void that reaches a depreciated asset stops at `checkVoid`. Since slice 19b an asset's movement takes the asset `FOR NO KEY UPDATE` before the movement, always: a request locks the asset, then the destination's values `FOR SHARE`, the `MAF` counter, the round and the insert; an approval or a rejection reads the movement's asset unlocked, locks it, then the movement `FOR UPDATE`, the round, then the destination's values `FOR SHARE` (a transfer). An approval that locked the movement first would deadlock with a new request of the same asset, which holds the asset and waits on `fixed_asset_movement_pending_uq` for the approver's change. Since slice 19c a sale of assets (`FixedAssetSales`, called by the sale invoice's transaction) takes, in this order: the caller's customer; the company's depreciation advisory lock; the sale's assets `FOR NO KEY UPDATE` in id order; each asset's authorisation `FOR UPDATE`; then the caller's `VTA` counter and the ledger (the sale's entry `VE`, then each disposal's `BAJ`). The sale's void takes the assets in id order, then their movements, then the ledger's void. Asset before movement always, as above.

## Actors

| Actor | Description |
|---|---|
| Asset reader | A user whose profile grants `fixed_asset.read` (`ADMIN`, `CONTADOR`, `FIN_GER`, `LOG_GER`, `AUDITOR`) |
| Accountant | A user whose profile also grants `fixed_asset.update` and `fixed_asset.import` (`ADMIN`, `CONTADOR`) |
| Depreciation generator | A user whose profile grants `depreciation.post` (`ADMIN`, `CONTADOR`) |
| Depreciation voider | A user whose profile grants `depreciation.void` (`ADMIN`, `FIN_GER`), never the run's generator (BR-APR-007) |
| Asset mover | A user whose profile grants `fixed_asset.move` (`ADMIN`, `CONTADOR`, `FIN_GER`; slice 19b, the 19b list's Decision 1): requests a movement, and decides one requested by another (BR-AST-016) |

## Prototype parity

From a neutral inventory of V136's winning definitions (`docs/prototype2/ASTRA_V136.html`, made by the `prototype-scout` agent on 2026-12-07; the menu `MENU22` L6803-6812; `VISTAS.activos` and `VISTAS.libroActivos` resolve to `assetView` L4236 and `assetBookView` L4239 through L4292). The prototype's `controlAssetView` (L3522), `controlAssetBook` (L3529), `controlAssetDetail` (L3528), `controlRunDepreciation` (L3527) and the `assetAdd` form (L3758) are reached by no visible control in V136: listed where they show what a screen once did. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

### Menu (MENU22 L6812)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Group "Activos Fijos", "Control patrimonial" | menu group "Activos fijos" | same |
| "Maestro de activos fijos" (`activos`) | UC-AST-002, UC-AST-001 | same |
| "Existencias por ubicación" (`existenciasAF63`) | UC-AST-002 (sort `location`) | same |
| "Libro de Activos Fijos" (`libroActivos`) | UC-AST-010 | same |
| "Traslados de activos fijos" (L13490, no menu entry, "Proceso pendiente de configuración"; V231 L21623, identical) | UC-AST-011..015 (slice 19b); the screen "Traslados y bajas" (`/activos-fijos/movimientos`, tabs "Por autorizar" and "Historial") and, on an asset's page, "Trasladar", "Dar de baja", "Anular baja" and "Movimientos" (stage 3) | deliberate: one step by another holder of `fixed_asset.move`, not V231's three-step plan (L14829; plan §5f) |
| The sale of a fixed asset (V231 has none: no menu entry, no "Venta de activos"; its asset lines, L21623 "Proceso pendiente de configuración") | UC-AST-011 (kind `VENTA`, "Autorizar venta" on the asset's page), UC-AST-013 (its approval), UC-AST-016 ("Cancelar autorización"), UC-SAL-003 A14 (the page "Factura de activos fijos", `/ventas/activos-fijos`), UC-SAL-004 (its void) | deliberate: no prototype to match; the user's decisions of 2026-12-08 and 2026-12-09 (BR-AST-017) |

### Maestro de activos fijos (`assetView` L4236-4237)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Activos Fijos", subtitle on the bien, its invoice, capitalised cost, depreciation and book value | page "Maestro de activos fijos" | same |
| Button "Libro de Activos Fijos" | UC-AST-010 from the master | same |
| Card "Parámetros de depreciación": columns "Clase de activo", "Tasa anual"; note that the rates are editable system parameters to validate with the accounting and tax policy | UC-AST-001, a panel of the master with the class's three accounts | same; deliberate: read-only until a-69 (BR-AST-001), the note says so |
| Column "Código" | `code` | same; deliberate: `AF-YYYY-NNNNNN` from a counter (BR-NUM-002), never typed nor a count + 1 (L6223, L6496) |
| Column "Activo" with the branch below | `description`, `branch` | same |
| Column "Factura / proveedor" | UC-AST-003 `invoice` (number, line, DTE, supplier); an opening asset shows its `reference` | same (backend, stage 2); deferred: UC-AST (the web of stage 2) |
| Column "Clase" | `class` | same |
| Columns "Factura c/IVA", "Base sugerida" | `cost`: the line's base divided by its units (BR-AST-005) | deliberate: the capitalised cost is the base, never typed; the invoice's total is on the invoice's page |
| Column "Capitalizado" | `cost` | same |
| Columns "Dep. acumulada", "Valor libros" | `accumulated`, `bookValue` | same; deliberate: computed from the opening amount and the live depreciation, never stored (V136 never updates them, L4664) |
| Column "Partida AF" (the asset's entry and its depreciation entry) | none | deliberate: an opening asset posts no entry (c-120 a); an invoice asset's entry is its invoice's (stage 2); the depreciation's entries are listed per month on the asset's page (stage 4) |
| No filter, status, per-row action, totals or export | UC-AST-002's filters, status and paging; the asset's page (UC-AST-003) | deliberate: a register of hundreds of assets needs search; `ANULADO` assets are told apart (BR-AST-008) |
| "Nuevo activo fijo" (`assetAdd` L3758: typed code, invoice picker, cost, start date, class tiles, rate, life, account, branch, cost centre; messages "Código, descripción, factura y costo capitalizado son obligatorios.", "El código del activo ya existe."; log `ACTIVO_ALTA`) | none | deliberate: an asset enters only from an invoice line or the opening load (BR-AST-004 superseded by BR-AST-005 and BR-AST-008; c-119 b, c-120 a); a donated or self-built asset waits for a later use case |
| Rate typed per asset (`afRate`, `Number(...)\|\|0`, not range-checked) | UC-AST-006 `rateBp`, UC-AST-005 | deliberate: an opening asset's own rate above 0 and at most its class's (BR-AST-002, provisional a-76); a 0 rate never silently stops the depreciation |
| "Vida útil referencial (meses)" (`afLife`, unused by the calculation) | none | deliberate: not ported (the 19 list's parity notes) |
| Class fallback FURN / LAND at 0 % (`controlInit` L3395-3402) | none | deliberate: not ported (BR-AST-001) |

### Existencias por ubicación (L13487-13489)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Existencias de activos fijos", subtitle "Consulta de bienes de uso por ubicación · independiente de mercadería" | page "Existencias por ubicación" | same |
| Button "Maestro de activos" | link to the master | same |
| Filter "Buscar código o descripción" (code, name, location) | UC-AST-002 `q` (code, previous code, description, serial, custodian) | same, widened |
| Filter "Sucursal" ("Todas" and the branches) | UC-AST-002 `branchId`, and `costCenterId` | same, widened |
| Count "N activo(s) registrados" | `page.total` | same |
| Columns "Código", "Activo fijo", "Sucursal", "Centro de costo", "Estado" (`a.status \|\| 'Activo'`) | the same, ordered by branch and cost centre (sort `location`) | same |
| Empty "No hay activos registrados con estos filtros." | the list's empty state | same |
| Rows without `BAJA` | `status=ACTIVO` by default | same (the write-off is 19b's) |

### Libro de Activos Fijos (`assetBookView` L4239-4240)

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Libro de Activos Fijos", subtitle "Auxiliar valorizado al" today | UC-AST-010 at a date, today by default | same; deliberate: any date (the unreachable `controlAssetBook` L3529 had a cut-off date) |
| Indicators "Costo capitalizado", "Depreciación acumulada", "Valor neto en libros" | `totals` | same |
| Columns "Código", "Activo", "Fecha alta", "Clase", "Tasa", "Costo", "Depreciación", "VNL" | the asset rows | same |
| No totals row, no grouping by class | per class subtotals | deliberate: BR-AST-012 compares each class with its ledger accounts |
| No comparison with the ledger | per class the ledger balances and the differences | deliberate: c-120 a, decision 5 (shown, not blocking) |
| No print, no CSV (the unreachable `controlAssetBook` had "Imprimir") | print and CSV | deliberate: every book prints and exports (UseCase-FIN.md, "Common to every report") |
| Branch filter of `controlAssetBook` (L3529) | none | deliberate: the ledger's balances are the company's, so the comparison is per class over every branch |

### Depreciation (`controlRunDepreciation` L3527, `controlAssetDetail` L3528; unreachable)

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Generar depreciación mensual", one entry per asset on 6117/1290 | UC-AST-007 | different (stage 4): a month chosen by a person, earlier waiting months first, one entry per run aggregated by class account and dimensions on the class's accounts, type DEP (BR-AST-009); its void UC-AST-009 (the prototype has none) |
| The asset's history "Mes \| Partida \| Depreciación", empty "Sin depreciaciones" | UC-AST-003 `depreciation` | same (stage 4: the live months with each run's entry) |

---

## Use Cases by Actor

### Asset reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AST-001 | List asset classes, rates and accounts | `GET /api/v1/fixed-asset-classes` | `fixed_asset.read` | BR-AST-001 |
| UC-AST-002 | List assets: the master and the location view | `GET /api/v1/fixed-assets` | `fixed_asset.read` | BR-AST-005, BR-AST-012 |
| UC-AST-003 | View an asset | `GET /api/v1/fixed-assets/{id}` | `fixed_asset.read` | BR-AST-005, BR-AST-012 |
| UC-AST-008 | List depreciation runs and the months waiting | `GET /api/v1/depreciation-runs` | `fixed_asset.read` | BR-AST-009, BR-AST-010 |
| UC-AST-010 | Asset book at a date against the ledger | `GET /api/v1/fixed-assets/book` | `fixed_asset.read` (the ledger's side also `report.read`) | BR-AST-012 |
| UC-AST-012 | List movements: the tray and the history | `GET /api/v1/fixed-asset-movements` | `fixed_asset.read` | BR-AST-016, BR-APR-002 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AST-004 | Complete a pending asset | `POST /api/v1/fixed-assets/{id}/complete` | `fixed_asset.update` | BR-AST-006, BR-AST-007 |
| UC-AST-005 | Change an asset, or void a mistaken opening asset | `PATCH /api/v1/fixed-assets/{id}` | `fixed_asset.update` | BR-AST-002, BR-AST-006, BR-AST-008, BR-AST-013 |
| UC-AST-006 | Load existing assets | `POST /api/v1/fixed-assets/opening-load` | `fixed_asset.import` | BR-AST-002, BR-AST-006, BR-AST-008 |

### Depreciation generator and voider Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AST-007 | Generate a month's depreciation | `POST /api/v1/depreciation-runs` | `depreciation.post` | BR-AST-002, BR-AST-009 |
| UC-AST-009 | Void a depreciation run | `POST /api/v1/depreciation-runs/{id}/void` | `depreciation.void` | BR-AST-011, BR-APR-007 |

### Asset mover Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AST-011 | Request an asset's movement | `POST /api/v1/fixed-asset-movements` | `fixed_asset.move` | BR-AST-014, BR-AST-016, BR-NUM-002 |
| UC-AST-013 | Approve an asset's movement | `POST /api/v1/fixed-asset-movements/{id}/approve` | `fixed_asset.move` | BR-AST-014, BR-AST-016, BR-APR-002 |
| UC-AST-014 | Reject an asset's movement | `POST /api/v1/fixed-asset-movements/{id}/reject` | `fixed_asset.move` | BR-AST-016, BR-APR-002 |
| UC-AST-015 | Void an approved write-off (provisional id) | `POST /api/v1/fixed-asset-movements/{id}/void` | `fixed_asset.move` | BR-AST-015, BR-APR-007, BR-JRN-005, BR-JRN-019, BR-AST-011 |
| UC-AST-016 | Cancel an approved sale authorisation nobody used | `POST /api/v1/fixed-asset-movements/{id}/cancel` | `fixed_asset.move` | BR-AST-017, BR-AST-016, BR-APR-007 |

---

## Use Cases

### UC-AST-001: List asset classes, rates and accounts

**Goal:** The user sees the classes an asset can belong to, each with its annual rate and its three accounts.

**Description:** Every class of the company in code order, with its rate (basis points), its asset, accumulated depreciation and expense accounts, whether it is active, and how many assets it holds (`ACTIVO` ones). The classes are the nine own-property classes of the V41 chart, provisional until the accountant answers a-69 (BR-AST-001); nothing changes them from here. The web shows them as the master's panel "Parámetros de depreciación" and as the opening load's class list.

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Maestro de activos fijos" (the panel) or "Carga inicial" |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-001

**Prototype:** "Parámetros de depreciación" (`assetView` L4237).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/fixed-asset-classes` |
| 2 | System | Reads the tenant's classes with their accounts and their `ACTIVO` asset count, in code order |
| 3 | System | Answers `200` with every class (unpaged) |
| 4 | Web | Shows "Clase de activo", "Tasa anual" (`33.33 %`), "Cuenta de activo", "Depreciación acumulada", "Gasto por depreciación" (code and name), "Activos"; an inactive class is marked; the note "Tasas provisionales: pendientes de validar con la política contable y fiscal (a-69)" |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |
| 2 | Web | The menu group "Activos fijos" is hidden without it |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `active` not `true` or `false`, a parameter given twice, an unknown parameter (`page` and `size` included: the list is not paged): `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/fixed-asset-classes`: synchronous. **Not paginated** (tens of classes at most). Filter whitelist: `active` (boolean). Sort: default `code` ascending; sortable `code`, `name` (with `-` for descending), the id last.

**Counts:** `assetCount` by `COUNT` per class over `fixed_asset_class_idx` (justified: tens of classes, hundreds of assets, read on two screens).

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193e2a0-…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333,
      "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" },
      "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
      "expenseAccount": { "id": "…", "code": "612010146", "name": "Depreciación de Equipo de Computación" },
      "active": true, "assetCount": 1, "version": 1 }
  ],
  "page": { "size": 9, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-001-01 | The classes on screen | The seeded classes of the first demo company; the accountant | Open "Maestro de activos fijos" | The panel "Parámetros de depreciación" lists the nine classes with their rates and accounts | "Equipo de computación" shows `33.33 %` and 121010103 | e2e |
| TC-AST-001-02 | Body and order | The nine classes; an `ACTIVO` and an `ANULADO` asset of COMP | `GET` | `200`, nine items in code order (CAM, COMP, HERR, INM, LAV, MOB, MOTO, OTR, VEH) | Each with its three accounts' code and name and `rateBp`; COMP `assetCount` 1 (the `ANULADO` one not counted); `page.hasNext` false | api |
| TC-AST-001-03 | Filter and sort | One class made inactive as the owner role | `?active=false`; `?sort=-name`; `?sort=rate`; `?page=2`; `?active=si` | The inactive class only; names descending; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` (`page`); `400 QUERY_PARAM_INVALID` (`active`) | | api |
| TC-AST-001-04 | The class guard (BR-AST-001) | As the owner role | Insert a class on an inactive account; on a group account; a second class on COMP's asset account; one with two equal accounts; with an `ACTIVO` asset of COMP at 3000, change COMP's asset account, lower its rate to 2500, set it to 3000 | Each refused by the database but the last | The guard's and the constraints' messages | api |
| TC-AST-001-05 | No permission | A user without `fixed_asset.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `fixed_asset.read` | api |
| TC-AST-001-06 | Tenant isolation | Classes in tenants A and B | `GET` as a user of B | Only B's classes | A's ids do not show | api |

### UC-AST-002: List assets: the master and the location view

**Goal:** The user finds an asset and sees where each asset is.

**Description:** The company's assets with their class, location (branch and cost centre), cost, accumulated depreciation and book value, filtered and paged. The master ("Maestro de activos fijos") sorts them by code; the location view ("Existencias por ubicación") sorts them by branch code, then cost centre code, then asset code (`sort=location`) and groups them on screen. The accumulated depreciation is the opening amount (and, from stage 4, the live depreciation): computed, never stored. An asset `ANULADO` (a mistaken opening asset, BR-AST-008, or an invoice asset whose invoice was voided, BR-AST-013) is listed only when asked for. Since stage 2 an invoice asset is listed from its invoice's posting as `PENDIENTE` (the tab "Por completar", `status=PENDIENTE`), with `branch`, `costCenter` and `businessLine` `null` until it is completed (BR-AST-005, BR-AST-006); `invoiceId` lists one invoice's assets (the invoice's page links its asset lines to them). The `location` sort puts the pending assets, which have no location, last ascending (PostgreSQL's nulls order).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Maestro de activos fijos" or "Existencias por ubicación", searches, filters, sorts or pages |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-005, BR-AST-012, BR-AST-016

**Prototype:** `assetView` L4237 (the master's table), `existenciasAF63` L13489 (the location view).

**Revision 19b stage 1 (BR-AST-016):** each row carries `pendingMovement` (its waiting movement's `id`, `code` and `kind`, else `null`), read by a join on `fixed_asset_movement_pending_uq`, so the master marks an asset that waits for a transfer.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the master (the status "Activos" by default) or the location view |
| 2 | Web | Sends `GET /api/v1/fixed-assets?status=ACTIVO` (the location view adds `sort=location`) |
| 3 | System | Reads the page of the tenant's assets matching the filters, in the sort asked, with the total count |
| 4 | System | Answers `200` with the page |
| 5 | Web | The master shows "Código", "Activo" (with the branch below), "Clase", "Fecha de adquisición", "Costo", "Dep. acumulada", "Valor en libros", "Estado"; the location view groups the rows under "Sucursal · Centro de costo" headings with "Código", "Activo fijo", "Custodio", "Estado"; both show "{n} activos" and an empty state "No hay activos registrados con estos filtros." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `q` over 50 characters or holding a control character, `status` outside `PENDIENTE`, `ACTIVO`, `ANULADO`, `BAJA` (slice 19b stage 2), an id that is not a UUID, a single-valued parameter given twice, `page` or `size` out of range, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Search and filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types in "Buscar" (code, previous code, description, serial or custodian, accents and case ignored), picks a class, a branch, a cost centre (the last two only with `dimension.read`, whose lists they read) or "Anulados" |
| 2 | Web | Sends the filters; the page goes back to 1 |

#### API Endpoint

`GET /api/v1/fixed-assets`: synchronous. **Offset pagination** (`page`, `size` up to 200, default 50) with `page.total`. Filter whitelist: `q` (text, at most 50), `status` (repeatable: `PENDIENTE`, `ACTIVO`, `ANULADO`; none means every status, `BAJA` since slice 19b stage 2, its `disposedOn` on the row and the page), `classId`, `branchId`, `costCenterId`, `invoiceId` (each one id; `invoiceId` reads `fixed_asset_invoice_idx`). Sort: default `code` ascending; sortable `code`, `acquisitionDate`, `location` (branch code, cost centre code, asset code), each with `-` for descending, the id last. Indexes: `fixed_asset_code_uq`, `fixed_asset_acquisition_idx`, `fixed_asset_branch_idx`, `fixed_asset_class_idx`, `fixed_asset_cost_center_idx`; the text search scans the tenant's rows (hundreds).

**Counts:** `page.total` by `COUNT` with the same filters (justified: hundreds of assets per company, the screens show the count).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193e2a0-…", "code": "AF-2026-000001", "previousCode": "ANT-0001", "description": "Pick-up Toyota Hilux 2023",
      "serial": "MR0FB8CD5P0123456", "custodian": "Gerencia de operaciones", "origin": "CARGA_INICIAL", "status": "ACTIVO",
      "class": { "id": "…", "code": "VEH", "name": "Vehículos" },
      "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" },
      "costCenter": { "id": "…", "code": "03", "name": "Operaciones" },
      "businessLine": { "id": "…", "code": "01", "name": "Transporte" },
      "acquisitionDate": "2023-03-15", "cost": 28500000, "accumulated": 15675000, "bookValue": 12825000, "version": 1 }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-002-01 | The master on screen | The three seeded opening assets of the first demo company; the accountant | Open "Maestro de activos fijos"; search "hilux" | The three assets with their book value; then the Hilux alone | The count reads "3 activos", then "1 activo" | e2e |
| TC-AST-002-02 | The location view on screen | The seeded assets | Open "Existencias por ubicación" | Rows grouped under "0101 ASTRA Zona 12 · 03 Operaciones" and the others, in branch then cost centre order | | e2e |
| TC-AST-002-03 | Body and default order | Three assets, one `ANULADO` | `GET` | `200`, the three in code order with `page.total` 3 | `accumulated` the opening amount, `bookValue` cost less it; `class`, `branch`, `costCenter` with code and name; `businessLine` `null` when none | api |
| TC-AST-002-04 | Filters | Assets of two classes, branches and cost centres, one `ANULADO` | `status=ACTIVO`; `status=ACTIVO&status=ANULADO`; `classId`; `branchId`; `costCenterId`; `q` with an accentless word of a description, a serial, a previous code and a custodian | Each answers only the matching assets, `page.total` with them | A `%` in `q` matches only itself | api |
| TC-AST-002-05 | Sorts | Assets at two branches with ties on branch and cost centre | `sort=location`; `sort=-acquisitionDate`; `sort=cost` | Branch code, cost centre code, then code; acquisition dates descending, the id last on a tie; `400 SORT_FIELD_INVALID` | | api |
| TC-AST-002-06 | Paging | Five assets | `size=2` pages 1 to 3 | 2, 2, 1 items; `hasNext` true, true, false; `total` 5 each time | No asset repeated or skipped | api |
| TC-AST-002-07 | Invalid parameters | none | `status=PERDIDO`; `classId=x`; `q` of 51 characters; `branchId` twice; `size=500`; `foo=1` | `400 QUERY_PARAM_INVALID` with `params.param` each | | api |
| TC-AST-002-08 | No permission | A user without `fixed_asset.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `fixed_asset.read` | api |
| TC-AST-002-09 | Tenant isolation | Assets in tenants A and B | `GET` as B; `GET ?classId=` A's class as B | Only B's assets; none | | api |
| TC-AST-002-11 | An asset's waiting movement (slice 19b) | Two assets, one with a waiting transfer | `GET ?sort=code` | The first with `pendingMovement` (id, `MAF-2026-000001`, `TRASLADO`), the second `null` | | api |
| TC-AST-002-10 | Pending assets and an invoice's assets (stage 2) | An invoice with an asset line of three units | `status=PENDIENTE`; `invoiceId` the invoice; `invoiceId` a random id; `invoiceId=x` | The three, `origin` `FACTURA`, no `branch` nor `costCenter`; the three; none; `400 QUERY_PARAM_INVALID` | Covered by TC-AST-004-02 | api |

### UC-AST-003: View an asset

**Goal:** The user sees one asset in full: its data, its class's accounts, its book value and its depreciation month by month.

**Description:** The asset with everything UC-AST-002 lists, plus its reference, its rate, the class's three accounts, its start month, the opening amounts (`openingAccumulated`, `depreciatedThrough`), its first month to depreciate (`null` when fully depreciated), who loaded and last changed it, and for an `ANULADO` asset the reason, who and when. `depreciation` lists the asset's live depreciation by month, oldest first, each with its amount, its run and the run's entry (id and number `DEP-…`; since stage 4). Since stage 2 an invoice asset carries `invoice`: its supplier invoice's id, number (`CMP-…`), line number, DTE series and number and the supplier's name as the invoice copied it (`null` for an opening asset), shown to every holder of `fixed_asset.read` whether or not they read supplier invoices (the user's decision 2026-12-08, as built: the asset's origin is part of its record; the link to the invoice's page is offered only to who reads invoices); a `PENDIENTE` asset has no `branch`, `costCenter`, `startMonth` nor `firstMonth`. The book value is the cost less the accumulated depreciation at today (BR-AST-012).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Clicks an asset on the master or the location view |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-005, BR-AST-012, BR-AST-016

**Revision 19b stage 1 (BR-AST-016):** the asset also carries `pendingMovement` (as UC-AST-002) and `movements`, its movements newest first, each as UC-AST-012 answers it (`mayDecide` and `barredReason` for the session), so the page shows the section "Movimientos" and, for a waiting one, its decision.

**Prototype:** none in V136's winning screens; `controlAssetDetail` (L3528, unreachable) showed the class, invoice, cost, rate, posted depreciation and the history "Mes | Partida | Depreciación".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/fixed-assets/{id}` |
| 2 | System | Reads the asset under RLS with its class, accounts and dimension values, its live depreciation lines with their runs' entries, and the names of who created, changed or voided it |
| 3 | System | Answers `200` with the asset and its `ETag` |
| 4 | Web | Shows the asset's page: "Datos del activo" (code, previous code, description, serial, custodian, reference, class and rate, branch, cost centre, business line, origin "Carga inicial"), "Valores" (cost, accumulated depreciation, book value; the opening amount "depreciado hasta {mes}"; the start month and the first month to depreciate), "Cuentas" (the class's three), "Depreciación mensual" (month, entry, amount; when empty "Aún no se ha generado depreciación para este activo."), and for its holder the actions "Editar" and "Anular carga" (UC-AST-005) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

#### API Endpoint

`GET /api/v1/fixed-assets/{id}`: synchronous; `ETag` with the version.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "0193e2a0-…", "code": "AF-2026-000002", "previousCode": "ANT-0002", "description": "Servidor de archivos Dell PowerEdge",
  "serial": "SN7Q2K9", "custodian": "Tecnología", "origin": "CARGA_INICIAL", "reference": "FAC 33-0912", "status": "ACTIVO",
  "class": { "id": "…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333 }, "rateBp": 3333,
  "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" },
  "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
  "expenseAccount": { "id": "…", "code": "612010146", "name": "Depreciación de Equipo de Computación" },
  "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" }, "costCenter": { "id": "…", "code": "06", "name": "Tecnología" },
  "businessLine": null, "acquisitionDate": "2024-06-20", "startMonth": "2024-07", "cost": 4200000,
  "openingAccumulated": 2099790, "depreciatedThrough": "2025-12", "firstMonth": "2026-01",
  "accumulated": 2099790, "bookValue": 2100210, "depreciation": [],
  "voidReason": null, "voidedAt": null, "voidedBy": null, "voidedByName": null,
  "createdAt": "2026-12-07T15:00:00Z", "createdBy": "…", "createdByName": "Contador Demo",
  "updatedAt": "2026-12-07T15:00:00Z", "updatedBy": "…", "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-003-01 | The asset's page | The seeded server (ANT-0002) | Open it from the master | Its data, values, accounts and the empty monthly depreciation | Book value Q21,002.10; "depreciado hasta 12/2025" | e2e |
| TC-AST-003-02 | Body | An opening asset with an opening amount, and a fully depreciated one | `GET` each | `200`, `ETag: "1"` | Every field of the sample; `firstMonth` the month after `depreciatedThrough`, and `null` for the fully depreciated one; an asset without opening amount has `firstMonth` its start month; `depreciation` empty | api |
| TC-AST-003-03 | Not found | none | A random UUID; `abc` | `404 RESOURCE_NOT_FOUND` each | | api |
| TC-AST-003-04 | No permission and tenant isolation | Tenants A and B | `GET` A's asset as B; as a user of A without `fixed_asset.read` | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` | | api |
| TC-AST-003-06 | Its depreciation (stage 4) | An asset depreciated for June | `GET` | `depreciation` with June, its amount and `entryNumber` `DEP-2026-000001`; `accumulated` and `bookValue` count it; after the run's void, empty again | Covered by TC-AST-007-01 and TC-AST-009-01 | api |
| TC-AST-003-07 | The months on screen (stage 4) | January 2026 generated for the seeded assets (UC-AST-007) | Open ANT-0002's page; its month's entry; the entry's document | One row "01/2026" with the entry `DEP-…`; the note that its figures are frozen and no "Anular" (UC-AST-005 E12); the entry's page; "Depreciación" | The finance manager voids the run afterwards | e2e |
| TC-AST-003-08 | Its movements (slice 19b) | An asset with a waiting transfer; another with none | `GET` as another holder of `fixed_asset.move`; approve the transfer; `GET` as a reader; `GET` the other | `pendingMovement` the transfer, `movements` one row with `mayDecide` true; then no `pendingMovement`, the asset at 0201, the movement `APROBADO` with its `effectiveDate`; `movements` empty | | api |
| TC-AST-003-05 | An invoice asset (stage 2) | A pending asset of a posted invoice | `GET` | `200` with `status` `PENDIENTE`, `invoice` (number `CMP-2026-000001`, `lineNo`, `supplierName`), no `startMonth` nor `firstMonth`, the line's description | Covered by TC-AST-004-02 | api |

### UC-AST-004: Complete a pending asset

**Goal:** The accountant gives an asset that came from a supplier invoice its location and its start month, so it starts depreciating.

**Description:** Posting a supplier invoice with an `ACTIVO_FIJO` line created one `PENDIENTE` asset per whole unit of the line (BR-AST-005; UC-PAY-003 as revised): its cost the line's base divided by the units, the last unit taking the remaining cents; its acquisition date the invoice date; its asset account the line's, which names its class (one class per asset account, BR-AST-001) and so its rate (the class's); its description the line's; its AF code from the counter of the business date's year (BR-NUM-002); an `audit_event` `fixed_asset.create` each. Completing it confirms that class (decision 1 of the 19 list: the class is fixed at the invoice, BR-AST-007; another class answers `AST_CLASS_ACCOUNT_MISMATCH`) and sets its branch, cost centre, optional business line, start month and, if sent, a new description (BR-AST-006). The asset becomes `ACTIVO` and depreciates from its start month (stage 4). A pending asset is not depreciated and does not hold the close (decision 6); it is cancelled only by its invoice's void (BR-AST-013; UC-PAY-004 as revised).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Completar" on a pending asset's page, or on the master's tab "Por completar" |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.update`; the asset `PENDIENTE`.

**Postconditions (Success):** The asset `ACTIVO` with its location and start month at its class's rate, `version` + 1; an `audit_event` `fixed_asset.complete`.

**Rules:** BR-AST-006, BR-AST-007

**Prototype:** none: V136 creates an asset by hand picking an invoice (`assetAdd` L3758, not ported, c-119 b).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Completar" on a pending asset: the dialog shows its class (read only, the invoice line's), "Sucursal", "Centro de costo", "Línea de negocio" (optional), "Mes de inicio" (the month after the acquisition by default) and "Descripción"; "Completar" |
| 2 | Web | Sends `POST /api/v1/fixed-assets/{id}/complete` with `If-Match` |
| 3 | System | Validates the body |
| 4 | System | Locks the asset `FOR NO KEY UPDATE`; checks the version, the status and the class; reads the branch, cost centre and business line `FOR SHARE`; checks the start month, the dimensions the class's expense account requires, and, when the start month is at or before the current month (Guatemala), holds its period open through `ledger.api.Postings.checkPeriod` on its last day |
| 5 | System | Updates the asset to `ACTIVO` with the class's rate, `version` + 1; writes the `audit_event` |
| 6 | System | Answers `200` with the asset as UC-AST-003 and its `ETag` |
| 7 | Web | "Activo completado."; the page shows it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`classId`, `branchId`, `costCenterId`, `startMonth`; `description` `null` or blank), `INVALID_FORMAT` (an id; a month not `YYYY-MM`), `TOO_LONG` (`description` 200), `UNKNOWN_FIELD` (any other) |

**E3: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: Not pending** (at Step 4) [api] `AST_ASSET_NOT_PENDING` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The asset is `ACTIVO` (completed already, or an opening asset) or `ANULADO`: `409` with `params.status` |

**E5: Another class** (at Step 4) `AST_CLASS_ACCOUNT_MISMATCH` (BR-AST-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` is not the asset's class (the one whose asset account is the invoice line's): `422` with `params.classId` the asset's class; to put it in another class the invoice is voided and recorded again on that class's account |

**E6: Location not allowed** (at Step 4) `VALIDATION_FAILED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId`, `costCenterId` or `businessLineId` not a value of the company: `REFERENCE_NOT_FOUND`; inactive: `REFERENCE_INACTIVE`; the asset's class made inactive since: `REFERENCE_INACTIVE` on `classId` |

**E7: Start month before the acquisition** (at Step 4) `VALIDATION_FAILED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `startMonth` before the acquisition month: `OUT_OF_RANGE` with `min` the acquisition month |

**E8: A dimension the class's expense account requires** (at Step 4) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The class's expense account requires a business line not sent, or a project (an asset carries none): `422` with `params.dimension` |

**E9: The start month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The start month is at or before the current month and its period is closed or not opened: `409` with `params.year` and `month`; a month already closed would never get its depreciation |

**E10: Stale or missing version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs: `412` with `params.current`; missing: `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds the period past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A start month in the future** (at Step 4) (provisional a-68 c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A start month after the current month is accepted without a period check: its close cannot come before it exists |

#### API Endpoint

`POST /api/v1/fixed-assets/{id}/complete`: synchronous. **`If-Match` required.** No `Idempotency-Key` (`If-Match` makes a repeat answer `412` or `409`). Body: `classId`, `branchId`, `costCenterId` (required), `businessLineId` (optional), `startMonth` (`YYYY-MM`, required), `description` (optional; absent keeps the invoice line's).

**Sample Request** (`If-Match: "1"`)

```json
{ "classId": "…", "branchId": "…", "costCenterId": "…", "businessLineId": null, "startMonth": "2026-07",
  "description": "Laptop Lenovo T14" }
```

**Sample Response** `200`, `ETag: "2"`: the asset as UC-AST-003, `status` `ACTIVO`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_NOT_PENDING` (409), `AST_CLASS_ACCOUNT_MISMATCH` (422), `AST_DIMENSION_REQUIRED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-004-01 | Complete and audit | A pending asset of an invoice dated 10/06/2026 | `classId` its class, branch 0101, cost centre 06, business line 01, `startMonth` `2026-07`, a description; then another with `startMonth` `2026-06` and no business line | `200`, `ETag: "2"`, `ACTIVO` | The location, `startMonth` and `firstMonth` 2026-07, `rateBp` the class's, the description trimmed; one `audit_event` `fixed_asset.complete`; the second keeps the line's description | api |
| TC-AST-004-02 | An invoice posts its pending assets (BR-AST-005) | A class COMP; an invoice with a `GASTO` line and an asset line of three units on 121010103 | Record it (UC-PAY-003) | Three `PENDIENTE` assets of line 2 | Costs the base ÷ 3, the last with the remaining cents; dated the invoice date; class COMP at 3333; codes `AF-2026-000001..3`; three `audit_event` `fixed_asset.create`; listed by `status=PENDIENTE` and `invoiceId`; the page's `invoice`; in the book at the month's end | api |
| TC-AST-004-03 | Refusals | A pending asset; another company | Without `fixed_asset.update`; a body with a bad id, a bad month and an unknown field; another company's asset; a random id; `If-Match: "7"`; class MOB; a random branch and an inactive cost centre; `startMonth` `2026-05`; the expense account requiring a business line; June closed with `startMonth` `2026-06`; an asset completed already | `403`; `400` with every field; `404`; `404`; `412`; `422 AST_CLASS_ACCOUNT_MISMATCH` with the asset's class; `400` `REFERENCE_NOT_FOUND` and `REFERENCE_INACTIVE`; `400` `OUT_OF_RANGE` with `min` `2026-06`; `422 AST_DIMENSION_REQUIRED`; `409 JRN_PERIOD_CLOSED`; `409 AST_ASSET_NOT_PENDING` with `status` `ACTIVO` | The asset stays `PENDIENTE` | api |
| TC-AST-004-04 | The invoice's void (BR-AST-013) | An invoice with two pending assets, one completed | The finance user voids it (UC-PAY-004) | Both `ANULADO` with the invoice's reason, `voidedBy` and `voidedAt` | Two `audit_event` `fixed_asset.void`; a completion afterwards `409 AST_ASSET_NOT_PENDING`; an invoice without asset lines voids as before | api |
| TC-AST-004-05 | The database (BR-AST-005, BR-AST-007, BR-AST-013) | An invoice with a `GASTO` line and two pending assets | As the owner role, each in a transaction rolled back with the deferred checks immediate: a pending asset's description; its completion with its cost changed; `ACTIVO` without location; its line; `ANULADO` (with its reason) while its invoice is posted; a third asset on the line; an asset on the `GASTO` line; an opening asset naming the line; the class's asset account changed; the invoice voided with its assets live; then the assets and the invoice voided together | Each refused by its own message; the last passes | The guard, the checks, the deferred invoice check and `supplier_invoice_fixed_asset_tg` | api |
| TC-AST-004-06 | Complete on screen | A pending asset of an invoice the accountant records with one laptop on 121010103, dated today | "Por completar", "Completar" on its row, "Sucursal" 0101, "Centro de costo" 06, "Completar" | "Activo completado."; the row leaves the tab | The dialog shows the class COMP and the next month as "Mes de inicio" (A1: a future month); the page shows `Activo` and the invoice's number, with no "Completar" and no "Anular" (E11); the finance manager voids the invoice afterwards | e2e |
| TC-AST-004-07 | Not voided while depreciated (BR-AST-013, stage 4) | A completed invoice asset depreciated for June | Void the invoice; void June's run by another person; void the invoice | `409 AST_ASSET_DEPRECIATED` with the asset's code; `200`; `200`, the asset `ANULADO` | Also TC-PAY-004-18 | api |
| TC-AST-004-08 | The invoice's void refused by the database while its asset is depreciated (BR-AST-013) | A completed invoice asset depreciated for June | As the owner role, rolled back: the invoice alone set `ANULADA` with `supplier_invoice_fixed_asset_tg` immediate; the asset and the invoice voided together | Refused: "a voided invoice has no live fixed asset"; refused: "keeps its figures and is not voided" (`fixed_asset_depreciated_tg`) | The asset `ACTIVO`; the application's answer is TC-AST-004-07, the manual journal void refuses a document's entry (`JRN_ENTRY_BELONGS_TO_DOCUMENT`) | api |
| TC-AST-004-09 | A late invoice's asset keeps the invoice date (slice 13b, BR-JRN-018; ADR-0023 amendment 1, point 6, accepted as built, provisional on card a-77) | 15 June, May closed | An invoice dated 20 May with one `ACTIVO_FIJO` unit; the asset book at 31 May | `201`; its entry dated 15 June with `document_date` 20 May; the pending asset's acquisition date 20 May; May's book lists it under its class | The ledger shows the asset's cost only in June (the difference point 6 accepts for the closed month) | api |
| TC-AST-004-10 | Not voided while a movement of its asset waits (BR-AST-013, slice 19b) | A completed invoice asset with a transfer requested | Void the invoice; reject the transfer as another holder; void the invoice | `409 AST_MOVEMENT_PENDING` with the movement's code; `200`; `200`, the asset `ANULADO` | Also TC-PAY-004-19 | api |

### UC-AST-005: Change an asset, or void a mistaken opening asset

**Goal:** The accountant corrects an asset's data and, while nothing has been depreciated, its class and amounts; or takes out an opening asset loaded by mistake.

**Description:** A merge patch of an `ACTIVO` asset (a `PENDIENTE` one is completed instead, UC-AST-004). Always changeable: `description`, `serial`, `custodian` and, on an opening asset, `previousCode` and `reference`. Changeable while the asset has no live depreciation, which until stage 4 is always: `classId` (an opening asset's class; its asset account follows it, BR-AST-006, and its rate becomes the new class's unless `rateBp` is sent), `rateBp` (above 0, at most the class's, BR-AST-002, provisional a-76), `businessLineId`, `startMonth`, and an opening asset's `acquisitionDate`, `cost`, `openingAccumulated` and `depreciatedThrough` (BR-AST-008). Never changeable here: the code, the origin, the branch and the cost centre (an `ACTIVO` asset moves only by slice 19b's transfer; the database refuses it too). The result is checked as the opening load checks a row: the start month not before the acquisition month, the opening amount 0 to the cost with its month named exactly when above 0 and not before the start month, the acquisition date not after today, the dimensions the class's expense account requires (BR-AST-006), and, when the first month or the remaining value changed, the first month not in a closed period (BR-AST-008). Since stage 4, a change of those fields (`classId`, `rateBp`, `businessLineId`, `startMonth`, `acquisitionDate`, `cost`, `openingAccumulated`, `depreciatedThrough`) of an asset with a live depreciation, or its void, answers `AST_ASSET_DEPRECIATED` (E12); its runs are voided first (UC-AST-009).

**The void of a mistaken opening asset (decision 9 of the 19 list):** `status` `ANULADO` with a `reason`; the asset then never changes again and leaves the register's default view, the book and (from stage 5) the close's check, which it would otherwise hold until depreciated. An opening asset posts nothing (c-120 a), yet its void follows BR-APR-007 like every other void: whoever loaded it does not void it, the administrator included, and another holder of `fixed_asset.update` does (E13; the user's decision 2026-12-08, replacing the stage 1 text that let the loader take it out). An invoice asset (stage 2) is cancelled only by its invoice's void (BR-AST-013), and keeps what its invoice line set: its class, rate, cost and acquisition date, and it has no previous code, reference nor opening amount (E11); its description, serial, custodian, business line and start month change as an opening asset's.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Editar" or "Anular carga" on the asset's page |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.update`; the asset `ACTIVO`.

**Postconditions (Success):** The asset changed, `version` + 1; an `audit_event` `fixed_asset.update` with the changed fields before and after, or `fixed_asset.void` (WARNING) with the reason.

**Rules:** BR-AST-002, BR-AST-005, BR-AST-006, BR-AST-008, BR-AST-011, BR-AST-013, BR-AST-016, BR-APR-007

**Revision 19b stage 1 (BR-AST-016, BR-AST-008):** an opening asset is not voided while a movement of it waits (E14); its other fields still change. The branch and cost centre change only through an approved transfer (UC-AST-013).

**Prototype:** none (V136 edits no asset).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" on the asset's page: the dialog shows the fields; changes some; "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/fixed-assets/{id}` with the fields changed and `If-Match` |
| 3 | System | Validates the body (types, limits, unknown fields) |
| 4 | System | Locks the asset `FOR NO KEY UPDATE`; checks the version and its status; reads the new class (not locked: the application cannot change a class, and the database checks it again) and the business line (`FOR SHARE`) when sent; merges the change and checks the result (the rate, the months, the amounts, the dimensions); when the first month or the remaining value changed and the first month is at or before the current month (Guatemala), holds its period through `ledger.api.Postings.checkPeriod` on its last day, so a close waits |
| 5 | System | Updates the asset, `version` + 1; writes the `audit_event` |
| 6 | System | Answers `200` with the asset as UC-AST-003 and its `ETag` |
| 7 | Web | "Activo actualizado."; the page shows it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.update` |
| 2 | Web | A user without it sees no "Editar" nor "Anular carga" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`description` sent `null` or blank; `reason` with `status`), `INVALID_FORMAT` (an id, a date, a month not `YYYY-MM`, an amount not an integer; a control character), `TOO_LONG` (`description` 200, `serial` 60, `custodian` 100, `previousCode` 40, `reference` 100, `reason` 500), `OUT_OF_RANGE` (`cost` 0 or above 100 000 000 000 000 cents; `openingAccumulated` below 0; `rateBp` 0 or above 10 000), `NOT_ALLOWED_VALUE` (`status` other than `ANULADO`; a field sent with `status`; `reason` without `status`), `UNKNOWN_FIELD` (`code`, `origin`, `branchId`, `costCenterId`, any other) |

**E3: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E4: The asset is `ANULADO`, `PENDIENTE` or, since slice 19b stage 2, `BAJA`** (at Step 4) [api] `AST_ASSET_STATUS_INVALID` (BR-AST-008, BR-AST-006, BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` (`ANULADO`, or `PENDIENTE`: complete it first, UC-AST-004); nothing changes (the database refuses it too) |
| 2 | Web | An `ANULADO` asset's page offers no action |

**E5: Class or rate not allowed** (at Step 4) `VALIDATION_FAILED` (BR-AST-002, BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` not a class of the company: `REFERENCE_NOT_FOUND`; an inactive class: `REFERENCE_INACTIVE`; `businessLineId` not found or inactive: the same codes; `rateBp` above the class's: `OUT_OF_RANGE` with `max` the class's rate |

**E6: A dimension the class's expense account requires** (at Step 4) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the change the class's expense account requires a business line the asset does not carry, or a project (an asset carries none): `422` with `params.dimension` (`BUSINESS_LINE`, `PROJECT`) |
| 2 | Web | Says the class's depreciation account requires that dimension |

**E7: Inconsistent amounts or months** (at Step 4) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The merged asset breaks a check: `acquisitionDate` after today (`OUT_OF_RANGE` with `max`); `startMonth` before the acquisition month (`OUT_OF_RANGE` with `min`); `openingAccumulated` above the cost (`OUT_OF_RANGE` with `max`); `depreciatedThrough` missing while `openingAccumulated` is above 0 (`REQUIRED`), sent while it is 0 (`NOT_ALLOWED_VALUE`), or before `startMonth` (`OUT_OF_RANGE` with `min`). Each error names the field the request sent, or the stored field it conflicts with |

**E8: The first month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The asset's new first month is at or before the current month and its period is closed (`409 JRN_PERIOD_CLOSED`) or not opened (`409 JRN_PERIOD_MISSING`), with `params.year` and `month`: a month already closed would never get its depreciation; nothing changes |

**E9: Stale or missing version** (at Step 4) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the stored version: `412` with `params.current`; missing: `428` |
| 2 | Web | Reloads the asset and asks to review the change |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds the period past the lock timeout: `503` with `Retry-After: 1` |

**E11: An invoice asset's fixed fields, or its void** (at Step 4) `VALIDATION_FAILED`, `AST_ASSET_STATUS_INVALID` (BR-AST-005, BR-AST-013; slice 19a stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On an asset of origin `FACTURA`: `previousCode`, `reference`, `depreciatedThrough` or an `openingAccumulated` above 0 sent, or a `classId`, `rateBp`, `acquisitionDate` or `cost` other than the stored one: `400` with `NOT_ALLOWED_VALUE` and `params.origin` `FACTURA` on each; `status` `ANULADO`: `409 AST_ASSET_STATUS_INVALID` with `params.status` and `params.origin` `FACTURA` (only its invoice's void cancels it); nothing changes |

**E12: The asset has a live depreciation** (at Step 4, under the asset's lock) `AST_ASSET_DEPRECIATED` (BR-AST-006, BR-AST-011; slice 19a stage 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field the depreciation freezes is sent with another value, or `status` `ANULADO`, while the asset has a live depreciation line: `409` with `params.code` and, for a change, `params.fields` (the frozen fields sent, in name order); nothing changes. The database refuses it too (`fixed_asset_depreciated_tg`). The fields that never freeze (`description`, `serial`, `custodian`, `previousCode`, `reference`) still change |

**E13: The loader voids an opening asset** (at Step 4, under the asset's lock, before E12) `JRN_VOID_BY_AUTHOR` (BR-APR-007; the user's decision 2026-12-08)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` `ANULADO` sent by the person who loaded the asset (its `createdBy`), whatever their profile: `422` with `params.document` `FIXED_ASSET`; nothing changes. The database refuses it too (`fixed_asset_void_author_tg`, `V20261208160000__ast_opening_void_author`). The loader still changes the asset's other fields |
| 2 | Web | On the asset's page "Anular" shows disabled, with "Usted lo cargó: debe anularlo otra persona." |

**E14: A movement of the asset waits** (at Step 4, under the asset's lock, after E13) `AST_MOVEMENT_PENDING` (BR-AST-016, BR-AST-008; slice 19b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` `ANULADO` while a movement of the asset is `PENDIENTE`, or (slice 19c) an approved authorisation of its sale is in force today: `409` with `params.movementId` and `params.code`; nothing changes; the movement is decided first (an authorisation is cancelled, UC-AST-016, or lapses). The database refuses both too (`fixed_asset_guard`: a waiting one since `V20261209002000`; one in force on the void's date, `voided_at` in Guatemala, since `V20261210100000`). Tested by TC-AST-005-17, TC-AST-005-18 |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field sent equals the stored one: `200` with the asset as it is, the same version, no `audit_event` |

**A2: Void a mistaken opening asset** (at Step 1) (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular carga" on an opening asset's page: the confirmation "Anular el activo {código}. Úselo solo para un activo cargado por error: deja de contar en el registro y en el libro, y no se puede revertir." with "Motivo" (required); "Anular" |
| 2 | Web | Sends `{ "status": "ANULADO", "reason": "…" }` with `If-Match` |
| 3 | System | Checks the voider is not the loader (E13); sets `ANULADO` with the reason, the time and the user; `audit_event` `fixed_asset.void` (WARNING); answers `200` |
| 4 | Web | "Activo anulado."; the page shows the state and the reason, with no action |

**A3: A class change** (at Step 4) (BR-AST-006, BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` changes on an opening asset: its asset account becomes the new class's; its rate becomes the new class's unless `rateBp` is sent (E5 when above) |

#### API Endpoint

`PATCH /api/v1/fixed-assets/{id}`: synchronous, a merge patch (`application/json`). **`If-Match` required.** No `Idempotency-Key` (`If-Match` makes a repeat harmless). Body fields: `description`, `serial`, `custodian`, `previousCode`, `reference` (texts trimmed; `null` clears the optional ones), `classId`, `rateBp`, `businessLineId` (`null` clears it), `startMonth` (`YYYY-MM`), `acquisitionDate`, `cost`, `openingAccumulated`, `depreciatedThrough` (`YYYY-MM` or `null`); or `status` (`ANULADO`) with `reason`.

**Sample Request**

```json
{ "custodian": "Jefatura de tecnología", "rateBp": 2500 }
```

**Sample Response** `200`, `ETag: "2"`: the asset as UC-AST-003.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_STATUS_INVALID` (409), `AST_ASSET_DEPRECIATED` (409, stage 4), `AST_MOVEMENT_PENDING` (409, E14, slice 19b), `AST_DIMENSION_REQUIRED` (422), `JRN_VOID_BY_AUTHOR` (422, E13), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-005-01 | Edit on screen | The seeded desks (ANT-0003); the accountant | "Editar", change the custodian, "Guardar"; in `finally` the custodian back | "Activo actualizado."; the page shows it | | e2e |
| TC-AST-005-02 | Change and audit | An opening asset | `{ "description": "…", "serial": null, "custodian": "…" }` | `200`, `version` 2, `ETag: "2"` | The fields changed, `serial` cleared; one `audit_event` `fixed_asset.update` with before and after of the three fields only | api |
| TC-AST-005-03 | Class, rate and amounts (A3, BR-AST-002, BR-AST-006) | A COMP asset at 3333 | `classId` MOB; then `rateBp` 1500; then `rateBp` 2500 with MOB at 2000; then `cost`, `openingAccumulated` and `depreciatedThrough` changed together | `200` with MOB's asset account and rate 2000; `200` with 1500; `400` `OUT_OF_RANGE` on `rateBp` with `max` 2000; `200` | `assetAccount` follows the class; the book value follows the amounts | api |
| TC-AST-005-04 | Validation (E2, E7) | An opening asset with an opening amount | `description` `null`; `code`; `branchId`; `status` `ACTIVO`; `status` `ANULADO` without `reason`; `status` with `custodian`; `startMonth` `2026-13`; `startMonth` before the acquisition; `openingAccumulated` above the cost; `openingAccumulated` 0 with `depreciatedThrough` kept; `acquisitionDate` tomorrow | `400 VALIDATION_FAILED` each, the field and code of E2 or E7 | Nothing changes | api |
| TC-AST-005-05 | References (E5) | An inactive class and an inactive business line (owner role) | `classId` random; `classId` the inactive class; `businessLineId` the inactive line | `400` `REFERENCE_NOT_FOUND`; `REFERENCE_INACTIVE`; `REFERENCE_INACTIVE` | | api |
| TC-AST-005-06 | Dimension required (E6) | MOB's expense account requiring a business line and LAV's a project (owner role) | Clear the business line of a MOB asset; move an asset to LAV | `422 AST_DIMENSION_REQUIRED` with `dimension` `BUSINESS_LINE`; with `PROJECT` | Nothing changes | api |
| TC-AST-005-07 | Closed and missing periods (E8) | 2026 open with January closed; 2025 not opened; an asset depreciated through 2025-11 | `depreciatedThrough` `2025-12` (first month January, closed); `depreciatedThrough` `2025-10` (first month November 2025, no period); `startMonth` and amounts making it fully depreciated in a closed month; `startMonth` in 2027 with no opening amount | `409 JRN_PERIOD_CLOSED` with year 2026 and month 1; `409 JRN_PERIOD_MISSING` with 2025 and 11; `200` (nothing left to depreciate); `200` (a future month is not checked) | | api |
| TC-AST-005-08 | Void a mistaken opening asset (A2, E4) | An opening asset | `{ "status": "ANULADO", "reason": "Cargado dos veces" }`; then any change | `200` `ANULADO` with the reason, `voidedBy`, `voidedAt`; then `409 AST_ASSET_STATUS_INVALID` with `status` `ANULADO` | One `audit_event` `fixed_asset.void` (WARNING) with the reason (an asset whose loader is not the voider: E13 is TC-AST-005-15); as the owner role, an update of an `ANULADO` asset, a change of an `ACTIVO` asset's branch a status back to `ACTIVO` and a void that also changes the cost are refused by the guard | api |
| TC-AST-005-09 | Nothing changes (A1) | An opening asset | Its own custodian | `200`, the same version | No `audit_event` | api |
| TC-AST-005-10 | Stale and missing version | An opening asset changed once | `If-Match: "1"`; no `If-Match` | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | | api |
| TC-AST-005-11 | No permission and tenant isolation | Tenants A and B | As a reader of A (`fixed_asset.read` only); as B's accountant on A's asset | `403 AUTH_FORBIDDEN` with `fixed_asset.update`; `404 RESOURCE_NOT_FOUND` | A's asset unchanged | api |
| TC-AST-005-13 | An invoice asset (E4, E11; stage 2) | A pending asset of a posted invoice | A change while pending; complete it; then `cost`, `acquisitionDate`, `classId` and `rateBp` together; `status` `ANULADO`; `serial`, `custodian` and `startMonth` | `409 AST_ASSET_STATUS_INVALID` with `status` `PENDIENTE`; `200`; `400` with four `NOT_ALLOWED_VALUE` (`origin` `FACTURA`); `409 AST_ASSET_STATUS_INVALID` with `origin` `FACTURA`; `200` | | api |
| TC-AST-005-14 | A live depreciation freezes it (E12, stage 4) | An asset depreciated for June | `cost`; `status` `ANULADO` with a reason; `serial` and `custodian`; after the run's void, `cost` again | `409 AST_ASSET_DEPRECIATED` with `fields` [`cost`]; `409 AST_ASSET_DEPRECIATED`; `200`; `200` | The database's freeze: TC-AST-007-05 | api |
| TC-AST-005-15 | The loader does not void it (E13, BR-APR-007) | An opening asset loaded by the administrator, who holds every asset permission | Its void by the administrator; a change of its custodian by the administrator; as the owner role, its void naming the loader as voider and, rolled back, another voider; its void by another holder of `fixed_asset.update` | `422 JRN_VOID_BY_AUTHOR` with `document` `FIXED_ASSET`, the asset `ACTIVO` and no `audit_event`; `200`; the guard refuses the first ("does not void it") and passes the second; `200` `ANULADO` | | api |
| TC-AST-005-16 | The loader's "Anular" on screen (E13) | Two assets the second company's administrator loads (TC-AST-006-01) | The administrator opens one | "Anular" disabled, with "Usted lo cargó: debe anularlo otra persona." | The external accountant voids both in `finally` | e2e |
| TC-AST-005-17 | Not voided while a movement waits (E14, slice 19b) | An opening asset with a waiting transfer | Its void by the accountant; its custodian changed; as the owner role, its void | `409 AST_MOVEMENT_PENDING` with the movement; `200`; refused by `fixed_asset_guard` | | api |
| TC-AST-005-18 | Not voided while an authorisation of its sale is in force (E14, slice 19c) | An opening asset with an approved `VENTA` in force through 31/07/2026 | Its void by the administrator; as the owner role, its void dated 31/07/2026 23:30 in Guatemala, then 01/08/2026 00:30 | `409 AST_MOVEMENT_PENDING` with the authorisation; refused by `fixed_asset_guard`; then passes every guard (the attempt rolled back) | Refused only while in force | api |
| TC-AST-005-12 | The asset guard (BR-AST-002, BR-AST-006, BR-AST-008) | An opening asset of COMP; OTR made inactive (owner role) | As the owner role: its asset account to MOB's; its rate to 4000; its code; its origin; a version step of 2 and of 0; an opening amount above the cost; an insert into OTR; an insert `ANULADO` | Each refused by the database; a valid insert passes | The guard's and the constraints' messages | api |

### UC-AST-006: Load existing assets

**Goal:** The accountant loads the assets the company owned before it starts on the system, with the depreciation already counted, so the register and the book start complete.

**Description:** From 1 to 200 assets in one request, all or none, without an entry (c-120 a: the ledger gets its opening balances from the go-live's opening-balances import, and the book compares them, BR-AST-012). **How the file travels** (the statement import's pattern, UC-TRE-009): the browser reads a CSV file with a header row, by column name (`clase`, `descripcion`, `serie`, `custodio`, `codigo_anterior`, `referencia`, `fecha_adquisicion` `DD/MM/YYYY`, `costo`, `depreciacion_acumulada`, `depreciado_hasta` `MM/YYYY`, `mes_inicio` `MM/YYYY`, `tasa` (percent, optional), `sucursal`, `centro_costo`, `linea_negocio`; the amounts in quetzales with a point for decimals, turned into cents from the decimal text, never through a floating-point number), shows a preview of every row with its errors, and sends the rows as JSON with codes, not ids: the server resolves the class, branch, cost centre and business line codes. The file is not kept: its name, its SHA-256 (computed by the browser) and the row count go into the audit events. Each asset gets its code `AF-YYYY-NNNNNN` from the counter of the business date's year (BR-NUM-002), in the request's order, origin `CARGA_INICIAL`, status `ACTIVO`, on its class's asset account (BR-AST-006), at its own rate or its class's (BR-AST-002: never above it, provisional a-76: whether an opening asset keeps a rate other than its class's is the accountant's card a-76, built as recommended until it is answered). Its first month is not in a closed period (BR-AST-008); a fully depreciated asset and an asset whose first month is after the current month hold no period. A second load of the same file is not detected (no key on the previous code, a choice of the 19 list): an asset loaded twice is voided (UC-AST-005, A2).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Carga inicial" on the master: picks the CSV file, checks the preview, "Cargar" |

**Preconditions:** Permissions `fixed_asset.read` and `fixed_asset.import`; the classes exist (BR-AST-001).

**Postconditions (Success):** The assets `ACTIVO` with their codes; one `audit_event` `fixed_asset.load` per asset with its fields, the file's name and SHA-256 and the row's index.

**Rules:** BR-AST-002, BR-AST-006, BR-AST-008

**Prototype:** none (V136 has no opening load; the demo seed `seedAssets` L4037 is inactive).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Carga inicial", downloads the template if needed ("Descargar plantilla"), picks the file |
| 2 | Web | Reads the file by its header names, checks each row against the class list (UC-AST-001) and the formats, and shows the preview: each row's class, description, acquisition date, cost, accumulated depreciation, book value, months, rate, location, and its errors; the count and the totals |
| 3 | User | "Cargar" (only with no row marked) |
| 4 | Web | Sends `POST /api/v1/fixed-assets/opening-load` with the rows and an `Idempotency-Key` |
| 5 | System | Validates the body (types, limits, formats, each row's own consistency; unknown fields refused) |
| 6 | System | Reads the classes (active, by code; not locked, as in UC-AST-005), the branches, cost centres and business lines (active, by code, `FOR SHARE`) and the expense accounts' required dimensions; checks each row's rate against its class and its dimensions against its class's expense account; for each distinct first month at or before the current month (Guatemala) of an asset with value remaining, holds its period through `ledger.api.Postings.checkPeriod` on its last day |
| 7 | System | Takes each asset's code from `numbering` (AF, the business date's year) and inserts it; writes one `audit_event` per asset |
| 8 | System | Answers `201` with the count and each row's asset id and code |
| 9 | Web | "Se cargaron {n} activos." and opens the master |

#### Error Flows

**E1: No permission** (at Step 5) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.import` |
| 2 | Web | A user without it sees no "Carga inicial" |

**E2: Invalid body** (at Step 5) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer, on its path (`rows[3].cost`): `REQUIRED` (`rows`; a row's `classCode`, `description`, `acquisitionDate`, `cost`, `openingAccumulated`, `startMonth`, `branchCode`, `costCenterCode`; `depreciatedThrough` when `openingAccumulated` is above 0), `INVALID_FORMAT` (a date, a month not `YYYY-MM`, an amount not an integer, `fileSha256` not 64 hexadecimal characters, a control character), `TOO_LONG` (`rows` over 200; `description` 200, `serial` 60, `custodian` 100, `previousCode` 40, `reference` 100, `fileName` 200, a code 20), `OUT_OF_RANGE` (`rows` empty; `cost` 0 or above 100 000 000 000 000 cents; `openingAccumulated` below 0 or above the cost; `rateBp` 0 or above 10 000; `acquisitionDate` after today; `startMonth` before the acquisition month; `depreciatedThrough` before `startMonth`), `NOT_ALLOWED_VALUE` (`depreciatedThrough` with `openingAccumulated` 0), `UNKNOWN_FIELD` |
| 2 | Web | The preview marks the same rows before anything is sent |

**E3: Unknown or inactive codes** (at Step 6) `VALIDATION_FAILED` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row's `classCode`, `branchCode`, `costCenterCode` or `businessLineCode` names no value of the company (`REFERENCE_NOT_FOUND`) or an inactive one (`REFERENCE_INACTIVE`), on the row's path; every such error in one answer; nothing is loaded |

**E4: A rate above the class's** (at Step 6) `VALIDATION_FAILED` (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rows[n].rateBp` above its class's rate: `OUT_OF_RANGE` with `max` the class's rate |

**E5: A dimension the class's expense account requires** (at Step 6) `AST_DIMENSION_REQUIRED` (BR-AST-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first row (in order) whose class's expense account requires a business line it lacks, or a project: `422` with `params.index` and `params.dimension`; nothing is loaded |

**E6: A first month in a closed or missing period** (at Step 6) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-AST-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first month of a row with value remaining is at or before the current month and its period is closed or not opened: `409` with `params.year` and `month` (the earliest such month); nothing is loaded |
| 2 | Web | Says that month is closed: the asset's depreciation through it must be in the loaded amount, or the month reopened |

**E7: Missing, replayed or reused key** (at Step 4) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-009 E9: the same key and body answer the stored `201` again, with no asset loaded twice |

**E8: Waited too long for a lock** (at Step 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close holds a period, or another load the AF counter, past the lock timeout: `503` with `Retry-After: 1`; nothing is loaded |

#### Alternative Flows

**A1: An asset without depreciation yet** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `openingAccumulated` 0 and no `depreciatedThrough`: its first month is its start month, which may be after the current month (not checked) |

**A2: A fully depreciated asset** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `openingAccumulated` equals the cost: loaded with book value 0, no period held (nothing to depreciate) |

#### API Endpoint

`POST /api/v1/fixed-assets/opening-load`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`. Body: `fileName` (optional), `fileSha256` (optional), `rows` (1 to 200, each `{ "classCode", "description", "serial", "custodian", "previousCode", "reference", "acquisitionDate", "cost", "openingAccumulated", "depreciatedThrough", "startMonth", "rateBp", "branchCode", "costCenterCode", "businessLineCode" }`; `serial`, `custodian`, `previousCode`, `reference`, `depreciatedThrough`, `rateBp` and `businessLineCode` optional; texts trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "fileName": "activos-iniciales.csv", "fileSha256": "9f2c1b0d4e8a7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b",
  "rows": [ { "classCode": "COMP", "description": "Laptop Lenovo T14", "serial": "PF3XYZ", "custodian": "Contabilidad",
              "previousCode": "EQ-114", "reference": "FAC 4471", "acquisitionDate": "2025-02-10", "cost": 1250000,
              "openingAccumulated": 381909, "depreciatedThrough": "2025-12", "startMonth": "2025-02", "rateBp": 3333,
              "branchCode": "0101", "costCenterCode": "01", "businessLineCode": null } ] }
```

**Sample Response** `201`

```json
{ "count": 1, "items": [ { "index": 0, "id": "0193e2a0-…", "code": "AF-2026-000004" } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `AST_DIMENSION_REQUIRED` (422), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-006-01 | Load a CSV on screen | The second demo company's administrator (whose register the specs may change); a CSV fixture of two rows | "Carga inicial", the file, the preview, "Cargar"; in `finally` the two assets voided by the external accountant, administrator of that company (UC-AST-005 A2, E13: never the loader) | The preview shows two rows and the totals; "Se cargaron 2 activos."; the master lists them | A row with an unknown class is marked in the preview and "Cargar" stays disabled | e2e |
| TC-AST-006-02 | Load and audit | Classes, dimensions, 2026 open | The sample with two rows (one without opening amount, one with) | `201`, `count` 2, codes `AF-YYYY-000001` and `000002` of the business date's year in the rows' order | Each asset `ACTIVO`, `CARGA_INICIAL`, on its class's asset account, `rateBp` the row's or the class's; two `audit_event` `fixed_asset.load` with the file name, SHA-256 and index; UC-AST-003 shows `createdByName` the loader's; the loader's void answers `422 JRN_VOID_BY_AUTHOR` (`FIXED_ASSET`), another holder of `fixed_asset.update` voids it (UC-AST-005 A2, E13) | api |
| TC-AST-006-03 | Validation (E2) | none | `rows` empty; 201 rows; a row missing each required field; `cost` 0; `openingAccumulated` above the cost; `depreciatedThrough` with no amount; an amount with no `depreciatedThrough`; `startMonth` before the acquisition; `depreciatedThrough` before `startMonth`; `acquisitionDate` tomorrow; `startMonth` `2026-13`; `cost` 12.5; an unknown field | `400 VALIDATION_FAILED` each, every error on its row's path in one answer | Nothing loaded | api |
| TC-AST-006-04 | Codes and rate (E3, E4) | An inactive branch (owner role) | Unknown class, branch, cost centre and business line codes in one request; the inactive branch; `rateBp` 4000 for COMP | `400` with `REFERENCE_NOT_FOUND` on the four paths; `REFERENCE_INACTIVE`; `OUT_OF_RANGE` with `max` 3333 | Nothing loaded | api |
| TC-AST-006-05 | Dimension required (E5) | MOB's expense account requiring a business line (owner role) | Two rows, the second MOB without a business line | `422 AST_DIMENSION_REQUIRED` with `index` 1 and `dimension` `BUSINESS_LINE` | Nothing loaded | api |
| TC-AST-006-06 | Periods (E6, A1, A2) | 2026 open with January closed; no 2025 periods | A row depreciated through 2025-12; a row depreciated through 2025-10; a fully depreciated row through 2025-06; a row starting in a month after the current one | `409 JRN_PERIOD_CLOSED` (2026, 1); `409 JRN_PERIOD_MISSING` (2025, 11); `201`; `201` | | api |
| TC-AST-006-07 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, the assets once; `422 IDEMPOTENCY_KEY_REUSED` | One set of audit events | api |
| TC-AST-006-08 | No permission and tenant isolation | Tenants A and B | As a reader (`fixed_asset.read` only); as B, a row with A's class code where B has none | `403 AUTH_FORBIDDEN` with `fixed_asset.import`; `400` `REFERENCE_NOT_FOUND` on `classCode` | Nothing loaded in A | api |

### UC-AST-007: Generate a month's depreciation

**Goal:** The accountant posts the month's depreciation of the company's assets in one entry.

**Description:** For an open month not after the current one (Guatemala), the assets waiting for it (`ACTIVO`, first month at or before it, no live depreciation for it, quota above 0; "Entities") each get their quota (BR-AST-002) and the run posts one entry: origin `ASSETS`, type `DEP` (decision 3; numbered `DEP-YYYY-NNNNNN`, BR-NUM-001), document type `DEPRECIATION_RUN`, dated the month's last day, concept "Depreciación de activos fijos MM/YYYY", reference `YYYY-MM`; one debit per class expense account and one credit per class accumulated account, each per branch, cost centre and business line (BR-AST-009), debits first, each group in account and dimension order. Each asset's amount is kept in the run (`depreciation_line`), with the accounts and dimensions it posted to. An earlier open month with assets waiting is generated first (`AST_EARLIER_MONTH_WAITING`); a closed month is never generated, and its quota is lost (decision 7 of the 19 list, which slice 13's close confirms), so a later month goes ahead once it is closed. A later generation of the same month (its complement) posts only the assets still waiting: an asset completed or loaded since, or one whose run was voided.

| Field | Value |
|---|---|
| Primary Actor | Depreciation generator |
| Trigger | "Generar depreciación" on the screen "Depreciación", choosing the month |

**Preconditions:** Permission `depreciation.post`; the month's period open.

**Postconditions (Success):** A run `CONTABILIZADA` with its lines and its entry `POSTED`; the assets' accumulated depreciation and book value move; an `audit_event` `depreciation_run.create` (INFO) with the month, the asset count, the total and the entry's number.

**Rules:** BR-AST-002, BR-AST-009, BR-NUM-001, BR-JRN-010, BR-JRN-013

**Prototype:** `controlRunDepreciation` (V136 L3527, unreachable): one entry per asset on 6117/1290 for every asset at once; here one aggregated entry per run on each class's accounts.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Depreciación", picks a month (the oldest waiting month by default) and chooses "Generar depreciación" |
| 2 | Web | Sends `POST /api/v1/depreciation-runs` with `{ "year": 2026, "month": 6 }` and an `Idempotency-Key` |
| 3 | System | Checks the permission and the body; the month not after the current one |
| 4 | System | Takes the company's depreciation lock; checks the month's period open, holding it shared (`Postings.checkPeriod`), and that no earlier open month has assets waiting |
| 5 | System | Selects the assets waiting for the month with their class's accounts and quota, locking them `FOR NO KEY UPDATE` in id order |
| 6 | System | Posts the entry through `Postings.post` (the ledger checks the accounts, the dimensions and the lines, and numbers it `DEP-YYYY-NNNNNN`) |
| 7 | System | Inserts the run and one line per asset; writes `depreciation_run.create`; at commit the database checks the run against its entry |
| 8 | System | Answers `201` with the run, `ETag: "1"` |
| 9 | Web | "Depreciación generada: {n} activos, {total}." and the run on top of the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `depreciation.post` |

**E2: Invalid body or a month after the current one** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` missing or outside 2000..2999, `month` missing or outside 1..12, another field: `400` with each field's code; a month after the current one: `OUT_OF_RANGE` on `month` with `params.max` the current month (`YYYY-MM`) |

**E3: The month's period is closed or missing** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year` and `params.month`; nothing is written Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E4: An earlier month waits** (at Step 4) `AST_EARLIER_MONTH_WAITING` (BR-AST-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An open month before it has assets waiting: `409` with the oldest one's `year` and `month` |
| 2 | Web | Offers that month |

**E5: Nothing waits** (at Step 5) `AST_NOTHING_TO_DEPRECIATE` (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No asset waits for the month (all have their live depreciation, or none is depreciable in it): `409` |

**E6: The ledger refuses the entry** (at Step 6) `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `VALIDATION_FAILED` (BR-JRN-011, BR-JRN-013, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A class account made inactive, an asset's branch, cost centre or business line made inactive, a dimension a class's expense account came to require that an asset lacks, or more than 500 lines: the ledger's code and params; nothing is written. The accountant corrects the asset or the account and generates again |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`: `400`; the same key with another body: `422`; while the first is running: `409` |

**E8: Waited too long for a lock** (at Steps 4 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close or another generation holds what it needs past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A replay** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key and body: the first answer again (`201`, the same run); nothing new is posted |

**A2: The month's complement** (at Step 5) (BR-AST-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month already has a live run: only the assets still waiting are posted, in a new run and entry |

**A3: The last quota** (at Step 5) (BR-AST-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset's quota is capped at what remains; once fully depreciated it waits for no later month and its `firstMonth` becomes `null` |

#### API Endpoint

`POST /api/v1/depreciation-runs`: synchronous. **`Idempotency-Key` required.**

**Sample Request**

```json
{ "year": 2026, "month": 6 }
```

**Sample Response** `201`, `ETag: "1"`

```json
{ "id": "0193f…", "year": 2026, "month": 6, "status": "CONTABILIZADA", "assetCount": 2, "total": 41663,
  "entry": { "id": "0193f…", "number": "DEP-2026-000001", "status": "POSTED", "reversalNumber": null },
  "createdAt": "2026-06-15T18:00:00Z", "createdBy": "…", "createdByName": "Contador Demo",
  "voidReason": null, "voidedAt": null, "voidedBy": null, "voidedByName": null, "version": 1 }
```

**Error codes:** `VALIDATION_FAILED` (400), `AST_EARLIER_MONTH_WAITING` (409), `AST_NOTHING_TO_DEPRECIATE` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-007-01 | A month's run | 2026 open, today 2026-06-15; a COMP asset of Q12,000.00 and a MOB asset of Q5,000.00 in Xela with a business line, both starting June; one starting July, one fully depreciated, one whose quota rounds to 0 | Generate June | `201`, `ETag: "1"`, 2 assets, total 41 663, entry `DEP-2026-000001` `POSTED` | The entry `ASSETS`/`DEP` dated 2026-06-30 with four lines: the two expense debits and the two accumulated credits, Xela's with its business line; one `audit_event`; the asset's page and the book (TC-AST-003-06, TC-AST-010-08) | api |
| TC-AST-007-02 | The complement (A2, E5) | June generated | Generate June again; load another asset; generate June | `409 AST_NOTHING_TO_DEPRECIATE`; `201` with one asset, entry `DEP-2026-000002` | | api |
| TC-AST-007-03 | The last quota (A3) | An asset of Q1,000.00 with Q990.00 depreciated through May | Generate June | `201` with total Q10.00 | Book value 0, `firstMonth` `null` | api |
| TC-AST-007-04 | Refusals (E1 to E4, E7, A1) | An asset starting May | July; June; June of 2025 (no period); May after closing it; as a user without the permission; `month` 13 with another field; a replay | `400 OUT_OF_RANGE` on `month`; `409 AST_EARLIER_MONTH_WAITING` with May; `409 JRN_PERIOD_MISSING`; `409 JRN_PERIOD_CLOSED`, after which June goes ahead; `403`; `400`; the same run | | api |
| TC-AST-007-05 | The database (the guards and the agreement) | June generated | As the owner role: the run voided by its generator; the run voided without its entry; its total changed; its entry voided alone; a line into it from a later transaction; its lines turned off while it lives; the asset's cost changed; the asset voided | Each refused by the database | The guards' messages | api |
| TC-AST-007-06 | The line guard (BR-AST-002, BR-AST-009, BR-AST-011) | April, May and June generated for one asset | As the owner role: May's lines turned off while June's live; then June and May voided, a May line off its quota, on another class's accounts, a line before its first month, a May line after a June one in one transaction; a valid May line alone | Each refused with its message; the valid line passes the guard | | api |
| TC-AST-007-07 | Generate on screen | The seeded assets waiting for January 2026 | "Depreciación", "Generar" on the oldest month, "Generar" in the confirmation | "Depreciación generada: 3 activos, Q…" | The run on the list with its entry, no "Anular" for the accountant; the month no longer waiting; the finance manager voids it afterwards | e2e |
| TC-AST-007-08 | One live line per asset and month (BR-AST-002) | An asset depreciated for June; a voided complement run, whose reversal no run names | As the owner role, rolled back: a second run of June and a line of the asset at its quota | Refused by `depreciation_line_live_uq` (the line guard passes it) | Two generations of one month at once: the depreciation's advisory lock serialises them, and the index refuses a second live line whatever writes it | api |
| TC-AST-007-09 | An asset's whole life sums to its base (BR-AST-002) | 2026 to 2029 open; an invoice laptop of Q1,000.01 IVA included completed from June 2026; an opening computer of Q1,000.01 with Q500.00 depreciated through December 2025 | Every month from January 2026 to December 2029 generated in order (a month with nothing waiting answers `AST_NOTHING_TO_DEPRECIATE`) | Each asset's live months are consecutive from its first month, each the quota but the last, which takes what remains | The months sum to the cost less the opening amount, in cents; accumulated equals the cost, book value 0, no first month | api |

### UC-AST-008: List depreciation runs and the months waiting

**Goal:** The accountant sees what has been generated and which months still wait.

**Description:** The company's runs, newest month first (then the newest run), offset-paged without a total, each as UC-AST-007 answers it; filters `year` and `status` (repeatable). With them, `waiting`: each open month up to the current one that has assets waiting, oldest first, with how many (`DepreciationQueue.waitingMonths`, the same query the close check of stage 5 will ask, BR-AST-010). A closed month is never listed: its quota is lost (UC-AST-007). Since slice 13b a month the calendar has reached counts as open while its period still says `FUTURE` (it opens at its first posting or check, or at night, BR-PER-006), here and in UC-AST-007 E4 (TC-AST-008-05).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Depreciación" |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-009, BR-AST-010

**Prototype:** none (V136 lists no run).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/depreciation-runs` |
| 2 | System | Reads a page of runs with their entries' numbers and states, and the months waiting |
| 3 | System | Answers `200` with `items`, `page` and `waiting` |
| 4 | Web | Shows "Meses por depreciar" (month and the count of assets, with "Generar" for a holder of `depreciation.post`) and the runs ("Mes", "Partida", "Activos", "Total", "Estado", "Generada por"), with "Anular" for a holder of `depreciation.void` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `year` not a number, `status` not `CONTABILIZADA` or `ANULADA`: `400 QUERY_PARAM_INVALID` with `params.param`; a sort other than `month`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Oldest first** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `sort=month`: oldest month first, then the oldest run |

#### API Endpoint

`GET /api/v1/depreciation-runs?year=&status=&sort=&page=&size=`: synchronous. Default sort `-month` (year and month descending, then the run's id descending). Sortable: `month`.

**Sample Response** `200`

```json
{ "items": [ { "id": "0193f…", "year": 2026, "month": 6, "status": "CONTABILIZADA", "assetCount": 2, "total": 41663, "entry": { "…": "…" }, "…": "…" } ],
  "page": { "size": 50, "hasNext": false },
  "waiting": [ { "year": 2026, "month": 7, "assets": 3 } ] }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-008-01 | Runs and the months waiting | An asset starting April and one starting June; today 2026-06-15 | List; generate April, May and June; list; `sort=month`; `year=2025`; `status=ANULADA`; `sort=total`; `status=X`; `year=x` | `waiting` April (1), May (1), June (2), no items; then the runs June, May, April and no month waiting; April first; none; none; `400` each | | api |
| TC-AST-008-02 | Default order in a tie, and tenant isolation | Two runs of June (a complement) | List; `sort=month`; list as another company | The newer run first; the older first; no items | Also TC-AST-009-03 | api |
| TC-AST-008-03 | The screen | The seeded assets waiting | Open "Depreciación"; "Estado" Anulada | "Meses por depreciar" as the API's `waiting`, the oldest first with its count and "Generar"; `?estado=ANULADA` in the URL | | e2e |
| TC-AST-008-05 | A started month whose period still says `FUTURE` (slice 13b) | Today 2026-06-15; May and June `FUTURE`; an asset starting May | `GET` the runs; generate June; generate May; `GET` | `waiting` May and June; `409 AST_EARLIER_MONTH_WAITING` with May; `201`; `waiting` June | May `OPEN` after its run | api |
| TC-AST-008-04 | The month's close waits for its depreciation (BR-AST-010, stage 5) | An asset starting April, one fully depreciated; today 2026-06-15 | Close March; close April; UC-PER-006 for April with and without `fixed_asset.read`; generate April; close April | `200`; `409 PER_DOCUMENTS_PENDING`; the line; `201`; `200` | `params.check` `AST_DEPRECIATION_MISSING`, `params.holder` `ASSET`, `params.count` 1; the line `passed` false, `count` 1 with `fixed_asset.read`, null without; April `CLOSED` at last | api |

### UC-AST-009: Void a depreciation run

**Goal:** Someone other than its generator takes back a run posted by mistake (a wrong class, rate or start month), so the month waits again.

**Description:** A `CONTABILIZADA` run is voided with a reason (1 to 500 characters): its entry is reversed through `Postings.voidFor` (in the run's month, which must be open), the run becomes `ANULADA` and its lines stop being live, so its assets' accumulated depreciation drops back and the month waits for them again; the assets' frozen fields may change again once no live line remains (UC-AST-005). Refused while one of its assets has a live depreciation of a later month (the latest month is voided first, BR-AST-011), and to its generator (BR-APR-007).

| Field | Value |
|---|---|
| Primary Actor | Depreciation voider |
| Trigger | "Anular" on a run of the screen "Depreciación" |

**Preconditions:** Permission `depreciation.void`; the run `CONTABILIZADA`; the voider is not its generator.

**Postconditions (Success):** The run `ANULADA` with the reason, the voider and the time, `version` + 1; its lines not live; its entry `VOIDED` with its reversal; an `audit_event` `depreciation_run.void` (WARNING) with the reason.

**Rules:** BR-AST-011, BR-AST-015, BR-APR-007, BR-JRN-005

**Prototype:** none (V136 voids no depreciation).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular" on a run: the confirmation "Anular la depreciación de {mes}. Se revierte su partida y el mes queda pendiente." with "Motivo" (required); "Anular" |
| 2 | Web | Sends `POST /api/v1/depreciation-runs/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; takes the company's depreciation lock and the run `FOR NO KEY UPDATE`; checks its version and status, and that the voider is not its generator |
| 4 | System | Locks its assets in id order; checks none has a live depreciation of a later month |
| 5 | System | Voids the entry (`Postings.voidFor`: the period open, the reversal numbered `RV-…`) |
| 6 | System | Sets the run `ANULADA` and its lines not live; writes `depreciation_run.void`; at commit the database checks the run against its entry |
| 7 | System | Answers `200` with the run, `ETag: "2"` |
| 8 | Web | "Depreciación anulada."; the month shows among those waiting |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `depreciation.void` |

**E2: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown run or another company's: `404`; `If-Match` stale: `412` with `params.current`; missing: `428` |

**E3: Already voided** (at Step 3) `AST_RUN_STATUS_INVALID` (BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` `ANULADA` |

**E4: Its generator voids it** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `DEPRECIATION_RUN`, administrator included; the database refuses it too (`depreciation_run_guard`) |

**E5: A later month is depreciated** (at Step 4) `AST_RUN_NOT_LATEST` (BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | One of its assets has a live depreciation of a later month: `409` with that month's `year` and `month`; that run is voided first |

**E6: The run's month is closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-005, BR-AST-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year` and `params.month`; nothing changes Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E7: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: One of its assets is written off** (at Step 4, under the assets' locks; slice 19b stage 2) `AST_ASSET_DISPOSED` (BR-AST-011, BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.code` (the first by code); nothing changes. Its write-off is voided first (UC-AST-015). The database refuses the line's void too (`depreciation_line_disposed_tg`). Tested by TC-AST-015-01 |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/depreciation-runs/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "2"`: the run as UC-AST-007, `status` `ANULADA`, `voidReason`, `voidedAt`, `voidedBy`, `voidedByName`, and its entry `VOIDED` with `reversalNumber`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_RUN_STATUS_INVALID` (409), `AST_RUN_NOT_LATEST` (409), `AST_ASSET_DISPOSED` (409, slice 19b), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-009-01 | A run voided | June generated by the generator | Void it as the voider; list; generate June again | `200`, `ETag: "2"`, `ANULADA` with the reason, the entry `VOIDED` with its reversal; June waiting; a new run `DEP-2026-000002` | Its lines not live; one `audit_event` `depreciation_run.void`; the asset's accumulated back to 0 and its months empty | api |
| TC-AST-009-02 | Refusals (E1 to E6) | May and June generated for one asset | Void May; a run voided by its generator (holding both codes); a stale version; as the generator alone; a random id; a blank reason; void June, then again; close May and June and void May; reopen June and void May (slice 13b) | `409 AST_RUN_NOT_LATEST` with June; `422 JRN_VOID_BY_AUTHOR`; `412`; `403`; `404`; `400`; `200` then `409 AST_RUN_STATUS_INVALID`; `409 JRN_PERIOD_CLOSED` for June; `200` | The last reversal dated today (15/06), the entry staying on 31/05 (BR-JRN-019) | api |
| TC-AST-009-03 | Tenant isolation | Company A's run | Void it as company B's voider | `404 RESOURCE_NOT_FOUND`; A's run unchanged | Covered by TC-AST-008-02 | api |
| TC-AST-009-04 | Void on screen | January 2026 generated by the accountant | As the finance manager: "Anular" on the run, "Motivo", "Anular" | "Depreciación anulada." | No "Generar" for the finance manager; the month waiting again; the run `ANULADA` with its reason | e2e |
| TC-AST-009-05 | A month's run voided while the next month's lives (BR-AST-011) | An opening computer with its last Q10.00 for May; a new one starting in June; May and June generated | Void May's run; read the runs; generate June; generate May | `200` (E5 is per asset: none of May's assets has a live June line); `waiting` May and June, one asset each; `409 AST_EARLIER_MONTH_WAITING` with May; `201` of Q10.00 | Then nothing waits; the old asset accumulated to its cost; June answers `AST_NOTHING_TO_DEPRECIATE` | api |
| TC-AST-009-06 | A run's void after the asset moved (slice 19b's transfer, simulated) | An asset depreciated for June in 0101 / 01 | As the owner role with the asset's guard lifted for its one statement, the asset moved to 0201 / 03; void the run; generate June again | `200`: the reversal's lines in 0101 / 01, as the run's lines kept them; the new run's line in 0201 / 03 | The run's agreement reads its own lines, never the asset's current dimensions | api |

### UC-AST-010: Asset book at a date against the ledger

**Goal:** The accountant and the auditor see the valued register of the assets at a date, and whether each class agrees with its ledger accounts; whoever else reads the assets sees the register side only.

**Description:** At a date (today by default): each asset acquired on or before it and not `ANULADO` (a voided asset is out at every date), nor written off on or before it (since slice 19b stage 2 a `BAJA` asset counts until the day before its `disposedOn`, the date its write-off's entry credits its account), `PENDIENTE` ones included (since stage 2: their invoice posted their cost to the class's asset account, so leaving them out would show a difference; each row carries its `status`), with its cost, its accumulated depreciation (the opening amount and, since stage 4, its live depreciation of the months whose last day, the date its entry carries, is on or before the date) and its book value, grouped by class in class code order and asset code order; per class the totals beside the ledger's balances at the date of the class's asset account (debits less credits) and accumulated depreciation account (credits less debits, shown positive), read through `ledger.api.AccountLines.balance`, and the differences: `costDifference` = the book's cost less the asset account's balance, `accumulatedDifference` = the book's accumulated less the accumulated account's balance (BR-AST-012). Every class is listed, with or without assets, so a ledger balance with no asset shows. A difference is shown, never blocking (decision 5): until the go-live's opening-balances import posts the opening assets' balances the classes differ by them, and the class accounts take other postings too (decision 2 no). An opening asset's loaded amount counts at any date on or after its acquisition (the book is for dates from the company's start). Read in one snapshot (repeatable read). The same report as a CSV file with `Accept: text/csv`; the web prints it. **The ledger's side is for `report.read` only** (user decision 2026-12-07): `fixed_asset.read` is enough for the book, but the class accounts' balances and the differences (`assetBalance`, `accumulatedBalance`, `costDifference`, `accumulatedDifference`, per class and in the totals) are in the answer, JSON and CSV, only when the caller also holds `report.read`; without it they are omitted, `ledgerShown` is `false`, and the ledger is not read (A2). LOG_GER, who holds `fixed_asset.read` and not `report.read`, sees no ledger balance.

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Libro de activos fijos", or changes its date |

**Preconditions:** Permission `fixed_asset.read`; the ledger's side also `report.read`.

**Postconditions (Success):** none for the JSON; for the CSV an `audit_event` `report.export` (the report, the date), with or without `report.read`.

**Rules:** BR-AST-012

**Prototype:** `assetBookView` (V136 L4239-4240).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de activos fijos"; the date is today (Guatemala) |
| 2 | Web | Sends `GET /api/v1/fixed-assets/book?date=2026-12-07` |
| 3 | System | Reads the classes, the assets at the date and, for a holder of `report.read`, each class's two ledger balances, in one snapshot |
| 4 | System | Answers `200` with `ledgerShown`, the classes, their assets and the totals |
| 5 | Web | Shows the indicators "Costo capitalizado", "Depreciación acumulada", "Valor neto en libros"; per class a heading with its rate and its assets ("Código", "Activo", "Fecha de adquisición", "Tasa", "Costo", "Depreciación acumulada", "Valor en libros"), its subtotal, and, when `ledgerShown`, "Según contabilidad" (the two accounts' balances) with "Diferencia" marked when not zero; the grand totals; "Imprimir" and "Descargar CSV" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` not `YYYY-MM-DD` or given twice, or an unknown parameter: `400` with `params.param` |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Descargar CSV" |
| 2 | Web | `GET` the same path and date with `Accept: text/csv` (`FileDownload`) |
| 3 | System | Answers the file `libro-activos-fijos-YYYY-MM-DD.csv`: a heading row with the date, then one row per asset (class, code, previous code, description, acquisition date, rate, cost, accumulated, book value), one subtotal row and, for a holder of `report.read`, one "Según contabilidad" row and one "Diferencia" row per class, and the totals (the ledger's two total rows also only with `report.read`; the file's labels, "Subtotal", "Según contabilidad", "Diferencia", "Total", are Spanish written by the server, as every report's CSV: `backend/CLAUDE.md`, "Errors are codes, not text"); writes the `audit_event` `report.export` |

**A2: Without `report.read`** (at Step 3) (user decision 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reads no ledger balance; answers `ledgerShown` `false` and omits `assetBalance`, `accumulatedBalance`, `costDifference` and `accumulatedDifference` from every class and from the totals; the CSV has no "Según contabilidad" nor "Diferencia" row; the `report.export` audit is written as in A1 |
| 2 | Web | Shows the register side only (each class with its assets and subtotal, the totals), no "Según contabilidad" nor "Diferencia" row, and a note that the comparison with the ledger needs the reports' permission. The JSON still names each class's two accounts (`assetAccount`, `accumulatedAccount`): which accounts a class uses is its configuration (UC-AST-001), not a ledger figure |

#### API Endpoint

`GET /api/v1/fixed-assets/book`: synchronous; JSON by default, the CSV with `Accept: text/csv` (the CSV handler is left out of the OpenAPI document, as the books'). Parameters: `date` (optional, default today in Guatemala). `ledgerShown` says whether the ledger's four fields are in the answer (A2). Unpaged: every class and its assets (hundreds), ordered by class code, then asset code.

**Counts:** none (the totals are sums of the rows read).

**Sample Response** `200`, shortened to one class

```json
{ "date": "2026-12-07", "ledgerShown": true,
  "classes": [
    { "class": { "id": "…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333 },
      "assets": [ { "id": "…", "code": "AF-2026-000002", "previousCode": "ANT-0002", "description": "Servidor de archivos Dell PowerEdge",
                    "acquisitionDate": "2024-06-20", "rateBp": 3333, "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210 } ],
      "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210,
      "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" }, "assetBalance": 0,
      "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
      "accumulatedBalance": 0, "costDifference": 4200000, "accumulatedDifference": 2099790 } ],
  "totals": { "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210, "assetBalance": 0, "accumulatedBalance": 0,
              "costDifference": 4200000, "accumulatedDifference": 2099790 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-010-01 | The book on screen | The seeded assets of the first demo company; the auditor | Open "Libro de activos fijos"; "Descargar CSV" | The three classes with assets, their subtotals and "Según contabilidad" with the differences marked; the file downloads | The totals read Q345,500.00 cost | e2e |
| TC-AST-010-02 | Body and the ledger | Two COMP assets and one MOB asset; a manual entry debiting 121010103 and crediting 121010187; a user with `fixed_asset.read` and `report.read` | `GET ?date=` today | `200`, nine classes in code order | COMP's assets in code order, its totals, `assetBalance` the debit, `accumulatedBalance` the credit (positive), the differences; MOB's balances 0 and the difference its totals; the grand totals | api |
| TC-AST-010-03 | The date | An asset acquired after D; an `ANULADO` asset; an entry dated after D | `GET ?date=D` | The later asset and the voided one are absent; the later entry is not in the balances | Without `date`, today in Guatemala (a clock at 05:00 UTC on 1 January answers 31 December) | api |
| TC-AST-010-04 | CSV and audit | The assets of TC-AST-010-02 | `Accept: text/csv` | `200`, `text/csv`, `libro-activos-fijos-<date>.csv` | The asset, subtotal, ledger and total rows; amounts as decimal text; one `audit_event` `report.export` with the report and the date | api |
| TC-AST-010-05 | Invalid parameters | none | `date=07/12/2026`; `date` twice; `date=2026-02-30`; `classId=x` | `400 QUERY_PARAM_INVALID` each | | api |
| TC-AST-010-06 | No permission and tenant isolation | Tenants A and B with assets | As a user without `fixed_asset.read`; as B | `403 AUTH_FORBIDDEN`; only B's assets and B's balances | | api |
| TC-AST-010-08 | The depreciation at the date (stage 4) | Opening assets; June's run | The book at 2026-06-29 and at 2026-06-30 | The accumulated totals without June's run, then with it | Covered by TC-AST-007-01 | api |
| TC-AST-010-07 | Without `report.read` (A2) | The assets and entry of TC-AST-010-02; a user with `fixed_asset.read` only | `GET ?date=`; the same with `Accept: text/csv` | `200`, `ledgerShown` `false`, the assets, subtotals and totals; no `assetBalance`, `accumulatedBalance`, `costDifference` nor `accumulatedDifference` in any class nor in the totals; the CSV without "Según contabilidad" nor "Diferencia" rows | The `report.export` event written | api |
| TC-AST-010-09 | A written-off asset (slice 19b stage 2) | Two COMP assets; June generated; the second written off on 2026-06-15 | The book at 2026-06-14 and at 2026-06-15 | Both assets; then only the first | | api |

---

### UC-AST-011: Request an asset's movement

**Goal:** A holder of `fixed_asset.move` asks for an asset to be moved to another location or, since stage 2, written off, so that another holder authorises it.

**Description:** Slice 19b stage 1 (the 19b list, approved by the user 2026-12-08). A movement of kind `TRASLADO` (a transfer) names an `ACTIVO` asset, a reason (1 to 500 characters), the destination branch and cost centre (active, at least one different from where the asset is) and optionally a new custodian; it is numbered `MAF-YYYY-NNNNNN` (BR-NUM-002, the year of the business date) and keeps where the asset was when requested (`from`: branch, cost centre and custodian). It opens a one-step `FIXED_ASSET_MOVEMENT` round submitted by the requester (BR-AST-016), and waits `PENDIENTE`: the asset does not move until it is approved (UC-AST-013). An asset has at most one waiting movement. Stage 2 adds the kind `BAJA` (a write-off, BR-AST-015): a cause (`ROBO`, `EXTRAVIO`, `INSERVIBLE`, `OTRO`), the day it occurred (`occurredOn`, not after the business date of the request) and an evidence reference (1 to 100 characters, one line; required for `ROBO` and `EXTRAVIO`, kept with any other cause); it names no destination, and its `from` is where the asset is. Slice 19c stage 1 adds the kind `VENTA`, the authorisation of a sale of the asset (BR-AST-017; the 19c list, decision 1 option (b)): it names the lowest unit price the sale may ask (`price`, cents, IVA included, 1 or more) and a reason, no destination and no cause; it moves nothing and posts nothing when approved (UC-AST-013), and while it is in force (from its approval through the last day of the month after it) it counts as a movement waiting, so the asset is not moved, written off or authorised again and its invoice is not voided (BR-AST-016); a sale invoice uses it (`sales.api.FixedAssetSales`, UC-SAL-003). The fields of the other kind are refused (`UNKNOWN_FIELD`): a transfer or a write-off naming `price`, a sale naming a destination or a cause.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Trasladar" or, since stage 2, "Dar de baja" on an `ACTIVO` asset's page |

**Preconditions:** Permission `fixed_asset.move`; the asset `ACTIVO` with no movement waiting.

**Postconditions (Success):** One `fixed_asset_movement` `PENDIENTE` at version 1 with its code, its `from` and `to`, its round `OPEN` (one step, submitted by the requester); the asset unchanged; an `audit_event` `fixed_asset_movement.request` (INFO) with the asset, the kind, the reason, the origin and the destination (a write-off: its cause, day and reference).

**Rules:** BR-AST-014, BR-AST-015, BR-AST-016, BR-AST-017, BR-NUM-002, BR-APR-001

**Prototype:** "Traslados de activos fijos" (V231 L21623, no menu entry, "Proceso pendiente de configuración": origin, destination, custodian, authorisation and history); the plan "Baja / traslado de activo" (V231 L14829, three steps: one here, plan §5f).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Trasladar" on the asset's page: the dialog shows "Ubicación actual" (branch, cost centre, custodian) and asks "Sucursal destino", "Centro de costo destino" (active values), "Nuevo custodio" (optional) and "Motivo"; "Solicitar traslado" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements` with `{ "assetId", "kind": "TRASLADO", "reason", "toBranchId", "toCostCenterId", "toCustodian"? }` and an `Idempotency-Key` |
| 3 | System | Checks the permission and the body; locks the asset `FOR NO KEY UPDATE`; checks it `ACTIVO` and that no movement of it waits |
| 4 | System | Reads the destination's branch and cost centre `FOR SHARE`, both active; checks the destination differs from the asset's location |
| 5 | System | Takes the `MAF` number of the business date's year; submits the round (`Approvals.submit`, subject `FIXED_ASSET_MOVEMENT`, the movement's id) |
| 6 | System | Inserts the movement with the asset's branch, cost centre and custodian as its `from`; writes `fixed_asset_movement.request` |
| 7 | System | Answers `201` with the movement (UC-AST-012's row), `ETag: "1"` |
| 8 | Web | "Traslado solicitado. Queda por autorizar."; the asset's page shows the waiting movement |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `assetId`, `kind`, `reason`, `toBranchId` or `toCostCenterId` missing; `kind` other than `TRASLADO` and `BAJA` (`NOT_ALLOWED_VALUE`); for a write-off, `cause` missing or outside its values (`NOT_ALLOWED_VALUE`), `occurredOn` missing or not a date, `evidenceReference` missing for `ROBO` or `EXTRAVIO`, above 100 characters or on several lines, or a transfer's field (`UNKNOWN_FIELD`), and for a transfer a write-off's field; `reason` blank or above 500 characters; `toCustodian` above 100 characters or on several lines; an unknown field: `400`, every field error in one answer |

**E3: Unknown asset** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An asset of no company or of another company: `404` |

**E4: The asset is not `ACTIVO`** (at Step 3) `AST_ASSET_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`PENDIENTE`: it is completed first, UC-AST-004; `ANULADO`; `BAJA` since stage 2) |

**E5: A movement of the asset waits** (at Step 3) `AST_MOVEMENT_PENDING` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.movementId` and `params.code`; it is decided first (UC-AST-013, UC-AST-014). Two requests at once are ordered by the asset's lock; `fixed_asset_movement_pending_uq` backs it |

**E6: The destination is unknown or inactive** (at Step 4) [api] `VALIDATION_FAILED` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `REFERENCE_NOT_FOUND` (another company's value too) or `REFERENCE_INACTIVE` on `toBranchId` or `toCostCenterId` |

**E7: The destination is where the asset is** (at Step 4) `AST_TRANSFER_SAME_LOCATION` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same branch and cost centre: `422`. Another cost centre at the same branch, or the reverse, is a transfer |

**E8: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing key: `400`; the same key with the same body: the first answer again; with another body: `422`; while the first runs: `409` |

**E9: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing saved |

**E10: A write-off occurred after today** (at Step 3) [api] `VALIDATION_FAILED` (BR-AST-015; stage 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `occurredOn` after the business date: `400` with `OUT_OF_RANGE` and `params.max` today on `occurredOn`; the database refuses it too (`fixed_asset_movement_guard`) |

#### Alternative Flows

**A1: No new custodian** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Leaves "Nuevo custodio" empty: the movement's `to.custodian` is `null` and the asset keeps its custodian when it moves |

**A2: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements`: synchronous. **`Idempotency-Key` required.** Body `{ "assetId": "…", "kind": "TRASLADO", "reason": "…", "toBranchId": "…", "toCostCenterId": "…", "toCustodian": "…" }` (`toCustodian` optional); since stage 2 a write-off's `{ "assetId": "…", "kind": "BAJA", "reason": "…", "cause": "ROBO", "occurredOn": "2026-06-10", "evidenceReference": "Denuncia MP-2026-0456" }`, answered with `to` null and `writeOff` `{ "cause", "occurredOn", "evidenceReference", "cost": null, "accumulated": null, "bookValue": null, "entry": null }` (filled at its approval, UC-AST-013). A sale authorisation's `{ "assetId": "…", "kind": "VENTA", "reason": "…", "price": 750000 }`, answered with `to` null, `writeOff` null and `sale` `{ "price", "authorizedUntil": null, "saleId": null, "saleNumber": null, "saleDate": null, "saleLineNo": null, "cost": null, "accumulated": null, "bookValue": null, "entry": null }`. Lock order: the asset `FOR NO KEY UPDATE`, the destination's values `FOR SHARE`, the `MAF` counter, the round, the insert (whose guard reads the asset `FOR SHARE` again in the same transaction). E5 also refuses an asset whose authorisation of a sale is in force (`AST_MOVEMENT_PENDING` with that movement's id and code).

**Sample Response** `201`, `ETag: "1"`

```json
{ "id": "0193f1c0-…", "code": "MAF-2026-000001",
  "asset": { "id": "0193e2a0-…", "code": "AF-2026-000001", "description": "Pick-up Toyota Hilux 2023" },
  "kind": "TRASLADO", "status": "PENDIENTE", "reason": "Reasignado a la sede de Xela",
  "from": { "branch": { "id": "…", "code": "0101", "name": "ASTRA Zona 12" }, "costCenter": { "id": "…", "code": "03", "name": "Operaciones" }, "custodian": "Gerencia de operaciones" },
  "to": { "branch": { "id": "…", "code": "0201", "name": "ASTRA Xela" }, "costCenter": { "id": "…", "code": "03", "name": "Operaciones" }, "custodian": "Supervisor Xela" },
  "requestedBy": "…", "requestedByName": "Ana López", "requestedAt": "2026-06-15T18:00:00Z",
  "decidedBy": null, "decidedByName": null, "decidedAt": null, "rejectReason": null, "effectiveDate": null,
  "mayDecide": false, "barredReason": "REQUESTER", "version": 1 }
```

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AST_ASSET_STATUS_INVALID` (409), `AST_MOVEMENT_PENDING` (409), `AST_TRANSFER_SAME_LOCATION` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-011-01 | A transfer requested | An asset at 0101 / 01 with custodian "Contabilidad" | Request it to 0201 / 03 with a new custodian | `201`, `ETag: "1"`, `MAF-2026-000001`, `PENDIENTE`, `from` 0101 / 01 / "Contabilidad", `to` 0201 / 03 with the custodian, `mayDecide` false with `barredReason` `REQUESTER` | The asset unchanged; one `FIXED_ASSET_MOVEMENT` round `OPEN` of one step; one `audit_event` `fixed_asset_movement.request` | api |
| TC-AST-011-02 | Validation (E2) | An asset | Bodies without `assetId`, `reason`, `toBranchId`, `toCostCenterId`; `kind` `BAJA`; a reason of 501 characters; an unknown field | `400` with the field's code each | No movement | api |
| TC-AST-011-03 | The destination's references (E6) | An inactive cost centre | A random branch and the inactive cost centre | `400`: `REFERENCE_NOT_FOUND` on `toBranchId`, `REFERENCE_INACTIVE` on `toCostCenterId` | | api |
| TC-AST-011-04 | The same location (E7) | An asset at 0101 / 01 | Request 0101 / 01; then 0101 / 03 | `422 AST_TRANSFER_SAME_LOCATION`; `201` | | api |
| TC-AST-011-05 | Only an `ACTIVO` asset (E3, E4) | An `ANULADO` asset; an invoice's pending asset | Request it; request a random id | `409 AST_ASSET_STATUS_INVALID` with `ANULADO`; `404` | A `PENDIENTE` asset (an invoice's, not completed) answers `409` with `PENDIENTE` | api |
| TC-AST-011-06 | A movement already waiting (E5) | A waiting transfer | Another holder requests the asset again | `409 AST_MOVEMENT_PENDING` with the first's id and code | | api |
| TC-AST-011-07 | No permission (E1) | A reader; the accountant (`fixed_asset.update`, no `fixed_asset.move`) | Request | `403` both | | api |
| TC-AST-011-08 | Tenant isolation | Company B's asset and branch | Request B's asset as company A; A's asset to B's branch | `404`; `400 REFERENCE_NOT_FOUND` | | api |
| TC-AST-011-09 | A replayed key (E8) | none | The same key and body twice; the same key with another reason | `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One movement | api |
| TC-AST-011-10 | The database refuses a movement out of its shape, whoever writes it | An asset with a custodian | As the owner role: the service's shape; then inserted `APROBADO`, from another branch, without the custodian, to the same location, naming a round of another subject | The first passes; each other is refused (`fixed_asset_movement_guard`, `fixed_asset_movement_transfer_ck`) | Every attempt rolled back | api |
| TC-AST-011-12 | A write-off requested (stage 2) | An `ACTIVO` asset at 0101 | Request it `BAJA`, `ROBO`, the 10th of June, with a reference | `201`, `PENDIENTE`, `to` null, `from` 0101, `writeOff` with the cause, day and reference and no amounts or entry, `mayVoid` false | The asset `ACTIVO`; the request's audit event carries the cause | api |
| TC-AST-011-13 | A write-off's validation (E2, E10) | An asset | No `cause`; `cause` `VENDIDO`; no `occurredOn`; `ROBO` and `EXTRAVIO` without a reference (blank); a write-off naming `toBranchId`; a transfer naming `cause`; `occurredOn` tomorrow; `INSERVIBLE` with a reference | `400` with `REQUIRED`, `NOT_ALLOWED_VALUE`, `REQUIRED`, `REQUIRED` twice, `UNKNOWN_FIELD` twice, `OUT_OF_RANGE`; the last `201` | No movement before the last | api |
| TC-AST-011-14 | A sale authorisation requested (slice 19c) | An `ACTIVO` asset | Request it `VENTA` at a price of 750 000 | `201`, `PENDIENTE`, `to` and `writeOff` null, `sale.price` 750 000, `sale.authorizedUntil` null, `mayVoid` false | The asset `ACTIVO`; one `audit_event` `fixed_asset_movement.request` with the price | api |
| TC-AST-011-15 | A sale authorisation's validation (E2) | An asset | No `price`; `price` 0; 1.5; `cause` or `toBranchId` on a sale; `price` on a write-off and on a transfer | `400`: `REQUIRED`, `OUT_OF_RANGE`, `INVALID_FORMAT`, `UNKNOWN_FIELD` each on its field | No movement | api |
| TC-AST-011-16 | A sale authorisation requested on screen (slice 19c; with TC-SAL-003-69) | An `ACTIVO` asset of the spec's own | "Autorizar venta" on the asset's page, price 4500, reason, "Solicitar autorización" | "Autorización de venta solicitada. Queda por autorizar."; the banner of the waiting movement says "Venta" | The asset's page offers no other movement while it waits | e2e |
| TC-AST-011-11 | A transfer requested on screen | An `ACTIVO` asset; the accountant holding `fixed_asset.move` | "Trasladar", the destination, "Motivo", "Solicitar traslado" | "Traslado solicitado. Queda por autorizar." | The asset's page shows the waiting transfer and no "Trasladar" | e2e |

### UC-AST-012: List movements: the tray and the history

**Goal:** Who authorises sees the movements waiting for them; anyone who reads assets sees the history.

**Description:** The company's movements with their asset, kind, status, origin, destination, who requested and decided them and when, filtered and paged; the screen "Traslados y bajas" shows the tab "Por autorizar" (`status=PENDIENTE`) and the tab "Historial". Since stage 2 a write-off's row carries its cause, day, reference and, once approved, its amounts and entry (`writeOff`), its void (`voidReason`, `voidedBy`, `voidedAt`) and whether the session may void it now (`mayVoid`: an approved write-off, a holder of `fixed_asset.move` who is not its requester, UC-AST-015). Each row says whether the session may decide it now (`mayDecide`) and, for a waiting movement it may not, why (`barredReason`: `REQUESTER`, the requester, BR-APR-002; `PERMISSION`, without `fixed_asset.move`), so the screen shows the action disabled with the reason (as UC-PUR-002). There is no separate page of a movement: the row carries everything, and an asset's page lists its own (UC-AST-003).

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Traslados y bajas", changes tab, filters or pages |

**Preconditions:** Permission `fixed_asset.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AST-016, BR-APR-002

**Prototype:** V231 L21623 ("historial"; no list in the prototype).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Traslados y bajas" (the tab "Por autorizar" by default) |
| 2 | Web | Sends `GET /api/v1/fixed-asset-movements?status=PENDIENTE` |
| 3 | System | Reads the page of the tenant's movements matching the filters, in the sort asked, with the total count, each with its asset's code and description, the dimension values' codes and names and the people's names |
| 4 | System | Answers `200` with the page; `mayDecide` and `barredReason` from the session |
| 5 | Web | Rows "Código", "Activo", "Tipo", "Origen", "Destino" (a write-off's cause, day, reference and, once approved, its book value and entry), "Solicitado por" (with the request's date and time), "Estado" (with who decided and when, and a rejection's or a void's reason), with "Aprobar" and "Rechazar" when `mayDecide`, else disabled with the reason ("Usted solicitó este movimiento"); in "Historial", "Anular baja" on an approved write-off when `mayVoid`, else disabled with the reason; an empty state "No hay movimientos por autorizar." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `kind` or `status` outside their values, an id or a date that does not parse, `to` before `from`, a single-valued parameter twice, `page` or `size` out of range, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: The history and its filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Historial": every status, filtered by "Tipo", "Estado", "Sucursal" (origin or destination, with `dimension.read`) and the request's dates |
| 2 | Web | Sends the filters; the page goes back to 1 |

#### API Endpoint

`GET /api/v1/fixed-asset-movements`: synchronous. **Offset pagination** (`page`, `size` up to 200, default 50) with `page.total`. Filter whitelist: `kind` (repeatable: `TRASLADO`, `BAJA` since stage 2), `status` (repeatable: `PENDIENTE`, `APROBADO`, `RECHAZADO`, `ANULADO` since stage 2), `assetId`, `branchId` (the origin's or the destination's), `from` and `to` (the request's business date, America/Guatemala). Sort: default `requestedAt` descending; sortable `requestedAt`, `code`, each with `-`, the id last in the last key's direction. Indexes: `fixed_asset_movement_requested_idx` (the default sort and the dates), `fixed_asset_movement_asset_idx`, `fixed_asset_movement_from_branch_idx` and `fixed_asset_movement_to_branch_idx`, `fixed_asset_movement_code_uq`.

**Counts:** `page.total` by `COUNT` with the same filters (a company records tens of movements a year; the tray shows its count).

**Sample Response** `200`: `{ "items": [ the movement as UC-AST-011 answers it ], "page": { "size": 50, "hasNext": false, "total": 1 } }`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-012-01 | The default order and who may decide | Two waiting transfers by the requester, five minutes apart | `GET` as another holder, as the requester, as a reader; two more requested at one time; `sort=code`; one approved, `status=APROBADO` as the requester | The newest first, `mayDecide` true; `false` with `REQUESTER`; `false` with `PERMISSION`; the larger id first; by code; `mayDecide` false and no `barredReason` | `page.total` 2 | api |
| TC-AST-012-02 | Filters | Transfers from 0101 and 0201 to 0201, one rejected | `status`, `status` twice with `kind`, `assetId`, `branchId` each branch, `from` and `to`; invalid `status`, `kind`, `assetId`, `from`, and `to` before `from` | The matching rows each; `400 QUERY_PARAM_INVALID` with the parameter | The rejected row with its `rejectReason` | api |
| TC-AST-012-03 | An invalid sort field | none | `sort=reason` | `400 SORT_FIELD_INVALID` | | api |
| TC-AST-012-04 | Tenant isolation | Company A's movement | `GET` as company B; `assetId` A's asset | None; none | | api |
| TC-AST-012-05 | The tray on screen | A transfer requested by the accountant | As the finance manager open "Traslados y bajas"; as the accountant | The row with "Aprobar" and "Rechazar"; the same row with both disabled, "Usted solicitó este movimiento" | | e2e |

### UC-AST-013: Approve an asset's movement

**Goal:** Another holder of `fixed_asset.move` authorises a movement, so the asset moves or, since stage 2, leaves the register.

**Description:** A `PENDIENTE` movement's round is approved (the engine bars the requester, BR-APR-002); the movement becomes `APROBADO` with the approver, the time and the business date (`effectiveDate`). A transfer moves the asset that day: its branch and cost centre become the destination's and its custodian the movement's when it names one (BR-AST-014); the asset's `last_movement_id` names the movement, which the database requires of an approved movement at commit. A transfer posts nothing. Since stage 2 a write-off (BR-AST-015) is approved only when no open month through the current one waits for the asset's depreciation (BR-AST-018; the depreciation's advisory lock taken before the asset's, as a run's generation does); it posts its entry `BAJ` dated today (the class's accumulated account debited for the accumulated depreciation, the account of the role `ASSET_WRITE_OFF` for the book value, the asset's account credited for its cost, each line with the asset's branch, cost centre and business line; a line of 0 left out, so a fully depreciated asset needs no role), keeps the cost, accumulated depreciation, book value and entry on the movement, and sets the asset `BAJA` with `disposed_on` today. The destination is checked active again: one inactivated since the request refuses the approval, and the movement is rejected instead. Since slice 19c stage 1 a sale authorisation (BR-AST-017) is approved with no effect on the asset: the movement becomes `APROBADO` with today's business date as `effectiveDate` and `authorizedUntil` the last day of the month after it, nothing is posted and the asset stays `ACTIVO`, depreciating, with the authorisation counted as a movement waiting while it is in force; the event is at WARNING. A sale invoice applies it (`FixedAssetSales.sold`, below), which no endpoint of this module does.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Aprobar" on a row of "Por autorizar" |

**Preconditions:** Permission `fixed_asset.move`; the movement `PENDIENTE`; the approver is not its requester.

**Postconditions (Success):** The movement `APROBADO`, `version` + 1, with `decidedBy`, `decidedAt`, `effectiveDate`; its round `APPROVED`; the asset at the destination (`version` + 1, `last_movement_id` the movement); an `audit_event` `fixed_asset_movement.approve` (INFO) with the location before and after. Since stage 2 a write-off: its amounts and its entry `BAJ` `POSTED`; the asset `BAJA` with `disposed_on`; the event at WARNING with the amounts and the entry's number.

**Rules:** BR-AST-006, BR-AST-014, BR-AST-015, BR-AST-016, BR-AST-017, BR-AST-018, BR-COA-007, BR-NUM-001, BR-APR-001, BR-APR-002

**Prototype:** V231 L21623 ("autorización"); V231 L14829 (the plan's approval).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Aprobar" on the row: the confirmation "Aprobar el traslado de {activo} a {sucursal} · {centro de costo}."; "Aprobar" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/approve` with `If-Match` |
| 3 | System | Checks the permission; reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version and that it is `PENDIENTE` |
| 4 | System | Approves the round (`Approvals.approve`) |
| 5 | System | Reads the destination's values `FOR SHARE`, both active |
| 6 | System | Sets the movement `APROBADO` with today's business date; moves the asset (branch, cost centre, custodian when named, `last_movement_id`); writes `fixed_asset_movement.approve` |
| 7 | System | Answers `200` with the movement, `ETag: "2"` |
| 8 | Web | "Traslado aprobado."; the row leaves the tray |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown movement, another company's, or a path id that is not a UUID: `404` |

**E3: Stale or missing version** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Already decided** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`APROBADO`, `RECHAZADO`) |

**E5: The requester decides it** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`, administrator included; the database refuses it too (the step's guard, and the movement's guard: never decided by its requester) |

**E6: The destination was inactivated since the request** (at Step 5) [api] `VALIDATION_FAILED` (BR-AST-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `REFERENCE_INACTIVE` on `toBranchId` or `toCostCenterId`; nothing changes; the movement is rejected instead (UC-AST-014) |

**E7: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: A write-off's asset waits for its depreciation** (at Step 5, stage 2) `AST_DEPRECIATION_INCOMPLETE` (BR-AST-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An open month up to the current one waits for the asset (`DepreciationQueue`, the one definition; a current month still `FUTURE`, not opened yet by the nightly job, counts as open, since the write-off's own posting would open it): `409` with `params.year` and `params.month` of the first; nothing changes. The month's run is generated first (UC-AST-007). A closed month does not hold it (its quota is lost) |

**E9: No account for the loss** (at Step 5, stage 2) `AST_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The book value is above 0 and the role `ASSET_WRITE_OFF` names no account: `422` with `params.role`; nothing changes (UC-COA-007 names it) |

**E10: The ledger refuses the entry** (at Step 6, stage 2) [api] `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's codes of the posting (`line` 1 the accumulated account when there is one, then the loss, then the asset's account); nothing changes |

**The sale's use of an authorisation** (slice 19c stage 1, BR-AST-017; no endpoint of its own: `sales.api.FixedAssetSales`, called by UC-SAL-003 and UC-SAL-004 in the sale invoice's transaction, implemented by `AssetSales`). `prepare(lines, saleDate)` answers each asset's facts (code, description, branch, cost centre, business line) and refuses what a sale of it would refuse; `sold(sale, actor)` repeats the checks under the locks, posts each disposal `BAJ` dated the sale's date (BR-JRN-018; the sale's number as reference), applies the authorisation (`APLICADO`, the sale's id, line, number and date, the amounts, the entry) and sets the asset `VENDIDO`; `checkVoid(saleId, keepDate)` is the ledger's void check of each disposal entry; `voided(saleId, reason, actor)` reverses each disposal (BR-JRN-019), sets the authorisation `ANULADO` and the asset `ACTIVO`. Refusals, each before anything is written and in this order for an asset: `VALIDATION_FAILED` (`REFERENCE_NOT_FOUND` for an asset of no company, `NOT_UNIQUE` for one named twice, on `lines[i].fixedAssetId`); `AST_ASSET_STATUS_INVALID`; `AST_MOVEMENT_PENDING` (a waiting movement); `AST_SALE_NOT_AUTHORIZED` (`reason` `NONE`: none approved and unused is in force on the sale's date; `PRICE`: the unit price is below the authorised `minimum`); `AST_DEPRECIATION_INCOMPLETE` (BR-AST-018, through the sale's month); `AST_ASSET_DEPRECIATED` (a live depreciation of a later month: the sale is dated after it, or its run is voided first); `AST_SYSTEM_ACCOUNT_MISSING` (`ASSET_SALE_COST`, a book value above 0); and the ledger's codes of E10. Tests: TC-AST-013-14 to TC-AST-013-22.

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/approve`: synchronous. **`If-Match` required.** No body. Lock order: for a write-off first the depreciation's advisory lock (BR-AST-018), then the movement's asset (read unlocked first) `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`, the round, then the destination's values `FOR SHARE`: the asset before the movement always, so an approval and a new request of the same asset never wait on each other in a cycle.

**Sample Response** `200`, `ETag: "2"`: the movement as UC-AST-011, `status` `APROBADO`, `decidedBy`, `decidedByName`, `decidedAt`, `effectiveDate`; a write-off's `writeOff` with `cost`, `accumulated`, `bookValue` and `entry` `{ "id", "number": "BAJ-2026-000001", "status": "POSTED", "reversalNumber": null }`, `mayVoid` for another holder.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `AST_DEPRECIATION_INCOMPLETE` (409), `AST_SYSTEM_ACCOUNT_MISSING` (422), `JRN_PERIOD_MISSING` (422), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-013-01 | A transfer approved moves the asset | An asset at 0101 / 01 with a business line and a custodian; its transfer to 0201 / 03 with a new custodian | Approve it as another holder; then a transfer back with no custodian, approved | `200`, `ETag: "2"`, `APROBADO`, `effectiveDate` today, `decidedBy` the approver; then the asset back at 0101 | The asset at 0201 / 03 with the new custodian and its business line, `last_movement_id` the movement, `version` 2; one `audit_event` `fixed_asset_movement.approve` with the custodian before and after; the second keeps the custodian | api |
| TC-AST-013-02 | The requester does not decide (E5, E1) | A waiting transfer | Approve and reject it as its requester; approve as a reader | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER` twice; `403` | Still `PENDIENTE` | api |
| TC-AST-013-03 | Versions (E3) | A waiting transfer | `If-Match: "7"`; none | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | | api |
| TC-AST-013-04 | A decided movement (E4) | An approved transfer | Approve it again; reject it | `409 AST_MOVEMENT_STATUS_INVALID` with `APROBADO` both | | api |
| TC-AST-013-05 | A destination inactivated since (E6) | A waiting transfer to 0201, then 0201 inactivated | Approve it; reject it | `400` with `REFERENCE_INACTIVE` on `toBranchId`; `200` | Still `PENDIENTE` after the first | api |
| TC-AST-013-06 | The database moves an asset only by its approved transfer, whoever writes it | An asset | As the owner role: move it with no movement; name a waiting movement; approve the movement with its round open; after its approval move it elsewhere; name an earlier approved movement again in a later transaction; approve a third through its round without moving the asset; apply the third, which names no custodian, changing the custodian | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, the deferred `fixed_asset_movement_applied_tg`) | Every attempt rolled back; the asset where its last approved transfer put it | api |
| TC-AST-013-07 | Tenant isolation | Company A's waiting transfer | Approve and reject it as company B's holder; a path id that is not a UUID | `404` each | A's movement unchanged | api |
| TC-AST-013-09 | A write-off approved (stage 2) | A COMP asset of cost Q12,000.00 with Q5,000.00 opening through May, a business line; June generated | Request its write-off; approve it as another holder | `200` `APROBADO` today; `writeOff` 1 200 000 / 533 330 / 666 670, entry `BAJ-2026-000001` `POSTED`, `mayVoid` true | The entry's lines 121010187 debit 533 330, 613010106 debit 666 670, 121010103 credit 1 200 000, each with the asset's branch, cost centre and business line; origin `ASSETS`, reference the movement's code, document `FIXED_ASSET_MOVEMENT`; the asset `BAJA` with `disposedOn`, listed by `status=BAJA`, its page's movement with the entry; `approve` at WARNING; its change `409 AST_ASSET_STATUS_INVALID` with `BAJA`; another write-off `409` | api |
| TC-AST-013-10 | A fully depreciated asset's write-off | An asset with its whole cost accumulated through March; no `ASSET_WRITE_OFF` role | Request and approve its write-off | `200` | Two lines: the accumulated account debited and the asset's credited for the cost; the asset `BAJA` | api |
| TC-AST-013-11 | A write-off's refusals (E5, E8, E9) | An asset whose June waits; another company with May closed undepreciated; a company without the role | Approve the first; approve as its requester; approve in the second after June's run; approve in the third after June's run | `409 AST_DEPRECIATION_INCOMPLETE` 2026 / 6; `422 APR_SEGREGATION_OF_DUTIES`; `200`; `422 AST_SYSTEM_ACCOUNT_MISSING` with `ASSET_WRITE_OFF` | The third's asset `ACTIVO` and no `BAJ` entry | api |
| TC-AST-013-12 | The database keeps a write-off, its asset and its entry in step, whoever writes | An approved write-off; another `ACTIVO` asset | As the owner role, every deferred check made immediate: the other asset set `BAJA`; the written-off asset changed, or set `ACTIVO` alone; the write-off voided by its requester, voided with other amounts, voided without its entry's void; its entry voided alone; its run's line turned off; a destination given to it; with the movement's guard lifted, approved another business day than its date, its run's line moved to a later month, a void reason alone | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, `fixed_asset_movement_write_off_tg` and `fixed_asset_write_off_agrees`, the ledger's guard, `depreciation_line_disposed_tg`) | Every attempt rolled back | api |
| TC-AST-013-13 | The current month not yet opened (E8) | An asset waiting for June; June and later `FUTURE` (slice 13a) | Approve its write-off; generate June; approve again | `409 AST_DEPRECIATION_INCOMPLETE` 2026 / 6; `201`; `200` | | api |
| TC-AST-013-14 | An approved authorisation moves nothing and counts as a movement waiting (slice 19c) | An `ACTIVO` asset; a waiting `VENTA` at 700 000 on 15 June | Approve as its requester; as another holder; request a movement of the asset; the asset's page; on 1 August ask `prepare` for a sale on 1 August and request again | `422 APR_SEGREGATION_OF_DUTIES`; `200` `APROBADO`, `effectiveDate` 2026-06-15, `sale.authorizedUntil` 2026-07-31; `409 AST_MOVEMENT_PENDING` for a `VENTA` and for a `BAJA`; the page shows it as the waiting movement; `409 AST_SALE_NOT_AUTHORIZED` `NONE`, then `201` | The asset `ACTIVO` with no `last_movement_id`; no `BAJ` entry; the approval's event at WARNING | api |
| TC-AST-013-15 | A rejected authorisation authorises nothing | A waiting `VENTA` | Reject it; ask `prepare` | `200` `RECHAZADO`; `AST_SALE_NOT_AUTHORIZED` `NONE` | | api |
| TC-AST-013-16 | A sale applies the authorisation (`FixedAssetSales.sold`) | A COMP asset of cost Q12,000.00 with Q5,000.00 opening through May, a business line; June generated; an approved authorisation at Q7,000.00 | `prepare` at 800 000; `sold` at 700 000 on 15 June as sale `VTA-2026-000001` | The line's facts; then the movement `APLICADO` with the sale's id, line, number and date and 1 200 000 / 533 330 / 666 670; entry `BAJ-2026-000001` | Lines 121010187 debit 533 330, 511020801 debit 666 670, 121010103 credit 1 200 000, each with the asset's branch, cost centre and business line; reference the sale's number; the asset `VENDIDO` with `disposedOn` and the movement as its last; the page, the register and the history say it; the asset is not changed, requested again or approved again | api |
| TC-AST-013-17 | A sale's accounts | A fully depreciated asset; an asset with no depreciation and no role `ASSET_SALE_COST` | `sold` each | Two lines for the first; `422 AST_SYSTEM_ACCOUNT_MISSING` with `ASSET_SALE_COST` for the second, nothing kept, and `sold` again once the role names an account | | api |
| TC-AST-013-18 | A sale's refusals | An asset with no authorisation; a waiting one; an approved one at 700 000; July begun | `prepare` with none; with the waiting one; at 699 999; the day before the approval; a random asset and an asset twice; on 5 July before July's run; on 20 June after July's run | `AST_SALE_NOT_AUTHORIZED` `NONE`; `AST_MOVEMENT_PENDING`; `AST_SALE_NOT_AUTHORIZED` `PRICE` with `minimum` 700 000; `NONE`; `400` `REFERENCE_NOT_FOUND` and `NOT_UNIQUE` on `lines[i].fixedAssetId`; `AST_DEPRECIATION_INCOMPLETE` 2026 / 7; `AST_ASSET_DEPRECIATED`; a sold asset is `AST_ASSET_STATUS_INVALID` with `VENDIDO` | Nothing written by a refusal | api |
| TC-AST-013-19 | A sale's void | A sold asset | The run's void; `checkVoid` and `voided` of the sale; a sale with no asset line | `409 AST_ASSET_DISPOSED` for the run; the movement `ANULADO` with the reason, who and when, its entry `VOIDED` with `RV-2026-000001`, the asset `ACTIVO`; nothing for the other | The used authorisation authorises no more; the run then voids and the asset is authorised and sold again | api |
| TC-AST-013-20 | Two assets in one sale | Two authorised assets | `sold` with the second's price short; then both | `AST_SALE_NOT_AUTHORIZED` naming the second and nothing of the first kept; both `APLICADO` on lines 1 and 2; both `ACTIVO` after the sale's void | | api |
| TC-AST-013-21 | The book and the runs after a sale | A sold asset and another | The book the day before and on the sale's date; July's run | The sold asset in the first, not the second; no July line for it | | api |
| TC-AST-013-22 | The database keeps a sale, its asset and its entry in step, whoever writes | An applied sale; another authorised asset | As the owner role, every deferred check made immediate: the other asset set `VENDIDO`; the sold asset changed or set `ACTIVO` alone; the sale voided with another price, without its entry's void; its entry voided alone; its run's line turned off; amounts that are not the entry's; a live depreciation of a later month; an authorisation's price or last day changed; one applied with no sale fields | Each refused (`fixed_asset_guard`, `fixed_asset_movement_guard`, `fixed_asset_sale_agrees`, `depreciation_line_disposed_guard`, the checks) | Every attempt rolled back | api |
| TC-AST-013-23 | The database refuses a movement beside an authorisation in force, and an approval or an application out of its days | An approved authorisation in force through 31 July; a waiting one | As the owner role: a transfer requested on 16 June and on 31 July, and on 1 August; the waiting one approved with a last day of 31 December and with 31 July; an authorisation applied on 1 August | The first two refused (`fixed_asset_movement_guard`), the third accepted; the wrong last day refused, the right one accepted; the application refused | Every attempt rolled back | api |
| TC-AST-013-08 | A transfer approved on screen | A transfer requested by the accountant | As the finance manager: "Aprobar" on the row, "Aprobar" | "Traslado aprobado." | The asset's page shows its new location and the movement in "Movimientos" | e2e |

### UC-AST-014: Reject an asset's movement

**Goal:** Another holder of `fixed_asset.move` refuses a movement with a reason; the asset stays as it is.

**Description:** A `PENDIENTE` movement's round is rejected with a reason (1 to 500 characters; the engine bars the requester, BR-APR-002); the movement becomes `RECHAZADO` with the reason, the decider and the time, and keeps its number. The asset is unchanged and may be requested again as a new movement (one round per movement, never resubmitted, BR-AST-016).

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Rechazar" on a row of "Por autorizar" |

**Preconditions:** Permission `fixed_asset.move`; the movement `PENDIENTE`; the decider is not its requester.

**Postconditions (Success):** The movement `RECHAZADO`, `version` + 1, with `rejectReason`, `decidedBy`, `decidedAt`; its round `REJECTED`; an `audit_event` `fixed_asset_movement.reject` (INFO) with the reason.

**Rules:** BR-AST-016, BR-AST-017, BR-APR-001, BR-APR-002

**Prototype:** V231 L21623 ("autorización").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar" on the row: the dialog asks "Motivo del rechazo"; "Rechazar" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; locks the movement's asset, then the movement; checks the version and that it is `PENDIENTE` |
| 4 | System | Rejects the round with the reason (`Approvals.reject`) |
| 5 | System | Sets the movement `RECHAZADO`; writes `fixed_asset_movement.reject` |
| 6 | System | Answers `200` with the movement, `ETag: "2"` |
| 7 | Web | "Movimiento rechazado."; the row leaves the tray |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E3: Already decided** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: The requester rejects it** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER` |

**E5: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. The lock order of UC-AST-013.

**Sample Response** `200`, `ETag: "2"`: the movement as UC-AST-011, `status` `RECHAZADO`, `rejectReason`, `decidedBy`, `decidedByName`, `decidedAt`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-014-01 | A transfer rejected | A waiting transfer | Reject it with a padded reason as another holder; request the asset again | `200`, `ETag: "2"`, `RECHAZADO` with the trimmed reason, no `effectiveDate`; `201` `MAF-2026-000002` | The asset unchanged (`version` 1, no `last_movement_id`); the round `REJECTED`; one `audit_event` `fixed_asset_movement.reject` | api |
| TC-AST-014-02 | The reason (E2) | A waiting transfer | `{}`; a blank reason; 501 characters | `400` with `REQUIRED`, `REQUIRED`, `TOO_LONG` on `reason` | | api |
| TC-AST-014-03 | Refusals and isolation (E3, E4) | A waiting transfer | Reject it as its requester; again once decided; as another company | `422`; `409`; `404` | Covered by TC-AST-013-02, TC-AST-013-04 and TC-AST-013-07 | api |
| TC-AST-014-04 | A transfer rejected on screen | A transfer requested by the accountant | As the finance manager: "Rechazar", "Motivo del rechazo", "Rechazar"; open "Historial" | "Movimiento rechazado."; the row `Rechazado` with its reason | | e2e |

### UC-AST-015: Void an approved write-off

**Goal:** Another person than its requester undoes a write-off approved by mistake, so the asset is in the register again and its month's run may be voided.

**Description:** Slice 19b stage 2, provisional (the user's revision of the 19b list's point 5, 2026-12-08: "allow a void of an approved write-off by another person, so a write-off month's run can be voided again after the write-off is voided"; the id was reserved by the orchestrator and stays provisional until confirmed). An `APROBADO` movement of kind `BAJA` is voided with a reason (1 to 500 characters) by a holder of `fixed_asset.move` who is not its requester (BR-APR-007; its approver may void it). Its entry `BAJ` is reversed through `Postings.voidFor` as every document's (BR-JRN-005, BR-JRN-019 since slice 13b): on the entry's own date while the write-off's month is open, else today in the current month, the entry keeping its date; the movement becomes `ANULADO` with the reason, the voider and the time, and keeps its number, its amounts and its entry; the asset is `ACTIVO` again, its disposal date cleared, its location and figures as they were, and its `last_movement_id` still names the movement. A transfer is never voided: another transfer moves the asset back.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Anular baja" on a `BAJA` asset's page, or on the write-off's row of "Historial" |

**Preconditions:** Permission `fixed_asset.move`; the movement an `APROBADO` write-off; the voider is not its requester; the month the reversal falls in open (the write-off's, or the current one once the write-off's is closed).

**Postconditions (Success):** The movement `ANULADO`, `version` + 1, with `voidReason`, `voidedBy`, `voidedAt`; its entry `VOIDED` with its reversal `RV` on the same date, or today once that month is closed (A3); the asset `ACTIVO`, `version` + 1, `disposed_on` null; an `audit_event` `fixed_asset_movement.void` (WARNING) with the reason and the reversal.

**Rules:** BR-AST-015, BR-APR-007, BR-JRN-005, BR-JRN-019, BR-AST-011, BR-AST-019

**Prototype:** None: V231 has no write-off's void (L21623 "Proceso pendiente de configuración"). The user's revision of the 19b list (2026-12-08).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular baja": the dialog shows the write-off (code, cause, book value, entry) and asks "Motivo"; "Anular baja" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/void` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; takes the company's depreciation advisory lock (since 2026-12-10, BR-AST-019); reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version, that it is `APROBADO` and a `BAJA` |
| 4 | System | Refuses its requester (`refuseVoidByAuthor`, `FIXED_ASSET_MOVEMENT`); then a later open month's run that skipped the asset (E8) |
| 5 | System | Voids the entry (`Postings.voidFor`: the reversal on the entry's date while its month is open, else today, A3) |
| 6 | System | Sets the movement `ANULADO`; sets the asset `ACTIVO` with no disposal date; writes `fixed_asset_movement.void` |
| 7 | System | Answers `200` with the movement, `ETag` its version |
| 8 | Web | "Baja anulada. El activo vuelve al registro." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not a voidable movement** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.kind`: a `PENDIENTE`, `RECHAZADO` or `ANULADO` movement, or an approved `TRASLADO` |

**E3: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E4: Its requester voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `FIXED_ASSET_MOVEMENT`, administrator included; the database refuses it too (`fixed_asset_movement_guard`) |

**E5: The month the reversal falls in is closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-005, BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month the reversal would fall in is closed (the write-off's while it is the current month, else the current one): `409` with `params.year` and `params.month` of that month; nothing changes. Tested by TC-AST-015-02 |

**E6: The entry is reconciled** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not reachable today (the entry names no bank account); the ledger asks every void (`EntryVoidHolds`) |

**E7: Waited too long for a lock** (at Steps 3 to 6) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

**E8: A later month's run skipped the asset** (at Step 4) `AST_LATER_RUN_SKIPPED` (BR-AST-019), since 2026-12-10

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the depreciation's advisory lock (taken before the asset, as a run's generation takes it) and the asset's lock: a live run of a month that starts after the write-off's date and is still `OPEN` has no line of the asset, the month is at or after the asset's first month and its quota is above 0 (`DepreciationQueue.skippedRun`). `409` with `params.year` and `params.month` of the latest such month and `params.code` (the asset); nothing changes. A fully depreciated asset does not hold it, nor a month closed since (its quota is lost, BR-AST-018). Tested by TC-AST-015-05, TC-AST-015-06, TC-AST-015-07 |
| 2 | Web | Says that month's depreciation is voided first (UC-AST-009, latest month first); once the write-off is voided the asset waits for it again |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

**A2: The requester sees the action** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The movement's `mayVoid` is false for its requester: "Anular baja" shows disabled with "Usted solicitó esta baja" |

**A3: The write-off's month is closed** (at Step 5; BR-JRN-019, since slice 13b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reversal is dated today, in the current month (open); the write-off and its entry keep their date. The asset is `ACTIVO` again as in the main flow. Tested by TC-AST-015-04 |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/void`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Lock order: since 2026-12-10 the company's depreciation advisory lock first (BR-AST-019), then the movement's asset `FOR NO KEY UPDATE`, the movement `FOR UPDATE`, then the entry and its period (`Postings.voidFor`), as UC-AST-013.

**Sample Response** `200`, `ETag: "3"`: the movement as UC-AST-011, `status` `ANULADO`, `voidReason`, `voidedBy`, `voidedByName`, `voidedAt`, `writeOff.entry` `{ "id", "number": "BAJ-2026-000001", "status": "VOIDED", "reversalNumber": "RV-2026-000004" }`, `mayVoid` false.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `AST_LATER_RUN_SKIPPED` (409), `TRE_ENTRY_RECONCILED` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-015-01 | A write-off voided by another person | An asset depreciated for June, written off | Void June's run; void the write-off as a third holder; void the run; generate June; write the asset off again | `409 AST_ASSET_DISPOSED` (UC-AST-009 E8); `200` `ANULADO`, the entry `VOIDED` with its reversal, `mayVoid` false; `200`; `201`; `200` | The asset `ACTIVO` with no disposal date and `last_movement_id` the movement; one `fixed_asset_movement.void` (WARNING) | api |
| TC-AST-015-02 | A void's refusals (E2 to E5) | An approved write-off; a pending one; an approved transfer | Void as its requester; a stale version; as a reader; with no reason; the pending one; the transfer; after June is closed | `422 JRN_VOID_BY_AUTHOR` with `FIXED_ASSET_MOVEMENT`; `412`; `403`; `400 REQUIRED`; `409 AST_MOVEMENT_STATUS_INVALID`; the same with `kind` `TRASLADO`; `409 JRN_PERIOD_CLOSED` | The asset still `BAJA` | api |
| TC-AST-015-03 | A write-off voided on screen | A write-off requested by the accountant and approved by the finance manager | As the administrator: "Anular baja" on the asset's page, "Motivo", "Anular baja"; as the accountant | "Baja anulada. El activo vuelve al registro."; the asset `Activo`; the button disabled with the reason | | e2e |
| TC-AST-015-04 | A write-off's void after its month is closed (A3) | A write-off approved on 15/06/2026; June closed; the clock on 10/07/2026 | Void the write-off as another holder | `200`, `ANULADO` | The entry stays dated 15/06/2026, its reversal dated 10/07/2026; the asset `ACTIVO` | api |
| TC-AST-015-05 | A write-off is not voided while a later run skipped the asset (E8) | A write-off approved in June; another asset depreciated in July's run on 15/07/2026 | Void the write-off; void July's run; void the write-off; generate July | `409 AST_LATER_RUN_SKIPPED` with year 2026, month 7, the asset's code; then `200`, `200`, `201` | The asset `BAJA` and the movement `APROBADO` after the refusal; `ACTIVO` after the void | api |
| TC-AST-015-06 | A fully depreciated asset does not hold its write-off's void (E8) | An asset whose June quota ends its depreciation, written off; July's run generated | Void the write-off | `200` | The asset `ACTIVO` | api |
| TC-AST-015-07 | A month closed since does not hold the void (E8) | A write-off approved in June; July's run generated without the asset; July closed | Void the write-off | `200` | The asset `ACTIVO`; July's quota of the asset is lost | api |

### UC-AST-016: Cancel an approved sale authorisation nobody used

**Goal:** Another holder of `fixed_asset.move` than the one who asked ends an approved authorisation to sell an asset that no sale used, so the asset is free to be asked for again at another price or left alone.

**Description:** Slice 19c stage 2, the user's decision of 2026-12-09 (point 2 of the slice's answers): an `APROBADO` movement of kind `VENTA` that no sale has used (BR-AST-017) is cancelled with a reason (1 to 500 characters) by a holder of `fixed_asset.move` who is not its requester (BR-APR-007; its approver may cancel it). The movement becomes `CANCELADO` with the reason, the canceller and the time, and keeps its number and its price; nothing is posted and the asset, which never left `ACTIVO`, takes a new request at once (one request waits per asset, BR-AST-016, and an authorisation in force is not a waiting one, so none was in the way). A movement a sale used is `APLICADO` and is not cancelled: its way back is the sale's void (UC-SAL-004), which leaves it `ANULADO`. A lapsed authorisation (past `authorized_until`) stays `APROBADO` and is cancellable, which only tidies the tray.

| Field | Value |
|---|---|
| Primary Actor | Asset mover |
| Trigger | "Cancelar autorización" on a `VENTA` movement's row in "Historial" or on the asset's page |

**Preconditions:** Permission `fixed_asset.move`; the movement an `APROBADO` `VENTA`; the canceller is not its requester.

**Postconditions (Success):** The movement `CANCELADO`, `version` + 1, with `voidReason`, `voidedBy`, `voidedAt`; the asset unchanged; an `audit_event` `fixed_asset_movement.cancel` (WARNING) with the code, the asset, the reason and the requester.

**Rules:** BR-AST-017, BR-AST-016, BR-APR-007

**Prototype:** None (the prototype has no sale of an asset).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar autorización": the dialog shows the movement (code, asset, price, in force through) and asks "Motivo"; "Cancelar autorización" |
| 2 | Web | Sends `POST /api/v1/fixed-asset-movements/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Checks the permission and the body; reads the movement's asset and locks it `FOR NO KEY UPDATE`, then the movement `FOR UPDATE`; checks the version, that it is `APROBADO` and a `VENTA` |
| 4 | System | Refuses its requester (`refuseVoidByAuthor`, `FIXED_ASSET_MOVEMENT`) |
| 5 | System | Sets the movement `CANCELADO` with the reason, the canceller and the time (`fixed_asset_movement_guard` allows only this change of an approved sale authorisation, by another person than its requester); writes `fixed_asset_movement.cancel` |
| 6 | System | Answers `200` with the movement, `ETag` its version, `mayCancel` false |
| 7 | Web | "Autorización cancelada. El activo puede solicitarse de nuevo." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `fixed_asset.move` |

**E2: Not a cancellable movement** (at Step 3) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.kind`: a `PENDIENTE`, `RECHAZADO`, `ANULADO`, `APLICADO` or `CANCELADO` movement, or an approved movement of another kind. Tested by TC-AST-016-02 |

**E3: Invalid body, not found, stale or missing version** (at Step 3) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing, blank or above 500 characters, or another field: `400`; an unknown movement or another company's: `404`; `If-Match` stale: `412`; missing: `428` |

**E4: Its requester cancels it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `FIXED_ASSET_MOVEMENT`, administrator included; the database refuses it too (`fixed_asset_movement_guard`). Tested by TC-AST-016-02 |

**E5: A sale uses it first** (at Steps 3 to 5) `AST_MOVEMENT_STATUS_INVALID` (BR-AST-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale invoice and this cancellation lock the asset first, so one of them goes first: a sale that went first leaves the movement `APLICADO` and the cancellation answers E2; a cancellation that went first leaves the sale refused with `AST_SALE_NOT_AUTHORIZED` (UC-SAL-003 E-asset) |

**E6: Waited too long for a lock** (at Steps 3 to 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: The user cancels the dialog** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cerrar". Nothing is sent |

**A2: The requester sees the action** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The movement's `mayCancel` is false for its requester: "Cancelar autorización" shows disabled with "Usted solicitó esta venta" |

#### API Endpoint

`POST /api/v1/fixed-asset-movements/{id}/cancel`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`. Lock order: the movement's asset `FOR NO KEY UPDATE`, the movement `FOR UPDATE`, as UC-AST-013.

**Sample Response** `200`, `ETag: "3"`: the movement as UC-AST-011, `status` `CANCELADO`, `voidReason`, `voidedBy`, `voidedByName`, `voidedAt`, `mayCancel` false.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AST_MOVEMENT_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-016-01 | An authorisation cancelled by another holder | An approved `VENTA` nobody used | Cancel as the approver; sell at the old price; ask again at another price and sell | `200` `CANCELADO`, `mayCancel` false; `409 AST_SALE_NOT_AUTHORIZED`; `201`, `201` | The reason, the canceller and the time kept; `fixed_asset_movement.cancel` (WARNING) with the reason; the asset `ACTIVO` after the cancellation and `VENDIDO` after the second sale | api |
| TC-AST-016-02 | The refusals (E2, E3, E4) | An approved `VENTA`; a pending one; a sale of the first | Cancel as its requester; the pending one; a stale version; an empty reason; the one a sale used | `422 JRN_VOID_BY_AUTHOR` with `FIXED_ASSET_MOVEMENT`; `409 AST_MOVEMENT_STATUS_INVALID`; `412 VERSION_CONFLICT`; `400`; `409 AST_MOVEMENT_STATUS_INVALID` | Nothing changes; the used movement stays `APLICADO`; no `fixed_asset_movement.cancel` event | api |
| TC-AST-016-03 | An authorisation cancelled on screen | A sale authorisation requested by the accountant and approved by the finance manager | As the administrator: "Cancelar autorización" in "Historial", "Motivo", "Cancelar autorización"; as the accountant | "Autorización cancelada. El activo puede solicitarse de nuevo."; the row `Cancelada`; the button disabled with the reason | | e2e |

## Implementation Status

| UC | Status |
|---|---|
| UC-AST-001 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 1: migration `ast_fixed_asset`, `FixedAssetClasses.kt`, `FixedAssetReadApiTest`); web 2026-12-07 (slice 19a stage 6, web part: the panel "Parámetros de depreciación" of `web/projects/areas/assets/src/register/assets-page.ts`; e2e `web/e2e/assets.register.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-002 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 1: migration `ast_fixed_asset`, `FixedAssetController.kt`, `FixedAssetService.kt`, `FixedAssetReadApiTest`); web 2026-12-07 (stage 6: `assets-page.ts`, the master and the location view; the branch and cost-centre filters only for who reads the dimensions, so LOG_GER, without `dimension.read`, sees the view without them; e2e `assets.register.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-003 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 1: migration `ast_fixed_asset`, `FixedAssetController.kt`, `FixedAssetService.kt`, `FixedAssetReadApiTest`); web 2026-12-07 (stage 6: `asset/asset-page.ts`; e2e `assets.register.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-004 | Implemented (backend and web): backend 2026-12-08 (slice 19a stage 2: migration `ast_fixed_asset_invoice`, `InvoiceAssets.kt` (`purchasing.api.FixedAssetIntake`), `FixedAssetService.complete`, `FixedAssetCompleteApiTest`, with purchasing's `SupplierInvoiceService` calling the intake); web 2026-12-08 (the master's tab "Por completar", `?vista=por-completar`, with its count, in `register/assets-page.ts`; `asset/complete-dialog.ts`, opened from the tab's row and from the pending asset's page, which shows its invoice; "Completar" only with `dimension.read`, the dimensions to choose from; e2e `web/e2e/assets.complete.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)). Not on screen: the supplier invoice's page does not link an asset line to its assets yet (UC-AST-002 `invoiceId`; the purchasing area's) |
| UC-AST-005 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 1: migration `ast_fixed_asset`, `FixedAssetController.kt`, `FixedAssetService.kt`, `AssetChecks.kt`, `FixedAssetUpdateApiTest`; E12 since stage 4, 2026-12-08, `DepreciationRunApiTest`); web 2026-12-07 (stage 6: `asset/asset-dialog.ts` and "Anular" on `asset-page.ts`; the business line picker only for who reads the dimensions; e2e `assets.register.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4); since 2026-12-08 the dialog shows disabled, with a note, what an invoice asset keeps (E11) and what a live depreciation freezes (E12), and "Anular" is offered only on an opening asset with no live depreciation; since the user's decision of 2026-12-08 the loader's void is refused, E13, `refuseVoidByAuthor` with `FIXED_ASSET`, migration `ast_opening_void_author`, TC-AST-005-15, and its "Anular" shows disabled with the reason, `assetVoidState`, e2e TC-AST-005-16 in `assets.load.spec.ts`) |
| UC-AST-006 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 3: `FixedAssetLoad.kt`, `AssetChecks.kt`, `FixedAssetLoadApiTest`); web 2026-12-07 (stage 6: `load/load-page.ts`, the file read and checked in the browser by `asset-rules.ts`; e2e `web/e2e/assets.load.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-007 | Implemented (backend and web): backend 2026-12-08 (slice 19a stage 4: migrations `jrn_depreciation_type` and `ast_depreciation`, `DepreciationRuns.kt`, `DepreciationQueue.kt`, `DepreciationRunApiTest`); web 2026-12-08 (`depreciation/depreciation-page.ts`, route `/activos-fijos/depreciacion`, menu entry "Depreciación" in the group "Activos fijos": "Generar" on a waiting month through a confirmation that runs the request, one `Idempotency-Key` per month kept across a retry; the journal page links a `DEPRECIATION_RUN` entry to the screen; e2e `web/e2e/assets.depreciation.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-008 | Implemented (backend and web): backend 2026-12-08 (slice 19a stage 4: `DepreciationRuns.kt`, `DepreciationQueue.waitingMonths`, `DepreciationRunApiTest`; stage 5 at slice 13a's merge, 2026-12-08: the close check `DepreciationPeriodChecks`, `DepreciationPeriodCheckApiTest`, TC-AST-008-04); web 2026-12-08 (`depreciation-page.ts`: "Meses por depreciar" and the runs, the year, the status, `sort=month` and the page in the URL; e2e `assets.depreciation.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-009 | Implemented (backend and web): backend 2026-12-08 (slice 19a stage 4: `DepreciationRuns.kt`, `DepreciationRunApiTest`); web 2026-12-08 (`depreciation-page.ts`: "Anular" with "Motivo" for `depreciation.void`, shown disabled with the reason to the run's generator, BR-APR-007; e2e `assets.depreciation.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-010 | Implemented (backend and web): backend 2026-12-07 (slice 19a stage 3: `FixedAssetBook.kt`, `FixedAssetBookApiTest`); web 2026-12-07 (stage 6: `book/book-page.ts`, print and CSV; e2e `web/e2e/assets.book.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) |
| UC-AST-011 | Implemented (backend and web): backend 2026-12-08 (slice 19b stage 1: migrations `apr_fixed_asset_movement_subject` and `ast_fixed_asset_movement`, `AssetMovements.kt`, `AssetMovementController.kt`, `AssetMovementApiTest`; stage 2, the write-off: migrations `jrn_asset_write_off_type` and `ast_fixed_asset_write_off`, `AssetWriteOffApiTest`); web 2026-12-08 (stage 3: `asset/movement-dialog.ts`, "Trasladar" and "Dar de baja" on `asset/asset-page.ts`; e2e `web/e2e/assets.movements.spec.ts`) |
| UC-AST-012 | Implemented (backend and web): backend 2026-12-08 (slice 19b stage 1: `AssetMovementReader`, `AssetMovementApiTest`); web 2026-12-08 (stage 3: `movements/movements-page.ts`, the tabs "Por autorizar" and "Historial"; e2e `web/e2e/assets.movements.spec.ts`) |
| UC-AST-013 | Implemented (backend and web): backend 2026-12-08 (slice 19b stage 1: `AssetMovementService.approve`, `AssetMovementApiTest`; stage 2: `AssetMovementService.writeOff`, `DepreciationQueue.firstWaiting`, `AssetWriteOffApiTest`); web 2026-12-08 (stage 3: `movements/movement-actions.ts`; e2e `web/e2e/assets.movements.spec.ts`) |
| UC-AST-014 | Implemented (backend and web): backend 2026-12-08 (slice 19b stage 1: `AssetMovementService.reject`, `AssetMovementApiTest`); web 2026-12-08 (stage 3: `movements/movement-actions.ts`; e2e `web/e2e/assets.movements.spec.ts`) |
| UC-AST-015 | Provisional id. Implemented (backend and web): backend 2026-12-08 (slice 19b stage 2: `AssetMovementService.void`, `AssetWriteOffApiTest`); web 2026-12-08 (stage 3: `movements/movement-actions.ts`, "Anular baja" on the asset's page and in the history; e2e `web/e2e/assets.movements.spec.ts`) |
| UC-AST-016 | Implemented (backend and web): backend 2026-12-09 on `track/assets-19c` (slice 19c stage 2: migration `ast_fixed_asset_sale_link` (the status `CANCELADO` and its guard branch), `AssetMovementService.cancel`, `AssetSaleInvoiceApiTest`); web 2026-12-09 (stage 3: `movements/movement-actions.ts` `cancelSale`, "Cancelar autorización" on the asset's page and in the history; e2e `web/e2e/assets.sale.spec.ts`, TC-AST-016-03) |
| Slice 19c stage 1 | Backend built 2026-12-09 on `track/assets-19c` (the asset's side of the sale of an asset; the sale invoice's side, UC-SAL-003, UC-SAL-004 and the sale line's new kind, and the web are stages 2 and 3): UC-AST-011 (the kind `VENTA` with `price`, TC-AST-011-14, TC-AST-011-15), UC-AST-012 (its filters by `VENTA` and `APLICADO`, the row's `sale` block), UC-AST-013 (the authorisation's approval and the contract `sales.api.FixedAssetSales`, TC-AST-013-14 to TC-AST-013-22), UC-AST-014 (a rejection as any movement). An asset `VENDIDO` is read as a `BAJA` one by UC-AST-002, UC-AST-003 (its `status`, `disposedOn`, its movements' `sale`), UC-AST-005 (E4: never changed or voided), UC-AST-009 (E8: its run is not voided), UC-AST-010 (the book drops it from its disposal's date) and UC-PAY-004 (E17: its invoice is not voided). Migrations `V20261209004000__coa_asset_sale_roles`, `V20261209004100__ast_fixed_asset_sale`; `AssetSales.kt`, `AssetSaleApiTest` |
| Slice 19c stages 2 and 3 | Built 2026-12-09 on `track/assets-19c`: the sale invoice's side (UC-SAL-001..005, UC-SAL-022, UC-SAL-023 revised; UC-SAL-003 A14 and E26; UC-SAL-004 for the asset's return), UC-AST-016, and the web: "Autorizar venta" (UC-AST-011), the labels of `VENTA`, `APLICADO`, `CANCELADO` and `VENDIDO`, "Factura de activos fijos" (`sales/src/sales/asset-sale-page.ts`) and the asset line of the sale's page. Migrations `V20261209004200__sal_sale_fixed_asset_line`, `V20261209004300__ast_fixed_asset_sale_link`; `AssetSaleInvoiceApiTest`, `AssetSaleApiTest` (now on real sales); `scripts/demo-data.py` step 8c |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AST_ASSET_DEPRECIATED` | 409 | UC-AST-005 (also UC-PAY-004) |
| `AST_ASSET_NOT_PENDING` | 409 | UC-AST-004 |
| `AST_ASSET_STATUS_INVALID` | 409 | UC-AST-005, UC-AST-011 (also UC-SAL-003, `FixedAssetSales`) |
| `AST_SALE_NOT_AUTHORIZED` | 409 | UC-AST-013 (`FixedAssetSales`, also UC-SAL-003) |
| `AST_CLASS_ACCOUNT_MISMATCH` | 422 | UC-AST-004 |
| `AST_DIMENSION_REQUIRED` | 422 | UC-AST-004, UC-AST-005, UC-AST-006 |
| `AST_EARLIER_MONTH_WAITING` | 409 | UC-AST-007 |
| `AST_NOTHING_TO_DEPRECIATE` | 409 | UC-AST-007 |
| `AST_MOVEMENT_PENDING` | 409 | UC-AST-011, UC-AST-005 (also UC-PAY-004, UC-SAL-003) |
| `AST_MOVEMENT_STATUS_INVALID` | 409 | UC-AST-013, UC-AST-014 |
| `AST_RUN_NOT_LATEST` | 409 | UC-AST-009 |
| `AST_TRANSFER_SAME_LOCATION` | 422 | UC-AST-011 |
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-AST-013, UC-AST-014 |
| `AST_RUN_STATUS_INVALID` | 409 | UC-AST-009 |
| `AUTH_FORBIDDEN` | 403 | every use case |
| `AUTH_UNAUTHENTICATED` | 401 | every use case |
| `CSRF_TOKEN_INVALID` | 403 | UC-AST-004, UC-AST-005, UC-AST-006, UC-AST-007, UC-AST-009, UC-AST-011, UC-AST-013, UC-AST-014 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-AST-006, UC-AST-007, UC-AST-011 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-AST-006, UC-AST-007, UC-AST-011 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-AST-007 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-AST-007 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-AST-007 |
| `JRN_PERIOD_CLOSED` | 409 | UC-AST-004, UC-AST-005, UC-AST-006, UC-AST-007, UC-AST-009 |
| `JRN_PERIOD_MISSING` | 409 | UC-AST-004, UC-AST-005, UC-AST-006, UC-AST-007 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-AST-009 |
| `QUERY_PARAM_INVALID` | 400 | UC-AST-001, UC-AST-002, UC-AST-008, UC-AST-010, UC-AST-012 |
| `RESOURCE_NOT_FOUND` | 404 | UC-AST-003, UC-AST-004, UC-AST-005, UC-AST-009, UC-AST-011, UC-AST-013, UC-AST-014 |
| `SERVICE_UNAVAILABLE` | 503 | UC-AST-004, UC-AST-005, UC-AST-006, UC-AST-007, UC-AST-009, UC-AST-011, UC-AST-013, UC-AST-014 |
| `SORT_FIELD_INVALID` | 400 | UC-AST-001, UC-AST-002, UC-AST-008, UC-AST-012 |
| `VALIDATION_FAILED` | 400 | UC-AST-004, UC-AST-005, UC-AST-006, UC-AST-007, UC-AST-009, UC-AST-011, UC-AST-013, UC-AST-014 |
| `VERSION_CONFLICT` | 412 | UC-AST-004, UC-AST-005, UC-AST-009, UC-AST-013, UC-AST-014 |
| `VERSION_REQUIRED` | 428 | UC-AST-004, UC-AST-005, UC-AST-009, UC-AST-013, UC-AST-014 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `fixed_asset.read` | UC-AST-001, UC-AST-002, UC-AST-003, UC-AST-008, UC-AST-010 (and every other); UC-AST-010's ledger side also needs `report.read` (A2), which `LOG_GER` lacks | `ADMIN`, `CONTADOR`, `FIN_GER`, `LOG_GER`, `AUDITOR` |
| `fixed_asset.update` | UC-AST-004, UC-AST-005 | `ADMIN`, `CONTADOR` |
| `fixed_asset.import` | UC-AST-006 | `ADMIN`, `CONTADOR` |
| `depreciation.post` | UC-AST-007 | `ADMIN`, `CONTADOR` |
| `depreciation.void` | UC-AST-009 (never the run's generator, BR-APR-007) | `ADMIN`, `FIN_GER` |
| `fixed_asset.move` | UC-AST-011, UC-AST-013, UC-AST-014 (a movement's requester never decides it, BR-APR-002) | `ADMIN`, `CONTADOR`, `FIN_GER` |

Audit actions written by this module: `fixed_asset.update` (INFO), `fixed_asset.void` (WARNING; also each asset of a voided invoice, with `invoiceVoided`), `fixed_asset.load` (INFO), `fixed_asset.create` (INFO, each pending asset of a posted invoice, stage 2), `fixed_asset.complete` (INFO, UC-AST-004), `depreciation_run.create` (INFO, UC-AST-007), `depreciation_run.void` (WARNING, UC-AST-009), `report.export` (INFO, UC-AST-010's CSV), and since slice 19b `fixed_asset_movement.request` (INFO, UC-AST-011), `fixed_asset_movement.approve` (INFO for a transfer, WARNING for a write-off and for a sale authorisation, UC-AST-013), `fixed_asset_movement.reject` (INFO, UC-AST-014), and since slice 19c `fixed_asset_movement.apply` (WARNING, a sale invoice used an authorisation, `FixedAssetSales.sold`) and `fixed_asset_movement.void` (WARNING, also a sale's void giving the asset back).
