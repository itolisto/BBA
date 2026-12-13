# Increment 12 "foundations": proposal for approval (2026-12-01)

Source: `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` section 4a (the user's decisions), two read-only inventories of the code (journal and numbering; inventory, purchasing, sales posting), the advisor's review of the first draft. Nothing is edited until the user approves this list. Each slice then stops for its own use-case list (roadmap convention), and each rule changes with its use case (`add-business-rule`). Ids checked free on 2026-12-01: UC-INV-012 onward, BR-INV-014 and BR-INV-015.

## Decisions taken (user, 2026-12-01)
Earlier (review 4a): class/family/subfamily and accounts per item; presentation and factor; price per branch with history and an associate price; a price different from the order blocks; kind change before first history; partner on journal lines; the manual's entry classes; a reversal in an open period; mixed payment etc. are other increments.
Today, answering this proposal:
- **D1 AJ = adjustment.** Reversals move to a new class **RV**; an owner migration (db-reviewer) rewrites the demo reversals and counters; about 35 backend test files and 8 e2e specs change. Cheapest now, no production data.
- **D6 Reversal date: manual entries only.** The void of a manual entry takes an optional date (an open period, on or after the original's); document voids keep the original's date as built; documents in an open period get their own design later (BR-INV-009 Confirmed, BR-INV-012/013, DTE cancellation, BR-TRE-013, BR-FIN-001).
- **D8 Opening stock load inside this increment** (12f).
- **D9 Item attributes: all four groups now:** buy/sell/consume flags; origin and main supplier (with a purchase history); code generated from class and family; photo and coverage days.
- **D3 Sale account precedence: the customer's own account, then the item/class, then the role** (as built for the customer). A purchase line: the item/class account, then the role; the supplier's own payables and IVA accounts stay as built.
- **D3b Business line: the item's default business line**, taken by its lines unless the user chose another (revises BR-DIM-002 and the attribution of the dimension reports).
- **D4 Price mismatch: another person authorises** (an approval round, new subject type in the engine; ADR-0017 amended, `approval_round_subject_type_ck`). The invoice waits for the authorisation; exact match to the cent, no tolerance.
- **D5 Associate: an automatic header discount** through BR-SAL-006 (customer `associate` flag as a sensitive field, rate as a company parameter, 5 %); price resolution: branch price, else volume tier, else base price.
- **Not yet answered, proposed as written** (the user may change them at the slice's use-case list): D2 partner per line (optional, required when the account is flagged "needs partner"; customer and supplier kinds now, employee when payroll exists; shown on the entry's page, the journal book and the general ledger, filtered in the register; module postings carry none); D7 kind and class change only while the product has no stock movement, transfer, order line, invoice line or sale line (service check under the product's lock plus the database guard); the class is nullable, `category` stays, classes are assigned by people and never guessed; 12e's manual classes are DI and the adjustment class (AJ), with AP arriving with 12f and CI reserved for the closing increment (PM, NCC, NDC, ENI, SAI, TRI, NO wait for the module that posts them, BR-NUM-001).
- **D3 fallback (proposed):** accounts live on the class, overridable per item; the system roles stay the company default when neither is set (existing data, 22 test fixtures and the seeds keep working); no account at all is refused as today; item accounts join the controlled-account guards.

## Facts that shape the design
1. Posting reads one account per system role (INVENTORY, SALES, COST_OF_SALES) in two places: `SupplierInvoiceService` (l.465, 500-505) and `SaleService` (l.392, 395-396, cost entry ~449-466). Both post one line per document line, so accounts per item change which account each line takes, not the entry's shape. The database checks only totals and the first line (`supplier_invoice_entry_agrees`, `sale_entry_agrees`): no DB change for the swap. The sale's cost entry credits INVENTORY with one summed line and would split per inventory account.
2. "Controlled account" guards (BR-TRE-005, BR-TRE-007, own accounts, `expenseAccountError`) are built around the role accounts and their parent group; item accounts must join that notion or a bank movement or expense line could post to an item's inventory account. The same rules exist in SQL (`system_account_bank_guard`, `bank_movement_guard`).
3. `product_guard` refuses any change of code or kind and the column grant excludes `kind`: a kind change needs a new migration. "No history" spans stock movements, transfers, order lines, invoice lines and sale lines (three in upper modules).
4. A line's quantity is also the stock quantity (`supplier_invoice_stock_agrees`, `purchase_order_billing_agrees`, `checkOrder`); the factor keeps the stored quantity in base units or all three checks change.
5. BR-PUR-005 is enforced nowhere today (the code never compares the invoice price with the order's); with D4 an invoice with a different price cannot post at once, so UC-PAY-003 gains a waiting state. UC-INT-004/005 (bulk record of received DTEs with an order) also record invoices.
6. Journal: the entry type is text with CHECK constraints in five places plus about 8 code and web catalogues; AJ is bound to reversals in a constraint and a partial index.
7. Reversal date: two database guards require the reversal's date and period to equal the original's; both are replaced for manual entries only (D6), the nine document voids pass the original's date.
8. Partner on lines: no column, no account flag; employees have no table; a foreign supplier is a supplier with ISR regime `NO_RESIDENTE`; the line guard is replaced a 7th time; the void trigger must mirror the partner.
9. A photo needs file storage (API_CONVENTIONS files, S3); the local MinIO images were unavailable (memory `bba_local_build_env`), so the photo is the last piece of 12a-2 and may run against a local substitute.
10. Reports are type-blind (`account_period_balance` has no type): the closing entry (later increment) needs every report to exclude CI. Not in this increment.

## Slices (order = dependency; each ends with a report and the next slice's use-case list for approval)
| Slice | Content | New use cases | Revised use cases / rules | Size |
|---|---|---|---|---|
| 12a | Item catalogue: class/family/subfamily tables, class link on the product, accounts per class and per item (fallback to the roles), kind and class change before the first history, controlled-account notion widened | UC-INV-012..014 (list, create and change a catalogue node, its accounts and business line) | UC-INV-004/005 (class, accounts, business line, kind), BR-INV-010 (revised), BR-COA-007 (roles are defaults), BR-DIM-002 (item business line), new BR-INV-014 (catalogue), BR-TRE-005/007 (controlled accounts), ADR (accounts per item; ADR-0016 note) | L |
| 12a-2 | Item card: buy/sell/consume flags, origin, main supplier with purchase history, code generated from class and family, coverage days, photo (last) | UC-INV-015 an item's purchase history | UC-INV-004/005, UC-INV-002 (card), BR-INV-003 context, new rules for the flags and the code | M |
| 12b | Posting per item: purchase lines take the item's inventory/expense account, sale lines the customer's, else the item's, else the role sales and cost accounts, the cost credit split per inventory account; the item's business line; buy/sell flags enforced; a dimension an item account requires checked against the document's header | none | UC-PAY-003/004, UC-SAL-003/004, BR-PAY-012, BR-SAL-014/015, BR-CLI-012 (precedence) | L |
| 12c | Presentation and factor on order and invoice lines (stored quantity in base units, factor kept); price mismatch waits for another person's authorisation (approval round, ADR-0017 amended) | UC-INV-016 presentations of an item, UC-PAY-012 authorise or reject an invoice's price difference | UC-PUR-003/004, UC-PAY-003/004, UC-INT-004/005, BR-PUR-005, BR-PUR-006, BR-APR (new subject type), new BR-INV-016 (factor), new permission and error codes | L |
| 12d | Price setting: price per branch with history, associate flag and discount, price resolution in the sale and the counter | UC-INV-017 set a branch price, UC-INV-018 price history | UC-SAL-003, UC-CLI-003/004, BR-INV-006, BR-SAL-006, new BR-CLI rule (associate), company parameter | M |
| 12e | Journal: the adjustment class AJ and reversals RV (D1), a manual void's date (D6), partner on lines with the account flag (D2) | none (UC-JRN-001..004, UC-COA-004, UC-NUM-001 revised) | BR-NUM-001, BR-JRN-005/008, new BR-JRN partner rule, ADR (reversal date), architecture document section 3.6 | L |
| 12f | Opening stock load: movement, AP entry, an application path for APERTURA | UC-INV-019 | new BR-INV, BR-NUM-001 (AP), ADR-0016 caller list | M |

(UC ids are proposals; each slice confirms them against the files when it writes its list.)

12a and 12b are the heart (every purchase and sale posts through them). 12e is last of the core because it replaces the database guards every module's void goes through and carries the AJ/RV migration.

## Not in this increment
Advances and payments (next increment), imports with 10c FX (after), the closing entry (own increment; the reports must then exclude CI), VAT withholding, cheque printing, comparatives, voids of documents in an open period (own design). The CPA's account values per class are entered as data, not a build blocker.

## Gate and review per slice
`scripts/verify.sh` (`--e2e` when a screen changes), db-reviewer on every migration (guards replaced, backfill under forced RLS, `CREATE OR REPLACE` of the agreement functions), advisor before each ADR and before asking to commit code touching posting or migrations, parity table in each use-case file against V136 (not V52).

---
# 12a use-case list (draft for approval, 2026-12-01, revised after the advisor's review)

Ids renumbered (checked free): 12a takes UC-INV-012..014; 12a-2 UC-INV-015 (purchase history); 12c UC-INV-016 (presentations) and UC-PAY-012; 12d UC-INV-017/018; 12f UC-INV-019. Rules: BR-INV-014 (catalogue) and BR-INV-015 (an item's accounts) in 12a; the factor rule becomes BR-INV-016.

**12a alone changes no posting.** It stores the catalogue and the accounts and refuses the controlled accounts; purchases and sales keep posting to the system roles until 12b. A user who sets accounts in 12a sees no effect on a purchase or a sale until 12b.

## Entities (module `inventory`, owner of all)
- `item_class` (tenant, RLS): `code` (1 to 6, `^[A-Z0-9]+$`, unique among siblings, immutable), `name` (1 to 100), `level` (1 class, 2 family, 3 subfamily), `parent_id` (null at level 1), `active`, and optional `inventory_account_id`, `sales_account_id`, `cost_account_id`, `business_line_id`. **`parent_id` and `level` never change** (no re-parenting), so no path moves an item's effective account. Never deleted, only deactivated.
- `product` gains `class_id` (nullable, any level) and the same four optional overrides. `category` stays as free text, never guessed into a class. No `expense_account_id`: nothing reads it (purchase lines take PRODUCTO items only and a GASTO line names its own account; a service item bought through a purchase is not modelled); it comes back when a slice needs it.
- **The inventory account is stamped at the first stock movement.** Effective inventory account of an item = its own, else its nearest node's, else the INVENTORY role's account. The moment the item's first movement is inserted (any path, seeds included: the `stock_movement` trigger) the effective account is written into the item's own `inventory_account_id` and then never changes (a database guard). Node changes and role changes only affect items without movements. This covers every path (an intermediate node, a node's account, a class change, the INVENTORY role) with one rule, and it is the right accounting: stock already on an account stays there. Sales, cost and business line follow the node and the item at each posting.
- An account an item or node names may equal its own kind's role account (inventory = INVENTORY, sales = SALES, cost = COST_OF_SALES) and never another role's.

## Use cases
| UC | Title | Endpoint | Permission (proposed) | Rules |
|---|---|---|---|---|
| UC-INV-012 | List the item catalogue (tree, with each node's own and effective accounts, items per node) | GET /api/v1/item-classes | `product.read` | BR-INV-014, BR-INV-015 |
| UC-INV-013 | Create a class, family or subfamily | POST /api/v1/item-classes | `item_class.create`; naming accounts or a business line also needs `item_account.update` | BR-INV-014, BR-INV-015 |
| UC-INV-014 | Change a node: rename, activate or deactivate, accounts, default business line | PATCH /api/v1/item-classes/{id} (If-Match) | `item_class.update`; accounts and business line `item_account.update` | BR-INV-014, BR-INV-015 |
| UC-INV-004 (revised) | Create a product with its class, accounts and business line | POST /api/v1/products | `product.create`; accounts or business line also `item_account.update` | BR-INV-010, BR-INV-015 |
| UC-INV-005 (revised) | Change a product: kind (only without history), class, accounts, business line | PATCH /api/v1/products/{id} | `product.update`; accounts or business line `item_account.update` | BR-INV-010 (revised), BR-INV-015 |
| UC-INV-001/002 (revised) | The list filters by class; the product shows its class and effective accounts | GET /products, /products/{id} | `product.read` | BR-INV-014 |
| UC-TRE-002/007, UC-COA-006/007 (revised flows) | The controlled accounts widen (decision 2 below) | (no new endpoint) | | BR-TRE-005, BR-TRE-007, BR-COA-007 |

One permission, `item_account.update`, gates every way of naming an account or a business line on a node **or** a product, so nobody who can only edit products can steer ledger postings.

## Rules (written with their use cases through add-business-rule)
- **BR-INV-014 (new):** three levels; code immutable and unique among siblings; parent and level immutable; a node is never deleted; a node with active children is not deactivated; an inactive node cannot be chosen for a new product or child; a product may sit on any node.
- **BR-INV-015 (new):** an account named by a node or an item is an active posting account of the right nature (inventory: asset group; sales: family 4; cost of sales: family 5); it may equal its own kind's role account and never another role's; resolution order item, nearest node, role; the inventory account is stamped at the item's first movement and never changes; sales, cost and business line follow at each posting; an account an item or node names is controlled (decision 2).
- **BR-INV-010 (revised, Confirmed):** the code never changes; the kind changes only while the product has no stock movement, transfer, order line, invoice line or sale line; the class may change at any time (decision 3).
- **BR-COA-007 (revised, Draft):** the system roles are the company's default accounts; an item or node account is posted instead where one is set (precedence per posting rule, 12b).
- **BR-TRE-005 (Confirmed) and BR-TRE-007 (Draft):** controlled accounts widen (decision 2).
- **ADR-0016 amendment** (accepted ADR; the advisor first): module postings pick a line's account from the item or its node, the system roles are the default; architecture document: the wording on role accounts in section 3.6, "Partidas de documentos", checked when writing.
- **Glossary** (`docs/domain/glossary.md`): clase, familia, subfamilia, cuenta del artículo are added before the first use case that uses them (first edit of the stage).

## Design (for the use-case text)
- Database: `item_class` with the level/parent checks and RLS; `product` columns and FKs; `product_guard` replaced (kind changes while `product_has_history(id)` is false, code frozen, the inventory account frozen once the product has a movement); `product_has_history()` reads stock_movement, stock_transfer, purchase_order_line, supplier_invoice_line, sale_line, and **every writer of those tables already locks the product row first** (FOR SHARE for order lines, FOR NO KEY UPDATE for movements; checked in `PurchaseOrderService` and `JdbcStockEntries`, the rest verified when writing) so the service's kind change under `FOR NO KEY UPDATE` is serialised with them; a guard that an account a node or an item names stays an active posting account.
- Backend: the catalogue in `inventory.inv` (`ItemClassService/Controller`), `ProductService`, `Products.kt` gains `effectiveAccounts`; treasury may not depend on inventory (module table), so the controlled-account question goes through a new `ledger.api` interface implemented by `inventory` (as `AccountHolds` is implemented by `treasury`); `inventory` gains the `ledger` Gradle edge (already allowed in `backend/CLAUDE.md`).
- Stages: 1 glossary, database, catalogue backend (UC-INV-012..014); 2 the product link, kind change and the stamp (UC-INV-001/002/004/005); 3 controlled-account guards across ledger/treasury/purchasing; 4 web (a "Clases y familias" screen in the three-zone layout of Dimensions; the product dialog and page); 5 seeds (the manual's demo classes AB, SO, RE, IN, SV with their suggested inventory accounts, marked provisional for the CPA; demo products get a class: allowed because the class never changes a stamped account), demo script, e2e, docs (UseCase-INV parity against V136).
- Counts: items per node as a COUNT per list or a stored counter (decided when writing the use case, `db/CLAUDE.md` procedure).

## What the user decides at this list
1. **Permissions.** `item_class.create` and `item_class.update` (the structure) to ADMIN and LOG_GER; `item_account.update` (accounts and business line of a node or an item) to **ADMIN only**, as the system accounts and `account.create` are (your decision 2026-11-20, increment 1: CONTADOR keeps neither). Alternative: also CONTADOR, for the accounts.
2. **Controlled accounts (widens BR-TRE-005, Confirmed).** The accounts an item or node names as inventory, sales or cost are refused as a bank account's ledger account, a bank movement's other side and a supplier invoice's expense-line account, like the role accounts. Question: only the named accounts (as built for SALES and COST_OF_SALES), or also the same-parent group of an inventory account (as BR-TRE-005 does for the INVENTORY role's account: with accounts per class the 113 group would be closed to bank movements and expense lines). Expense accounts stay out: no role controls them and a service class naming one would refuse ordinary expense lines.
3. **The class may change at any time; only the kind needs no history.** The stamp makes a class change harmless to stock already on an account, and it is what lets the demo's products (all with movements) get classes. This narrows your D7 (kind and class only without history); the manual's reason (the inventory account) no longer applies.
4. **Node code:** 1 to 6 letters or digits, unique among siblings, immutable (item codes are generated from class and family in 12a-2).
5. **A node with active items may be deactivated** (the items keep their class and keep working; it cannot be chosen again), or the deactivation is refused.

## 12a decisions taken (user, 2026-12-01)
1. `item_account.update` goes to **ADMIN only**; `item_class.create` and `item_class.update` to ADMIN and LOG_GER.
2. Controlled accounts: **the named accounts and the same-parent group of an inventory account** (BR-TRE-005 widened); expense accounts stay out.
3. **The class may change at any time; the kind only without history** (narrows D7); the inventory account stays as stamped at the first movement.
4. A node with active items **may be deactivated**; its items keep their class and work.
5. Node code as proposed (1 to 6 letters or digits, unique among siblings, immutable), no expense account on nodes or items, accounts stamped at the first movement, parent and level immutable.
Next: the user approves the whole 12a list; then stage 1 (glossary, database, catalogue backend) with the use-case text through write-usecase and the rules through add-business-rule, advisor before the ADR-0016 amendment.

---
# 12b decisions (user, 2026-12-02)
Approved the 12b list (no new UC; UC-PAY-003/004, UC-SAL-003/004, UC-INV-002/005/014, UC-INT-004 note). Business line: the item's on its lines (purchase INVENTARIO debit, sale revenue, cost debit, inventory credit), header's on the rest and for items with none. Cost entry: one inventory credit per sale line. Inventory account fixed before the purchase posts under the product's lock; DB proves entries against the fixed account. Buy/sell flags moved to 12a-2. Record: review 4j.
