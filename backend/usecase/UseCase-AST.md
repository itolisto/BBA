# UseCase-AST

## Module Overview

The company's fixed assets: the classes that set each asset's rate and accounts, the register of assets with their location, the opening load of the assets owned before the company starts on the system, the monthly depreciation, and the asset book at a date against the ledger. Backend module `assets` (package `assets.ast`); web area `assets` (`web/CLAUDE.md`, "Workspace layout"), menu group "Activos fijos".

Written 2026-12-07 from the slice 19 list approved by the user the same day (`docs/decisions/sources/v136-parity/lists/19.md`, with the answers of plan §5f: decision 2 **no**, the class accounts stay open to other postings and the book's agreement stays a report; decision 3, the depreciation entry type DEP; decision 5, the per-class difference shown, not blocking; decision 8, the permissions; decision 9, a mistaken opening asset set `ANULADO`). Driving answers: c-118 b (a person generates the month's depreciation), c-119 b (one pending asset per unit of an invoice's asset line), c-120 a (the opening load without an entry; the book must agree with the opening balances), a-20 (no capitalisation threshold), a-21 a (no residual value). **Provisional until the accountant answers:** a-68 c (depreciation from the start month, full months, no proration), a-69 a (the nine V41 classes at the law's maximum rates, BR-AST-001) and a-76 (an opening asset keeps its own rate, at most its class's: BR-AST-002).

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

- [UC-AST-001: List asset classes, rates and accounts](AST/UC-AST-001.md)

- [UC-AST-002: List assets: the master and the location view](AST/UC-AST-002.md)

- [UC-AST-003: View an asset](AST/UC-AST-003.md)

- [UC-AST-004: Complete a pending asset](AST/UC-AST-004.md)

- [UC-AST-005: Change an asset, or void a mistaken opening asset](AST/UC-AST-005.md)

- [UC-AST-006: Load existing assets](AST/UC-AST-006.md)

- [UC-AST-007: Generate a month's depreciation](AST/UC-AST-007.md)

- [UC-AST-008: List depreciation runs and the months waiting](AST/UC-AST-008.md)

- [UC-AST-009: Void a depreciation run](AST/UC-AST-009.md)

- [UC-AST-010: Asset book at a date against the ledger](AST/UC-AST-010.md)

- [UC-AST-011: Request an asset's movement](AST/UC-AST-011.md)

- [UC-AST-012: List movements: the tray and the history](AST/UC-AST-012.md)

- [UC-AST-013: Approve an asset's movement](AST/UC-AST-013.md)

- [UC-AST-014: Reject an asset's movement](AST/UC-AST-014.md)

- [UC-AST-015: Void an approved write-off](AST/UC-AST-015.md)

- [UC-AST-016: Cancel an approved sale authorisation nobody used](AST/UC-AST-016.md)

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
| UC-AST-008 | Implemented (backend and web): backend 2026-12-08 (slice 19a stage 4: `DepreciationRuns.kt`, `DepreciationQueue.waitingMonths`, `DepreciationRunApiTest`; stage 5 at slice 13a's merge, 2026-12-08: the close check `DepreciationPeriodChecks`, `DepreciationPeriodCheckApiTest`, TC-AST-008-04); web 2026-12-08 (`depreciation-page.ts`: "Meses por depreciar" and the runs, the year, the status, `sort=month` and the page in the URL; e2e `assets.depreciation.spec.ts`, run green 2026-12-08 (merge of 19a stages 2 and 4)) Revision ASSETS-01 (`voidable` and `blockingMonth` per run): designed 2026-12-21, not built. Revision ASSETS-01 (`voidable`, `blockingMonth`): backend built 2026-12-21 (track `api-queues`, TC-AST-008-06), web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): `voidable` folds the session's own run and a disposed asset, `blockingMonth` is the earliest month, `disposedAsset` (backend, TC-AST-008-06, TC-AST-015-01); the screen disables "Anular" with the reason. |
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
