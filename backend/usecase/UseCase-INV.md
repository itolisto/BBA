# UseCase-INV

## Module Overview

The company's products and services, the stock of each product at each branch, the inventory book and the transfers of stock between branches. A product is a catalogue entry with its volume prices; the stock of a product at a branch is a stored balance valued at moving weighted-average cost (BR-INV-001), changed only by stock movements that a database trigger keeps honest (no negative stock, no stock of a service, no movement dated before the last one: BR-INV-002, BR-INV-003, BR-INV-009). A transfer is requested by one person and authorised by another through the approval engine of ADR-0017 (one authorisation step, BR-INV-005, BR-APR-002). Backend module `inventory`, package `com.bbacore.inventory.inv`; the rounds and steps of an approval are kept by the module `approval`. Web area `inventory` ("Inventarios"), routes `/inventario/...`.

Written 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended").

**Nothing in this increment posts to the ledger.** A transfer moves stock between two branches of one company and the prototype posts nothing for it either (inventory notes, "Postings"). The postings of inventory (purchases into `INVENTARIO`, sales out to `COST_OF_SALES`, adjustments) come with the documents that cause them (ADR-0016, "Postings") in increment 6 and later.

**Slice 12a, the item catalogue and the accounts of an item (designed 2026-12-01; stage 1, UC-INV-012..014 in the backend, and stage 2a, the class, accounts and business line of a product in UC-INV-001, 002, 004 and 005, built 2026-12-01; the kind change (stage 2b) and the controlled-account guards (stage 3) built 2026-12-02; the web (stage 4) not built; review `docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4a and 4g).** A company classifies its items in a catalogue of up to three levels (class, family, subfamily), UC-INV-012..014 (BR-INV-014). A node or a product names an inventory, a sales and a cost account and a default business line (BR-INV-015); the effective account is the product's, else its nearest node's, else the system role's, and, from slice 12b, the inventory account is fixed at the product's first stock movement (the stamp comes with the posting it must agree with). **12a changes no posting:** purchases and sales keep using the system roles until slice 12b. A product's kind changes while the product has no history, and its class at any time (BR-INV-010 revised). Naming an account or a business line needs `item_account.update` (ADMIN only). The revisions of UC-INV-001, 002, 004 and 005 are marked "Revision 12a"; their new test cases are listed apart and join each table when the slice is built (the contract check counts a table row of an implemented use case as built).

**Slice 12b, posting per item (designed 2026-12-02, review 4j; built 2026-12-03).** Purchases and sales post to the item's accounts (BR-PAY-012, BR-SAL-014, BR-SAL-015 and BR-INV-015 as revised): a supplier invoice's inventory line debits its product's inventory account, fixed on the product before the entry posts; a sale credits the customer's own sales account, else the item's, else the role's, and its cost entry debits the item's cost account and credits its product's fixed inventory account, one pair per line; the lines that name an item carry its business line (BR-DIM-002). `inventory.api.ItemAccounts` answers both modules from the shared resolver. This module's part: the fixed account (`inventoryAccountFixed` in UC-INV-002, E9 and TC-INV-005-09 in UC-INV-005, TC-INV-014-09's item with movements), the `stock_movement` trigger and `product_guard`, and the function `product_inventory_account` the purchasing and sales agreement checks call.

**Slice 12a-2, the item card (designed 2026-12-03, review 4k; stage 1, the origin, the main supplier, the coverage days and the generated code, built 2026-12-03: migration `inv_product_card`, `ProductCardApiTest`; stage 2, the flags with their enforcement in purchasing and sales and the pickers' filters, built 2026-12-03: migration `inv_product_flags`, `ProductFlagsApiTest`, `ProductFlagsPurchaseApiTest`, `ProductFlagsSaleApiTest`, `DteProductFlagsApiTest`; stage 3, the purchase history (UC-INV-015, served by `purchasing`), and stage 4, the web of the card (the dialog's switches, supplier and coverage days, the page's card and its purchases), built 2026-12-03; the list screen offers no use filter (the pickers use it)).** A product gains three use flags, "Disponible para compras" (`purchasable`), "Disponible para ventas" (`sellable`) and "Consumo interno" (`consumable`), enforced where a document line is created or changed (BR-INV-017: a purchase order, a supplier invoice, a sale, the counter included); its origin (`LOCAL` or `IMPORTADO`), its main supplier and its coverage days (data on the card, read by no process yet, as in V136); and a code generated from its class and family when none is typed (`AB-BEB-00001`, BR-INV-018). UC-INV-015, a product's purchase history, is new; UC-INV-001, 002, 004 and 005 are revised ("Revision 12a-2"), and the enforcement revises UC-PUR-003, UC-PUR-004, UC-PAY-003 and UC-SAL-003. The photo has its own slice after this one (it builds the file storage of `API_CONVENTIONS.md`, section 10). The main supplier makes `inventory` depend on `partners` (`backend/CLAUDE.md`, "Modules").

**Slice 12a-3, the item's photo (designed 2026-12-04, use-case list approved by the user the same day: "Approved, start stage 1").** A product may have a photo, kept as picked, and a thumbnail made from it in the browser (BR-INV-019; the user: "thumbnails for previews and full size images when opening"): UC-INV-016 asks for the links to send both to the file store, UC-INV-017 attaches them after reading them back, UC-INV-018 removes them; UC-INV-001 and UC-INV-002 carry the links (revision 12a-3). The file store is new and shared (ADR-0019: S3, presigned `PUT` and `GET`, the register `stored_file` in `platform`, the nightly clean-up; locally MinIO through `pgsty/silo`, ADR-0011 as amended). The approved list named two use cases, the photo's set and its removal; the set is two calls, and each use case has one endpoint (`scripts/contract-check.py`), so it is written as UC-INV-016 and UC-INV-017.

**Slice 12d, price setting (list approved by the user 2026-12-07 with its recommendations; stage 1, the inventory side, backend built 2026-12-07).** A product may have a sale price of its own at each branch, which replaces its tiers there (BR-INV-024, D5); its base and tier prices and its branch prices are set only by a holder of the new `sale_price.update` (`ADMIN`, `FIN_GER`; c-64 a), always with a reason, and every change writes a row of the price history the database proves (BR-INV-025). A price whose associate price falls below the branch's average cost asks for confirmation and is marked in the history (BR-INV-026, c-67 a). The price list of a branch shows the list price, its source, the associate price and, for `stock_cost.read`, the average cost and the public and associate margins (UC-INV-023, V136 `PRICE67`). The associate rate is a company setting (UC-INV-027, UC-INV-028; BR-SAL-024). New: UC-INV-023..028; revised: UC-INV-002 (the branch prices), UC-INV-004 (the first prices need `sale_price.update`, and write the first history row), UC-INV-005 (`priceTiers` leaves the body). `inventory.api.Products.tierPrices` becomes `salePrices(branchId, quantities)`: the list price at the sale's branch, with its source and the associate rate. The sales side (the supervisor's co-signature for a price off the list and the associate discount at the till) is stage 3; the screens stage 4. The margins need the IVA rate, so `inventory` depends on `tax` (`backend/CLAUDE.md`, "Modules").

**Slice 12f, the opening load of stock (list approved by the user 2026-12-07 with its recommendations; designed 2026-12-08).** A company loads the stock it already holds at one branch with an opening load (carga inicial) of 1 to 499 lines, typed or read by the browser from a CSV, dated a cut date in an open month (UC-INV-021, BR-INV-021; c-70 b, c-23 a). Saving posts it: the load takes its `INI` number, each product's inventory account is fixed (BR-INV-015), one AP entry posts through `ledger.api.Postings` (origin `INVENTORY`, document `STOCK_OPENING`; ADR-0016 amendment 4, accepted 2026-12-08) against the counter account the load names (a-29 c; an equity account, provisional on a-59 b), and each line enters as an `APERTURA` with its load as document. Another person voids a load whole while nothing followed it at the branch (UC-INV-022, BR-INV-022; provisional on a-59 b). New: UC-INV-019..022, the codes `stock_opening.create` and `stock_opening.void` (`ADMIN`, `LOG_GER`; `LOG_GER` also gains `account.read` for the counter account's picker, decision 3). Revised: UC-INV-003 (the kardex names the load), UC-INV-005 (a load's line is history, already true through its movement). **V231 difference, pending the user (round 6, N-2):** V231 (`docs/prototype3/ASTRA_V231.html`, ~L21548) also refuses a load of an item whose catalogue load status is "REVISAR ANTES DE CARGAR" or "NO ACTIVAR", part of a catalogue import not decided; not built.

**Slice 12g, the item import (V231 round 6, N-2, accepted by the user 2026-12-08; the T-INV list approved the same day; designed 2026-12-08).** The client's item master (2,641 rows in V231, of which 2,574 are ready or to review, all goods) comes into the catalogue from a file the browser reads, in chunks of at most 499 rows: UC-INV-035 checks a chunk, UC-INV-036 imports it whole or not at all (BR-INV-033). Each new row becomes a good on its subfamily, for purchase and not for sale, with no price, stock or cost; a missing family or subfamily is created with the code the file gives (codes proposed by Claude, confirmed by the client); an existing code is skipped, never overwritten; a class is never created. The file's blocked rows, its source price and its synthetic reference cost are never sent. A row marked "REVISAR" keeps its reason as the product's review note (`product.review_note`), shown on its page and cleared by a change (UC-INV-002, UC-INV-005 as revised). New code `product.import` (`ADMIN`, `LOG_GER`). The demo seed of the real catalogue (`db/seeds/140_demo_astra_items.sql`, root `CLAUDE.md` as revised 2026-12-08) is the same rows with Claude's proposed codes. **V231 has no file importer**: its master is embedded and merged at run time; the file format is ours (prototype parity, "Importación de artículos"). N-20, the 15 gift certificates and vouchers, is held for the user's review and never imported.

Not written yet, with where each belongs:

- Opening stock: since slice 12f, UC-INV-019..022 (below). Manual adjustments (in and out), physical counts and the valuation postings of ADR-0016: later, use cases of this module (not asked; V136 has none). Until then the only movement kinds are `APERTURA` (written by the demo seeds only, no endpoint) and the two kinds of a transfer; the V52 prototype has no screen for the first three either. **V136 (2026-12-01) has an opening load ("Carga inicial", `INV60`, L13417: only where the warehouse has no movements, against an equity account) and the manual MT-IN-01 p.7 specifies it with an AP entry; adopted by the user on 2026-12-01 (D8: slice 12f) (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, C).**
- Stock going out with credit notes, and customer returns (BR-INV-007): UC-SAL (notes, 7c). A sale at the counter is a sale invoice (UC-SAL-003, 7d, built 2026-11-26), so it moves stock as `VENTA`; UC-POS adds no movement kind. They will call `inventory.api`. A sale invoice's stock exit (`VENTA`) and its return at a void or rejection (`ANULACION_VENTA`) are designed with increment 7b-1 (UC-SAL-003, UC-SAL-004; BR-INV-013) through `StockEntries.saleOut` and `saleReturn`, marked "7b-1" below. Stock coming in from supplier invoices, and going back out when one is voided, is built with increment 6c-1 (UC-PAY-003, UC-PAY-004; BR-INV-011, BR-INV-012) through `inventory.api.StockEntries` ("Entities").
- Reading the prices to price a sale: designed with UC-SAL (7b-1): `inventory.api.Products.tierPrices` answered the tier price of a quantity (BR-INV-006, UC-SAL-003 step 5); since slice 12d `salePrices` answers the list price at the sale's branch, the branch's price else the tier (BR-INV-024). This module stores the tiers (UC-INV-004, UC-INV-025) and the branch prices (UC-INV-024). Price lists other than the public one and the associate's, scheduled prices and a below-cost warning at a sale: not ported (slice 12d list, "V136 parity notes").
- Stock alerts across the company: since slice 11a-2 (built 2026-11-30, backend and web) the count of products low at one branch or more is a line of the home page's "Por atender" (`UseCase-REP.md`, BR-REP-009), for who may buy or move stock; the low flag itself is here (BR-INV-004). A notice of low stock (an email or a message): later, with no slice.
- Cancelling or editing a pending transfer: not in the prototype and not asked for; a wrong request is rejected (UC-INV-011) and asked again.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `product` | tenant, RLS (owner `inventory`) | `code` (1 to 30 characters, `^[A-Z0-9][A-Z0-9._-]*$`, unique per tenant, immutable), `name` (1 to 200), `barcode` (null or 1 to 50, unique per tenant when set), `category` (null or 1 to 60, free text), `kind` (`PRODUCTO` or `SERVICIO`; since slice 12a stage 2b it changes only while the product has no history, BR-INV-010 as revised), `unit` (1 to 20, default `unidad`), `minimum` (thousandths, 0 or more; 0 means no minimum; always 0 for a `SERVICIO`), `active`; since slice 12a-2 (designed): `purchasable`, `sellable`, `consumable` (booleans, BR-INV-017; `purchasable` and `consumable` false for a `SERVICIO`: `product_service_flags_ck`, and `product_service_flags_tg` sets them on a service's insert), `origin` (null, `LOCAL` or `IMPORTADO`; null only on products created before 12a-2), `main_supplier_id` (null or a supplier of the company, a composite foreign key to `partners`' `supplier`), `coverage_days` (null or 0 to 999); standard columns Since slice 12a-3 (built 2026-12-04, `V20261204110000__inv_product_photo`): `photo_file_id` and `photo_thumbnail_id` (composite foreign keys to `stored_file`, both `null` or both set, each indexed for the purge's foreign-key check), and the deferred check `product_photo_check_tg` (the files named are the product's own attached upload, parts `photo` and `thumbnail`, whoever writes it); the application releases the former files in the transaction that stops naming them. Since slice 12g (`V20261209000200__inv_product_review_note`): `review_note` (null or 1 to 500 characters of one line, `product_review_note_ck`), written by the item import (UC-INV-036) and written or cleared by a change (UC-INV-005) |
| `product_price_tier` | tenant, RLS (owner `inventory`) | `product_id`, `from_quantity` (thousandths, 0 or more), `unit_price` (cents, 0 or more); primary key `(tenant_id, product_id, from_quantity)`; replaced as a whole by a change (since slice 12d only by UC-INV-025); every product has the tier from 0 (its base price); at most 10 per product |
| `product_branch_price` | tenant, RLS (owner `inventory`); since slice 12d (`V20261207120000__inv_sale_price`) | A product's own price at a branch (BR-INV-024): `product_id`, `branch_id` (composite foreign keys to `product` and `branch`, so a branch with a price is never deleted), `unit_price` (cents, IVA included, 1 to 99 999 999 999); standard columns with `version` (inserted at 1, raised by one on each change; the keys and the creation never change); primary key `(tenant_id, product_id, branch_id)`, index `(tenant_id, branch_id, product_id)` for the price list of a branch. Removing a price deletes the row; its history row is the record. No truncate |
| `product_price_change` | tenant, RLS (owner `inventory`); since slice 12d | The price history (BR-INV-025), append-only (no update, delete or truncate: `product_price_change_guard`, and the application has the `INSERT` grant only): `product_id`, `branch_id` (null for the base and tier prices), `before_prices` and `after_prices` (jsonb arrays `[{fromQuantity, unitPrice}]`; a branch's price is one element from 0; empty before a first price and after a removal), `reason` (5 to 200; null only on a creation's row: no branch and nothing before), `below_cost`, `avg_cost` (cents per unit, null without stock, on a base change or for a service), `changed_by`, `changed_at`. Indexes `(tenant_id, product_id, changed_at DESC, id DESC)`, `(tenant_id, changed_at DESC, id DESC)` and `(tenant_id, branch_id, changed_at DESC, id DESC)` where a branch is set: UC-INV-026's three filters, newest first. The deferred constraint trigger `product_price_change_required` on `product_price_tier` and `product_branch_price` refuses at commit a change with no history row for its product and branch written by the same transaction with the prices as they then stand (the owner role's tiers aside: seeds, fixtures, backfills); `product_price_change_creation` accepts a row with no reason only for a product the same transaction inserted; since T-PRICE stage 2 (`V20261209001300__inv_price_batch`) `batch_id` (null, or the `price_batch` the row belongs to, composite foreign key; `product_price_change_batch_tg` refuses a row into a batch of an earlier transaction), indexed `(tenant_id, batch_id, changed_at DESC, id DESC)` where set |
| `price_batch` | tenant, RLS (owner `inventory`); since T-PRICE stage 2 (`V20261209001300__inv_price_batch`) | A batch of prices published at once (UC-INV-042, BR-INV-040): `number` (`MP-YYYY-NNNNNN`, BR-NUM-002, unique per tenant), `branch_id` (null for the base list; composite foreign key to `branch`), `reason` (5 to 200), `line_count` (1 or more), `below_cost_count` (0 to `line_count`), `created_by`, `created_at`. Append-only (no update, delete or truncate: `price_batch_refuse`; the application has `SELECT` and the `INSERT` of its columns only). The deferred `price_batch_lines_tg` proves at the commit that its history rows are exactly `line_count`, one per product, of its transaction, branch and reason, and that `below_cost_count` of them carry the mark (BR-INV-040) |
| `price_setting` | tenant, RLS (owner `inventory`); since slice 12d, revised by T-PRICE stage 5 (`V20261209002900__inv_price_setting_segments`) | The pricing settings, one row per company created by its first change (the `cash_setting` pattern): the discount rate of each customer segment in basis points, `socio_bp` (0 to 5 000; it was `associate_discount_bp`), `empleado_bp` and `institucional_bp` (0 to 5 000); standard columns with `version`; unique `tenant_id`. No row means 500 / 0 / 0 at version 0 (BR-SAL-024). PUBLICO and ANTERIOR have no rate. A change of a rate without its `price_setting_change` row in the same transaction is refused at commit (`price_setting_history_tg`; not for the owner). No delete grant, no truncate |
| `price_setting_change` | tenant, RLS (owner `inventory`); since T-PRICE stage 5 | The history of the segments' rates (BR-SAL-024), append-only for every role (no update, delete or truncate): `segment` (`SOCIO`, `EMPLEADO`, `INSTITUCIONAL`), `before_bp`, `after_bp` (0 to 5 000, different), `reason` (5 to 200), `changed_by`, `changed_at`. Index `(tenant_id, changed_at DESC, id DESC)` for UC-INV-027's latest changes. Rates changed before the migration have no row: the audit log has their events |
| `stored_file` | tenant, RLS (owner `platform`, ADR-0019); since slice 12a-3 (built 2026-12-04, `V20261204100000__platform_stored_file`) | One object of the file store: `upload_id` (the parts of one upload share it), `part` (`photo`, `thumbnail`), `purpose` (`product-photo`), `owner_id` (the product), `object_key` (`t/<tenant>/<purpose>/<owner>/<id>`, unique), `content_type` and `size` (declared at the ask), `status` (`PENDING`, `ATTACHED`, `RELEASED`), `expires_at` (a `PENDING` row's, from the clock), `created_by`, `created_at`, `released_at`. Read by `FileStorage` only; `inventory` names the attached rows from `product`. The housekeeping deletes a `RELEASED` or `PENDING` row an hour past its upload's expiry, after its object |
| `item_class` | tenant, RLS (owner `inventory`); since slice 12a (designed) | The catalogue's nodes: `code` (1 to 6 capital letters or digits, unique among the nodes of its parent, never changed), `name` (1 to 100), `level` (1 class, 2 family, 3 subfamily), `parent_id` (null for a class; a composite foreign key to this table, to a node of the level above), `path` (the codes from the class down joined with `/`, for example `AB/BEB`; set by the database, never changed, unique per tenant, which also makes a code unique among siblings), `active`, and the optional `inventory_account_id`, `sales_account_id`, `cost_account_id` (foreign keys to `account`) and `business_line_id` (the business-line dimension). `code`, `parent_id`, `level` and `path` never change; no delete grant, no truncate. Indexes: `(tenant_id, path)` unique serves the default sort and the code test; `(tenant_id, parent_id)` the children |
| `item_code_counter` | tenant, RLS (owner `inventory`); since slice 12a-2 (designed) | The last number generated per family for the product codes of BR-INV-018: `family_id` (a family node, composite foreign key to `item_class`), `last_number` (1 or more); primary key `(tenant_id, family_id)`; written only by `INSERT ... ON CONFLICT DO UPDATE SET last_number = last_number + 1` in the creating transaction (a rolled-back creation gives its number back); no delete |
| `stock_balance` | tenant, RLS (owner `inventory`); **stored counter C-003** | `product_id`, `branch_id`, `quantity` (thousandths, 0 or more), `value` (cents, 0 or more; `quantity` 0 means `value` 0), `last_sequence`, `last_date`; primary key `(tenant_id, product_id, branch_id)`. The application role may only read it; the movement trigger (`SECURITY DEFINER`, like `account_period_balance`) writes it. A row exists once the product has moved at the branch and stays when the quantity returns to 0 |
| `stock_movement` | tenant, RLS (owner `inventory`) | The kardex, append-only (no update, delete or truncate): `product_id`, `branch_id`, `sequence` (1, 2, … per product and branch, set by the trigger), `movement_date`, `kind` (`APERTURA`, `TRASPASO_SALIDA`, `TRASPASO_ENTRADA`; with increment 6c-1 `COMPRA`, an inflow, and `ANULACION_COMPRA`, an outflow; designed with increment 7b-1 `VENTA`, an outflow, and `ANULACION_VENTA`, an inflow valued by the trigger at its `VENTA`'s value, migration `inv_sale_kinds`), `quantity_in`, `quantity_out` (exactly one above 0), `value_in` (given), `value_out` (computed by the trigger; for `ANULACION_COMPRA` the trigger takes it from the `COMPRA` it mirrors, and the application has no grant to send it, BR-INV-012), `balance_quantity`, `balance_value` (set by the trigger), `document_type` (`STOCK_TRANSFER`, with increment 6c-1 `SUPPLIER_INVOICE` for the two purchase kinds, with 7b-1 `SALE` for the two sale kinds, since slice 12f `STOCK_OPENING` for `APERTURA` and `ANULACION_APERTURA` (an outflow the trigger values at its `APERTURA`); null only for an `APERTURA` the owner role writes, the demo seeds'), `document_id`, `document_number`, `created_at`, `created_by` |
| `stock_transfer` | tenant, RLS (owner `inventory`) | `number` (`TRA-YYYY-NNNNNN`, BR-NUM-002), `requested_on` (the business date, Guatemala, of the request), `origin_branch_id`, `destination_branch_id` (different), `product_id`, `quantity` (thousandths, above 0), `status` (`PENDIENTE`, `COMPLETADO`, `RECHAZADO`), `current_round_id` (a composite foreign key to `approval_round`), `value` (cents, set when `COMPLETADO`), `completed_on`; standard columns |
| `stock_opening` | tenant, RLS (owner `inventory`); since slice 12f (`V20261208170100__inv_stock_opening`) | An opening load (BR-INV-021): `number` (`INI-YYYY-NNNNNN`, BR-NUM-002, the year of `cut_date`; unique), `branch_id`, `cost_center_id` (null or a cost centre), `cut_date` (the date of its movements and of its entry), `counter_account_id` (the account its entry credits), `total` (cents, above 0), `line_count` (1 to 499), `source` (`MANUAL` or `CSV`, for the audit), `status` (`CONTABILIZADA`, `ANULADA`), `entry_id` (its AP entry), `void_reason` (1 to 500), `voided_at`, `voided_by` (all three set only `ANULADA`); standard columns. Guard `stock_opening_guard`: an insert is `CONTABILIZADA` at version 1 with its entry and no void; the only change is to `ANULADA` with the void columns, by another person than `created_by` (BR-APR-007), `version` + 1; every other column frozen; no delete or truncate. Deferred `stock_opening_check` (on the load, its lines, its movements, and on `journal_entry` `WHEN (NEW.document_type = 'STOCK_OPENING')`): the lines are exactly `line_count` and sum to `total`; the entry is the load's own, AP, origin `INVENTORY`, dated `cut_date`, its line n debiting line n's product's fixed inventory account for its value and its last line crediting `counter_account_id` for the total, `POSTED` with a live load and `VOIDED` with a voided one; each line has exactly one `APERTURA` of its load (product, branch, cut date, quantity, value) and, only for a voided load, one `ANULACION_APERTURA`. Index `(tenant_id, cut_date DESC, number DESC)` for the list's default sort; `(tenant_id, branch_id)` the foreign key and the branch filter |
| `stock_opening_line` | tenant, RLS (owner `inventory`); since slice 12f | A load's line, written once with its load and never updated or deleted: `opening_id`, `line_no` (1..), `product_id` (unique within the load), `quantity` (thousandths, above 0), `value` (cents, above 0, the line's total without IVA). No standard columns: the load carries them (`db/CLAUDE.md`). Indexes: the primary key `(tenant_id, opening_id, line_no)`, `(tenant_id, opening_id, product_id)` unique, `(tenant_id, product_id)` the foreign key |
| `approval_round`, `approval_step` | tenant, RLS (owner `approval`) | As in `UseCase-SUP.md`, with `subject_type` `STOCK_TRANSFER`; a transfer's round has one number and two steps at most: `SUBMIT` and then `APPROVE` or `REJECT` (ADR-0017, amended 2026-11-21) |

**Triggers and checks (the database keeps the invariants, and the tests break each one as the owner role).**

- On `stock_movement` (before insert): the product must be a `PRODUCTO` (BR-INV-003); `movement_date` is not before the balance's `last_date` (BR-INV-009); an outflow is not above the balance's `quantity` (BR-INV-002); the outflow's `value_out` is the whole `value` when it empties the stock and `round(value × quantity_out / quantity)` otherwise, half away from zero (BR-INV-001), except an `ANULACION_COMPRA` (increment 6c-1, `V20261123140100__inv_purchase_kinds`), which takes the value of the `COMPRA` of its invoice it mirrors (the latest not yet undone at the product and branch, so two lines of one product leave newest first) and is refused unless no movement of another document follows the invoice's first `COMPRA` there, the movements of a supplier invoice whose `COMPRA` movements there are all undone aside (`V20261123150000__inv_purchase_void_undone`, BR-INV-012 as revised on 2026-11-23), and the stock after it equals the stock before that `COMPRA` (BR-INV-012); the trigger sets `sequence`, `balance_quantity`, `balance_value` and updates `stock_balance` in the same statement. Unique `(tenant_id, product_id, branch_id, sequence)`.
- On `stock_transfer`: only `status`, `value`, `completed_on` and the standard columns change; `PENDIENTE` to `COMPLETADO` needs the current round `APPROVED`, to `RECHAZADO` needs it `REJECTED`; a closed transfer stays closed; an insert is `PENDIENTE` with an `OPEN` round of its own (the same guard pattern as `supplier`, ADR-0017).
- `product`: `code` cannot be changed, and since slice 12a stage 2b `kind` only while the product has no history (BR-INV-010); `minimum` is 0 for a `SERVICIO`. No delete grant on `product` for the application role. **Since slice 12a:** built in stage 2a (`V20261201160000__inv_product_accounts`): `class_id` and the four account and business-line columns, `product_class_guard` (a newly chosen class is an active node) and `product_service_accounts_ck`; built in stage 3 (2026-12-02, `V20261202120000__inv_item_controlled_accounts`): `item_account_guard` on `item_class` and `product` (a newly named account is not another kind's role's, a bank account's ledger account or beside the receivables or suppliers account, BR-INV-015) and, on other modules' tables, `system_account_item_guard` and `bank_account_item_guard` (db/CLAUDE.md, the twentieth and twenty-first); built in stage 2b (2026-12-02): `kind` changes only while the product has no history, each module guarding its own: `product_guard` (`V20261202100200__inv_product_kind`) refuses it when a stock movement or a transfer names the product, and `purchasing` and `sales` add their own triggers on `product` for their lines (`V20261202100000__pur_product_kind_history`: purchase order and supplier invoice lines; `V20261202100100__sal_product_kind_history`: sale lines; db/CLAUDE.md, the eighteenth and nineteenth triggers on a lower module's table); the application asks the same through `inventory.api.ProductHistory` under the product's lock; `class_id` (to `item_class`, nullable) changes at any time; `inventory_account_id`, `sales_account_id`, `cost_account_id` and `business_line_id` are the product's own accounts and business line (BR-INV-015); from slice 12b the account the stock is posted to is written into `inventory_account_id` (fixed) at the product's first movement, by a purchase through `inventory.api.ItemAccounts.fixInventory` under the product's lock before it posts, and by the `stock_movement` trigger on any other path, and no update changes it afterwards (`product_guard`; UC-INV-005 E9); the migration of slice 12b fixes every product that already has a movement on the `INVENTORY` role's account; the fix bumps `version`, leaves `updated_at` and `updated_by`, and writes no audit event of its own (the document that moved the stock is audited, and its entry names the account; BR-INV-015, gap noted); a SERVICIO has no inventory and no cost account. Indexes: `(tenant_id, class_id)` serves the class filter and the product counts of a node (the subtree of a node is its descendants, at most three levels, read from `item_class (tenant_id, parent_id)`).
- **Lock order.** A writer of stock locks the product rows it moves `FOR NO KEY UPDATE`, in id order, before inserting movements; the trigger then locks the balance row. A transfer: its row first (with the `If-Match` version), then the product, then the two movements. The order is the same for every transfer, so two opposite transfers of one product wait for each other and never deadlock. Since slice 12a-2 a change of a product that names a main supplier holds the supplier `FOR SHARE` before the product, the order of every writer of a supplier's payables (the supplier, then its products); a creation locks the class and the supplier `FOR SHARE`, then the family's code counter, then inserts (db-reviewer, 2026-12-03).

Indexes (all start with `tenant_id`, ADR-0004): `product (tenant_id, code)` unique serves the default sort and the code search; `(tenant_id, barcode)` unique where `barcode` is not null; `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)` serves the kardex newest first and the book's last movement at a cut date (dates never go backwards within a product and branch, BR-INV-009, so date then sequence is the sequence order), and `(tenant_id, product_id, branch_id, sequence)` unique numbers them; `stock_transfer (tenant_id, number)` unique serves the default sort, `(tenant_id, status, number)` the status filter; foreign keys have their indexes. A company has hundreds to a few thousand products and a handful of branches; the lists read them through the tenant's index. EXPLAIN evidence: the migration `inv_stock`.

Read by other modules through `inventory.api`: `Products` (a product by id, shared-locked on request; first caller `purchasing`; since slice 12a stage 2b `shareServices`, a sale's services `FOR SHARE` with their kind checked under the lock); since slice 12a stage 2b, **`ProductHistory`**, implemented by `purchasing` and `sales` (the sources of a product's history their lines hold, asked by UC-INV-005 E7); `StockEntries.purchaseIn` and `saleOut` answer `INV_PRODUCT_KIND_CHANGED` for a product that is no longer a `PRODUCTO` under their lock; since increment 6c-1, **`StockEntries`**, the only way another module moves stock: `purchaseIn(document, branch, date, lines)` inserts a `COMPRA` movement per line (product, quantity, value) and `purchaseVoid(document, date)` takes them out with `ANULACION_COMPRA` movements of the same quantity and value (the trigger takes the value of the `COMPRA` each mirrors), in the reverse order of their entries, answering the products moved since when it refuses; both lock the products `FOR NO KEY UPDATE` in id order first (the lock order above) and answer codes, never a trigger's error: `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009) for an entry dated before the last movement, and the void's refusal when a movement of another document follows, other than one of a supplier invoice whose stock there is all undone (BR-INV-012, the trigger's definition; answered by the caller as `PAY_STOCK_MOVED`). The migration `V20261123140100__inv_purchase_kinds` adds the kinds, the document type and their direction and value checks; `stock_movement_document_uq` stays scoped to transfers; the purchasing-owned deferred check on `stock_movement` for `SUPPLIER_INVOICE` (`db/CLAUDE.md`) keeps each movement with its invoice line. The point of sale will add its own entries to `StockEntries`. Designed with increment 7b-1 (`UseCase-SAL.md`, "Entities"): `saleOut(document, branch, date, lines)` (a `VENTA` per product line, answering each line's value; `INV_INSUFFICIENT_STOCK` or `INV_MOVEMENT_BEFORE_LAST` under the product's lock) and `saleReturn(document, date)` (an `ANULACION_VENTA` per `VENTA`, of its quantity and value), with the sales-owned deferred check on `stock_movement` for `SALE`; and `Products.tierPrices(quantities)` (BR-INV-006), replaced by slice 12d with `Products.salePrices(branchId, quantities)`: per line the list price (cents) and its source, `BRANCH` or `TIER` (BR-INV-024), and the company's associate rate (BR-SAL-024).

## Actors

| Actor | Description |
|---|---|
| Logistics manager | Creates and changes products, authorises or rejects transfers, sees costs (`product.create`, `product.update`, `stock_transfer.approve`, `stock_cost.read`), and since slice 12f records and voids opening loads (`stock_opening.create`, `stock_opening.void`, with `account.read` for the counter account), and since slice 12g imports the item master (`product.import`); profile `LOG_GER` |
| Purchasing assistant | Requests transfers (`stock_transfer.create`); profile `COMPRAS_AUX`; since slice 17-adj (designed) also requests stock adjustments (`stock_adjustment.create`), as do `CAJERO`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `FIN_GER` and `ADMIN` |
| Adjustment approver | Since slice 17-adj (designed): approves or rejects stock adjustments it did not request (`stock_adjustment.approve`): `LOG_GER`, `FIN_GER`, `ADMIN` and `COMPRAS_REV` (the user's decision 1 of the T-INV list, 2026-12-08: `COMPRAS_REV` without `stock_cost.read`, seeing an adjustment's values on that document only) |
| Price manager | Sets the branch prices, the base and tier prices and the associate rate (`sale_price.update`, since slice 12d; c-64 a): `ADMIN` and `FIN_GER` |
| Reader | Sees products, stock and transfers (`product.read`, `stock.read`, `stock_transfer.read`): `COMPRAS_AUX`, `COMPRAS_REV` (products and stock only), `LOG_GER`, and, with costs, `CONTADOR`, `FIN_GER`, `AUDITOR`; the book needs `report.read` like the other books |

The administrator holds every permission and is bound by segregation of duties like anyone: an administrator who requested a transfer cannot authorise it (BR-APR-002).

## Prototype parity

From the prototype inventory of 2026-11-21 (`prototype-scout`): `VISTAS.productos` L1787-1809 with the detail `verProducto` L1811-1852, `VISTAS.inventario` L1854 (wrapper L4457), `ledgerInventoryBook` L2897-2898, `VISTAS.traspasos` L2699-2701 with `transferAdd` L2700 and `transferApprove` L2701, the single writer `moverInventario` L846-868. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

### Productos ("Artículos / Productos")

| Prototype (element and line) | Here | Status |
|---|---|---|
| Table columns Código, Producto (with a "Servicio" badge), Categoría, Existencia (the current branch's, "—" for a service, a "Bajo" badge), Costo (with the old cost permission), Precio base (the first tier), "Ver" (L1787-1809) | UC-INV-001 | same columns and badges; deliberate: Existencia is the total of the branches with the number of branches that are low ("Bajo en N sucursales", BR-INV-004), since the prototype's shell has a current branch the new system does not; Costo is the average cost, shown only with `stock_cost.read`; the row opens the product's page (a link, not a "Ver" button); a Mínimo and an Estado column added |
| Title "Productos", subtitle "Catálogo con precios por volumen" (L1788) | UC-INV-001 | deliberate: the menu's name "Artículos / Productos" as the title |
| Costo column only | UC-INV-001 | deliberate: "Costo promedio" and "Valor" with `stock_cost.read`; "Mínimo" and "Estado" added; the low tag reads "Bajo en N sucursales" |
| No filters, no search, no KPIs, no create button (L1787-1809) | UC-INV-001, UC-INV-004 | deliberate: search over code, name, barcode and category (accents ignored), filters kind, state and low, sort by code or name; "Nuevo producto" added because the prototype has no way to create a product at all (codes were seeded, AB-001..012 at L10766) |
| No sort, no empty state | UC-INV-001 | deliberate: code order by default, sortable by name; the design system's empty states |
| Product record: id, `codigo`, `nombre`, `barras`, `categoria` (free text), `tipo` PRODUCTO or SERVICIO, `minimo` (thousandths), `precios` [{desde, precio}] (`S.productos`, L5) | UC-INV-004, UC-INV-005 | same fields; deliberate: a `unit` (default "unidad") and an `active` flag added (the prototype has neither; a product is never deleted, BR-INV-010); the code is unique, upper case and immutable (BR-INV-010); the kind changes only while the product has no history (BR-INV-010 as revised 2026-12-01; V136 L13412) |
| No product create or edit screen at all (V52; V136 has the item master `INV60` with class, family, accounts per item and a photo, L13367: adopted by the user on 2026-12-01, review 4a and 4g; slices 12a and 12a-2) | UC-INV-004, UC-INV-005 | deliberate: the dialog "Nuevo producto" and "Editar"; the prototype's catalogue was seed data |
| `precioAplicable` L902-909: the tier whose "desde" the quantity reaches; a branch price table replaces it (`preciosSucursal`, never written in V52; V136 writes it with a history, `PRICE67` L15360) | UC-INV-004, UC-INV-025, BR-INV-006, BR-INV-024 | deliberate: every product has the tier from 0, distinct "desde" quantities, at most 10; the price is applied by UC-SAL (increment 7); since slice 12d the branch price table is ported ("Fijación de precios" below) |
| The product has no cost field; the average cost lives in the stock store | UC-INV-001, UC-INV-002 | same: the product has no cost; the cost shown is the stock's average (UC-INV-006) |

### Detalle del producto

| Prototype (element and line) | Here | Status |
|---|---|---|
| Modal with Producto, Código de barras (L1811-1852) | UC-INV-002 | deliberate: a page, not a modal, with code, name, barcode, category, kind, unit, minimum and state |
| Precios por volumen: "Desde X o más", "Precio unitario" | UC-INV-002 | same; the first row reads "Desde 0" |
| Existencia por sucursal: Sucursal, Cantidad, Costo prom., Valor | UC-INV-002 | same columns; deliberate: Costo prom. and Valor only with `stock_cost.read`; a "Bajo" badge per branch (BR-INV-004); only the branches where the product has moved |
| Kardex: the last 14 movements of the current branch: Fecha, Tipo, Documento, Ent., Sal., Saldo | UC-INV-003 | same columns; deliberate: the branch is chosen on the page, newest first with "Cargar más" (cursor) instead of the last 14; with `stock_cost.read` also Costo unitario, Valor entrada, Valor salida and Saldo valorizado; the kinds are the three of this increment (the others arrive with their documents) |
| Kardex shown to everyone; columns "Ent.", "Sal."; the type as its raw code | UC-INV-003 | deliberate: the kardex needs `stock.read`; columns "Entrada", "Salida"; the type by its Spanish label ("Traslado (salida)") |
| Kardex unit cost `costoUnitario`, floored (L839-842, L875) | UC-INV-003 | deliberate: the unit cost shown is the movement's value over its quantity rounded half away from zero; the stored values are the cents of the movement and the balance, so the figure is a display only |
| Buttons Cerrar only | UC-INV-002, UC-INV-005 | deliberate: "Editar", "Desactivar" and "Activar" with `product.update`, back to the list |

### Existencias ("Inventario")

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Inventario", subtitle "Existencias por sucursal, valorizadas al costo promedio", button "Imprimir" (L1854, L1861) | UC-INV-006 | deliberate: the title is the menu's name "Existencias"; subtitle and "Imprimir" same, the print is the web's print layout (every page loaded first) |
| Columns Código, Producto, one per branch, Total, Valor; footer "Valor total del inventario"; PRODUCTO rows only | UC-INV-006 | same; deliberate: one column per active branch of the company (and an inactive one that still holds stock); Valor and the footer only with `stock_cost.read` |
| "Bajo mínimo" badge on the total across branches (also `inventarioGlobal` L1312, `alertasStock` L1296-1302) | UC-INV-006, BR-INV-004 | deliberate: the flag is per branch, shown on the cell, never on the total (user decision c-09 a, 2026-11-21); the prototype's total-of-branches flag is not ported |
| A branch is low when `cantidad <= minimo`, also a branch with no stock record (L1801-1802) | UC-INV-001, UC-INV-002, UC-INV-006, BR-INV-004 | deliberate: only a branch where the product has a stock record (it has moved there) is flagged, so a product never stocked somewhere is not "low" in every branch |
| The 1108 reconciliation banner, hidden by the wrapper (L4457) | none | deliberate: not ported; stock is not posted yet, so there is nothing to reconcile with the ledger until increment 6 |
| No search, no filters | UC-INV-006 | deliberate: search, one branch, only low |

### Libro de Inventarios

| Prototype (element and line) | Here | Status |
|---|---|---|
| Filters Fecha de corte (today), Sucursal (Todas or one), Buscar producto (L2897) | UC-INV-007 | same; deliberate: the cut date is required and not after today; the branch choices come with the book's answer (the branches that have held stock), so whoever reads the book can filter it |
| Columns Código, Producto, Sucursal, Cantidad, Costo Promedio, Valor; footer "Valor total" (L2898) | UC-INV-007 | same; the branch shows its code and name |
| The last movement on or before the cut date per product and branch; zero quantity and zero value skipped | UC-INV-007, BR-INV-008 | same; deliberate: "last" follows the movement sequence (BR-INV-009) |
| Empty state "Sin existencias" / "No hay inventario a la fecha y filtros seleccionados." | UC-INV-007 | same text in Spanish (UI string) |
| No permission check | UC-INV-007 | deliberate: `report.read`, like the other books (BR-APR-005) |
| "Imprimir" (`window.print()`, L2897); no CSV | UC-INV-007 | "Imprimir" same, through the web's print layout; deliberate: a CSV `libro-de-inventarios-<date>.csv`; the formal folio and the habilitación (BR-REP-001) are not designed yet: deferred: the law on authorised folios (a later reporting slice) |

### Traspasos ("Traslados")

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Traspasos entre sucursales", subtitle "Flujo solicitud → autorización → ejecución", button "Nuevo traspaso" (L2699-2701) | UC-INV-008, UC-INV-009 | deliberate: the menu entry is "Traslados" (as the prototype's menu), the page title "Traslados entre sucursales", button "Nuevo traslado"; "traslado" is the UI word, `stockTransfer` the identifier |
| Columns Folio, Fecha, Trayecto, Producto, Cantidad, Flujo (three stages), Autorizar | UC-INV-008 | same columns; deliberate: Estado (Pendiente, Completado, Rechazado) and the people who requested and decided replace the three-stage strip; Valor with `stock_cost.read`; the actions are on the row |
| Modal Origen, Destino, Producto (PRODUCTO only), Cantidad (default 1) | UC-INV-009 | same fields, labelled "Sucursal de origen" and "Sucursal de destino"; deliberate: only active products (BR-INV-010); no default quantity; the dialog shows the origin's current stock |
| "Origen y destino deben ser distintos." | UC-INV-009 E2 | same rule: field error on the destination |
| No quantity or stock check at the request (stock is checked when authorising) | UC-INV-009 E4, UC-INV-010 E4 | deliberate: also checked at the request (the origin's current stock), and again at authorisation (BR-INV-002); a pending transfer reserves nothing |
| Number `TRA-000001`, no year | UC-INV-009, BR-NUM-002 | deliberate: `TRA-YYYY-NNNNNN`, gap-free (user's decision 2026-11-18) |
| Statuses PENDIENTE to COMPLETADO | UC-INV-008, UC-INV-010 | same; deliberate: RECHAZADO added |
| "Autorizar" with `puede('anular')` (the legacy coarse permission), allowed to the requester | UC-INV-010, BR-APR-002, BR-APR-005 | deliberate: `stock_transfer.approve`, and the requester cannot (c-08 a, 2026-11-21) |
| No reject, no cancel, no edit | UC-INV-011 | deliberate: "Rechazar" with a reason added (the engine's REJECT step); cancel and edit not added |
| Authorisation: `TRASPASO_SALIDA` at the origin then `TRASPASO_ENTRADA` at the destination with the outflow's value; "Existencia insuficiente de {codigo} — {nombre}. Disponible: x, solicitado: y." thrown; a failed inflow left the outflow done (non-atomic) | UC-INV-010 | deliberate: one transaction, both movements or none (BR-INV-005); the refusal is the code `INV_INSUFFICIENT_STOCK` with `product`, `branch`, `available`, `requested` |
| One product per transfer | UC-INV-009 | same |
| Both movements dated the request's date (`fecha: t.date`, L2701) | UC-INV-010, BR-INV-009 | deliberate: dated the Guatemala business date of the authorisation, when the stock moves; a book cut between request and authorisation shows the stock still at the origin |
| Empty list "Sin traspasos." (L2699) | UC-INV-008 | deliberate: the design system's empty state ("Aún no hay traslados" with a short body) |
| Column "Fecha" | UC-INV-008 | deliberate: "Solicitud" holds the date (sortable) and who requested it; "Estado" holds the tag, who decided and when, and a rejection's reason |
| Value out: all the value if the whole stock leaves, else `round(valor × q / cant)` | UC-INV-010, BR-INV-001 | same, rounded half away from zero (the prototype's rounding is `Math.round`) |
| Log TRASPASO_SOLICITADO, TRASPASO_AUTORIZADO (ALERTA); no log for reject | audit `stock_transfer.create`, `stock_transfer.approve`, `stock_transfer.reject` | same events (ADR-0010); approve and reject are WARNING |
| No journal posting | UC-INV-010 | same: nothing posts (see Module Overview) |
| Movement creators other than transfers: COMPRA, AJUSTE_ENTRADA, DEVOLUCION_CLIENTE, VENTA, and the POS seed (L1028, L1116-1127, L3082, L7006) | UC-PAY-003 (COMPRA) | COMPRA: same kind, built with increment 6c-1 (UC-PAY-003, dated the recording, BR-INV-011), with its void `ANULACION_COMPRA` (UC-PAY-004, not in the prototype); VENTA designed with increment 7b-1 (UC-SAL-003, dated the issue, BR-INV-013), with its return `ANULACION_VENTA` (UC-SAL-004, the prototype's `DEVOLUCION_CLIENTE` of `anularVenta`); `DEVOLUCION_CLIENTE` (customer returns) deferred: UC-SAL (notes, 7c); the POS seed is not ported (7d: the counter sells through UC-SAL-003, `UseCase-POS.md`); opening stock (the prototype's POS seed `AJUSTE_ENTRADA`) is `APERTURA`, demo seeds only until UC-INV (increment 6) |
| Menu: "Artículos / Productos", "Existencias", "Libro de Inventarios", "Traslados" under "Inventarios y Activos" | all | same names; deliberate: the group's Activos entries are UC-AST |
| No inventory permission codes in `PROFILES27`; only the legacy cost and `anular` permissions | `product.*`, `stock.read`, `stock_cost.read`, `stock_transfer.*` | deliberate: BR-APR-005, new codes decided with increment 5 |

### Clases y familias, cuentas del artículo (V136, `astra-inv60-js` L13367-13431; reference since 2026-12-01)

From the inventory of the V136 item master (`prototype-scout`, 2026-12-01). V136 has no permission check and writes no `log(...)` event in this block.

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Clases y familias" (`categories()` L13424): a read-only modal "Clasificación propuesta" listing each class with its families, one button "Cerrar" | UC-INV-012 (list), UC-INV-013 (create), UC-INV-014 (change) | deliberate: ours is maintained by the company (BR-INV-014); V136's is a constant with no create, rename or deactivate |
| The constant `groups` (L13371): classes AB Abarrotes, SO Souvenirs, RE Repuestos y llantas, IN Insumos y otros, SV Servicios with families and default accounts (inventory 113010201, 113010101, 113020101, 113020401; cost 511010101, 511010201; sale 411010101; business lines LN-05, LN-03) | The demo's catalogue, seeded in slice 12a (stage 4a its classes and families, stage 5 the classes' accounts and business lines), the accounts marked provisional until the accountant answers a-42 (`db/seeds/120_demo_item_catalogue.sql`) | deliberate: data, not code; the accounts are the company's to name (BR-INV-015) |
| Family and subfamily: free text with a suggestions list (`classChanged()` L13411), not validated against the class | UC-INV-013: three levels of nodes; a product sits on one node | deliberate (BR-INV-014) |
| Class selector tied to the kind: services only in SV, goods never (L13410, "La clase no corresponde al tipo.") | none | deliberate: no rule ties a node to the kind; a SERVICIO names no inventory or cost account (BR-INV-003, BR-INV-015) |
| A class change refused once the item has a Kardex row (L13412, "No cambie la clase contable de un artículo con movimientos.") | UC-INV-005 A4: the class changes at any time | deliberate: the inventory account is fixed at the first movement (BR-INV-015), so a class change cannot move stock between accounts |
| A type change refused when the item has a Kardex row or a sale or purchase line with its code (L13412) | UC-INV-005 E7 `INV_PRODUCT_HAS_HISTORY` | same, widened to transfers, order lines, invoice lines and sale lines (BR-INV-010) |
| The accounts tab (L13409): inventory (asset under 113), sales (income under 41), cost (cost under 5); services have no inventory account | UC-INV-004/005 E6 and E8, UC-INV-013/014 E5 and E8; BR-INV-015 | deliberate: by family (1, 4, 5), not by chart group, so that no module names chart codes (ADR-0016) |
| The item's accounts default from its class (`meta`, L13375) | BR-INV-015: the product's own, else its nearest node's, else the system role's | same, with the role as the last default |
| The inventory account locked once there is a Kardex row (L13415, "La cuenta de inventario no puede cambiarse con movimientos registrados.") | UC-INV-005 E9 `INV_INVENTORY_ACCOUNT_FIXED`; the stamp at the first movement | same, plus the stamp; both from slice 12b |
| The business line defaults from the class (`i61bl`, `meta`) | `businessLineId` on a node and a product (UC-INV-004/005, UC-INV-013/014) | same; the lines take it from slice 12b |
| The service-purchase account `i61expense` and the internal-consumption account `i61consumeAcc` | none | deferred: UC-INV (nothing reads them: a GASTO line names its own account, BR-PAY-009; internal consumption is not asked) |
| The item code generated from class and family, `AB-BEB-00001`, by "Generar" on a new item, editable, the next free number with no stored counter; an unknown family takes its first three letters (`autoCode62` L13389, `family62` L13388) | UC-INV-004 A2 (revision 12a-2), BR-INV-018 | same format; deliberate: the server generates it at creation when the code is left blank, from the codes of the product's class and family nodes (ours are codes already, no name-to-key table), with a counter per family, so two creations at once never take one code |
| "Disponible para ventas" (default on), "Disponible para compras" (default on for goods, off for services), "Consumo interno" (default off, forced off for services) (L13403, `meta()` L13375) | UC-INV-004/005 (revision 12a-2), BR-INV-017 | same defaults; deliberate: a SERVICIO is never for purchase (it never sits on a purchase line, BR-INV-003) nor for consumption |
| A purchase of an item not for purchase refused ("Artículo no habilitado para compras", `registrarCompra` L1496; the order module's `goods()` L13499; the import L13868) and hidden from the pickers (`purchaseAdd` L3088, `matches()` L13568) | UC-PUR-003/004, UC-PAY-003 (revision 12a-2), `INV_PRODUCT_NOT_FOR_PURCHASE`; UC-INV-001's `purchasable` filter | same; the import waits for its increment |
| A sale of an item not for sale refused ("Artículo no habilitado para ventas", `registrarVenta29` L7453, `addIndex38` L11447) and hidden from the counter's picker (`productMatches38` L11415) | UC-SAL-003 (revision 12a-2), `INV_PRODUCT_NOT_FOR_SALE`; UC-INV-001's `sellable` filter | same |
| "Consumo interno": read by nothing but the list's tag (L13399) | `consumable`, stored and filtered (UC-INV-001) | same: internal consumption is not built (not asked) |
| Origin LOCAL / IMPORTADO, required at save, blank on items never saved (L13412); read only by the card's test purchase (L13418) | `origin` (UC-INV-004/005, revision 12a-2) | same: required on a new product, blank on the products that existed before 12a-2 until someone sets it (user, 2026-12-03); nothing reads it until imports |
| "Proveedor principal": any supplier, "Sin asignar" when blank (L13408); the list's search matches its name (L13395) | `mainSupplierId` (UC-INV-004/005), shown by UC-INV-002 | deliberate: only an `ACTIVO` supplier can be named (BR-SUP-003, as a purchase order names one, BR-PUR-007), and it shows only to a holder of `supplier.read`; the list does not search by supplier |
| Tab "Proveedor / historial": the item's purchases, Fecha/Proveedor, Unidades, Costo unit. sin IVA, Documento, in the array's reverse order, no filters (L13408) | UC-INV-015 | same columns; deliberate: newest first by the invoice's date and number, paged, live invoices only (a voided one bought nothing), with the branch |
| "Cobertura deseada (días)", integer 0 or more or blank, read by nothing (the reorder report reads only the minimum, L13674) | `coverageDays` (UC-INV-004/005) | same: stored and shown |
| "Fotografía (opcional)": JPG, PNG or WebP up to 10 MB ("Seleccione JPG, PNG o WebP de hasta 10 MB."), reduced in the browser to a JPEG of at most 240 px (quality .65, then .4, refused past 40 000 characters), kept as a data URL in the item (`loadPhoto62` L13393); "No es necesaria para facturar." (L13403) | UC-INV-016, UC-INV-017, BR-INV-019 | deliberate: the file is stored as picked (up to 10 MB) and a 240 px JPEG thumbnail is made beside it, both in the file store, not in the item (user, 2026-12-04: "thumbnails for previews and full size images when opening"; ADR-0019); the type is read from the bytes |
| The photo pending until "Guardar cambios"; "Foto preparada. Presione Guardar cambios."; "Espere a que se termine de preparar la foto." (L13393, L13412) | UC-INV-017 | deliberate: the photo is saved on its own when it is sent, apart from the card's other fields, so the dialog is not kept open on a file |
| "Quitar" (`removePhoto62` L13394), saved by "Guardar cambios" | UC-INV-018 | deliberate: "Quitar foto" on the page with a confirmation, saved at once |
| The preview 82 × 82 px, "Sin foto" when absent (`photoHtml62` L13392, CSS L13446) | UC-INV-002 (revision 12a-3) | same, from the thumbnail; deliberate: 128 px (two of the `--space-16` token: the system has no 82 px size), at the top of "Datos del producto", and a click opens the photo full size |
| The list's 40 × 40 px thumbnail before the code, nothing when absent (L13399) | UC-INV-001 (revision 12a-3) | same |
| The local limit of 650 000 characters of photos across the items ("Límite de fotos del prototipo local alcanzado…", L13412) | none | deliberate: a limit of the prototype's local storage; the file store has none |
| "Usar código interno como barras" (`internalBar62` L13390) | none | deliberate: the barcode is a field like any other; a code is not a GTIN |
| Presentation and units per presentation (L13403) | UC-INV-004, UC-PUR-003, UC-PAY-003 | same since slice 12c stage 2: the item's purchase presentation and its units (BR-INV-016), copied to the order's and the invoice's lines (BR-PUR-008); since stage 5 an order's revision changes a line's quantity in its presentation |
| "Carga inicial" (opening load, L13417): one item at one branch, refused while the branch has movements of it or the item has no inventory account; an `AJUSTE_ENTRADA` and an entry against an equity account | UC-INV-019..022 | same since slice 12f (built 2026-12-08, web stage 4: "Inventarios › Carga inicial", `/inventario/carga-inicial`); deliberate: a load holds 1 to 499 items of one branch, typed or read from a CSV in the browser (a longer file becomes several loads), with its own document `INI` and an AP entry; the counter account is any active posting equity account no system role or bank account names (a-29 c, provisional on a-59 b); a load is voided whole by another person while nothing followed it (BR-INV-022; V136 has no void) |
| V231 (`docs/prototype3/ASTRA_V231.html`, ~L21548): a load refused for an item whose catalogue load status is "REVISAR ANTES DE CARGAR" or "NO ACTIVAR" | none | **pending the user** (round 6, N-2): part of a catalogue import not decided; not built |
| The prices tab read-only, prices set in "Fijación de precios" (V136 L13407; V231 `INV60` L21538) | UC-INV-002, UC-INV-023..028 | same since slice 12d (web 2026-12-07, stage 4): the product's page shows its tiers and branch prices with a link to its history; they change on "Fijación de precios" |
| "Bodegas actuales": a read-only list of the branches (L13425) | UC-DIM-001 (the branches) | same |
| "Cuentas del artículo": opens the item's accounts tab (L13427) | UC-INV-002 shows the effective accounts, UC-INV-005 changes them | same |
| No permission check on any of it | `item_class.create`, `item_class.update`, `item_account.update`, `product.read` | deliberate: authorisation is decided on the server (BR-APR-005) |
| No `log(...)` event | `audit_event` `item_class.create`, `item_class.update`, `product.create`, `product.update` (ADR-0010) | deliberate |

---

### Fijación de precios (V136 `PRICE67`, L15360-15380; slice 12d; re-cited to V231 `PRICE67` L25939-25957 with T-PRICE)

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Fijación de precios" in the Inventario menu (L6811), three tabs: "Listas de precios", "Márgenes de venta", "Historial de cambios". V231: its own menu group (L14408) of five entries, "Modificar precios", "Integración de precios", "Bitácora de precios", "Lista de venta", "Rentabilidad ABC", and the tabs `tabs` L24398 (with "Márgenes por familia" and "Cédula de fijación de precios", which have no entry), opened by `start` L24432-24447 | UC-INV-023, UC-INV-026, UC-INV-029, UC-INV-040..043, UC-REP-020, UC-REP-021 | same (built 2026-12-07, stage 4: `/inventario/precios`, the tab in `?vista=`); deliberate: the margins tab needs `stock_cost.read`; the three tabs are the rail's three entries of the group Precios (ADR-0020), where V136 lists the screen under Inventario. Since ADR-0024 (1h, user 2026-12-08, V231's `canSee`) the three menu entries need `stock_cost.read` besides `product.read`, in the menu only: the screen opens by its address as before and the server hides costs and margins without the code (UC-INV-023, UC-INV-026); V231's "Modificar precios", a batch price change (N-3), is not built and will need `sale_price.update` too. Since T-PRICE (2026-12-08) one page of eight tabs: "Modificar precios" (stage 2, its menu entry `price-batch` with `sale_price.update`), "Semáforo de márgenes" (stage 1), "Márgenes por familia", "Rentabilidad ABC" (its entry `price-margins`, with `report.read`) and "Cédula de fijación" (stage 3); "Integración de precios" and V231's "Lista de venta" not built ("Listas de precios" keeps its name) |
| `canEdit` (L15362): the profiles `ADMIN` and `FIN_GER` set prices; V231 the same (L24393), and `canSee` (L24395) adds `CONTADOR` to the read-only tabs | UC-INV-024, UC-INV-025, UC-INV-028 | deliberate: a permission, `sale_price.update`, seeded to the same two profiles (c-64 a) |
| A branch price refused on a product with tiers (L15370); V231 no longer refuses: publishing rewrites the unit tier and keeps the volume tiers (`guardarMaestro` L24845-24847, the note L25320) | UC-INV-024, BR-INV-024 | deliberate: the branch price replaces the tiers at its branch (D5's order: branch price, else tier, else base) |
| The list price: the branch's, else the base price; "Sin precio" at 0 | UC-INV-023 | same; the `source` says which (`BRANCH`, `TIER`) |
| Margins as floating-point percentages, ((v/1.12 − cost) / (v/1.12)) × 100, public and associate; V231 the same formula in integer cents to two decimals (`margin` L24407-24410, `netPrice` L24402, `gainPercent` L24403-24406), and `targetPrice` L24411 the price of a margin (T-PRICE stage 1, UC-INV-024) | UC-INV-023 | deliberate: integer basis points, the net by BR-SAL-005's split at the IVA rate in force today (no floating point, ADR-0005) |
| The associate price v × 0.95, the rate 5 % hard-coded (`PRICE_LISTS57` L11354); V231 still 5 % on the price screen (`member` L24417), while the till takes the customer segment's rate (`priceList57().discount` L19027, `ClientesAR.tasa` L28194; T-PRICE stage 5 with T-AR's segments) | UC-INV-023, UC-INV-027, UC-INV-028, BR-SAL-024 | deliberate: round half up, at the company's rate (500 bp until changed; D5) |
| The below-cost confirmation (L15373): the associate margin below 0 asks "¿Desea continuar?"; V231 holds a row below cost unless it carries a reason (L24631, "Bajo costo" L25825) and asks "¿Publicar este precio para facturación?" (L24815-24821) | UC-INV-024, UC-INV-025, BR-INV-026 | same test; deliberate: answered `409 INV_PRICE_BELOW_COST` with each branch, confirmed by `confirmBelowCost`; also checked for a base or tier change at every branch without its own price |
| The history (L15373): Fecha, Artículo, Anterior, Nuevo, Usuario, Motivo; branch changes only; the log `PRECIO_ACTUALIZADO`. V231's "Bitácora de precios" (L25576): Fecha, Lista, Código, Artículo, Anterior and Nuevo con IVA, Variación %, Regla, Motivo, Usuario, Nombre, Perfil, Lote, by event or by month (L25012); no `PRECIO_ACTUALIZADO` | UC-INV-026, BR-INV-025 | deliberate: base and tier changes recorded too (c-64 a), with the average cost then and the below-cost mark; the database proves the row; the audit events `product.branch_price_update`, `product.price_tiers_update` |
| V231's margin rules by catalogue path (L6861-6870) and their editor (L25070); the last purchase in the grid (L24451-24479) | UC-INV-023, UC-INV-029, UC-INV-040, UC-INV-043, BR-INV-027, BR-INV-028 | same idea since T-PRICE stage 1: "Semáforo de márgenes", a rule per node, the nearest node's in force, else the company's, else 20 % / 30 %; deliberate: integer basis points, each change audited with a reason |
| V231's "Modificar precios" (L24398, L24611ff.) and "Publicar" (L24831; `MP-000001` without a year, L6959) | UC-INV-041, UC-INV-042, BR-INV-040, BR-NUM-002 | same idea since T-PRICE stage 2: a preview, then one publication of up to 500 prices with one reason; deliberate: all or nothing, `MP-YYYY-NNNNNN`, no Excel |
| The product's price tab is read-only (V136 L13407; V231 `INV60` L21538: "Su modificación se realiza exclusivamente en Fijación de precios") | UC-INV-002 | same: the product's page shows its prices; they change on "Fijación de precios" |
| Price lists other than PUBLICO and ASOCIADO, scheduled prices | none | deliberate: not ported (slice 12d list) |

### Importación de artículos (V231 `CatalogStorage177` L7092-7194, `ensureCatalog177` L21466-21478, `INV60` L21526-21560; slice 12g)

V231 has no file importer for the item master: the client's file ("MAESTRO DE INVENTARIOS ASTRA.xlsx", cut 2026-12-03, L21476) was turned into JSON outside the prototype and embedded (`astraCatalogSource177`, L6), and every menu build merges it into the products (L27982). Ours imports a file the browser reads (UC-INV-035, UC-INV-036).

| Prototype (element and line) | Here | Status |
|---|---|---|
| The embedded master merged on every menu build (L27982, L21466) | UC-INV-035, UC-INV-036 | deliberate: an import of a CSV the browser reads, in chunks of at most 499, checked then imported (N-2). XLSX is not read: the web has no XLSX reader and none can be added offline (the client saves the sheet as CSV) |
| Columns kept: code, barcode, name, category, type, group, family, subfamily, three account codes, load status, stock (note), source rows, review note, file price (note), cost (reference price) (L7115-7120, L21479) | UC-INV-036 | deliberate: code, barcode, name, unit, review note, class, family and subfamily (by code and name); never the price, the cost, the stock, the accounts, the source rows or the short name (BR-INV-033). V231 reads no unit; ours requires one |
| Load status "REVISAR ANTES DE CARGAR" and "NO ACTIVAR" loaded as blocked (`blocked177`, L21462), "REVISAR" treated as ready | UC-INV-035 | deliberate: blocked rows are never sent; a "REVISAR" row is imported with its reason as the review note (BR-INV-033) |
| An existing item of the same code: skipped when linked to the master, an error otherwise (L21471, "No se sustituyó ningún registro"); older items marked "anterior" (`legacy177`, L21475), tyres retired (`clasificarAnterior` L7096) | UC-INV-036 | deliberate: an existing code is skipped and reported, never changed; nothing is marked or retired (create only) |
| A kindless row becomes PRODUCTO with a "Tipo provisional" note (L7116, L21479) | UC-INV-035 | deliberate: kindless rows and services are among the blocked rows and never sent |
| Defaults: minimum 0, price 0, for purchase by status, not for sale, not for consumption (L7117-7119) | UC-INV-036 | same, but for purchase always (blocked rows are not imported); presentation `UNIDAD` of 1, no origin |
| Groups (classes) AB, SO, RE, SV with free-text families and subfamilies | UC-INV-036 | deliberate: the classes exist first with their accounts; the families and subfamilies are created with codes Claude proposes and the client confirms |
| The reference price cost × 112 / 75 (L7112) and "Precio del archivo … no autorizado" (L21479) | none | deliberate: never imported or shown (the synthetic cost and the source price stay out, N-2) |
| The screen's filters and tiles (L21525, L21530), "Maestro ASTRA" / "Catálogo anterior" selector (L21528) | UC-INV-001, UC-INV-012 | deferred: the list's existing filters serve; a review-note filter is not asked (INV) |
| An opening load refused for an item "en revisión" (L21548) | UC-INV-021 | deliberate: a review note blocks nothing (BR-INV-033, BR-INV-021) |
| The member test (`tipoCliente` `ASOCIADO_GENTRAC`, the demo customer L11355); V231 a customer segment, `SOCIO` (`ClientesAR.asociado` L28051, `perfil` L28045, the old flags read as a fallback) | none | deliberate: the customer's `associate` flag (D5; slice 12d stage 3) |

### Reportes de compras (V231 `nav67` L21678, `replenish67` L21842, `histRender` L21690, `report67` L21843; slice 17-rest)

From the scout's inventory of 2026-12-10 (lines re-read: L21678, L21839).

| Prototype (element and line) | Here | Status |
|---|---|---|
| The group "Reportes" of the purchases menu with "Reabastecimiento", "Historial de costos", "Reportes de compras" (`nav67` L21678) | The rail's purchases group ("Compras"): "Reabastecimiento", "Historial de compras" (in place of its "Próximamente"), "Compras por proveedor" | deliberate: the rail has no sub-groups (ADR-0024); the history's label is the screen's own heading's ("Historial de precios y compras", shortened) |
| "Reabastecimiento": the "Bodega" select, default the session's branch (L21839) | UC-INV-037 (`branchId`, the URL's `?sucursal=`) | same; the default is the first active branch (the session has no branch) |
| The note "Consulta de existencias mínimas configuradas. No genera pedidos automáticamente. No incorpora demanda futura ni reservas." (L21839) | UC-INV-037 step 7 ("Sugerencia de compra. No genera órdenes de compra.") | deliberate: ours uses the sales of the last 90 days and the coverage days (c-106 b), so "no demand" would be wrong |
| Candidates: goods with a minimum above 0 whose stock plus incoming is strictly below it; the shortfall to the minimum (L21842) | UC-INV-037 (BR-INV-034) | deliberate: the coverage days at the 90 days' sales first (c-106 b), the shortfall to the minimum as the fallback (decision 3); the low flag (at or below, BR-INV-004) also lists an item |
| Incoming: the branch's orders `APROBADA` or `PARCIAL`, quantity × factor less received (L21842) | UC-INV-037 (`pending`, `purchasing.api.OrderPending`) | same, with BR-PUR-009's pending (posted, authorised excess and held invoices) |
| Columns Artículo, Existencia, Pendiente de recibir, Mínimo, Faltante al mínimo, "Venta con IVA / unidad (Q)" (L21842) | UC-INV-037 step 7 | same, plus Presentación, Venta 90 días, Cobertura, Base, Sugerido in presentations and Proveedor principal; the sale price is the list price (BR-INV-024), no cost |
| Empty "Sin artículos por debajo del mínimo proyectado o sin mínimos configurados." | "Ningún artículo de esta sucursal necesita reabastecerse." | deliberate: the coverage makes "below the minimum" too narrow |
| No export, no order from the screen | UC-INV-037 A3 (CSV); no order | deliberate: a CSV like the books; no purchase order (decision 9; a "Nueva orden" by main supplier can follow) |
| "Historial de precios y compras": every purchase not `ANULADA`, flattened per line, date descending (L21690) | UC-INV-038 | deliberate: only `INVENTARIO` lines of invoices `CONTABILIZADA` (a waiting invoice has not posted), paged, a range of dates (90 days by default) |
| Search "Buscar artículo, proveedor o factura" over supplier, document, code and name | UC-INV-038 (`q`, `supplierId`) | deliberate: `q` over the item's code and name and the invoice's numbers; the supplier by a filter of its own |
| Columns Fecha, Proveedor, Artículo, Factura, Unidades, "Precio unitario con impuestos", "Costo unitario sin IVA crédito fiscal" | UC-INV-038 step 6 | same, plus Sucursal, Presentación and Valor; the price per presentation as the line was bought (BR-PUR-008) |
| Empty "Sin movimientos para este filtro." | "Sin compras en este rango." | same |
| "Reportes de compras": per supplier, purchases not `ANULADA`, no date filter; columns Proveedor, Documentos, Compras, IVA registrado, Saldo (L21843) | UC-INV-039 | deliberate: a range of dates; Base beside IVA and Total; no Saldo (decision 6) |
| "Buscar proveedor" (L21843) | UC-INV-039 step 6 | same, over the rows of the page shown |
| Intro "Resumen de compras registradas, no anuladas…"; empty "Sin compras para el filtro." | UC-INV-039 step 6 | same in substance |

## Use Cases by Actor

### Logistics manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-004 | Create a product | `POST /api/v1/products` | `product.create` (and `sale_price.update` to name `priceTiers`) | BR-INV-003, BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-024, BR-INV-025, BR-SUP-003, BR-APR-005 |
| UC-INV-005 | Change a product | `PATCH /api/v1/products/{id}` | `product.update` | BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-033, BR-SUP-003, BR-APR-005 |
| UC-INV-016 | Ask to upload a product's photo | `POST /api/v1/products/{id}/photo/uploads` | `product.update` | BR-INV-019, BR-APR-005 |
| UC-INV-017 | Set a product's photo | `PUT /api/v1/products/{id}/photo` | `product.update` | BR-INV-019, BR-APR-005 |
| UC-INV-018 | Remove a product's photo | `DELETE /api/v1/products/{id}/photo` | `product.update` | BR-INV-019, BR-APR-005 |
| UC-INV-013 | Create a class, family or subfamily | `POST /api/v1/item-classes` | `item_class.create` | BR-INV-014, BR-INV-015, BR-APR-005 |
| UC-INV-014 | Change a catalogue node | `PATCH /api/v1/item-classes/{id}` | `item_class.update` | BR-INV-014, BR-INV-015, BR-APR-005 |
| UC-INV-010 | Authorise a stock transfer | `POST /api/v1/stock-transfers/{id}/approve` | `stock_transfer.approve` | BR-INV-001, BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-009, BR-APR-002, BR-APR-005 |
| UC-INV-011 | Reject a stock transfer | `POST /api/v1/stock-transfers/{id}/reject` | `stock_transfer.approve` | BR-INV-005, BR-APR-002, BR-APR-005 |
| UC-INV-021 | Record an opening load | `POST /api/v1/stock-openings` | `stock_opening.create` | BR-INV-021, BR-INV-015, BR-INV-001, BR-INV-009, BR-JRN-010, BR-NUM-001, BR-NUM-002, BR-DIM-002, BR-APR-005 |
| UC-INV-022 | Void an opening load | `POST /api/v1/stock-openings/{id}/void` | `stock_opening.void` | BR-INV-022, BR-APR-007, BR-JRN-014, BR-INV-009, BR-APR-005 |
| UC-INV-035 | Check a chunk of the item import | `POST /api/v1/product-imports/check` | `product.import` | BR-INV-033, BR-INV-014, BR-APR-005 |
| UC-INV-036 | Import a chunk of the item master | `POST /api/v1/product-imports` | `product.import` | BR-INV-033, BR-INV-014, BR-INV-018, BR-INV-025, BR-APR-005 |
| UC-INV-033 | Approve a stock adjustment | `POST /api/v1/stock-adjustments/{id}/approve` | `stock_adjustment.approve` | BR-INV-030, BR-INV-031, BR-INV-032, BR-INV-001, BR-INV-002, BR-INV-009, BR-INV-015, BR-APR-002, BR-NUM-001, BR-APR-005 |
| UC-INV-034 | Reject a stock adjustment | `POST /api/v1/stock-adjustments/{id}/reject` | `stock_adjustment.approve` | BR-INV-030, BR-APR-002, BR-APR-005 |

### Price manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-024 | Set or remove a product's price at a branch | `PUT /api/v1/products/{id}/branch-prices/{branchId}` | `sale_price.update` (a good, or a margin: and `stock_cost.read`) | BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005 |
| UC-INV-025 | Change a product's base and tier prices | `PUT /api/v1/products/{id}/price-tiers` | `sale_price.update` (a good, or a margin: and `stock_cost.read`) | BR-INV-006, BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005 |
| UC-INV-028 | Change a segment's discount rate | `PATCH /api/v1/price-settings` | `sale_price.update` | BR-SAL-024, BR-APR-005 |
| UC-INV-040 | Set a margin-light rule | `PUT /api/v1/margin-light-rules/{id}` | `sale_price.update` | BR-INV-027, BR-APR-005 |
| UC-INV-041 | Preview a price batch | `POST /api/v1/price-batches/preview` | `sale_price.update` and `stock_cost.read` | BR-INV-040, BR-INV-026, BR-APR-005 |
| UC-INV-042 | Publish a price batch | `POST /api/v1/price-batches` | `sale_price.update` and `stock_cost.read` | BR-INV-040, BR-INV-024, BR-INV-025, BR-INV-026, BR-NUM-002, BR-APR-005 |
| UC-INV-043 | Clear a margin-light rule | `DELETE /api/v1/margin-light-rules/{id}` | `sale_price.update` | BR-INV-027, BR-APR-005 |

### Purchasing assistant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-009 | Request a stock transfer | `POST /api/v1/stock-transfers` | `stock_transfer.create` | BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-010, BR-NUM-002, BR-APR-005 |
| UC-INV-032 | Request a stock adjustment | `POST /api/v1/stock-adjustments` | `stock_adjustment.create` | BR-INV-030, BR-INV-032, BR-INV-017, BR-INV-002, BR-NUM-002, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-001 | List products | `GET /api/v1/products` | `product.read` | BR-INV-004, BR-INV-010, BR-INV-014, BR-INV-017, BR-INV-019, BR-APR-005 |
| UC-INV-002 | See a product with its prices and stock | `GET /api/v1/products/{id}` | `product.read` | BR-INV-004, BR-INV-006, BR-INV-014, BR-INV-015, BR-INV-019, BR-INV-024, BR-INV-033, BR-APR-005 |
| UC-INV-023 | See a branch's price list and margins | `GET /api/v1/sale-prices` | `product.read` (costs, margins, the last purchase and the light with `stock_cost.read`) | BR-INV-006, BR-INV-024, BR-INV-027, BR-INV-028, BR-SAL-024, BR-APR-005 |
| UC-INV-026 | See the price history | `GET /api/v1/price-changes` | `product.read` (costs with `stock_cost.read`) | BR-INV-025, BR-INV-026, BR-APR-005 |
| UC-INV-029 | See the margin-light rules | `GET /api/v1/margin-light-rules` | `stock_cost.read` | BR-INV-027, BR-APR-005 |
| UC-INV-027 | See the pricing settings | `GET /api/v1/price-settings` | `product.read` | BR-SAL-024, BR-APR-005 |
| UC-INV-012 | List the item catalogue | `GET /api/v1/item-classes` | `product.read` | BR-INV-014, BR-INV-015, BR-APR-005 |
| UC-INV-015 | See a product's purchase history | `GET /api/v1/products/{id}/purchases` | `supplier_invoice.read` (with `product.read`) | BR-INV-011, BR-PAY-012, BR-APR-005 |
| UC-INV-037 | Replenishment of a branch | `GET /api/v1/replenishment` | `stock.read` (with `purchase_order.read`) | BR-INV-034, BR-INV-004, BR-INV-017, BR-INV-024, BR-PUR-009, BR-APR-005 |
| UC-INV-038 | Purchase price and cost history of every item | `GET /api/v1/purchase-history` | `supplier_invoice.read` (with `product.read`) | BR-INV-035, BR-INV-011, BR-PUR-008, BR-APR-005 |
| UC-INV-039 | Purchases by supplier over a range of dates | `GET /api/v1/reports/purchases-by-supplier` | `supplier_invoice.read` | BR-INV-035, BR-PAY-008, BR-APR-005 |
| UC-INV-003 | See a product's kardex at a branch | `GET /api/v1/products/{id}/movements` | `stock.read` | BR-INV-001, BR-INV-009, BR-APR-005 |
| UC-INV-006 | See the stock of every branch | `GET /api/v1/stock` | `stock.read` | BR-INV-001, BR-INV-003, BR-INV-004, BR-APR-005 |
| UC-INV-007 | See the inventory book at a date | `GET /api/v1/inventory-book` | `report.read` | BR-INV-008, BR-INV-009, BR-APR-005 |
| UC-INV-008 | List stock transfers | `GET /api/v1/stock-transfers` | `stock_transfer.read` | BR-INV-005, BR-APR-005 |
| UC-INV-019 | List the opening loads | `GET /api/v1/stock-openings` | `stock_cost.read` | BR-INV-021, BR-APR-005 |
| UC-INV-020 | See an opening load | `GET /api/v1/stock-openings/{id}` | `stock_cost.read` | BR-INV-021, BR-INV-022, BR-APR-005 |
| UC-INV-030 | List stock adjustments | `GET /api/v1/stock-adjustments` | `stock_adjustment.read` (values as BR-INV-030) | BR-INV-030, BR-APR-005 |
| UC-INV-031 | See a stock adjustment | `GET /api/v1/stock-adjustments/{id}` | `stock_adjustment.read` (values as BR-INV-030) | BR-INV-030, BR-INV-031, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**Quantities** are integer thousandths and money integer cents (ADR-0005), also on the wire. A quantity above 999 999 999 999 is refused (`OUT_OF_RANGE`).

**The product's shape** (`ProductResponse`):

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code`, `name`, `barcode`, `category` | Texts; `barcode` and `category` are `null` when empty |
| `kind` | `PRODUCTO` or `SERVICIO` |
| `unit`, `minimum`, `active` | Text; thousandths; boolean |
| `priceTiers` | `[{ fromQuantity, unitPrice }]` ascending by `fromQuantity`; the first is from 0 |
| `branchPrices` | Since slice 12d, the detail only (UC-INV-002): `[{ branch: {id, code, name}, unitPrice, version, updatedAt, updatedBy }]` by branch code, the product's own prices per branch (BR-INV-024); the list leaves it `null` |
| `purchasable`, `sellable`, `consumable`, `origin`, `coverageDays` | Since slice 12a-2: booleans (BR-INV-017); `LOCAL`, `IMPORTADO` or `null`; days or `null` |
| `mainSupplier` | Since slice 12a-2: `{ id, code, name, status }` or `null`; `null` also for a caller without `supplier.read` (the dialog offers the field only to a holder of it, and a merge patch that does not send it keeps it) |

The list adds `basePrice`, `quantity`, `lowBranches`, `averageCost`, `value` (UC-INV-001) and the detail adds `stock` (UC-INV-002).

**What `stock_cost.read` hides.** Average cost and value fields are `null` for a caller without `stock_cost.read` (the key stays in the answer so the shape does not change); a SERVICIO has no stock, so they are `null` for it as well.

### UC-INV-001: List products

**Goal:** The user finds a product or a service, sees its price and how much is in stock, and which ones are low.

**Description:** Returns the company's products by code by default, with a search, filters and the stock summary. The screen "Artículos / Productos" shows the table; a product that is inactive is listed like any other, with its state (BR-INV-010).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Artículos / Productos; searches or filters |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-004, BR-INV-010, BR-INV-014, BR-INV-017, BR-INV-019, BR-APR-005

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the list filters by `classId` (the products on that node or on a node under it, served by `product (tenant_id, class_id)` and the node's descendants from `item_class (tenant_id, parent_id)`, the tenant bound in both subqueries; measured by the db-reviewer 2026-12-01 on 22k products and 420 nodes: 9 ms and 4.7k buffers for an empty subfamily, the worst case, about 3 ms for a class with many products) and each item carries `itemClass` (`{ id, code, name, path }` or `null`; named `itemClass`, not `class`, a reserved word on the JVM). A `classId` that is not a node of the company answers an empty list; the filter is a UUID (`QUERY_PARAM_INVALID` otherwise).

**Revision 12a-2 (designed 2026-12-03; built 2026-12-03, stage 2, the pickers' filters included):** the list filters by `purchasable`, `sellable` and `consumable` (`true` or `false`) and by `origin` (`LOCAL` or `IMPORTADO`, repeatable); each item carries the fields of the shape added by 12a-2 (`mainSupplier` included, under the same visibility). The pickers of the documents ask for what the document may name, so a product that is not for purchase or not for sale is not offered (BR-INV-017): the purchase order and the supplier invoice forms (the shared purchasing widget) `purchasable=true`, the sale and the counter `sellable=true`; a transfer asks for neither. The filters read the catalogue's own rows (hundreds to a few thousand per company, already filtered by the tenant's index): no new index.

**Revision 12a-3 (designed 2026-12-04; backend built 2026-12-04, stage 2):** each item carries `photo`: `null` when the product has none, else `{ thumbnailUrl, url, expiresAt }` with `url` `null` in the list (the thumbnail only; the page reads the photo, UC-INV-002): a presigned `GET` of 15 minutes, signed after the permission check without a call to the store (ADR-0019, BR-INV-019). The table shows the thumbnail at 40 px before the code; nothing for a product without one, as V136. The thumbnails' files are read by the page's products ids in one statement (the primary key of `stored_file`). Its test case is UC-INV-017's (TC-INV-017-10), which gives a product its photo. Signing is local but not free: 200 links take 30 to 60 ms once the client is warm (186 ms the first time after start-up; measured 2026-12-04 on the development machine, AWS SDK 2.59.16), so a page of 50 products all with a photo adds about 10 ms and the worst page, 200 with a photo each, about 45 ms; accepted, revisit with the first production month (a stable signing time per hour would also let the browser cache the thumbnails, ADR-0019).

**Prototype:** `VISTAS.productos` L1787-1809. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Artículos / Productos" |
| 2 | Web | Sends `GET /api/v1/products` |
| 3 | System | Validates the parameters; reads the tenant's products under RLS with the filters, ordered, one page plus one row, and the count; joins the stored balances (`stock_balance`) for `quantity`, `lowBranches`, `averageCost` and `value`; the base price is the tier from 0 |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Código, Producto with a "Servicio" badge, Categoría, Existencia with "Bajo en N sucursales", Costo, Precio base, Estado); a row opens the product's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `kind` outside the two, `active` or `low` (and, from revision 12a-2, `purchasable`, `sellable` or `consumable`) that is not `true` or `false`, an `origin` outside the two, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the products whose code, name, barcode or category contain `q`, ignoring case and accents |

**A2: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `kind` (repeatable), `active`, `low` |
| 2 | System | Keeps the products of the kinds given, the active or inactive ones, and with `low=true` those that are low at some branch (BR-INV-004: a stock record at the branch, a minimum above 0 and a quantity at or below it) |

#### API Endpoint

`GET /api/v1/products`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has hundreds to a few thousand products). Filter whitelist: `q` (at most 50 characters), `kind` (repeatable), `active` (`true` or `false`), `low` (`true`); from revision 12a-2 `purchasable`, `sellable`, `consumable` (`true` or `false`) and `origin` (repeatable). Sortable fields: `code`, `name`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `name` by `(tenant_id, name, id)` (migration `inv_sort_indexes`).

Item: the product's shape plus `basePrice` (cents, the tier from 0), `quantity` (the total of the branches, thousandths; `null` for a SERVICIO), `lowBranches` (how many branches it is low at; 0 for a SERVICIO) and, with `stock_cost.read`, `averageCost` (cents per unit, the company's total value over its total quantity, rounded half away from zero; `null` when the quantity is 0) and `value` (the company's total, cents); both `null` without it and for a SERVICIO.

**Counts:** plain COUNT under the filters (justified: one company's catalogue, hundreds to a few thousand rows, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000p01", "code": "AB-001", "name": "Agua pura 600 ml", "barcode": "7401234500012",
      "category": "Bebidas", "kind": "PRODUCTO", "unit": "unidad", "minimum": 20000, "active": true,
      "basePrice": 350, "quantity": 85000, "lowBranches": 1, "averageCost": 210, "value": 17850,
      "priceTiers": [ { "fromQuantity": 0, "unitPrice": 350 }, { "fromQuantity": 12000, "unitPrice": 325 } ],
      "version": 2, "…": "the other fields of the product's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 8 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-001-01 | List on screen | The seeded demo products of the first company (since slice 12g also the client's catalogue, seed 140, whose codes sort first) | Open "Artículos / Productos", search the service's code, then "agua pura 600" | The table lists the products; the search leaves the matching rows | A row opens the product's page; the service has a "Servicio" badge and no stock | e2e |
| TC-INV-001-02 | Filters and paging | Products of both kinds, one inactive, one low at a branch | `q` by code, name, barcode and category (with accents); `kind=SERVICIO`; `active=false`; `low=true`; `size=2` with `page=2` | The matching rows each time | `total` counts all matches; the inactive product is listed by default; `low=true` keeps only the one low at a branch (a minimum of 0 is never low) | api |
| TC-INV-001-03 | Cost hidden without `stock_cost.read` | A caller with `product.read` and `stock.read` only; one with `stock_cost.read` | `GET /products` as each | `200` | `averageCost` and `value` are `null` for the first and filled for the second; `basePrice` and `quantity` present for both; both `null` for the service | api |
| TC-INV-001-04 | Default sort and invalid parameters | Two products with codes `B-1`, `A-1`; two with the same name | none; `sort=name`; `sort=-name`; `sort=barcode`; `kind=OTRO`; `low=maybe`; `size=201`; `foo=1` | Code ascending; names ascending then descending with the id as the tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` for the others and `400 PAGE_SIZE_INVALID` | `params.param` names the parameter | api |
| TC-INV-001-05 | Tenant isolation | Products in tenants A and B | `GET /products` as a user of B | Only B's | A's codes do not show; `total` counts B's | api |
| TC-INV-001-06 | No permission | A user without `product.read` | `GET /products` | `403 AUTH_FORBIDDEN` | `params.permission` is `product.read` | api |
| TC-INV-001-07 | Class filter (revision 12a) | A class, a family under it, a subfamily under that; products on the class, the subfamily, another class and none | `classId` = the class; = the family; another company's node; `x` | The class and the subfamily's product; the subfamily's only; no item; `400 QUERY_PARAM_INVALID` | `itemClass` carries the path; a product with no class has `itemClass` null | api |
| TC-INV-001-08 | Use and origin filters (revision 12a-2, stage 2) | A good for purchase and sale, a good not for purchase, a good not for sale, a service, one good `IMPORTADO`, one with no origin | `purchasable=true`; `sellable=false`; `consumable=false`; `origin=IMPORTADO`; `purchasable=maybe`; `origin=OTRO` | The matching rows each time; `400 QUERY_PARAM_INVALID` twice | The service is never `purchasable`; the product with no origin matches no `origin` filter; each item carries the flags and `origin` | api |


### UC-INV-002: See a product with its prices and stock

**Goal:** The user reads a product, its volume prices and how much of it each branch holds.

**Description:** Returns the product, its tiers and its stock per branch, with the low flag of each branch (BR-INV-004). The product's page shows the data, the prices, the stock table and, for a user with `stock.read`, the kardex of a branch (UC-INV-003). A user with `product.update` sees "Editar".

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a product from the list or the stock screen |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-004, BR-INV-006, BR-INV-014, BR-INV-015, BR-INV-019, BR-INV-024, BR-INV-033, BR-APR-005

**Revision 12d (backend built 2026-12-07, stage 1):** the answer carries `branchPrices`, the product's own prices per branch (BR-INV-024), by branch code; the page shows them in its prices (stage 4). Tested by TC-INV-024-01.

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the product's shape gains `itemClass` (`{ id, code, name, path }` or `null`; the list carries it too), the product's own `inventoryAccount`, `salesAccount`, `costAccount` and `businessLine` (each `{ id, code, name }` or `null`), `effective` (the same four, each with a `source`: `PRODUCT`, `NODE` or, for an account, `ROLE`; `null` when nothing names one, and for a SERVICIO the inventory and cost accounts are always `null`, BR-INV-015) and, from slice 12b, `inventoryAccountFixed` (true once the product has a stock movement). The accounts are shown to every holder of `product.read`. Since stage 4b (2026-12-02), for a holder of `product.update` only, `history`: the sources of the product's history in the fixed order of `INV_PRODUCT_HAS_HISTORY` (`STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT` since slice 17-adj, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`, `CONTRACT_LINE` since slice 21a), empty while its kind may change, read without a lock (a hint for UC-INV-005's dialog, A3; E7 decides under the lock); `null` for anyone else and in the list (TC-INV-002-05).

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03 for the origin, the main supplier and the coverage days):** the shape gains `purchasable`, `sellable`, `consumable`, `origin`, `coverageDays` and `mainSupplier` (`{ id, code, name, status }`, read through `partners.api.Suppliers`; `null` without `supplier.read`, A3). The page shows them in the product's data ("Disponible para compras", "Disponible para ventas", "Consumo interno", "Origen", "Proveedor principal" with its state when it is no longer `ACTIVO`, "Cobertura deseada") and, for a holder of `supplier_invoice.read`, the tab "Compras" with the purchase history (UC-INV-015).

**Revision 12c (slice 12c stage 2, BR-INV-016):** the shape gains `purchasePresentation` and `unitsPerPresentation` (every product: `UNIDAD` and 1 until its card says otherwise, a SERVICIO always), in the list (UC-INV-001) and in the product's own answer. Tested by TC-INV-004-17.

**Revision 12a-3 (designed 2026-12-04; backend built 2026-12-04, stage 2):** the shape gains `photo`: `null`, or `{ url, thumbnailUrl, expiresAt }`, two presigned `GET`s of 15 minutes (ADR-0019, BR-INV-019); the answers of UC-INV-005, UC-INV-017 and UC-INV-018 carry it too. The page shows the thumbnail at the top of "Datos del producto" (128 px, `bba-thumbnail` `lg`), or the placeholder "Sin foto"; a click on the thumbnail opens the photo full size in a dialog; for `product.update`, "Agregar foto" or "Cambiar foto" and "Quitar foto" (UC-INV-016..018). A link that expired while the page was open is renewed by reading the product again. Its test case is UC-INV-017's (TC-INV-017-11).

**Revision 12g (slice 12g stage 1, backend built 2026-12-08; BR-INV-033):** the shape gains `reviewNote`, the note the item import left on the product (`null` when none); the list carries it too. The page shows it as a notice above the product's data, to everyone who reads the product. Its test cases are UC-INV-036's (TC-INV-036-01) and UC-INV-005's (TC-INV-005-29).

**Prototype:** `verProducto` L1811-1852. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a product |
| 2 | Web | Sends `GET /api/v1/products/{id}` and, when the user holds `stock.read`, `GET /api/v1/products/{id}/movements` for the first branch of the stock table |
| 3 | System | Reads the product under RLS, its tiers and its stock balances with the branches' codes and names |
| 4 | System | Answers `200` with the product, `stock` and the `ETag` |
| 5 | Web | Shows the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A service** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A SERVICIO has no stock: `stock` is an empty list. The page shows no stock table and no kardex |

**A2: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost` and `value` of every stock row are `null`; the page leaves the columns out |

**A3: No `supplier.read`** (at Step 3) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `mainSupplier` is `null` even when the product names one (the supplier's code, name and state are `supplier.read`'s, `PERMISSIONS.md`); the page shows no "Proveedor principal" |

#### API Endpoint

`GET /api/v1/products/{id}`: synchronous. Answers the product's shape plus `stock`: `[{ branch: { id, code, name }, quantity, low, averageCost, value }]` for every branch where the product has a stock record (it has moved there), in branch code order, including an inactive branch that holds stock; `low` follows BR-INV-004; `averageCost` and `value` need `stock_cost.read`. `ETag` is the version.

**Sample Response** `200`, `ETag: "2"`, the stock only

```json
{ "stock": [ { "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" }, "quantity": 60000, "low": false, "averageCost": 210, "value": 12600 },
             { "branch": { "id": "…", "code": "0201", "name": "Sucursal Norte" }, "quantity": 18000, "low": true, "averageCost": 210, "value": 3780 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-002-01 | Product page on screen | A seeded product with two price tiers and stock at three branches | Open it from the list | Its data, its tiers, the stock per branch, the kardex of the first branch | "Editar" shown to the logistics manager | e2e |
| TC-INV-002-02 | Stock per branch and the low flag | A product with minimum 20 000 holding 60 000 at one branch and 18 000 at another; a branch with no record | `GET /products/{id}` | `200`, `ETag` | Two stock rows (no row for the branch with no record); `low` false and true; a product with minimum 0 is never low | api |
| TC-INV-002-03 | Not found and tenant isolation | A product of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-INV-002-04 | Class and effective accounts (revision 12a) | A class naming an inventory account and a business line, a family under it, a product on the family naming its sales account | `GET /products/{id}` | `200` | `itemClass` is the family; `effective.salesAccount.source` `PRODUCT`, `inventoryAccount` `NODE`, `costAccount` `ROLE`, `businessLine` `NODE`; a SERVICIO on the same family has no effective inventory or cost account (`null`, not the role's); the list carries `itemClass` and no `effective` | api |
| TC-INV-002-05 | The product's history, for who may change its kind (revision 12a, stage 4b) | A product with no history, one with a stock movement, one an upper module holds | `GET /products/{id}` as a holder of `product.update`; as a reader with `product.read` only; the list | `200` | `history` is `[]`, `["STOCK_MOVEMENT"]`, `["PURCHASE_ORDER", "SALE"]` (the fixed order); `null` for the reader and in the list | api |
| TC-INV-002-06 | The card's fields and the main supplier's visibility (revision 12a-2, stage 1) | A product with origin `IMPORTADO`, 30 coverage days and an `ACTIVO` main supplier, later blocked | `GET /products/{id}` as a holder of `supplier.read`; as a reader without it; after the supplier is blocked | `200` each | `origin` and `coverageDays` present; `mainSupplier` with code, name and `ACTIVO`, then `null` for the reader without `supplier.read`, then with `BLOQUEADO` (a product keeps a supplier stopped after it was named) | api |


### UC-INV-003: See a product's kardex at a branch

**Goal:** The user follows every movement of a product at one branch with its running balance.

**Description:** Returns the movements of one product at one branch, newest first by sequence, with the quantity in and out and the balance; with `stock_cost.read` also the unit cost and the values. The kinds are `APERTURA`, `TRASPASO_SALIDA` and `TRASPASO_ENTRADA`; with increment 6c-1 also `COMPRA` and `ANULACION_COMPRA`, each with `documentType` `SUPPLIER_INVOICE` and `documentNumber` the invoice's CMP number (UC-PAY-003, UC-PAY-004; tested by TC-PAY-003-06 and TC-PAY-004-02); the web labels them "Compra" and "Anulación de compra". **7b-1** (designed with UC-SAL, built with it): also `VENTA` (an outflow at the average cost) and `ANULACION_VENTA` (an inflow of the value its `VENTA` took), each with `documentType` `SALE` and `documentNumber` the sale's VTA number (UC-SAL-003, UC-SAL-004; BR-INV-013; tested by TC-SAL-003-07 and TC-SAL-004-02); labelled "Venta" and "Anulación de venta", the number a link to the sale (UC-SAL-002) for `sale.read`. **Revision 12f** (designed 2026-12-08): an `APERTURA` of an opening load and its `ANULACION_APERTURA` carry `documentType` `STOCK_OPENING` and `documentNumber` the load's INI number; labelled "Carga inicial" and "Anulación de carga inicial", the number a link to the load (UC-INV-020) for `stock_cost.read`; the demo seeds' `APERTURA` keep no document (BR-INV-021). **Revision 17-adj** (designed 2026-12-08): an `AJUSTE_ENTRADA` or `AJUSTE_SALIDA` carries `documentType` `STOCK_ADJUSTMENT` and `documentNumber` the adjustment's AJI number, with its reason (`documentReason`); labelled "Ajuste de inventario: entrada" and "Ajuste de inventario: salida" with the reason's label, the number a link to the adjustment (UC-INV-031) for `stock_adjustment.read`.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens the kardex on a product's page; picks a branch; "Cargar más" |

**Preconditions:** Permission `stock.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-001, BR-INV-009, BR-APR-005

**Prototype:** `verProducto` L1811-1852 (the last 14 of the current branch). Deliberate differences: rows of "Prototype parity".

**Counts:** none (`hasNext`); a kardex is unbounded.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the kardex of a branch |
| 2 | Web | Sends `GET /api/v1/products/{id}/movements?branchId=…` |
| 3 | System | Validates `branchId`; reads the movements of the product and the branch under RLS by date and sequence descending, `size + 1` rows |
| 4 | System | Answers `200` with the page and its cursor |
| 5 | Web | Shows the table (Fecha, Tipo, Documento, Entrada, Salida, Saldo; with costs, also Costo unitario, Valor entrada, Valor salida, Saldo valorizado) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock.read` |
| 2 | Web | The kardex is not offered to a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing or not a UUID, or an unknown parameter (`sort` included: the order is fixed): `400 QUERY_PARAM_INVALID` with `params.param`. A cursor that does not belong to this query: `400 CURSOR_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

**E3: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product id does not exist, belongs to another tenant, or is not a UUID: `404`. A `branchId` that is unknown, another tenant's or without movements answers an empty list |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `unitCost`, `valueIn`, `valueOut` and `balanceValue` are `null` |

#### API Endpoint

`GET /api/v1/products/{id}/movements`: synchronous. **Cursor pagination** (`cursor`, `size` default 50, at most 200). Parameters: `branchId` (required). Sort: date and `sequence` descending, fixed (the order of BR-INV-009, the same as the sequence's; no `sort` parameter); the sequence is unique per product and branch, so pages are stable. Served by `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)`, read backward.

Item: `sequence`, `date` (ISO), `kind`, `documentType` (`STOCK_TRANSFER`; `SUPPLIER_INVOICE` with increment 6c-1; `SALE` with increment 7b-1), `documentNumber` (both `null` for `APERTURA`), `quantityIn`, `quantityOut` (thousandths, one of them 0), `balanceQuantity`, and with `stock_cost.read`: `unitCost` (the movement's value over its quantity, rounded half away from zero, for display), `valueIn`, `valueOut`, `balanceValue` (cents).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "sequence": 3, "date": "2026-11-21", "kind": "TRASPASO_SALIDA", "documentType": "STOCK_TRANSFER",
               "documentNumber": "TRA-2026-000001", "quantityIn": 0, "quantityOut": 6000, "balanceQuantity": 54000,
               "unitCost": 210, "valueIn": 0, "valueOut": 1260, "balanceValue": 11340 } ],
  "page": { "size": 50, "hasNext": true, "nextCursor": "…" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-003-01 | Kardex newest first with a cursor | A product with five movements at one branch and one at another | `GET …/movements?branchId=…&size=2`, then the cursor twice | Sequences 5, 4; then 3, 2; then 1; `hasNext` false at the end | The other branch's movement does not show; the balance of each row follows the previous | api |
| TC-INV-003-02 | Cost columns gated | A caller with `stock.read` only; one with `stock_cost.read` too | `GET …/movements?branchId=…` as each | `200` | `unitCost`, `valueIn`, `valueOut`, `balanceValue` are `null` for the first and filled for the second | api |
| TC-INV-003-03 | Branch required, bad cursor, unknown sort | none | No `branchId`; `branchId=abc`; `sort=sequence`; a cursor of another query; `size=201`; a random branch id | `400 QUERY_PARAM_INVALID` three times; `400 CURSOR_INVALID`; `400 PAGE_SIZE_INVALID`; an empty list | `params.param` names the parameter | api |
| TC-INV-003-04 | Tenant isolation and no permission | A product of tenant A; a user without `stock.read` | `GET` as a user of B; as the user without the permission | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `params.permission` `stock.read` | | api |

### UC-INV-004: Create a product

**Goal:** The logistics manager adds a product or a service to the catalogue with its prices.

**Description:** Creates the product with its volume price tiers. A product starts with no stock: stock arrives with movements (increment 6; the demo seeds write `APERTURA`). The code is fixed at creation; the kind changes later only while the product has no history (BR-INV-010, UC-INV-005 E7).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Nuevo producto" on the list, fills the dialog, "Crear" |

**Preconditions:** Permissions `product.read` and `product.create`.

**Postconditions (Success):** A product and its tiers; an `audit_event` `product.create` with the code, the name, the kind and the tiers.

**Rules:** BR-INV-003, BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-024, BR-INV-025, BR-SUP-003, BR-APR-005

**Revision 12d (backend built 2026-12-07, stage 1):** a body that names `priceTiers` needs `sale_price.update` as well (E10); without them the product starts with the tier from 0 at 0 ("Sin precio"), whoever creates it. The creation writes the first row of the price history (BR-INV-025: no branch, nothing before, the tiers after, no reason, not below cost: a new product has no stock to check). The product dialog stops sending the tiers (stage 4); the prices are set on "Fijación de precios".

**Revision 12a (designed 2026-12-01; backend built 2026-12-01, stage 2a):** the body gains `classId` (a node of the company, active; any level), `inventoryAccountId`, `salesAccountId`, `costAccountId` and `businessLineId`, all optional. A body that names an account or a business line also needs `item_account.update` (E7); a SERVICIO names no inventory and no cost account (E6). A new product has no stock, so its inventory account is not yet fixed (BR-INV-015). The dialog adds a class picker (the catalogue's tree) and, for who holds `item_account.update`, the four fields, with the effective value as a placeholder. The new flows E5 to E7 follow E4.

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03: the origin, the main supplier, the coverage days and the generated code; stage 2 the flags):** the body gains `purchasable` (default true for a PRODUCTO, false for a SERVICIO), `sellable` (default true), `consumable` (default false), `origin` (`LOCAL` or `IMPORTADO`, required), `mainSupplierId` and `coverageDays` (0 to 999), the last two optional; a SERVICIO is neither for purchase nor for consumption (E2, BR-INV-017). `code` becomes optional for a product placed on a family or a subfamily: left out, the server generates it from the class and the family (A2, BR-INV-018); on a class alone or on no node it stays required. Naming a main supplier needs `supplier.read` (E9) and an `ACTIVO` supplier (E8). The dialog adds the three switches, "Origen" (Local by default), "Proveedor principal" (for a holder of `supplier.read`, the active suppliers) and "Cobertura deseada (días)"; with a family chosen the code may be left blank, with the hint "Se generará al crear: AB-BEB-NNNNN". The audit event names the new fields. The new flows E8 and E9 follow E7.

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-INV-016):** the body also takes `purchasePresentation` (default `UNIDAD`) and `unitsPerPresentation` (1 to 100 000; left out it is 1 for `UNIDAD`, and `REQUIRED` with another presentation). E2 gains: `NOT_ALLOWED_VALUE` on `purchasePresentation` outside the four, or other than `UNIDAD` on a SERVICIO; `NOT_ALLOWED_VALUE` on `unitsPerPresentation` other than 1 with `UNIDAD`; `OUT_OF_RANGE` below 1 or above 100 000. The database keeps the same (`product_presentation_unit_ck`, `product_presentation_service_ck`, `V20261207234100__inv_purchase_presentation`). The `audit_event` `product.create` carries both. The dialog adds, for a good, "Presentación de compra" (Unidad by default) and, for another presentation, "Unidades por presentación"; the product's page shows "Presentación de compra" ("Caja de 24 unidades"). Tested by TC-INV-004-17.

**Prototype:** none in V52: it has no way to create a product (`S.productos` was seed data); V136 has `INV60` (see the review of 2026-12-01). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo producto": a dialog with code, name, barcode, category, kind (Producto by default), unit (unidad by default), minimum and the price table (one row, desde 0, Q 0.00); fills it and clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/products` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the tiers) |
| 4 | System | In one transaction: inserts the product and its tiers (a code or a barcode already used is refused by the unique indexes) and the `audit_event` `product.create` |
| 5 | System | Answers `201` with the product, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se creó el producto." and opens the product's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.create` |
| 2 | Web | A user without it sees no "Nuevo producto" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-003, BR-INV-004, BR-INV-006, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`code`, `name`), `TOO_LONG`, `INVALID_FORMAT` (`code` not matching `^[A-Z0-9][A-Z0-9._-]*$`), `NOT_ALLOWED_VALUE` (`kind` outside the two; a `minimum` above 0 for a SERVICIO; `priceTiers` without the tier from 0; two tiers with the same `fromQuantity`), `OUT_OF_RANGE` (`minimum`, a `fromQuantity` or `unitPrice` below 0 or above the limits, more than 10 tiers), `UNKNOWN_FIELD` (`id`, `active`, `version` or an unknown field) |
| 2 | Web | Shows each error under its field |

From revision 12a-2 the same answer also carries: `REQUIRED` on `origin`, and on `code` when the product sits on no family or subfamily; `NOT_ALLOWED_VALUE` on `origin` outside the two and on `purchasable` or `consumable` true for a SERVICIO (BR-INV-017); `OUT_OF_RANGE` on `coverageDays` below 0 or above 999.

**E3: Code or barcode already used** (at Step 4) `VALIDATION_FAILED` (BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another product of the company has the same `code` (in any state, active or not) or the same `barcode`: field error `NOT_UNIQUE` on `code` or `barcode`. Two requests at once with one code: the unique index refuses the second the same way |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second product; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E5: Class not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `classId` is not a node of the company: `REFERENCE_NOT_FOUND`; the node is inactive: `REFERENCE_INACTIVE` (BR-INV-014); both on `classId` |

**E6: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account (or business line) of the company: `REFERENCE_NOT_FOUND`; an inactive one: `REFERENCE_INACTIVE`; on its field. An account BR-INV-015 does not allow answers `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `params.field` and `params.reason`: `NOT_POSTING` (a grouping account), `NATURE` (an inventory account that is not an asset account (family 1), a sales account that is not an income account (family 4), a cost account that is not a cost account (family 5)), `OTHER_ROLE` (named by a system role other than its own kind's), `BANK_ACCOUNT` (a bank account's ledger account) or `SUBLEDGER_GROUP` (in the group of the account the role RECEIVABLES or SUPPLIERS names). An inventory or cost account on a SERVICIO: `NOT_ALLOWED_VALUE` on the field (BR-INV-003). Nothing is saved |

**E7: No permission to name accounts** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names an account or a business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update`; a body without them needs only `product.create` |

**E8: Main supplier not usable** (at Step 4) `VALIDATION_FAILED` (BR-SUP-003) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `mainSupplierId` is not a supplier of the company: `REFERENCE_NOT_FOUND`; a supplier that is not `ACTIVO`: `REFERENCE_INACTIVE`; on `mainSupplierId`. Read through `partners.api.Suppliers` |

**E9: No permission to name a supplier** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names a `mainSupplierId` and the caller lacks `supplier.read`: `403` with `params.permission` = `supplier.read` (who cannot see suppliers cannot probe their ids); `null` needs nothing more |

**E10: No permission to name the prices** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-024) (revision 12d)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names `priceTiers` and the caller lacks `sale_price.update`: `403` with `params.permission` = `sale_price.update`; nothing saved |

#### Alternative Flows

**A1: A service** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With kind Servicio the dialog hides the minimum (sent as 0); a service never has stock (BR-INV-003); from revision 12a-2 it also turns "Disponible para compras" and "Consumo interno" off and hides them |

**A2: The code generated** (at Step 4) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body has no `code` and `classId` names a family or a subfamily (a subfamily's family is its parent): in the creating transaction the family's counter goes up by one (`item_code_counter`, its row locked by the upsert until the commit, so two creations in one family wait for each other) and the code is the class's code, `-`, the family's code, `-` and the number in five digits (`AB-BEB-00001`; a sixth digit from 100 000, BR-INV-018); a code another product already holds (typed by hand) is skipped and the counter goes on. A product that fails afterwards rolls its number back with it. A code typed by hand in another creation between the check and the insert still wins: the generated one answers `NOT_UNIQUE` on `code`, and the next attempt skips it (a rare race, accepted with the db-reviewer, 2026-12-03). The answer and the audit event carry the code |

#### API Endpoint

`POST /api/v1/products`: synchronous. **`Idempotency-Key` required** (a created row must not duplicate on a retry). Body: `code`, `name`, `barcode`?, `category`?, `kind` (default `PRODUCTO`), `unit` (default `unidad`), `minimum` (default 0, thousandths; 0 for a SERVICIO), `priceTiers` [{`fromQuantity`, `unitPrice`}] (default `[{0, 0}]`; must contain the tier from 0 and have distinct `fromQuantity`, at most 10). Limits: `code` 1 to 30, `name` 1 to 200, `barcode` 1 to 50, `category` 1 to 60, `unit` 1 to 20; `minimum` and `fromQuantity` 0 to 999 999 999 999; `unitPrice` 0 to 99 999 999 999 cents.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "code": "AB-013", "name": "Jabón líquido 500 ml", "barcode": "7401234500135", "category": "Limpieza", "kind": "PRODUCTO",
  "unit": "unidad", "minimum": 10000,
  "priceTiers": [ { "fromQuantity": 0, "unitPrice": 1850 }, { "fromQuantity": 12000, "unitPrice": 1700 } ] }
```

**Sample Response** `201`, `Location: /api/v1/products/{id}`, `ETag: "1"`: the product with its tiers (and `active` true).

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-004-01 | Create on screen | The logistics manager of the second demo company | "Nuevo producto", fill the data and two price rows, "Crear" | The notice; the product's page with its prices | The product shows in the list | e2e |
| TC-INV-004-02 | Created with defaults, audit | none | `{ "code": "X-1", "name": "Caja" }` | `201`, `Location`, `ETag: "1"` | Kind `PRODUCTO`, unit `unidad`, minimum 0, active, tiers `[{0, 0}]`, no stock; one `audit_event` `product.create` with code, name, kind and tiers in `after` | api |
| TC-INV-004-03 | Validation | A product `AB-001` with barcode `7401234500012` | Code `ab 1`, no name; duplicate code; duplicate barcode; tiers without the tier from 0; two tiers from 12 000; a SERVICIO with minimum 5 000; 11 tiers; `"active": false`; `"kind": "OTRO"` | `400 VALIDATION_FAILED` for each | `INVALID_FORMAT`, `REQUIRED`, `NOT_UNIQUE` on `code` and on `barcode`, `NOT_ALLOWED_VALUE` (no tier from 0, duplicate `fromQuantity`, service minimum, kind), `OUT_OF_RANGE`, `UNKNOWN_FIELD`; nothing saved | api |
| TC-INV-004-04 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one product; then `422 IDEMPOTENCY_KEY_REUSED` | One product | api |
| TC-INV-004-05 | No permission | A user with `product.read` only | `POST /products` | `403 AUTH_FORBIDDEN` | `params.permission` is `product.create` | api |
| TC-INV-004-06 | Created with a class and accounts, audit (revision 12a) | A class | A body with `classId`, an inventory and a cost account and a business line | `201` | `itemClass` and `effective` with `source` `PRODUCT`; one `audit_event` `product.create` naming them | api |
| TC-INV-004-07 | Class not usable (revision 12a) | An inactive class; another company's node | Each as `classId`; a random id | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE` or `REFERENCE_NOT_FOUND` on `classId` | api |
| TC-INV-004-08 | Accounts not allowed (revision 12a) | The chart and the roles | A sales account as inventory; an account beside the receivables role's (112010101) as inventory; a SERVICIO with an inventory and a cost account; a SERVICIO with a sales account | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` (`NATURE`, `SUBLEDGER_GROUP`); `400` `NOT_ALLOWED_VALUE` on both fields; `201` | The reasons of every kind are TC-INV-013-06 | api |
| TC-INV-004-09 | Naming accounts needs `item_account.update` (revision 12a) | A user with `product.create` only | A body with a sales account; one with a class only | `403 AUTH_FORBIDDEN` with `params.permission` `item_account.update`; `201` | Nothing saved on the refusal | api |
| TC-INV-004-10 | Create with a class on screen (revision 12a, stage 4b) | The administrator of the second demo company and its demo catalogue | "Nuevo producto", a code, a name, the class AB/BEB, a price; "Crear" | The notice; the product's page | Its data shows the class; "Cuentas que se aplican" shows the class's inventory account with "De la clase" (the seeded class names one); the empty picker's hint names the account that applies | e2e |
| TC-INV-004-11 | The card's fields, audit (revision 12a-2, stage 1) | A supplier `ACTIVO` | A good with `origin` `IMPORTADO`, the supplier and 45 coverage days; a service with `origin` `LOCAL` and nothing else | `201` twice | The good carries them; the service has no supplier and no coverage days; the audit event names `origin`, `mainSupplierId` and `coverageDays` | api |
| TC-INV-004-12 | Validation of the card (revision 12a-2) | A supplier `PENDIENTE_VALIDACION`; another company's supplier; a user with `product.create` without `supplier.read` | No `origin`; `origin` `OTRO`; `coverageDays` -1 and 1000; each supplier as `mainSupplierId`; a supplier named by that user | `400 VALIDATION_FAILED` with `REQUIRED`, `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE` (two), `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; `403` with `params.permission` `supplier.read` | Nothing saved | api |
| TC-INV-004-13 | The generated code (revision 12a-2, stage 1; BR-INV-018) | The class AB with the family BEB and its subfamily GAS; a product typed `AB-BEB-00002`; the class SO with no family chosen | No `code` on BEB, twice; no `code` on GAS; no `code` on SO; no `code` and no class; two creations at once on a new family | `AB-BEB-00001`, then `AB-BEB-00003` (the typed one skipped); `AB-BEB-00004`; `400 REQUIRED` on `code` twice; two distinct codes, `-00001` and `-00002` | A number taken in a transaction that rolls back is given back (an owner's increment rolled back); another company's family counts from `00001`; as the owner role a counter on a class, or one that jumps by two, is refused | api |
| TC-INV-004-15 | The flags' defaults and validation (revision 12a-2, stage 2; BR-INV-017) | none | A good with nothing more; a service with nothing more; a service with `purchasable` true, with `consumable` true; a good with `sellable` false | `201`, `201`, `400 NOT_ALLOWED_VALUE` twice, `201` | The good: for purchase and sale, not consumption; the service: for sale only; the audit names a flag sent | api |
| TC-INV-004-16 | The first prices need `sale_price.update`, the first history row (revision 12d, stage 1) | A user with `product.read` and `product.create` only | A body with `priceTiers`; the same body without them | `403 AUTH_FORBIDDEN` with `params.permission` `sale_price.update`; then `201` | The second product's base price is 0; its history has one row with no reason and nothing before | api |
| TC-INV-004-17 | The purchase presentation (slice 12c stage 2; BR-INV-016) | none | A good in `CAJA` of 24; a good with nothing; a good in `CAJA` without units; in `UNIDAD` with 12; a service in `DOCENA`; `PALET`; 0 and 100 001 units; then `GET` the first and the list | `201` with `CAJA`/24, `201` with `UNIDAD`/1; `400` with `REQUIRED`, `NOT_ALLOWED_VALUE` (twice), `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE` twice; the answers carry `purchasePresentation` and `unitsPerPresentation` | The `audit_event` carries both; as the owner role, the database refuses `UNIDAD` with 12 and a SERVICIO in `CAJA` | api |
| TC-INV-004-14 | The card on screen (revision 12a-2, stage 4) | The administrator of the second demo company, a demo supplier | "Nuevo producto", the family AB/BEB, no code, "Importado", the supplier, 30 days, "Disponible para compras" off; "Crear" | The notice; the product's page | The code is `AB-BEB-` with five digits; the page shows Importado, the supplier, 30 days and "No disponible para compras" | e2e |



### UC-INV-005: Change a product

**Goal:** The logistics manager corrects a product, changes its minimum, or takes it out of use.

**Description:** Changes any of the name, barcode, category, unit, minimum, price tiers and the active flag (and, since slice 12a, the kind, the class, the accounts and the business line: "Revision 12a" below). The code is refused as an unknown field: it never changes (BR-INV-010). A product is never deleted; deactivating it only blocks new transfers of it (and, in later increments, new documents), and it stays listed with its stock. `priceTiers`, when sent, replaces the whole table (the same rules as at creation).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Editar" on the product's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `product.read` and `product.update`.

**Postconditions (Success):** The product changed, `version` one higher; an `audit_event` `product.update` with the code and the changed fields before and after (the tiers as a whole).

**Rules:** BR-INV-004, BR-INV-006, BR-INV-010, BR-INV-014, BR-INV-015, BR-INV-017, BR-INV-018, BR-INV-033, BR-SUP-003, BR-APR-005

**Revision 12a (designed 2026-12-01; backend built 2026-12-01 for the class, the accounts and the business line, stage 2a, and 2026-12-02 for the kind, stage 2b):** the change also takes `kind` (only while the product has no history, E7), `classId` (at any time, A4), `inventoryAccountId` (at any time in slice 12a; from slice 12b until the product has a stock movement, E9), `salesAccountId`, `costAccountId` and `businessLineId` (at any time, for the postings to come). The code stays refused as an unknown field. Accounts and the business line need `item_account.update` (E10). In the main flow's step 1 the dialog shows the kind as editable only while the product has no history.

**Revision 12d (backend built 2026-12-07, stage 1):** `priceTiers` leaves the body (`UNKNOWN_FIELD`, E3): the base and tier prices change only through UC-INV-025, by a holder of `sale_price.update` (BR-INV-024, c-64 a), with a reason and a history row (BR-INV-025). What the rest of this use case says of the tiers held until then.

**Revision 12a-2 (designed 2026-12-03; stage 1 built 2026-12-03 for the origin, the main supplier and the coverage days; stage 2 the flags):** the change also takes `purchasable`, `sellable`, `consumable` (at any time; a flag turned off refuses new lines from then on and changes no document already written, BR-INV-017), `origin` (`null` is refused: `REQUIRED`; a product from before 12a-2 keeps none until a change sets it), `mainSupplierId` (E8 and E9 of UC-INV-004 for a newly named supplier; a product keeps a supplier stopped after it was named; `null` clears it) and `coverageDays` (`null` clears it). The code still never changes, and a new class does not generate one (BR-INV-018). A change of kind to SERVICIO turns `purchasable` and `consumable` off in the same update (A5). The flag change takes the product's lock as every change does (`FOR UPDATE`), which waits for a document holding the product's lock to commit, so a document that checked the flag under its lock was right when it committed (BR-INV-017).

**Revision 12c (slice 12c stage 2, list approved by the user 2026-12-07; BR-INV-016):** the change also takes `purchasePresentation` (`UNIDAD`, `DOCENA`, `CAJA`, `PAQUETE`) and `unitsPerPresentation` (1 to 100 000), at any time: a purchase line copies them when it is saved (BR-PUR-008), so no line already written changes. A presentation changed to `UNIDAD` takes 1 when the units are left out, and one changed to another presentation needs them (`REQUIRED` on `unitsPerPresentation`); `UNIDAD` with other units is `NOT_ALLOWED_VALUE` on `unitsPerPresentation`; a SERVICIO in another presentation is `NOT_ALLOWED_VALUE` on `purchasePresentation` (E2). A5 widened: a change of kind to SERVICIO also sets `UNIDAD`/1 (naming another presentation in the same change is the `NOT_ALLOWED_VALUE` above). Audited like the other fields (`purchasePresentation`, `unitsPerPresentation`). Tested by TC-INV-005-27.

**Revision 12g (slice 12g stage 1, designed and backend built 2026-12-08; BR-INV-033):** the change also takes `reviewNote` (1 to 500 characters of one line, trimmed; `null` or empty clears it), at any time (A6). Audited like the other fields. Tested by TC-INV-005-29.

**Prototype:** none: no product edit screen exists. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the product's data (the code shown, not editable; the kind editable only while the product has no history, A3); changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/products/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-INV-004 step 3 (`null` clears `barcode` and `category`; `name`, `unit`, `minimum`, `priceTiers` and `active` cannot be `null`) |
| 4 | System | In one transaction: locks the product where the id and the version match; updates it; replaces the tiers when sent; inserts the `audit_event` |
| 5 | System | Answers `200` with the product and the new `ETag` |
| 6 | Web | Shows "Se guardó el producto." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the product, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-INV-004, BR-INV-006, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E2 and E3 for the fields that can change; `code` gives `UNKNOWN_FIELD` (BR-INV-010); `kind` `null` gives `REQUIRED` and a value other than `PRODUCTO` or `SERVICIO` `NOT_ALLOWED_VALUE`; a `minimum` above 0 on a SERVICIO (the kind after the change; the stored minimum when none is sent) gives `NOT_ALLOWED_VALUE`; a barcode used by another product gives `NOT_UNIQUE` |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: Class not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E5 on `classId`; a product keeps an inactive class it already has (only a new choice is refused) |

**E7: The kind of a product with history** (at Step 4) `INV_PRODUCT_HAS_HISTORY` (BR-INV-010) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the product's lock (`FOR UPDATE`, which also waits for a line or a movement being inserted with the product, through its foreign key's `KEY SHARE`), the product has a stock movement, a transfer, a stock adjustment line (since slice 17-adj, any state: `STOCK_ADJUSTMENT`), a purchase order line (or, since slice 12c stage 4, a line of an order's revision, whose new lines become order lines when it is approved: `PURCHASE_ORDER`), a supplier invoice line, a sale line or (since slice 21a, backlog B-008; BR-BIL-005: a contract line's item is a `SERVICIO`) a service contract's line, of any status: `409` with `params.history`, the sources that exist in this order (`STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT`, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`, `CONTRACT_LINE`; the upper modules' through `inventory.api.ProductHistory`, and the contract lines through inventory's own `ContractLineProductHistory`, which asks `partners.api.CustomerContracts.namesProduct`, `partners` sitting below inventory); nothing is saved. The database refuses the same change for the owner too, each module for its own lines (`product_contract_line_tg` for the contract lines). A writer that read the kind before the change and locks the product after it answers `INV_PRODUCT_KIND_CHANGED` (UC-PAY-003 E18, UC-SAL-003 E19): a purchase order reads its products `FOR SHARE`, a sale its services `FOR SHARE`, and `StockEntries` checks the kind of the goods it moves under its `FOR NO KEY UPDATE` |

**E8: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E6; changing the kind to SERVICIO needs `minimum` 0 and no inventory or cost account in the same request (`NOT_ALLOWED_VALUE`) |

**E9: The inventory account is fixed** (at Step 4) `INV_INVENTORY_ACCOUNT_FIXED` (BR-INV-015) (from slice 12b)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The product has a stock movement (its inventory account was fixed at the first one) and the body names another inventory account, or clears it: `409` with `params.accountId`, the fixed account; nothing is saved. Repeating the fixed account is not a change |

**E10: No permission to name accounts** (at Step 3) `AUTH_FORBIDDEN` (BR-INV-015) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E7, with `product.update` |

**E11: The card's fields** (at Step 3 and Step 4) `VALIDATION_FAILED`, `AUTH_FORBIDDEN` (BR-INV-017, BR-SUP-003) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E2, E8 and E9 for the fields of 12a-2; `origin` `null` gives `REQUIRED`; `purchasable` or `consumable` true on a SERVICIO (the kind after the change) gives `NOT_ALLOWED_VALUE`; `purchasable`, `sellable` or `consumable` `null` gives `REQUIRED`. Repeating the stored supplier (even stopped since) is no change and needs nothing |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values (the tiers compared as a set). Answers `200` with the product as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive product keeps its stock and stays in the lists with its state, and cannot be requested in a transfer (UC-INV-009 E3, BR-INV-010) |

**A3: Change of kind** (at Step 1) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | While the product has no history the kind can be switched; to SERVICIO the dialog also sets the minimum to 0 and clears the inventory and cost accounts, which the API requires in the same request (E3, E8: the API refuses, it never clears them itself); clearing an account needs `item_account.update` (E10), so a user without it changes the kind of a product that names neither |

**A4: Change of class** (at Step 1) (revision 12a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product's class changes at any time, with or without stock: its sales and cost accounts and its business line follow the new class's from the next posting; from slice 12b its inventory account does not change when it is fixed (BR-INV-015), so no stock moves between accounts |

**A5: The flags follow the kind** (at Step 4) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A change of kind to SERVICIO sets `purchasable` and `consumable` false in the same update (unlike the minimum and the accounts, A3: turning a flag off needs no other permission and loses nothing); one to PRODUCTO sets `purchasable` true unless the request sends it. The audit event names them |

**A6: The review note** (at Step 1) (revision 12g)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the note the item import left (UC-INV-036), fixes what it says, and clears it (`"reviewNote": null`) or rewrites it (1 to 500 characters, one line, trimmed; `TOO_LONG`, `INVALID_FORMAT` otherwise) |
| 2 | System | Saves it as any other field, audited before and after (BR-INV-033) |

#### API Endpoint

`PATCH /api/v1/products/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "2"`

```json
{ "minimum": 15000, "category": "Granos" }
```

**Sample Response** `200`, `ETag: "3"`: the product with the new minimum and category.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); revision 12a: `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `INV_PRODUCT_HAS_HISTORY` (409), from slice 12b `INV_INVENTORY_ACCOUNT_FIXED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-005-01 | Change on screen | A product of the second demo company | "Editar", change the name and a price, "Guardar" | The notice; the page shows the change | The list shows the new name | e2e |
| TC-INV-005-02 | Change the minimum and the category, audit; the tiers refused (revised 12d) | A product | `{ "minimum": 5000, "category": "Granos" }`; then `{ "category": null }`; then `{ "priceTiers": [...] }` | `200`, `version` +1; `200`; `400 VALIDATION_FAILED` | One `audit_event` `product.update` with before and after of `minimum` and `category`; the category cleared; `UNKNOWN_FIELD` on `priceTiers` | api |
| TC-INV-005-03 | Code refused, kind and name required (meaning changed by revision 12a) | A product | `{ "code": "Z-9" }`; `{ "kind": null }`; `{ "kind": "OTRO" }`; `{ "name": null }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` on `code`; `REQUIRED` on `kind`; `NOT_ALLOWED_VALUE` on `kind`; `REQUIRED` on `name`; the product unchanged | api |
| TC-INV-005-04 | Stale and missing `If-Match` | A product at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Product unchanged; no audit event | api |
| TC-INV-005-05 | Nothing changes | A product at version 1 | `{}`; the stored name again | `200`, `version` 1 | No audit event | api |
| TC-INV-005-07 | The kind changes only without history (revision 12a, stage 2b) | A good and a service with no history; a good with an opening movement; a good with stock and a pending transfer of it; a good another module reports history for (`inventory.api.ProductHistory`, a test bean answering `SALE` and `PURCHASE_ORDER`) | `{ "kind": "SERVICIO" }` on the first good; `{ "kind": "PRODUCTO" }` on the service; `{ "kind": "SERVICIO" }` on each of the others; the stored kind again | `200`, `200`; `409 INV_PRODUCT_HAS_HISTORY` with `history` `[STOCK_MOVEMENT]`, `[STOCK_MOVEMENT, STOCK_TRANSFER]`, `[PURCHASE_ORDER, SALE]`; `200` with `version` unchanged | The audit names `kind` before and after; nothing saved by a refusal; as the owner role the database refuses the kind change of the good with a movement and of the one with a transfer, and a change of the code, and lets the good without history change | api |
| TC-INV-005-06 | Deactivate and the product still lists | A product with stock | `{ "active": false }` | `200`, inactive | Still returned by `GET /products` and its page with its stock; a transfer of it is refused (UC-INV-009 E3); not found for another tenant, no permission `403` with `product.update` | api |
| TC-INV-005-08 | The class changes at any time (revision 12a) | Two classes naming different sales accounts; a product on the first, with stock | The second as `classId`; deactivate it and change the name; the first, deactivated, as `classId`; `null` | `200` with the new class and its sales account as `effective`; `200`; `400 REFERENCE_INACTIVE`; `200` with no class | A product keeps a class deactivated after it chose it; the audit names `classId`; the inventory account's freeze is TC-INV-005-09 (12b) | api |
| TC-INV-005-10 | Accounts on a change (revision 12a) | A good and a service | A sales account as cost; an unknown business line; a valid cost account, then `null`; an inventory account on the service | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED`; `400`; `200` with `source` `PRODUCT`, then `ROLE`; `400 NOT_ALLOWED_VALUE` | | api |
| TC-INV-005-13 | A change to SERVICIO clears nothing itself (revision 12a, stage 2b) | A good with a minimum of 5 000; a good naming an inventory and a cost account; a user with `product.update` only | `{ "kind": "SERVICIO" }` on each; on the second with both accounts `null`, as that user, then as the administrator; on the first with `"minimum": 0` | `400 NOT_ALLOWED_VALUE` on `minimum`; `400 NOT_ALLOWED_VALUE` on `inventoryAccountId` and `costAccountId`; `403` with `params.permission` `item_account.update`; `200`; `200` | The service's effective inventory and cost accounts are empty (UC-INV-002) | api |
| TC-INV-005-14 | Writers check the kind under their lock (revision 12a, stage 2b; UC-PAY-003 E18, UC-SAL-003 E19) | A service, a good, each with no history | In a transaction of the company: `StockEntries.purchaseIn` and `StockEntries.saleOut` naming the service; `Products.shareServices` naming the good; `Products.shareServices` naming the service | `409 INV_PRODUCT_KIND_CHANGED` with `params.product` the service's code twice, then the good's; the last returns | No movement written; the same refusals through the API, with the kind change held while the document waits, are TC-PAY-003-34 and TC-SAL-003-30 | api |
| TC-INV-005-15 | Purchase lines are history (revision 12a, stage 2b; module `purchasing`) | A good on a purchase order line; a good on a supplier invoice line | `{ "kind": "SERVICIO" }` on each | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[PURCHASE_ORDER]`, then `[STOCK_MOVEMENT, SUPPLIER_INVOICE]` | As the owner role the database refuses the kind change of the good on the order line (`product_purchase_history_tg`) | api |
| TC-INV-005-30 | Contract lines are history (slice 21a, backlog B-008; BR-BIL-005) | A service a contract's post names; a service no line names | `{ "kind": "PRODUCTO" }` on each | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[CONTRACT_LINE]`; `200` | The product's `history` is `[CONTRACT_LINE]`; as the owner role the database refuses the kind change (`product_contract_line_tg`) | api |
| TC-INV-005-16 | Sale lines are history (revision 12a, stage 2b; tested in `integrations`, beside the simulated certifier a sale needs) | A service sold once | `{ "kind": "PRODUCTO" }` | `409 INV_PRODUCT_HAS_HISTORY` with `history` `[SALE]` | As the owner role the database refuses it (`product_sale_history_tg`); an unsold service changes | api |
| TC-INV-005-11 | Without `item_account.update` (revision 12a) | A user with `product.update` only | A sales account; a name and a class; the stored (empty) sales account again | `403` with `params.permission` `item_account.update`; `200`; `200` | Repeating a stored value is no change | api |
| TC-INV-005-12 | Change the class on screen (revision 12a, stage 4b) | A class naming 113010101 as inventory; a product with no class | "Editar", the class, "Guardar" | The notice; the page | The inventory account that applies becomes 113010101 "De la clase"; the class's account is emptied again after | e2e |
| TC-INV-005-17 | The kind on screen (revision 12a, stage 4b; A3, E7) | A good naming its own inventory account, with a minimum and no history; a product with stock | "Editar", the kind "Servicio", "Guardar"; then "Editar" on the product with stock | The notice; the product is a service; the second dialog shows the kind fixed, with why | The switch sends the minimum 0 and the inventory account emptied in the same request (the API refuses otherwise); the page shows no inventory account | e2e |
| TC-INV-005-19 | The fixed inventory account on screen (slice 12b) | The demo product E2E-001, with stock, its account fixed on 113010201 | Open its page; "Editar" | "Cuentas que se aplican" shows 113010201 tagged "Fijada"; the dialog's inventory account is disabled with the hint "Fijada por sus movimientos de inventario: ya no cambia.", the cost account still enabled | Read only: nothing is saved | e2e |
| TC-INV-005-09 | The first movement fixes the inventory account, which then does not change (slice 12b) | A class naming 113020101; a product in it, never moved | Name and clear its own account; insert its first movement; change it to another account and to null; send the same account with a cost account; change the class's account; as the owner, change it; a product never moved and one with nothing named, moved | `200` twice; the product's own account is 113020101, `inventoryAccountFixed` true, version up by one; `409 INV_INVENTORY_ACCOUNT_FIXED` with `params.accountId` twice; `200`; the product keeps 113020101; refused (`product_guard`); the first takes an account; the second is fixed on the role's 113010201 | The list carries no flag | api |
| TC-INV-005-18 | The migration fixes the products that already moved on the role's account (slice 12b) | A scratch database at the version before, three companies: the first with its role on 113010201, a moved product, a moved one naming its own 113020101, one never moved and a service; the second with its own role and a moved product; the third with no role and a moved product | Run the migration | The two moved products of the first on its role's account (the own one overwritten), version up by one; the second's on its role's; the rest unchanged; FORCE back on `product`, `stock_movement` and `system_account` | db/CLAUDE.md's backfill test pattern (`InventoryFixedMigrationTest`) | api |
| TC-INV-005-20 | The card's fields on a change (revision 12a-2, stage 1) | A product from before 12a-2 (no origin) naming no supplier; an `ACTIVO` supplier later blocked; a user with `product.update` without `supplier.read` | The supplier and 20 days; the name only after the block; `{ "origin": null }`; `{ "origin": "LOCAL" }` then `null`; the supplier as that user; the stored supplier again as that user; `{ "mainSupplierId": null }` | `200`; `200` keeping the blocked supplier and no origin; `400 REQUIRED`; `200` then `400 REQUIRED`; `403` with `params.permission` `supplier.read`; `200`, no change; `200` | The audit names each change | api |
| TC-INV-005-21 | The flags follow the kind (revision 12a-2, stage 2; A5) | A good with no history, for purchase, consumption on | `{ "kind": "SERVICIO", "minimum": 0 }`; then `{ "kind": "PRODUCTO" }`; a service with `{ "purchasable": true }` | `200` with `purchasable` and `consumable` false; `200` with `purchasable` true; `400 NOT_ALLOWED_VALUE` | As the owner role the database refuses a service made `purchasable` (`product_service_flags_ck`); a service inserted without the flags, or a good made a service, is neither for purchase nor for consumption (`product_service_flags_tg`) | api |
| TC-INV-005-22 | The flag change waits for a document holding the product (revision 12a-2, stage 2; BR-INV-017) | A good for purchase; a transaction of the company holding it `FOR NO KEY UPDATE`, as `ItemAccounts.fixInventory` and `StockEntries.saleOut` do | `{ "purchasable": false }` during the hold; release | The change waits for the lock, then `200` after the holder commits | A document that checked the flag under its lock was right when it committed; the refusals after are TC-PAY-003-38 and TC-SAL-003-33 | api |
| TC-INV-005-24 | Writers check the flags under their lock (revision 12a-2, stage 2; BR-INV-017) | A good with stock, not for sale nor for purchase; a service not for sale | In a transaction of the company: `StockEntries.saleOut` naming the good; `Products.shareServices` naming the service; `ItemAccounts.fixInventory` naming the good | `422 INV_PRODUCT_NOT_FOR_SALE` with `params.product` the good's code, then the service's; `422 INV_PRODUCT_NOT_FOR_PURCHASE` with the good's | No `lineNo` under a lock; no movement written | api |
| TC-INV-005-25 | The migration sets the flags of the products that exist (revision 12a-2, stage 2) | A scratch database at the version before: a good and a service in one company, a service in another | Run the migration | The good for purchase and for sale, version unchanged; both services for sale only, version up by one; FORCE back on `product` | db/CLAUDE.md's backfill test pattern (`InventoryFlagsMigrationTest`) | api |
| TC-INV-005-23 | A product not for sale on screen (revision 12a-2, stage 4) | The product E2E-001 of the second demo company | "Editar", "Disponible para ventas" off, "Guardar"; the sale's product picker ("Nueva factura", the one the counter shares) | The notice; the page no longer says "Ventas"; the picker offers no E2E-001 | Turned on again in `finally` | e2e |
| TC-INV-005-26 | The flags follow the kind on screen (revision 12a-2, stage 4; A5) | A good not for purchase with 30 coverage days; a service, both of the second demo company, with no history | "Editar" the good, the kind to Servicio and back, "Cancelar"; "Editar" the service, the kind to Producto, "Guardar" | The good's switch and days as stored; the service's "Disponible para compras" on; the notice | The page says "Compras, Ventas"; a change of kind sends the flags as shown | e2e |
| TC-INV-005-27 | The presentation changes (slice 12c stage 2; BR-INV-016, A5) | A good in `CAJA` of 24 | Change to `PAQUETE` of 6; to `UNIDAD` without units; to `DOCENA` without units; a good with no history in `CAJA` of 12 changed to SERVICIO with `CAJA`, then without | `200` `PAQUETE`/6; `200` `UNIDAD`/1; `400` `REQUIRED` on `unitsPerPresentation`; `400 NOT_ALLOWED_VALUE` on `purchasePresentation`, then `200` with `UNIDAD`/1 | Each change audited before and after; a line already written keeps its copy (TC-PUR-003-10) | api |
| TC-INV-005-29 | The review note (revision 12g, A6) | A product the import left with a note | `{ "reviewNote": "Unidad revisada" }`; then `{ "reviewNote": null }`; 501 characters; a line break | `200` with the new note; `200` with `null`; `400 TOO_LONG`; `400 INVALID_FORMAT` | The audit names the change before and after | api |
| TC-INV-005-28 | The purchase presentation on screen (slice 12c stage 2; BR-INV-016) | A new good of the second demo company | "Editar", "Presentación de compra" Caja, "Unidades por presentación" 24, "Guardar"; "Editar" again and the kind to Servicio, "Cancelar" | The notice; the page says "Caja de 24 unidades"; with Servicio the presentation's field is gone | "Unidades por presentación" shows only for a presentation other than Unidad | e2e |


**Designed test cases of revision 12a still to build** (they join the table above with their stage):


### UC-INV-006: See the stock of every branch

**Goal:** The user sees how much of each product every branch holds, which are low, and what the inventory is worth.

**Description:** The screen "Existencias": one row per product (kind PRODUCTO), one column per branch, the total and, with `stock_cost.read`, the value at average cost, and the total value of the inventory. The low flag is per branch, on the cell, never on the total (BR-INV-004, c-09 a). A service never appears (BR-INV-003). Quantities and values are read from the stored balances (`stock_balance`, C-003).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Existencias; searches or filters; "Imprimir" |

**Preconditions:** Permission `stock.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-001, BR-INV-003, BR-INV-004, BR-APR-005

**Prototype:** `VISTAS.inventario` L1854 (wrapper L4457). Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a plain COUNT of the matching products (justified: bounded catalogue, as UC-INV-001); quantities and values are **stored** (counter C-003, `db/COUNTERS.md`, registered with the migration `inv_stock`: the row of `stock_balance` per product and branch, written by the movement trigger in the statement that inserts the movement; its reconciliation `stock_balance_drift()` recomputes it from the kardex and runs weekly like C-001). `totalValue` is a SQL SUM over the balances of the matching products (justified: it must follow the filters, which a stored total cannot).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Existencias" |
| 2 | Web | Sends `GET /api/v1/stock` |
| 3 | System | Validates the parameters; reads the company's branches (active ones in code order, and an inactive one that holds stock), the page of products of kind PRODUCTO with their balances, and the sums |
| 4 | System | Answers `200` with `branches`, `items`, `totalValue` and `page` |
| 5 | Web | Shows the table: Código, Producto, one column per branch (a "Bajo" badge on a low cell), Total, Valor; the footer "Valor total del inventario"; "Imprimir" prints it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter (`sort` included: the order is fixed), `branchId` not a UUID, `low` not `true`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: One branch** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `branchId` |
| 2 | System | `branches` holds only that branch (an unknown or another tenant's id gives an empty `branches` and no rows with stock); `quantity` and `value` of a row are that branch's, and `totalValue` is over it |

**A2: Search and low** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` (code, name, barcode, category, accents ignored) and `low=true` |
| 2 | System | Keeps the products that match and, with `low`, the active ones that are low at a branch shown (BR-INV-004; an inactive product is left out so that "Por atender"'s count and this list agree, user 2026-12-09); `totalValue` follows the same filters |

**A3: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `value` of every row and `totalValue` are `null`; the page leaves the column and the footer out |

#### API Endpoint

`GET /api/v1/stock`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `branchId`, `low` (`true`; it leaves out inactive products, user 2026-12-09). Sort: product `code` ascending, fixed (no `sort` parameter), served by the unique `(tenant_id, code)`.

Answer: `branches` `[{ id, code, name, active }]` (every active branch of the company in code order, plus an inactive one that holds stock; only the requested one with `branchId`), `items` `[{ product: { id, code, name, unit, minimum }, cells: [{ branchId, quantity, low }], quantity, value }]` (a branch with no stock record has `quantity` 0 and `low` false; `quantity` is the total of the cells shown; `value` needs `stock_cost.read`), `totalValue` (cents; needs `stock_cost.read`; over every matching product, not only the page) and `page`.

**Sample Response** `200`, shortened to one row

```json
{ "branches": [ { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
                { "id": "…", "code": "0201", "name": "Sucursal Norte", "active": true } ],
  "items": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "minimum": 20000 },
              "cells": [ { "branchId": "…", "quantity": 60000, "low": false }, { "branchId": "…", "quantity": 18000, "low": true } ],
              "quantity": 78000, "value": 16380 } ],
  "totalValue": 16380, "page": { "size": 50, "hasNext": false, "total": 7 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-006-01 | Stock on screen | The seeded demo stock of the first company (since slice 12g also the catalogue of seed 140, at no stock) | Open "Existencias"; search a demo product, then the service's code; "Imprimir" | The matrix, the totals and the footer; the search leaves the matching rows | A low cell shows "Bajo"; no service row | e2e |
| TC-INV-006-02 | Matrix, totals and `totalValue` | Two products at three branches, one branch inactive with stock, one service | `GET /stock`; `branchId` of one branch; `sort=code`; `foo=1` | `200`; the cells for every branch (0 where no record); only that branch's column; `400 QUERY_PARAM_INVALID` for the last two | `branches` in code order including the inactive one that holds stock; `quantity` is the sum of the cells; `totalValue` equals the sum of the values; the service is absent; product code order | api |
| TC-INV-006-03 | Low per branch, not on the total | A product with minimum 20 000: 18 000 at one branch, 60 000 at another (total 78 000) | `GET /stock`; `low=true` | The first cell low, the second not | No flag on the total (c-09); with a minimum of 0 never low; a branch with no record is not low; `low=true` keeps the row | api |
| TC-INV-006-04 | Value hidden without `stock_cost.read` | A caller with `stock.read` only | `GET /stock` | `200` | `value` and `totalValue` are `null`; quantities present | api |
| TC-INV-006-05 | Tenant isolation | Stock in tenants A and B | `GET /stock` as a user of B | Only B's products, branches and totals | A's codes and values do not show | api |
| TC-INV-006-06 | The low list leaves out an inactive product | Two products low at a branch, one then deactivated | `GET /stock?low=true`; then `GET /stock` | `200` | Only the active one with `low=true`; both without it (BR-INV-004, user 2026-12-09) | api |

### UC-INV-007: See the inventory book at a date

**Goal:** The accountant sees what the company held, valued, at a cut date, as the commercial book of inventories.

**Description:** For a cut date, the last balance of each product and branch that has a non-zero quantity or value (BR-INV-008): the last movement with `movement_date` on or before the date, taking the highest sequence (BR-INV-009). From increment 6c-1 the movements of supplier invoices (`COMPRA`, `ANULACION_COMPRA`) count like any other, at their stock date, the recording's (BR-INV-011): an invoice recorded in the month after its date is in the book of the month of recording, while its entry is in the invoice's month (tested by TC-PAY-003-27, whose test lives in `reporting`). **7b-1** (designed with UC-SAL, built with it): a sale's `VENTA` and its `ANULACION_VENTA` count the same way, at the issue's and the void's business dates (BR-INV-013; tested by TC-SAL-003-26 in `reporting`). The book lists balances, not movements, so it names no kind or document; the kardex does (UC-INV-003). Rows by product code, then branch code, with the quantity, the average cost and the value at the cut, and the total value. The same endpoint with `Accept: text/csv` answers a file; the web prints the screen through its print layout.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Libro de Inventarios; picks the cut date and filters; "Imprimir" or "Descargar CSV" |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-INV-008, BR-INV-009, BR-APR-005

**Prototype:** `ledgerInventoryBook` L2897, `ledgerRenderInventoryBook` L2898. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT of the matching rows of the same query (justified: at most the products times the branches, hundreds to a few thousand rows, read when a person opens the book); `totalValue` is a SQL SUM over all matching rows, not only the page (justified: a stored total cannot follow a cut date).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de Inventarios"; the cut date is today; may pick a date, a branch, search a product |
| 2 | Web | Sends `GET /api/v1/inventory-book?date=…` |
| 3 | System | Validates the parameters; for each product and branch finds the last movement with `movement_date` on or before the date (highest sequence), keeps those with a non-zero `balance_quantity` or `balance_value`, orders them, one page plus one row, the count and the sum |
| 4 | System | Answers `200` with the rows, `totalValue` and `page` |
| 5 | Web | Shows the table (Código, Producto, Sucursal, Cantidad, Costo promedio, Valor) and the footer "Valor total"; an empty answer shows "Sin existencias" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `report.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` missing, not a `YYYY-MM-DD` date or after today (Guatemala), `branchId` not a UUID, `q` over 50 characters, an unknown parameter (`sort` included: the order is fixed): `400 QUERY_PARAM_INVALID` with `params.param`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A branch and a search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `branchId` and `q` |
| 2 | System | Keeps the rows of that branch and the products whose code or name contain `q`, ignoring case and accents; `totalValue` follows the same filters |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same request with `Accept: text/csv` |
| 2 | System | Answers every matching row as a file `libro-de-inventarios-<date>.csv`, as the CSV of `UseCase-FIN.md`, "Common to every report" (UTF-8 with a byte order mark, amounts as decimal text with two decimals, quantities with three, ISO dates, apostrophe before a formula start), headers in Spanish, a final row with the total value; writes the `audit_event` `report.export` with the report's name and its parameters. The rows are at most the products times the branches, so there is no row cap and no new error code |

#### API Endpoint

`GET /api/v1/inventory-book`: synchronous. **Offset pagination** (`page`, `size` up to 200; ignored by the CSV). Parameters: `date` (required), `branchId`, `q` (at most 50 characters). Sort: product `code`, then branch `code`, fixed (no `sort` parameter). The last movement per product and branch at the cut is one backward probe per stock record of `stock_movement (tenant_id, product_id, branch_id, movement_date, sequence)`; the count and the total are one aggregate. Measured (db-reviewer, 2026-11-21, 17 928 pairs and 982 204 movements, warm): the first page 0.43 ms, a deep page 26 ms, the count and total 41 to 88 ms, over the 60 ms budget at that size: accepted for a report that is read a few times a month, recorded here. The endpoint is served by the `reporting` module with the other books (it reads the inventory's tables as they read the ledger's); the use case stays INV.

The answer also carries `branches` `[{ id, code, name, active }]`: every branch that has held stock, in code order, the branch filter's choices (so a reader of the book needs neither `stock.read` nor `dimension.read`). Item: `productId`, `productCode`, `productName`, `unit`, `branch` `{ id, code, name, active }`, `quantity` (thousandths), `averageCost` (cents per unit, the value over the quantity rounded half up; 0 when the quantity is 0), `value` (cents). The book is a report: its permission is `report.read` and it shows cost and value to everyone who may read it, as the other books do.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "productId": "…", "productCode": "AB-001", "productName": "Agua pura 600 ml", "unit": "unidad",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "quantity": 60000, "averageCost": 210, "value": 12600 } ],
  "totalValue": 12600, "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-007-01 | Book on screen with print and CSV | The seeded demo stock of the first company, accountant profile | Open "Libro de Inventarios", pick a branch, "Imprimir", "Descargar CSV" | The table and the footer; the print layout; a file | The empty state "Sin existencias" for a date before the opening stock | e2e |
| TC-INV-007-02 | The cut date returns the balance at that date | Movements of a product on three dates | `date` before the first, on the first, between, after the last | Nothing; the first balance; the balance after the movement before the date; the last balance | Two movements on one date: the highest sequence counts (BR-INV-009) | api |
| TC-INV-007-03 | Zero rows skipped, filters, `totalValue` | A product emptied to zero at a branch; two products at two branches | `date` today; `branchId`; `q`; `sort=code` | The emptied row is absent; the filtered rows; `400 QUERY_PARAM_INVALID` for `sort` | `totalValue` is the sum of the values of all matching rows with `size=1`; rows by product code then branch code | api |
| TC-INV-007-04 | CSV | A product whose name starts with `=` | `Accept: text/csv` | A file `libro-de-inventarios-<date>.csv` | Byte order mark; header row in Spanish; quantities and amounts as decimal text; the name prefixed with an apostrophe; a total row; one `report.export` audit event with the parameters | api |
| TC-INV-007-05 | Date required and not in the future | none | No `date`; `date=2999-01-01`; `date=21/11/2026`; `branchId=abc`; `size=201` | `400 QUERY_PARAM_INVALID` three times and for `branchId`; `400 PAGE_SIZE_INVALID` | `params.param` names the parameter | api |
| TC-INV-007-06 | No permission | A user without `report.read` | `GET /inventory-book?date=…` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |

### UC-INV-008: List stock transfers

**Goal:** The user follows the transfers of stock between branches and finds those waiting for authorisation.

**Description:** Returns the company's transfers, newest first by default, with their state, who requested them, who decided and why. The screen "Traslados" shows the table with "Autorizar" and "Rechazar" on a pending row for a user with `stock_transfer.approve` (disabled with the reason "Usted solicitó este traslado" when the user requested it).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Traslados; searches or filters |

**Preconditions:** Permission `stock_transfer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-005, BR-APR-005

**Prototype:** `VISTAS.traspasos` L2699. Deliberate differences: rows of "Prototype parity".

**Counts:** plain COUNT under the filters (justified: a company's transfers are a few hundred a year, filtered by the tenant's indexes, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, number)`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Traslados" |
| 2 | Web | Sends `GET /api/v1/stock-transfers` |
| 3 | System | Validates the parameters; reads the tenant's transfers with the filters, ordered, one page plus one row, the count, the branches, products and people |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Folio, Fecha, Trayecto, Producto, Cantidad, Estado, Solicitó, Valor); the row actions follow the status and the user's permission |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the three, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search and status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` and one or more `status` (repeated) |
| 2 | System | Keeps the transfers whose number or product code or name contain `q`, ignoring case and accents, and those in any of the statuses |

#### API Endpoint

`GET /api/v1/stock-transfers`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `q` (at most 50 characters), `status` (repeatable). Sortable fields: `number`, `requestedOn`; default `number` descending, the id last (`number` is unique per tenant, `(tenant_id, number)`; `requestedOn` by `(tenant_id, requested_on, id)`, migration `inv_sort_indexes`).

Item: `id`, `number`, `requestedOn`, `origin` `{ id, code, name, active }`, `destination`, `product` `{ id, code, name, unit }`, `quantity`, `status`, `value` (cents; `null` without `stock_cost.read` and while pending), `requestedBy` `{ id, name }`, `decidedBy` `{ id, name }` (null while pending), `decidedAt`, `rejectionReason` (null unless rejected), `completedOn`, `version`, `createdAt`, `updatedAt` (the screen tells the requester, who may not act, by `requestedBy.id`).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000t01", "number": "TRA-2026-000001", "requestedOn": "2026-11-21",
               "origin": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "destination": { "id": "…", "code": "0201", "name": "Sucursal Norte", "active": true },
               "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad" },
               "quantity": 6000, "status": "PENDIENTE", "value": null,
               "requestedBy": { "id": "…", "name": "Compras Demo" }, "decidedBy": null, "decidedAt": null, "rejectionReason": null,
               "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-008-01 | List on screen | The seeded pending transfer requested by the purchasing assistant | Open "Traslados" as the logistics manager and as the purchasing assistant | The row with "Pendiente"; the logistics manager sees "Autorizar" and "Rechazar" | The assistant (no `stock_transfer.approve`) sees neither | e2e |
| TC-INV-008-02 | Filters, sort and invalid parameters | Transfers in the three statuses, two with the same date | `status=PENDIENTE`; `status=COMPLETADO&status=RECHAZADO`; `q` by number and by product; none; `sort=requestedOn`; `sort=-requestedOn`; `sort=value`; `status=X`; `size=201` | The matching rows; number descending by default; the date order with the id as tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `400 PAGE_SIZE_INVALID` | `value` is `null` for a pending one and without `stock_cost.read`; `decidedBy` and `rejectionReason` filled for the decided ones | api |
| TC-INV-008-03 | Tenant isolation and no permission | Transfers in tenants A and B; a user without `stock_transfer.read` | `GET /stock-transfers` as a user of B; as the user without the permission | Only B's; `403 AUTH_FORBIDDEN` with `params.permission` `stock_transfer.read` | A's numbers do not show | api |

### UC-INV-009: Request a stock transfer

**Goal:** The purchasing assistant asks for stock of one product to move from one branch to another.

**Description:** Creates the transfer in `PENDIENTE` with the next `TRA` number and opens its approval round with the requester as submitter. The request checks the origin's current stock; the stock does not move and is not reserved until the transfer is authorised (UC-INV-010), which checks again (BR-INV-002). One product per transfer. A service cannot be transferred (BR-INV-003) and an inactive product cannot (BR-INV-010).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo traslado" on the transfers screen, fills the dialog, "Solicitar" |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.create`.

**Postconditions (Success):** A transfer in `PENDIENTE` with its number and its round `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `stock_transfer.create` with the number, the branches, the product and the quantity. No movement.

**Rules:** BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-010, BR-NUM-002, BR-APR-005

**Prototype:** `transferAdd` L2700, the modal of `VISTAS.traspasos` L2699-2701. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo traslado": origin, destination, product (kind PRODUCTO, active), quantity; the dialog shows the origin's current stock of the product; clicks "Solicitar" |
| 2 | Web | Sends `POST /api/v1/stock-transfers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the branches differ); checks that the branches are active branches of the company and the product an active PRODUCTO, reading them shared |
| 4 | System | In one transaction: reads the origin's balance of the product; refuses when it is below the quantity; takes the next `TRA` number for the year of today in Guatemala; inserts the transfer `PENDIENTE` with its round (`Approvals.submit`, the requester as submitter); inserts the `audit_event` `stock_transfer.create` |
| 5 | System | Answers `201` with the transfer, `Location` and `ETag` |
| 6 | Web | Closes the dialog and shows "Se solicitó el traslado." with its number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.create` |
| 2 | Web | A user without it sees no "Nuevo traslado" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`originBranchId`, `destinationBranchId`, `productId`, `quantity`), `INVALID_FORMAT` (an id that is not a UUID), `OUT_OF_RANGE` (`quantity` not above 0 or above 999 999 999 999), `UNKNOWN_FIELD` (`status`, `number` or an unknown field), `NOT_ALLOWED_VALUE` on `destinationBranchId` when it equals the origin (the prototype's "Origen y destino deben ser distintos") |
| 2 | Web | Shows each error under its field |

**E3: A reference cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-INV-003, BR-INV-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a product or a branch of the company: `REFERENCE_NOT_FOUND`; a product of kind SERVICIO (BR-INV-003): `REFERENCE_NOT_ALLOWED` on `productId`; an inactive product (BR-INV-010) or an inactive branch: `REFERENCE_INACTIVE` |

**E4: Not enough stock at the origin** (at Step 4) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The origin's balance (0 when the product never moved there) is below `quantity`. Answers `422` with `params.product` (the code), `params.branch` (the origin's code), `params.available`, `params.requested`; nothing is saved and no number is taken |
| 2 | Web | Shows the available quantity next to the field |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E4: no key `400`, the same key and body the stored `201`, another body `422`, while running `409` |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `TRA` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-transfers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: `originBranchId`, `destinationBranchId`, `productId`, `quantity` (thousandths, above 0 and at most 999 999 999 999).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "originBranchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "destinationBranchId": "0193c1a0-2b00-7a10-8c01-000000000b02",
  "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 6000 }
```

**Sample Response** `201`, `Location: /api/v1/stock-transfers/{id}`, `ETag: "1"`: the transfer of UC-INV-008's shape with `number` `TRA-2026-000001`, `status` `PENDIENTE`, `value` `null`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>" }`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_INSUFFICIENT_STOCK` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-009-01 | Request on screen | The purchasing assistant of the second demo company; a product with stock at two branches | "Nuevo traslado", pick origin, destination, product, quantity, "Solicitar" | The notice with the number; the row "Pendiente" | The dialog showed the origin's stock | e2e |
| TC-INV-009-02 | Request opens a round, number, audit | A product with 60 000 at the origin | The sample request | `201`, `Location`, `ETag: "1"` | Number `TRA-<year>-000001` for a new company; status `PENDIENTE`; round 1 `OPEN` with one `SUBMIT` by the caller; one `audit_event` `stock_transfer.create` with number, branches, product and quantity; no `stock_movement`; the balance unchanged | api |
| TC-INV-009-03 | Same branch, service, inactive, unknown references | A SERVICIO, an inactive product, an inactive branch | Origin equal to destination; the service; the inactive product; the inactive branch as origin and as destination; random ids; `"status": "COMPLETADO"`; `quantity` 0 | `400 VALIDATION_FAILED` for each | `NOT_ALLOWED_VALUE` on `destinationBranchId`; `REFERENCE_NOT_ALLOWED` on `productId`; `REFERENCE_INACTIVE`; `REFERENCE_NOT_FOUND`; `UNKNOWN_FIELD`; `OUT_OF_RANGE`; no number taken | api |
| TC-INV-009-04 | Insufficient stock at the origin | A product with 6 000 at the origin; another with no record there | `quantity` 6 001; the other product | `422 INV_INSUFFICIENT_STOCK` each | `params.product`, `params.branch`, `params.available` (6 000, then 0), `params.requested`; no transfer, no number taken; exactly 6 000 succeeds | api |
| TC-INV-009-05 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one transfer; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-INV-009-06 | No permission | A user with `stock_transfer.read` only | `POST /stock-transfers` | `403 AUTH_FORBIDDEN` | `params.permission` is `stock_transfer.create` | api |

### UC-INV-010: Authorise a stock transfer

**Goal:** The logistics manager authorises a requested transfer, and the stock moves.

**Description:** Moves a transfer from `PENDIENTE` to `COMPLETADO` when the authoriser is neither its requester nor anyone who changed it (BR-APR-002; ADR-0017 as amended 2026-11-21: a transfer has one step, approval, straight after the submission). In one transaction the stock goes out of the origin at its average cost and comes into the destination at that value (BR-INV-001, BR-INV-005): a `TRASPASO_SALIDA` at the origin whose value the trigger computes, a `TRASPASO_ENTRADA` at the destination with that value, both dated the Guatemala business date of the authorisation and carrying the transfer's number. The stock is checked again (BR-INV-002); if it is no longer enough nothing changes. The product or a branch that became inactive since the request does not stop it: the request was valid (the simplest rule; BR-INV-010 only bars new requests).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Autorizar" on a pending row, confirms |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.approve`; the transfer is `PENDIENTE`.

**Postconditions (Success):** Transfer `COMPLETADO` with `value` and `completed_on`; the round `APPROVED` with the `APPROVE` step by the authoriser; two movements (`TRASPASO_SALIDA` at the origin, `TRASPASO_ENTRADA` at the destination) and both balances updated; `version` one higher; an `audit_event` `stock_transfer.approve` (WARNING, the prototype's ALERTA) with the number, the branches, the product, the quantity and the value.

**Rules:** BR-INV-001, BR-INV-002, BR-INV-003, BR-INV-005, BR-INV-009, BR-APR-002, BR-APR-005

**Prototype:** `transferApprove` L2701, `moverInventario` L846-868. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Autorizar"; a confirmation shows the product, the quantity and the branches; confirms |
| 2 | Web | Sends `POST /api/v1/stock-transfers/{id}/approve` with `If-Match` |
| 3 | System | Locks the transfer where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002) |
| 5 | System | Locks the product `FOR NO KEY UPDATE`; inserts the `TRASPASO_SALIDA` at the origin (the trigger checks BR-INV-002 and BR-INV-003, computes `value_out` by BR-INV-001 and updates the balance) with `RETURNING value_out`; inserts the `TRASPASO_ENTRADA` at the destination with `value_in` = that value, both dated today in Guatemala (BR-INV-009) |
| 6 | System | Sets `COMPLETADO`, `value` and `completed_on`; inserts the `audit_event` |
| 7 | System | Answers `200` with the transfer and the new `ETag` |
| 8 | Web | Shows "Se autorizó el traslado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.approve` |

**E2: Wrong status** (at Step 3) `INV_TRANSFER_STATUS_INVALID` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer is not `PENDIENTE` (already completed or rejected). Answers `409` with `params.status`; nothing changes |
| 2 | Web | Reloads the list |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The authoriser submitted the round (or edited the transfer during it; a transfer has no edit, so the role is `SUBMITTER`): `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The administrator who requested a transfer is refused too |
| 2 | Web | "Autorizar" was already disabled with the reason; the answer is shown if it was not |

**E4: Not enough stock** (at Step 5) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The origin's balance is now below the quantity (another movement took it since the request). Answers `422` with `params.product`, `params.branch`, `params.available`, `params.requested`; the transaction rolls back: no step, no movement, the transfer still `PENDIENTE` |
| 2 | Web | Says the stock is not enough; the logistics manager can reject the request (UC-INV-011) or wait for stock |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for an unknown id, another tenant's, or not a UUID |
| 2 | Web | On `412` reloads the list and asks again |

**E6: Waited too long for a lock** (at Step 5) [api] `SERVICE_UNAVAILABLE` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer holds the product or a balance past the lock timeout: nothing is saved, `503` with `Retry-After: 1`. The lock order of "Entities" means two transfers never deadlock |

#### Alternative Flows

**A1: The database refuses a movement** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A movement that overdraws (BR-INV-002), is dated before the last one of its product and branch (BR-INV-009; the authorisation's date is today and no movement is dated later, so the application never causes it), or moves a service (BR-INV-003) is refused by the trigger whoever sends it, the application included; an `UPDATE` or `DELETE` of a movement and a direct write to `stock_balance` are refused by the grants and the trigger. TC-INV-010-06 breaks each one as the owner role |

**A2: Product or branch inactive since the request** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Carries on: the request was valid, and refusing now would leave a pending request that nobody can finish. The logistics manager may reject it instead |

#### API Endpoint

`POST /api/v1/stock-transfers/{id}/approve`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds the transfer `COMPLETADO` and answers `409 INV_TRANSFER_STATUS_INVALID`).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the transfer of UC-INV-008's shape with `status` `COMPLETADO`, `value` 1260 (cents; `null` without `stock_cost.read`), `decidedBy` the caller, `decidedAt`, `round` `{ "number": 1, "status": "APPROVED", "submittedBy": "<the requester>" }`.

**Error codes:** `INV_TRANSFER_STATUS_INVALID` (409), `INV_INSUFFICIENT_STOCK` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-010-01 | Authorise on screen | In the second demo company, a transfer the spec requests as the purchasing assistant | The logistics manager opens "Traslados", "Autorizar", confirms | The notice; the row "Completado" | The origin's stock fell and the destination's rose on "Existencias"; in `finally` a reverse transfer (requested by the assistant, authorised by the manager) puts the stock back | e2e |
| TC-INV-010-02 | Moves stock at average cost | A product with 60 000 at value 12 600 at the origin and 18 000 at value 3 780 at the destination; a pending transfer of 6 000 requested by A | B (`stock_transfer.approve`) approves | `200`, `COMPLETADO`, `version` +1 | A `TRASPASO_SALIDA` with `valueOut` 1 260 and a `TRASPASO_ENTRADA` with `valueIn` 1 260, dated today, carrying the number; balances 54 000 / 11 340 and 24 000 / 5 040; `value` 1 260; round `APPROVED` with SUBMIT by A and APPROVE by B; one `audit_event` `stock_transfer.approve` WARNING; a transfer of the whole stock takes the whole value (rounding remainder included) | api |
| TC-INV-010-03 | Requester cannot authorise | A transfer requested by the administrator; one requested by A | The administrator approves; A approves | `422 APR_SEGREGATION_OF_DUTIES` each, `params.step` `APPROVE`, `params.role` `SUBMITTER` | Nothing changed: still `PENDIENTE`, no movement, round `OPEN` | api |
| TC-INV-010-04 | Insufficient stock at authorisation | A pending transfer of 6 000; the origin's stock then reduced to 5 000 by a movement written as the owner role | B approves | `422 INV_INSUFFICIENT_STOCK` | `params.available` 5 000, `params.requested` 6 000; transfer still `PENDIENTE`, round `OPEN`, no step, no movement | api |
| TC-INV-010-05 | Wrong status, stale and missing version, not found, no permission | A completed transfer; a rejected one; a pending one at version 1 | Approve each of the first two; `If-Match: "0"`; no header; another tenant's id; as a user without `stock_transfer.approve` | `409 INV_TRANSFER_STATUS_INVALID` with `params.status` twice; `412` with `params.current`; `428`; `404`; `403` with `stock_transfer.approve` | Nothing changed | api |
| TC-INV-010-06 | The database keeps the stock | As the owner role | Insert a movement that overdraws; one dated before the last of its balance; one for a SERVICIO; `UPDATE` and `DELETE` a movement; write `stock_balance` directly as the application role; change a transfer's quantity; move a transfer to `COMPLETADO` with no `APPROVED` round | The database refuses each | BR-INV-001, BR-INV-002, BR-INV-003 and BR-INV-009 hold without the application; the balance of a valid movement matches the kardex | api |
| TC-INV-010-07 | Two opposite transfers at once | A product at two branches, a pending transfer each way | Both approved at the same time by B | Both `200` (or one waits and then completes); no deadlock | Both `COMPLETADO`; the balances equal the sum of the movements; each kardex has consecutive sequences | api |
| TC-INV-010-08 | The step count of ADR-0017 | As the owner role | An `APPROVE` step on a `SUPPLIER` round with no `VALIDATE`; a `VALIDATE` step on a `STOCK_TRANSFER` round; an `APPROVE` on a `STOCK_TRANSFER` round by its submitter | The database refuses each | A supplier round can never be one-step even after the amendment; a transfer round refuses `VALIDATE`; the submitter cannot approve (BR-APR-002) | api |

### UC-INV-011: Reject a stock transfer

**Goal:** The logistics manager turns down a requested transfer, with the reason.

**Description:** Moves a transfer from `PENDIENTE` to `RECHAZADO` with a reason (1 to 500 characters) when the person is not the requester (BR-APR-002). The round closes as `REJECTED`; no stock moves. The requester asks again with a new request.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Rechazar" on a pending row, writes the reason, confirms |

**Preconditions:** Permissions `stock_transfer.read` and `stock_transfer.approve`; the transfer is `PENDIENTE`.

**Postconditions (Success):** Transfer `RECHAZADO`; the round `REJECTED` with the `REJECT` step and its reason; `version` one higher; an `audit_event` `stock_transfer.reject` (WARNING) with the number and the reason. The stock is unchanged.

**Rules:** BR-INV-005, BR-APR-002, BR-APR-005

**Prototype:** none: the prototype has no way to reject a transfer. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; a dialog asks for the reason; confirms |
| 2 | Web | Sends `POST /api/v1/stock-transfers/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the transfer where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | In one transaction: adds the `REJECT` step with the reason (`Approvals.reject`, which applies BR-APR-002), sets `RECHAZADO`, inserts the `audit_event` |
| 5 | System | Answers `200` with the transfer and the new `ETag` |
| 6 | Web | Shows "Se rechazó el traslado." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_transfer.approve` |

**E2: Reason missing or too long** (at Step 3) `VALIDATION_FAILED` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on `reason` when absent, `null` or blank; `TOO_LONG` over 500 characters; `UNKNOWN_FIELD` for any other field |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`; nothing changes |

**E4: Wrong status** (at Step 3) `INV_TRANSFER_STATUS_INVALID` (BR-INV-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The transfer is not `PENDIENTE`. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-transfers/{id}/reject`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: `reason` (1 to 500 characters).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "La sucursal de destino ya recibió ese producto esta semana." }
```

**Sample Response** `200`, `ETag: "2"`: the transfer with `status` `RECHAZADO`, `rejectionReason` the reason, `decidedBy` the caller, `round` `{ "number": 1, "status": "REJECTED", "submittedBy": "<the requester>" }`.

**Error codes:** `INV_TRANSFER_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-011-01 | Reject on screen | In the second demo company, a transfer the spec requests as the purchasing assistant (the first company's seeded one is only read) | The logistics manager clicks "Rechazar", writes a reason, confirms | The notice; the row "Rechazado" with the reason | The row has no "Autorizar" or "Rechazar" any more | e2e |
| TC-INV-011-02 | Reject with a reason | A pending transfer requested by A | B rejects with a reason | `200`, `RECHAZADO`, `version` +1 | Round `REJECTED` with the reason on its `REJECT` step; one `audit_event` `stock_transfer.reject` WARNING with the reason; no movement, the balances unchanged | api |
| TC-INV-011-03 | Requester cannot, reason required, wrong status | A transfer requested by A; a completed one | A rejects; B rejects with no reason, a blank one and 501 characters; B rejects the completed one; `If-Match: "0"`; another tenant's id; as a user without `stock_transfer.approve` | `422 APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`; `400 VALIDATION_FAILED` with `REQUIRED` and `TOO_LONG`; `409 INV_TRANSFER_STATUS_INVALID`; `412`; `404`; `403` with `stock_transfer.approve` | The pending transfer unchanged after each refusal | api |

### UC-INV-012: List the item catalogue

**Goal:** Anyone who reads products sees the company's classes, families and subfamilies with the accounts each names and the accounts that apply.

**Description:** Lists the nodes of the catalogue, flat, in tree order, with the number of products that sit on each and the effective accounts after the inheritance of BR-INV-015. The screen builds the tree from `parentId`.

| Field | Value |
|---|---|
| Primary Actor | Any user with `product.read` |
| Trigger | Opens "Clases y familias" under the inventory menu, or a class picker |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None; a read.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** `INV60.categories()` (`astra-inv60-js` L13424): a read-only modal of the fixed classes and their families. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Clases y familias" |
| 2 | Web | Sends `GET /api/v1/item-classes` (all pages, 200 at a time) |
| 3 | System | Validates the parameters |
| 4 | System | Reads the nodes under the filters in `path` order, with each node's own accounts and business line, the effective ones (its own, else its nearest ancestor's, else, for an account, the system role's) and the counts of children and products |
| 5 | System | Answers `200` with `items` and `page` |
| 6 | Web | Shows the tree with each node's code, name, state, effective accounts and product count |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `level` outside 1 to 3, a `parentId` or `active` that is not a UUID or a boolean, a `q` over 50 characters, an unknown sort field or a page size over 200: `400` with the code and the parameter |

#### Alternative Flows

**A1: A node's effective accounts** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `effective.inventoryAccount` (and the sales and cost accounts) is the node's own with `source` `NODE`, else its nearest ancestor's with `source` `ANCESTOR`, else the system role's with `source` `ROLE`; `null` when nothing names one. The business line has no role: `null` |

#### API Endpoint

`GET /api/v1/item-classes`: synchronous. **Offset pagination** (`page`, `size` up to 200; a catalogue has tens to a few hundred nodes and the screen loads all of them). Filter whitelist: `q` (at most 50 characters, on code or name, accents ignored), `level` (1 to 3, repeatable), `parentId` (a UUID: the children of that node), `active` (`true` or `false`). Sortable fields: `path`, `name`; default `path` ascending, the id last. `path` is served by the unique `(tenant_id, path)`.

Item (`ItemClassResponse`): `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`, `code`, `name`, `level`, `parentId`, `path`, `active`; `inventoryAccount`, `salesAccount`, `costAccount` (each `{ id, code, name }` or `null`, the node's own), `businessLine` (`{ id, code, name }` or `null`); `effective` (`inventoryAccount`, `salesAccount`, `costAccount` with their `source`, and `businessLine`); `childCount` (active children) and `productCount` (the products on the node itself).

**Counts:** plain COUNT per listed node, two correlated subqueries: `childCount` over `item_class (tenant_id, parent_id)` and `productCount` over `product (tenant_id, class_id)` (justified: a catalogue of tens to a few hundred nodes read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5; measured by the db-reviewer 2026-12-01: 2.0 ms for a page of 201 nodes among 322 nodes and 5,000 products, 3.9k buffer hits). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000c01", "code": "BEB", "name": "Bebidas", "level": 2, "parentId": "0193c1a0-2b00-7a10-8c01-000000000c00",
      "path": "AB/BEB", "active": true, "inventoryAccount": null, "salesAccount": null, "costAccount": null, "businessLine": null,
      "effective": { "inventoryAccount": { "id": "…", "code": "113010201", "name": "Inventario de Abarrotes", "source": "ANCESTOR" },
                     "salesAccount": { "id": "…", "code": "411010101", "name": "Ventas", "source": "ROLE" },
                     "costAccount": { "id": "…", "code": "511010101", "name": "Costo de ventas", "source": "ROLE" }, "businessLine": null },
      "childCount": 0, "productCount": 12, "version": 1, "…": "the other fields" }
  ],
  "page": { "size": 200, "hasNext": false, "total": 9 }
}
```

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** each node also carries `branchSalesAccounts`, `[{ branch: { id, code, name }, salesAccount: { id, code, name } }]` by branch code (empty when it names none), read for the page in one statement by `item_class_branch_account`'s primary key. `effective.salesAccount` stays the node's own resolution without a branch; the branch accounts are shown beside it ("Cuentas de venta por sucursal").

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-012-01 | The tree on screen | The first demo company with the demo catalogue (only read there; since slice 12g its families also hold the subfamilies and goods of seed 140, so a family's count is a number of items, not a fixed one) | Open "Clases y familias" | The classes with their families, product counts and effective accounts | A family sits under its class and inherits its accounts ("Heredada"); an inactive node shows its state | e2e |
| TC-INV-012-02 | Shape and effective accounts | A class with an inventory account, a family under it with none, a subfamily with its own sales account | `GET /item-classes` | `200` | The family's effective inventory account is the class's with `source` `ANCESTOR`; the subfamily's sales account `NODE`; a cost account nobody names is the role's with `ROLE`; `productCount` and `childCount` are right | api |
| TC-INV-012-03 | Default order and a tie | Two classes whose names tie | No `sort` | `200` | `path` ascending, a class before its families; the tie broken by the id | api |
| TC-INV-012-04 | Invalid sort field and parameters | none | `sort=color`; `level=4`; `size=500`; `parentId=x` | `400 SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID` | Each names its parameter | api |
| TC-INV-012-05 | Filters | A catalogue with inactive nodes | `active=false`; `level=2`; `parentId`; `q=beb` | `200` | Each filter narrows as stated | api |
| TC-INV-012-06 | No permission, tenant isolation | A user without `product.read`; a node of another company | `GET /item-classes`; `?parentId=<another tenant's id>` | `403`; `200` with no items | `params.permission` is `product.read`; nothing of the other company is listed | api |

### UC-INV-013: Create a class, family or subfamily

**Goal:** The logistics manager adds a node to the item catalogue, with the accounts items under it will use.

**Description:** Creates a node under a parent (a class has none). Its code, parent and level never change (BR-INV-014). Naming an inventory, sales or cost account or a default business line also needs `item_account.update` (BR-INV-015).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Nuevo" on "Clases y familias", fills the dialog, "Crear" |

**Preconditions:** Permissions `product.read` and `item_class.create` (and `item_account.update` to name accounts).

**Postconditions (Success):** A node; an `audit_event` `item_class.create` with the code, name, level, parent and the accounts and business line named.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** none: V136's classes are a constant. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo": code, name, the parent (empty for a class) and, if allowed, the accounts and the business line; clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/item-classes` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, formats; unknown fields refused) |
| 4 | System | Locks the parent `FOR SHARE`: it exists, is active and is not a subfamily; the code is not used by another child of the parent (a class: by another class) |
| 5 | System | Checks each account and the business line under BR-INV-015, and that the caller holds `item_account.update` when any is named |
| 6 | System | In one transaction: inserts the node (the database sets its level and `path`) and the `audit_event` `item_class.create` |
| 7 | System | Answers `201` with the node, `Location` and `ETag` |
| 8 | Web | Closes the dialog, shows "Se creó la clase." (or family, subfamily) and selects the node |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `item_class.create` |
| 2 | Web | A user without it sees no "Nuevo" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`code`, `name`), `TOO_LONG`, `INVALID_FORMAT` (`code` not matching `^[A-Z0-9]{1,6}$`), `UNKNOWN_FIELD` (`level`, `path`, `active`, `id`, any other) |

**E3: Code already used among siblings** (at Step 4) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another child of the same parent (another class, for a class) has the code, active or not: `NOT_UNIQUE` on `code`. Two requests at once: the unique `(tenant_id, path)` refuses the second the same way |

**E4: Parent not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `parentId` is not a node of the company (or another tenant's): `REFERENCE_NOT_FOUND`; the node is inactive: `REFERENCE_INACTIVE`; the node is a subfamily: `NOT_ALLOWED_VALUE` (a catalogue has three levels). All on `parentId` |

**E5: Account or business line not allowed** (at Step 5) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E6, for the three accounts and the business line of the node (a node has no kind, so `NOT_ALLOWED_VALUE` for a SERVICIO does not apply). Nothing is saved. Since slice 12a stage 3 the database refuses a controlled account (`OTHER_ROLE`, `BANK_ACCOUNT`, `SUBLEDGER_GROUP`) to the owner too (`item_account_guard`, on a node and a product, for a newly named account only); the accounts are read again after their share lock, so a role named at the same moment answers this code, never the guard's refusal (TC-INV-013-10) |

**E6: No permission to name accounts** (at Step 5) `AUTH_FORBIDDEN` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names an account or a business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update` |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E4 |

#### Alternative Flows

**A1: A class** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With no parent the node is a class (level 1); with a class it is a family; with a family, a subfamily |

#### API Endpoint

`POST /api/v1/item-classes`: synchronous. **`Idempotency-Key` required** (a created row must not duplicate on a retry). Body: `code`, `name`, `parentId`? (absent or `null` for a class), `inventoryAccountId`?, `salesAccountId`?, `costAccountId`?, `businessLineId`?. The node starts active.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "code": "BEB", "name": "Bebidas", "parentId": "0193c1a0-2b00-7a10-8c01-000000000c00", "salesAccountId": "0193c1a0-2b00-7a10-8c01-000000000a41" }
```

**Sample Response** `201`, `Location: /api/v1/item-classes/{id}`, `ETag: "1"`: the node (`ItemClassResponse`, UC-INV-012) with `level` 2 and `path` `AB/BEB`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** the body may carry `branchSalesAccounts`, `[{ branchId, salesAccountId }]`, at most 200, one per branch. Step 5 also checks each branch (a branch of the company, active, locked `FOR SHARE`) and each account as a sales account of the node (E5 with `params.field` `branchSalesAccounts[i].salesAccountId`); naming one needs `item_account.update` (E6). Step 6 inserts the rows (`item_class_branch_account`) with the node; the audit's `after` carries `branchSalesAccounts` (branch id to account id).

**E8: A branch not usable** (at Step 5) [api] `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A branch named twice: `NOT_UNIQUE` on the second `branchSalesAccounts[i].branchId`; a branch that is not the company's: `REFERENCE_NOT_FOUND`; an inactive one: `REFERENCE_INACTIVE`. Nothing is saved |

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-013-01 | Create on screen | The logistics manager of the second demo company | "Nuevo", a class `BE` "Bebidas", then a family under it | The notices; the tree shows both | The family sits under its class | e2e |
| TC-INV-013-02 | Created, audit | A class `AB` | `{ "code": "BEB", "name": "Bebidas", "parentId": <AB> }` | `201`, `Location`, `ETag: "1"` | Level 2, `path` `AB/BEB`, active; one `audit_event` `item_class.create` | api |
| TC-INV-013-03 | Validation | none | No name; `code` `be b`; `level` in the body; 7 characters | `400 VALIDATION_FAILED` for each | `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD`, `TOO_LONG`; one answer | api |
| TC-INV-013-04 | Code among siblings | `AB/BEB`; another class `SO` | `BEB` under `AB` again; `BEB` under `SO`; a second class `AB` | `400 NOT_UNIQUE`; `201`; `400 NOT_UNIQUE` | The same code under another parent is allowed; a duplicate path is refused by the unique index even to the owner (the database test) | api |
| TC-INV-013-05 | Parent not usable | An inactive class; a subfamily | The inactive class as parent; the subfamily; another tenant's node; an unknown id | `400`: `REFERENCE_INACTIVE`, `NOT_ALLOWED_VALUE`, `REFERENCE_NOT_FOUND` twice | All on `parentId` | api |
| TC-INV-013-06 | Accounts | The chart | Each reason of `INV_ITEM_ACCOUNT_NOT_ALLOWED` on the three accounts; an unknown or inactive account; a valid set | `422`, `400`, `201` | `params.field` and `params.reason` | api |
| TC-INV-013-07 | Permissions | A user with `item_class.create` only; one with `product.read` only | A body with an account; a body without; any body | `403` with `params.permission` `item_account.update`; `201`; `403` with `item_class.create` | Nothing saved on a refusal | api |
| TC-INV-013-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one node; then `422 IDEMPOTENCY_KEY_REUSED` | One node | api |
| TC-INV-013-09 | The database refuses a controlled account to a node or a product (E5, slice 12a stage 3) | Roles `RECEIVABLES` 112010102 and `SALES` 411010101; a bank account on 111020104 | As the owner: a node naming 112010101 (beside the receivables account) or 111020104 as inventory; a product naming 411010101 as cost; a product naming it as sales, renamed, then naming 111020104 as inventory; a node naming 112010103 as sales | Refused, but the product naming the sales role's account as sales and its rename | Only a newly named account is checked (`item_account_guard`) | api |
| TC-INV-013-10 | A role named at the same moment is seen (E5, slice 12a stage 3) | As the owner, a transaction that locks 111010102 `FOR NO KEY UPDATE` (as UC-COA-007 does) and names it for `CASH`, uncommitted | Create a class naming 111010102 as inventory; commit the role once the request waits for the account | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `reason` `OTHER_ROLE` | Not `500`: `ItemAccountRules` reads the account again after its share lock; no node saved | api |
| TC-INV-013-11 | A node with its sales accounts per branch (T-PRICE stage 4) | Two branches 0901 and 0902 | `POST` with 0902 → 411010203 and 0901 → 411010201; as a user without `item_account.update`; a branch twice; an unknown branch; an inactive one | `201` with `branchSalesAccounts` by branch code, listed by UC-INV-012, the audit carries them; then `403` (`item_account.update`), `400` `NOT_UNIQUE` on `branchSalesAccounts[1].branchId`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` | BR-INV-015 | api |
| TC-INV-013-12 | The database keeps a branch account controlled (T-PRICE stage 4) | The RECEIVABLES role on 112010102 | As the owner: a branch row naming 112010103; one naming 411010201, then an update of it; the CASH role on 411010201; UC-COA-007 for COST_OF_SALES on it | Refused (`23514`) but 411010201's row; the update refused (`never updated`); the role refused; `422 COA_ACCOUNT_HELD` with `holder` `ITEM_ACCOUNT` | BR-INV-015, BR-COA-007 | api |

### UC-INV-014: Change a catalogue node

**Goal:** The logistics manager renames a node, takes it out of use or brings it back, or changes the accounts and the business line its items inherit.

**Description:** Changes the name, the active flag, the three accounts and the business line. The code, the parent and the level are refused as unknown fields (BR-INV-014). In slice 12a nothing posts through these accounts yet; from slice 12b a change of the inventory account reaches only the items that have no stock movement (BR-INV-015: an item's inventory account is fixed at its first movement), and the sales and cost accounts and the business line apply from the next posting.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Editar" on a node, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `product.read` and `item_class.update` (and `item_account.update` to change an account or the business line).

**Postconditions (Success):** The node changed, `version` one higher; an `audit_event` `item_class.update` with the code and the changed fields before and after.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** none: V136's classes are a constant. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the node (code, parent and level shown, not editable); changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/item-classes/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates the body (`null` clears an account or the business line; `name` and `active` cannot be `null`) |
| 4 | System | In one transaction: locks the node where the id and the version match; for a deactivation checks the children, for a reactivation the parent; checks each account and the business line under BR-INV-015 and that the caller holds `item_account.update` when any changes |
| 5 | System | Updates the node and inserts the `audit_event` `item_class.update` |
| 6 | System | Answers `200` with the node and the new `ETag` |
| 7 | Web | Shows "Se guardó la clase." and refreshes the tree |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `item_class.update` |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `code`, `parentId`, `level` and `path` give `UNKNOWN_FIELD`; `name` or `active` as `null` gives `REQUIRED`; `TOO_LONG` for a name over 100 |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: The node has active children** (at Step 4) `INV_CLASS_HAS_ACTIVE_CHILDREN` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation of a node with active child nodes answers `409` with `params.count`; nothing is saved |

**E7: The parent is inactive** (at Step 4) `INV_CLASS_PARENT_INACTIVE` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A reactivation of a node whose parent is inactive answers `409`; nothing is saved |

**E8: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-013 E5 |

**E9: No permission to name accounts** (at Step 4) `AUTH_FORBIDDEN` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body changes an account or the business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update`; a body of the other fields needs only `item_class.update` |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the node as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate a node with products** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A node with active products may be deactivated (only active child nodes refuse it, E6): its products keep the class and keep working; the node can no longer be chosen for a new product, a new child or a change of class (BR-INV-014) |

#### API Endpoint

`PATCH /api/v1/item-classes/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "inventoryAccountId": "0193c1a0-2b00-7a10-8c01-000000000a13", "businessLineId": null }
```

**Sample Response** `200`, `ETag: "2"`: the node with the new account and no business line.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `INV_CLASS_HAS_ACTIVE_CHILDREN` (409), `INV_CLASS_PARENT_INACTIVE` (409), `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** the body may carry `branchSalesAccounts`, the whole set (`[]` removes them all; absent keeps them). Step 4 compares it with the stored rows under the node's lock: a row removed or re-pointed is deleted, a new or re-pointed one inserted, a row that stays is not written (the database guard checks only a newly named account); the new branches and accounts are checked as in UC-INV-013 (E8 there, E8 and E9 here). A change of the branch accounts alone raises the node's version and is audited (`branchSalesAccounts` before and after); the same set again is A1.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-014-01 | Rename and deactivate on screen | A family with no children | "Editar", a new name, "Guardar"; then "Desactivar" | The notices; the tree shows the name and the state | An inactive node is still listed | e2e |
| TC-INV-014-02 | Change, audit | A class | `{ "name": "Abarrotes y más", "salesAccountId": <valid> }` | `200`, `version` +1 | One `audit_event` `item_class.update` with before and after | api |
| TC-INV-014-03 | Code, parent, level refused | A family | `{ "code": "X" }`; `{ "parentId": null }`; `{ "level": 1 }`; `{ "name": null }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` three times; `REQUIRED` on `name`; the node unchanged | api |
| TC-INV-014-04 | Stale and missing `If-Match` | A node at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Node unchanged; no audit event | api |
| TC-INV-014-05 | Children and parent | A class with an active family; an inactive family under an inactive class | Deactivate the class; reactivate the family | `409 INV_CLASS_HAS_ACTIVE_CHILDREN` with `params.count` 1; `409 INV_CLASS_PARENT_INACTIVE` | Nothing changed | api |
| TC-INV-014-06 | A node with products | A family with 3 active products | `{ "active": false }` | `200` | The products keep the class and their accounts; that a new product cannot choose the node (`REFERENCE_INACTIVE`) is UC-INV-004 E5, stage 2 | api |
| TC-INV-014-07 | Accounts | The chart | Each reason of `INV_ITEM_ACCOUNT_NOT_ALLOWED`; `null` clears an account | `422`; `200` | `params.field` and `params.reason`; the cleared account falls back to the ancestor's or the role's in `effective` | api |
| TC-INV-014-08 | Permissions | A user with `item_class.update` only | `{ "name": "X" }`; `{ "salesAccountId": <valid> }` | `200`; `403` with `params.permission` `item_account.update` | Nothing saved on the refusal | api |
| TC-INV-014-09 | The effective accounts follow the change | A class with two items and a family under it, none with its own inventory account | Change the class's inventory account | `200` | `effective` of the class, the family and both items shows the new account with the right `source`; since slice 12b an item of the family with a movement keeps the account its movement fixed (`PRODUCT`), and one without follows the class (`NODE`) | api |
| TC-INV-014-10 | Not found, nothing changes | Another tenant's node; a node | `PATCH` the other tenant's id; `{}` | `404`; `200` with the same version | No audit event for `{}` | api |
| TC-INV-014-11 | The sales accounts per branch changed as a set (T-PRICE stage 4) | A node with 0901 → 411010201 and 0902 → 411010203 | The same set again; 0902 → 411010204; 0901 → 112010103; `[]`; a user without `item_account.update` | Version 1 kept (A1); version 2, 0901's row not rewritten, audited; `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `field` `branchSalesAccounts[0].salesAccountId`; none left; `403`, while a name change passes | BR-INV-015 | api |
| TC-INV-014-12 | The sales accounts per branch on screen (T-PRICE stage 4) | The first company's Souvenirs class with its nine; the second company's administrator | The class's card; then "Nueva clase" with 411010206 for 0101 | The card lists 0101 → 411010201 .. 0404 → 411010210; the new class's card lists 0101 → 411010206 | BR-INV-015 | e2e |

---

### UC-INV-015: See a product's purchase history

**Goal:** The buyer or the logistics manager sees when a product was bought, from whom, how much and at what unit cost.

**Description:** (Slice 17-rest: UC-INV-038 lists the same lines for every item, with a range, a supplier and a search; this use case stays the product's tab.) Lists the inventory lines of the company's live supplier invoices that name the product, newest first: the invoice's date and number, the supplier's NIT and name as the invoice copied them, the branch the stock entered, the quantity, the line's base (the value its stock entered at, BR-INV-011) and the unit cost it gives. The product's page shows it in the tab "Compras". The lines live in `purchasing`, so `purchasing` serves this endpoint (package `purchasing.pay`), as `reporting` serves the inventory book of UC-INV-007; the product is read through `inventory.api.Products`. Slice 12a-2 (designed 2026-12-03, review 4k).

| Field | Value |
|---|---|
| Primary Actor | Reader (holding both codes) |
| Trigger | The tab "Compras" on the product's page |

**Preconditions:** Permissions `supplier_invoice.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-011, BR-PAY-012, BR-APR-005

**Prototype:** V136 `astra-inv60-js`, the tab "Proveedor / historial" (L13408). Deliberate differences: rows of "Prototype parity".

**Counts:** plain COUNT of the product's live inventory lines (justified: one product's purchases, at most a few thousand rows, read when a person opens the tab; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab "Compras" on a product's page |
| 2 | Web | Sends `GET /api/v1/products/{id}/purchases` |
| 3 | System | Checks `product.read` as well; finds the product (`inventory.api.Products`) |
| 4 | System | Reads the `INVENTARIO` lines naming the product (`supplier_invoice_line_product_idx`) of the invoices `CONTABILIZADA`, joined with their invoice and branch, ordered by the invoice's date descending, its number descending and the line number, one page plus one row, and the count |
| 5 | System | Answers `200` with the page and `total` |
| 6 | Web | Shows the table: Fecha, Factura (a link to the invoice), Proveedor (name and NIT), Sucursal, Cantidad, Costo unitario sin IVA, Valor; "Cargar más" pages; empty: "Sin compras registradas para este artículo." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read`; with it but without `product.read`: `403` with `params.permission` = `product.read` |
| 2 | Web | The tab is hidden for a user without `supplier_invoice.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter: `400 QUERY_PARAM_INVALID`; a sort field outside the whitelist: `400 SORT_FIELD_INVALID`; a `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: A service, or a product never bought** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No line names it: an empty page, `total` 0 |

**A2: A voided invoice** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A voided invoice (`ANULADA`) bought nothing (its stock went back out, BR-INV-012): its lines are left out |

#### API Endpoint

`GET /api/v1/products/{id}/purchases`: synchronous, served by `purchasing`. **Offset pagination** (`page`, `size` up to 200, default 50). No filter. Sortable field: `invoiceDate`; default `-invoiceDate`, then the number descending and the line number, the id last (`invoiceDate` ascending reverses the date and number). Served by `supplier_invoice_line_product_idx (tenant_id, product_id)` and the invoice's primary key for a typical product; the planner chooses otherwise for a product with thousands of lines (the invoice date index backward for the first pages, a hash join for deep ones). **Plan (db-reviewer, 2026-12-03, PG 18.6; two companies of 50 000 invoices and 200 000 lines over 3 000 products, warm):** a typical product (65 lines) 0.4 ms a page, 0.13 ms the count; a product of 5 000 lines 1.3 ms the first page, 14 ms at offset 2 000, 10 ms the count; the worst, a product of 1 500 lines all in the oldest months, 27-33 ms the first page. No new index: `invoice_date` is the invoice's, so no line index can carry it, and every plan stays under 35 ms (revisit with `pg_stat_statements` after the first production month).

Item: `invoice` (`{ id, number }`), `invoiceDate`, `supplier` (`{ nit, name }`, the invoice's copies, BR-PAY-010), `branch` (`{ id, code, name }`), `lineNo`, `quantity` (thousandths), `base` (cents: the line's value without IVA when the IVA is credited, the whole amount otherwise, the value its stock entered at), `unitCost` (cents per unit, `base` × 1000 / `quantity` rounded half away from zero).

**Sample Response** `200`

```json
{
  "items": [
    { "invoice": { "id": "0193d0a0-2b00-7a10-8c01-000000000i07", "number": "CMP-2026-000007" }, "invoiceDate": "2026-11-28",
      "supplier": { "nit": "1234567K", "name": "Distribuidora La Central, S.A." },
      "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" },
      "lineNo": 1, "quantity": 24000, "base": 5040, "unitCost": 210 }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-015-01 | The history on screen (stage 4) | The first company's beans (AB-004), an invoice of 2 units at Q112.00 recorded by the accountant | The logistics manager opens its page, the card "Compras" | The invoice's row first, unit cost Q100.00 | The invoice's number opens the invoice; voided in `finally` | e2e |
| TC-INV-015-02 | Default order, voided left out (stage 3) | A product on three invoices: two on one date (numbers 7 and 8), one earlier with two lines of it; a fourth invoice voided | `GET /products/{id}/purchases` | `200` | Invoice 8, 7, then the earlier one's lines 1 and 2; the voided invoice's line absent; `total` 4; `unitCost` rounded half away from zero; `supplier` the invoice's copy | api |
| TC-INV-015-03 | Paging and sort (stage 3) | The same | `size=2`, `page=2`; `sort=invoiceDate`; `sort=quantity`; `size=201`; `foo=1` | The third and fourth rows; the earliest first; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` | | api |
| TC-INV-015-04 | Permissions (stage 3) | A user with `product.read` only; one with `supplier_invoice.read` only | `GET` as each | `403` with `params.permission` `supplier_invoice.read`, then `product.read` | | api |
| TC-INV-015-05 | Not found and tenant isolation (stage 3) | A product bought in tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-INV-015-06 | A service and a product never bought (stage 3) | A service; a good with an opening movement only | `GET` each | `200`, empty, `total` 0 | | api |

### UC-INV-016: Ask to upload a product's photo

**Goal:** The logistics manager gets the links to send a product's photo and its thumbnail to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019). The web reads the file the user picked, makes the thumbnail in the browser (at most 240 px on its longest side, JPEG), and declares the type and size of both; the server checks them against BR-INV-019 and answers one `uploadId` with a presigned `PUT` per part, valid 15 minutes. The browser then sends each file straight to the store and confirms (UC-INV-017). Nothing on the product changes here. Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Cambiar foto" (or "Agregar foto") on the product's page, then a file chosen |

**Preconditions:** Permission `product.update`.

**Postconditions (Success):** Two `stored_file` rows `PENDING` (the photo and the thumbnail, one `uploadId`), owned by the product, asked by this person, expiring 15 minutes after the clock. No audit event (nothing is attached; the confirm is audited).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `loadPhoto62` L13393 (the file input L13403). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the product's page, "Agregar foto" (no photo) or "Cambiar foto", and picks a file |
| 2 | Web | Refuses a type other than JPEG, PNG or WebP or a file over 10 MB before sending (the API checks again); draws the thumbnail on a canvas (white background, longest side 240 px, never enlarged, JPEG at quality 0.8, at quality 0.6 when it is over 200 KB) |
| 3 | Web | Sends `POST /api/v1/products/{id}/photo/uploads` with both parts' type and size |
| 4 | System | Checks `product.update`; finds the product; checks each part's declared type and size (BR-INV-019) |
| 5 | System | Through `platform.api.files.FileStorage`: writes the two rows `PENDING` and signs a `PUT` for each key (`t/<tenant>/product-photo/<product id>/<file id>`), with the `Content-Type` and the `Content-Length` signed |
| 6 | System | Answers `201` with `uploadId`, `expiresAt` and, per part, `url` and `headers` |
| 7 | Web | Sends each file with a `PUT` to its `url` and the `headers`, then confirms (UC-INV-017) |

#### Error Flows

**E1: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |
| 2 | Web | The page offers no photo action without `product.update` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: A type or a size not allowed** (at Step 4) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-INV-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The photo's type is not `image/jpeg`, `image/png` or `image/webp`: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `photo` and `params.allowed`; the thumbnail's is not `image/jpeg`: the same with `part` `thumbnail` |
| 2 | System | The photo over 10 000 000 bytes, or the thumbnail over 200 000: `422 FILE_TOO_LARGE` with `params.max` and `params.part` |
| 3 | Web | Says it under the photo ("Seleccione JPG, PNG o WebP de hasta 10 MB.") |

**E4: The body** (at Step 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), an unknown field (`UNKNOWN_FIELD`): `400` with the field errors |

#### Alternative Flows

**A1: An inactive product, or a service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed: the photo is data of the card, whatever the product's state or kind (BR-INV-019) |

**A2: Asked and never confirmed** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rows stay `PENDING`; an hour past their expiry the nightly housekeeping deletes their objects, if any were sent, and then the rows (ADR-0019) |

#### API Endpoint

`POST /api/v1/products/{id}/photo/uploads`: synchronous. No `If-Match` (nothing on the product changes) and no `Idempotency-Key` (asking again makes another upload, which the clean-up removes if it is never confirmed).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "photo": { "contentType": "image/jpeg", "size": 2481330 }, "thumbnail": { "contentType": "image/jpeg", "size": 18422 } }
```

**Sample Response** `201`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1", "expiresAt": "2026-12-04T16:15:00Z",
  "photo": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u1?X-Amz-…", "headers": { "Content-Type": "image/jpeg" } },
  "thumbnail": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u2?X-Amz-…", "headers": { "Content-Type": "image/jpeg" } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-016-01 | The links (stage 2) | A product | Both parts declared JPEG | `201` | Two rows `PENDING` with the declared type and size, the asker and an expiry 15 minutes after the clock; each key starts `t/<tenant>/product-photo/<product>/`; each `url` signs `content-type` and `content-length`; a `PUT` of the declared bytes to each is accepted by the store; no audit event | api |
| TC-INV-016-02 | Types and sizes refused (stage 2) | A product | The photo `text/html`; the photo `application/pdf` (the store reads PDF since slice T-SUP, the photo never takes one); the thumbnail `image/png`; the photo 10 000 001 bytes; the thumbnail 200 001 | `422 FILE_TYPE_NOT_ALLOWED` `part` `photo` twice, then `thumbnail`; `422 FILE_TOO_LARGE` `max` 10 000 000 `part` `photo`, then `max` 200 000 `part` `thumbnail` | No row written | api |
| TC-INV-016-03 | The body (stage 2) | A product | No thumbnail; a size 0; an unknown field | `400 VALIDATION_FAILED` | `REQUIRED` on `thumbnail`, `OUT_OF_RANGE` on `photo.size`, `UNKNOWN_FIELD` | api |
| TC-INV-016-04 | Permission, not found and tenant isolation (stage 2) | A product of tenant A; a user of A with `product.read` only | Ask as that user; as a user of B with `product.update`; a random id; `abc` | `403` with `params.permission` `product.update`; `404 RESOURCE_NOT_FOUND` three times | No row written | api |

### UC-INV-017: Set a product's photo

**Goal:** The photo and the thumbnail just sent become the product's.

**Description:** The second call of an upload (ADR-0019). The server reads each part back from the store, its size and its first bytes, and checks them against what was declared and BR-INV-019; when both pass, it attaches them to the product, releases the photo it had, bumps the product's version and audits the change. Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | The browser has sent both files (UC-INV-016, step 7) |

**Preconditions:** Permission `product.update`; an `uploadId` from UC-INV-016 for this product, asked by this person and not expired.

**Postconditions (Success):** The product names the two files (`photo_file_id`, `photo_thumbnail_id`), `version` + 1; the two rows `ATTACHED`; the files of the photo it had, if any, `RELEASED` (deleted by the nightly housekeeping); an `audit_event` `product.update` with `photo` (`before` and `after`: `null` or the file's id).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `saveTab` L13412 (the pending photo written on "Guardar cambios"). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/products/{id}/photo` with `{ "uploadId": … }` and the `If-Match` of the version it shows |
| 2 | System | Checks `product.update`; locks the product (`FOR UPDATE`) and checks the version |
| 3 | System | Through `FileStorage`: locks the upload's rows and checks that they are this tenant's, this product's and of the purpose `product-photo`, asked by this person, `PENDING` and not expired (the clock) |
| 4 | System | For each part: `HEAD` (it exists; its size is at most the declared one), then the first 16 bytes; their signature (JPEG `FF D8 FF`, PNG `89 50 4E 47 0D 0A 1A 0A`, WebP `RIFF` … `WEBP`) is the declared type's |
| 5 | System | Marks both rows `ATTACHED`; marks the product's former files `RELEASED`; writes the two ids on the product, `version` + 1; writes the audit event |
| 6 | System | Answers `200` with the product (UC-INV-002's shape, `photo` with both links) and its `ETag` |
| 7 | Web | Shows the thumbnail; the notice "Foto guardada." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |

**E2: Not found, stale version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another tenant's product, a random id, not a UUID: `404`; a stale `If-Match`: `412` with `params.current`; none: `428` |
| 2 | Web | On `412` reloads the product and asks the user to pick the file again |

**E3: An upload that cannot be used** (at Step 3) `FILE_UPLOAD_NOT_FOUND` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The `uploadId` is unknown, another tenant's, another product's, asked by another person, expired, or already attached or released: `422 FILE_UPLOAD_NOT_FOUND`; nothing changes |
| 2 | Web | "La carga de la foto venció. Elija el archivo de nuevo." |

**E4: A part not in the store** (at Step 4) `FILE_NOT_UPLOADED` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part was never sent (or the store refused it): `422 FILE_NOT_UPLOADED` with `params.part`; the part that was sent is deleted from the store at once; nothing is attached |

**E5: Bytes that are not what was declared** (at Step 4) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-INV-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part's first bytes are not the declared type's signature: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` and `params.allowed`; a part larger than declared (a store that does not enforce the signed length): `422 FILE_TOO_LARGE` with `params.part` and `params.max`. Both objects are deleted from the store at once; nothing is attached; the rows stay `PENDING` until the clean-up |

**E6: The body** (at Step 2) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `uploadId` missing (`REQUIRED`) or not a UUID (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`): `400` |

**E7: The store does not answer** (at Step 4) [api] `SERVICE_UNAVAILABLE` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The store fails or does not answer within its timeouts (3 s an attempt, 8 s in all): `503` with `Retry-After: 5`; nothing is attached, the upload stays usable until it expires |
| 2 | Web | The generic text of `SERVICE_UNAVAILABLE` under the file; "Guardar foto" asks for a new upload (the one asked stays until the clean-up) |

#### Alternative Flows

**A1: The product had a photo** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its two files become `RELEASED`; the audit's `before` names the former photo |

**A2: The same upload confirmed twice** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The second time the rows are `ATTACHED`: `422 FILE_UPLOAD_NOT_FOUND` (E3); the product is unchanged |

#### API Endpoint

`PUT /api/v1/products/{id}/photo`: synchronous. **`If-Match` required** (the product's version). `Idempotency-Key` not used (guarded by the version and by the upload's single use).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1" }
```

**Sample Response** `200`, `ETag: "5"`: the product, with

```json
{ "photo": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u1?X-Amz-…", "thumbnailUrl": "https://…/0193d0a0-…u2?X-Amz-…", "expiresAt": "2026-12-04T16:20:00Z" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-017-01 | A photo on screen (stage 3) | A product created in the second demo company (products are never deleted), with no photo | "Agregar foto", a PNG file of 600 × 400; then the thumbnail opened | The thumbnail on the page (240 px wide, drawn in the browser) and in the list; the photo opens at 600 px | The photo removed in `finally` (UC-INV-018) | e2e |
| TC-INV-017-02 | Set, then replace, audit (stage 2) | A product, an upload of a JPEG photo and its thumbnail sent to the store | Confirm; then another upload, confirmed | `200`, `version` + 1 each time | `photo.url` and `photo.thumbnailUrl` answer the bytes that were sent; the first upload's rows `RELEASED` after the second; one `audit_event` `product.update` each, `photo` `before` `null` then the first photo's id | api |
| TC-INV-017-03 | Uploads that cannot be used (stage 2) | Uploads: unknown; of another product; of another tenant's product (asked there); asked by another user of the company; one past its expiry (the clock moved 16 minutes); one already confirmed | Confirm each | `422 FILE_UPLOAD_NOT_FOUND` each time | The product unchanged; no audit event | api |
| TC-INV-017-04 | A part missing (stage 2) | An upload whose photo was sent and thumbnail not | Confirm | `422 FILE_NOT_UPLOADED` `part` `thumbnail` | The photo's object deleted from the store; nothing attached | api |
| TC-INV-017-05 | Bytes that are not an image (stage 2) | An upload declared `image/jpeg` whose `PUT` sent text of the signed length (the store accepts it); another declared `image/png` that sent a JPEG | Confirm each | `422 FILE_TYPE_NOT_ALLOWED` `part` `photo` each time | Both objects of each deleted from the store; the product unchanged | api |
| TC-INV-017-06 | Version and body (stage 2) | A product at version 2 with an upload sent | `If-Match: "1"`; none; `{}`; `{ "uploadId": "abc" }` | `412` with `params.current` 2; `428`; `400` `REQUIRED`; `400` `INVALID_FORMAT` | The upload still `PENDING` | api |
| TC-INV-017-07 | Permission and tenant isolation (stage 2) | A product of tenant A with an upload; a user of A with `product.read` only | Confirm as that user; as a user of B | `403` with `params.permission` `product.update`; `404` | | api |
| TC-INV-017-08 | The store refuses a key outside the tenant (stage 1) | Tenant A bound | `FileStorage` asked to sign, read or delete a key under `t/<B>/` | Refused (an internal error, never a signed URL) | | api |
| TC-INV-017-09 | The clean-up (stage 1) | Rows of one tenant, each with its object: `PENDING` an hour past its expiry, `PENDING` expired less than an hour ago, `PENDING` not expired, `RELEASED` (its upload an hour past its expiry), `ATTACHED` | The purge (`FileStorage.purge`), then the housekeeping's run (`auth`) | The objects and rows of the first and the released gone; the others kept | A `PENDING` row whose object was never sent goes too; a second run removes nothing; a row whose object the store refuses to delete stays for the next run; the housekeeping's report counts the files | api |
| TC-INV-017-10 | The thumbnail in the list (UC-INV-001 as revised; stage 2) | A product with a photo, one without | `GET /products` | `200` | The first's `photo.thumbnailUrl` answers the thumbnail's bytes, `photo.url` `null`, `expiresAt` 15 minutes after the real time; the second's `photo` `null` | api |
| TC-INV-017-11 | The photo's links on the product (UC-INV-002 as revised; stage 2) | A product with a photo; a reader with `product.read` only | `GET /products/{id}` as the reader | `200` | `photo.url` answers the photo's bytes and `photo.thumbnailUrl` the thumbnail's, with the stored type; each key is under `t/<tenant>/`; a product without a photo has `photo` `null` | api |
| TC-INV-017-12 | The store does not answer (stage 2) | An upload asked; the store failing (a test double of the S3 client) | Confirm | `503 SERVICE_UNAVAILABLE` with `Retry-After` | Nothing attached; the rows still `PENDING` | api |

### UC-INV-018: Remove a product's photo

**Goal:** A product shows no photo any more.

**Description:** Releases the product's photo and thumbnail; the nightly housekeeping deletes them from the store (ADR-0019). Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Quitar foto" on the product's page, confirmed |

**Preconditions:** Permission `product.update`.

**Postconditions (Success):** The product names no photo, `version` + 1; its two files `RELEASED`; an `audit_event` `product.update` with `photo` (`before` the file's id, `after` `null`).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `removePhoto62` L13394 ("Quitar", saved by "Guardar cambios"). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Quitar foto", then "Quitar" in the confirmation |
| 2 | Web | Sends `DELETE /api/v1/products/{id}/photo` with the `If-Match` of the version it shows |
| 3 | System | Checks `product.update`; locks the product and checks the version |
| 4 | System | Marks its two files `RELEASED`; clears them on the product, `version` + 1; writes the audit event |
| 5 | System | Answers `200` with the product (`photo` `null`) and its `ETag` |
| 6 | Web | Shows "Sin foto"; the notice "Foto quitada." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |

**E2: Not found, stale version** (at Step 3) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another tenant's product, a random id, not a UUID: `404`; a stale `If-Match`: `412` with `params.current`; none: `428` |

#### Alternative Flows

**A1: No photo** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Nothing changes: `200` with the product, the same version, no audit event |

#### API Endpoint

`DELETE /api/v1/products/{id}/photo`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "6"`: the product, with `"photo": null`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-018-01 | Remove on screen (stage 3) | A product created in the second demo company and given a photo through the API (ask, both `PUT`s, confirm) | "Quitar foto", "Quitar" | "Sin foto" on the page, nothing in the list's row | | e2e |
| TC-INV-018-02 | Remove, audit, nothing to remove (stage 2) | A product with a photo | `DELETE`; again with the new version | `200`, `photo` `null`, `version` + 1; then `200`, the same version | The two rows `RELEASED`; one `audit_event` `product.update` with `photo` `before` the id and `after` `null`, none the second time | api |
| TC-INV-018-03 | Version, permission and tenant isolation (stage 2) | A product of tenant A with a photo at version 3 | `If-Match: "2"`; none; as a user of A with `product.read` only; as a user of B | `412` with `params.current` 3; `428`; `403` with `params.permission` `product.update`; `404` | The photo kept | api |

### UC-INV-023: See a branch's price list and margins

**Goal:** The price manager, or anyone who sells, sees what each product costs at a branch and what it leaves.

**Description:** For one branch, the active products available for sale (BR-INV-017) with their list price there (the branch's own price, else the tier from 0, BR-INV-024), its source, whether the product has tiers above the base, the associate price at the company's rate (BR-SAL-024) and, for `stock_cost.read`, the branch's average cost and the public and associate margins in basis points: (net − cost) ÷ net, the net being BR-SAL-005's split at today's IVA rate. Serves V136's tabs "Listas de precios" and "Márgenes de venta". Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, R-13 c, N-3c):** for `stock_cost.read`, each good also carries its last net purchase (BR-INV-028: unit cost, date, invoice number, supplier) with the public margin it leaves, and the light of its public margin (BR-INV-027) with the rule that gave it; V231's tab "Lista de venta".

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Inventario › Fijación de precios", a branch picked |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-006, BR-INV-024, BR-INV-027, BR-INV-028, BR-SAL-024, BR-APR-005

**Prototype:** V136 `PRICE67` L15360-15372; V231 `astra-price67-script` (the grid with the light, the last purchase, L24451-24479). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none: offset pages with `hasNext`, no total.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Fijación de precios" and picks a branch |
| 2 | Web | Sends `GET /api/v1/sale-prices?branchId=…` with the search and the page |
| 3 | System | Checks `product.read`; validates the parameters; reads the branch (any state; another company's answers `404`) |
| 4 | System | Reads the active, sellable products with the search, ordered, one page plus one row, each with its branch price (and version), its tier from 0, whether it has more tiers, its catalogue node and the two above it and, for `stock_cost.read`, the branch's stock balance; reads the rate (BR-SAL-024) and the IVA rate in force today |
| 4a | System | For `stock_cost.read`: the page's goods' last net purchases in one read (`inventory.api.LastPurchases`, served by `purchasing`, BR-INV-028) and the company's light rules in one read; each good's rule is its nearest node's, else the root's, else 2 000 / 3 000, and its light is its public margin's band (BR-INV-027) |
| 5 | System | Answers `200` with the branch, the rate, the IVA rate and the items |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing, repeated or not a UUID, `q` above 50 characters or with control characters: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside `code`, `name`: `400 SORT_FIELD_INVALID` |

**E3: Unknown branch** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A random id or another company's branch: `404` |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost`, `publicMarginBp`, `storeMarginBp`, `lastPurchase`, `lastPurchaseMarginBp`, `light` and `lightRule` are `null` (the keys stay) |

**A1b: `stock_cost.read` without `supplier_invoice.read`** (at Step 4; security review of T-PRICE stage 1, 2026-12-08)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lastPurchase` keeps `unitCost` and `date` (the cost basis, R-13 c), but its `invoiceNumber` and `supplierName` are `null`: they are purchasing's data, shown with the code of a product's purchase history (UC-INV-015, `supplier_invoice.read`). `purchasing` decides it from the session's permissions passed through `inventory.api.LastPurchases`, as `SupplierHolds` does. The same holds for a batch's preview lines (UC-INV-041) |

**A2: No cost, no price, a service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without stock at the branch, for a SERVICIO, or before the first IVA rate (`vatRateBp` `null`), the cost and the margins are `null`; a list price of 0 ("Sin precio") has no margin. A good without a margin has no `light`, though it keeps its `lightRule`; a service has neither, nor a last purchase. A good never bought (or whose purchases are all voided) has `lastPurchase` `null` |

#### API Endpoint

`GET /api/v1/sale-prices`: synchronous, offset pages (`page`, `size` 1 to 200, default 50). Filters: `branchId` (required), `q` (code, name or barcode, accents and case ignored). Sort: `code` (default), `name`; the last key is the id.

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Central" }, "storeDiscountBp": 500, "vatRateBp": 1200,
  "items": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "listPrice": 1120, "source": "TIER", "tiered": false, "branchPriceVersion": 0, "storePrice": 1064,
    "averageCost": 800, "publicMarginBp": 2000, "storeMarginBp": 1579,
    "lastPurchase": { "unitCost": 820, "date": "2026-12-01", "invoiceNumber": "CMP-2026-000012", "supplierName": "Distribuidora Central, S.A." },
    "lastPurchaseMarginBp": 1800, "light": "YELLOW",
    "lightRule": { "startBp": 1500, "endBp": 2500, "source": "NODE", "nodeId": "…" } } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-023-01 | The list at a branch | A good at 1 120 with stock at 8.00; a tiered good with a price of its own at the branch; a service | `GET ?branchId=` the branch; the other branch; `q` | `200` by code | The good: `TIER`, associate 1 064, cost 800, margins 2 000 and 1 579 bp; the tiered good `BRANCH` at its price with version 1 here and `TIER` at the other branch; the search finds the service | api |
| TC-INV-023-02 | Without costs; inactive products left out | A user with `product.read` only; an inactive product | `GET` | `200` | Cost and margins `null`, the store-segment price shown; the inactive product absent | api |
| TC-INV-023-03 | Sort with a tie, pages, faults | Two products of the same name | `sort=name`; `size=2`; `sort=price`; no `branchId`; `branchId=nope`; a random branch; a user with `stock.read` only | The tie by id; `hasNext`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice; `404`; `403` | | api |
| TC-INV-023-04 | Tenant isolation | Companies A and B | A asks for B's branch; B lists its own | `404`; B sees none of A's products | | api |
| TC-INV-023-05 | The price list on screen (stage 4) | The administrator of the second demo company | "Fijación de precios", a branch | The products with their list and store-segment prices, "Sin precio" where 0, the margins tab | | e2e |
| TC-INV-023-07 | The light of each good from its nearest rule (T-PRICE) | A class AB with a family BEB; goods on BEB at public margins of 55 %, 20 % and on another class at 10.7 %, each with stock; a good without stock; a service; a rule 15 %/25 % on AB | `GET`; then a root rule 5 %/10 %; then a reader without `stock_cost.read` | `GREEN`, `YELLOW` (`NODE`, the class's id), `RED` (`DEFAULT`); no light without stock; none and no rule for the service; the third `GREEN` by `ROOT`; then no light nor rule nor purchase | | api |
| TC-INV-023-08 | The last net purchase (T-PRICE; in `purchasing`) | A good bought at 10.00 and later at 20.00 net, a later purchase at 30.00 voided; a good never bought | `GET ?q=` each, as a pricer (`stock_cost.read`) and as one who also holds `supplier_invoice.read` | The average 15.00, the last purchase 20.00 with its date, its margin on the list price; its number and supplier `null` for the pricer and shown with `supplier_invoice.read` (A1b); none for the other; none without `stock_cost.read` | | api |

### UC-INV-024: Set or remove a product's price at a branch

**Goal:** The price manager gives a product its own price at a branch, changes it, or returns the branch to the list.

**Description:** Sets the product's price at the branch, which replaces its tiers there (BR-INV-024), or removes it (`unitPrice` `null`). A reason is required. A good's price whose store-segment price falls below the branch's average cost is refused until confirmed (BR-INV-026). Each change writes one history row with the average cost then (BR-INV-025). Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, N-3a, R-13 c, 4-K c):** the price may be asked as a margin on the branch's average cost or on the last net purchase instead of typed (`method` `MARGIN`); the server computes it (BR-INV-040), checks it like a typed one and records the method, the margin, the source and the cost on the history row.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Fijar precio" on a row of the branch's price list, a price and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The branch's price set, changed or removed; one `product_price_change` row (with its `method` and, for a margin, `margin_bp`, `cost_source`, `cost_basis`); an `audit_event` `product.branch_price_update` (INFO) with the product's code, the branch's code, the price before and after, the reason, `belowCost` and the method, margin, source and cost.

**Rules:** BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005

**Prototype:** V136 `PRICE67` L15370-15373 ("Fijar precio", the reason, the below-cost confirmation); V231 `targetPrice` L24411-24416 (the margin's price). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Fijar precio", types the price and the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/products/{id}/branch-prices/{branchId}` with the `If-Match` of the row's version it shows (`"0"` when the branch has no price) |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: locks the product `FOR NO KEY UPDATE`, reads the branch (shared); for a margin, takes the cost of the source asked (the branch's average cost, or the last net purchase through `inventory.api.LastPurchases`) and computes the price (BR-INV-040); locks the branch's price row and checks its version; for a good with stock at the branch, compares the store-segment price net of IVA with the average cost (BR-INV-026) |
| 5 | System | Inserts the history row, then inserts, updates (version + 1) or deletes the price; writes the audit event |
| 6 | System | Answers `200` with the branch's price, its version (`ETag`) and `belowCost` (`null` without `stock_cost.read`: a service's price, E6) |
| 7 | Web | Shows the new price on the row; the notice "Precio actualizado." |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's product or branch, a random id, not a UUID: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`unitPrice` absent, `reason`), `OUT_OF_RANGE` (`unitPrice` below 1 or above 99 999 999 999), `TOO_SHORT` or `TOO_LONG` (`reason` outside 5 to 200 after trimming), `INVALID_FORMAT` (a line break in the reason; a `method` other than `TYPED` or `MARGIN`), `UNKNOWN_FIELD` |
| 2 | System | With `method` `MARGIN` (BR-INV-040): `REQUIRED` (`marginBp`, `costSource`), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999), `INVALID_FORMAT` (a `costSource` other than `AVERAGE` or `LAST_PURCHASE`), `NOT_ALLOWED_VALUE` on `unitPrice` when sent; a typed price (no `method`, or `TYPED`) with `marginBp` or `costSource`: `NOT_ALLOWED_VALUE` on each. A margin whose price would pass 99 999 999 999: `OUT_OF_RANGE` on `marginBp`, at Step 4 |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the row's (0 when none): `412` with `params.current`; no `If-Match`: `428` |

**E4: Inactive branch** (at Step 4) `VALIDATION_FAILED` (BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Setting a price at an inactive branch: `400` with `REFERENCE_INACTIVE` on `branchId`; removing one there is allowed |

**E5: Below the average cost** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The store-segment price net of IVA is below the branch's average cost and `confirmBelowCost` is not true: `409` with `params.branches` `[{branch, unitPrice, averageCost, netPrice}]`; nothing saved. Only a holder of `stock_cost.read` sets a good's price (E6), so the refusal shows nothing they may not see (the security review of 2026-12-07: it tells how a price compares with the cost) |
| 2 | Web | Asks "El precio de tienda queda por debajo del costo promedio. ¿Guardar de todos modos?"; "Guardar" sends again with `confirmBelowCost: true` |

**E6: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update`. A good's price (`PRODUCTO`) needs `stock_cost.read` as well, since it is checked against the cost (E5; BR-INV-026, user decision 2026-12-07): without it, `403` with `params.permission` = `stock_cost.read`, asked once the product is found (an unknown product stays E1), before anything else; a service's typed price needs `sale_price.update` alone, but a margin, taken on a cost, needs `stock_cost.read` for a service too (BR-INV-040) |
| 2 | Web | Without `stock_cost.read`, "Fijar precio" and "Precios por volumen" are not offered on a good's row of "Listas de precios"; a service's row keeps them |

**E7: No cost for the margin** (at Step 4) `INV_MARGIN_COST_MISSING` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AVERAGE` with no stock at the branch, `LAST_PURCHASE` for a good never bought (or whose purchases are all voided), or a service: `422` with `params.productId` and `params.costSource`; nothing saved |
| 2 | Web | "No hay costo para calcular el margen: el artículo no tiene existencia en la sucursal" (or "no tiene compras"), the dialog kept open |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same price, or a removal where there is none: `200` with the row as it is, no history row, no audit event; a margin that gives the price already set likewise |

**A2: A service, no stock** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A SERVICIO, or a good without stock at the branch, is not checked (BR-INV-026); its history row has no average cost |

#### API Endpoint

`PUT /api/v1/products/{id}/branch-prices/{branchId}`: synchronous. **`If-Match` required**: the branch price's version, `"0"` when the branch has none. `Idempotency-Key` not used (guarded by the version). Body: `method` (`TYPED`, the default, or `MARGIN`); for `TYPED` `unitPrice` (cents with IVA, 1 to 99 999 999 999, or `null` to remove); for `MARGIN` `marginBp` (0 to 9 999) and `costSource` (`AVERAGE`, `LAST_PURCHASE`) instead; `reason` (5 to 200, one line), `confirmBelowCost` (default false).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "unitPrice": 1150, "reason": "Precio de la zona", "confirmBelowCost": false }
```

**Sample Request** (a margin) `If-Match: "1"`

```json
{ "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE", "reason": "Margen de la zona" }
```

**Sample Response** `200`, `ETag: "1"`

```json
{ "productId": "…", "branch": { "id": "…", "code": "0101", "name": "Central" }, "unitPrice": 1150, "version": 1, "belowCost": false }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `INV_PRICE_BELOW_COST` (409), `VERSION_CONFLICT` (412), `INV_MARGIN_COST_MISSING` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-024-01 | Set, change, remove; history, audit, the product page | A product at 1 000 | 1 100 at `"0"`; 1 150 at `"1"`; `null` at `"2"` | `200` with `ETag` 1, 2, then 0 | The product's `branchPrices` shows 1 150 at 0101 and then nothing; three history rows newest first with before and after; the audit event with the reason and the branch | api |
| TC-INV-024-02 | Below the cost, confirmed; a good's price only with `stock_cost.read` | A good with stock at 10.00 a unit | 1 120 (associate 950 net); with `confirmBelowCost`; then 1 110 by a user with `sale_price.update` and without `stock_cost.read`; that user on a service at 0.01; a branch without stock | `409 INV_PRICE_BELOW_COST` with the branch, cost 1 000 and net 950; `200` `belowCost` true; `403 AUTH_FORBIDDEN` `permission` `stock_cost.read` (user decision 2026-12-07); `200` `belowCost` `null`; `200` | The history row marked below cost with the cost; a reader without `stock_cost.read` sees neither the cost nor the mark | api |
| TC-INV-024-03 | Faults | A price at version 1; an inactive branch; company B | `"0"`; no `If-Match`; a price of 0, a reason of 2, an unknown field; no `unitPrice`; the inactive branch; a random branch and product; a user with `product.update` only; B's admin | `412` with `current` 1; `428`; `400` on the three fields; `400 REQUIRED`; `400 REFERENCE_INACTIVE`; `404` twice; `403`; `404` | | api |
| TC-INV-024-04 | Nothing changes | A price of 1 100 | 1 100 again; a removal at a branch with none | `200` with the same version each | One history row and one audit event in all | api |
| TC-INV-024-05 | Set a price on screen (stage 4) | The administrator of the second demo company | "Fijar precio", a price and a reason | The row shows the price, the source "Sucursal" | | e2e |
| TC-INV-024-06 | A margin on the average cost (T-PRICE) | A good with stock at 8.00 | 25 % on `AVERAGE`; then 0 % | `200` 11.95 (ceil(800 × 11 200 / 7 500)), `ETag` 1; `409 INV_PRICE_BELOW_COST` at 8.96 | The history row `MARGIN`, 2 500, `AVERAGE`, 800; the earlier row `TYPED`; a reader without `stock_cost.read` sees the method and source but no margin nor cost; the audit event carries the method and margin | api |
| TC-INV-024-07 | A margin's faults (T-PRICE) | A good without stock; a service | `AVERAGE` on each; `MARGIN` with `unitPrice`, 10 000 and no source; a typed price with `marginBp`; `method` `OTRO`; a margin on the service by a user without `stock_cost.read` | `422 INV_MARGIN_COST_MISSING` twice; `400` on `unitPrice` (`NOT_ALLOWED_VALUE`), `marginBp` (`OUT_OF_RANGE`), `costSource` (`REQUIRED`); `400` on `marginBp`; `400`; `403` `stock_cost.read` | | api |
| TC-INV-024-09 | The method's shape is checked by the database (T-PRICE) | A product | As the application, history rows: `MARGIN` with none of the three, without a source, a cost of 0, a margin of 10 000; `TYPED` with a margin; no method with a source; a method `OTRO` | Each refused by `product_price_change_method_ck` (or its value check) | | api |
| TC-INV-024-08 | A margin on the last net purchase (T-PRICE; in `purchasing`) | A good bought at 10.00 and later at 20.00 net; a good never bought | 20 % on `LAST_PURCHASE`; the same on the other | `200` 28.00; `422 INV_MARGIN_COST_MISSING` `LAST_PURCHASE` | The history row's cost 2 000 and the average 1 500 then | api |

### UC-INV-025: Change a product's base and tier prices

**Goal:** The price manager changes a product's list of prices for every branch that has no price of its own.

**Description:** Replaces the product's tiers as a whole (BR-INV-006), with a reason. For a good, the lowest tier's store-segment price net of IVA is compared with the average cost at each branch where the product has stock and no branch price (BR-INV-026). Writes one history row with no branch (BR-INV-025) and raises the product's version. Since slice 12d this is the only change of the tiers (UC-INV-005 no longer takes them). Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08):** the base price may be asked as a margin on a cost (BR-INV-040): on the average over the branches where the good has stock and no price of its own (BR-INV-026's set), or on the last net purchase; the margin's price replaces the tier from 0 and the tiers above it stay.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Precios por volumen" on a product of the price list, the tiers and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The tiers replaced, the product's `version` + 1; one `product_price_change` row with no branch; an `audit_event` `product.price_tiers_update` (INFO) with the code, the tiers before and after, the reason, `belowCost` and the branches below cost with their average cost.

**Rules:** BR-INV-006, BR-INV-024, BR-INV-025, BR-INV-026, BR-INV-028, BR-INV-040, BR-APR-005

**Prototype:** none: V136 sets the volume prices in its item master and records no history. Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits the tiers, types the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/products/{id}/price-tiers` with the product's `If-Match` |
| 3 | System | Checks `sale_price.update`; validates the body (UC-INV-004's tier checks) |
| 4 | System | In one transaction: locks the product `FOR NO KEY UPDATE` and checks its version; for a good, checks the lowest tier at each branch with stock and no branch price (BR-INV-026) |
| 5 | System | Inserts the history row; raises the product's version; replaces the tiers; writes the audit event |
| 6 | System | Answers `200` with the product (UC-INV-002's shape) and its `ETag` |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's product, a random id, not a UUID: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-006, BR-INV-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`priceTiers`, `reason`), `NOT_ALLOWED_VALUE` (no tier from 0, two tiers from one quantity), `OUT_OF_RANGE` (a quantity or a price outside the limits, more than 10 tiers), `TOO_SHORT`, `TOO_LONG`, `UNKNOWN_FIELD` |
| 2 | System | With `method` `MARGIN`: as UC-INV-024 E2, `priceTiers` taking the place of `unitPrice` (`NOT_ALLOWED_VALUE` when sent) |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

**E4: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update`; for a good's tiers, without `stock_cost.read`, `403` with `params.permission` = `stock_cost.read`, as UC-INV-024 E6 (BR-INV-026, user decision 2026-12-07) |

**E5: Below the average cost** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At one branch or more, without `confirmBelowCost`: `409` with `params.branches` (each branch, the lowest tier, its cost and net price), by branch code; nothing saved. Only a holder of `stock_cost.read` sets a good's tiers (E4) |

**E6: No cost for the margin** (at Step 4) `INV_MARGIN_COST_MISSING` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `AVERAGE` with no stock at any branch without its own price, `LAST_PURCHASE` for a good never bought, or a service: `422` with `params.productId` and `params.costSource`; nothing saved |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same tiers (in any order): `200` with the product as it is, the same version, no history row, no audit event |

#### API Endpoint

`PUT /api/v1/products/{id}/price-tiers`: synchronous. **`If-Match` required** (the product's version). Body: `method` (`TYPED`, the default, or `MARGIN`); for `TYPED` `priceTiers` [{`fromQuantity`, `unitPrice`}]; for `MARGIN` `marginBp` and `costSource` instead; `reason` (5 to 200, one line), `confirmBelowCost` (default false).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "priceTiers": [ { "fromQuantity": 0, "unitPrice": 1050 }, { "fromQuantity": 12000, "unitPrice": 900 } ], "reason": "Lista de enero" }
```

**Sample Response** `200`, `ETag: "5"`: the product.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `INV_PRICE_BELOW_COST` (409), `VERSION_CONFLICT` (412), `INV_MARGIN_COST_MISSING` (422), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-025-01 | Change the tiers; history, audit; nothing changes | A product at 1 000, version 1 | Two tiers out of order with a reason; the same tiers again | `200`, `ETag` 2, base 1 050, tiers ascending; then `200` `ETag` 2 | The history rows (no branch) newest first: the change, then the creation's with no reason; one audit event | api |
| TC-INV-025-02 | Below the cost at a branch without its own price | A good with stock at two branches at 10.00, the second with a price of its own | A lowest tier of 1 120; with `confirmBelowCost`; then a lowest tier of 1 110 by a user with `sale_price.update` and without `stock_cost.read`; that user on a service's tiers | `409` naming only the first branch; `200`; `403 AUTH_FORBIDDEN` `permission` `stock_cost.read` (user decision 2026-12-07); `200` | The history row below cost; the audit event names the branch | api |
| TC-INV-025-03 | Faults | A product at version 1 | No tier from 0; no reason; `"7"`; a user with `product.update` only; a random id | `400 NOT_ALLOWED_VALUE`; `400` on `reason`; `412`; `403`; `404` | | api |
| TC-INV-025-04 | The database's guard | A product | As the owner: a tier changed with no history row; a branch price inserted with none; the history updated or deleted | Each refused | The tier unchanged | api |
| TC-INV-025-05 | Change the tiers on screen (stage 4) | The administrator of the second demo company | "Precios por volumen", a second tier and a reason | The product's page shows the tiers | | e2e |
| TC-INV-025-06 | The base from a margin keeps the tiers above (T-PRICE) | Tiers 20.00 and 18.00 from 10; stock at 8.00 at one branch and at 50.00 at another with its own price | 20 % on `AVERAGE`; then `MARGIN` with `priceTiers` | `200` with tiers 11.20 and 18.00; `400` | The history row `MARGIN` with cost 800 (the branch with its own price left out) | api |

### UC-INV-026: See the price history

**Goal:** Anyone who reads products sees who changed a price, when, from what to what and why.

**Description:** The rows of the price history (BR-INV-025), newest first, filtered by product, branch (or `BASE`, the base and tier changes) and dates (Guatemala's days). Each row shows the product, the branch (none for a base change), the prices before and after, the reason, the below-cost mark and the average cost then (both for `stock_cost.read`), who and when. Serves V136's tab "Historial de cambios" and the product's page. Slice 12d (backend built 2026-12-07, stage 1). **Revised by T-PRICE stage 1 (2026-12-08, 4-K c):** each row also shows how the price was set, `method` (`TYPED`, or `MARGIN`; the rows before read `TYPED`) and the `costSource`, and for `stock_cost.read` the `marginBp` and the `costBasis` (BR-INV-025, BR-INV-040). The batch number and its filter follow with stage 2.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "Historial de cambios", or the prices of a product's page |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-025, BR-INV-026, BR-APR-005

**Prototype:** V136 `PRICE67` L15373-15380 (Fecha, Artículo, Anterior, Nuevo, Usuario, Motivo). Deliberate differences: "Fijación de precios" in "Prototype parity".

**Counts:** none: offset pages with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the filters |
| 2 | Web | Sends `GET /api/v1/price-changes` with the filters and the page |
| 3 | System | Checks `product.read`; validates the parameters; reads the rows ordered, one page plus one row, with the products; names the branches and the users |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `productId` not a UUID, `branchId` neither a UUID nor `BASE`, a date not `YYYY-MM-DD`, `from` after `to`, `batchNumber` not `MP-YYYY-NNNNNN`, a filter repeated: `400 QUERY_PARAM_INVALID`; a sort other than `changedAt`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: No `stock_cost.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `averageCost`, `belowCost`, `marginBp` and `costBasis` are `null` on every row (the mark, since 2026-12-07: it tells how a price compared with the cost); `method` and `costSource` are shown |

#### API Endpoint

`GET /api/v1/price-changes`: synchronous, offset pages. Filters: `productId`, `branchId` (an id or `BASE`), `from`, `to` (dates, both included), and since T-PRICE stage 2 `batchNumber` (`MP-YYYY-NNNNNN`: the rows of one batch, UC-INV-042). Each row carries `batchNumber`, null for a change made alone. Sort: `changedAt` descending (default) or ascending; the last key is the id. An unknown id in a filter answers an empty page.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
  "branch": { "id": "…", "code": "0101", "name": "Central" }, "before": [ { "fromQuantity": 0, "unitPrice": 1100 } ],
  "after": [ { "fromQuantity": 0, "unitPrice": 1150 } ], "reason": "Ajuste de mercado", "belowCost": false, "averageCost": 800,
  "method": "TYPED", "marginBp": null, "costSource": null, "costBasis": null, "batchNumber": null,
  "changedBy": { "id": "…", "name": "Ana López" }, "changedAt": "2026-12-07T15:04:05Z" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-026-01 | Newest first, the filters | Two products created, then a branch price for each | No filter; the branch; today; tomorrow; `sort=changedAt` with `size=1` | Four rows newest first with the user's name; two at the branch; four; none; the oldest with `hasNext` | | api |
| TC-INV-026-02 | Faults and isolation | none | `branchId=otra`; `productId=x`; a bad date; `from` after `to`; `sort=reason`; a user with `stock.read` only; another company | `400` four times; `400 SORT_FIELD_INVALID`; `403`; an empty page | | api |
| TC-INV-026-03 | The history on screen (stage 4) | The administrator of the second demo company, a price set | The tab "Historial de cambios" | The row with Anterior, Nuevo, Usuario and Motivo | | e2e |
| TC-INV-026-04 | The rows of a batch (T-PRICE stage 2) | A batch of one line; a branch price set alone | `batchNumber` of the batch; the product set alone; a number no batch has | The batch's row only; the single change with `batchNumber` null; an empty page | | api |

### UC-INV-027: See the pricing settings

**Goal:** The price manager sees the company's discount rate of each customer segment and who changed them.

**Description:** The rates of the three segments that carry a discount, in basis points (BR-SAL-024): `socioBp` (500 while the company has never changed it), `empleadoBp` and `institucionalBp` (0), the settings' version (0 while never changed), and the latest 50 changes of any rate, newest first, each with its segment, the rate before and after, its reason, who and when. PUBLICO and ANTERIOR have no rate. Slice 12d (backend built 2026-12-07, stage 1) as revised by T-PRICE stage 5 (R-14 b: a rate per segment, with its history).

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Descuentos por segmento" |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-SAL-024, BR-APR-005

**Prototype:** V231's rates by segment (`ClientesAR`, L28189-28192, edited L28540-28546); V136 hard-coded 5 % (`PRICE_LISTS57` L11354).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Descuentos por segmento" |
| 2 | Web | Sends `GET /api/v1/price-settings` |
| 3 | System | Checks `product.read`; reads the company's row (or the defaults) and the latest changes |
| 4 | System | Answers `200` with the settings and their `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: A query parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400` with `params.param` |

#### Alternative Flows

**A1: Never changed** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `socioBp` 500, `empleadoBp` 0, `institucionalBp` 0, `version` 0, `updatedAt` and `updatedBy` `null`, `changes` empty |

#### API Endpoint

`GET /api/v1/price-settings`: synchronous.

**Sample Response** `200`, `ETag: "0"`

```json
{ "socioBp": 500, "empleadoBp": 0, "institucionalBp": 0, "version": 0, "updatedAt": null, "updatedBy": null, "changes": [] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-027-01 | The default rates and, after changes, the history | A new company | `GET`; after UC-INV-028 | `200` 500 / 0 / 0 at `ETag` 0; then the new rates and the changes newest first | `changes` carry segment, before, after, reason and author | api |

### UC-INV-028: Change a segment's discount rate

**Goal:** The price manager sets the discount one customer segment gets (SOCIO, EMPLEADO or INSTITUCIONAL).

**Description:** Sets the rate of one segment, 0 to 5 000 basis points, with a reason of 5 to 200 characters (BR-SAL-024). The first change creates the company's row. The price list follows at once (its store-segment price is at the higher of the SOCIO's and the EMPLEADO's rates, BR-INV-026); a sale already issued keeps the segment and the rate it stored. Slice 12d (backend built 2026-12-07, stage 1) as revised by T-PRICE stage 5: a segment and a reason replace the single associate rate, and every change writes a history row the database proves.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Descuentos por segmento", a segment's rate and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The segment's rate set, `version` + 1 (1 on the first change); one `price_setting_change` row; an `audit_event` `price_setting.update` (INFO) with the segment, the rate before and after and the reason.

**Rules:** BR-SAL-024, BR-APR-005

**Prototype:** V231 edits the rates with `client.approve` and from 0 to 100 % (L28540-28546); here 0 to 50 %, with `sale_price.update` and a reason (R-14 b).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a segment, types its rate as a percentage and a reason, "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/price-settings` with the segment, the basis points, the reason and the `If-Match` it read |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: locks the company's row (or inserts it at version 1, `ON CONFLICT DO NOTHING`), checks the version, writes the history row, updates the row, writes the audit event |
| 5 | System | Answers `200` with the settings and their `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` (also for a first change that lost the race to another); no `If-Match`: `428` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`segment`, `rateBp`, `reason`), `INVALID_FORMAT` (a segment other than `SOCIO`, `EMPLEADO` or `INSTITUCIONAL`; a rate that is not an integer), `OUT_OF_RANGE` (a rate below 0 or above 5 000), `TOO_SHORT` and `TOO_LONG` (the reason, 5 to 200), `UNKNOWN_FIELD` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The segment's rate is already that: `200` with the settings as they are, no history row, no audit event, the same `ETag` |

#### API Endpoint

`PATCH /api/v1/price-settings`: synchronous, JSON merge patch. **`If-Match` required** (`"0"` while never set). Body: `segment`, `rateBp` (0 to 5 000) and `reason`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "segment": "SOCIO", "rateBp": 750, "reason": "Acuerdo de la gerencia" }
```

**Sample Response** `200`, `ETag: "1"`: the settings, with the change first in `changes`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-028-01 | Change, the list follows, the history, nothing changes | A product at 1 000 | SOCIO 1 000 bp at `"0"`; SOCIO 750 at `"1"`; EMPLEADO 1 200 at `"2"`; SOCIO 750 again at `"3"` | `200` `ETag` 1, 2, 3; `200` `ETag` 3 | The store-segment price 925, then 880 (the higher rate); three audit events; three history rows newest first | api |
| TC-INV-028-02 | Faults; another company | none | 5 001; an unknown segment with a short reason; no reason; `"3"`; a user with `product.update` only; a rate equal to the current; 0 at `"0"` | `400` on the field; `400`; `400`; `412`; `403`; `200` same `ETag`; `200` | Another company still at 500 | api |
| TC-INV-028-03 | The database proves each change has its history row | A company with a row | As the application role: a rate changed with no history row; with a row recording another change; with its own; as the owner: edit and delete a history row | The first two refused at commit; the third kept; the owner's refused | | api |
| TC-INV-028-04 | Change a rate on screen (stage 5) | The administrator of the second demo company | "Descuentos por segmento", SOCIO 7.5 %, a reason, "Guardar" | The price list shows the store-segment prices at the higher rate; the history lists the change | | e2e |

### UC-INV-029: See the margin-light rules

**Goal:** The price manager sees which thresholds colour each part of the catalogue and who changed them.

**Description:** The company's rule (the root's), the effective rule at the root (its own, else 2 000 / 3 000), every catalogue node in path order with its own rule if any and the rule in force for it (its own, else the nearest node's above, else the root's, else the default, BR-INV-027), and the latest 100 changes of any rule, newest first. Serves V231's tab "Semáforo de márgenes". T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Inventario › Fijación de precios", the tab "Semáforo de márgenes" |

**Preconditions:** Permission `stock_cost.read` (the thresholds tell what margin the company holds acceptable).

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231 margin rules per catalogue path (L6861-6870), their editor (L25070).

**Counts:** none: one company's catalogue (a few hundred nodes at most) and its rules, unpaged; the record capped at 100 rows.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab |
| 2 | Web | Sends `GET /api/v1/margin-light-rules` |
| 3 | System | Checks `stock_cost.read`; refuses any query parameter; reads every rule, every node by path (active or not), the latest 100 changes; names the users |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: A query parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

**A1: No rule anywhere** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `root` `null`, `rootEffective` 2 000 / 3 000 `DEFAULT`, every node's `rule` `null` and `effective` the default |

#### API Endpoint

`GET /api/v1/margin-light-rules`: synchronous, unpaged. Nodes by `path` (the catalogue's order); the record by `changedAt` descending, then id descending.

**Sample Response** `200`

```json
{ "root": { "startBp": 1000, "endBp": 2000, "version": 2, "updatedAt": "…", "updatedBy": { "id": "…", "name": "Ana López" } },
  "rootEffective": { "startBp": 1000, "endBp": 2000, "source": "ROOT", "nodeId": null },
  "nodes": [ { "node": { "id": "…", "code": "AB", "name": "Abarrotes", "path": "AB", "level": 1, "parentId": null, "active": true },
      "rule": { "startBp": 1500, "endBp": 2500, "version": 1, "updatedAt": "…", "updatedBy": { "id": "…", "name": "Ana López" } },
      "effective": { "startBp": 1500, "endBp": 2500, "source": "NODE", "nodeId": "…" } } ],
  "history": [ { "id": "…", "node": { "id": "…", "code": "AB", "name": "Abarrotes", "path": "AB", "level": 1, "parentId": null, "active": true },
      "before": null, "after": { "startBp": 1500, "endBp": 2500 }, "reason": "Abarrotes", "changedBy": { "id": "…", "name": "Ana López" },
      "changedAt": "…" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-029-01 | The rules, each node's effective rule, the record | A class AB with a family BEB, no rule; then a rule on AB | `GET` before and after | Before: `root` `null`, the default, the nodes by path; after: AB's own rule at version 1, BEB's effective rule AB's (`NODE`), the record's row with no `before` and the reason | | api |
| TC-INV-029-02 | The tab on screen | The administrator of the second demo company | "Semáforo de márgenes" | The root's rule, and the classes and families with the rule in force on each | | e2e |

### UC-INV-040: Set a margin-light rule

**Goal:** The price manager sets the thresholds of the lights for the company or for a part of the catalogue.

**Description:** Sets or changes the rule of a node (or of the company, `root`) with a start and an end in basis points and a reason; UC-INV-043 clears it. Each change writes a record row (BR-INV-027) and an audit event. A rule may be set on an inactive node. T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Semáforo de márgenes", "Editar regla" on the root or a node, the thresholds and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The rule inserted (version 1) or changed (version + 1); one `margin_light_rule_change` row; an `audit_event` `margin_light_rule.update` (INFO), entity type `margin_light_rule`, entity id the node's (the company's id for the root), with the bands before and after and the reason.

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231's margin rule editor (L25070).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar regla", the start and end (percent), the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/margin-light-rules/{nodeId or root}` with the `If-Match` of the rule's version (`"0"` when the node has none of its own) |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: reads the node (any state; another company's answers `404`); locks its rule row and checks the version |
| 5 | System | Inserts or updates the rule; inserts the record row; writes the audit event |
| 6 | System | Answers `200` with the node, the bands and the version (`ETag`) |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's node, a random id, neither a UUID nor `root`: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`startBp`, `endBp`, `reason`), `OUT_OF_RANGE` (a threshold outside 0 to 9 999), `NOT_ALLOWED_VALUE` on `endBp` (not above the start), `TOO_SHORT` or `TOO_LONG` (`reason` outside 5 to 200 after trimming), `INVALID_FORMAT` (a line break in the reason), `UNKNOWN_FIELD` |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the rule's (0 when none): `412` with `params.current`; two first rules at once: the second `412`; no `If-Match`: `428` |

**E4: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same thresholds: `200` at the same version, no record row, no audit event |

#### API Endpoint

`PUT /api/v1/margin-light-rules/{id}`: synchronous; `{id}` is a catalogue node's id or `root`. **`If-Match` required**: the rule's version, `"0"` when none. `Idempotency-Key` not used (guarded by the version). Body: `startBp`, `endBp` (0 to 9 999, start below end), `reason` (5 to 200, one line).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `PUT …/margin-light-rules/root`, `If-Match: "0"`

```json
{ "startBp": 1500, "endBp": 2500, "reason": "Regla general de la empresa" }
```

**Sample Response** `200`, `ETag: "1"`

```json
{ "nodeId": null, "startBp": 1500, "endBp": 2500, "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-040-00 | The margin formula (BR-INV-040) | none | `priceFor` | 11.95, 8.96, 11.20, 112.00 | | unit |
| TC-INV-040-01 | Set, change, nothing changes; the record, the audit | A class AB | root 10 %/20 %; 12 %/20 %; the same; AB 15 %/25 % | `ETag` 1, 2, 2; AB 1 | Three record rows newest first, the first with no `before`; three update events | api |
| TC-INV-040-02 | Faults | A rule on AB at 1 | Start = end with a reason of 3; −1 and 10 000; an unknown field; no `If-Match`; `"0"`; a random id; `abc`; a user with `stock_cost.read` only; a reader without `stock_cost.read`; a query parameter | `400` on `endBp` and `reason`; `400`; `400`; `428`; `412` `current` 1; `404`; `404`; `403`; `403` on the `GET`; `400` | | api |
| TC-INV-040-03 | Tenant isolation | Companies A and B, a node and a root rule in A | B sets a rule on A's node; B reads | `404`; B sees no root, no node, no record | | api |
| TC-INV-040-04 | The database's guards | A root rule 1 %/2 % | As the owner: the record updated or deleted; the rule's start moved past its end; its version raised by 2. As the application: the rule changed with no record row, with one whose thresholds after differ, with its matching row; deleted with none, with its row; a root rule inserted with none | Each refused but the two with their matching row | The record's guard `margin_light_rule_history_tg` names BR-INV-027 | api |
| TC-INV-040-05 | Set and clear a rule on screen | The administrator of the second demo company | "Editar regla" on a family of the demo catalogue, 15 % and 25 %, a reason; then "Usar regla superior" (UC-INV-043) with a reason | The family shows its own rule ("Regla propia") and the change in the record, then no rule of its own | | e2e |

### UC-INV-041: Preview a price batch

**Goal:** The price manager sees, before publishing, what a set of new prices does to each product's margin and light.

**Description:** For one list (the base prices, or one branch) and up to 500 products, picked by ids or by a catalogue node and a search, the server computes each product's proposed price, by one method for the whole batch: typed prices (each line's own, or its current price when none is typed yet) or one margin on one cost source (BR-INV-040). It answers per line the current and the proposed price, the cost the margin is taken on (and the average cost), the proposed price's net of IVA, the gain per unit and the margin over the average cost, the light (BR-INV-027), the below-cost mark (BR-INV-026), and the version the publish must carry (the branch price's for a branch, the product's for the base). A line whose cost is missing for a margin is answered with its problem, not refused. Nothing is written. V231's "Modificar precios" matrix (L24652ff.), without its Excel load (N-3b). T-PRICE stage 2.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Modificar precios": the list, the products, the method, "Ver propuesta" |

**Preconditions:** Permissions `sale_price.update` and `stock_cost.read` (the preview shows costs).

**Postconditions (Success):** None (nothing written, no audit event).

**Rules:** BR-INV-040, BR-INV-026, BR-INV-027, BR-INV-028, BR-APR-005

**Prototype:** V231 "Modificar precios" (L24398, L24611ff.: `evaluate`, `targetPrice` L24411-24414).

**Counts:** none: at most 500 lines.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the list (base or a branch), the products (a class, family or subfamily and a search, or the products ticked), the method and, for a margin, the margin and the cost source; "Ver propuesta" |
| 2 | Web | Sends `POST /api/v1/price-batches/preview` |
| 3 | System | Checks both permissions; validates the body; reads the branch (any state), the products (active and for sale, by ids or under the node and matching the search, in code order, at most 500) |
| 4 | System | Per product: the current price of the list, the proposed price (typed, or BR-INV-040 on the chosen cost), the average cost (the branch's, or for the base the average over the branches it applies to with stock), the last net purchase (BR-INV-028), the net, gain, margin, light and below-cost mark of the proposed price, and the version |
| 5 | System | Answers `200` with the lines in product code order and the totals (lines, below cost, with a problem) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` or `stock_cost.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`method`; `marginBp` and `costSource` for `MARGIN`; a selection: `productIds`, `nodeId` or `q`), `NOT_ALLOWED_VALUE` (`marginBp`, `costSource` with `TYPED`; `prices` with `MARGIN`; `productIds` with `nodeId` or `q`; a product twice), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999; a typed price outside 1 to 99 999 999 999), `TOO_LONG` (`productIds` or `prices` above 500), `INVALID_FORMAT`, `UNKNOWN_FIELD` |

**E3: Too many products** (at Step 3) `VALIDATION_FAILED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A node and search that pick more than 500 products: `400` with `TOO_LONG` on `nodeId` and `params.max` 500 |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch or the node another company's or unknown: `404`; a product id among `productIds` another company's or unknown: its line answered with `problem` `RESOURCE_NOT_FOUND` |

#### Alternative Flows

**A1: A line with a problem** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product with no cost of the chosen source: `problem` `INV_MARGIN_COST_MISSING`, no proposed price; inactive or not for sale (picked by id): `problem` `INV_PRODUCT_NOT_FOR_SALE`; a margin whose price passes the highest price: `problem` `VALIDATION_FAILED`. The other lines are answered |

**A2: A service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No cost, no margin, no light; a margin on it has `problem` `INV_MARGIN_COST_MISSING` |

#### API Endpoint

`POST /api/v1/price-batches/preview`: synchronous, writes nothing (`Idempotency-Key` not used). Body: `branchId` (null or absent: the base list), `method` (`TYPED` or `MARGIN`), `marginBp` and `costSource` (with `MARGIN`), the selection: `productIds` (1 to 500) or `nodeId` and/or `q` (a search on code, name and barcode), and with `TYPED` `prices` (`[{productId, unitPrice}]`, up to 500; a product with none is proposed at its current price).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE", "nodeId": "…", "q": null }
```

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Central" }, "vatRateBp": 1200, "method": "MARGIN", "marginBp": 2500,
  "costSource": "AVERAGE",
  "lines": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "version": 0, "currentPrice": 1100, "proposedPrice": 1195, "costBasis": 800, "averageCost": 800,
    "lastPurchase": { "unitCost": 780, "date": "2026-12-01", "invoiceNumber": "CMP-2026-000004", "supplierName": "…" },
    "netPrice": 1067, "gain": 267, "marginBp": 2502, "light": "GREEN", "belowCost": false, "problem": null } ],
  "lineCount": 1, "belowCostCount": 0, "problemCount": 0 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-041-01 | A margin and typed prices | A class with a family; a good in each, one with stock at 8.00 at the branch; a good outside | A margin of 25 % on the average by the class; typed prices by ids for the base list | The class's two goods in code order: 11.95 proposed, cost 8.00, net 10.67, gain 2.67, margin 25.02 %, green; the other with `INV_MARGIN_COST_MISSING` and no price, `problemCount` 1; then 7.00 and the current 5.00, the product's version, 7.00 below cost and red; nothing written | BR-INV-040, BR-INV-026 | api |
| TC-INV-041-02 | A preview's faults | A good | Fields of the wrong method, a product twice, an unknown field; no selection; prices with a margin; 501 ids; a user without `stock_cost.read`; one without `sale_price.update`; an unknown branch; an unknown node; another company's product | `400` with every field error; `400`; `400`; `400 TOO_LONG`; `403` naming `stock_cost.read`; `403`; `404`; `404`; a line with `RESOURCE_NOT_FOUND` | BR-INV-040, BR-APR-005, ADR-0004 | api |

### UC-INV-042: Publish a price batch

**Goal:** The price manager sets the prices of many products of one list at once, with one reason, all or none.

**Description:** Publishes the lines of a batch for one list (the base prices, or one branch), at most 500: each line a product, its version as previewed (UC-INV-041) and its price, typed or asked as a margin on a cost source (BR-INV-040), with one reason for the whole batch and one confirmation for its lines below cost (BR-INV-026, c-67 a). In one transaction it locks the products in id order, checks every line, takes the batch's number `MP-YYYY-NNNNNN` (BR-NUM-002), writes the batch, each price and one history row per line naming the batch (BR-INV-025), and one audit event. Any line refused refuses the batch, nothing written, and the answer names the first line refused (`INV_PRICE_BATCH_LINE_REFUSED`). A base line changes the base price only (tier 0); the higher tiers stay (UC-INV-025's margin). A batch never removes a price. One person's act, with no approval (c-64 a; V231 L24831). T-PRICE stage 2.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Modificar precios": after "Ver propuesta", the reason, the confirmation of the lines below cost, "Publicar precios" |

**Preconditions:** Permissions `sale_price.update` and `stock_cost.read`.

**Postconditions (Success):** One `price_batch` with its number, list, reason, line count and below-cost count; per line the branch price inserted or changed (version + 1), or for the base the product's tier 0 replaced and the product's version + 1; one `product_price_change` per line with the batch, the method, the margin, cost source and basis, the below-cost mark and the average cost at the branch (BR-INV-025); one `audit_event` `price_batch.publish` (INFO), entity type `price_batch`, entity id the batch's, with its number, list, reason, counts and each line's product code, price before and after.

**Rules:** BR-INV-040, BR-INV-024, BR-INV-025, BR-INV-026, BR-NUM-002, BR-APR-005

**Prototype:** V231 "Modificar precios", "Publicar" (L24831; its `MP-000001` without a year, L6959, is replaced by BR-NUM-002's format).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reviews the proposal, writes the reason, confirms the lines below cost if any, "Publicar precios" |
| 2 | Web | Sends `POST /api/v1/price-batches` with an `Idempotency-Key` |
| 3 | System | Checks both permissions; validates the body |
| 4 | System | In one transaction: locks the products `FOR NO KEY UPDATE` in id order; reads the branch `FOR SHARE` (active, for a branch list); per line in the order sent: the product active and for sale, its version (the branch price's, 0 when none; the product's for the base), the price (typed, or BR-INV-040 on the cost of the chosen source now), the below-cost check at the branch (or at every branch the base applies to) |
| 5 | System | Takes the number `MP` of today's year; inserts the batch; per line inserts the history row and writes the price; writes the audit event |
| 6 | System | Answers `201` with the batch: its number, list, reason, counts, and per line the product, the price before and after, the new version and the below-cost mark |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` or `stock_cost.read` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-024, BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer, line fields as `lines[i].field`: `REQUIRED` (`reason`, `lines`; a line's `productId`, `version`; `unitPrice` with `TYPED`; `marginBp` and `costSource` with `MARGIN`), `NOT_ALLOWED_VALUE` (`unitPrice` with `MARGIN`; `marginBp`, `costSource` with `TYPED`; a product twice), `OUT_OF_RANGE` (`marginBp` outside 0 to 9 999; `unitPrice` outside 1 to 99 999 999 999; a negative version), `TOO_SHORT`/`TOO_LONG` (`reason` outside 5 to 200; `lines` empty or above 500), `INVALID_FORMAT`, `UNKNOWN_FIELD` |

**E3: A line refused** (at Step 4) `INV_PRICE_BATCH_LINE_REFUSED` (BR-INV-040)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first line refused, nothing written, no number taken: `422` with `line` (its position, from 0), `productId`, `reason` and `reasonParams`: `RESOURCE_NOT_FOUND` (another company's or unknown product), `INV_PRODUCT_NOT_FOR_SALE` (inactive or not for sale), `VERSION_CONFLICT` (`current`: someone changed that price since the preview), `INV_MARGIN_COST_MISSING` (`costSource`), `VALIDATION_FAILED` (a margin's price above the highest price) |

**E4: Below cost, not confirmed** (at Step 4) `INV_PRICE_BELOW_COST` (BR-INV-026)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Lines whose store-segment price net of IVA falls below the average cost, without `confirmBelowCost`: `409` with `params.lines`, each `{line, productId, branches: [{branch, unitPrice, averageCost, netPrice}]}`; nothing written |

**E5: The branch** (at Step 4) `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's or unknown branch: `404`; an inactive branch: `400` with `REFERENCE_INACTIVE` on `branchId` |

#### Alternative Flows

**A1: A replay** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same `Idempotency-Key` and body: the stored answer, nothing written again (API_CONVENTIONS.md, section 8) |

**A2: A line that changes nothing** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line at the price it already has is left out: it writes no history row and its version stays (BR-INV-025: a change that changes nothing writes no row); the batch counts only the lines it changes. When every line is at its price already the batch changes nothing: `400` `VALIDATION_FAILED` with `NOT_ALLOWED_VALUE` on `lines`, nothing written, no number taken |

#### API Endpoint

`POST /api/v1/price-batches`: synchronous, one transaction; **`Idempotency-Key` required**. Body: `branchId` (null or absent: the base list), `reason` (5 to 200, one line), `confirmBelowCost` (default false), `lines` (1 to 500): `productId`, `version`, `method` (`TYPED` default, or `MARGIN`), `unitPrice` (with `TYPED`), `marginBp` and `costSource` (with `MARGIN`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "reason": "Ajuste de márgenes de bebidas", "confirmBelowCost": false,
  "lines": [ { "productId": "…", "version": 0, "method": "MARGIN", "marginBp": 2500, "costSource": "AVERAGE" },
             { "productId": "…", "version": 3, "method": "TYPED", "unitPrice": 1500 } ] }
```

**Sample Response** `201`, `Location: /api/v1/price-changes?batchNumber=MP-2026-000001`

```json
{ "id": "…", "number": "MP-2026-000001", "branch": { "id": "…", "code": "0101", "name": "Central" },
  "reason": "Ajuste de márgenes de bebidas", "lineCount": 2, "belowCostCount": 0,
  "lines": [ { "product": { "id": "…", "code": "AB-001", "name": "Agua 600 ml", "kind": "PRODUCTO", "unit": "unidad" },
    "before": 1100, "after": 1195, "version": 1, "method": "MARGIN", "belowCost": false } ],
  "createdBy": { "id": "…", "name": "Ana López" }, "createdAt": "2026-12-08T15:04:05Z" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400; also a missing `Idempotency-Key`), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `INV_PRICE_BATCH_LINE_REFUSED` (422), `INV_PRICE_BELOW_COST` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-042-01 | A branch batch | Two goods, one with stock at 8.00 at the branch, the other with a branch price of 21.00 | A margin line (25 %, average) and a typed line (23.00), an `Idempotency-Key`; the same again; another batch | `201`, `MP-YYYY-000001`, `Location` to the history by number; 11.95 and 23.00, versions 1 and 2; two history rows with the batch's number and reason; the list shows the new prices; one audit event; the replay answers the same batch and writes nothing; the next batch takes `-000002` | BR-INV-040, BR-NUM-002, BR-INV-025 | api |
| TC-INV-042-02 | A base batch keeps the higher tiers | A good with tiers 15.00 and 13.00 (from 12), stock at 8.00 at one branch | A base margin line of 30 % | 12.80 (ceil of 800 × 11 200 / 7 000); the product's version + 1; tiers 12.80 and 13.00; the history row with the batch and the cost basis | BR-INV-040, BR-INV-024 | api |
| TC-INV-042-03 | A refused line, below cost, nothing to change | Goods with and without stock, an inactive one | A stale version on the second line; a margin with no cost; an inactive product; an unknown product; a line below cost, without and then with the confirmation; a batch at its prices; a batch with one line at its price | `422 INV_PRICE_BATCH_LINE_REFUSED` with `line`, `productId`, `reason` (`VERSION_CONFLICT` with `current`, `INV_MARGIN_COST_MISSING`, `INV_PRODUCT_NOT_FOR_SALE`, `RESOURCE_NOT_FOUND`), no batch and no `MP` counter; `409 INV_PRICE_BELOW_COST` with `lines`, then `201` with `belowCostCount` 1; `400` on `lines`; `201` with one line | BR-INV-040, BR-INV-026, BR-INV-025 | api |
| TC-INV-042-04 | A batch's faults | A good | Wrong fields on two lines; no lines; no `Idempotency-Key`; a user without `stock_cost.read`; an unknown branch; an inactive branch; a bad batch number in the history | `400` with every field error (`reason`, `lines[i].…`); `400`; `400`; `403`; `404`; `400 REFERENCE_INACTIVE`; `400 QUERY_PARAM_INVALID` | BR-INV-040, BR-APR-005 | api |
| TC-INV-042-05 | Tenant isolation | Two companies, a batch in the first | The second company names the first's product; reads the history by the first's number; publishes its own | `422` with `RESOURCE_NOT_FOUND`; no rows; its own batch takes the same number in its own series | ADR-0004, BR-NUM-002 | api |
| TC-INV-042-06 | The database proves a batch | A published batch | As the owner, change or delete the batch; as the application, a row into an earlier transaction's batch, a batch whose count or a row's reason does not match | Each refused naming BR-INV-040; a matching batch commits | BR-INV-040 | api |
| TC-INV-042-07 | 500 lines in one transaction | 500 goods with stock at a branch | The preview of the 500 and their publish; a 501st product | Both answered, timed and printed for the report; 500 history rows; the 501st selection `400 TOO_LONG` on `q` | BR-INV-040 | api |
| TC-INV-042-08 | A batch on screen | The administrator of the second demo company | "Modificar precios": a family, typed prices, "Ver propuesta", a reason, "Publicar precios" | The history opens on the batch's number with its rows | BR-INV-040 | e2e |

### UC-INV-043: Clear a margin-light rule

**Goal:** The price manager returns a part of the catalogue (or the company) to the rule above it.

**Description:** Deletes the rule of a node, or of the company (`root`), with a reason ("Usar regla superior"): the node's items take the rule of the nearest node above with one, else the company's, else 2 000 / 3 000 (BR-INV-027). Writes a record row with no thresholds after and an audit event. T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Semáforo de márgenes", "Usar regla superior" on a node or the root with a rule of its own, a reason, "Usar regla superior" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The rule deleted; one `margin_light_rule_change` row with no `after`; an `audit_event` `margin_light_rule.clear` (INFO), entity type `margin_light_rule`, entity id the node's (the company's id for the root), with the bands before and the reason.

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231's margin rule editor (L25070).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Usar regla superior", a reason, confirms |
| 2 | Web | Sends `DELETE /api/v1/margin-light-rules/{nodeId or root}` with `{reason}` and the rule's `If-Match` |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: reads the node (another company's answers `404`); locks its rule row and checks the version; deletes it; inserts the record row; writes the audit event |
| 5 | System | Answers `204` |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's node, a random id, neither a UUID nor `root`: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED`, `TOO_SHORT`, `TOO_LONG` or `INVALID_FORMAT` on `reason`; `UNKNOWN_FIELD` |

**E3: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the rule's: `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: No rule there** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `204`, nothing written (whatever the version sent) |

#### API Endpoint

`DELETE /api/v1/margin-light-rules/{id}`: synchronous; `{id}` is a catalogue node's id or `root`. **`If-Match` required**: the rule's version. Body: `reason` (5 to 200, one line). As UC-TRE-023's removal of a match, a `DELETE` with a body.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `DELETE …/margin-light-rules/{id}`, `If-Match: "1"`

```json
{ "reason": "Usar la regla de la empresa" }
```

**Sample Response** `204`, no body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-043-01 | Clear, clear again | A root rule; a rule on AB at 1 | Clear AB at `"1"`; again at `"0"` | `204` twice | AB's effective rule the root's; the record's newest row with no `after` and AB's thresholds before; one clear event | api |
| TC-INV-043-02 | Faults | A rule on AB at 1 | A reason of 3; `"5"`; a user with `stock_cost.read` only; a random id | `400`; `412`; `403`; `404` | | api |

### UC-INV-019: List the opening loads

**Goal:** See the opening loads of stock the company has recorded, live and voided.

**Description:** Lists the loads (BR-INV-021) with their number, branch, cut date, counter account, lines, total and status, newest cut date first. Slice 12f.

| Field | Value |
|---|---|
| Primary Actor | Reader (with costs) |
| Trigger | "Inventarios" › "Carga inicial" |

**Preconditions:** Permission `stock_cost.read` (a load's lines are values at cost).

**Postconditions (Success):** None (a read).

**Rules:** BR-INV-021, BR-APR-005

**Prototype:** V136 has no list of loads: a load is one item (`INV60` `opening()`, L13417), seen only on the kardex.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Carga inicial", may filter by branch, status and cut dates |
| 2 | Web | Sends `GET /api/v1/stock-openings` with the filters |
| 3 | System | Checks `stock_cost.read`; reads the page of loads of the tenant, newest cut date first |
| 4 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid query** (at Step 3) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a filter that is not a date, a status or an id; `from` after `to`; a sort field outside the whitelist; a size outside 1..200 |

#### API Endpoint

`GET /api/v1/stock-openings`: synchronous, offset pagination (`page`, `size`, default 50, at most 200). Filter whitelist: `branchId`, `status` (`CONTABILIZADA`, `ANULADA`), `from`, `to` (the cut date, ISO). Default sort `-cutDate,-number`; sortable `cutDate`, `number` (the last key the number, unique). Served by `stock_opening (tenant_id, cut_date DESC, number DESC)`.

**Counts:** none (`hasNext`): a company records a few dozen loads once.

**Sample Response** `200`

```json
{ "items": [ { "id": "0194…", "number": "INI-2026-000002", "branch": { "id": "…", "code": "SUC-02", "name": "Zona 10" },
  "cutDate": "2026-12-01", "counterAccount": { "id": "…", "code": "311010101", "name": "Capital social" },
  "costCenter": null, "lineCount": 3, "total": 1250000, "status": "CONTABILIZADA", "source": "CSV",
  "createdAt": "2026-12-08T15:00:00Z", "createdBy": { "id": "…", "name": "Ana López" } } ],
  "page": { "number": 0, "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-019-01 | Default order with a tie; filters | Three loads: two on one cut date, one voided | No query; `status=ANULADA`; `branchId`; `from`/`to` | `200` | Cut date descending, then number descending; each filter narrows | api |
| TC-INV-019-02 | Invalid sort; no permission; another company | A load of another company | `sort=total`; a user with `stock.read` only; the list | `400` `SORT_FIELD_INVALID`; `403`; `200` | The other company's load is absent | api |
| TC-INV-019-03 | The list on screen (stage 4) | A load the spec records on fresh goods of the second company | "Inventarios" › "Carga inicial" | The load with its number, branch, cut date and total | | e2e |

### UC-INV-020: See an opening load

**Goal:** See one load: its lines, its entry and, when voided, who voided it and why.

**Description:** The load with its lines in line order (product, quantity, value and unit cost), its entry's number and state with its reversal, and the void's reason, time and person. Slice 12f.

| Field | Value |
|---|---|
| Primary Actor | Reader (with costs) |
| Trigger | A load on the list |

**Preconditions:** Permission `stock_cost.read`.

**Postconditions (Success):** None (a read).

**Rules:** BR-INV-021, BR-INV-022, BR-APR-005

**Prototype:** none (V136 has no load document).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a load |
| 2 | Web | Sends `GET /api/v1/stock-openings/{id}` |
| 3 | System | Checks `stock_cost.read`; reads the load, its lines and its entry's state (`ledger.api.Postings.states`) |
| 4 | System | Answers `200` with the load and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: no such load, or another company's (ADR-0004) |

#### API Endpoint

`GET /api/v1/stock-openings/{id}`: synchronous. `ETag` the load's `version`.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "0194…", "version": 1, "number": "INI-2026-000002", "branch": { "id": "…", "code": "SUC-02", "name": "Zona 10" },
  "cutDate": "2026-12-01", "counterAccount": { "id": "…", "code": "311010101", "name": "Capital social" }, "costCenter": null,
  "lineCount": 1, "total": 1250000, "status": "CONTABILIZADA", "source": "MANUAL",
  "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-BEB-00001", "name": "Agua pura 600 ml", "unit": "unidad" },
               "quantity": 100000, "value": 1250000, "unitCost": 12500 } ],
  "entry": { "id": "…", "number": "AP-2026-000003", "status": "POSTED", "reversalId": null, "reversalNumber": null },
  "voidReason": null, "voidedAt": null, "voidedBy": null,
  "createdAt": "2026-12-08T15:00:00Z", "createdBy": { "id": "…", "name": "Ana López" } }
```

`unitCost` is the line's value per unit, cents, round half up (`value × 1 000 / quantity`), for display only; the line's value is what posts.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-020-01 | A load and a voided one | A load of two lines; another voided | Both ids | `200` | Lines in order with their unit cost; the entry's number; the voided one's reason, person and reversal number | api |
| TC-INV-020-02 | Another company's id; no permission | A load of another company | Its id; a user with `stock.read` only | `404`; `403` | | api |

### UC-INV-021: Record an opening load

**Goal:** Put the stock a company already holds at one branch into the books when it starts on BBA CORE.

**Description:** Records a load of 1 to 499 lines for one branch and one cut date, typed or read by the browser from a CSV; saving posts it at once (c-23 a): the load takes its `INI` number, each product's inventory account is fixed, one AP entry posts (each line's value debited on its product's inventory account, the total credited on the counter account the load names) and each line enters the stock as an `APERTURA` (BR-INV-021). Slice 12f (c-70 b, a-29 c; the counter account equity only, provisional on a-59 b).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Carga inicial" › "Nueva carga" › "Registrar carga", confirmed |

**Preconditions:** Permission `stock_opening.create`. The company has an open period for the cut date.

**Postconditions (Success):** One `stock_opening` `CONTABILIZADA` with its lines, `version` 1; one entry AP, origin `INVENTORY`, document `STOCK_OPENING`; one `APERTURA` per line; each product's inventory account fixed; an `audit_event` `stock_opening.create` (INFO) with the number, branch, cut date, counter account, line count, total and source (the lines are the load's own record).

**Rules:** BR-INV-021, BR-INV-015, BR-INV-001, BR-INV-009, BR-JRN-010, BR-NUM-001, BR-NUM-002, BR-DIM-002, BR-APR-005

**Prototype:** V136 `INV60` `opening()` (L13417): one item at one branch, refused while the branch has movements of it or the item has no inventory account; an `AJUSTE_ENTRADA` and an entry against an equity account.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the branch, the cut date, the counter account and, with `dimension.read`, a cost centre; types the lines or imports a CSV (the browser reads it and shows unknown codes and repeated rows first); sees the entry's preview; "Registrar carga", confirms |
| 2 | Web | Sends `POST /api/v1/stock-openings` with an `Idempotency-Key` |
| 3 | System | Checks `stock_opening.create`; validates the body: 1 to 499 lines, each product once, quantities and values above zero, the cut date not after today (Guatemala) |
| 4 | System | In one transaction: locks the branch and the cost centre `FOR SHARE` (each active); reads the counter account (an active posting equity account, no system role, no bank account's) |
| 5 | System | Locks the products `FOR NO KEY UPDATE` in id order; each is the company's, active and a `PRODUCTO`; fixes each one's inventory account (BR-INV-015); a product for which none resolves is refused |
| 6 | System | Under those locks, checks that no product has a movement at the branch other than a voided load's pair, and that the cut date is not before such a pair's date |
| 7 | System | Takes the number `INI-YYYY-NNNNNN` (year of the cut date) and inserts the load and its lines |
| 8 | System | Posts the entry through `ledger.api.Postings` (type AP, dated the cut date, reference the load's number; line n debits line n's product's account with its value and its item's business line, the last line credits the counter account with the total; the branch and the cost centre on every line) |
| 9 | System | Inserts one `APERTURA` per line, in product id order, dated the cut date, at the line's quantity and value; writes the audit event |
| 10 | System | Answers `201` with the load (UC-INV-020's shape), its `ETag` and `Location` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_opening.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-021, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error: `REQUIRED`; `INVALID_FORMAT`; `OUT_OF_RANGE` (`cutDate` after today, `lines` empty or above 499, a quantity or value not above zero or above its maximum); `NOT_ALLOWED_VALUE` (`source`); `NOT_UNIQUE` on `lines[n].productId` (the second occurrence); `UNKNOWN_FIELD` |

**E3: Branch or cost centre** (at Step 4) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND` or `REFERENCE_INACTIVE` on `branchId` or `costCenterId` |

**E4: Counter account not allowed** (at Step 4) `VALIDATION_FAILED` (BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, or `REFERENCE_NOT_ALLOWED` on `counterAccountId` (a group account, not of the equity family, named by a system role, or a bank account's ledger account) |

**E5: Product not allowed** (at Step 5) `VALIDATION_FAILED` (BR-INV-021, BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: `REFERENCE_NOT_FOUND` (not the company's), `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` (a `SERVICIO`) on `lines[n].productId`, read under the product's lock |

**E6: The product has movements at the branch** (at Step 6) `INV_OPENING_HAS_MOVEMENTS` (BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.line` (1-based, the first in line order) and `params.product` (code); nothing is written. Two loads that share a product and a branch serialise on the product, and the second gets this |

**E7: Before a voided load's exit** (at Step 6) `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.product` and `params.lastDate`: a voided load's exit at the branch is dated after the cut date (the void dates it on its own cut date, BR-INV-022); a reload is dated on or after it |

**E8: No inventory account** (at Step 5) `INV_INVENTORY_ACCOUNT_MISSING` (BR-INV-015, BR-INV-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` (code): neither the item, nor a node above it, nor the `INVENTORY` role names an account |

**E9: The ledger refuses** (at Step 8) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_ACCOUNT_NOT_POSTING`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-*)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's own answer, unchanged (`params.line` 1-based in the entry: line n is the load's line n, the last line the counter account); nothing is written and no number is used Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E10: Repeated request** (at Step 2) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`; a lock wait `SERVICE_UNAVAILABLE` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the stored `201`; with another body `422`; while the first runs `409`; a lock wait past the timeout `503` |

#### Alternative Flows

**A1: A product loaded again after a void** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product whose only movements at the branch are the `APERTURA` and `ANULACION_APERTURA` of voided loads is loaded as if it had none, dated on or after their date |

**A2: A product not for purchase** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Loaded: an opening is not a purchase, so `purchasable` (BR-INV-017) is not asked |

**A3: More than 499 rows in a CSV** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Says so and offers to split the rows into several loads of at most 499, recorded one after the other |

#### API Endpoint

`POST /api/v1/stock-openings`: synchronous. **`Idempotency-Key` required.** Body: `branchId`, `cutDate` (ISO), `counterAccountId`, `costCenterId` (optional, `null`), `source` (`MANUAL` or `CSV`, the audit's only; default `MANUAL`), `lines` (`[{ productId, quantity, value }]`: thousandths above 0; cents above 0, the line's total without IVA). The server receives JSON lines; no file is sent or stored.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "…", "cutDate": "2026-12-01", "counterAccountId": "…", "costCenterId": null, "source": "CSV",
  "lines": [ { "productId": "…", "quantity": 100000, "value": 1250000 } ] }
```

**Sample Response** `201`, `ETag: "1"`, `Location: /api/v1/stock-openings/{id}`: the load as UC-INV-020 answers it.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INV_OPENING_HAS_MOVEMENTS` (409), `INV_MOVEMENT_BEFORE_LAST` (409), `INV_INVENTORY_ACCOUNT_MISSING` (422), the ledger's codes of E9, `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-021-01 | Record a load of two lines | Two goods with no movement at the branch, one on a node naming an inventory account, one on the role; an equity account | The load | `201` | `INI-YYYY-000001`; entry AP origin `INVENTORY` dated the cut date: line 1 and 2 debit each product's account with its business line, line 3 credits the counter account the total; two `APERTURA` with the values; the products' accounts fixed; stock and average cost; audit event | api |
| TC-INV-021-02 | Field errors | none | No lines; 500 lines; quantity 0; value -1; a product twice; tomorrow; `source` `X`; an unknown field | `400` | Each field error | api |
| TC-INV-021-03 | References | An inactive branch; an inactive cost centre; a service; an inactive good; another company's product | Each | `400` | The field and its code | api |
| TC-INV-021-04 | Counter account not allowed | A group account; an asset account; an equity account a system role names; a bank account's ledger account; an inactive equity account | Each as `counterAccountId` | `400` | `REFERENCE_NOT_ALLOWED` or `REFERENCE_INACTIVE` on `counterAccountId` | api |
| TC-INV-021-05 | The product has movements | A good transferred into the branch (a purchase is `purchasing`'s, above `inventory`); another with a seeded opening | A load naming them | `409` `INV_OPENING_HAS_MOVEMENTS` | `line`, `product`; nothing written, no number used | api |
| TC-INV-021-06 | Reload after a void; before its exit | A voided load dated the 5th | A load of the same product dated the 3rd; then the 5th | `409` `INV_MOVEMENT_BEFORE_LAST`; `201` | `lastDate`; the second load's stock | api |
| TC-INV-021-07 | No inventory account | No node, no product account, no `INVENTORY` role | A load | `422` `INV_INVENTORY_ACCOUNT_MISSING` | `product` | api |
| TC-INV-021-08 | Closed month; required dimension | The cut date's month closed; a counter account requiring a project | Each | `409` `JRN_PERIOD_CLOSED`; `422` `JRN_LINE_DIMENSION_REQUIRED` with `line` the last | Nothing written | api |
| TC-INV-021-09 | Idempotency; no permission; another company's ids | none | The same key twice; another body; a user without `stock_opening.create`; another company's branch | `201` twice the same; `422`; `403`; `400` | One load | api |
| TC-INV-021-10 | The database refuses what the service would | Owner role | An `APERTURA` with no load by the application role; an `APERTURA` of a load at a product that moved; a load whose lines do not sum to its total; an entry naming the load with another date | Each refused | The trigger's refusal | api |
| TC-INV-021-11 | Two loads at once | Two loads sharing a product and a branch, in two transactions | Both | One `201`, the other `409` `INV_OPENING_HAS_MOVEMENTS` | One `APERTURA` | api |
| TC-INV-021-12 | Record a load on screen, typed and from a CSV (stage 4) | The demo's goods with no stock at a branch | "Nueva carga", two lines typed; then a CSV with an unknown code | The load's page; the unknown code shown before sending | | e2e |

### UC-INV-022: Void an opening load

**Goal:** Undo a mistaken load, so it can be loaded again correctly.

**Description:** Voids the whole load, with a reason, by a person other than its recorder, while no movement follows any of its lines at its branch (BR-INV-022, a-59 b provisional): the entry is reversed on its own date (BR-JRN-014) and each line leaves the stock with an `ANULACION_APERTURA` dated the cut date at its value. Slice 12f (decisions 1, 2 and 5 a of the approved list).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | A load's page › "Anular", a reason, confirmed |

**Preconditions:** Permission `stock_opening.void`. The load is `CONTABILIZADA`; the user did not record it.

**Postconditions (Success):** The load `ANULADA` with `void_reason`, `voided_at`, `voided_by`, `version` + 1; its entry `VOIDED` with an `RV` reversal; one `ANULACION_APERTURA` per line; an `audit_event` `stock_opening.void` (INFO) with the number, the reason and the reversal's number.

**Rules:** BR-INV-022, BR-APR-007, BR-JRN-014, BR-INV-009, BR-APR-005

**Prototype:** none (V136 has no void of a load; a-59's fact).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/stock-openings/{id}/void` with `If-Match` the version read |
| 3 | System | Checks `stock_opening.void`; validates the reason (1 to 500 characters, one line) |
| 4 | System | In one transaction: locks the load `FOR NO KEY UPDATE`; checks the version, the status `CONTABILIZADA` and that the user is not its recorder |
| 5 | System | Voids the load's entry through `ledger.api.Postings.voidFor` (the reversal on the entry's date, in its open month; every `EntryVoidHolds` asked) |
| 6 | System | Locks the products `FOR NO KEY UPDATE` in id order; checks each line's `APERTURA` is still the last movement of its product at the branch |
| 7 | System | Inserts one `ANULACION_APERTURA` per line, dated the cut date (the trigger values it at its `APERTURA`); marks the load `ANULADA`; writes the audit event |
| 8 | System | Answers `200` with the load and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_opening.void` |

**E2: Not found** (at Step 4) `RESOURCE_NOT_FOUND` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: no such load, or another company's |

**E3: The recorder voids** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` = `STOCK_OPENING`; the administrator included |

**E4: Not live** (at Step 4) `INV_OPENING_STATUS_INVALID` (BR-INV-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`ANULADA`) |

**E5: The stock moved** (at Step 6) `INV_OPENING_MOVED` (BR-INV-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.product` (code, the first in id order): a movement of any document follows its `APERTURA` at the branch; nothing is written and the reversal's number is not used |

**E6: Invalid reason; stale version** (at Steps 3, 4) `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` `REQUIRED`, `TOO_LONG` or `INVALID_FORMAT` (a line break or another control character: one line, as the database's check) on `reason`; `412` with `params.current`; no `If-Match` `428` |

**E7: The ledger refuses** (at Step 5) `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's or a holder's answer, unchanged: the entry's month is closed (slice 13 decides that case, c-75 a), or the entry is in a closed bank reconciliation Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

#### API Endpoint

`POST /api/v1/stock-openings/{id}/void`: synchronous. **`If-Match` required.** Body: `reason` (1 to 500 characters, one line).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Cantidades del conteo equivocadas" }
```

**Sample Response** `200`, `ETag: "2"`: the load (UC-INV-020's shape) `ANULADA`, its entry `VOIDED` with `reversalNumber`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `JRN_VOID_BY_AUTHOR` (422), `INV_OPENING_STATUS_INVALID` (409), `INV_OPENING_MOVED` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-022-01 | Void by another person | A load of two lines by user A | User B voids it | `200` | `ANULADA` with reason and person; the entry `VOIDED`, an `RV` reversal on the cut date; two `ANULACION_APERTURA` dated the cut date at the lines' values; stock back to 0; audit event | api |
| TC-INV-022-02 | The recorder; twice | A load by A | A voids; B voids twice | `422` `JRN_VOID_BY_AUTHOR` with `document` `STOCK_OPENING`; `200`; `409` `INV_OPENING_STATUS_INVALID` | | api |
| TC-INV-022-03 | The stock moved | A load, then a transfer out of one of its products | B voids | `409` `INV_OPENING_MOVED` | `product`; nothing written, no RV number used | api |
| TC-INV-022-04 | Faults; another company | none | No reason; a line break; 501 characters; `"7"`; no `If-Match`; another company's id; a user without `stock_opening.void` | `400`; `400` `INVALID_FORMAT`; `400`; `412`; `428`; `404`; `403` | | api |
| TC-INV-022-07 | Across a closed month (BR-INV-021, BR-JRN-019; ADR-0023 amendment 1, points 1 and 2) | A load cut on the 10th of last month; that month closed | Record another load cut that day; void the first as another person | `409 JRN_PERIOD_CLOSED` with that month; the void `200`, its reversal dated today, the original entry `VOIDED` on the cut date, the `ANULACION_APERTURA` on the cut date | One load only | api |
| TC-INV-022-05 | The database refuses what the service would | Owner role | A load set `ANULADA` by its recorder; an `ANULACION_APERTURA` of a live load; a voided load without its exits; the load's entry voided alone | Each refused | The trigger's refusal | api |
| TC-INV-022-06 | Void a load on screen (stage 4) | A load recorded by another demo user | "Anular", a reason, confirm | The load "Anulada" with the reversal's number | | e2e |

### The stock adjustments (slice 17-adj, designed 2026-12-08)

One "Ajuste de inventario" (V231 round 6, N-1, accepted by the user 2026-12-08) merges the V136 plan's shrinkage and internal consumption (row 17; c-105 b, c-24 c) with V231's six reasons. A person requests it at one branch, another approves or rejects it through the approval engine (subject `STOCK_ADJUSTMENT`, one step, ADR-0017 amendment 8, accepted 2026-12-08), and the approval moves the stock and posts one entry `AJ` (origin `INVENTORY`, document `STOCK_ADJUSTMENT`) on the approval's business date. There is no void: a mistake is corrected by another adjustment (the user's decision 2 of the T-INV list, 2026-12-08). Physical counts are out of this slice (a count's reasons carry only its reference).

**The reasons** (`reason`), each with its direction and its extras (BR-INV-030):

| Reason | ES | Lines | Extra |
|---|---|---|---|
| `REGALIA_PROVEEDOR` | Regalía de proveedor | `ENTRADA` | `supplierId` |
| `SOBRANTE_CONTEO` | Sobrante de conteo | `ENTRADA` | `countReference` |
| `PRODUCTO_VENCIDO` | Producto vencido | `SALIDA` | |
| `PRODUCTO_DANADO` | Producto dañado | `SALIDA` | |
| `FALTANTE_CONTEO` | Faltante de conteo | `SALIDA` | `countReference` |
| `CAMBIO_PROVEEDOR` | Cambio con proveedor | both, at least one of each | `supplierId` |
| `CONSUMO_INTERNO` | Consumo interno | `SALIDA` | `consumptionAccountId` (BR-INV-032) |

**Who sees the values** (the user's decision 1 of the T-INV list, 2026-12-08). An adjustment's line values, its totals and the average cost of its lines' products at its branch are shown on the adjustment's own endpoints (UC-INV-030, UC-INV-031, and the answers of UC-INV-032..034) to a holder of `stock_cost.read`, of `stock_adjustment.approve`, or of `stock_adjustment.create` for an adjustment that person requested; for anyone else the fields are `null`, the key kept. This reaches that one document only: `COMPRAS_REV`, an approver without `stock_cost.read`, gains no cost anywhere else (not the products' list, the stock, the kardex's values, the prices or the margins). Before a request exists, the form's pre-fill of an entry's value reads UC-INV-002's average and so stays behind `stock_cost.read`.

**Entities (designed; their migration comes with the posting stage).**

| Table | Scope | Holds |
|---|---|---|
| `stock_adjustment` | tenant, RLS (owner `inventory`) | `number` (`AJI-YYYY-NNNNNN`, BR-NUM-002, the year of `requested_on`; unique), `requested_on` (the business date, Guatemala, of the request), `branch_id`, `cost_center_id` (null or a cost centre), `reason`, `supplier_id` (required for `REGALIA_PROVEEDOR` and `CAMBIO_PROVEEDOR`, else null), `count_reference` (1 to 60, required for `SOBRANTE_CONTEO` and `FALTANTE_CONTEO`, else null), `consumption_account_id` (required for `CONSUMO_INTERNO`, else null), `notes` (null or 1 to 500), `status` (`PENDIENTE`, `APLICADO`, `RECHAZADO`), `current_round_id` (a composite foreign key to `approval_round`), `applied_on` (the approval's business date; set only `APLICADO`), `entry_id` (its `AJ` entry; set only `APLICADO`), `value_in`, `value_out` (cents, set only `APLICADO`), `rejection_reason` (1 to 500, set only `RECHAZADO`); standard columns. Guard (the stock transfer's pattern): an insert is `PENDIENTE` with an `OPEN` round of its own; `APLICADO` needs the round `APPROVED`, `RECHAZADO` needs it `REJECTED`; a decided adjustment stays decided; only the status, the approval's columns and the standard columns change |
| `stock_adjustment_line` | tenant, RLS (owner `inventory`) | `adjustment_id`, `line_no` (1..100), `product_id` (once per adjustment), `direction` (`ENTRADA`, `SALIDA`), `quantity` (thousandths, above 0), `value` (cents, above 0: an `ENTRADA`'s as requested or set at the approval, a `SALIDA`'s set at the approval at the average, BR-INV-001; null only while `PENDIENTE`). Written with its adjustment; the approval sets each missing value once; never changed after. No standard columns (the adjustment carries them) |
| `stock_movement` | (as above) | Two kinds: `AJUSTE_ENTRADA` (an inflow at the line's value) and `AJUSTE_SALIDA` (an outflow the trigger values at the average), document type `STOCK_ADJUSTMENT` |
| `approval_round` | (as above) | Subject type `STOCK_ADJUSTMENT`, one step after the submission: `APPROVE` or `REJECT` (ADR-0017 amendment 8, accepted 2026-12-08) |

**Lock order of the approval** (UC-INV-033): the adjustment (with its `If-Match` version), its round, the products `FOR NO KEY UPDATE` in id order (their inventory accounts fixed, BR-INV-015), the posting (`Postings.post`), then the movements, whose balances the stock trigger locks. A rejection locks the adjustment and its round only. A pending adjustment posts nothing, moves nothing and holds no period close.

**Counts:** the list's total is a plain COUNT under the filters (justified as UC-INV-008's: a company's adjustments are a few hundred a year, filtered by the tenant's indexes and read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5).

### UC-INV-030: List stock adjustments

**Goal:** The user follows the company's stock adjustments and finds those waiting for approval.

**Description:** Returns the company's adjustments, newest first by default, with their reason, branch, status, who requested and who decided them. The screen "Ajustes de inventario" shows V231's four tiles (Entradas, Salidas, Autorizaciones, Historial) as filters of one table: entries are the reasons that bring stock in (and `CAMBIO_PROVEEDOR`), exits those that take it out (and `CAMBIO_PROVEEDOR`), authorisations the `PENDIENTE` ones, history every one. A pending row offers "Aprobar" and "Rechazar" to a holder of `stock_adjustment.approve` (disabled with the reason "Usted solicitó este ajuste" for the requester). The screen replaces the rail's greyed placeholder `stock-adjustments` ("Próximamente", Inventarios) under the same id, never a second entry, and is the navy workspace of ADR-0024 ("W", which names the stock adjustments), routed with the rail, the side menu kept (the user's decision, 2026-12-08: the boards stay the only full-screen pages, ADR-0024 1d a), though V231 opens the adjustments full screen.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Inventarios, Ajustes de inventario; searches or filters |

**Preconditions:** Permission `stock_adjustment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-030, BR-APR-005

**Prototype:** V231 "Ajustes de inventario" (its tiles and lists, `astra-inv-adjust` ~L27562). Deliberate differences: the V231 parity notes of the list (the number by year, stock on the approval's date, no self-approval).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Ajustes de inventario" |
| 2 | Web | Sends `GET /api/v1/stock-adjustments` |
| 3 | System | Validates the parameters; reads the tenant's adjustments with the filters, ordered, one page plus one row, the count, the branches and people; values only for a caller who may see them (above) |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Folio, Fecha, Sucursal, Motivo, Líneas, Estado, Solicitó, Valor); the row actions follow the status and the user's permission |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status`, `reason` or `direction` outside its values, a `branchId` that is not a UUID, a date that does not parse or `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `q`, `status` (repeatable), `reason` (repeatable), `direction` (`ENTRADA` keeps the reasons with entry lines, `SALIDA` those with exit lines), `branchId`, `from`, `to` (on `requestedOn`) |
| 2 | System | Keeps the adjustments whose number, count reference or a line's product code or name contain `q` (ignoring case and accents) and that match every other filter |

#### API Endpoint

`GET /api/v1/stock-adjustments`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist as A1. Sortable fields: `number`, `requestedOn`; default `number` descending, the id last (`number` is unique per tenant; `requestedOn` by `(tenant_id, requested_on, id)`; the status filter by `(tenant_id, status, number)`).

Item: `id`, `number`, `requestedOn`, `branch` `{ id, code, name, active }`, `costCenter` `{ id, code, name }` or `null`, `reason`, `supplier` `{ id, code, name }` or `null` (`null` also without `supplier.read`), `countReference`, `lineCount`, `status`, `valueIn`, `valueOut` (cents; `null` while pending and for a caller who may not see values), `requestedBy` `{ id, name }`, `decidedBy` `{ id, name }` (null while pending), `decidedAt`, `appliedOn`, `rejectionReason`, `entry` `{ id, number }` (null unless applied; `null` also without `journal.read`), `version`, `createdAt`, `updatedAt`.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000a01", "number": "AJI-2026-000001", "requestedOn": "2026-12-09",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null,
               "reason": "PRODUCTO_DANADO", "supplier": null, "countReference": null, "lineCount": 2, "status": "PENDIENTE",
               "valueIn": null, "valueOut": null, "requestedBy": { "id": "…", "name": "Compras Demo" }, "decidedBy": null,
               "decidedAt": null, "appliedOn": null, "rejectionReason": null, "entry": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-030-01 | List on screen | An adjustment the spec requests as the purchasing assistant in the second demo company | Open "Ajustes de inventario" as the logistics manager and as the assistant; "Autorizaciones" | The row "Pendiente"; the manager sees "Aprobar" and "Rechazar" | The assistant (no `stock_adjustment.approve`) sees neither | e2e |
| TC-INV-030-02 | Filters, sort and invalid parameters | Adjustments of several reasons in the three statuses, two on one date | Each filter of A1; none; `sort=requestedOn`; `sort=-requestedOn`; `sort=value`; `status=X`; `from` after `to`; `size=201` | The matching rows; number descending by default; the date order with the id as tie break; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice; `400 PAGE_SIZE_INVALID` | `direction=ENTRADA` and `direction=SALIDA` each keep `CAMBIO_PROVEEDOR` | api |
| TC-INV-030-03 | Who sees the values | An applied adjustment requested by A; a user B with `stock_adjustment.read` and `.create` only; COMPRAS_REV; CONTADOR | `GET` as A, as B, as COMPRAS_REV, as CONTADOR | `valueIn` and `valueOut` for A (its own request), COMPRAS_REV (`.approve`) and CONTADOR (`stock_cost.read`); `null` for B | The keys are present for B | api |
| TC-INV-030-04 | Tenant isolation and no permission | Adjustments in tenants A and B; a user without `stock_adjustment.read` | `GET` as a user of B; as the user without it | Only B's; `403 AUTH_FORBIDDEN` with `params.permission` `stock_adjustment.read` | A's numbers do not show | api |

### UC-INV-031: See a stock adjustment

**Goal:** The user sees one adjustment with its lines, its round and its entry, and the approver sees what the approval will move and value.

**Description:** Returns the adjustment with its lines. While it is `PENDIENTE` each line also carries the product's stock at the branch now (`available`) and, for a caller who may see values, its average cost there now (`averageCost`) and, for an exit, the value it would leave at (`estimatedValue`); once applied each line carries the value it moved. The page "Ajuste AJI-…" shows them, the approval round (`bba-stepper`), and, applied, the link to its entry; "Aprobar" and "Rechazar" follow UC-INV-030's rule.

| Field | Value |
|---|---|
| Primary Actor | Reader; the approver |
| Trigger | Opens an adjustment from the list or from "Por atender" |

**Preconditions:** Permission `stock_adjustment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-030, BR-INV-031, BR-APR-005

**Prototype:** V231's adjustment detail and approval modal. Deliberate differences: the values are shown to the approver on this document only (the user's decision 1).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the adjustment |
| 2 | Web | Sends `GET /api/v1/stock-adjustments/{id}` |
| 3 | System | Reads the adjustment, its lines with their products, its round with its steps, the people; for a pending one the stock balance of each line's product at the branch; values only for a caller who may see them |
| 4 | System | Answers `200` with the adjustment and its `ETag` |
| 5 | Web | Shows the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, another tenant's, or not a UUID |

#### Alternative Flows

**A1: An exit larger than the stock now** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The line's `available` is below its `quantity` (another movement took stock since the request); `estimatedValue` is `null` |
| 2 | Web | Marks the line: the approval will be refused (UC-INV-033 E4) until stock enters, or the approver rejects it |

#### API Endpoint

`GET /api/v1/stock-adjustments/{id}`: synchronous.

The adjustment of UC-INV-030's shape plus `notes`, `consumptionAccount` `{ id, code, name }` or `null`, `round` `{ number, status, steps: [{ kind, by: { id, name }, at, reason }] }`, `canSeeValues` (whether the caller sees the values, so the web tells "hidden" from "not set"), and `lines`: `[{ lineNo, product: { id, code, name, unit, consumable }, direction, quantity, value, available, averageCost, estimatedValue }]` by `lineNo`; `value`, `averageCost` and `estimatedValue` (cents) are `null` for a caller who may not see values; `available`, `averageCost` and `estimatedValue` are `null` once the adjustment is decided.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "…", "number": "AJI-2026-000001", "status": "PENDIENTE", "reason": "PRODUCTO_DANADO", "canSeeValues": true,
  "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-001", "name": "Agua pura 600 ml", "unit": "unidad", "consumable": false },
               "direction": "SALIDA", "quantity": 6000, "value": null, "available": 120000, "averageCost": 240,
               "estimatedValue": 1440 } ],
  "round": { "number": 1, "status": "OPEN", "steps": [ { "kind": "SUBMIT", "by": { "id": "…", "name": "Compras Demo" }, "at": "…", "reason": null } ] },
  "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-031-01 | The page on screen | A pending exit requested by the assistant in the second demo company | The logistics manager opens it | The lines with their stock, average and estimated value; the round with the submission | "Aprobar" and "Rechazar" offered | e2e |
| TC-INV-031-02 | A pending adjustment's lines | A product with 60 000 at value 12 600 at the branch; a pending exit of 6 000 of it and an entry with no value | `GET` as an approver | `available` 60 000, `averageCost` 210 (per unit, cents), `estimatedValue` 1 260 for the exit; the entry's `value` `null` | The round `OPEN` with its `SUBMIT` | api |
| TC-INV-031-03 | Who sees the values on the page | The adjustment above; COMPRAS_REV; a user with `stock_adjustment.read` and `.create` who did not request it; the requester without `stock_cost.read` | `GET` as each | COMPRAS_REV and the requester: values and averages, `canSeeValues` true; the other: `null` and `canSeeValues` false | `available` shown to all three | api |
| TC-INV-031-04 | Not found and no permission | Another tenant's adjustment; a user without `stock_adjustment.read` | `GET` it; a random id; `not-a-uuid`; as the user without it | `404` three times; `403` | | api |

### UC-INV-032: Request a stock adjustment

**Goal:** A person asks to bring stock in, or take it out, of one branch for one reason.

**Description:** Creates the adjustment `PENDIENTE` with the next `AJI` number and opens its approval round with the requester as submitter. Nothing moves and nothing posts until another person approves it (UC-INV-033), which checks everything again. Each exit is checked against the branch's stock now (BR-INV-002); the stock is not reserved. An entry's value may be sent, or left for the approver: a requester who may not see costs sends none.

| Field | Value |
|---|---|
| Primary Actor | Requester (cashier, purchasing, logistics, accountant, finance manager) |
| Trigger | "Nuevo ajuste" on "Ajustes de inventario", fills the form, "Solicitar" |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.create`.

**Postconditions (Success):** An adjustment `PENDIENTE` with its number, its lines and its round `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `stock_adjustment.request` with the number, the branch, the reason and the lines (products and quantities; no value). No movement and no entry.

**Rules:** BR-INV-030, BR-INV-032, BR-INV-017, BR-INV-002, BR-NUM-002, BR-APR-005

**Prototype:** V231's adjustment form (reasons, branch, lines with the unit cost). Deliberate differences: V231's four-decimal unit cost and its fixed cost centre CC-03 are not ported; the cost centre is chosen (or none); the value is the line's total in cents.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo ajuste": branch, reason, the reason's extra, an optional cost centre (offered to holders of `dimension.read`), notes, and 1 to 100 lines (product, direction when the reason is `CAMBIO_PROVEEDOR`, quantity, and for an entry an optional value, pre-filled for a holder of `stock_cost.read` from the product's average at the branch or, with no stock there, its last purchase's net unit cost when the user may read purchases); the form shows each exit's stock at the branch; "Solicitar" |
| 2 | Web | Sends `POST /api/v1/stock-adjustments` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, the reason's extras, the lines' directions, a product once; unknown fields refused) |
| 4 | System | Reads shared: the branch (active, the company's), the cost centre (active), the supplier (the company's), the consumption account (BR-INV-032) and the products (the company's, active, `PRODUCTO`; for `CONSUMO_INTERNO` each for consumption, BR-INV-017) |
| 5 | System | In one transaction: reads each exit's balance at the branch and refuses one above it; takes the next `AJI` number for the year of today in Guatemala; inserts the adjustment `PENDIENTE` and its lines with its round (`Approvals.submit`, the requester as submitter); inserts the `audit_event` |
| 6 | System | Answers `201` with the adjustment of UC-INV-031's shape, `Location` and `ETag` |
| 7 | Web | Opens the adjustment's page with "Se solicitó el ajuste AJI-…." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.create` |
| 2 | Web | A user without it sees no "Nuevo ajuste" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`branchId`, `reason`, `lines`, a line's `productId` and `quantity`; `supplierId` for `REGALIA_PROVEEDOR` and `CAMBIO_PROVEEDOR`; `countReference` for `SOBRANTE_CONTEO` and `FALTANTE_CONTEO`; `consumptionAccountId` for `CONSUMO_INTERNO`; a line's `direction` for `CAMBIO_PROVEEDOR`), `INVALID_FORMAT` (an id that is not a UUID, a `reason` or `direction` outside its values, control characters), `TOO_LONG` (`countReference` over 60, `notes` over 500), `OUT_OF_RANGE` (`lines` empty or over 100, a `quantity` not above 0 or above 999 999 999 999, a `value` not above 0 or above 99 999 999 999 999), `NOT_ALLOWED_VALUE` (an extra the reason does not take; a `direction` other than the reason's; a `value` on an exit; a `CAMBIO_PROVEEDOR` without an entry and an exit, on `lines`), `NOT_UNIQUE` (a product on a second line, on `lines[i].productId`), `UNKNOWN_FIELD` (`status`, `number` or an unknown field) |
| 2 | Web | Shows each error under its field |

**E3: A reference cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not a branch, cost centre, supplier, account or product of the company: `REFERENCE_NOT_FOUND`; an inactive branch, cost centre or product: `REFERENCE_INACTIVE`; a product of kind `SERVICIO`: `REFERENCE_NOT_ALLOWED` on `lines[i].productId` (BR-INV-003) |

**E4: Not for consumption** (at Step 4) `INV_PRODUCT_NOT_FOR_CONSUMPTION` (BR-INV-032, BR-INV-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of a `CONSUMO_INTERNO` adjustment names a product not available for internal consumption: `422` with `params.line` (1-based) and `params.product` (the code); nothing is saved |

**E5: Consumption account not allowed** (at Step 4) `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (BR-INV-032)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The consumption account fails BR-INV-032's test: `422` with `params.reason` (`NOT_POSTING`, `INACTIVE`, `NOT_EXPENSE` (not family 6), `SYSTEM_ROLE`, `SUBLEDGER_GROUP`, `BANK_ACCOUNT`, `ITEM_ACCOUNT`) |

**E6: Not enough stock** (at Step 5) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An exit's quantity is above the branch's balance of its product (0 when it never moved there): `422` with `params.product`, `params.branch`, `params.available`, `params.requested`; nothing is saved and no number is taken |

**E7: Missing, replayed or reused key; a lock wait** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-009 E5 and E6 |

#### Alternative Flows

**A1: An entry with no value** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Saves the line with `value` null; the approver sets it (UC-INV-033 A1) |

#### API Endpoint

`POST /api/v1/stock-adjustments`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: `branchId`, `costCenterId` (optional), `reason`, `supplierId`, `countReference`, `consumptionAccountId` (each as the reason takes it), `notes` (optional), `lines`: `[{ productId, direction (only for CAMBIO_PROVEEDOR), quantity, value (optional, an entry only) }]`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "reason": "CONSUMO_INTERNO",
  "consumptionAccountId": "0193c1a0-2b00-7a10-8c01-000000000c61", "notes": "Agua para la sala de espera",
  "lines": [ { "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 12000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/stock-adjustments/{id}`, `ETag: "1"`: UC-INV-031's shape with `number` `AJI-2026-000001`, `status` `PENDIENTE`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_CONSUMPTION` (422), `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (422), `INV_INSUFFICIENT_STOCK` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-032-01 | Request on screen | The purchasing assistant of the second demo company; a product with stock | "Nuevo ajuste", branch, "Producto dañado", one line, "Solicitar" | The notice with the number; the page "Pendiente" | The form showed the stock; no value field on the exit | e2e |
| TC-INV-032-02 | A request opens a round, takes a number, audits | A product with 60 000 at the branch | One request of each reason with its extra | `201`, `Location`, `ETag: "1"` each | Numbers `AJI-<year>-000001` onward for a new company; `PENDIENTE`; round 1 `OPEN` with one `SUBMIT` by the caller; one `audit_event` `stock_adjustment.request` each, with no value; no movement, no entry, the balance unchanged | api |
| TC-INV-032-03 | Invalid bodies | none | Each `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE` and `UNKNOWN_FIELD` of E2 | `400 VALIDATION_FAILED` each, every error of one body in one answer | No number taken | api |
| TC-INV-032-04 | References | An inactive branch, cost centre and product; a service; another tenant's supplier | Each | `400 VALIDATION_FAILED`: `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND` on their fields | | api |
| TC-INV-032-05 | Internal consumption | A product for consumption and one not; a group account, an inactive expense account, an asset account, the account a system role names, and one of family 6 allowed | A `CONSUMO_INTERNO` request with each | The allowed one `201`; `422 INV_PRODUCT_NOT_FOR_CONSUMPTION` with `params.line`; `422 INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` with `params.reason` `NOT_POSTING`, `INACTIVE`, `NOT_EXPENSE`, `SYSTEM_ROLE` (the later reasons of E5, `SUBLEDGER_GROUP`, `BANK_ACCOUNT` and `ITEM_ACCOUNT`, name accounts outside family 6 in the V41 chart, so the family refuses them first) | No number taken by a refusal | api |
| TC-INV-032-06 | Not enough stock | A product with 6 000 at the branch; another with no record there | An exit of 6 001; an exit of the other; an entry of the other | `422 INV_INSUFFICIENT_STOCK` twice, `params.available` 6 000 then 0; the entry `201` | Exactly 6 000 succeeds | api |
| TC-INV-032-07 | Idempotent replay and no permission | A user with `stock_adjustment.read` only | The same key and body twice; the same key with another body; a request as that user | The stored `201` twice, one adjustment; `422 IDEMPOTENCY_KEY_REUSED`; `403` with `params.permission` `stock_adjustment.create` | One number taken | api |
| TC-INV-032-08 | A requested product keeps its kind | A product with no movement named by a pending entry adjustment | Change its kind (UC-INV-005); as the owner role, the same `UPDATE` | `409 INV_PRODUCT_HAS_HISTORY` with `params.history` `["STOCK_ADJUSTMENT"]`; the database refuses it (BR-INV-010) | The kind unchanged | api |

### UC-INV-033: Approve a stock adjustment

**Goal:** Another person approves a requested adjustment; its stock moves and its entry posts.

**Description:** Moves an adjustment from `PENDIENTE` to `APLICADO` when the approver is not its requester (BR-APR-002; one step after the submission, ADR-0017 amendment 8, accepted 2026-12-08). Everything the request checked is checked again. In one transaction, on the approval's business date (Guatemala): each exit takes the branch's average cost (BR-INV-001) and never exceeds the stock (BR-INV-002); each entry takes its line's value, the one requested or the one the approver sends now; one entry `AJ` posts (BR-INV-031); each line moves the stock (`AJUSTE_ENTRADA`, `AJUSTE_SALIDA`) dated that day, so BR-INV-009 never fails it. An entry that is a product's first movement fixes its inventory account (BR-INV-015).

| Field | Value |
|---|---|
| Primary Actor | Approver (logistics manager, finance manager, purchasing reviewer, administrator) |
| Trigger | "Aprobar" on the adjustment, completes any missing entry value, confirms |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.approve`; the adjustment is `PENDIENTE`; the role `INVENTORY_ADJUSTMENT` names an account unless the reason is `CONSUMO_INTERNO` (BR-COA-007).

**Postconditions (Success):** The adjustment `APLICADO` with `applied_on`, `value_in`, `value_out` and `entry_id`, each line with its value; the round `APPROVED` with the `APPROVE` step by the approver; one entry `AJ` `POSTED` (origin `INVENTORY`, document `STOCK_ADJUSTMENT`); one movement per line and the balances updated; `version` one higher; an `audit_event` `stock_adjustment.approve` (WARNING) with the number, the entry's number and the values.

**Rules:** BR-INV-030, BR-INV-031, BR-INV-032, BR-INV-001, BR-INV-002, BR-INV-009, BR-INV-015, BR-APR-002, BR-NUM-001, BR-APR-005

**Prototype:** V231's approval of an adjustment. Deliberate differences: the requester never approves (V231's demo master approves its own, bucket 1); the stock is dated on the approval's date, not the request's (N-1.3 a); the difference posts to 612010160, not the item's cost of sales (R-11 a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar"; a dialog shows the lines with their values (an entry with none asks for it) and the accounts the entry will post to; confirms |
| 2 | Web | Sends `POST /api/v1/stock-adjustments/{id}/approve` with `If-Match` and the missing values |
| 3 | System | Validates the body; locks the adjustment where the id and the version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002) |
| 5 | System | Checks again the branch, cost centre, consumption account and products (BR-INV-030, BR-INV-032), the role's account (`SystemAccounts`, unless `CONSUMO_INTERNO`); locks the products `FOR NO KEY UPDATE` in id order and fixes the inventory account of each product that has none (inventory's own `JdbcItemAccounts.fixLocked`, as an opening load's: an adjustment is not a purchase, so BR-INV-017's purchase flag is not asked; BR-INV-015) |
| 6 | System | Values each exit from the branch's balance under the product's lock (BR-INV-001; refused above the stock, BR-INV-002) and each entry from its line; posts the `AJ` entry (`Postings.post`, BR-INV-031) dated today in Guatemala |
| 7 | System | Inserts one movement per line dated today (the trigger values each exit as step 6 did, and the deferred agreement check proves the lines, the movements and the entry agree); sets `APLICADO` and the approval's columns; inserts the `audit_event` |
| 8 | System | Answers `200` with the adjustment and the new `ETag` |
| 9 | Web | Shows "Se aprobó el ajuste." and the entry's number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.approve` |

**E2: Wrong status** (at Step 3) `INV_ADJUSTMENT_STATUS_INVALID` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The adjustment is not `PENDIENTE` (applied or rejected): `409` with `params.status`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver requested it: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The administrator is refused too |

**E4: Not enough stock** (at Step 6) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An exit is above the branch's balance now: `422` with its params; the transaction rolls back (no step, no entry, no movement) |

**E5: An entry's value is missing** (at Step 3) `INV_ADJUSTMENT_VALUE_REQUIRED` (BR-INV-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry line has no value and the body sends none for it: `422` with `params.line`; nothing changes |

**E6: A reference no longer usable** (at Step 5) `VALIDATION_FAILED`, `INV_PRODUCT_NOT_FOR_CONSUMPTION`, `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED`, `INV_INVENTORY_ACCOUNT_MISSING`, `INV_SYSTEM_ACCOUNT_MISSING` (BR-INV-030, BR-INV-032, BR-INV-015, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Since the request the branch, cost centre or a product became inactive (`REFERENCE_INACTIVE` on its field), a product left consumption, the consumption account no longer passes, no inventory account resolves for a product, or the role `INVENTORY_ADJUSTMENT` names no account (`params.role`): the matching refusal; nothing changes. The approver rejects the request instead (UC-INV-034), and the requester asks again |

**E7: The ledger refuses** (at Step 6) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_ACCOUNT_NOT_POSTING`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-004, BR-JRN-009, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of today is missing or closed, or an account or a dimension the entry needs fails the ledger's checks (an account that requires a dimension the adjustment did not carry, BR-INV-031): the ledger's code with its params; nothing changes |

**E8: Stale or missing version, not found; a lock wait** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404`; `503` with `Retry-After: 1`. The lock order of "The stock adjustments" means two approvals never deadlock |

#### Alternative Flows

**A1: The approver sets an entry's value** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The dialog asks for the value of each entry line with none, pre-filled with the product's average at the branch times the quantity when the approver may see values (all approvers may, on this document) |
| 2 | System | Takes `lines[i].value` for those lines only; a value sent for a line that has one, for an exit or for an unknown line is `NOT_ALLOWED_VALUE` (`VALIDATION_FAILED`) |

**A2: Entries and exits worth the same on a business line** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each business line's counterpart is its own net, so one whose lines are worth the same both ways has none: a `CAMBIO_PROVEEDOR` of equal sides on one business line posts only the inventory accounts' lines; on two business lines, one counterpart each (BR-INV-031, as worded at the posting stage) |
| 2 | System | An exit whose average rounds to nothing moves the stock and posts no line; an adjustment with no value above zero posts no entry and answers `entry` `null` |

#### API Endpoint

`POST /api/v1/stock-adjustments/{id}/approve`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (a second call finds the adjustment `APLICADO` and answers `409 INV_ADJUSTMENT_STATUS_INVALID`). Body (optional): `{ "lines": [{ "lineNo", "value" }] }`, the values of the entry lines that have none.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `{ "lines": [ { "lineNo": 2, "value": 4500 } ] }`

**Sample Response** `200`, `ETag: "2"`: UC-INV-031's shape with `status` `APLICADO`, `appliedOn`, `valueIn`, `valueOut`, `entry` `{ id, number: "AJ-2026-000001" }`, the round `APPROVED`.

**Error codes:** `INV_ADJUSTMENT_STATUS_INVALID` (409), `INV_ADJUSTMENT_VALUE_REQUIRED` (422), `INV_INSUFFICIENT_STOCK` (422), `INV_PRODUCT_NOT_FOR_CONSUMPTION` (422), `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (422), `INV_INVENTORY_ACCOUNT_MISSING` (422), `INV_SYSTEM_ACCOUNT_MISSING` (422), `APR_SEGREGATION_OF_DUTIES` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_ACCOUNT_NOT_POSTING` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-033-01 | Approve on screen | In the second demo company, an exit the spec requests as the assistant | The logistics manager opens it, "Aprobar", confirms | The notice with the entry's number; "Aplicado" | The stock fell on "Existencias"; in `finally` an entry adjustment (requested by the assistant, approved by the manager) puts it back | e2e |
| TC-INV-033-02 | An exit at the average, its entry and audit | A product with 60 000 at value 12 600; a pending `PRODUCTO_DANADO` exit of 6 000 by A | B approves | `200`, `APLICADO`, `version` +1 | One `AJUSTE_SALIDA` of 6 000 at `valueOut` 1 260 dated today; balance 54 000 / 11 340; line `value` 1 260, `valueOut` 1 260; one entry `AJ` origin `INVENTORY` document `STOCK_ADJUSTMENT`: Dr the `INVENTORY_ADJUSTMENT` account 1 260 / Cr the product's inventory account 1 260, each line with the branch, the cost centre and the item's business line; round `APPROVED`; one `audit_event` `stock_adjustment.approve` WARNING | api |
| TC-INV-033-03 | Entries, a missing value, the first movement | A pending `REGALIA_PROVEEDOR` with one valued line and one without, the second's product never moved | B approves without a body; then with the value | `422 INV_ADJUSTMENT_VALUE_REQUIRED` with `params.line` 2; then `200` | Two `AJUSTE_ENTRADA` at their values; the second product's inventory account fixed; Dr the inventory accounts / Cr `INVENTORY_ADJUSTMENT` for the total | api |
| TC-INV-033-04 | Internal consumption and an exchange | A pending `CONSUMO_INTERNO`; a `CAMBIO_PROVEEDOR` whose two sides differ, and one whose sides are equal | B approves each | `200` each | The consumption: Dr the consumption account / Cr inventory; the exchange: the difference on `INVENTORY_ADJUSTMENT`; the equal exchange: no line on it (A2) | api |
| TC-INV-033-05 | The requester cannot approve | An adjustment requested by the administrator; one by B (who holds `.create` and `.approve`) | Each approved by its own requester | `422 APR_SEGREGATION_OF_DUTIES` each | Still `PENDIENTE`, round `OPEN`, no entry, no movement | api |
| TC-INV-033-06 | Checked again at the approval | Pending adjustments; then: the stock lowered below an exit; a product deactivated; a product taken out of consumption; the role's account removed; today's period closed | B approves each | `422 INV_INSUFFICIENT_STOCK`; `400` `REFERENCE_INACTIVE`; `422 INV_PRODUCT_NOT_FOR_CONSUMPTION`; `422 INV_SYSTEM_ACCOUNT_MISSING`; `409 JRN_PERIOD_CLOSED` | Each rolled back whole: no step, no entry, no movement | api |
| TC-INV-033-07 | Wrong status, bad values, stale version, not found, no permission | An applied adjustment; a rejected one; a pending one at version 1 | Approve each of the first two; a value for an exit and for a valued line; `If-Match: "0"`; no header; another tenant's id; as a user without `.approve` | `409 INV_ADJUSTMENT_STATUS_INVALID` twice; `400 NOT_ALLOWED_VALUE`; `412`; `428`; `404`; `403` | Nothing changed | api |
| TC-INV-033-08 | The database keeps it | As the owner role | An adjustment `APLICADO` with its round `OPEN`; a line's value changed after the approval; an `AJUSTE_SALIDA` of no adjustment; a movement whose quantity differs from its line; an entry `STOCK_ADJUSTMENT` naming no adjustment; a `VALIDATE` step on a `STOCK_ADJUSTMENT` round; an `APPROVE` by its submitter | The database refuses each | The guard, the deferred agreement check and the engine's step checks hold without the application | api |
| TC-INV-033-09 | Two approvals at once | Two pending exits of one product at one branch whose sum exceeds the stock | Both approved at the same time by B | One `200`, the other `422 INV_INSUFFICIENT_STOCK` (or both `200` when the stock suffices); no deadlock | The balance equals the sum of the movements | api |
| TC-INV-033-10 | An adjustment's movement is a movement | An opening load of a product, then an approved exit of it; a product whose first movement is an approved entry | The load's void by another person; a load of the second product at the branch | `409 INV_OPENING_MOVED`; `409 INV_OPENING_HAS_MOVEMENTS` (BR-INV-021, BR-INV-022) | The load stays live | api |

### UC-INV-034: Reject a stock adjustment

**Goal:** Another person rejects a requested adjustment, with a reason.

**Description:** Moves an adjustment from `PENDIENTE` to `RECHAZADO` with its reason, when the person is not its requester (BR-APR-002). Nothing moves and nothing posts. A rejected adjustment keeps its number and is never reopened; the requester asks again.

| Field | Value |
|---|---|
| Primary Actor | Approver |
| Trigger | "Rechazar" on the adjustment, writes the reason, confirms |

**Preconditions:** Permissions `stock_adjustment.read` and `stock_adjustment.approve`; the adjustment is `PENDIENTE`.

**Postconditions (Success):** The adjustment `RECHAZADO` with `rejection_reason`; the round `REJECTED` with the `REJECT` step by that person and its reason; `version` one higher; an `audit_event` `stock_adjustment.reject` (WARNING) with the number and the reason.

**Rules:** BR-INV-030, BR-APR-002, BR-APR-005

**Prototype:** V231's rejection of an adjustment.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; the dialog asks for the reason (1 to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/stock-adjustments/{id}/reject` with `If-Match` |
| 3 | System | Validates the body; locks the adjustment where the id and version match; checks it is `PENDIENTE` |
| 4 | System | Adds the `REJECT` step with the reason (`Approvals.reject`, BR-APR-002); sets `RECHAZADO` and the reason; inserts the `audit_event` |
| 5 | System | Answers `200` with the adjustment and the new `ETag` |
| 6 | Web | Shows "Se rechazó el ajuste." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `stock_adjustment.approve` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`reason` missing or blank), `TOO_LONG` (over 500), `INVALID_FORMAT` (control characters), `UNKNOWN_FIELD` |

**E3: Wrong status** (at Step 3) `INV_ADJUSTMENT_STATUS_INVALID` (BR-INV-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not `PENDIENTE`: `409` with `params.status` |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester rejects their own request: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`. (A requester who changes their mind waits for another person: an adjustment has no withdrawal, as a transfer has none) |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/stock-adjustments/{id}/reject`: synchronous. **`If-Match` required.** Body: `{ "reason": "…" }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: UC-INV-031's shape with `status` `RECHAZADO`, `rejectionReason`, the round `REJECTED`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_ADJUSTMENT_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-034-01 | Reject on screen | In the second demo company, an adjustment the spec requests as the assistant | The logistics manager "Rechazar", a reason, confirms | The notice; "Rechazado" with the reason | No stock moved | e2e |
| TC-INV-034-02 | Reject, round, audit | A pending adjustment by A | B rejects with a reason | `200`, `RECHAZADO`, `version` +1 | `rejectionReason`; round `REJECTED` with `REJECT` by B and the reason; one `audit_event` `stock_adjustment.reject` WARNING; no entry, no movement | api |
| TC-INV-034-03 | Refusals | A pending adjustment by B (who holds `.create` and `.approve`); one by A; an applied one | B rejects its own; no reason; 501 characters; reject the applied one; `If-Match: "0"`; as A (without `.approve`) | `422 APR_SEGREGATION_OF_DUTIES`; `400` `REQUIRED`; `400` `TOO_LONG`; `409 INV_ADJUSTMENT_STATUS_INVALID`; `412`; `403` | Nothing changed | api |

### UC-INV-035: Check a chunk of the item import

**Goal:** See, before anything is written, what a chunk of the item master would do: which rows are new, which already exist and which would be refused, and which families and subfamilies would be created.

**Description:** The browser reads the client's item master (a CSV), drops the blocked rows and the columns that are never sent (BR-INV-033), and sends it in chunks of 1 to 499 rows. This call answers each row's outcome (`NEW`, `EXISTS` or `REFUSED` with its problems) and the catalogue nodes the chunk would create; it writes nothing. The import itself is UC-INV-036. Slice 12g (V231 round 6, N-2).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Clases y familias" › "Importar artículos", a file picked; the page checks each chunk |

**Preconditions:** Permission `product.import`.

**Postconditions (Success):** Nothing changes; no audit event (a read).

**Rules:** BR-INV-033, BR-INV-014, BR-APR-005

**Prototype:** none: V231 has no file importer (`CatalogStorage177` L7092 merges its embedded master at run time, `ensureCatalog177` L21466; prototype parity, "Importación de artículos").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the file; the page reads it, shows the counts by load status and the rows it will not send, and splits the rest into chunks of at most 499 |
| 2 | Web | Sends each chunk to `POST /api/v1/product-imports/check` |
| 3 | System | Checks `product.import`; validates the body as UC-INV-036 step 3 does |
| 4 | System | Reads, in one read-only transaction and a fixed number of statements: the company's products holding the chunk's codes and barcodes, and the catalogue nodes on the chunk's paths |
| 5 | System | Gives each row its outcome: `EXISTS` when its code is a product of the company (nothing else is checked for it); otherwise `NEW`, or `REFUSED` with every problem UC-INV-036 would refuse it for (E3..E6 there) |
| 6 | System | Answers `200` with the rows in request order, the counts and the nodes the `NEW` rows would create |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.import` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error, as UC-INV-036 E2: the body's faults are not a row's outcome |

#### The file (web, slice 12g stage 2)

A CSV the browser reads ("Importar artículos", `/inventario/articulos/importar`, `product.import`; nothing is uploaded until "Comprobar"). Its separator is taken from the header line; its columns are found by header name, folded (lower case, no accents, spaces as `_`, a joining "de" dropped, so `Código de barras` is `codigo_barras`):

| Column | Required | Sent as | Notes |
|---|---|---|---|
| `codigo` | yes | `code` | upper-cased; the API's format |
| `nombre` | yes | `name` | |
| `clase` | yes | `classCode` | an existing class |
| `familia_codigo`, `familia` | yes | `familyCode`, `familyName` | |
| `subfamilia_codigo`, `subfamilia` | yes | `subfamilyCode`, `subfamilyName` | |
| `codigo_barras` | no | `barcode` | |
| `unidad` | no | `unit` | blank: `unidad` |
| `nota_revision` | no | `reviewNote` | |
| `estado_carga` | no | never | "REVISAR ANTES DE CARGAR" and "NO ACTIVAR" block the row; counted by status |
| `tipo` | no | never | when present, a blank kind or one other than `PRODUCTO` blocks the row |

Any other column (a price, a cost, a stock, an account) is never read. A blocked row and a row with a bad cell (a missing or malformed value, a code or barcode repeated in the file, named on its later row) are listed with their reason and never sent; the rest are sent in parts of at most 499, each checked (UC-INV-035) and then imported one after the other (UC-INV-036), each part with its own `Idempotency-Key`, kept on a retry. "Importar" needs every part checked with no row refused; a refused part stops the import there (the parts before it stay imported) and "Importar" goes on from it. "Descargar plantilla" gives the header and a synthetic row.

#### Alternative Flows

**A1: Every row exists** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every row `EXISTS`, no node; the page says there is nothing to import in that chunk |

#### API Endpoint

`POST /api/v1/product-imports/check`: synchronous, writes nothing (no `Idempotency-Key`). Body as UC-INV-036. Each row's `problems` holds `{ field, code, params }`: `code` is `INV_IMPORT_CLASS_UNKNOWN` (`classCode`), `INV_IMPORT_NODE_NAME_MISMATCH` (`familyName` or `subfamilyName`, with `params.path`), `INV_IMPORT_BARCODE_TAKEN` (`barcode`, with `params.product`) or `REFERENCE_INACTIVE` (`classCode`, `familyCode` or `subfamilyCode`). `newNodes` lists each family and subfamily to create once, parents first, by path.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "rows": [ { "code": "70001", "barcode": "7400000000017", "name": "Agua pura 600 ml", "unit": "unidad", "reviewNote": null,
              "classCode": "AB", "familyCode": "BEB", "familyName": "Bebidas", "subfamilyCode": "AGU", "subfamilyName": "Aguas" } ] }
```

**Sample Response** `200`

```json
{ "rows": [ { "row": 1, "code": "70001", "outcome": "NEW", "problems": [] } ],
  "counts": { "new": 1, "exists": 0, "refused": 0 },
  "newNodes": [ { "path": "AB/BEB/AGU", "level": 3, "name": "Aguas" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-035-01 | Each outcome | A class with a family; a product holding a code and another a barcode; an inactive subfamily; a family named otherwise | A chunk of a new row on a new subfamily, one on an existing code, one per refusal (unknown class, the other name, the taken barcode, the inactive subfamily) | `200` | Each row's outcome and problems with their params; the counts; `newNodes` once by path, the family before its subfamily; nothing written | api |
| TC-INV-035-02 | Faults; no permission; another company's nodes | A class of company B only | A row with no unit; a user without `product.import`; a chunk naming B's class as company A | `400` `REQUIRED` on `rows[0].unit`; `403`; `200` with `INV_IMPORT_CLASS_UNKNOWN` | | api |

### UC-INV-036: Import a chunk of the item master

**Goal:** Bring the client's goods into the catalogue without typing them one by one.

**Description:** Imports a chunk of 1 to 499 rows whole or not at all (BR-INV-033): each new row becomes a good on its subfamily, for purchase and not for sale, with no price, stock or cost; a missing family or subfamily is created first; a row whose code exists is skipped and reported. Two imports of one company run one after the other. Slice 12g (V231 round 6, N-2; codes proposed by Claude, confirmed by the client).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Importar artículos" › "Importar", after every chunk checked; the page sends the chunks one after the other |

**Preconditions:** Permission `product.import`. The classes the file names exist, with their accounts set (UC-INV-013, UC-INV-014).

**Postconditions (Success):** One `item_class` per new family and subfamily (active, no account, `version` 1); one `product` per new row (`PRODUCTO` on its subfamily, the row's code, barcode, name, unit and review note, minimum 0, `purchasable` true, `sellable` and `consumable` false, `UNIDAD` of 1, no origin, active, `version` 1) with its tier from 0 at 0 and its creation's history row (BR-INV-025); one `audit_event` `product_import.chunk` (INFO, entity type `product_import`, no entity id) with the created products' codes, the skipped codes and the created nodes' paths.

**Rules:** BR-INV-033, BR-INV-014, BR-INV-018, BR-INV-025, BR-APR-005

**Prototype:** none (UC-INV-035).

**Volume (measured 2026-12-08, the db-reviewer's request):** six chunks of 499 synthetic rows into one company (2,994 products) on the test container, the probe's rows spread over 26 families and about 1,600 subfamilies (the real file has 124), so the first chunks each created hundreds of nodes one by one: a check 12-57 ms, an import 715, 656 and 536 ms for the chunks that created most nodes, 146-229 ms for the later ones (the representative figure for the real file). The three reads with a 499-element array: the codes on `product_code_uq` and the barcodes on `product_barcode_uq` (bitmap index scans, 0.5 ms each; the query names `barcode IS NOT NULL`, the partial index's predicate), the paths a sequential scan of `item_class` (499 of 1,640 rows wanted, 0.3 ms), which an index would not beat at that share. No new index.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Checks the counts of every chunk (UC-INV-035), "Importar", confirms |
| 2 | Web | Sends each chunk to `POST /api/v1/product-imports` with its own `Idempotency-Key`, one after the other |
| 3 | System | Checks `product.import`; validates the body: 1 to 499 rows; per row the code (`^[A-Z0-9][A-Z0-9._-]*$`, 1 to 30), the barcode (optional, `^[0-9A-Za-z-]+$`, 1 to 50), the name (1 to 200), the unit (1 to 20), the review note (optional, 1 to 500), the class, family and subfamily codes (`^[A-Z0-9]{1,6}$`) and the family and subfamily names (1 to 100), each text trimmed and of one line; a code or a barcode repeated in the chunk |
| 4 | System | In one transaction: takes the company's import lock (a transaction-level advisory lock); reads the products holding the chunk's codes and barcodes; the rows whose code exists are skipped |
| 5 | System | Reads the nodes on the new rows' paths `FOR SHARE`, in path order; checks each new row (E3..E6), the first refusal in row order answering |
| 6 | System | Creates each missing family under its class, then each missing subfamily under its family (the database sets the level and path) |
| 7 | System | Inserts the new products, their tiers from 0 at 0 and their creation's history rows, in row order; writes the audit event |
| 8 | System | Answers `200` with the created products (`row`, `id`, `code`), the skipped rows (`row`, `code`) and the created nodes (`id`, `path`, `level`, `name`) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.import` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with every field error, named `rows[n].<field>`: `REQUIRED` (the unit, the name, a code or a name of a node), `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE` (`rows` empty or above 499), `NOT_UNIQUE` (a code or a barcode the chunk repeats, on its second row), `UNKNOWN_FIELD` (a price, a cost or a column the import does not take) |

**E3: Unknown class** (at Step 5) `INV_IMPORT_CLASS_UNKNOWN` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.row` (1-based) and `params.classCode`: the company has no class of that code; nothing is written |

**E4: A node named otherwise** (at Step 5) `INV_IMPORT_NODE_NAME_MISMATCH` (BR-INV-033, BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.row` and `params.path`: the family or subfamily exists under its parent, or an earlier row of the chunk creates it, with another name (names are compared exactly); nothing is written |

**E5: An inactive node** (at Step 5) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` `REFERENCE_INACTIVE` on `rows[n].classCode`, `familyCode` or `subfamilyCode`: a product is not placed on, and a node is not created under, an inactive node |

**E6: The barcode is taken** (at Step 4) `INV_IMPORT_BARCODE_TAKEN` (BR-INV-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.row` and `params.product` (the code of the product that holds it); nothing is written |

**E7: Repeated request; a product or node created meanwhile** (at Steps 2, 7) `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`; `VALIDATION_FAILED`; a lock wait `SERVICE_UNAVAILABLE` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the stored `200`; with another body `422`; while the first runs `409`. A product or a node created by hand (UC-INV-004, UC-INV-013) between the reads and the insert, which the import lock does not hold off: `400` `NOT_UNIQUE` from the unique index, on `rows` with `params.field` (`code` or `barcode`) for a product, on the row's `familyCode` or `subfamilyCode` for a node; sent again, the chunk skips it or refuses it as above. A lock wait past the timeout `503` |

#### Alternative Flows

**A1: Every row exists** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Nothing is created; `200` with every row skipped and an audit event naming the skipped codes |

**A2: A chunk sent again after a failure** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends again only the chunks not yet imported; a chunk imported by an earlier attempt with another key comes back with its rows skipped |

#### API Endpoint

`POST /api/v1/product-imports`: synchronous, all or nothing. **`Idempotency-Key` required.** Body: `rows` (1 to 499): `[{ code, barcode, name, unit, reviewNote, classCode, familyCode, familyName, subfamilyCode, subfamilyName }]` (`barcode` and `reviewNote` may be `null` or absent). The server receives JSON rows; no file is sent or stored, and no price, cost, stock, kind, load status or short name is accepted (`UNKNOWN_FIELD`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request:** as UC-INV-035.

**Sample Response** `200`

```json
{ "created": [ { "row": 1, "id": "…", "code": "70001" } ], "skipped": [],
  "newNodes": [ { "id": "…", "path": "AB/BEB/AGU", "level": 3, "name": "Aguas" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INV_IMPORT_CLASS_UNKNOWN` (422), `INV_IMPORT_NODE_NAME_MISMATCH` (409), `INV_IMPORT_BARCODE_TAKEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-036-01 | Import a chunk | A class with a family; a product holding one of the codes | Three rows: one on a new family and subfamily with a review note, one on the existing family's new subfamily, one on the existing code | `200` | Two products as BR-INV-033 says (`PRODUCTO`, for purchase only, minimum 0, `UNIDAD`/1, no origin, the note), each with its tier 0 at 0 and a history row with no reason; the existing product unchanged and reported skipped; the family and two subfamilies created once; the product's `GET` shows `reviewNote`; audit event | api |
| TC-INV-036-02 | Field errors | none | No rows; 500 rows; no unit; a code `ab`; a node code of 7; a code twice; a barcode twice; `price`; a line break in a name | `400` | Each field error under `rows[n]` | api |
| TC-INV-036-03 | Refusals leave nothing | As TC-INV-035-01 | A chunk of a good row and, in turn, an unknown class, the family named otherwise, the same new family named twice otherwise, a taken barcode, an inactive subfamily | `422` `INV_IMPORT_CLASS_UNKNOWN`; `409` `INV_IMPORT_NODE_NAME_MISMATCH` twice; `409` `INV_IMPORT_BARCODE_TAKEN`; `400` `REFERENCE_INACTIVE` | `row`, `classCode`, `path`, `product`; no product, node or audit event written | api |
| TC-INV-036-04 | Idempotency; no permission; another company | none | The same key twice; another body; a user without `product.import`; company B importing the codes company A holds | `200` twice the same; `422`; `403`; `200` with B's products created | One import per key; A's products untouched | api |
| TC-INV-036-05 | 499 rows in one chunk | A class | 499 new rows on 5 new subfamilies | `200` within the request limits | 499 products, 499 history rows | api |
| TC-INV-036-06 | Two imports at once | Two chunks naming the same new family and one code | Both, in two transactions | Both `200` one after the other | The family created once; the shared code created by the first and skipped by the second | api |
| TC-INV-036-07 | Import a file on screen (stage 2), then clear the note | The second demo company's classes | "Importar artículos", a CSV of three rows (one blocked, one existing code, one new with a review note), check, "Importar"; on the new product's page "Marcar como revisado" | The counts, the blocked row not sent, the existing code reported skipped, the new product in the list with its note on its page; the note cleared (UC-INV-005 A6) | The existing product kept its name; in `finally` the new product is deactivated | e2e |

### The purchase reports (slice 17-rest, designed 2026-12-10)

Three reads of what the company buys, V231's "Reportes" of the purchases group (`nav67` L21678: "Reabastecimiento", "Historial de costos", "Reportes de compras"), from c-39 a with c-106 b's formula. The approved 17-rest list (2026-12-10) and the user's answers of that day: decision 3 (the fallback to the minimum, the divisor 90, whole units), 5 (`supplier_invoice.read` for the history and the purchases by supplier), 6 (no "Saldo" column), 9 (no purchase order from the replenishment). The three are served by `reporting` (package `reporting.rep`, `PurchaseReports.kt`), reading `stock_movement`, `stock_balance`, `product`, the prices and `supplier_invoice` as it serves the purchases book and the inventory book; the pending of the open orders comes from `purchasing.api.OrderPending` (new), whose arithmetic is BR-PUR-009's in purchasing, its one home. UC-INV-038 is `reporting`'s too (stage 2's choice, against stage 1's design in `purchasing`): its search reads the item's code and name, which `purchasing` may not join in SQL (one owner per table), while `reporting` reads the lower modules' tables as the books do; UC-INV-015, one product's tab, stays `purchasing`'s. Web: the reporting area, routes under `/reportes/compras/`, in the rail's purchases group. Every use case is a read: no table, no audit event but the CSV's `report.export`.

### UC-INV-037: Replenishment of a branch

**Goal:** The buyer sees, for one branch, which items to buy and how many so that the stock covers each item's coverage days, or reaches its minimum.

**Description:** For the branch, every active `PRODUCTO` for purchase with a stock record there, with its stock, what the open orders still have to bring (`pending`), its net units sold in the last 90 days (`sales90`), its minimum and coverage days, and the suggestion of BR-INV-034 in base units and in purchase presentations, with its `basis` (`COVERAGE`, or `MINIMUM` for an item with no coverage days). A row is listed when its suggestion is above 0 or it is low (BR-INV-004, shown). The list price (the branch's price, else the base price, BR-INV-024) is shown, never a cost; the main supplier is shown to group the buying. Nothing is created: no purchase order (decision 9). The page "Reabastecimiento" (`/reportes/compras/reabastecimiento`) with the branch picker and "Descargar CSV".

| Field | Value |
|---|---|
| Primary Actor | Reader (a buyer, holding both codes) |
| Trigger | Opens "Compras › Reabastecimiento", picks a branch |

**Preconditions:** Permissions `stock.read` and `purchase_order.read`.

**Postconditions (Success):** none; a read (the CSV writes `report.export`).

**Rules:** BR-INV-034, BR-INV-004, BR-INV-017, BR-INV-024, BR-PUR-009, BR-APR-005

**Prototype:** V231 `replenish67` L21842 ("Reabastecimiento", the "Bodega" select, L21839). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** none: one branch's whole answer, at most its products with a stock record (about 3 000), not paged.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Reabastecimiento"; the branch picker defaults to the first active branch by code (or the one in the URL, `?sucursal=`) |
| 2 | Web | Sends `GET /api/v1/replenishment` with `branchId` |
| 3 | System | Checks `purchase_order.read` as well (E1); validates the parameters (E2); reads today in Guatemala from the clock; finds the branch (E3) |
| 4 | System | In one read-only snapshot: the branch's active `PRODUCTO` items for purchase with a stock record, with their stock, minimum, coverage days, purchase presentation and units, main supplier and list price; their net sales of the 90 days before today (`VENTA` less `ANULACION_VENTA` movements at the branch, by movement date); and the pending base quantity per item of the branch's open orders (`purchasing.api.OrderPending.byBranch`, one statement) |
| 5 | System | Computes each row by BR-INV-034, keeps those suggested above 0 or low, sorts by `suggested` descending, then the item's code |
| 6 | System | Answers `200` with the branch, `asOf` (today), `salesDays` (90) and the rows |
| 7 | Web | Shows the table: Artículo (code and name), Presentación, Existencia, Pendiente de recibir, Venta 90 días, Mínimo, Cobertura (días), Base ("Cobertura" or "Mínimo"), Sugerido (base units and presentations), Proveedor principal, Precio de lista; a low row tagged "Bajo mínimo"; the note "Sugerencia de compra. No genera órdenes de compra."; empty: "Ningún artículo de esta sucursal necesita reabastecerse." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `stock.read`: `403` with `params.permission` = `stock.read`; with it but without `purchase_order.read`: `403` with `params.permission` = `purchase_order.read` |
| 2 | Web | The menu entry shows only to a holder of both |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `branchId` missing or not a UUID, or an unknown parameter: `400` with `params.param` |

**E3: Branch not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The branch does not exist or is another tenant's: `404` |

#### Alternative Flows

**A1: An item with no coverage days** (at Step 5) (BR-INV-034)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Coverage days none or 0: `basis` `MINIMUM`, the suggestion the shortfall to the minimum less stock and pending; with no minimum either, the item is not listed |

**A2: A low item that needs nothing** (at Step 5) (BR-INV-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An item at or below its minimum whose pending orders already cover its need is listed with `suggested` 0 and `low` true |

**A3: As a file** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV": the same `GET` with `Accept: text/csv` (`FileDownload`) |
| 2 | System | The rows as CSV (the books' format), `reabastecimiento-<código de sucursal>-<fecha>.csv`; an `audit_event` `report.export` (INFO) with `report` `replenishment`, the branch and the date |

#### API Endpoint

`GET /api/v1/replenishment` (query `branchId`, required): synchronous, served by `reporting` (tag `INV`). Not paged: the whole answer, ordered by `suggested` descending, then the item's code (unique), computed in memory (a computed order cannot be backed by an index: stated, as for the boards). `Accept: text/csv` for the file. No sort or other filter parameter.

**Sample Response** `200`

```json
{ "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro" }, "asOf": "2026-12-10", "salesDays": 90,
  "items": [
    { "product": { "id": "…", "code": "AB-0101-0001", "name": "Frijol negro 1 lb", "unit": "unidad" },
      "purchasePresentation": "CAJA", "unitsPerPresentation": 24, "stock": 10000, "pending": 24000, "sales90": 180000,
      "minimum": 20000, "coverageDays": 30, "basis": "COVERAGE", "low": true, "suggested": 26000, "suggestedPresentations": 2,
      "mainSupplier": { "id": "…", "code": "PRV-2026-000004", "name": "Distribuidora La Central, S.A." }, "listPrice": 1500 } ] }
```

Quantities in thousandths of the base unit; `listPrice` cents (IVA included) or `null` ("Sin precio"); `suggestedPresentations` whole presentations, `ceil(suggested / (unitsPerPresentation × 1000))`; `mainSupplier` `null` when the item names none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

**Plan (measured at stage 2, 2026-12-10, `PurchaseReportPlanTest`, `-PvolumeTests`):** 2 600 products, 3 000 pairs over 4 branches (every product at the heaviest branch, 400 pairs over the other three), 498 000 stock movements (60 % sales over 12 months), 300 open order lines; the 90-day aggregate of one branch measured as a `LATERAL` probe of `stock_movement_book_idx` per pair and against a partial index on the sales by date; the index added only if the figures ask for it (60 ms budget). Measured at the heaviest branch, warm, the request as a whole (the open orders' pending included): 40 to 43 ms through `stock_movement_book_idx` (the statement 38 ms with node timing off); 15 to 17 ms with a partial covering index `stock_movement (tenant_id, product_id, branch_id, movement_date) INCLUDE (kind, quantity_out, quantity_in) WHERE kind IN ('VENTA', 'ANULACION_VENTA')`, read index-only. Within the budget, so **no index**: the partial index is the recorded option for when a branch's items or sales grow, at the cost of one more index entry on every sale and its void. UC-INV-038's first page of 90 days takes under 1 ms through `supplier_invoice_date_idx` (12 ms with `q`), and UC-INV-039's page and summary of a year 3 ms each, on 11a-1's 15 000 supplier invoices, each with one inventory line.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-037-01 | The replenishment on screen | The first demo company; the buyer | Open "Reabastecimiento", pick a branch | The table, or the empty state; "Descargar CSV" downloads a file | The branch in the URL | e2e |
| TC-INV-037-02 | The coverage formula (BR-INV-034) | An item at a branch with coverage 30 days, sales of 180 units in the last 90 days, one sale today, one sale 91 days ago, a voided sale of 6 within the window, stock 10, an approved order pending 24 of it | `GET` | `200` | `sales90` 174 (today's and the 91-day-old left out, the void subtracted); need `ceil(174 × 30 / 90)` = 58; `suggested` 58 − 10 − 24 = 24; `suggestedPresentations` by its units; `basis` `COVERAGE` | api |
| TC-INV-037-03 | The fallback, the low flag and who is left out (A1, A2) | Items: no coverage days and minimum 20 with stock 5 and nothing pending; coverage 0 and minimum 0; low with its need covered by an order; a service; an inactive good; a good not for purchase; a good with no stock record at the branch | `GET` | `200` | The first `MINIMUM` with `suggested` 15; the second, the service, the inactive, the not-for-purchase and the unmoved ones absent; the third `suggested` 0 and `low` true | api |
| TC-INV-037-04 | The pending is the order's (BR-PUR-009) | An order of the branch `APROBADA` of 2 boxes of 24, 30 units billed by a posted invoice and 6 held by a waiting one; an order of another branch; a cancelled order | `GET` | `200` | `pending` 12 units, the same as UC-PUR-010's pending of that line; the other branch's and the cancelled order's not counted | api |
| TC-INV-037-05 | Order, list price and file | Three suggested items, two with the same suggestion; one with a branch price, one with only a base price, one with a base price of 0 | `GET`; `Accept: text/csv` | `200` | `suggested` descending, the tie by code; `listPrice` the branch's, the base, `null`; the CSV's rows in the same order and one `report.export` event | api |
| TC-INV-037-06 | Permissions, parameters and tenants | A user with `stock.read` only; one with `purchase_order.read` only; another tenant's branch | `GET` as each; `branchId=abc`; no `branchId`; `foo=1`; the other tenant's branch | `403` with `purchase_order.read`, then `stock.read`; `400 QUERY_PARAM_INVALID` three times; `404 RESOURCE_NOT_FOUND` | Nothing of the other tenant in any answer | api |

### UC-INV-038: Purchase price and cost history of every item

**Goal:** The buyer or the accountant finds what was paid for any item, when and to whom, across items and suppliers.

**Description:** Lists the `INVENTARIO` lines of the company's supplier invoices `CONTABILIZADA` dated in a range (BR-INV-035), any item: the invoice's date and number, the supplier as the invoice copied it, the branch, the item, the presentation with its units, the quantity in presentations and in base units, the price per presentation (IVA included), the line's base and the net unit cost per base unit (BR-INV-011). Filters: the range (`from`, `to`, by invoice date; the last 90 days by default, at most three years), the supplier, the item, and `q` (contains, ignoring case and accents: the item's code or name, or the invoice's number or the DTE's series and number). UC-INV-015 is the same lines for one product, on its page. Served by `reporting`. The page "Historial de compras" (`/reportes/compras/historial`), V231's "Historial de costos".

| Field | Value |
|---|---|
| Primary Actor | Reader (holding both codes) |
| Trigger | Opens "Compras › Historial de compras" |

**Preconditions:** Permissions `supplier_invoice.read` and `product.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INV-035, BR-INV-011, BR-PUR-008, BR-APR-005

**Prototype:** V231 `histRender` L21690 ("Historial de precios y compras", the search "Buscar artículo, proveedor o factura"). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** none: `hasNext` only (arbitrary filters; `backend/CLAUDE.md`, "Counts").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Historial de compras"; the range defaults to the last 90 days |
| 2 | Web | Sends `GET /api/v1/purchase-history` with the filters and page of the URL |
| 3 | System | Checks `product.read` as well (E1); validates the parameters (E2) |
| 4 | System | Reads the lines of the range with the filters, ordered, one page plus one row (`supplier_invoice_date_idx`, or `supplier_invoice_line_product_idx` with an item, or `supplier_invoice_supplier_idx` with a supplier) |
| 5 | System | Answers `200` with the page (`hasNext`) |
| 6 | Web | Shows the table: Fecha, Factura (number, a link to the invoice; DTE series and number under it), Proveedor (name and NIT), Sucursal, Artículo (code and name), Presentación, Cantidad, Precio unitario con IVA, Costo unitario sin IVA, Valor; "Cargar más"; empty: "Sin compras en este rango." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read`; with it but without `product.read`: `403` with `product.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `from` after `to`, a range longer than three years, `supplierId` or `productId` not a UUID, `q` empty or over 100 characters: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: An unknown supplier or item** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `supplierId` or `productId` of no invoice line of the company (another tenant's included): an empty page, never a `404` (a filter, not a resource) |

**A2: A voided or waiting invoice** (at Step 4) (BR-INV-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its lines are left out |

#### API Endpoint

`GET /api/v1/purchase-history`: synchronous, served by `reporting` (tag `INV`). The answer is `{ from, to, items, page }` (the range used, then the list shape). **Offset pagination** (`page`, `size` up to 200, default 50). Filters: `from`, `to` (ISO dates; default today less 89 days to today in Guatemala; at most three years apart), `supplierId`, `productId`, `q` (1 to 100). Sortable field: `invoiceDate`; default `-invoiceDate`, then the invoice's number descending, the line number descending, the line's invoice id last. Item: `invoice` (`{ id, number, dteSeries, dteNumber }`), `invoiceDate`, `supplier` (`{ id, nit, name }`, the invoice's copies), `branch` (`{ id, code, name }`), `product` (`{ id, code, name, unit }`), `lineNo`, `presentation`, `factor`, `presentationQuantity` (thousandths of presentations), `quantity` (thousandths of the base unit), `unitPrice` (cents per presentation, IVA included), `amount` (cents), `base` (cents), `unitCost` (cents per base unit, `base × 1000 / quantity` half away from zero, as UC-INV-015).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

**Plan (to measure at stage 2, `-PvolumeTests`):** three years of invoices (about 100 000 inventory lines): the default 90-day page, an item filter, a supplier filter, and `q` over a year (a scan of the range, its cost stated).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-038-01 | The history on screen | The first demo company; the accountant | Open "Historial de compras"; search an item's name | The table filtered; "Cargar más" when there are more | The filters in the URL | e2e |
| TC-INV-038-02 | What is listed and its figures (BR-INV-035, A2) | Invoices: one with two inventory lines in boxes of 24 and a GASTO line; one voided; one waiting for authorisation; one dated 100 days ago | `GET` | `200` | The two inventory lines only, newest first; `unitPrice` per box with IVA, `quantity` in base units, `unitCost` per unit without IVA; the voided, the waiting and the old invoice's lines absent (the old one present with `from` 100 days back) | api |
| TC-INV-038-03 | Filters, order and pages | Lines of two suppliers and three items over two dates, a tie on date | `supplierId`; `productId`; `q` an item's name without accents in lower case; `q` an invoice's number; `size=2&page=2`; `sort=invoiceDate` | Each filtered; pages stable | No line repeated across pages; ascending reverses the date and number | api |
| TC-INV-038-04 | Invalid parameters | none | `from` after `to`; a range of three years and a day; `from=2026-13-01`; `q` of 101; `sort=total`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID`; `PAGE_SIZE_INVALID` | api |
| TC-INV-038-05 | Permissions and tenants | A user with `product.read` only; one with `supplier_invoice.read` only; lines in tenant A | `GET` as each; as a user of B with A's `productId` | `403` with `supplier_invoice.read`, then `product.read`; `200` empty | Nothing of A in B's answer | api |

### UC-INV-039: Purchases by supplier over a range of dates

**Goal:** The buyer or the accountant sees how much the company bought from each supplier in a range.

**Description:** One row per supplier with live supplier invoices dated in the range (BR-INV-035): the supplier (its NIT and name as its latest invoice of the range copied them, and its id), the number of invoices, their base, IVA and total as stored (BR-PAY-008), with the range's totals over every row; no balance (decision 6: UC-PAY-005 and UC-PAY-030 give it). Served by `reporting`. The page "Compras por proveedor" (`/reportes/compras/por-proveedor`), V231's "Reportes de compras", with "Descargar CSV".

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens "Compras › Compras por proveedor", picks the range |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read (the CSV writes `report.export`).

**Rules:** BR-INV-035, BR-PAY-008, BR-APR-005

**Prototype:** V231 `report67` L21843 ("Reportes de compras", "Buscar proveedor"). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** the summary's `supplierCount` aggregated in SQL over the range with the rows' rule (bounded by the company's suppliers); the page carries `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; the range defaults to the current month to today |
| 2 | Web | Sends `GET /api/v1/reports/purchases-by-supplier?from=&to=` with the page |
| 3 | System | Validates the parameters (E2) |
| 4 | System | In one snapshot: the invoices `CONTABILIZADA` of the range grouped by supplier, ordered by total descending, then the supplier's name and id, one page plus one row; and the summary over every supplier of the range |
| 5 | System | Answers `200` with `from`, `to`, the rows, the summary and the page |
| 6 | Web | Shows the table: Proveedor (name and NIT), Facturas, Base, IVA, Total, and the totals row; a supplier's name searches the rows shown ("Buscar proveedor", in the page); empty: "Sin compras en este rango." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `from` after `to`, a range longer than three years: `400 QUERY_PARAM_INVALID` with `params.param`; `size` above 200: `PAGE_SIZE_INVALID` |

**E3: The file is too large** (at Step 2 of A2) `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | More rows than one download allows (the books' cap): `422` with `params.max` |

#### Alternative Flows

**A1: A voided or waiting invoice** (at Step 4) (BR-INV-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not counted: a supplier with only such invoices in the range is not listed |

**A2: As a file** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV": the same `GET` with `Accept: text/csv` |
| 2 | System | Every row and the totals, `compras-por-proveedor-<desde>-<hasta>.csv`; an `audit_event` `report.export` (INFO) with `report` `purchases-by-supplier`, `from` and `to` |

#### API Endpoint

`GET /api/v1/reports/purchases-by-supplier`: synchronous, served by `reporting` (tag `INV`). Parameters `from`, `to` (ISO dates; default the first of the current month to today in Guatemala; at most three years apart), `page`, `size` (offset, up to 200, default 50). No sort parameter: total descending, the name, the supplier's id last. Item: `supplier` (`{ id, nit, name }`), `invoiceCount`, `base`, `vat`, `total` (cents). `summary`: `supplierCount`, `invoiceCount`, `base`, `vat`, `total`. `Accept: text/csv` for the file.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

**Plan (to measure at stage 2, `-PvolumeTests`):** three years of invoices grouped by supplier (`supplier_invoice_date_idx`); capped at a shorter range if it fails the 60 ms budget.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-039-01 | The report on screen | The first demo company; the accountant | Open "Compras por proveedor"; pick a range; "Descargar CSV" | The table and its totals; a file | The range in the URL | e2e |
| TC-INV-039-02 | The sums per supplier (BR-INV-035, A1) | Supplier S1 with two posted invoices and one voided in the range, one posted outside; S2 with one waiting invoice; S3 with one posted invoice whose name changed since (a new invoice copied the new name) | `GET` the range | `200` | S1 2 invoices with their base, IVA and total; S2 absent; S3 named as its latest invoice; total descending; the summary the sum of the rows | api |
| TC-INV-039-03 | Pages and file | 3 suppliers, two with the same total | `size=2`, `page=2`; `Accept: text/csv` | The tie by name; the CSV with every row and the totals | One `report.export` event | api |
| TC-INV-039-04 | Invalid parameters, permission and tenants | A user without `supplier_invoice.read`; invoices in tenant A | `from` after `to`; three years and a day; `foo=1`; `size=201`; as that user; as a user of B | `400 QUERY_PARAM_INVALID` three times; `400 PAGE_SIZE_INVALID`; `403`; `200` without A's suppliers | | api |

## Implementation Status

Backend built 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"): module `inventory` (`inv`), the migrations `inv_stock` and `apr_round_steps` (ADR-0017, amended 2026-11-21), the demo seeds `db/seeds/090_demo_inventory.sql`, the permissions in the seeded profiles and the register row C-003 (`db/COUNTERS.md`, reconciled by `stock_balance_drift()`). UC-INV-007 is served by the `reporting` module with the other books (`reporting.fin.InventoryBook`); the use case stays INV. The database was reviewed by db-reviewer (three blockers fixed: a skipped insert moved balances, a transfer's movements needed no transfer, the counter had no register row). BR-INV-005 becomes Confirmed with the screens.

Web built 2026-11-21: the area `inventory` (`web/projects/areas/inventory`), routes `/inventario/articulos` (list and the product's page `/inventario/articulos/:id` with its kardex), `/inventario/existencias`, `/inventario/libro` and `/inventario/traslados`, each behind the use case's permission, with the e2e specs `web/e2e/inventory.products.spec.ts` (TC-INV-001-01, 002-01, 004-01, 005-01), `inventory.stock.spec.ts` (TC-INV-006-01, 007-01) and `inventory.transfers.spec.ts` (TC-INV-008-01..011-01). What the web does differently or leaves out:

- The screen bars the requester of a transfer by comparing `requestedBy.id` with the signed-in user (BR-APR-002; the API decides).
- The products list shows Existencia with a "Bajo en N sucursales" tag, Mínimo, Costo promedio and Valor (with `stock_cost.read`), Precio base and Estado; the low tag is not repeated as a separate column.
- The transfers table folds two pairs of columns so the row and its actions fit a desktop page: "Solicitud" holds the date (the sortable `requestedOn`) and who requested it; "Estado" holds the tag, who decided and when, and the reason of a rejection. The route shows the branch codes, then their names. "Autorizar" and "Rechazar" are outlined buttons on the row (the page's one filled action is "Nuevo traslado").
- "Autorizar" asks first and then runs the request outside the confirmation, so a refusal for stock (`INV_INSUFFICIENT_STOCK`) is said in a toast with the available and requested quantities; the confirmation's inline error shows no parameters.
- The request dialog reads the origin's stock from the product's own answer (UC-INV-002, `stock` per branch, 0 when absent) and refuses a quantity above it before sending, as the API does (BR-INV-002).
- "Imprimir" on Existencias and on the book loads every page of the filter first (200 per request, at most 5 000 rows; past that a toast asks to filter), then opens the browser's print dialog with the print layout of `@bba/ui`. The print heading and the two actions are an area-local copy of the reports' header (`shared/document-header.ts`): the `reporting` area's one cannot be imported from another area, and it is a candidate for `@bba/widgets` when a third screen needs it.
- The kardex's branch is in the URL (`?sucursal=<id>`) and is chosen among the branches of the product's stock table; with no stock record the product page shows "Sin existencia" and no kardex.
- **Slice 12a stage 4a (2026-12-02), "Clases y familias" (UC-INV-012..014), route `/inventario/clases` behind `product.read`, menu entry after "Artículos / Productos":** the pattern "Workspace" with the classes in the rail ("Todo el catálogo" and each class with the products under it), the tree (code, name, state, products under the node) and the selected node's card (level, parent, active nodes below, products on the node itself, and the three accounts and the business line that apply, each tagged "Propia", "Heredada" or "Cuenta del sistema"). The class and the node are in the URL (`?clase=AB&nodo=<id>`). "Nueva clase" in the header and "Nueva familia" / "Nueva subfamilia" on the card of an active class or family (`item_class.create`); "Editar", "Desactivar", "Activar" on the card (`item_class.update`), the deactivation through a confirmation that says the products keep the class (A2). The dialog shows the accounts and the business line only to `item_account.update`, each picker only with `account.read` or `dimension.read` (else a note), offering the active posting accounts of the kind's family (the API checks the rest and the refusal's reason goes under the picker), with the value an empty picker leaves in force as its hint. The parent picker offers active classes and families only; it comes after the code and the name, because an autocomplete focused first opens its list over the dialog. A `412` reloads the whole catalogue (there is no single-node `GET`) and keeps what was typed. The demo catalogue is seeded in both companies (`db/seeds/120_demo_item_catalogue.sql`, moved forward from stage 5), with no account on any node while a-42 is open.
- **Slice 12a stage 4b (2026-12-02), the products (UC-INV-001/002/004/005 as revised):** the list filters by a catalogue node (`?clase=<id>`, a picker of every node by path; the products on it and under it). The product's page shows its class among its data and a card "Cuentas que se aplican": the inventory, sales and cost accounts (a service: sales only) and the business line that apply, each tagged "Propia del artículo", "De la clase" or "Cuenta del sistema". The dialog adds the class (any active node, and the stored one if inactive) and, for `item_account.update`, the accounts and the business line as in the catalogue's dialog, each hint naming what an empty picker leaves in force (the chosen class's effective value). The kind is offered on a change only while the answer's `history` is empty; when it is null (unknown) or lists sources the kind is shown fixed with why, and the API's `INV_PRODUCT_HAS_HISTORY` is still answered if history appeared meanwhile. Switching to SERVICIO sets the minimum to 0 and empties the inventory and cost pickers in the same request (A3), and switching back restores them; the web refuses the switch itself, before sending, when the product names its own inventory or cost account and the user lacks `item_account.update` (the API would answer `403`).
- **Slice 12a-2 (2026-12-03), the item card (UC-INV-001/002/004/005 as revised, UC-INV-015):** the dialog adds "Origen" (Local by default on a new product), "Disponible para ventas" and, for a good, "Disponible para compras" and "Consumo interno" (switches), "Cobertura deseada" for a good, and for `supplier.read` "Proveedor principal" (the active suppliers and the product's own); on a family the code may be left blank, the hint showing the code the server generates. The page lists Origen, Uso, Proveedor principal ("No activo" when stopped) and Cobertura deseada among the product's data, and for `supplier_invoice.read` the card "Compras" (UC-INV-015). The purchasing widget's and the sales pickers ask for `purchasable=true` and `sellable=true`. Not on screen: a use or origin filter on the list (the API has them).
- **Slice 12a-3 (2026-12-04), the photo (UC-INV-016..018, UC-INV-001/002 as revised):** the photo sits at the top of "Datos del producto" (`bba-thumbnail` `lg`, 128 px, "Sin foto" when absent), the thumbnail opens the photo in a dialog after renewing a link with less than 30 s left; "Agregar foto" / "Cambiar foto" open a dialog with `bba-file-upload` (JPG, PNG or WebP up to 10 MB), the thumbnail drawn there (upright, on white, 240 px, JPEG) and shown before "Guardar foto", which asks for the links, sends both files to the store with a bare `fetch` (no cookie, no XSRF header) and confirms with the version on screen; a `412` closes it with "El artículo cambió…" and reloads. "Quitar foto" asks first. The list shows the thumbnail (`sm`, 40 px) before the name, nothing without one. Not on screen: a portrait phone photo was not tried on a device (the canvas applies the camera's orientation, `imageOrientation: 'from-image'`).
- The book offers the branches of the stock answer (`GET /stock?size=1`) to who holds `stock.read`, and only "Todas" otherwise; an invalid or future `fecha` in the URL falls back to today.
- **Slice 12f stage 4 (2026-12-08), the opening loads (UC-INV-019..022):** "Carga inicial" closes the rail's group Inventarios (not in V136's rail). The list filters by branch (the branches of the stock answer, for `stock.read`), status and cut dates (`?sucursal=&estado=&desde=&hasta=&orden=&pagina=`), sorted by cut date (the number its tiebreaker) or number. "Nueva carga" takes the branch, the cut date (today by default, not after it), the counter account (the active posting equity accounts of the chart, `account.read`; the API refuses one a system role or a bank account names, under the picker) and, for `dimension.read`, a cost centre. The lines are typed (an active good, the quantity, the line's total value, the value per unit shown) or come from a CSV (`codigo`, `cantidad`, `valor` in Q with a point; "Descargar plantilla"): every code is looked up among all the company's products, so a service or an inactive good is named as such, and a repeated code is marked on its second row; nothing is sent while a row is marked. A file of more than 499 good rows says how many loads it becomes and "Registrar N cargas" records them one after the other, each with its own `Idempotency-Key` kept on a retry; when one is refused the page lists those already recorded and a retry sends only the rest. The entry's preview is summarised in two lines (the lines' total debited on their goods' inventory accounts, the total credited on the counter account): the account each good resolves to is the API's (BR-INV-015) and is not read in advance. A refusal's field errors go back on their typed line or file row (`lines[n]`, and the line `INV_OPENING_HAS_MOVEMENTS` names); `INV_MOVEMENT_BEFORE_LAST` has a text of its own here (the voided load's exit date, not "hoy"). The load's page shows the data, the lines with their unit cost, the entry and its reversal (links for `journal.read`) and the void's facts; "Anular carga" (warn, a reason of one line) shows disabled, with the reason in words, to the person who recorded the load (BR-APR-007). The journal entry's page links a `STOCK_OPENING` document to the load for `stock_cost.read` and labels the origin `INVENTORY` "Inventarios". Not on screen: the source and the cost centre of a load on the list (on its page only).

| UC | Status |
|---|---|
| UC-INV-001 | Implemented (backend and web); revision 12a: the class, the accounts and the business line backend implemented 2026-12-01 (stage 2a, `ProductClassApiTest`); web 2026-12-02 (stage 4b: the class filter, `?clase=<id>`); the fixed inventory account built 2026-12-03 (slice 12b: `stock_movement_fix_account_tg`, `product_guard`, `inventoryAccountFixed`, E9; TC-INV-005-09); revision 12a-2 stage 2 (the flags, the pickers' filters) backend implemented 2026-12-03 (`ProductFlagsApiTest`); revision 12a-3 (the photo's links) implemented (backend and web) 2026-12-04 (stage 2, TC-INV-017-10 and 017-11; stage 3, the thumbnail on screen); revision 12c (the purchase presentation, BR-INV-016): implemented (backend and web) 2026-12-07, slice 12c stage 2 |
| UC-INV-002 | Implemented (backend and web); revision 12a: the class, the accounts and the business line backend implemented 2026-12-01 (stage 2a, `ProductClassApiTest`); `history` for `product.update` 2026-12-02 (stage 4b, TC-INV-002-05); web 2026-12-02 (stage 4b: the class among the data and the card "Cuentas que se aplican" with each account's source); the fixed inventory account built 2026-12-03 (slice 12b: `stock_movement_fix_account_tg`, `product_guard`, `inventoryAccountFixed`, E9; TC-INV-005-09); revision 12a-2 stage 1 (the origin, the main supplier, the coverage days) backend implemented 2026-12-03 (`ProductCardApiTest`; the dialog sends the origin, the rest of the card's web is stage 4); revision 12a-3 (the photo's links) implemented (backend and web) 2026-12-04 (stage 2, TC-INV-017-10 and 017-11; stage 3, the thumbnail on screen); revision 12d (`branchPrices`) backend implemented 2026-12-07 (stage 1), the page's prices with stage 4; revision 12d web 2026-12-07 (stage 4, web): the product's branch prices on its page and a link to its price history; revision 12c (the purchase presentation, BR-INV-016): implemented (backend and web) 2026-12-07, slice 12c stage 2; revision 12g (`reviewNote`): backend implemented 2026-12-08 (slice 12g stage 1, TC-INV-036-01), web stage 2 (the note in a banner on the product's page, e2e TC-INV-036-07) |
| UC-INV-003 | Implemented (backend and web); the kinds `COMPRA` and `ANULACION_COMPRA`: backend and web (labels "Compra" and "Anulación de compra") with increment 6c-1; `VENTA` and `ANULACION_VENTA` designed with increment 7b-1, built 2026-11-25 (`V20261125100200__inv_sale_kinds`; the labels "Venta" and "Anulación de venta" with the web of 7b-1); the kardex row shows the sale's VTA number as text, as the invoice's; the kardex row shows the invoice's CMP number as text, not a link (the use case asks for none); revision 12f implemented (backend and web) 2026-12-08: an opening load's `APERTURA` labelled "Carga inicial" and its `ANULACION_APERTURA` "Anulación de carga inicial", the INI number a link to the load for `stock_cost.read` |
| UC-INV-004 | Implemented (backend and web); revision 12a: the class, the accounts and the business line backend implemented 2026-12-01 (stage 2a, `ProductClassApiTest`); web 2026-12-02 (stage 4b: the class picker and, for `item_account.update`, the accounts and the business line, TC-INV-004-10); the fixed inventory account built 2026-12-03 (slice 12b: `stock_movement_fix_account_tg`, `product_guard`, `inventoryAccountFixed`, E9; TC-INV-005-09) (the kind change is UC-INV-005's, stage 2b); the controlled-account guards built 2026-12-02 (slice 12a stage 3: `item_account_guard`, TC-INV-013-09; the other direction through `ledger.api.ControlledAccounts`, `ItemControlledAccounts`); revision 12a-2 stage 1 (the origin, the main supplier, the coverage days and the generated code) backend implemented 2026-12-03 (`ProductCardApiTest`; the dialog sends the origin, the rest of the card's web is stage 4); revision 12a-2 stage 2 (the flags) backend implemented 2026-12-03 (`ProductFlagsApiTest`); revision 12d (the tiers need `sale_price.update`, the first history row) backend implemented 2026-12-07 (stage 1, TC-INV-004-16), the dialog without the tiers with stage 4; revision 12c (the purchase presentation, BR-INV-016): implemented (backend and web) 2026-12-07, slice 12c stage 2 |
| UC-INV-005 | Implemented (backend and web); revision 12a: the class, the accounts and the business line backend implemented 2026-12-01 (stage 2a, `ProductClassApiTest`); the kind change backend implemented 2026-12-02 (stage 2b: migrations `pur_product_kind_history`, `sal_product_kind_history`, `inv_product_kind`, `inventory.api.ProductHistory`, `ProductKindApiTest`, and TC-INV-005-15 and 16 in `purchasing` and `integrations`); web 2026-12-02 (stage 4b: the kind offered while `history` is empty, the class, the accounts, A3's emptying on a switch to SERVICIO, TC-INV-005-12); the fixed inventory account built 2026-12-03 (slice 12b: `stock_movement_fix_account_tg`, `product_guard`, `inventoryAccountFixed`, E9; TC-INV-005-09); the controlled-account guards built 2026-12-02 (slice 12a stage 3: `item_account_guard`, TC-INV-013-09; the other direction through `ledger.api.ControlledAccounts`, `ItemControlledAccounts`); revision 12a-2 stage 1 (the origin, the main supplier, the coverage days) backend implemented 2026-12-03 (`ProductCardApiTest`; the dialog sends the origin, the rest of the card's web is stage 4); revision 12a-2 stage 2 (the flags) backend implemented 2026-12-03 (`ProductFlagsApiTest`); revision 12d (`priceTiers` refused) backend implemented 2026-12-07 (stage 1, TC-INV-005-02); the dialog stopped sending the tiers on a change the same day; revision 12c (the purchase presentation, BR-INV-016): implemented (backend and web) 2026-12-07, slice 12c stage 2; revision 12g (`reviewNote`, A6): backend implemented 2026-12-08 (slice 12g stage 1, TC-INV-005-29), web stage 2 ("Marcar como revisado" on the banner clears it, e2e TC-INV-036-07) |
| UC-INV-006 | Implemented (backend and web) |
| UC-INV-007 | Implemented (backend and web); the purchases' movements at their stock date: backend implemented with increment 6c-1 (TC-PAY-003-27); the sales' designed with increment 7b-1, backend built 2026-11-25 (TC-SAL-003-26, in `reporting`); the screen needed no change |
| UC-INV-008 | Implemented (backend and web) |
| UC-INV-009 | Implemented (backend and web) |
| UC-INV-010 | Implemented (backend and web) |
| UC-INV-011 | Implemented (backend and web) |
| UC-INV-012 | Implemented (backend and web). Backend 2026-12-01 (slice 12a stage 1: migration `inv_item_class`, `ItemClassController`, `ItemClassService`, `ItemAccountRules`, `ItemClassApiTest`); web 2026-12-02 (stage 4a: "Clases y familias", `/inventario/clases`, `inventory.catalogue.spec.ts`; departures below); T-PRICE stage 4 (2026-12-08): the sales accounts per branch (`branchSalesAccounts`, `item_class_branch_account`, `ItemClassBranchAccountApiTest`) |
| UC-INV-013 | Implemented (backend and web). Backend 2026-12-01 (slice 12a stage 1: migration `inv_item_class`, `ItemClassController`, `ItemClassService`, `ItemAccountRules`, `ItemClassApiTest`); web 2026-12-02 (stage 4a: "Clases y familias", `/inventario/clases`, `inventory.catalogue.spec.ts`; departures below); the controlled-account guards built 2026-12-02 (slice 12a stage 3: `item_account_guard`, TC-INV-013-09; the other direction through `ledger.api.ControlledAccounts`, `ItemControlledAccounts`); T-PRICE stage 4 (2026-12-08): the sales accounts per branch (`branchSalesAccounts`, `item_class_branch_account`, `ItemClassBranchAccountApiTest`) |
| UC-INV-014 | Implemented (backend and web). Backend 2026-12-01 (slice 12a stage 1: migration `inv_item_class`, `ItemClassController`, `ItemClassService`, `ItemAccountRules`, `ItemClassApiTest`); web 2026-12-02 (stage 4a: "Clases y familias", `/inventario/clases`, `inventory.catalogue.spec.ts`; departures below); the controlled-account guards built 2026-12-02 (slice 12a stage 3: `item_account_guard`, TC-INV-013-09; the other direction through `ledger.api.ControlledAccounts`, `ItemControlledAccounts`); T-PRICE stage 4 (2026-12-08): the sales accounts per branch (`branchSalesAccounts`, `item_class_branch_account`, `ItemClassBranchAccountApiTest`) |
| UC-INV-015 | Implemented (backend and web), 2026-12-03 (slice 12a-2 stage 3 the backend, served by `purchasing`, `ProductPurchases.kt`, `ProductPurchasesApiTest`; stage 4 the card "Compras" on the product's page, for `supplier_invoice.read`, 20 rows a page with "Cargar más") |
| UC-INV-016 | Implemented (backend and web) 2026-12-04; backend (slice 12a-3 stage 2: `ProductPhotos.kt`, `ProductPhotoApiTest`; the file store of stage 1, `platform.api.files.FileStorage`, `FileStorageTest`); web stage 3 (the photo dialog, the viewer, `bba-thumbnail`; TC-INV-017-01, TC-INV-018-01) |
| UC-INV-017 | Implemented (backend and web) 2026-12-04; backend (slice 12a-3 stage 2: migration `inv_product_photo`, `ProductPhotos.kt`, `ProductPhotoApiTest`; the store's refusals and its clean-up in `FileStorageTest`, `FileStoragePurgeFailureTest`, `HousekeepingTest`); web stage 3 (the photo dialog, the viewer, `bba-thumbnail`; TC-INV-017-01, TC-INV-018-01) |
| UC-INV-018 | Implemented (backend and web) 2026-12-04; backend (slice 12a-3 stage 2: `ProductPhotos.kt`, `ProductPhotoApiTest`); web stage 3 (the photo dialog, the viewer, `bba-thumbnail`; TC-INV-017-01, TC-INV-018-01) |
| UC-INV-023 | Revision T-PRICE (the last net purchase, the light): backend implemented 2026-12-08 (stage 1, `MarginPricingApiTest` TC-INV-023-07, `LastPurchaseApiTest` TC-INV-023-08; `inventory.api.LastPurchases`, `purchasing`'s `JdbcLastPurchases`); web the same day: "Márgenes de venta" adds "Última compra neta" (with its date and CMP number), "Margen s/ última compra" and "Semáforo" (a status tag: red danger, yellow warning, green success). Implemented (backend 2026-12-07, slice 12d stage 1: `PricingController`, `PricingService`, `PricingApiTest`; web 2026-12-07 (stage 4): "Inventario › Fijación de precios" `/inventario/precios` (menu entries "Listas de precios", "Márgenes de venta" for `stock_cost.read` and "Historial de cambios" in the rail's group Precios, the tab in `?vista=`): the branch picker, the list price, its source, the store-segment price and, for `stock_cost.read`, the margins; TC-INV-023-05, e2e, not run) |
| UC-INV-024 | Revision T-PRICE (a margin): backend implemented 2026-12-08 (stage 1, TC-INV-024-06..09); web the same day: "Fijar precio" offers, for `stock_cost.read` and a good, "Cómo fijar el precio": typed, or a margin on the branch's average cost or the last net purchase (each option showing the cost it holds), with the price it gives computed on screen by BR-INV-040's formula before saving (`pricing-rules.ts` `marginPrice`); no e2e of its own yet. Implemented (backend 2026-12-07, slice 12d stage 1: migration `inv_sale_price`, `PricingService`, `PricingApiTest`; web 2026-12-07, stage 4: "Fijar precio" for `sale_price.update`, with the reason, the removal of a branch's own price, `If-Match` the row's `branchPriceVersion`, and the below-cost warning with "Guardar de todos modos"; TC-INV-024-05, e2e, not run). Revised 2026-12-07 (user decision): a good's prices need `stock_cost.read` as well (E6 here, E4 in UC-INV-025), and "Listas de precios" offers the price actions on a good's row only then |
| UC-INV-025 | Revision T-PRICE (a margin on the base): backend implemented 2026-12-08 (stage 1, TC-INV-025-06); not on screen: "Precios por volumen" keeps typed tiers, and the base list's margin comes on screen with stage 2's "Modificar precios". Implemented (backend 2026-12-07, slice 12d stage 1: migration `inv_sale_price`, the history guard, `PricingApiTest`; web 2026-12-07, stage 4: "Precios por volumen" for `sale_price.update` on the price list and the product's page, the product dialog without tiers; TC-INV-025-05, e2e, not run) |
| UC-INV-026 | Revision T-PRICE (the method on each row): backend implemented 2026-12-08 (stage 1, TC-INV-024-06). Revision T-PRICE stage 2 (the batch's number, filter and column): backend and web implemented 2026-12-08 (TC-INV-026-04, TC-INV-042-08). Implemented (backend 2026-12-07, slice 12d stage 1, `PricingApiTest`; web 2026-12-07, stage 4: the tab "Historial de cambios", filtered by base or branch, product and dates, the cost then and "Bajo el costo" for `stock_cost.read`, and a link from the product's page; TC-INV-026-03, e2e, not run) |
| UC-INV-027 | Revision T-PRICE stage 5 (a rate per segment with its history): backend implemented 2026-12-09 (`PricingApiTest` TC-INV-027-01; migration `inv_price_setting_segments`); web: see the stage's commit. Implemented (backend 2026-12-07, slice 12d stage 1, `PricingApiTest`; web 2026-12-07, stage 4: the associate rate under the price list's title and "Configuración de precios", read-only without `sale_price.update`) |
| UC-INV-028 | Revision T-PRICE stage 5 (one segment, a rate, a reason): backend implemented 2026-12-09 (`PricingApiTest` TC-INV-028-01..03). Implemented (backend 2026-12-07, slice 12d stage 1, `PricingApiTest`; web 2026-12-07, stage 4: "Configuración de precios" with `If-Match` the version read; TC-INV-028-03, e2e, not run) |
| UC-INV-029 | Implemented: backend 2026-12-08 (T-PRICE stage 1: migration `inv_margin_pricing`, `MarginLightController`, `MarginLightService`, `MarginPricingApiTest`); web 2026-12-08 (T-PRICE stage 1: the tab "Semáforo de márgenes" of "Fijación de precios", `?vista=semaforo`, for `stock_cost.read`, reached from the page's tabs, the menu entries being T-UI's; `margin-lights.ts`, `light-rule-dialog.ts`; `inventory.pricing-lights.spec.ts`) |
| UC-INV-040 | Implemented: backend 2026-12-08 (T-PRICE stage 1: migration `inv_margin_pricing`, `MarginLightController`, `MarginLightService`, `MarginPricingApiTest`); web 2026-12-08 (T-PRICE stage 1: the tab "Semáforo de márgenes" of "Fijación de precios", `?vista=semaforo`, for `stock_cost.read`, reached from the page's tabs, the menu entries being T-UI's; `margin-lights.ts`, `light-rule-dialog.ts`; `inventory.pricing-lights.spec.ts`): "Editar regla" on the company and on each node, starting from the rule in force |
| UC-INV-041 | Implemented: backend 2026-12-08 (T-PRICE stage 2: `PriceBatchController`, `PriceBatchService`, `PriceBatchApiTest`); web 2026-12-08 (T-PRICE stage 2: the tab "Modificar precios" of "Fijación de precios", `?vista=modificar`, for `sale_price.update` with `stock_cost.read`, reached from the page's tabs, the menu entries being T-UI's; `price-batch.ts`) |
| UC-INV-042 | Implemented: backend 2026-12-08 (T-PRICE stage 2: migration `inv_price_batch`, with UC-INV-041; TC-INV-042-07 measures 500 lines); web 2026-12-08 (T-PRICE stage 2: "Publicar precios" in "Modificar precios", opening the history on the batch's number; `inventory.pricing-batch.spec.ts`) |
| UC-INV-043 | Implemented: backend 2026-12-08 (T-PRICE stage 1, with UC-INV-040); web 2026-12-08 (T-PRICE stage 1: the tab "Semáforo de márgenes" of "Fijación de precios", `?vista=semaforo`, for `stock_cost.read`, reached from the page's tabs, the menu entries being T-UI's; `margin-lights.ts`, `light-rule-dialog.ts`; `inventory.pricing-lights.spec.ts`): "Usar regla superior" (the company's: "Usar la regla predeterminada") through a confirmation with the reason |
| UC-INV-019 | Implemented (backend and web) 2026-12-08 (slice 12f stages 2 and 3, `StockOpeningApiTest`, `StockOpeningVoidApiTest`; stage 4 the web: "Inventarios › Carga inicial", `/inventario/carga-inicial` for `stock_cost.read`, the filters in the URL; TC-INV-019-03, e2e, not run) |
| UC-INV-020 | Implemented (backend and web) 2026-12-08 (slice 12f stages 2 and 3; stage 4 the load's page, `/inventario/carga-inicial/:id`, the entry and its reversal linked for `journal.read`) |
| UC-INV-021 | Implemented (backend and web) 2026-12-08 (slice 12f stages 2 and 3, `StockOpeningApiTest`, TC-INV-021-06 in `StockOpeningVoidApiTest`; stage 4 "Nueva carga", `/inventario/carga-inicial/nueva` for `stock_opening.create`, typed lines or a CSV read in the browser; TC-INV-021-12, e2e, not run) |
| UC-INV-022 | Implemented (backend and web) 2026-12-08 (slice 12f stage 3, `StockOpeningVoidApiTest`; stage 4 "Anular carga" on the load's page for `stock_opening.void`; TC-INV-022-06, e2e, not run) |
| UC-INV-030 | Implemented (backend and web): backend 2026-12-08 (slice 17-adj stage 2); designed 2026-12-08 (stage 1); web 2026-12-08 (stage 3, "Ajustes de inventario", e2e TC-INV-030-01) |
| UC-INV-031 | Implemented (backend and web): backend 2026-12-08 (slice 17-adj stage 2); designed 2026-12-08 (stage 1); web 2026-12-08 (stage 3, "Ajustes de inventario", e2e TC-INV-031-01) |
| UC-INV-032 | Implemented (backend and web): backend 2026-12-08 (slice 17-adj stage 2; TC-INV-032-08 added: a requested product keeps its kind, BR-INV-010); designed 2026-12-08 (stage 1); web 2026-12-08 (stage 3, "Ajustes de inventario", e2e TC-INV-032-01); the web differs from step 1 in two points: an entry's value is pre-filled from the product's average at the branch only, never from its last purchase's cost; and the reasons whose extra the user could not fill are not offered (the supplier's two without `supplier.read`, `CONSUMO_INTERNO` without `account.read`) |
| UC-INV-033 | Implemented (backend and web): backend 2026-12-08 (slice 17-adj stage 2: the ledger's role `INVENTORY_ADJUSTMENT`, type `AJ` for origin `INVENTORY` and document `STOCK_ADJUSTMENT`, the approval subject of ADR-0017 amendment 8, migrations `jrn_stock_adjustment_type`, `coa_inventory_adjustment_role`, `apr_stock_adjustment_subject`, `inv_stock_adjustment`; TC-INV-033-10 added); designed 2026-12-08 (stage 1); web 2026-12-08 (stage 3, "Ajustes de inventario", e2e TC-INV-033-01); the web differs from steps 1 and 9: the dialog describes the posting in words and names only the consumption account, not the accounts of the role and the products; the notice carries the entry's number only for a holder of `journal.read` (the answer's `entry` is null otherwise) |
| UC-INV-034 | Implemented (backend and web): backend 2026-12-08 (slice 17-adj stage 2); designed 2026-12-08 (stage 1); web 2026-12-08 (stage 3, "Ajustes de inventario", e2e TC-INV-034-01) |
| UC-INV-035 | Implemented (backend and web) 2026-12-08: backend slice 12g stage 1 (`ProductImportController`, `ProductImportService`, `ProductImportApiTest`); web stage 2, "Importar artículos" (`ProductImportPage`, `import-rules.ts` with its unit specs) |
| UC-INV-036 | Implemented (backend and web) 2026-12-08: backend slice 12g stage 1 (migration `inv_product_review_note`, `ProductImportService`, `ProductImportApiTest`); web stage 2, "Importar" by parts on the same page, e2e TC-INV-036-07 (`inventory.import.spec.ts`) |
| UC-INV-037 | Implemented (backend and web): designed 2026-12-10 (slice 17-rest stage 1); backend and web 2026-12-10 (stage 2: "Reabastecimiento", `/reportes/compras/reabastecimiento?sucursal=`, the branches from the stock's answer, `PurchaseReportsApiTest` for the api cases; e2e TC-INV-037-01 in `web/e2e/reporting.purchase-reports.spec.ts`, written, not run) |
| UC-INV-038 | Implemented (backend and web): designed 2026-12-10 (slice 17-rest stage 1); backend and web 2026-12-10 (stage 2: "Historial de compras", `/reportes/compras/historial?desde=&hasta=&q=`, in place of the rail's "Próximamente"; the supplier and item filters are taken from the URL (`proveedor`, `articulo`) with no picker on the page; no CSV, "Imprimir" once every line is on screen, `PurchaseReportsApiTest` for the api cases; e2e TC-INV-038-01 in `web/e2e/reporting.purchase-reports.spec.ts`, written, not run) |
| UC-INV-039 | Implemented (backend and web): designed 2026-12-10 (slice 17-rest stage 1); backend and web 2026-12-10 (stage 2: "Compras por proveedor", `/reportes/compras/por-proveedor?desde=&hasta=`, 100 suppliers a page with "Cargar más", `PurchaseReportsApiTest` for the api cases; e2e TC-INV-039-01 in `web/e2e/reporting.purchase-reports.spec.ts`, written, not run) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-INV-010, UC-INV-011, UC-INV-033, UC-INV-034 |
| `AUTH_FORBIDDEN` | 403 | UC-INV-001..043 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-INV-001..043 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-INV-039 (the books' cap, `reporting`'s code) |
| `CSRF_TOKEN_INVALID` | 403 | UC-INV-004, UC-INV-005, UC-INV-009..011, UC-INV-016..018, UC-INV-021, UC-INV-022, UC-INV-024, UC-INV-025, UC-INV-028, UC-INV-040..043, UC-INV-035, UC-INV-036, UC-INV-032..034 |
| `CURSOR_INVALID` | 400 | UC-INV-003 |
| `FILE_NOT_UPLOADED` | 422 | UC-INV-017 |
| `FILE_TOO_LARGE` | 422 | UC-INV-016, UC-INV-017 |
| `FILE_TYPE_NOT_ALLOWED` | 422 | UC-INV-016, UC-INV-017 |
| `FILE_UPLOAD_NOT_FOUND` | 422 | UC-INV-017 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-INV-004, UC-INV-009, UC-INV-021, UC-INV-042, UC-INV-036, UC-INV-032 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-INV-004, UC-INV-009, UC-INV-021, UC-INV-042, UC-INV-036, UC-INV-032 |
| `INV_ADJUSTMENT_STATUS_INVALID` | 409 | UC-INV-033, UC-INV-034 |
| `INV_ADJUSTMENT_VALUE_REQUIRED` | 422 | UC-INV-033 |
| `INV_CLASS_HAS_ACTIVE_CHILDREN` | 409 | UC-INV-014 |
| `INV_CLASS_PARENT_INACTIVE` | 409 | UC-INV-014 |
| `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` | 422 | UC-INV-032, UC-INV-033 |
| `INV_IMPORT_BARCODE_TAKEN` | 409 | UC-INV-036 (UC-INV-035 per row) |
| `INV_IMPORT_CLASS_UNKNOWN` | 422 | UC-INV-036 (UC-INV-035 per row) |
| `INV_IMPORT_NODE_NAME_MISMATCH` | 409 | UC-INV-036 (UC-INV-035 per row) |
| `INV_INSUFFICIENT_STOCK` | 422 | UC-INV-009, UC-INV-010, UC-INV-032, UC-INV-033 |
| `INV_INVENTORY_ACCOUNT_FIXED` | 409 | UC-INV-005 (designed) |
| `INV_INVENTORY_ACCOUNT_MISSING` | 422 | UC-INV-021, UC-INV-033 |
| `INV_MOVEMENT_BEFORE_LAST` | 409 | UC-INV-021 |
| `INV_OPENING_HAS_MOVEMENTS` | 409 | UC-INV-021 |
| `INV_OPENING_MOVED` | 409 | UC-INV-022 |
| `INV_OPENING_STATUS_INVALID` | 409 | UC-INV-022 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-INV-022 |
| `JRN_PERIOD_CLOSED` | 409 | UC-INV-021, UC-INV-022, UC-INV-033 (the ledger's, passed through; with UC-INV-021 also its other posting codes, E9, and with UC-INV-033 its E7) |
| `TRE_ENTRY_RECONCILED` | 409 | UC-INV-022 (a holder's, passed through) |
| `INV_ITEM_ACCOUNT_NOT_ALLOWED` | 422 | UC-INV-004, UC-INV-005, UC-INV-013, UC-INV-014 |
| `INV_MARGIN_COST_MISSING` | 422 | UC-INV-024, UC-INV-025 (T-PRICE); a preview line's `problem` in UC-INV-041 and the `reason` of `INV_PRICE_BATCH_LINE_REFUSED` in UC-INV-042 |
| `INV_PRICE_BATCH_LINE_REFUSED` | 422 | UC-INV-042 |
| `INV_PRICE_BELOW_COST` | 409 | UC-INV-024, UC-INV-025, UC-INV-042 |
| `INV_PRODUCT_HAS_HISTORY` | 409 | UC-INV-005 |
| `INV_PRODUCT_KIND_CHANGED` | 409 | raised through `inventory.api` (`StockEntries.purchaseIn`, `StockEntries.saleOut`, `Products.shareServices`) for UC-PAY-003 and UC-SAL-003 |
| `INV_PRODUCT_NOT_FOR_CONSUMPTION` | 422 | UC-INV-032, UC-INV-033 |
| `INV_PRODUCT_NOT_FOR_PURCHASE` | 422 | since slice 12a-2 stage 2, raised through `inventory.api` (`productNotForPurchase`, `ItemAccounts.fixInventory`) for UC-PUR-003, UC-PUR-004, UC-PAY-003 (BR-INV-017) |
| `INV_PRODUCT_NOT_FOR_SALE` | 422 | since slice 12a-2 stage 2, raised through `inventory.api` (`productNotForSale`, `Products.shareServices`, `StockEntries.saleOut`) for UC-SAL-003 (BR-INV-017) |
| `INV_SYSTEM_ACCOUNT_MISSING` | 422 | UC-INV-033 |
| `INV_TRANSFER_STATUS_INVALID` | 409 | UC-INV-010, UC-INV-011 |
| `PAGE_SIZE_INVALID` | 400 | UC-INV-001, UC-INV-003, UC-INV-006..008, UC-INV-015, UC-INV-019, UC-INV-023, UC-INV-026, UC-INV-030, UC-INV-038, UC-INV-039 |
| `QUERY_PARAM_INVALID` | 400 | UC-INV-001, UC-INV-003, UC-INV-006..008, UC-INV-015, UC-INV-019, UC-INV-023, UC-INV-026, UC-INV-027, UC-INV-029, UC-INV-030, UC-INV-037..039 |
| `RESOURCE_NOT_FOUND` | 404 | UC-INV-002, UC-INV-003, UC-INV-005, UC-INV-010, UC-INV-011, UC-INV-015..018, UC-INV-020, UC-INV-022, UC-INV-023..025, UC-INV-040..043, UC-INV-031, UC-INV-033, UC-INV-034, UC-INV-037 (the branch) |
| `SERVICE_UNAVAILABLE` | 503 | UC-INV-009, UC-INV-010, UC-INV-017, UC-INV-021, UC-INV-022, UC-INV-042, UC-INV-036, UC-INV-032, UC-INV-033 |
| `SORT_FIELD_INVALID` | 400 | UC-INV-001, UC-INV-008, UC-INV-015, UC-INV-019, UC-INV-023, UC-INV-026, UC-INV-030, UC-INV-038 |
| `VALIDATION_FAILED` | 400 | UC-INV-004, UC-INV-005, UC-INV-009, UC-INV-011, UC-INV-016, UC-INV-017, UC-INV-021, UC-INV-022, UC-INV-024, UC-INV-025, UC-INV-028, UC-INV-040..043, UC-INV-035, UC-INV-036, UC-INV-032..034 |
| `VERSION_CONFLICT` | 412 | UC-INV-005, UC-INV-010, UC-INV-011, UC-INV-017, UC-INV-018, UC-INV-022, UC-INV-024, UC-INV-025, UC-INV-028, UC-INV-040, UC-INV-043, UC-INV-033, UC-INV-034 |
| `VERSION_REQUIRED` | 428 | UC-INV-005, UC-INV-010, UC-INV-011, UC-INV-017, UC-INV-018, UC-INV-022, UC-INV-024, UC-INV-025, UC-INV-028, UC-INV-040, UC-INV-043, UC-INV-033, UC-INV-034 |

Field error codes used, all from the generic list: `REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. None is added: "origin and destination must differ" is `NOT_ALLOWED_VALUE` on `destinationBranchId`; slice 12d uses `TOO_SHORT` for a reason under 5 characters.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `item_account.update` | UC-INV-004, UC-INV-005, UC-INV-013, UC-INV-014; on top of the use case's own code | `ADMIN` only |
| `item_class.create` | UC-INV-013 | `ADMIN`, `LOG_GER` |
| `item_class.update` | UC-INV-014 | `ADMIN`, `LOG_GER` |
| `product.read` | UC-INV-001, UC-INV-002, UC-INV-012, UC-INV-023, UC-INV-026, UC-INV-027; UC-INV-015 with `supplier_invoice.read` | `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `product.create` | UC-INV-004 | `ADMIN`, `LOG_GER` |
| `product.import` | UC-INV-035, UC-INV-036 (slice 12g; creates the families and subfamilies its rows name without `item_class.create`) | `ADMIN`, `LOG_GER` |
| `sale_price.update` | UC-INV-024, UC-INV-025 (a good's prices, and any margin, with `stock_cost.read` as well, user decision 2026-12-07, BR-INV-040), UC-INV-028, UC-INV-040, UC-INV-043; UC-INV-004 when the body names `priceTiers` (slice 12d, c-64 a), UC-INV-041 and UC-INV-042 (both codes) | `ADMIN`, `FIN_GER` |
| `product.update` | UC-INV-005, UC-INV-016..018 (the photo) | `ADMIN`, `LOG_GER` |
| `supplier_invoice.read` | UC-INV-015 and UC-INV-038 (the endpoint's code; `purchasing`'s), with `product.read`; UC-INV-039 alone (both served by `reporting`) | `ADMIN`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `supplier.read` | UC-INV-004, UC-INV-005 (naming a main supplier), UC-INV-002 (seeing it); `partners`' code | as in `PERMISSIONS.md` |
| `stock.read` | UC-INV-003, UC-INV-006; UC-INV-037 with `purchase_order.read` (`purchasing`'s) | `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `stock_cost.read` | UC-INV-001..003, UC-INV-006, UC-INV-008 (cost and value fields), UC-INV-023 (costs and margins), UC-INV-024, UC-INV-025 (with `sale_price.update`, to set a good's prices, user decision 2026-12-07; so `INV_PRICE_BELOW_COST` shows the costs), UC-INV-026 (the cost then, the below-cost mark, a margin and its cost), UC-INV-029 (the endpoint's code), UC-INV-023's last purchase and light, UC-INV-024 and UC-INV-025 for a margin even on a service (BR-INV-040), UC-INV-041 and UC-INV-042 (both codes) | `ADMIN`, `LOG_GER`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `stock_transfer.read` | UC-INV-008 | `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `stock_transfer.create` | UC-INV-009 | `ADMIN`, `LOG_GER`, `COMPRAS_AUX` |
| `stock_transfer.approve` | UC-INV-010, UC-INV-011 | `ADMIN`, `LOG_GER` |
| `stock_opening.create` | UC-INV-021 (slice 12f) | `ADMIN`, `LOG_GER` |
| `stock_opening.void` | UC-INV-022 (slice 12f; never the load's recorder, BR-APR-007) | `ADMIN`, `LOG_GER` |
| `stock_adjustment.read` | UC-INV-030, UC-INV-031 (slice 17-adj, built 2026-12-08) | `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CAJERO`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `stock_adjustment.create` | UC-INV-032; with it the requester sees the values of its own requests (BR-INV-030) | `ADMIN`, `LOG_GER`, `COMPRAS_AUX`, `COMPRAS_REV`, `CAJERO`, `CONTADOR`, `FIN_GER` |
| `stock_adjustment.approve` | UC-INV-033, UC-INV-034 (never the requester, BR-APR-002); with it the values of every adjustment, on the adjustment only (BR-INV-030) | `ADMIN`, `LOG_GER`, `FIN_GER`, `COMPRAS_REV` |
| `report.read` | UC-INV-007 | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

Audit actions written by this module: `product.create`, `product.update` (INFO), entity type `product`; since slice 12g `product_import.chunk` (INFO), entity type `product_import`, one per imported chunk; since slice 12d `product.branch_price_update`, `product.price_tiers_update` (INFO), entity type `product`, and `price_setting.update` (INFO), entity type `price_setting`; since T-PRICE stage 1 `margin_light_rule.update`, `margin_light_rule.clear` (INFO), entity type `margin_light_rule`; `stock_transfer.create` (INFO), `stock_transfer.approve`, `stock_transfer.reject` (WARNING), entity type `stock_transfer`; `report.export` (entity type `report`) for the CSV of the book.
