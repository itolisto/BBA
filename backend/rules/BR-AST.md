# BR-AST: Fixed assets

The V52 asset list was the nine-class one in `controlInit` (V52 L2988-2997); in the V136 reference the same nine classes sit in `controlInit` (L3380-3389), on legacy 4-digit accounts. V136's winning screens ("Maestro de activos fijos" `assetView` L4236, "Existencias por ubicación" L13489, "Libro de Activos Fijos" `assetBookView` L4239) create no asset and run no depreciation: assets come only from a supplier invoice's asset line (L6223, L6496). The slice 19 list (the user's approval of 2026-12-07, `UseCase-AST.md`) ports the classes to the V41 chart and adds the opening load, the monthly depreciation and the book against the ledger.

### BR-AST-001: Asset classes and rates
| Field | Value |
|---|---|
| Statement | An asset belongs to a class of the company that sets its annual depreciation rate and names three active posting accounts: its asset account, its accumulated depreciation account and its depreciation expense account; no two classes share an asset account. The classes are the nine own-property classes of the V41 chart (Inmuebles 5 %, Mobiliario y equipo 20 %, Equipo de computación 33.33 %, Herramientas 25 %, Equipo de lavandería 20 %, Camiones de transporte 20 %, Motocicletas 20 %, Vehículos 20 %, Otros depreciables 10 %), with the asset accounts 121010101-109, the accumulated accounts 121010185-193 and the expense accounts 612010144-152 in that order; no land, plantation or own-machinery class (no V41 account), leased equipment (1210201) is not a class, and V136's fallback to LAND at 0 % for an invoice asset with no class is not ported. The classes are read-only: a change is a migration until the accountant answers a-69. |
| Source | Prototype `controlInit` (V52 L2988-2997; V136 L3380-3389), the note that the rates must be validated with fiscal policy (V136 L4237). Revised by the slice 19 list (user, 2026-12-07): **provisional** on the accountant's a-69 (answer a assumed: the V41 accounts at the law's maximum rates), seeded per company (`db/seeds/130_demo_fixed_asset_classes.sql`) |
| Status | Draft |
| Enforced by | UC-AST-001 (the list); database: `fixed_asset_class_guard` (three active posting accounts), the unique asset account and the distinct accounts check (`V20261207230000__ast_fixed_asset`) |
| Related / Conflicts | BR-TAX-013 (statutory maximums: every class sits at its law class's rate; Equipo de lavandería is machinery). BR-COA-002 (the legacy 1201-1216 accounts of the prototype are not ported). Decision 2 of the 19 list is no (user, 2026-12-07): the class accounts are not controlled accounts, so other documents and manual entries may post to them; the book shows the difference (BR-AST-012) |
| Last reviewed | 2026-12-07 |

### BR-AST-002: Monthly straight-line depreciation
| Field | Value |
|---|---|
| Statement | An asset's monthly depreciation is round half-up of its cost × its annual rate ÷ 12, capped at what remains (cost less accumulated depreciation), from its first month, in full months without proration, once per asset and month, for `ACTIVO` assets only; no residual value. An asset's rate is its class's; an opening asset keeps its own rate, which defaults to its class's and is never above it. |
| Source | Prototype `controlRunDepreciation` V52 L3135, V136 L3527 (unreachable from V136's screens). Revised by the slice 19 list (user, 2026-12-07): c-118 b (a person generates the month), a-21 a (no residual value); **provisional** on a-68 c (from the month the asset starts being used, full month, no proration) and on a-76 (an opening asset keeps its own rate; the 19 list's flag on a-69: under a-69 a the class would set the rate, and BR-TAX-013 says a chosen rate is never varied) |
| Status | Draft |
| Enforced by | UC-AST-006 (an opening asset's rate, above 0 and at most its class's, E4), UC-AST-005 (E5: a rate or a class change keeps it at most the class's); database: `fixed_asset_guard`, `fixed_asset_rate_ck` and `fixed_asset_class_guard` (a class rate never below a live asset's, V20261207230000). The quota itself: UC-AST-007 (`DepreciationQueue.QUOTA`, the assets waiting for a month; A3, the last quota; TC-AST-007-01, TC-AST-007-03), and the database's `depreciation_line_guard` (a line's amount is the quota and above 0, an `ACTIVO` asset only, from its first month, once per asset and month by `depreciation_line_live_uq`; V20261208150100, TC-AST-007-06); slice 19a stage 4, built 2026-12-08 |
| Related / Conflicts | BR-TAX-013, BR-JRN-004. The legacy 6117/1290 accounts are replaced by each class's (BR-AST-001). V136's `controlProjectedDep` counts months differently and is not ported; no capitalisation threshold (a-20) |
| Last reviewed | 2026-12-08 (stage 4 built: Enforced by); 2026-12-07 |

### BR-AST-003: Capitalised value from an invoice
| Field | Value |
|---|---|
| Statement | An asset created from a supplier invoice is capitalised at the invoice line base, net of IVA when the IVA credit applies and at the gross when it does not. |
| Source | Prototype `splitTax20` L6005, `postInvoice20` asset branch L6063 |
| Status | Draft |
| Enforced by | UC-PAY-003 step 10 and UC-PAY-012/014 through `purchasing.api.FixedAssetIntake.created` (slice 19a stage 2, built 2026-12-08: each asset a share of the stored line base, which BR-PAY-008 computed); database: `fixed_asset_invoice_check` (a line's assets sum to its base) (V20261208140000); TC-AST-004-02 |
| Related / Conflicts | BR-TAX-016, BR-PAY-008, BR-AST-005 (one asset per unit, each a share of this base) |
| Last reviewed | 2026-12-08 (stage 2 built: Enforced by); 2026-12-07 |

### BR-AST-004: Manual asset data
| Field | Value |
|---|---|
| Statement | A manually created asset requires a unique code, a description, an invoice and a capitalised cost above zero. |
| Source | Prototype `assetAdd` L3366 (V52; V136 L3758, reached by no visible control) |
| Status | Superseded by BR-AST-005 and BR-AST-008 (the slice 19 list, user 2026-12-07: c-119 b, c-120 a): an asset enters only from a supplier invoice's line or the opening load; no manual creation picking an invoice |
| Enforced by | none (superseded) |
| Related / Conflicts | BR-APR-001 lists ASSET as approvable, but the prototype creates it ACTIVO with no approval; the approval is for transfers and write-offs (slice 19b) |
| Last reviewed | 2026-12-07 |

### BR-AST-005: An invoice's asset line creates its pending assets
| Field | Value |
|---|---|
| Statement | In the transaction that posts a supplier invoice, each `ACTIVO_FIJO` line, in whole units from 1 to 100, creates one `PENDIENTE` asset per unit, each costing the line's base divided by its units (BR-AST-003), the last taking the remaining cents, dated the invoice date, on the line's account. |
| Source | The user's answer c-119 b (2026-12-07: one pending asset per unit, completed in Activos fijos), the slice 19 list (approved 2026-12-07) |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 10, the revision 19a stage 2; E2: a unit costs at least a cent), UC-PAY-012 and UC-PAY-014 (when a waiting invoice posts) through `purchasing.api.FixedAssetIntake.created`, implemented by `assets` (`InvoiceAssets.kt`), slice 19a stage 2 built 2026-12-08; UC-AST-002, UC-AST-003 (the pending assets and their invoice), UC-AST-005 (E11: an invoice asset is voided only with its invoice); database: `fixed_asset_guard` (an invoice asset starts `PENDIENTE` at its class's rate; its line, cost, date and account frozen), `fixed_asset_invoice_ck`, `fixed_asset_completed_ck` and the deferred `fixed_asset_invoice_check` (an `ACTIVO_FIJO` line of whole units, its account, its invoice's date, live only with a posted invoice, at most its units, costs summing to the base) (V20261208140000); TC-AST-004-02, TC-AST-004-05. That every unit of a posted line has its asset is the application's, not the database's (purchasing's tests run without `assets`) |
| Related / Conflicts | BR-AST-003, BR-AST-006, BR-AST-007; supersedes BR-AST-004 with BR-AST-008 |
| Last reviewed | 2026-12-08 (stage 2 built: Enforced by); 2026-12-07 |

### BR-AST-006: A pending asset's completion and what freezes
| Field | Value |
|---|---|
| Statement | A pending asset becomes `ACTIVO` with a class whose asset account is its own, an active branch and cost centre, and the other dimensions the class's expense account requires, and a start month not before its acquisition month and not in a closed period; an `ACTIVO` asset sits on its class's asset account; its class, start month, cost, branch and cost centre freeze from its first live depreciation. Since slice 19b an `ACTIVO` asset's branch and cost centre change only through an approved transfer (BR-AST-014), never by a change of the asset (UC-AST-005), and a transfer is not a change its freeze refuses: months already depreciated keep their entries at the old location. Since slice 19b stage 2 a `BAJA` asset changes nothing at all (BR-AST-015) until its write-off is voided (UC-AST-015). |
| Source | The user's answer c-119 b (2026-12-07), the slice 19 list (approved 2026-12-07); the start month **provisional** on a-68 c; the freeze from BR-TAX-013 (a chosen rate and its base are not varied); the location by a transfer only: the 19b list (approved by the user 2026-12-08) |
| Status | Draft |
| Enforced by | UC-AST-006 (an opening asset sits on its class's asset account and carries the dimensions its expense account requires, E5), UC-AST-005 (E5, E6: a class change moves the asset account with it; a business line the expense account requires is not cleared); database: `fixed_asset_guard` (V20261207230000). The completion: UC-AST-004 (E4 to E9; slice 19a stage 2, built 2026-12-08, TC-AST-004-01, TC-AST-004-03); database: `fixed_asset_completed_ck` (an `ACTIVO` asset has its branch, cost centre and start month, a `PENDIENTE` one none) and `fixed_asset_guard` as replaced (PENDIENTE becomes ACTIVO or ANULADO only; the branch and cost centre set only by the completion), `fixed_asset_class_guard` as replaced (a class's asset account does not change while a pending asset names it) (V20261208140000). The freeze: UC-AST-005 E12 (`AST_ASSET_DEPRECIATED`, TC-AST-005-14), and the database's `fixed_asset_depreciated_tg` (V20261208150100, TC-AST-007-05), slice 19a stage 4, built 2026-12-08; as UC-AST-005 was written with stage 1, the freeze also covers the rate, the business line, the acquisition date and an opening asset's amounts, which this statement does not name (reported to the user with stage 4); since slice 19b stage 1: `fixed_asset_guard` as replaced (`V20261209002000__ast_fixed_asset_movement`: an `ACTIVO` asset's branch and cost centre change only when `last_movement_id` moves, in the same write, to an approved transfer of this asset decided in the same transaction, from its origin to its destination; TC-AST-013-06), UC-AST-013; since slice 19b stage 2: UC-AST-005 E4 with `BAJA` (TC-AST-013-09) and `fixed_asset_guard` as replaced (V20261209002200) |
| Related / Conflicts | BR-JRN-013 (the dimensions a line on the expense account must carry), BR-AST-008 |
| Last reviewed | 2026-12-08 (slice 19b stage 2: a `BAJA` asset is frozen); 2026-12-08 (slice 19b stage 1: a location changes only by a transfer); 2026-12-08 (stage 4 built: Enforced by); 2026-12-08 (stage 2 built: Enforced by); 2026-12-07 |

### BR-AST-007: An asset line names a class's asset account
| Field | Value |
|---|---|
| Statement | A purchase order's or a supplier invoice's `ACTIVO_FIJO` line names an active class's asset account, in whole units from 1 to 100. |
| Source | The slice 19 list, decision 1 (user, 2026-12-07: approved); derived from c-119 b. Decision 2 (user, 2026-12-07: no): the classes' accounts are not controlled accounts |
| Status | Draft |
| Enforced by | UC-PAY-003 (E2: whole units 1 to 100; E3: an active class's asset account, `purchasing.api.FixedAssetIntake.assetAccountsAmong`; TC-PAY-003-45), UC-PAY-012 and UC-PAY-014 (checked again when a waiting invoice posts), UC-PUR-003, UC-PUR-004 and UC-PUR-011 (whole units only: an order line names no account; TC-PUR-003-12), UC-AST-004 (E5: the class is the one the account names, `AST_CLASS_ACCOUNT_MISMATCH`); database: the deferred `fixed_asset_invoice_check` (an invoice asset's line is `ACTIVO_FIJO`, of whole units 1 to 100, on the asset's account) and `fixed_asset_guard` (an asset sits on its class's asset account) (V20261208140000). Slice 19a stage 2, built 2026-12-08 |
| Related / Conflicts | Narrows BR-PAY-009 (Draft, revised with stage 2); BR-AST-001. An order's asset line names no account, so a class's asset account is checked only at the invoice: an approved order may still be refused at invoicing for its account, not for its units |
| Last reviewed | 2026-12-08 (stage 2 built: Enforced by); 2026-12-07 |

### BR-AST-008: The opening load
| Field | Value |
|---|---|
| Statement | An asset owned before the company starts on the system is loaded without an entry, with its class, description, acquisition date, cost, accumulated depreciation (0 to the cost), the month that depreciation covers through (named exactly when it is above 0, not before the start month), start month (not before the acquisition month), rate (BR-AST-002), branch, cost centre, optional business line, serial, custodian, previous code and reference; its first month (the month after the one it is depreciated through, else its start month) is not in a closed period, so no month counts twice. An opening asset loaded by mistake, with no live depreciation, is set `ANULADO` with a reason, by another person than its loader (BR-APR-007); an `ANULADO` asset never changes again. Since slice 19b it is not voided while a movement of it waits (BR-AST-016). Since slice 19b stage 2 a written-off (`BAJA`) opening asset is not voided either: its write-off is voided first (UC-AST-015). |
| Source | The user's answer c-120 a (2026-12-07: opening load without an entry; the book must agree with the opening balances), the slice 19 list and its decision 9 (approved 2026-12-07); the user's decision 2026-12-08 (the loader does not void it, ADMIN included, like every other void); no void while a movement waits: the 19b list (approved by the user 2026-12-08) |
| Status | Draft |
| Enforced by | UC-AST-006 (E2, E3, E6), UC-AST-005 (E4, E7, E8, A2, and E13: the loader's void, `JRN_VOID_BY_AUTHOR`, TC-AST-005-15, TC-AST-005-16); database: `fixed_asset_opening_ck`, `fixed_asset_start_month_ck`, `fixed_asset_void_ck` and `fixed_asset_guard` (V20261207230000), `fixed_asset_void_author_tg` (V20261208160000); since slice 19b stage 1: UC-AST-005 E14 (`AST_MOVEMENT_PENDING`, TC-AST-005-17) and `fixed_asset_guard` as replaced (V20261209002000); since slice 19b stage 2: UC-AST-005 E4 (`AST_ASSET_STATUS_INVALID` with `BAJA`) and `fixed_asset_guard` as replaced (V20261209002200) |
| Related / Conflicts | BR-AST-012 (the book against the ledger's opening balances), BR-NUM-002 (the AF code). Supersedes BR-AST-004 with BR-AST-005. Setting a mistaken opening asset `ANULADO` follows BR-APR-007 though the asset posted nothing (the user's decision 2026-12-08, which replaced the reading that its loader may correct it) |
| Last reviewed | 2026-12-08 (slice 19b stage 2: a `BAJA` asset is not voided); 2026-12-08 (slice 19b stage 1: no void while a movement waits); 2026-12-08 (the user's decision: the loader does not void it); 2026-12-07 |

### BR-AST-009: Generating a month's depreciation
| Field | Value |
|---|---|
| Statement | A person generates the depreciation of an open month not after the current one, earlier waiting open months first: one entry dated the month's last day, debiting each class's expense account and crediting its accumulated account, aggregated by account, branch, cost centre and business line, with each asset's amount kept in the run; a later generation of the month posts only the assets still waiting. |
| Source | The user's answer c-118 b (2026-12-07), the slice 19 list (approved 2026-12-07; entry type DEP, decision 3) |
| Status | Draft |
| Enforced by | UC-AST-007 (E2 to E5, A2; TC-AST-007-01, TC-AST-007-02, TC-AST-007-04), UC-AST-008 (the months waiting, TC-AST-008-01); database: `depreciation_line_guard` (a line only into its own month's run generated in the same transaction, on its class's accounts and the asset's dimensions) and the deferred `depreciation_run_entry_agrees` on the run and on `journal_entry` (`journal_entry_depreciation_run_tg`: the entry dated the month's last day, with the run's total, its lines the run's lines grouped by account and dimensions) (V20261208150100, TC-AST-007-05, TC-AST-007-06); the ledger's `V20261208150000__jrn_depreciation_type` (origin `ASSETS`, type `DEP`, document `DEPRECIATION_RUN`). Slice 19a stage 4, built 2026-12-08 |
| Related / Conflicts | BR-AST-002, BR-JRN-010 (an entry's lines; one line per asset would pass it past about 250 assets), BR-NUM-001 |
| Last reviewed | 2026-12-08 (stage 4 built: Enforced by); 2026-12-07 |

### BR-AST-010: A month's depreciation is complete
| Field | Value |
|---|---|
| Statement | A month's depreciation is complete when no `ACTIVO` asset depreciable in it (its first month at or before it, value remaining) lacks a live depreciation for it; a month with no depreciable asset holds nothing, and pending assets do not hold it. |
| Source | The user's answer c-118 b (2026-12-07: the close requires it), the slice 19 list, decision 6 (approved 2026-12-07) |
| Status | Draft |
| Enforced by | BR-PER-008 check 6, `AST_DEPRECIATION_MISSING`: `DepreciationPeriodChecks` (`assets.ast`, slice 19a stage 5, built at slice 13a's merge 2026-12-08; TC-AST-008-04), through `ledger.api.PeriodCloseChecks` (UC-PER-003 E7, UC-PER-006); its count is `DepreciationQueue.waiting`, which UC-AST-007 and UC-AST-008 use (TC-AST-008-01) |
| Related / Conflicts | Refines BR-PER-002 (a check of the close), not BR-PER-005 (an outside party) |
| Last reviewed | 2026-12-08 (stage 5: Enforced by); 2026-12-07 |

### BR-AST-011: Voiding a depreciation run
| Field | Value |
|---|---|
| Statement | A depreciation run is voided with a reason by someone other than whoever generated it, while its month is open and none of its assets has a later live depreciation; its entry is reversed and the month waits again. Since slice 19b stage 2, a run is not voided while one of its assets is `BAJA` (BR-AST-015, BR-AST-018): the write-off is voided first (UC-AST-015). |
| Source | The slice 19 list (approved 2026-12-07) |
| Status | Draft |
| Enforced by | UC-AST-009 (E3 to E6, TC-AST-009-01, TC-AST-009-02), UC-AST-005 E12 (an asset's figures change again once its runs are voided); database: `depreciation_run_guard` (only the void changes a run, never by its generator), `depreciation_line_guard` (a line stops being live only after its run's void, latest month first, and none is inserted before a live later month) and the deferred run ↔ entry agreement (the entry `VOIDED` exactly when the run is `ANULADA`) (V20261208150100, TC-AST-007-05, TC-AST-007-06). Slice 19a stage 4, built 2026-12-08; since slice 19b stage 2 (2026-12-08): UC-AST-009 E8 (`AST_ASSET_DISPOSED`, TC-AST-015-01) and `depreciation_line_disposed_tg` (a line of a `BAJA` asset stays live, V20261209002200, TC-AST-013-12); UC-AST-015 (the write-off voided first frees the run, TC-AST-015-01) |
| Related / Conflicts | BR-APR-007 (widened by stage 4 to the run), BR-JRN-005 |
| Last reviewed | 2026-12-08 (slice 19b stage 2: a `BAJA` asset holds its run); 2026-12-08 (stage 4 built: Enforced by); 2026-12-07 |

### BR-AST-012: The asset book against the ledger
| Field | Value |
|---|---|
| Statement | The asset book at a date shows each asset acquired on or before it and not `ANULADO`, with its cost, its accumulated depreciation (the opening amount plus its live depreciation dated on or before the date) and its book value, and per class the totals beside the ledger's balances at that date of the class's asset and accumulated depreciation accounts and the differences; a difference is shown, never blocking. Since slice 19b stage 2, an asset written off counts until the day before its disposal date (its write-off's entry credits its account on that date) and not from it. |
| Source | The user's answer c-120 a (2026-12-07), the slice 19 list, decision 5 (approved 2026-12-07: the difference shown now, not blocking; a blocking check joins with the go-live plan's opening-balances import). Prototype `assetBookView` V136 L4239 (no ledger comparison) |
| Status | Draft |
| Enforced by | UC-AST-010; UC-AST-003 and UC-AST-002 (an asset's accumulated depreciation and book value); since stage 4 (2026-12-08) the live depreciation counts, in the book from the last day of its month, the date its entry carries (TC-AST-007-01, TC-AST-010-08); since slice 19b stage 2 (2026-12-08): TC-AST-010-09 |
| Related / Conflicts | BR-AST-001 (the class accounts stay open to other postings: decision 2 no, so the difference is a report), BR-AST-008. Who sees the ledger's side is a permission, not this rule: the balances and differences go only to a holder of `report.read` as well as `fixed_asset.read` (user, 2026-12-07; UC-AST-010 A2, PERMISSIONS.md "AST") |
| Last reviewed | 2026-12-08 (slice 19b stage 2: the disposal date); 2026-12-07 |

### BR-AST-013: An invoice's void and its assets
| Field | Value |
|---|---|
| Statement | A supplier invoice's void is refused while one of its assets has a live depreciation or, since slice 19b, a movement waiting (BR-AST-016); otherwise the void sets its assets `ANULADO`. Since slice 19b stage 2, it is also refused while one of its assets is written off (`BAJA`): the write-off is voided first (UC-AST-015). |
| Source | The slice 19 list (approved 2026-12-07); the movement waiting: the 19b list (approved by the user 2026-12-08) |
| Status | Draft |
| Enforced by | UC-PAY-004 (the revision 19a stage 2: the invoice's assets locked and set `ANULADO` through `purchasing.api.FixedAssetIntake.checkVoid` and `voided`, TC-AST-004-04; since stage 4 (built 2026-12-08) the refusal while one has a live depreciation, `AST_ASSET_DEPRECIATED`, E14, TC-AST-004-07), UC-AST-005 (E11: an invoice asset is not voided on its own); database: the deferred `fixed_asset_invoice_check` (an invoice asset is `ANULADO` exactly when its invoice is `ANULADA`) and the deferred `supplier_invoice_fixed_asset_tg` on purchasing's `supplier_invoice` (a void that leaves one of its assets live is refused at commit, whoever writes it) (V20261208140000, TC-AST-004-05), and since stage 4 `fixed_asset_depreciated_tg` (an asset with a live depreciation is not voided, V20261208150100, TC-AST-007-05). Slice 19a stage 2, built 2026-12-08; since slice 19b stage 1: UC-PAY-004 E16 (`AST_MOVEMENT_PENDING` through `FixedAssetIntake.checkVoid`, TC-AST-004-10) and `fixed_asset_guard` as replaced (no void while a movement waits, V20261209002000); since slice 19b stage 2 (2026-12-08): UC-PAY-004 E17 (`AST_ASSET_DISPOSED` through `FixedAssetIntake.checkVoid`, TC-PAY-004-20) and `fixed_asset_guard` as replaced (a `BAJA` asset is never set `ANULADO`, V20261209002200) |
| Related / Conflicts | Widens BR-PAY-011 (Draft, revised with stage 2) |
| Last reviewed | 2026-12-08 (slice 19b stage 2: a written-off asset refuses the void); 2026-12-08 (slice 19b stage 1: a waiting movement refuses the void); 2026-12-08 (stage 4 built: Enforced by); 2026-12-08 (stage 2 built: Enforced by); 2026-12-07 |

### BR-AST-014: An asset's transfer
| Field | Value |
|---|---|
| Statement | A transfer moves an `ACTIVO` asset to another branch or cost centre (at least one differs from where it is), both active, and to a new custodian when one is given (else it keeps its own), on the business date it is approved (BR-AST-016). It posts nothing: the months already depreciated keep their entries and lines at the old location, and the next run posts at the new one. The movement keeps where the asset was when it was requested (branch, cost centre and custodian). |
| Source | The 19b list (approved by the user 2026-12-08, every recommendation accepted); plan §5d and §5f (`v136-parity-plan.md`: one step by another holder of the permission for moving an asset); V231 L21623 ("Traslados de activos fijos": origin, destination, custodian, authorisation and history; "Proceso pendiente de configuración") |
| Status | Draft |
| Enforced by | UC-AST-011 (E6, E7: `AST_TRANSFER_SAME_LOCATION`; TC-AST-011-01, TC-AST-011-03, TC-AST-011-04), UC-AST-013 (main flow, E6; TC-AST-013-01, TC-AST-013-05); database: `fixed_asset_movement_transfer_ck` and `fixed_asset_movement_guard` (a transfer's origin is where the asset is, its destination active) and `fixed_asset_guard` as replaced (the asset moves exactly as its approved transfer says) (V20261209002000; TC-AST-011-10, TC-AST-013-06). Slice 19b stage 1, backend built 2026-12-08 |
| Related / Conflicts | BR-AST-006 (a location changes only through a transfer), BR-AST-016 (its authorisation), BR-AST-012 (the book reads the asset's present location). A transfer does not change the business line: the dimensions the class's expense account requires (BR-AST-006) are unchanged by it, since no account requires a branch and every asset carries a cost centre |
| Last reviewed | 2026-12-08 |

### BR-AST-015: An asset's write-off
| Field | Value |
|---|---|
| Statement | A write-off removes an `ACTIVO` asset that leaves without a sale, for a cause (`ROBO`, `EXTRAVIO`, `INSERVIBLE`, `OTRO`) with the day it occurred (for information, not after its request) and an evidence reference (required for a theft or a loss), once approved (BR-AST-016), dated the business date of its approval. Its entry `BAJ` (BR-NUM-001) debits the class's accumulated depreciation account for the accumulated depreciation (the opening amount plus the live depreciation; no line when 0), debits the account of the system role `ASSET_WRITE_OFF` for the book value (no line when 0) and credits the asset's account for its cost, every line with the asset's branch, cost centre and business line. The asset becomes `BAJA` with its disposal date and is never depreciated, changed or moved again, unless its write-off is voided: an approved write-off is voided with a reason by another person than its requester (BR-APR-007), its entry reversed on its date while that month is open, else today in the current month (BR-JRN-019), and the asset is `ACTIVO` again. |
| Source | The 19b list (approved by the user 2026-12-08: Decision 2, dated on approval; Decision 6, the causes and the reference); the user's revision of the same day of the list's point 5 (a void of an approved write-off by another person, so its month's run can be voided again; the id UC-AST-015 provisional until the orchestrator confirms it). The accounts are provisional, a-70 a (613010106 "Perdida en venta de Activos fijos" for the loss) |
| Status | Draft |
| Enforced by | UC-AST-011 (E10; TC-AST-011-12, TC-AST-011-13), UC-AST-013 (the write-off's steps, E8..E10; TC-AST-013-09, TC-AST-013-10, TC-AST-013-11), UC-AST-015 (TC-AST-015-01, TC-AST-015-02; since 13b's merge, A3 across a closed month, TC-AST-015-04), UC-AST-005 E4 (a `BAJA` asset is not changed); database: `fixed_asset_movement_write_off_ck`, `fixed_asset_movement_amounts_ck`, `fixed_asset_movement_void_ck`, `fixed_asset_movement_guard` as replaced (a write-off occurred on or before its request; voided once, never by its requester), the deferred write-off ↔ entry agreement on `fixed_asset_movement` and on `journal_entry` (`fixed_asset_write_off_agrees`), `fixed_asset_disposed_ck` and `fixed_asset_guard` as replaced (an asset becomes `BAJA` only by its approved write-off and back to `ACTIVO` only by its void) (V20261209002200; TC-AST-013-12). Slice 19b stage 2, backend built 2026-12-08; UC-AST-009 E8 (a run is not voided while its asset is `BAJA`, TC-AST-015-01) |
| Related / Conflicts | BR-AST-016 (its authorisation), BR-AST-018 (the last depreciation first), BR-AST-011 (a run is not voided while its asset is `BAJA`), BR-AST-012 (the book drops it from its disposal date), BR-AST-013 (its invoice is not voided while it is `BAJA`), BR-COA-007 (the role `ASSET_WRITE_OFF`), BR-JRN-014. A sale of an asset (slice 19c) is another kind of movement |
| Last reviewed | 2026-12-08 (slice 19b at 13b's merge: Statement and Enforced by, the void's reversal per BR-JRN-019); 2026-12-08 |

### BR-AST-016: The authorisation of an asset's movement
| Field | Value |
|---|---|
| Statement | A holder of `fixed_asset.move` requests an asset's movement (a transfer; from slice 19b stage 2 a write-off; from slice 19c a sale's authorisation) with a reason; another holder, never the requester, approves or rejects it in one step (BR-APR-002), a rejection with its reason. One round per movement, never withdrawn: a wrong request is rejected and requested again as a new movement. An asset has at most one movement waiting; while it waits the asset is not moved again, its invoice is not voided and an opening asset is not voided (BR-AST-008, BR-AST-013), but it is still depreciated and its other data still change. Each movement is numbered `MAF-YYYY-NNNNNN` (BR-NUM-002). |
| Source | Plan §5f (the user's answer: "one step, by another holder of the permission, … for moving or writing off an asset (19b)"), which revises BR-APR-001; the 19b list (approved by the user 2026-12-08: Decision 1, one code `fixed_asset.move`; Decision 4, the series `MAF`) |
| Status | Draft |
| Enforced by | UC-AST-011 (E5: `AST_MOVEMENT_PENDING`; TC-AST-011-06), UC-AST-012 (`mayDecide` and `barredReason`; TC-AST-012-01), UC-AST-013 and UC-AST-014 (E4: `AST_MOVEMENT_STATUS_INVALID`; E5: `APR_SEGREGATION_OF_DUTIES`; TC-AST-013-02, TC-AST-013-04, TC-AST-014-01), UC-AST-005 E14 (TC-AST-005-17), UC-PAY-004 E16 (TC-AST-004-10), UC-AST-002 and UC-AST-003 (the waiting movement; TC-AST-002-11, TC-AST-003-08); database: `fixed_asset_movement_pending_uq`, `fixed_asset_movement_guard` (inserted with its own open round submitted by its requester; decided once, as its round, by the round's decider, never the requester), the deferred `fixed_asset_movement_applied_tg` (an approved movement is applied to its asset), `approval_round_fixed_asset_movement_one_ck` (one round per movement) and the subject `FIXED_ASSET_MOVEMENT` with one step (V20261209001900, V20261209002000; TC-AST-011-10, TC-AST-013-06). Slice 19b stage 1, backend built 2026-12-08; since slice 19b stage 2 (2026-12-08), the write-off: UC-AST-011 (TC-AST-011-12), UC-AST-013 (TC-AST-013-09, TC-AST-013-11) |
| Related / Conflicts | BR-APR-001 (revised: ASSET takes one step), BR-APR-002, BR-AST-014. V231's plan "Baja / traslado de activo" has three steps (L14829); the user decided one (plan §5f) |
| Last reviewed | 2026-12-08 (slice 19b stage 2: the write-off); 2026-12-08 |

### BR-AST-018: The last depreciation before an asset leaves
| Field | Value |
|---|---|
| Statement | An asset leaves (a write-off; from slice 19c a sale) only when every open month that needs its depreciation, from its first month through the month it leaves, has a live one: the month it leaves is depreciated in full. A month closed without its depreciation does not hold it (its quota is lost, decision 7 of the 19 list), nor does a month whose quota is 0. |
| Source | The 19b list (approved by the user 2026-12-08, Decision 3: to the accountant with a-68, the mirror of a-68 c for the month of acquisition); provisional until the accountant answers a-68 |
| Status | Draft |
| Enforced by | UC-AST-013 E8 (`AST_DEPRECIATION_INCOMPLETE`, under the asset's lock and the depreciation's advisory lock, through `DepreciationQueue`, the one definition of a month waiting; TC-AST-013-11). The database keeps no month-waiting definition of its own; it proves the other half: an approved write-off is dated the business day of its approval with no live depreciation of the asset in a later month (`fixed_asset_write_off_agrees`, V20261209002200), and none follows it, since a `BAJA` asset is never depreciated (`depreciation_line_guard`). Slice 19b stage 2, backend built 2026-12-08 |
| Related / Conflicts | BR-AST-009, BR-AST-010 (what "waiting" means), BR-AST-011 (the month's run then stays while the asset is `BAJA`), BR-AST-015 |
| Last reviewed | 2026-12-08 |
