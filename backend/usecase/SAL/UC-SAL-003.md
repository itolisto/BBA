### UC-SAL-003: Issue a sale invoice

**Goal:** The seller issues an invoice to a customer. It is in the books, in the stock and, on credit, in the customer's receivables at once, and it becomes a DTE as soon as the certifier authorises it.

**Description:** Issues a sale to an `ACTIVO` customer, or to the company's consumer final (BR-CLI-001, BR-CLI-007), at a branch (BR-SAL-016), on credit or for cash, with 1 to 50 lines of products or services and an optional header discount. Everything the certifier would check that can be checked locally is checked first:

- credit enabled and the limit, with the stored balance (BR-SAL-004);
- the exemption's validity (BR-SAL-007);
- the consumer-final limit (BR-TAX-004);
- the stock (BR-INV-002).

Then, in one transaction (ADR-0018):

- takes the next `VTA` number of the sale date's year (BR-NUM-002);
- splits each line's net into base and IVA (BR-SAL-005, BR-SAL-006);
- posts the sale entry `VE` (BR-SAL-014);
- takes the stock of each `PRODUCTO` line out at its average cost, dated the issue's business date (BR-INV-013), and posts the cost entry `VE` (BR-SAL-015);
- on credit, raises the customer's balance;
- saves the sale `EMITIDA` and `PENDIENTE` (BR-SAL-010) with its outbox row.

After the commit the request asks the certifier. The sale becomes `CERTIFICADO`, or is voided by the system when the certifier rejects it (BR-SAL-013), or stays `PENDIENTE` for the worker when no answer comes. A sale needs no approval. **7b-1:** it also makes UC-CLI-008 E5 live (`sales` implements `partners.api.CustomerHolds`), and gives the customers their balance (UC-CLI-001, UC-CLI-002). The test cases of those changes are here: TC-SAL-003-21 and TC-SAL-003-22.

**7d** (built 2026-11-26, `UseCase-POS.md`; its test cases are UC-POS-003's, TC-POS-003-05 to TC-POS-003-11): a cash sale received in Caja (`CASH`) or by card (`CARD`, new) needs the issuer's open cash session at the sale's branch and is stored with it and counted in it (BR-POS-004, E18); a card sale debits the `CARD_RECEIVABLES` role's account (BR-POS-003, A11); a cash sale in Caja may carry the cash tendered (`cashTendered`, at least the total; the answer gives the `change`). The counter "Punto de venta" issues through this use case (A11).

**Slice 19c, a sale of fixed assets** (stage 2 built 2026-12-09, the user's decisions of 2026-12-09; BR-AST-017, A14): a back-office invoice whose lines name assets (`fixedAssetId` and `unitPrice`, one unit each), at the price an approved `VENTA` authorisation allows or above it (UC-AST-011, UC-AST-013). It is exempt from the segment rules (BR-SAL-024) and from the cash sessions (BR-POS-004): never a discount, INSTITUCIONAL included, never bound to a session, a SOCIO on credit included; no quote, no co-signature, never by cash or by card. The sale and the disposal commit in one transaction (`sales.api.FixedAssetSales`: `prepare` before the number, `sold` after the lines) and the asset becomes `VENDIDO`.

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Nueva factura" on the list, or "Facturar" on an `ACTIVO` customer's row or page (the page with the customer chosen); fills it; "Emitir factura"; confirms |

**Preconditions:**

- Permissions `sale.read` and `sale.create`, and for the pickers those named above; `bank.read` for a cash sale received on a bank account (E17).
- **Where the pickers read (2026-12-21, BR-AUTH-017):** the dimension pickers read UC-DIM-005 (`dimension.lookup` or `dimension.read`) and the entry preview's accounts read UC-COA-010 (`account.lookup` or `account.read`), no longer `GET /accounts` and `GET /system-accounts`: the page and the counter ask `systemRole=` for the roles they post by (`CASH`, `CARD_RECEIVABLES`, `RECEIVABLES`, `SALES`, `VAT_DEBIT`, `COST_OF_SALES`, `INVENTORY`, and `CUSTOMER_ADVANCES` for an advance) and `id=` for the chosen customer's own sales, receivables and IVA accounts, the chosen bank account's ledger account (only for `bank.read`) and, on the page, each line's item accounts; the counter does not read item accounts (it posts to the customer's or the role's). A cashier no longer holds `account.read` nor `dimension.read`, and the sale is issued the same.
- 7d: for a cash sale in Caja, by card or (since slice 15b stage 3) mixed, the issuer's open cash session at the branch (UC-POS-003).
- A certifier configured (BR-INT-006).
- An open accounting period for the sale date.
- The system roles the posting needs name an account: `SALES`; `RECEIVABLES` on credit, `CASH` for cash in "Caja" or (7d) `CARD_RECEIVABLES` by card; `VAT_DEBIT` with IVA; `COST_OF_SALES` and `INVENTORY` with a product line.

**Postconditions (Success):**

- A sale `EMITIDA` with its number, lines, totals, due date and stock date. Its `felStatus` is `CERTIFICADO` once the certifier answered within the request, else `PENDIENTE` with an open `CERTIFY` outbox row, or `RECHAZADO` with the sale `ANULADA` (A2).
- Its sale entry `POSTED` (origin `SALES`, type `VE`, document `SALE`, purpose `MAIN`, the next `VE` number of the sale date's year, `reference` the VTA number), and with a product line of cost above 0 its cost entry (purpose `COST`).
- A `VENTA` stock movement per `PRODUCTO` line.
- On credit, `customer_balance` raised by the total.
- An `audit_event` `sale.issue` (INFO) with: the number; the customer's code; the receiver's NIT (or CUI) and its kind (`receiverIdKind`, T-AR); the sale date; the condition; the total, discount, base and IVA; the number of lines; the branch's and the dimensions' codes; the bank account (or `CASH`); the entries' numbers. The lines are summarised, not copied.
- Then `sale.certify` (INFO, with the DTE's UUID, series and number) or `sale.reject` (WARNING, with the certifier's code), and the ledger's `journal_entry.post` for each entry.

**Rules:** BR-SAL-031, BR-SAL-033, BR-SAL-034, BR-SAL-004, BR-SAL-005, BR-SAL-006, BR-SAL-007, BR-SAL-008, BR-SAL-010, BR-SAL-011, BR-SAL-013, BR-SAL-014, BR-INV-017, BR-SAL-015, BR-SAL-016, BR-POS-003, BR-POS-004, BR-POS-011, BR-POS-012, BR-INT-001, BR-INT-006, BR-TAX-001, BR-TAX-004, BR-CLI-001, BR-CLI-005, BR-CLI-007, BR-CLI-009, BR-CLI-012, BR-INV-002, BR-INV-003, BR-INV-006, BR-INV-009, BR-INV-010, BR-INV-013, BR-TRE-008, BR-COA-007, BR-DIM-002, BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-PER-005, BR-NUM-001, BR-NUM-002, BR-APR-005, BR-BIL-012, BR-SAL-046, BR-CLI-020

**Prototype:** `VISTAS.pos` L1421 with its wrappers L3874, L7002, L7219, and `cobrar` L7221 → `registrarVenta29` L7006 (bound at L7007); `precioAplicable` L902-909. Deliberate differences: the parity table "Nueva venta".

**Revision 12b (designed 2026-12-02, review 4j; BR-SAL-014, BR-SAL-015, BR-INV-015 and BR-DIM-002 as revised):** each line's credit goes to the customer's own sales account, else its item's effective sales account (its own, else its nearest node's), else the `SALES` role's (D3; since T-PRICE stage 4 the item's first, with a node's account for the sale's branch before the node's own, then the customer's, then the role's: D3 narrowed by R-21 b, step 7); the cost entry has, for each product line with a cost above 0, a debit to its item's effective cost account and a credit of the same value to the inventory account fixed on its product (the account its stock was posted to), one pair per line instead of one summed credit. The lines that name an item (its credit, its cost debit, its inventory credit) carry the item's effective business line (its own, else its nearest node's) when it has an active one (BR-DIM-002), else the sale's; the debit of the total and the IVA keep the sale's dimensions. The item accounts are read at step 7 through `inventory.api.ItemAccounts.posting` (sales, cost and business line follow the item at each posting, so they are read plainly); the inventory account is read after step 10, under the products' locks `StockEntries.saleOut` takes, from the product (fixed by the movement when it was not). At commit the database proves that each credit of the cost entry is on its product's fixed account (`sale_entry_agrees`, through inventory's `product_inventory_account`). E10 names `SALES` only when neither the customer nor the item names a sales account, and `COST_OF_SALES` or `INVENTORY` only for a product line whose item names none. A void (UC-SAL-004) mirrors both entries, so it is unchanged. The page's required-dimension check (step 1) counts the accounts the items name (UC-SAL-003 web, slice 12b).

**Volume plan (T-PRICE stage 4, measured 2026-12-08):** step 7's read of the items' accounts (`ItemAccounts.posting`, `JdbcItemAccounts`) gained three left joins on `item_class_branch_account` (one per level of the node, each by its whole primary key `(tenant_id, node_id, branch_id)`), with no new index. `EXPLAIN (ANALYZE, BUFFERS)` as `bba_app` under RLS, on a seeded e2e database (PostgreSQL 18.6; the demo company: 2,575 products, 164 nodes), for a sale of 20 products (10 under the Souvenirs class, whose branch row applies through the grandparent, 10 under Abarrotes) at branch 0201: before the first `ANALYZE` (9 branch rows for the company) 0.9 ms, 296 buffers, each branch join a primary-key scan on `(tenant_id, branch_id)` with the node as a join filter; after it 1.9 ms warm, 98 buffers (product by its primary key, each branch join one scan materialised for the 20 rows); with every node naming an account at every branch the class names (1,476 rows, inserted and rolled back) 3.4 ms, 272 buffers, each branch join a primary-key lookup of 20 loops. Each shape follows the statistics and each is bounded by the nodes one branch names (at most one row per node); planning took 1.4 to 20 ms (80 ms once, cold) against 1 to 3.4 ms of execution, once per sale. No index was added: the primary key serves the three joins. The read without a branch (a purchase's `fixInventory`, an opening's `fixOpening`) matches no branch row. Reviewed by the db-reviewer.

**Revision 12a-2 (designed 2026-12-03, review 4k; built 2026-12-03, stage 2):** each line's product must be available for sale (BR-INV-017), at the counter too: checked at step 5 and again under the lock the sale takes on it, a service's at step 4 (`Products.shareServices`) and a good's at step 10 (`StockEntries.saleOut`), E20. The issue page and the counter offer only products for sale (UC-INV-001's `sellable=true`).

**Revision 12d (the user's approved list of 2026-12-07; built 2026-12-07, stage 3; BR-SAL-023, BR-SAL-024, BR-SAL-006 as revised, BR-AUTH-011):** each line's list price is its price at the sale's branch (`Products.salePrices`, BR-INV-024), and its unit price when none is sent (A9). A line whose unit price differs from it names a supervisor's co-signature (`lines[n].priceCosignatureId`), and a manual discount above 0 names one for the sale (`discountCosignatureId`), each asked by the seller through UC-AUTH-015 just before; without one E21, and a proof not usable E22 or E23. The proofs are consumed at step 8, before the number is taken, and come back unused if the transaction rolls back. A sale counted in a cash session whose customer is an associate takes the associate discount at the company's rate (A12; since T-PRICE stage 5 the segment's, see below). `discountKind` (`NONE`, `MANUAL`, `ASSOCIATE`) and `associateRate` are stored and answered; the audit `sale.issue` gains `discountKind`, `associateRate` and `cosignedLines`.

**Revision T-PRICE stage 5 (the user's answers of 2026-12-08; BR-SAL-024, BR-SAL-006, BR-POS-004 as revised):** the associate discount becomes the discount of the customer's segment (A12). `discountKind` gains `SEGMENT`, answered with `discountSegment` (`SOCIO`, `EMPLEADO` or `INSTITUCIONAL`) and `segmentRate`; `ASSOCIATE` stays on the sales issued before, with its `associateRate`; the audit `sale.issue` gains `discountSegment` and `segmentRate`. A credit sale to a SOCIO is counted in its issuer's open cash session whatever its discount (E18 as revised; `cash.operate` is checked after E6). The decision is one function of the server, `segmentDiscountOf` (`SegmentDiscount.kt`): the customer's segment, whether the sale is counted in a session, and the rate in force (UC-INV-027); a rate of 0 takes none (Claude's choice, BR-SAL-024). No posting changes. The below-cost warning is not a sale's (BR-INV-026: only when a price is set).

**Slice 14f stage 3** (2026-12-11, BR-SAL-033, BR-SAL-034, BR-SAL-005 as widened, conflict #20; a-63 a provisional): a customer's advance is a sale of kind `ANTICIPO` with its own invoice (A18), and a later sale of the customer may apply its balance, its invoice being for what is left (A19, E29, E30). Tested by TC-SAL-003-77..81.

**Lock order:** as "Entities", "Lock order", "Issue".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva factura" (`/ventas/nueva`). Fills: Cliente ("Consumidor Final" by default; the info line shows NIT, credit days, limit, balance and available, and "Exento de IVA" with its constancia), Fecha (today), Sucursal (proposed by BR-SAL-016), Condición (Crédito when the customer has credit, else Contado; Crédito disabled for a customer without credit), "Recibido en" for cash (Caja, or an active bank account; 7d: also "Tarjeta", and "Caja" and "Tarjeta" only for a user with `cash.operate`, with the branch of the user's open session proposed and "Abrir caja" when there is none, E18), Centro de costo, Línea de negocio and Proyecto (each the customer's default, else the sales account's default, the customer's own sales account or the `SALES` role's, UC-COA-004, for who may use the account lookup (`account.lookup` or `account.read`, UC-COA-010); editable; still required when an account of the postings requires it and neither gives one; the user's decision 2026-11-25), and lines (Producto, Descripción, Cantidad 1, Precio unitario with the tier price, Importe, Descuento, Base, IVA). Then Descuento (Q), Observaciones, the totals and the preview of the entries. The consumer final's notice of the Q2,500.00 limit is shown; for an exempt customer whose exemption ended before the sale's date, a warning that the issue will be refused (E8). Clicks "Emitir factura"; the confirmation says the invoice posts at once and is sent to the certifier; confirms |
| 2 | Web | Sends `POST /api/v1/sales` with the body and an `Idempotency-Key` |
| 3 | System | Checks a certifier is configured (E4); validates the body (types, limits, codes, unknown fields refused; the sale date not after today in Guatemala, not before 2026-01-01, not before today less `SalesParameters.dteEmissionBackDays`, BR-SAL-008; the discount at most the subtotal, BR-SAL-006) |
| 4 | System | In one transaction: (revision 15a) with `quoteId`, first locks the quote `FOR NO KEY UPDATE` and checks it (E24, E25, BR-SAL-031; A13); then locks the customer (`Customers.lock` on credit, `Customers.share` for cash) before inserting anything that references it. Checks it is the company's and `ACTIVO` (BR-CLI-001; the consumer final always is, BR-CLI-007). On credit: credit enabled (E6). With an exemption: its validity on or after the sale date (E8). Sets the receiver (the customer's NIT and legal name, or `CF` and "Consumidor Final") |
| 5 | System | Reads the branch, the cost centre, the business line and the project `FOR SHARE` (active values of the company). Checks each line's product is active (BR-INV-010). Takes the tier price of each line (`Products.tierPrices`, BR-INV-006) as its `listPrice`, and as its unit price when none was sent (12d: the price at the branch, `Products.salePrices`, BR-INV-024; then each line off its list price needs its co-signature and a manual discount its own, E21; a sale to a customer whose segment has a discount, A12). Reads the IVA rate of the sale date (`TaxRates.vatRateBp`, BR-TAX-001) and computes each line's amount, discount, base and IVA and the totals (BR-SAL-005, BR-SAL-006). **7d:** for a cash sale in Caja or by card (and, since T-PRICE stage 5, a credit sale to a SOCIO), reads the issuer's open cash session at the branch `FOR SHARE` (`cash_session_open_key`), else E18 (BR-POS-004); with `cashTendered`, checks it is at least the total (E2) |
| 6 | System | For the consumer final, checks the total is below `SalesParameters.finalConsumerLimit(saleDate)` (E9, BR-TAX-004). On credit, checks the customer's stored balance (`customer_balance`, read under its lock; pending sales count, BR-SAL-011) plus the total is not above its credit limit (E7, BR-SAL-004), and sets the due date to the sale date plus its credit days. For cash the due date is the sale date |
| 7 | System | Resolves the accounts (BR-SAL-014, BR-SAL-015):<br>- the debit: on credit the customer's own receivables account or else the `RECEIVABLES` role's; for cash the bank account's ledger account (read, then locked as "Lock order" says, active and in GTQ, BR-TRE-008), (7d) by card the `CARD_RECEIVABLES` role's (BR-POS-003), or else the `CASH` role's;<br>- the sales credit: the customer's own sales account or else the `SALES` role's (from slice 12b: else the line's item's, before the role's; since T-PRICE stage 4, R-21 b, the item's first: its own, else, walking up from its nearest node, the node's account for the sale's branch, else the node's own; then the customer's own; then the role's);<br>- the IVA credit: the customer's own IVA debit account (only the role's own, BR-CLI-012) or else the `VAT_DEBIT` role's, when the IVA is above 0;<br>- with a product line, the `COST_OF_SALES` and `INVENTORY` roles' (`SystemAccounts.accountFor`).<br>Tests the customer's own accounts the posting uses against BR-CLI-012 (`partners.api.CustomerAccounts`), the IVA debit one first (E11) |
| 8 | System | **12d:** consumes the co-signatures the sale names (`CoSignatures.consume`, the discount's as line 0, then each line's): each locked, checked unused, unexpired, asked by this user, of its purpose and bound to the sale's values (E22, E23), and marked used by the sale. Sets the stock date (today's business date in Guatemala, BR-INV-013); takes the next `VTA` number of the sale date's year (`NumberSequences.next`) |
| 9 | System | Posts the sale entry through `Postings.post` with UC-JRN-001's checks: accounts posting and active; the dimensions each line requires and their state; the period of the sale date open, under a shared lock; the next `VE` number of the year (BR-JRN-001, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-PER-004, BR-NUM-001). The entry:<br>- dated the sale date; `reference` the VTA number; `concept` "Venta {VTA} · {receiver's name}", plus " · Cliente exento IVA" when exempt, cut at 200 characters;<br>- line 1 the debit of the total (for a card sale described "Cobro tarjeta pendiente de liquidación", as the prototype, since the fix round of 10a, 2026-11-27; no description for the other forms);<br>- then the credits of each sale line's base, in line order (description: the product's name); a line whose base is 0 (its net taken whole by the discount) gives no credit line;<br>- then the IVA credit, when above 0;<br>- every line carries the sale's branch, cost centre, business line and project, and nothing is filled in by the server (BR-DIM-002) |
| 10 | System | With `PRODUCTO` lines, takes their stock out through `StockEntries.saleOut`: a `VENTA` movement per line in product id order, at the branch, dated the stock date, with the document `SALE`, the sale's id and number. Each line's value is the average cost the trigger computes (BR-INV-001), and is answered as the line's `cost` |
| 11 | System | When some cost is above 0, posts the cost entry through `Postings.post`, purpose `COST`, dated the sale date, `reference` the VTA number, `concept` "Costo de venta {VTA}". One debit to the `COST_OF_SALES` role's account per product line with a cost above 0, then one credit of their sum to the `INVENTORY` role's account, each with the sale's dimensions (BR-SAL-015). From slice 12b: per product line with a cost above 0, in line order, a debit to its item's cost account and a credit to its product's fixed inventory account, with the item's business line when it has one |
| 12 | System | Inserts the sale `EMITIDA` / `PENDIENTE` with its entries and lines (on credit the balance trigger raises `customer_balance`; 7d: with `received_in`, its cash session and the cash tendered), and its `CERTIFY` outbox row. Inserts the `audit_event` `sale.issue`, and stores the answer for the `Idempotency-Key`. Commits |
| 13 | System | After the commit, claims the outbox row and calls `FelCertifier.certify` with the sale as the DTE: the issuer, the receiver, the date, the items with their quantities, prices, discounts and IVA, the totals, and the sale's id as the reference |
| 14 | System | The certifier answers `CERTIFIED`. In a short transaction: locks the sale, sets `CERTIFICADO` with the UUID, series, number and certification date and (since slice 13b) the day its DTE is booked, `book_date`: the entry's date while the entry's month is open, else today, by the posting's rule with the periods held shared (`Postings.postingDate`, BR-JRN-018), so a close waits for it and a certification after a forced close books the DTE in the current month (UC-SAL-005; the sale's guard checks it against the entry's period), marks the outbox row done, and inserts the `audit_event` `sale.certify`. Answers `201` with the sale (and its `lines`) as it now stands, `Location` and `ETag` |
| 15 | Web | Shows "Se emitió la factura {VTA}: certificada." and opens the sale's page |

#### Error Flows

Every refusal of steps 3 to 11 saves nothing, takes no number and calls no certifier.

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |
| 2 | Web | A user without it sees no "Nueva factura" and no "Facturar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-006, BR-SAL-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error comes in one answer:<br>- `REQUIRED`: `customerId`, `saleDate`, `branchId`, `condition`, `lines`; `lines[n].productId`, `lines[n].quantity`.<br>- `INVALID_FORMAT`: a date or a UUID.<br>- `TOO_LONG`: `notes` over 500, a description over 200.<br>- `OUT_OF_RANGE`: `saleDate` after today with `params.max`, or before 2026-01-01 or the certifier's tolerance with `params.min`; `lines` empty or over 50; a `quantity` below 1 or above its limit; a `unitPrice` below 1 or above its limit (also a tier price of 0 taken by A9, with `params.min` 1); a line whose amount rounds to 0; `discount` below 0, or above the subtotal with `params.max`; a line whose amount is above 1 000 000 000 000 cents; a total of 0 on `lines`.<br>- Slice 15b stage 2 (BR-POS-011): `receivedIn.reference` `REQUIRED` for `CARD` and `BANK_ACCOUNT` (also blank), `TOO_LONG` over 30 with `params.max`, `INVALID_FORMAT` outside letters, digits, dashes, slashes and spaces, `NOT_ALLOWED_VALUE` with `CASH`.<br>- Slice 15b stage 3 (BR-POS-012): `receivedIn.cashAmount` and `receivedIn.cardAmount` `REQUIRED` for `MIXED`, `OUT_OF_RANGE` below 1 or above the amount limit, `INVALID_FORMAT` when not a whole number, `NOT_ALLOWED_VALUE` with another form; `receivedIn.bankAccountId` and `cashTendered` `NOT_ALLOWED_VALUE` with `MIXED`; `receivedIn.reference` `REQUIRED` for `MIXED` too.<br>- `NOT_ALLOWED_VALUE`: `condition` outside the two; `receivedIn` on a credit sale; `currency` other than `GTQ`; 7d: `receivedIn.kind` outside `CASH`, `CARD`, `BANK_ACCOUNT`; `cashTendered` on a credit sale or with a kind other than `CASH`; 12d: `discountCosignatureId` without a discount, `lines[n].priceCosignatureId` without a `unitPrice` or on a line at its list price (step 5); on an associate sale at the till (A12), `discount` above 0 or `discountCosignatureId` (BR-SAL-024).
- 7d: `OUT_OF_RANGE` on `cashTendered` below the total (`params.min` the total) or above 1 000 000 000 000.<br>- `UNKNOWN_FIELD`: `number`, `status`, `felStatus`, `total`, `base`, `vat`, `amount`, `dueDate`, `stockDate`, `lineNo`, `listPrice`, `cost`, or an unknown field |
| 2 | Web | Shows each error under its field and line; the page refuses a discount above the subtotal before sending |

**E3: A reference cannot be used** (at Steps 4, 5 and 7) `VALIDATION_FAILED` (BR-INV-010, BR-TRE-008, BR-SAL-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each answers on its field:<br>- `REFERENCE_NOT_FOUND`: an id that is not a customer, branch, cost centre, business line, project, product or bank account of the company.<br>- `REFERENCE_INACTIVE`: an inactive branch, cost centre, business line, project, product or bank account. A bank account found inactive or on another ledger account once locked answers `REFERENCE_INACTIVE` or `REFERENCE_NOT_ALLOWED` on `receivedIn.bankAccountId`.<br>- `REFERENCE_NOT_ALLOWED`: a bank account in another currency, on `receivedIn.bankAccountId` |
| 2 | Web | The pickers offer active values only |

**E4: No certifier** (at Step 3) `SAL_CERTIFIER_NOT_CONFIGURED` (BR-INT-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No certifier is configured (production until one is chosen, a-11), so no implementation of `FelCertifier` is active. Answers `503` with no `Retry-After`; nothing is saved. The simulated certifier is never used in its place |
| 2 | Web | Says invoices cannot be issued until the company's FEL certifier is configured |

**E5: Customer not active** (at Step 4) `SAL_CUSTOMER_NOT_ACTIVE` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not `ACTIVO` (pending approval, rejected, inactive or blocked), read under its lock. Answers `422` with `params.customer` (its code) and `params.status` |
| 2 | Web | Says the customer cannot be invoiced now |

**E6: Credit not allowed** (at Step 4) `SAL_CREDIT_NOT_ALLOWED` (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CREDITO` sale to a customer without credit enabled, the consumer final among them. Answers `422` with `params.customer` and (T-AR) `params.reason`: `SEGMENT` when the customer's segment buys on cash only (`EMPLEADO`, `PUBLICO`, the consumer final's; BR-CLI-013), else `NO_CREDIT` (credit off, or a limit not yet approved: a customer whose change waits is not `ACTIVO`, E5) |
| 2 | Web | "Crédito" is disabled for such a customer; the message names the segment when that is the reason |

**E7: Credit limit exceeded** (at Step 6) `SAL_CREDIT_LIMIT_EXCEEDED` (BR-SAL-004, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's stored balance plus the total is above its credit limit. Answers `422` with `params.limit`, `params.balance` and `params.total` (cents) |
| 2 | Web | Shows the limit, the balance and the available amount, formatted |

**E8: Exemption ended** (at Step 4) `SAL_EXEMPTION_EXPIRED` (BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is exempt and its exemption's validity is before the sale date. Answers `422` with `params.validUntil` (ISO date) |
| 2 | Web | Says the customer's exemption constancia ended and must be renewed on its page before invoicing (a sensitive change, BR-CLI-004) |

**E9: Consumer-final limit** (at Step 6) `SAL_FINAL_CONSUMER_LIMIT` (BR-TAX-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A sale to the consumer final whose total is at or above the limit in force on the sale date. Answers `422` with `params.limit` and `params.total` (cents) |
| 2 | Web | Says that from Q2,500.00 the receiver must be identified, and offers to pick or request the customer |

**E10: A system account is missing** (at Step 7) `SAL_SYSTEM_ACCOUNT_MISSING` (BR-SAL-014, BR-SAL-015, BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A role the posting needs names no account: `RECEIVABLES` on credit when the customer names none, `CASH` for cash in "Caja", (7d) `CARD_RECEIVABLES` by card, `SALES` when the customer names none (from slice 12b: and the line's item names none), `VAT_DEBIT` with IVA, `COST_OF_SALES` or `INVENTORY` with a product line (from slice 12b: one whose item names none). Answers `422` with `params.role`. A customer that names its own account while the role names none is E11 |
| 2 | Web | Says the system account is missing and, for a user with `account.update`, points to "Cuentas del sistema" (UC-COA-007) |

**E11: The customer's own account cannot be posted** (at Step 7) `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (BR-CLI-012), the carry-over of the security review of 7a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An own account of the customer that the posting would use fails BR-CLI-012. That is one of:<br>- its IVA debit account (with IVA above 0) is not the role's account itself;<br>- its receivables or sales account is not its role's account or one beside it;<br>- another system role names it;<br>- a bank account holds it;<br>- its role names no account.<br>A customer saved before a role moved may name such an account. Answers `422` with `params.field` (`receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`) and `params.account` (its code) |
| 2 | Web | Says the customer's account must be corrected on the customer's page |

**E12: The posting is refused** (at Steps 9 and 11) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged:<br>- no period for the sale date (`409`);<br>- the period closed (`409`, `year` and `month`);<br>- an account inactive (`422`, its code);<br>- a line whose account requires a dimension the sale does not name (`422`, `line`), since no default is filled in (BR-DIM-002).<br>`line` is the entry's line: 1 for the debit, then the sales credits (the sale lines with a base above 0, in line order), then the IVA; for the cost entry its own lines Since slice 13b a document of a closed month is not refused for it: its entry posts today in the current month, the document keeping its date (UC-JRN-001 A-late, BR-JRN-018); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Shows the ledger's message for the code and keeps the page's values |

**E13: Insufficient stock** (at Step 10) `INV_INSUFFICIENT_STOCK` (BR-INV-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product line asks more than the stock of the product at the branch, read under the product's lock (also when another sale took it first). `StockEntries` answers, never the trigger: `422` with `params.product`, `params.branch` (codes), `params.available` and `params.requested` (thousandths). Two lines of one product count together |
| 2 | Web | Marks the line and shows the available quantity |

**E14: The stock refuses the date** (at Step 10) [api] `INV_MOVEMENT_BEFORE_LAST` (BR-INV-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product has a movement at the branch dated after today (a data fix or a clock change). Answers `409` with `params.product` (code) and `params.lastDate` |

**E15: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`, or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body replay the stored `201`: no second sale, entry, stock movement, number or certifier call. The stored answer is the sale as committed at step 12 (`felStatus` `PENDIENTE`), not the state after the certifier's answer (A5). Another body: `422 IDEMPOTENCY_KEY_REUSED`. While the first runs: `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E16: Waited too long for a lock** (at Steps 4 to 12) [api] `SERVICE_UNAVAILABLE` (BR-NUM-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the customer, a bank account, a product, the `VTA` or `VE` counter, or the period (a close) past the lock timeout: nothing is saved, `503` with `Retry-After: 1` |

**E17: A bank account without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; the user's decision of 2026-11-25)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale with `receivedIn` `BANK_ACCOUNT` from a session that holds `sale.create` but not `bank.read` (`VENTAS_AUX` and `CONTADOR` hold none): answers `403` with `params.permission` = `bank.read`, before any lock; nothing is saved and no number is taken. The same sale with "Caja" is issued |
| 2 | Web | "Recibido en" offers "Caja" only to a user without `bank.read` |

**E18: No open cash session** (at Step 5) `POS_SESSION_REQUIRED` (BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A cash sale in Caja, by card or mixed (A15) from a person with no open cash session of their own at the sale's branch (none, closed or in review, at another branch, or another person's). Answers `409` with `params.branch` (its code) before any number is taken; nothing is saved. A credit sale to a customer who is not a SOCIO, and a cash sale on a bank account, need none; a credit sale to a SOCIO needs one since T-PRICE stage 5 (the user's answer of 2026-12-08, BR-POS-004), which the database also checks. Since the fix round of 7d (2026-11-26, L1), the issuer must hold `cash.operate` now, checked before the session: else `403 AUTH_FORBIDDEN` with `params.permission` `cash.operate` (a person whose permission was removed with a session still open; TC-POS-003-14) |
| 2 | Web | "Nueva factura" and the counter offer "Abrir caja" (UC-POS-003); a user without `cash.operate` cannot hold a session, so "Recibido en" offers no "Caja" nor "Tarjeta" to them |

**E19: A product's kind changed while the sale was being issued** (at Steps 4 and 10) [api] `INV_PRODUCT_KIND_CHANGED` (BR-INV-003, BR-INV-010), slice 12a stage 2b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A product without history changed its kind (UC-INV-005 A3) between the sale's read and its lock: a service, shared from step 4 (`inventory.api.Products.shareServices`), is a good under the lock, or a good, locked by `StockEntries.saleOut` at step 10, is a service. Answers `409` with `params.product` (its code); nothing is saved and no number is taken by a refusal at step 4 (at step 10 the transaction rolls back, the number with it). Issuing again reads the new kind |

**E20: A product not for sale** (at Step 5, and Steps 4 and 10 under the lock) `INV_PRODUCT_NOT_FOR_SALE` (BR-INV-017) (revision 12a-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line names a product that is not available for sale, at step 5 or, turned off between the read and the lock, under `Products.shareServices` (a service, step 4) or `StockEntries.saleOut` (a good, step 10): `422` with `params.product` (its code) and, at step 5, `params.lineNo` (the first such line; under a lock the first in product id order, without a line); nothing is saved (at step 10 the transaction rolls back, the number with it). A void or a rejection of a sale already issued returns its stock whatever the flag (UC-SAL-004) |

**E21: A price off the list or a manual discount without a co-signature** (at Step 5) `SAL_PRICE_COSIGNATURE_REQUIRED` (BR-SAL-023), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first line whose unit price differs from its list price and names no co-signature: `422` with `params.lineNo` and `params.listPrice` (the price at the branch); else a manual discount above 0 without one: `422` with `params.field` `discount`. Nothing saved |
| 2 | Web | The page asks for the supervisor's authorisation before sending (the modal "Autorización del supervisor", UC-AUTH-015), so this answer means the list price changed under it or the page was bypassed |

**E22: A co-signature that cannot be used** (at Step 8) `SAL_COSIGNATURE_INVALID` (BR-SAL-023, BR-AUTH-011), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A proof already used (`USED`), older than 5 minutes (`EXPIRED`), or given for another purpose or other values (`MISMATCH`: another product, quantity, price, customer, branch, subtotal or discount): `422` with `params.reason` and `params.lineNo` (or `params.field` `discount`). A proof of another user, of another company or none at all answers `400 VALIDATION_FAILED` with `REFERENCE_NOT_FOUND` on `lines[n].priceCosignatureId` or `discountCosignatureId` instead (BR-AUTH-011: never tells it exists). The transaction rolls back, so a proof consumed earlier in it is unused again |
| 2 | Web | "La autorización del supervisor ya no es válida": the line's authorisation is cleared and the modal opens again |

**E23: The list price moved since the co-signature** (at Step 8) `SAL_LIST_PRICE_CHANGED` (BR-SAL-023, BR-INV-024), 12d

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's proof matches the line in everything but the list price, which a holder of `sale_price.update` changed at the branch since: `409` with `params.lineNo` and `params.listPrice` (the price now). Rolls back |
| 2 | Web | Shows the new list price on the line and asks the supervisor again |

**E24: The quote is not open** (at Step 4) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-031) (revision 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote named by `quoteId` is `ANULADA`, or a live sale names it already: `409` with `params.status` (`ANULADA`, `CONVERTIDA`) and, when converted, `params.sale` (that sale's number). A `quoteId` that is not a quote of the company: `400 VALIDATION_FAILED`, `quoteId` `REFERENCE_NOT_FOUND`. The database refuses it too (`sale_quote_check_tg`, `sale_quote_live_key`) |

**E25: The quote is for another customer** (at Step 4) `SAL_QUOTE_CUSTOMER_MISMATCH` (BR-SAL-031) (revision 15a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The quote names a customer and the sale is for another: `422` with `params.customer` (the quote's customer code). The database refuses it too |

**E26: An asset the sale cannot use** (at Step 5, asset lines) `AST_SALE_NOT_AUTHORIZED`, `AST_ASSET_STATUS_INVALID`, `AST_ASSET_DEPRECIATED`, `AST_DEPRECIATION_INCOMPLETE`, `AST_SYSTEM_ACCOUNT_MISSING` (BR-AST-017, BR-AST-018, BR-AST-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `FixedAssetSales.prepare` (the depreciation's advisory lock, the assets in id order `FOR NO KEY UPDATE`, the authorisations `FOR UPDATE`) answers `409 AST_SALE_NOT_AUTHORIZED` with `params.assetId`, `params.code` and `params.reason` (`NONE`: no approved authorisation unused, in force on the sale's date and today, or the asset has one waiting; `PRICE`: the unit price is below it, with `params.minimum`), `409 AST_ASSET_STATUS_INVALID` for an asset that is not `ACTIVO` (sold, written off, pending, void), `409 AST_ASSET_DEPRECIATED` for a sale dated before a later live depreciation run, `409 AST_DEPRECIATION_INCOMPLETE` while a month waits for its depreciation, and `422 AST_SYSTEM_ACCOUNT_MISSING` for the role `ASSET_SALE_REVENUE` or `ASSET_SALE_COST`. An unknown asset, or one named twice, is a field error of its line (`REFERENCE_NOT_FOUND`, `NOT_UNIQUE`). Nothing is written, the number is not taken. Tested by TC-SAL-003-66, TC-SAL-003-67 |

**E27: A mixed sale's parts do not add up to its total** (at Step 5) `SAL_MIXED_SUM_MISMATCH` (BR-POS-012) (slice 15b stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `MIXED` sale whose `cashAmount` plus `cardAmount` is not exactly the total the server computed (the segment discount taken, BR-SAL-024), after the session is shared: `422` with `params.total`, `params.cashAmount`, `params.cardAmount` (cents); no number is taken. The database refuses it too (`sale_mixed_payment_ck`) |
| 2 | Web | The counter and "Nueva factura" compute the card part as the total less the cash typed, so they send none off unless the server's total differs from theirs (a segment rate changed since the page read it); when refused, they show "La suma de efectivo (Q {cashAmount}) y tarjeta (Q {cardAmount}) debe ser igual al total (Q {total})." with the server's figures and keep the sale as typed ("Nueva factura" also marks the cash field); the total is read again when the page is opened again |

**E28: The contract is not in force or not the customer's** (at Step 4) `SAL_CONTRACT_NOT_IN_FORCE` (BR-BIL-012) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `contractId` that is not a contract of the sale's customer, a customer not `INSTITUCIONAL`, a contract not in force on the sale's date, or a line's `contractLineId` that is not a line of that contract in force on that date (or with no rate on it): `422` with `params.contract` (its reference) and, for a line, `params.line` (1-based); nothing is written, the number is not taken. A `contractLineId` with no `contractId` is `400` `lines[n].contractLineId` `NOT_ALLOWED_VALUE` (E2). Tested by TC-SAL-046-03 |

**E29: Above an advance's balance** (at Step 4) `SAL_ADVANCE_ABOVE_BALANCE` (BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Under the advances' lock, an application above its advance's balance (its total less its live applications): `422` with `params.line` (the application, 1-based), `params.advance` (its number) and `params.available` (cents); no number is taken. The database's `sale_advance_holds` refuses it too (TC-SAL-003-81) |
| 2 | Web | "Aplicar anticipo" offers each advance with its balance as the most it takes; when refused, says what is available and reads the advances again |

**E30: The advance cannot be applied** (at Step 4) `SAL_ADVANCE_NOT_APPLICABLE` (BR-SAL-033, BR-SAL-034) (slice 14f stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason`: `ADVANCE_SALE` (an advance applying advances, checked first), else, under the advances' lock, with `params.line` and `params.advance`: `OTHER_CUSTOMER` (another customer's advance), `NOT_CERTIFIED` (not `EMITIDA` and `CERTIFICADO`: pending, in cancellation or voided) or `LATER_DATE` (dated after the sale). An id that is not an advance of the company answers E3 (`REFERENCE_NOT_FOUND` on `advanceApplications[n].advanceSaleId`) |
| 2 | Web | Offers only the customer's open, certified advances dated on or before the sale (UC-SAL-026) |

**E31: The issuer of the DTE is incomplete** (before Step 4, with a real certifier configured) `SAL_FEL_ISSUER_INCOMPLETE` (BR-INT-013, BR-ORG-003) (slice 23e)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With a real certifier configured (`FelCertifier.real`; the simulated one is not), the company has no profile (`ISSUER` in `params.missing`) or the sale's branch has no active establishment (`ESTABLISHMENT`): `409`, nothing is saved, no number is taken. With the simulated certifier the sale is issued and records whatever it finds. At the issue the sale records the company's NIT, legal name, trade name, fiscal address and DTE email and the branch's establishment code, name and address (all or none of each group), so the DTE built again on each attempt is the one first recorded |
| 2 | Web | Says the DTE cannot be issued until the company's profile and the branch's establishment are complete, and where to complete them ("Perfil de la empresa", "Dimensiones") |

#### Alternative Flows

**A1: The certifier is unreachable or times out** (at Step 13) (BR-SAL-010, BR-SAL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The connection is refused, or no answer comes in time. The sale stays `PENDIENTE`; the outbox row keeps `last_error` (`UNREACHABLE` or `TIMEOUT`) and its next attempt. Answers `201` with the sale `PENDIENTE` |
| 2 | Web | "Se emitió la factura {VTA}. Pendiente de certificar: se reintentará automáticamente." The sale's page shows the state |
| 3 | System | `SaleFelWorker` claims the row later. After an unknown outcome (a `TIMEOUT`, a `CERTIFIER_ERROR`, a `RECORD_FAILED`, or a claim that expired with no outcome) it asks `find(reference)` first: `VALID` sets `CERTIFICADO` with the data found, and `certify` is not called again (A3). `NONE` calls `certify`. After `UNREACHABLE` (nothing was sent) it calls `certify` at once. A `REJECTED` answer is A2 |

**A2: The certifier rejects the sale** (at Step 13 or by the worker) (BR-SAL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | In one transaction, voids the sale at once (lock order of a reversal):<br>- `Postings.voidFor(SALE, id, "Rechazo FEL {code}")` reverses both entries on the sale's date; the period is open, since a close waits for no `PENDIENTE` sale (BR-PER-005);<br>- `StockEntries.saleReturn` gives the stock back with `ANULACION_VENTA` movements dated today's business date (BR-INV-013);<br>- sets `RECHAZADO` / `ANULADA` with `fel_reject_code` (the balance trigger lowers `customer_balance` on credit);<br>- marks the outbox row done;<br>- inserts the `audit_event` `sale.reject` (WARNING, with the certifier's code; the actor is the issuer in the request, the system for the worker).<br>No `sale.void` and no person is needed: no DTE exists to cancel. The request answers `201` with the sale `ANULADA` / `RECHAZADO` |
| 2 | Web | "El certificador rechazó la factura ({código}). Se anuló automáticamente; corrija los datos y emita una nueva." The page keeps no form state: the seller starts again from the customer |

**A3: Timed out after the certifier succeeded** (at Step 13) (BR-SAL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The certifier created the DTE but its answer did not arrive. The request answers `201` with `PENDIENTE` (A1). The worker's `find` then answers `VALID`, and the sale becomes `CERTIFICADO` with that authorisation; one DTE exists for the sale, never two |

**A4: A credit sale** (at Step 4) (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is locked `FOR NO KEY UPDATE`, E6 and E7 apply, the due date is the sale date plus its credit days, the debit is the receivables account, and `customer_balance` rises by the total. A pending sale already counts in the balance (BR-SAL-011) |
| 2 | Web | (T-AR) Besides "Nueva factura", the counter offers "Crédito" for an active associate (`SOCIO`) with credit enabled (V231's till): the body's `condition` `CREDITO` with no `receivedIn`, so the sale is counted in the cashier's open session (T-PRICE stage 5, BR-POS-004: the option needs one, `POS_SESSION_REQUIRED` otherwise), takes the SOCIO's discount (A12) and is collected by receipt (UC-SAL-009); it adds nothing to the session's cash or card figures. The counter offers no `INSTITUCIONAL` customer (a web filter, BR-CLI-013), who is invoiced on "Nueva factura" |

**A5: Idempotent replay after the certification** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A retry with the same key and body after the first request finished answers the stored `201` (`felStatus` `PENDIENTE`), and does not call the certifier |
| 2 | Web | Opens the sale's page, which reads the sale's current state (UC-SAL-002) |

**A6: A cash sale received on a bank account** (at Step 7) (BR-SAL-014, BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The debit goes to the bank account's ledger account. On the account's first movement `markUsed` sets its `has_movements`, so its ledger account no longer changes (BR-TRE-002); otherwise the account is read `FOR SHARE`. The sale shows in the account's balance and general ledger, and is not a bank movement (BR-TRE-004) |

**A7: An exempt customer** (at Step 5) (BR-SAL-007, BR-SAL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each line's base is its net and its IVA 0; the entry has no IVA line; the concept says " · Cliente exento IVA"; the exemption's document is frozen on the sale |

**A8: Services only** (at Steps 10 and 11) (BR-INV-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No stock moves and no cost entry is posted (`costEntry` `null`); a product line whose stock value is 0 also gives no cost line |

**A9: No unit price sent** (at Step 5) (BR-INV-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line without `unitPrice` takes the tier price of its quantity; the page always sends the price it shows |

**A10: The customer names its own accounts** (at Step 7) (BR-CLI-012, BR-SAL-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A customer with its own receivables or sales account gets the debit or the sales credits on that account instead of the role's, when BR-CLI-012 allows it (else E11). A cost line always posts to the roles' accounts |

**A11: At the counter, "Punto de venta"; by card** (at Steps 1, 5 and 7) (BR-POS-003, BR-POS-004), 7d (built 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sells at the counter (`UseCase-POS.md`, "Module Overview"): the branch is the open session's, the condition Contado, the payment "Efectivo" with "Efectivo recibido" and "Vuelto", "Tarjeta", or "Transferencia" for `bank.read`; (T-AR) "Crédito" for an associate with credit, a credit sale (A4) |
| 2 | Web | Sends this use case's body with `receivedIn` `{ "kind": "CASH" }` and `cashTendered`, `{ "kind": "CARD", "reference" }`, or `{ "kind": "BANK_ACCOUNT", …, "reference" }`; since slice 15b stage 2 the card voucher's authorisation ("Autorización del voucher") or the transfer's reference ("Referencia de la transferencia") is asked for (BR-POS-011) |
| 3 | System | A `CASH` or `CARD` sale is stored with the session (step 5). A `CARD` sale debits the `CARD_RECEIVABLES` role's account, pending its settlement by the card processor (UC-TRE-015, built with increment 10a); it is counted in the session's card total, not in its expected cash. The answer carries `cashSession`, `cashTendered` and `change` |
| 4 | Web | N-18 (T-PRICE, 2026-12-08, web only): when the issue is refused with `SAL_PRICE_COSIGNATURE_REQUIRED` or `SAL_LIST_PRICE_CHANGED` (E21, E23), the counter reads every ticket line again at the branch's list price now (a line still carrying its supervisor's proof keeps it, the refused one loses it), shows "El precio de lista cambió. Revise el nuevo total antes de cobrar." with the old and the new total, and asks "¿Cobrar el nuevo total?" at the next "Emitir factura"; the server's check is unchanged (TC-SAL-003-56) |
| 5 | Web | G-43 (2026-12-11, web only, V231's "Revisar para publicar"): for a holder of `sale_price.update` and `stock_cost.read`, a ticket line's "Revisar precio" opens "Fijación de precios" (UC-INV-023) in a new tab for the session's branch and the line's product (`/inventario/precios?sucursal=<id>&q=<code>&producto=<id>`), its "Fijar precio" (UC-INV-024) open once the list shows the product; the ticket stays as it is. The sale keeps its own rules: a line off the list price still needs the supervisor's co-signature (BR-SAL-023, c-66 a), and a price published meanwhile is met by step 4's refusal at the issue |

**A12: The discount of the customer's segment** (at Step 5) (BR-SAL-024, BR-SAL-006), 12d, revised by T-PRICE stage 5

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Sells to a customer of a segment with a discount: a SOCIO or an EMPLEADO in Caja, by card or mixed (the counter shows "Ahorro socio" or "Ahorro empleado" with the rate), a SOCIO on credit, an INSTITUCIONAL on any sale |
| 2 | System | Decides it from the customer's segment, whether the sale is counted in the issuer's cash session (a sale in Caja, by card or mixed, and a SOCIO's credit sale) and the rate in force (`Products.salePrices`, UC-INV-027); with a rate above 0 the header discount is round half up(subtotal × rate / 10 000), stored with the segment and the rate (`discountKind` `SEGMENT`, `discountSegment`, `segmentRate`), shared among the lines as any discount (BR-SAL-006), with no co-signature. A `discount` or `discountCosignatureId` in the body is refused (E2). A cash sale received on a bank account to a SOCIO or an EMPLEADO, a customer of PUBLICO or ANTERIOR, or a segment with a rate of 0 gets none (`discountKind` `NONE`, or `MANUAL` with its co-signature) |

**A13: From a quote** (at Steps 1, 4 and 5) (BR-SAL-031, BR-SAL-023) (revision 15a, backend built 2026-12-07; with slice 12d's price authorisation at the rebase on 12d, 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Convertir a venta" on a quote (UC-SAL-021) opens `/ventas/nueva?cotizacion={id}`: the customer (a prospect's quote asks for an `ACTIVO` customer or the consumer final, with "Crear cliente" opening UC-CLI-003 with the prospect's name and NIT), the branch, the discount and the lines, each at its quoted price while the sale date is not after the quote's `validUntil`, else at the day's list price at the sale's branch (BR-INV-024). Each line keeps its list price at the sale's branch beside it, so a quoted price other than it reads "Precio de lista Q …: requiere autorización del supervisor" as a typed one does. The seller may change anything before issuing |
| 2 | Web | Sends `quoteId` with the sale |
| 3 | System | Step 4 locks the quote first (E24, E25); the sale keeps every check of its own and is not compared with the quote's lines, prices or discount; stores `quote_id`; the audit's `sale.issue` carries `quoteId` and the quote's number. An `ABIERTA` quote whose validity ended converts. A sale the certifier rejects (A2) or a voided sale frees the quote |
| 4 | Web | "Emitir factura" asks the supervisor (the modal "Autorización del supervisor", UC-AUTH-015) for each line whose quoted price differs from its list price, and for the quote's discount when it is above 0 (a manual discount, BR-SAL-006), exactly as for a price or a discount typed on the page (12d, E21) |
| 5 | System | Step 5 prices the sale as any other: a line whose price differs from its list price at the sale's branch on the sale date (BR-INV-024), the quoted price included, and a manual discount above 0, the quote's included, each need their co-signature (BR-SAL-023, E21..E23). A quote carries no authorisation: a quote priced at the list price of its own day asks the supervisor once the list price has moved since (the 15a list's decision 3, approved by the user) |

**A14: A sale of fixed assets** (at Steps 1 to 8) (BR-AST-017, BR-AST-018, BR-SAL-024, BR-POS-004) (slice 19c, backend built 2026-12-09)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Nueva factura de activos fijos": the customer and the branch; each line picks an `ACTIVO` asset with an authorisation in force (its price is the minimum) and asks its price (IVA included); no quantity, no discount, no quote; the condition is credit, or cash received on a bank account |
| 2 | System | The body: every line has `fixedAssetId` and `unitPrice` (`REQUIRED`) and none has `productId`, `quantity` or `priceCosignatureId` (`NOT_ALLOWED_VALUE`); an asset sale has no `discount`, no `discountCosignatureId`, no `quoteId` (`NOT_ALLOWED_VALUE`), and a `CONTADO` one names `receivedIn` `BANK_ACCOUNT` (`REQUIRED` absent, `NOT_ALLOWED_VALUE` for `CASH` or `CARD`); a product line among assets is `lines[i].fixedAssetId` `REQUIRED`. Tested by TC-SAL-003-64 |
| 3 | System | No segment discount and no cash session whatever the customer's segment (TC-SAL-003-63); the list price is the price asked; the customer's own accounts do not apply: the revenue credits `ASSET_SALE_REVENUE` with the asset's branch, cost centre and business line |
| 4 | System | Takes the sale's number, posts the sale entry `VE` (the receivable or the bank account debited, the revenue and the IVA credited), inserts the sale (`asset_sale` true) and its lines (`product_kind` `ACTIVO_FIJO`, `fixed_asset_id`, `asset_code`, no product, no stock, no cost), then `FixedAssetSales.sold` posts the disposal entry `BAJ` dated the sale's date, applies the authorisation (`APLICADO`) and sets the asset `VENDIDO`. Tested by TC-SAL-003-62, TC-SAL-003-65 |
| 5 | System | The database proves the sale and the movement agree at commit (`sale_asset_sale_ck`, `sale_line_asset_ck`, `fixed_asset_movement_sale_fk`, `fixed_asset_sale_lines_agree`); the certification goes on as in the main flow, and a rejection voids the sale and gives the asset back (UC-SAL-004). Tested by TC-SAL-003-68, TC-SAL-004-14 |

**A15: Mixed payment, part in Caja and part by card** (at Steps 1, 5 and 7) (BR-POS-012, BR-POS-003, BR-POS-004, BR-POS-011, BR-SAL-014) (slice 15b stage 3, built 2026-12-10)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | At the counter or on "Nueva factura" chooses "Mixto" for a cash sale: types the cash part ("Efectivo (Q)"); the card part ("Tarjeta (Q)") is the total less it, shown and never typed; both must be above 0; and the card voucher's authorisation. No cash tendered and no change |
| 2 | Web | Sends `receivedIn` `{ "kind": "MIXED", "cashAmount", "cardAmount", "reference" }` |
| 3 | System | Checks the body (E2) and the sum against the total it computed, its segment discount taken (E27); the sale is counted in the issuer's open session as one in Caja or by card (E18, step 5; a SOCIO's or an EMPLEADO's takes its segment discount, A12) |
| 4 | System | Step 9: the entry debits the cash part on line 1 to the `CASH` role's account and the card part on line 2 to `CARD_RECEIVABLES`'s ("Cobro tarjeta pendiente de liquidación"), then the credits as any sale (E10 names `CARD_RECEIVABLES` when it is missing); the sale stores `cash_amount`, `card_amount` and the reference |
| 5 | System | The session's cash sales and expected cash take the cash part, its card sales the card part (`cash_session_totals`); its sales list shows both. A void takes both out of an open session's figures; a closed session keeps what its close froze. An asset sale is never mixed (A14). Tested by TC-SAL-003-71..74 |

**A16: A sale naming a contract** (at Steps 1, 4 and 5) (BR-BIL-012, BR-SAL-023 as revised) (revision 21b, designed 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | On "Nueva factura", for an `INSTITUCIONAL` customer, "Contrato del servicio" offers the customer's contracts in force on the sale's date, or "Servicio sin contrato" (V231 `selectorContrato` L28550); with a contract each line may pick one of its posts or rentals ("Línea del contrato"), which fills the item, the quantity (a rental's quantity per period) and the rate in force as the unit price. Not at the counter |
| 2 | Web | Sends `contractId` and, per line, `contractLineId` |
| 3 | System | Step 4 reads the contract and its lines through `partners.api.CustomerContracts` `FOR SHARE` after the customer's lock (E28); stores `sale.contract_id` and `sale_line.contract_line_id` |
| 4 | System | Step 5: a line naming a contract line sells that line's item (`productId` must be it, else `lines[n].productId` `NOT_ALLOWED_VALUE`) at the rate in force on the sale's date as its list price, so its unit price equal to the rate needs no co-signature; a unit price other than the rate, a line naming no contract line and a manual discount take their co-signatures as any sale (BR-SAL-023). Each line's project is the contract's, before the customer's default project; its business line the item's |
| 5 | System | The answer and the sale's page carry `contract` (`{ id, reference }` or `null`) and each line's `contractLine` (`{ id, number }` or `null`); `sale.issue` carries `contractId`; a pre-invoice's emission (UC-BIL-010) sends both and its `billBillId`. The database keeps a line's contract line within the header's contract and customer (`sale_lines_agree` as restated) and exempts such a line at its rate from the co-signature guard (`sale_cosignatures_agree` as restated). Tested by TC-SAL-046-02, TC-BIL-010-02 |

**A17: Retired** (V270 slice A3, 2026-12-15; the id is never reused). Slice 20f's flow gave a `SOCIO`'s credit sale a default payroll instalment plan (`sale_payroll_plan`) and read the credit check's balance less the live payroll deductions. Slice A3 removes slice 20f: no 20f plan is created at a sale's issue, the sale's answer has no `payrollPlan`, and E7's credit check reads the customer's balance as C-005 holds it (BR-CLI-005 as before slice 20f). The associate's plan is A20's.

**A18: A customer's advance** (at Steps 1 to 9) (BR-SAL-033, BR-SAL-014, BR-POS-004) (slice 14f stage 3, backend built 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Nueva factura" chooses "Anticipo": a customer other than the consumer final, a description and an amount (IVA included), paid in cash (Caja, card, mixed or a bank account) |
| 2 | Web | Sends `kind: "ANTICIPO"`, `condition: "CONTADO"` and one line `{ description, amount }` |
| 3 | System | E2 refuses `kind` off `VENTA`/`ANTICIPO`, and for an advance: `CREDITO` on `condition`, a `discount`, `discountCosignatureId`, `quoteId` or `advanceApplications` (each `NOT_ALLOWED_VALUE`), more than one line (`lines` `OUT_OF_RANGE`), a line's `productId`, `fixedAssetId`, `quantity`, `unitPrice` or `priceCosignatureId` (`NOT_ALLOWED_VALUE`), its `description` or `amount` missing (`REQUIRED`, the amount 1 to the sale's maximum); the consumer final's advance (`kind` `NOT_ALLOWED_VALUE`, BR-SAL-033). A non-advance line with `amount` is `NOT_ALLOWED_VALUE` |
| 4 | System | Prices the one line at its amount with no discount, the segment's none either; its base counts as a service. The entry debits the money as any cash sale and credits its base to the `CUSTOMER_ADVANCES` role's account (E10 names the role when it has none) and its IVA to `VAT_DEBIT`'s; concept "Anticipo VTA-…". No stock, no cost entry, no receivable; it is certified as any sale and counted in the issuer's session when received in Caja, by card or mixed |

**A19: A sale applies the customer's advances** (at Steps 4 to 9) (BR-SAL-034, BR-SAL-005, BR-SAL-006, BR-SAL-014) (slice 14f stage 3, backend built 2026-12-11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On "Nueva factura", for a customer with an open advance, "Aplicar anticipo": picks advances and the amount of each (at most its balance) |
| 2 | Web | Sends `advanceApplications: [{ advanceSaleId, amount }]` (1 to 10, each advance once) |
| 3 | System | E2: an empty list or more than 10 (`OUT_OF_RANGE`), an advance twice (`NOT_UNIQUE`), an amount off 1 to the maximum, on an asset sale (`NOT_ALLOWED_VALUE`). Locks the advances ("Lock order", 0b); an id that is not an advance of the company is E3; E30, E29 |
| 4 | System | Splits each application in its advance's proportion, shares the sum and its base over the lines ("Money and quantities", 6); the applied sum must leave a balance of at least 1 cent (`advanceApplications` `OUT_OF_RANGE` with `max`); `total` is the balance, the credit limit and the consumer-final limit counting it |
| 5 | System | The entry: the money's lines (the balance), then the applied base debited to `CUSTOMER_ADVANCES`'s account ("Anticipos aplicados"), each line's sales account credited its base plus its applied base, `VAT_DEBIT` the balance's IVA; the entry's total is the balance plus the applied base. The applications are written with the sale; its DTE discounts each item by its discount and advance shares |
| 6 | System | Its void or rejection (UC-SAL-004) gives the applications back; the advance's balance is read at once (UC-SAL-002, UC-SAL-026) |


**A20: An associate's credit sale also gets its store-credit plan** (at Step 12) (BR-SAL-046, BR-CLI-020, BR-CLI-019) (V270 build, track T-AR, slice A1, designed 2026-12-14; it is the only plan a `SOCIO`'s credit sale gets since slice A3 removed slice 20f's)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CREDITO` sale to a `SOCIO` customer inserts its plan row `sale_store_credit` in the sale's transaction, after its lines and before the commit; a cash sale, an advance, a quote and a sale to another segment get none. The customer is already locked (Step 4) |
| 2 | System | The split (BR-SAL-046): each line's amount as BR-SAL-005 splits it (net of its share of the discount and of an applied advance, A19, IVA included) goes to `groceries` when its product's item class has the top-level class code `AB`, to `souvenirs` when `SO`, and to `other` for any other line (a service, an asset, a class with neither); the three add up to the sale's `total`. `first_month` is the first of the month after the sale date (a sale on 31 December gives 1 January of the next year) |
| 3 | System | With `souvenirs` above 0: the turn is 1 plus the associate's other live plans with `souvenirs` above 0 of an earlier or same-day sale (a plan is open until its Souvenirs are fully applied: the batches' receipts and the reconciliations' outside amounts per rubro, BR-SAL-048, slice A2; before slice A2 every such plan counted as open); the matrix in force is read through `partners.api.StoreCreditMatrices.inForce()` without a lock, and with a version and a turn of 1 or 2, `instalments` is the first-purchase (turn 1) or second-purchase (turn 2) count of its first range whose ceiling is not below `souvenirs`, and `matrix_id` its id. With no version in force, a `souvenirs` above the last ceiling or a third purchase, the Souvenirs stay pending: `matrix_id`, `turn` and `instalments` null, to be resolved once, at an emission (UC-SAL-053 A1) or by UC-SAL-057 (slice A2). Abarrotes is never in instalments (B2) |
| 4 | System | The row keeps the version stamped on it: a later version, approved or replaced, never changes it (BR-CLI-020). Its split, customer and `first_month` never change, and its matrix, turn and instalments are set once (`sale_store_credit_guard`, TC-SAL-003-91). The sale's answer and its audit event `sale.issue` are unchanged; the plan is read through UC-SAL-049. A voided or rejected sale keeps its row, which no later turn or list counts. Sales issued before this slice got their row in the migration, split from their lines and with no version (B4) |

#### API Endpoint

`POST /api/v1/sales`: synchronous. The certification is attempted after the commit within the same request, with a timeout of 10 seconds (a setting); A1 covers the rest.

**`Idempotency-Key` required:** it posts entries, moves stock, takes numbers and asks for a DTE.

**Revision 15a:** the body takes an optional `quoteId` (A13; `SaleRequest.quoteId`), and the answer carries `quote` (`{ id, number }` or `null`).

**Revision 21b** (designed 2026-12-11): the body takes an optional `contractId` and each line an optional `contractLineId` (A16, E28); the answer carries `contract` and each line's `contractLine`. Slice 20f's revision (a `payrollPlan` in the answer, a `balance` net of payroll deductions) was removed by V270 slice A3.

**Body:**

- `customerId`; `saleDate`; `branchId`; `costCenterId`, `businessLineId`, `projectId` (each optional).
- `condition` (`CONTADO`, `CREDITO`).
- `receivedIn` (cash only, optional; default `{ "kind": "CASH" }`): `{ "kind": "CASH" }`, from 7d `{ "kind": "CARD" }`, or `{ "kind": "BANK_ACCOUNT", "bankAccountId": "…" }`; since slice 15b stage 3 also `{ "kind": "MIXED", "cashAmount", "cardAmount", "reference" }` (A15, BR-POS-012); since slice 15b stage 2 `CARD` and `BANK_ACCOUNT` also take `reference` (required, 1 to 30, BR-POS-011), answered as the sale's `paymentReference`.
- 7d: `cashTendered` (cents, optional, only with `CASH`; at least the total).
- `discount` (cents, optional, default 0); `currency` (optional, `GTQ` only); `notes` (optional, up to 500).
- `lines` (1 to 50): each `{ productId, description, quantity, unitPrice }`, as E2 says; `unitPrice` optional (A9). The lines are numbered by their order in the array.
- 12d: `discountCosignatureId` (the manual discount's proof) and `lines[n].priceCosignatureId` (a line off its list price), each from UC-AUTH-015.
- 12d, the answer: `discountKind`, `associateRate` (null unless `ASSOCIATE`) and `discountAuthorization` (`{ cosigner { id, name }, reason, authorizedAt }`, or null); each line's `priceAuthorization` likewise.
- Slice 14f stage 3: `kind` (optional, `VENTA` by default, or `ANTICIPO`, A18; an advance's one line is `{ description, amount }`) and `advanceApplications` (optional, A19: 1 to 10 `{ advanceSaleId, amount }`); the answer carries `kind`, `advanceApplied`, `advanceBalance` and `advanceApplications`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "customerId": "0193c1a0-2b00-7a10-8c01-000000000c02", "saleDate": "2026-11-24",
  "branchId": "0193c1a0-2b00-7a10-8c01-000000000b01", "condition": "CREDITO", "discount": 20000,
  "lines": [ { "productId": "0193c1a0-2b00-7a10-8c01-000000000p01", "quantity": 120000, "unitPrice": 5000 },
             { "productId": "0193c1a0-2b00-7a10-8c01-000000000s01", "description": "Noviembre 2026, puesto 3", "quantity": 1000, "unitPrice": 520000 } ] }
```

**Sample Response** `201`, `Location: /api/v1/sales/{id}`, `ETag: "2"`:

- the sale: `number` `VTA-2026-000001`, `status` `EMITIDA`, `felStatus` `CERTIFICADO` with its `fel`, `subtotal` 1120000, `discount` 20000, `total` 1100000, `base` 982143, `vat` 117857, `balance` 1100000, `dueDate` the sale date plus the customer's credit days, `stockDate` today;
- `entry` `{ "number": "VE-2026-000001", "status": "POSTED" }` and `costEntry` `{ "number": "VE-2026-000002" }`;
- its `lines` (discounts 10714 and 9286).

The sale entry: line 1 debits the receivables account 1100000, line 2 credits the sales account 526148, line 3 credits it 455995, line 4 credits the IVA debit account 117857. The cost entry debits `COST_OF_SALES` 312000 and credits `INVENTORY` 312000.

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_SALE` (422, revision 12a-2, built), `SAL_CERTIFIER_NOT_CONFIGURED` (503), `SAL_FEL_ISSUER_INCOMPLETE` (409, 23e), `SAL_CUSTOMER_NOT_ACTIVE` (422), `SAL_CREDIT_NOT_ALLOWED` (422), `SAL_CREDIT_LIMIT_EXCEEDED` (422), `SAL_EXEMPTION_EXPIRED` (422), `SAL_FINAL_CONSUMER_LIMIT` (422), `SAL_SYSTEM_ACCOUNT_MISSING` (422), `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` (422), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `INV_INSUFFICIENT_STOCK` (422), `INV_MOVEMENT_BEFORE_LAST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); 7d: `POS_SESSION_REQUIRED` (409); slice 12a stage 2b: `INV_PRODUCT_KIND_CHANGED` (409); 12d: `SAL_PRICE_COSIGNATURE_REQUIRED` (422), `SAL_COSIGNATURE_INVALID` (422), `SAL_LIST_PRICE_CHANGED` (409), `SAL_ADVANCE_ABOVE_BALANCE` (422, slice 14f), `SAL_ADVANCE_NOT_APPLICABLE` (422, slice 14f).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d, the cash sales in Caja of TC-SAL-003-02 (e2e: the spec opens a session for the accountant first), TC-SAL-003-05, TC-SAL-003-25 and TC-SAL-003-28 are issued with an open cash session of the issuer at the branch, and the e2e specs that sell for cash in Caja do the same; the new cases are UC-POS-003's.

The test cases of the changes this increment makes to built use cases are written here, under the use case that causes them, so the changed use cases keep their built status while 7b-1 is designed (the precedent of UC-PAY-003):

- UC-CLI-001 and UC-CLI-002, the balances: TC-SAL-003-21 and TC-SAL-003-23, whose api tests live in `sales`, the module that implements `CustomerHolds`;
- UC-CLI-008 E5: TC-SAL-003-22;
- UC-PER-003 E7: TC-SAL-003-18, whose test lives in `sales`, the holder;
- UC-INV-003 and UC-INV-007: TC-SAL-003-07, TC-SAL-003-26 (the book's test in `reporting`) and TC-SAL-004-02;
- UC-JRN-003 and UC-JRN-004: TC-SAL-003-03 and TC-SAL-004-07.

The simulated certifier is told what to do per test: succeed (the default), reject, be unreachable, or time out after succeeding.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-003-01 | Issue a credit sale on screen | The seller of the first demo company; a seeded active customer with credit; a product with stock at the branch; an open period | "Nueva factura"; the customer, the branch, a product line and a service line, a discount; "Emitir factura", confirm | The notice "certificada"; the sale's page "Certificada" with the DTE's number, base, IVA and total | The preview showed the receivables, sales and IVA lines before posting; in `finally` the finance manager voids it | e2e |
| TC-SAL-003-02 | Issue a cash sale to the consumer final on screen | The accountant; the consumer final; a product with stock | "Nueva factura" with the default customer; a total below Q2,500.00; "Recibido en" Caja; then a second sale of Q2,500.00 | The first certified; the second refused with the limit's message, nothing issued | The notice of the limit shown on the page; "Crédito" disabled for the consumer final | e2e |
| TC-SAL-003-03 | A credit sale posts its two entries | A customer with credit (limit 5 000 000, 30 days), no own accounts; the system roles named; a product with stock 200 000 at a value of 520 000 | The sample request | `201`, `Location`, `ETag` | `VTA-<year>-000001` for a new company; `EMITIDA`/`CERTIFICADO` with `fel`; `dueDate` + 30; `stockDate` today. The sale entry `VE-<year>-…` `POSTED`, origin `SALES`, `document` `{ SALE, id, MAIN }`, `reference` the VTA number, dated the sale date: the debit 1100000 on `RECEIVABLES`' account, credits 526148 and 455995 on `SALES`', 117857 on `VAT_DEBIT`'s. The cost entry `{ SALE, id, COST }`: debit `COST_OF_SALES` 312000, credit `INVENTORY` 312000. Each line with the branch; `customer_balance` 1100000. UC-JRN-003 answers the entries' `document` `SALE`, and UC-JRN-004 refuses to void either with `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` (`documentType` `SALE`) | api |
| TC-SAL-003-04 | IVA split, discount sharing and rounding | A taxed customer; an exempt one (constancia valid) | Lines of amounts 100, 1 and 99 999 cents with a discount of 50; the same without discount; the same for the exempt customer | `201` each | Discounts shared 0, 0, 50 (round half up of each share, the remainder on the largest line); bases and IVA per the formula on each net; totals their sums; `vatRate` 1200; exempt: bases the nets, IVA 0, no IVA line, the concept's exempt suffix | api |
| TC-SAL-003-05 | Cash sales: Caja and a bank account | A bank account in GTQ with no movements; one in USD (as built: none can exist, `bank_account_currency_ck`; an unknown one instead); an inactive one | `CONTADO` with no `receivedIn`; with the GTQ account; with the USD account; with the inactive one | `201` twice; `400` with `REFERENCE_NOT_ALLOWED`, then `REFERENCE_INACTIVE` on `receivedIn.bankAccountId` | The first debits the `CASH` role's account, the second the bank account's ledger account, and its `has_movements` is now true (UC-TRE-004 then refuses a change of its ledger account, `TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); neither changes `customer_balance`; `dueDate` the sale date; `balance` 0 | api |
| TC-SAL-003-06 | The customer's own accounts and the posting check (BR-CLI-012) | As the owner role: customers naming their own receivables account beside the role's, their own sales account, their IVA debit account the role's own; one naming as IVA debit an account beside the role's; one whose receivables account a bank account holds; one naming a receivables account while the role names none | A sale for each | `201` three times (the credits and the debit on the customer's accounts); `422 SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED` with `field` and `account` three times | Nothing saved and no number taken by a refusal; the cost lines on the roles' accounts | api |
| TC-SAL-003-07 | Stock out, kardex and book (UC-INV-003) | A product with stock at the branch from an `APERTURA` dated last month; a sale dated yesterday with two lines of it and a service line | Issue it | `201` | Two `VENTA` movements dated today (not the sale date), of their quantities, valued at the average cost one after the other (BR-INV-001), `documentType` `SALE`, `documentNumber` the VTA number; the kardex (UC-INV-003) lists them with that kind and number; the lines' `cost` equal the movements' values; no movement for the service; the cost entry dated yesterday | api |
| TC-SAL-003-08 | Insufficient stock | A product with 5 000 at the branch | One line of 6 000; two lines of 3 000 each; at another branch with none | `422 INV_INSUFFICIENT_STOCK` with `product`, `branch`, `available` 5000 and `requested` 6000, three times (`available` 0 at the other branch) | Nothing saved: no sale, entry, movement or number | api |
| TC-SAL-003-09 | Credit checks | Customers: one cash (credit off); one with limit 1 000 000 and balance 900 000; the consumer final | `CREDITO` for the cash customer and for the consumer final; (T-AR) also for an `EMPLEADO` and for an associate (`SOCIO`) on cash; 100 000 and 100 001 for the second | `422 SAL_CREDIT_NOT_ALLOWED` twice; `201`; `422 SAL_CREDIT_LIMIT_EXCEEDED` with `limit` 1000000, `balance` 1000000, `total` 100001 | A pending sale counts: with the certifier unreachable, a sale of 100 000 stays `PENDIENTE` and the next of 1 is refused | api |
| TC-SAL-003-10 | Customer not active | Customers `PENDIENTE_VALIDACION`, `INACTIVO`, `BLOQUEADO`; a random id | A sale for each | `422 SAL_CUSTOMER_NOT_ACTIVE` with `customer` and `status` three times; `400` with `REFERENCE_NOT_FOUND` on `customerId` | Nothing saved | api |
| TC-SAL-003-11 | Exemption ended | An exempt customer whose validity is yesterday; one valid until the sale date | A sale dated today for each; a sale dated yesterday for the first | `422 SAL_EXEMPTION_EXPIRED` with `validUntil`; `201`; `201` (valid on its date) | | api |
| TC-SAL-003-12 | Consumer-final limit (BR-TAX-004) | The consumer final | Totals 249 999, 250 000 and 250 001 cents (after a discount, for the second) | `201`; `422 SAL_FINAL_CONSUMER_LIMIT` with `limit` 250000 and `total` twice | The same totals to a customer with a NIT: `201` | api |
| TC-SAL-003-13 | Invalid body and dates | The test clock at 2026-11-24; a product whose only tier is `{0, 0}` | No lines; 51 lines; a line without product or quantity; `quantity` 0; `unitPrice` 0; a line of that product without `unitPrice`; `discount` above the subtotal; `saleDate` tomorrow; `saleDate` 2025-12-31; `saleDate` the tolerance plus one day back; `receivedIn` on credit; `currency` `USD`; `"felStatus": "CERTIFICADO"`; an unknown field | `400 VALIDATION_FAILED` for each | The field codes of E2 on the paths named there (`params.max` on `discount` the subtotal; `params.min` on `saleDate` the later of 2026-01-01 and today less the tolerance); every error in one answer; nothing saved | api |
| TC-SAL-003-14 | References | An inactive branch, product, cost centre; a random product id | A sale naming each | `400` with `REFERENCE_INACTIVE` on each field; `REFERENCE_NOT_FOUND` | Nothing saved | api |
| TC-SAL-003-15 | The posting is refused | A closed period; a month with no period; the `SALES` role without an account; `COST_OF_SALES` without one (with a product line); a service-only sale while `COST_OF_SALES` has none; a sales account that requires a project | A sale for each | `409 JRN_PERIOD_CLOSED`; `409 JRN_PERIOD_MISSING`; `422 SAL_SYSTEM_ACCOUNT_MISSING` with `role` `SALES`, then `COST_OF_SALES`; `201` (a service needs no cost role); `422 JRN_LINE_DIMENSION_REQUIRED` with the line | No sale, entry, movement, number or certifier call by a refusal (the next sale takes the number the refused one would have) | api |
| TC-SAL-003-16 | Rejected: the system voids it (A2) | The simulated certifier set to reject with `"2.1.4"`; a credit sale with a product line | Issue it | `201` with `ANULADA`/`RECHAZADO`, `fel.rejectCode` `2.1.4` | Both entries `VOIDED` with `RV` reversals dated the sale date; an `ANULACION_VENTA` per `VENTA`, dated today, of its quantity and value; the stock and its value as before; `customer_balance` back; `audit_event` `sale.reject` WARNING with the code, actor the issuer; no `sale.void` permission needed; the VTA number kept | api |
| TC-SAL-003-17 | Unreachable, then the worker certifies (A1) | The simulated certifier unreachable | Issue a sale; then set the certifier to succeed and run `SaleFelWorker` once | `201` with `PENDIENTE`; after the run `CERTIFICADO` | The outbox row `UNREACHABLE` with a next attempt, then done; `audit_event` `sale.certify` with actor type `system`; the worker reached the sale's tenant only through its own transaction; the list's `felStatus=PENDIENTE` empty after | api |
| TC-SAL-003-18 | A period with a pending sale cannot be closed (UC-PER-003 E7, BR-PER-005) | The certifier unreachable; a sale dated in October left `PENDIENTE` | Close October (UC-PER-003); certify it through the worker; close again | `409 PER_DOCUMENTS_PENDING` with `holder` `SALE` and `count` 1; then `200` | The period unchanged and no `period.close` event by the refusal; a sale rejected while pending was reversed in its own open period (TC-SAL-003-16 in October) | api |
| TC-SAL-003-19 | Timeout after success: resolved by `find` (A3) | The simulated certifier set to time out after succeeding | Issue a sale; run the worker | `201` with `PENDIENTE`; then `CERTIFICADO` with the DTE the certifier holds | The simulator counted one `certify` and one `find`; one DTE for the sale | api |
| TC-SAL-003-20 | Production fails closed (BR-INT-006) | A context with `bba.fel.certifier` unset; a second context with `simulated` under the `prod` profile | Issue a sale in the first; start the second | `503 SAL_CERTIFIER_NOT_CONFIGURED`, nothing saved, no number taken; the second refuses to start | The simulated certifier is never used in production | api |
| TC-SAL-003-21 | Customer balances on the list and the page (UC-CLI-001 A3, UC-CLI-002 A3) | Credit sales of Q 11,000.00 and Q 1,000.00 to customer C, one cash sale to C, one credit sale voided; a reader with `customer.read` and `sale.read`, and one with `customer.read` only | `GET /customers`; `GET /customers/{C}`; as the second reader | `200`; C's `receivablesBalance` 1200000, `receivablesTotal` the company's sum; then every `receivablesBalance` and `receivablesTotal` present and `null` | The figures equal `customer_balance`'s rows; another tenant's sales in no figure | api |
| TC-SAL-003-22 | A customer with a balance cannot be stopped (UC-CLI-008 E5) | A customer with one credit sale of 1 100 000 | The commercial manager deactivates it, then blocks it; the sale is voided; deactivates it again; then, for another customer, a credit sale and a deactivation at once | `409 CLI_HAS_BALANCE` with `params.balance` 1100000 twice; after the void `200` `INACTIVO`; at once: either the sale and then `409 CLI_HAS_BALANCE`, or the deactivation and then `422 SAL_CUSTOMER_NOT_ACTIVE` | No `audit_event` for the refusals; the answer comes through `partners.api.CustomerHolds`; no deadlock (the sale locks the customer before inserting the sale) | api |
| TC-SAL-003-23 | Customer balance and "Facturar" on screen (UC-CLI-001, UC-CLI-002) | Seeded demo customers and a credit sale the spec issues; the administrator | Open "Clientes"; open the customer; press "Facturar" | The tile "Cartera abierta" and the column "Saldo"; on the page "Saldo CxC", "Disponible" and its latest sales; the issue page with the customer chosen | "Facturar" not shown on an inactive customer or to the auditor | e2e |
| TC-SAL-003-24 | The database keeps the sale, its entries, its stock and its balance together | An issued credit sale with a product line, and one rejected | As the owner role, each of these is refused at commit or at once:<br>- a sale whose totals differ from its lines', a line breaking the IVA formula or with IVA on an exempt sale, a line discount above its amount;<br>- a sale whose entry does not exist, names another document, or is `VOIDED` while the sale is `EMITIDA`; a cost entry missing while a line has a cost; the entry voided alone by SQL; an entry inserted naming the sale;<br>- `PENDIENTE` → `ANULADO`; `CERTIFICADO` → `ANULADA` without `ANULADO`; any change of an `ANULADA` sale; a change of the total, the customer or a line; a delete;<br>- a `VENTA` of another quantity, date or value; a second one; an `ANULACION_VENTA` for a live sale or of another value;<br>- a `PENDIENTE` sale without an open `CERTIFY` row;<br>- an update of `customer_balance` by the application role | The database refuses each | The deferred checks (the sale's, the journal's, the stock's, the outbox's) and the guard name the failure; no update or delete grant on `sale_line` | api |
| TC-SAL-003-25 | Idempotent replay, audit, tenant isolation and no permission | A customer, a product and a bank account of tenant A; the auditor (`sale.read` only); the finance manager (no `sale.create`) | The same key and body twice; the same key with another body; no key. As a user of B naming A's customer, product and bank account. As each of the two. One sale's audit events | The stored `201` twice (the second `PENDIENTE` as committed, A5); `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key`; `400` with `REFERENCE_NOT_FOUND` on each field; `403 AUTH_FORBIDDEN` with `sale.create` twice | One sale, its entries, its movements and one `VTA` number; the simulator counted one `certify`; `sale.issue` INFO with the fields of the postconditions (no line array) and `sale.certify` with the DTE's data; nothing saved in either tenant by a refusal | api |
| TC-SAL-003-26 | The inventory book counts sales at their stock date (UC-INV-007) | A product with stock from an `APERTURA` last month; a sale dated yesterday, issued today; then voided | `GET /inventory-book` at yesterday and at today, before and after the void | `200` each | Before: at yesterday the old balance, at today the stock less the sale at its cost; after the void, at today the old balance again | api |
| TC-SAL-003-27 | The customer's counter matches its sales (C-005) | Three customers | Issue six credit sales across them (two at once on one customer), two cash sales, void two credit sales, let one be rejected | Each `201` or `200` | `customer_balance` of each equals the sum of its live credit sales after each step; `customer_balance_drift()` returns nothing; the two concurrent sales serialised on the customer's lock | api |
| TC-SAL-003-28 | A cash sale on a bank account needs `bank.read` (E17) | The seller (`sale.create`, no `bank.read`); a bank account in GTQ with no movements; the accountant of the test with `bank.read` | A cash sale "Caja" as the seller; the same with `receivedIn` the bank account as the seller; then as the accountant | `201`; `403 AUTH_FORBIDDEN` with `params.permission` `bank.read`; `201` | The refusal takes no `VTA` number and leaves the account's `has_movements` false | api |
| TC-SAL-003-29 | The page proposes the sales account's dimensions (2026-11-25) | The demo's consumer final, with no dimensions of its own; the `SALES` role's account `411010101` with default cost centre 02 Ventas and business line 05 Abarrotes (seeds); the accountant (`account.read`) | Open "Nueva factura" | The consumer final chosen; "Centro de costo" Ventas and "Línea de negocio" Abarrotes proposed | A customer's own default wins over the account's, and an inactive or unoffered value is not proposed (`sale-rules.spec.ts`, `proposedDimensions`) | e2e |
| TC-SAL-003-30 | A service becomes a good while the sale is issued (E19, slice 12a stage 2b) | A service without history; as the owner role, its change to `PRODUCTO` held uncommitted | Issue a credit sale with a line of it; commit the change once the sale waits for the product (`Products.shareServices`) | `409 INV_PRODUCT_KIND_CHANGED` with `params.product` its code; issued again, `422 INV_INSUFFICIENT_STOCK` (now a good with no stock) | Not `500` (without the share the sale's line would reach `sale_lines_agree` at commit); nothing saved | api |
| TC-SAL-003-31 | A sale posts each line on its item's accounts, with the item's business line (revision 12b) | A class naming sales 411010101, cost 511010201 and BL1; A on a family under it naming nothing (fixed on the role's 113010201 by its opening), B with its own 113020101 (fixed so), the service S in it | A credit sale of A, B and S with the business line BL2; a sale of A and S to a customer naming 411010202; the class's business line deactivated, a sale of A with BL2; the `COST_OF_SALES` role's account taken away, a sale of B, then of A | Credits 411010101 (BL1), 411010201 (BL2), 411010101 (BL1); the cost entry 511010201 / 113010201 (BL1), then 511010101 / 113020101 (BL2), one pair per line; the customer's 411010202 on both lines; every line of both entries with BL2 (only an active default is carried, BR-DIM-002); `422 SAL_SYSTEM_ACCOUNT_MISSING`; `201` | The debit of the total and the IVA carry BL2 | api |
| TC-SAL-003-32 | The database proves each cost credit on its product's fixed inventory account (revision 12b) | An issued sale of a service and a good | `sale_line_inventory_agrees` on line 2; as the owner, the good's account changed with its guard disabled, then the check; the check on line 1 | Passes; refused naming BR-SAL-015 (rolled back); passes (a service line is not checked) | The check runs at commit for every line inserted from 12b on (`sale_line_inventory_tg`) | api |
| TC-SAL-003-33 | A product not for sale (revision 12a-2, stage 2; E20; in `integrations`) | A good and a service each turned off; a good for sale | A sale naming the good for sale on line 1 and the good turned off on line 2; one naming the service; the good turned off between the read and `saleOut`'s lock; a counter sale naming it | `422 INV_PRODUCT_NOT_FOR_SALE` with `params.lineNo` 2; the same for the service; the same from step 10; the same at the counter | Nothing saved, no number kept, no stock out | api |
| TC-SAL-003-34 | A price off the list or a manual discount needs a co-signature (12d, E21, E2; in `integrations`) | Goods at 5 000, a service at 520 000; the supervisor holds `price_override.approve` | A line at 4 000 after one at list; a service at 530 000; a discount of 100; then a proof on a line at list, on a line with no `unitPrice`, and on a sale with no discount | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `lineNo` 2 and `listPrice` 5000; with the service's list price; with `field` `discount`; `400` with `NOT_ALLOWED_VALUE` on `lines[0].priceCosignatureId` twice and on `discountCosignatureId` | Nothing saved; the proof still unused | api |
| TC-SAL-003-35 | Lines off the list and a discount, each co-signed (12d; with TC-SAL-002-06 and TC-SAL-013-01) | Proofs for a good at 6 000 (up), the service at 500 000 (down) and a discount of 2 000 | Issue the sale; read it; list the price changes | `201` with `discountKind` `MANUAL`; the page's two `priceAuthorization` and the `discountAuthorization` with the supervisor, the reason and the time | Each proof used by this sale for its line (0 the discount); `sale.issue` with `discountKind` and `cosignedLines` 2 | api |
| TC-SAL-003-36 | A proof used, for other values, of another user, after the list price moved, rolled back, expired (12d, E22, E23) | A proof for 1 unit at 6 000 to the credit customer | Use it twice; for 2 units; for another customer; a discount's proof on a line; the seller's own proof and a random id; the tier changed to 5 500; a sale refused for stock after using its proof, then issued with it; a proof 5 minutes old | `422 SAL_COSIGNATURE_INVALID` `USED`; `MISMATCH` twice; refused; `400 REFERENCE_NOT_FOUND` twice; `409 SAL_LIST_PRICE_CHANGED` with `listPrice` 5500; `422 INV_INSUFFICIENT_STOCK` then `201`; `EXPIRED` | Only the two good sales saved | api |
| TC-SAL-003-37 | The sale's purposes (12d; UC-AUTH-015 with `PRICE_OVERRIDE` and `SALE_DISCOUNT`) | The supervisor; a clerk with `sale.read` only | A price at list; unknown branch, customer, product; a discount equal to the subtotal; asked by the finance manager (no `sale.create`); co-signed by the clerk | `201` with the bound `listPrice`; `400` with `NOT_ALLOWED_VALUE` on `subject.unitPrice` (`listPrice`), `REFERENCE_NOT_FOUND` thrice, `OUT_OF_RANGE` on `subject.discount`; `403`; `422 AUTH_COSIGN_REFUSED` | One proof only | api |
| TC-SAL-003-38 | The segment discount at the till (12d, A12; T-PRICE stage 5) | A SOCIO; the issuer's open cash session | A cash sale of 10 010 in Caja; the rate set to 1 000; a manual discount on it; a cash sale to the consumer final | `SEGMENT` for `SOCIO` at 500 with discount 501 and total 9 509, no authorisation; at 1 000 discount 1 001; `400` with `NOT_ALLOWED_VALUE` on `discount`; `NONE` | The kind, segment and rate stored; `sale.issue` with `discountKind`, `discountSegment` | api |
| TC-SAL-003-39 | The database keeps each price and discount with its co-signature (12d) | A sale with a co-signed service line; as the owner, copies of it with the header's and the lines' checks off | A copy without the proof; with the same proof; with an unused one; kind `MANUAL` without a proof; `ASSOCIATE` without a session; a null kind with a rate; a proof on a line at list; the application role resetting a proof | Each refused: the guard names the co-signature, the unique index, the check | `sale_cosignature_tg`, `sale_discount_shape_ck`, `sale_line_price_cosignature_ck` | api |
| TC-SAL-003-40 | A price off the list with the supervisor on screen (12d) | The seller; AB-010 with its own price Q38.00 at 0101 (seeds); the commercial manager as supervisor | "Nueva factura" on credit at 0101: AB-010 proposes Q38.00; the price typed Q36.00; "Emitir factura" | "Precio de lista Q 38.00: requiere autorización del supervisor" under the line; the modal "Autorización del supervisor" with the line's summary; once signed, the confirmation and `201`; the sale's page shows the list price and "Autorizado por" with the reason | The password field is empty once sent; voided in `finally` | e2e |
| TC-SAL-003-41 | The counter: the associate discount and a price with the supervisor (12d, A11, A12) | The seeded cashier's open session at 0101; the associate Distribuidora El Quetzal; AB-010 at Q38.00 | Add AB-010 for the associate: "Ahorro socio (5 %)" − Q1.90, total Q36.10; "Cambiar precio" with the supervisor to Q35.00; pay by card | The line at Q35.00 with "Autorizado por"; `201` with `discountKind` `SEGMENT` and `discount` 175 | Voided in `finally`; the session closed balanced | e2e |
| TC-SAL-003-42 | From a quote (A13) | An open quote of the credit customer | A sale with `quoteId`; `GET /sales?quoteId=` | `201` | The sale's `quote` with the quote's id and number; the quote `CONVERTIDA`; `sale.issue` audited with `quoteId`; the filter answers the sale | api |
| TC-SAL-003-43 | Converted twice (E24) | A quote converted | A second sale with the same `quoteId` | `409 SAL_QUOTE_STATUS_INVALID` with the first sale's number | One sale | api |
| TC-SAL-003-44 | Another customer (E25) | A customer's quote; a prospect's | A sale for another customer from each | `422 SAL_QUOTE_CUSTOMER_MISMATCH`; `201` | The prospect's quote converted | api |
| TC-SAL-003-45 | A rejection frees the quote (A13) | An open quote; the certifier rejecting | A sale from it | `201`, `ANULADA` / `RECHAZADO` | The quote `ABIERTA` | api |
| TC-SAL-003-46 | Cancelled or unknown (E24) | A cancelled quote | A sale from it; one with an unknown `quoteId` | `409 SAL_QUOTE_STATUS_INVALID`; `400` `quoteId` `REFERENCE_NOT_FOUND` | No sale, no number | api |
| TC-SAL-003-47 | An expired quote converts (A13) | A quote dated 20 days ago, valid 15 | A sale from it | `201` | The quote `VENCIDA` before, `CONVERTIDA` after | api |
| TC-SAL-003-48 | A conversion at the list price (A13, BR-SAL-023) | A quote of 2 units of the good at its list price 5 000, no discount | A sale from it at 5 000, no discount, no proof | `201` with `quote` and `discountKind` `NONE` | No `priceAuthorization`; no co-signature exists; the quote `CONVERTIDA` | api |
| TC-SAL-003-49 | A quoted price off the list (A13, E21) | A quote of 2 units of the good at 4 500 (list 5 000) | A sale from it at 4 500 without a proof; then with the supervisor's proof for that line | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `lineNo` 1 and `listPrice` 5000; then `201` naming the quote | No sale and the quote `ABIERTA` after the refusal; the proof used by the sale for line 1; the line's `listPrice` 5000, `unitPrice` 4500 and its `priceAuthorization`; the quote `CONVERTIDA` | api |
| TC-SAL-003-50 | The list price moved since the quote (A13, E21) | A quote of the good at its list price 5 000; the tier then raised to 5 500 | A sale from it at the quoted 5 000 without a proof; then with one | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `listPrice` 5500; `201` | The quote keeps 5 000 as its line's list price; the proof used for line 1 | api |
| TC-SAL-003-51 | The quote's discount (A13, E21) | A quote with a discount of 1 000 on a subtotal of 10 000 | A sale from it with the discount without a proof; then with the supervisor's `SALE_DISCOUNT` proof | `422 SAL_PRICE_COSIGNATURE_REQUIRED` with `field` `discount`; `201` with `discountKind` `MANUAL` | The proof used for line 0 | api |
| TC-SAL-003-52 | A converted line off the list on screen (A13, 12d) | The seller; a quote the spec creates at 0101 for the seeded credit customer with AB-010 at Q36.00 (its list price Q38.00 at 0101, seeds); the commercial manager as supervisor | "Convertir a venta" on the quote; "Emitir factura" | The line at Q36.00 with "Precio de lista Q 38.00: requiere autorización del supervisor"; the modal "Autorización del supervisor" with the line's summary; once signed, the confirmation and `201`; the sale's page links the quote and shows "Autorizado por" | The sale voided and the quote cancelled in `finally` | e2e |
| TC-SAL-003-53 | The receiver's identification kind (T-AR stage 2, BR-CLI-002) | A credit customer of type `PERSONA` identified by the CUI `0101234567890`; a credit company on a NIT; the consumer final | A credit sale to each of the first two; a cash sale to the consumer final | `201` three times | `receiver` `{ nit: "0101234567890", idKind: "CUI" }`, `idKind` `NIT`, and `CF` with `nit` `CF`; the certifier got the kind and the identification; the list's item carries it; `sale.issue` names `receiverIdKind` | api |
| TC-SAL-003-54 | The backfill of the receiver's kind (`V20261209001600__sal_sale_receiver_id_kind`) | A scratch database migrated to the version before, with a consumer final's sale and a sale on a NIT in one company and a consumer final's sale in another | The migration; then inserts of a CUI starting with 0, a NIT, a CUI as a NIT, a CUI of 9 digits, CF as a NIT, a NIT as CF, another kind, no kind | `CF` and `NIT`, versions untouched; FORCE, `sale_guard_tg` and `sale_check_tg` restored; the first two inserted, the next five `23514` on `sale_receiver_nit_ck`, the last `23502`; another company's consumer final's sale `CF` too | | api |
| TC-SAL-003-55 | The counter: an associate buys on credit (T-AR, A4) | The cashier with an open session; the seeded associate *Lucía Morales Ejemplo* on credit (seed 110) | "Punto de venta": with the consumer final, open "¿Cómo paga el cliente?"; then pick the associate, "Crédito", "Emitir factura" | `201` | No "Crédito" for the consumer final; for the associate the note and "Ahorro socio"; the sale `CREDITO`, counted in the cashier's session (no cash or card figure moves), with the SOCIO's discount, its balance its total less the discount | e2e |
| TC-SAL-003-56 | The list price moved while the ticket was open (A11 step 4, N-18) | The seeded cashier with a session at 0101; AB-002 twice in the ticket at its tier price Q5.00 (total Q10.00); then the finance manager sets AB-002's price at 0101 to Q6.00 | "Emitir factura" in cash; then "Emitir factura" again and "Cobrar nuevo total" | The refusal (`422 SAL_PRICE_COSIGNATURE_REQUIRED`) shows "El precio de lista cambió. Revise el nuevo total antes de cobrar." with Q 10.00 and Q 12.00, the total Q 12.00; the second click asks "¿Cobrar el nuevo total?"; once confirmed, `201` | The sale voided, the branch price removed and the session closed in `finally` | e2e |
| TC-SAL-003-57 | A line credits its node's sales account for the sale's branch (T-PRICE stage 4, R-21 b) | A class naming 411010101 and, for the sale's branch, 411010206; a service on a family under it naming nothing; a customer with its own sales account | A sale of the service to that customer; then the family names 411010101 and the service is sold again | The credit on 411010206 (before the class's own and the customer's own); then on 411010101 (the nearest node first) | BR-SAL-014, BR-INV-015 | api |
| TC-SAL-003-58 | A SOCIO's credit sale is counted in the cashier's session and takes the discount (T-PRICE stage 5) | A SOCIO on credit; the issuer's open session | A credit sale of 10 010; the SOCIO's rate set to 0 and another sale; a certified one voided by another person | `SEGMENT` with discount 501 and total 9 509; the sale names the session, `received_in` null, the customer's balance 9 509; the session's `cashSales` and `cardSales` 0 and its sale listed as `CREDIT`; `NONE` at rate 0, still in the session; the void `200` | The customer's balance agrees with its sales | api |
| TC-SAL-003-59 | A SOCIO's credit sale without its issuer's open session (T-PRICE stage 5) | A SOCIO on credit; no open session; a user without `cash.operate` | The credit sale; the same by the user without `cash.operate`; a credit sale to an institutional customer | `409` with `POS_SESSION_REQUIRED`, nothing saved; `403` `AUTH_FORBIDDEN` with `cash.operate`; `201` | None | api |
| TC-SAL-003-60 | The EMPLEADO's and the INSTITUCIONAL's discounts (T-PRICE stage 5) | Rates 5 %, 15 % and 20 %; an EMPLEADO; an institutional customer | A cash sale of 10 000 to the employee; the same on a bank account; credit, Caja and a manual discount for the institutional customer | `SEGMENT` for `EMPLEADO` at 1 500 with discount 1 500; `NONE` on the bank account; `SEGMENT` for `INSTITUCIONAL` at 2 000 with discount 2 000 on credit with no session and in Caja; `400` `NOT_ALLOWED_VALUE` on `discount` | None | api |
| TC-SAL-003-61 | A rate of 0 and the database's check of the segment discount (T-PRICE stage 5) | All rates 0; a certified sale to an institutional customer; copies of it as the owner | The sale at rate 0; copies with another customer's segment, without the rate, with a wrong discount, with `NONE` and a segment, with a rate above 5 000 | `NONE`; each copy refused by the trigger or `sale_discount_shape_ck` or `sale_segment_rate_ck` | The co-signature check still passes | api |
| TC-SAL-003-62 | A sale of an asset posts its revenue and its disposal (slice 19c, A14) | An asset authorised at Q7,000.00, depreciated for June | A credit sale at Q8,000.00 | `201` `assetSale` true, base 714286, IVA 85714, goods; the line has `fixedAsset` and no `product`; entry `VE` debits the receivable and credits `ASSET_SALE_REVENUE` with the asset's dimensions and the IVA | The asset `VENDIDO`, its movement `APLICADO` with the sale's id, line and number; no stock movement; `sale.issue` with `assetSale` | api |
| TC-SAL-003-63 | An asset sale is exempt from the segment rules (A14) | Segment rates 5 % and 8 %; a SOCIO and an INSTITUCIONAL customer; a seller with no cash session | A credit sale of an asset to each | `201`, `discountKind` `NONE`, discount 0, no cash session, total as asked | No `cash_session` row; both sales `asset_sale` | api |
| TC-SAL-003-64 | The body of an asset sale (A14, step 2) | An asset | Each fault of step 2, alone | `400 VALIDATION_FAILED` with the field's code | No sale written | api |
| TC-SAL-003-65 | An asset sale received on a bank account (A14) | A bank account | `CONTADO` with `receivedIn` `BANK_ACCOUNT` | `201`; the entry debits the bank account's ledger account | `cash_session_id` null | api |
| TC-SAL-003-66 | An asset the sale cannot use (E26) | An asset with no authorisation, one at Q7,000.00, a sold one | The sale at Q9,000.00, at Q6,999.99, with an unknown and a repeated asset, again after it sold | `409 AST_SALE_NOT_AUTHORIZED` (`NONE`, then `PRICE` with the minimum); `400` `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`; `409 AST_ASSET_STATUS_INVALID` | No sale, no number used, the authorisation still `APROBADO` | api |
| TC-SAL-003-67 | The sale's date against the authorisation (E26) | An authorisation approved on 15/06/2026 | A sale dated 14/06, 16/06, and, on 03/08, dated 31/07 | `409 AST_SALE_NOT_AUTHORIZED`; `400 OUT_OF_RANGE` on `saleDate`; `409 AST_SALE_NOT_AUTHORIZED` (a lapsed authorisation is not used back-dated) | No sale | api |
| TC-SAL-003-68 | The database keeps the asset sale exempt and in step with its movement, whoever writes | A certified asset sale; the owner role with a guard disabled | Each change of the sale's discount, cash, quote, received-in; of the line's quantity, list price, cost, product, code; of the movement's price, the sale's stock date; a second movement | Each refused by its constraint or agreement check | `sale_asset_sale_ck`, `sale_line_asset_ck`, `sale_line_asset_code_ck`, `fixed_asset_sale_agrees`, `fixed_asset_sale_lines_agree` | api |
| TC-SAL-003-70 | The payment reference (BR-POS-011; slice 15b stage 2) | The accountant with an open session and `bank.read` | A card sale with no reference, `null`, blank, 31 characters, `VOU_1`, a line break, a number; a bank sale with none; a Caja sale with one; then a card sale with " VOU 4471/88 ", a bank sale with `TRF-2026-11-001`, a Caja sale; as the owner role a card sale copied with no reference, a Caja sale with one, a reference with `_`, a reference changed | `400` on `receivedIn.reference`: `REQUIRED` three times, `TOO_LONG` (`max` 30), `INVALID_FORMAT` three times, `REQUIRED`, `NOT_ALLOWED_VALUE`; `201` with `paymentReference` `VOU 4471/88`, `TRF-2026-11-001`, `null`; the database refuses each (`BR-POS-011`, `sale_payment_reference_ck`, `sale_guard`) | The refusals take no `VTA` number; `sale.issue`'s event carries the reference | api |
| TC-SAL-003-71 | A mixed sale: its entry and the session's figures (BR-POS-012, A15) | The accountant with an open session; `CARD_RECEIVABLES` set | A cash sale of Q100.00 with `MIXED` 60.00 and 40.00 and a reference; then its void; another of 25.00 and 75.00, the session closed, then its void | `201`: `receivedIn` `MIXED` with both parts, `paymentReference`, the session; line 1 debits 60.00 on `CASH`'s account, line 2 40.00 on `CARD_RECEIVABLES`'s with "Cobro tarjeta pendiente de liquidación"; the session's cash sales and expected cash 60.00, card sales 40.00, its sales list both parts; after the void 0 and 0; the closed session keeps 25.00 and 75.00 and marks the late void | `sale.issue`'s event carries `MIXED` and the parts | api |
| TC-SAL-003-72 | A mixed sale's refusals (BR-POS-012, E2, E27, E10, E18) | As above | A part of 0 each way; no parts; a part as text; no reference; a zero part with no reference; a bank account; parts with `CASH` and `CARD`; `cashTendered`; parts off by a cent each way; the card role cleared; a seller without `cash.operate` | `400` with each field error (both at once where two); `422 SAL_MIXED_SUM_MISMATCH` with `total`, `cashAmount`, `cardAmount`; `422 SAL_SYSTEM_ACCOUNT_MISSING` (`CARD_RECEIVABLES`); `403` (`cash.operate`) | No `VTA` number is taken | api |
| TC-SAL-003-73 | A SOCIO's mixed sale takes its segment discount (BR-POS-012, BR-SAL-024) | A SOCIO at 5 % | Q100.10 with parts adding up to the list total, then to the discounted total | `422 SAL_MIXED_SUM_MISMATCH` with `total` 9 509; then `201` with discount 501, total 9 509, in the session | | api |
| TC-SAL-003-74 | The database keeps a mixed sale's shape, whoever writes (BR-POS-012) | A mixed and a Caja sale | As the owner role: a mixed sale copied with parts off the total, with a part of 0, a Caja sale with parts, a mixed sale with no reference, a mixed sale on the Caja sale's entry, a copy of the mixed sale with an entry of its own whose lines 1 and 2 swap the cash and card debits, the parts changed | Each refused (`sale_mixed_payment_ck`, `BR-POS-011`, the card part's role at the insert, `sale_entry_agrees` at the commit, `sale_guard`); the same copy with its entry's debits as posted is accepted | | api |
| TC-SAL-003-75 | "Mixto" at the counter (BR-POS-012, A15; slice 15b stage 3) | The seeded cashier with a session at 0101 | Twice AB-002 (Q10.00), "Mixto", the reference, issue with no cash; then Q6.00 in cash | Refused on the page ("Escriba un monto en efectivo mayor que cero y menor que el total; la tarjeta cubre el resto."); then "Tarjeta" Q 4.00 shown, issued, the expected cash Q 6.00; the sale `MIXED` 600 and 400 with its reference, the session's cash sales 600 and card sales 400; the sale's page shows both parts | Voided afterwards; the session closed balanced | e2e |
| TC-SAL-003-76 | "Revisar precio" from the counter (A11 step 5, G-43) | The administrator (every code) with a session at 0101; the seeded cashier with one too | AB-002 in the ticket; "Revisar precio"; then the cashier's counter | A new tab on "Fijación de precios" at 0101, filtered by AB-002, with "Fijar precio" of AB-002 open; the ticket unchanged; the cashier (no `sale_price.update`) sees no "Revisar precio" | Both sessions closed balanced; nothing is saved | e2e |
| TC-SAL-003-77 | An advance with its own invoice (A18, BR-SAL-033) | `CUSTOMER_ADVANCES` set; a credit customer; a SOCIO at 5 % | An advance of Q112.00 in Caja; one to the SOCIO | `201`, certified | `kind` `ANTICIPO`, base Q100.00 as a service, IVA Q12.00, `advanceBalance` Q112.00; the entry Dr cash, Cr the role's account Q100.00, Cr IVA; no stock, no cost entry, no receivable; the audit's `kind`; the SOCIO's at face, no discount | api |
| TC-SAL-003-78 | A sale applies an advance (A19, BR-SAL-034, UC-SAL-004 E19) | An advance of Q112.00 | A credit sale of Q224.00 applying Q112.00; the advance's void; the sale's void; the advance's void again | `201`; `409 SAL_ADVANCE_APPLIED`; `200`; `200` | The sale's total Q112.00, base Q100.00, line `advanceShare` Q112.00; the entry Dr receivables Q112.00, Dr the role Q100.00, Cr sales Q200.00, Cr IVA Q12.00, total Q212.00; the receivable Q112.00; the advance's balance 0 then Q112.00 again; `params.sales` the sale's number; no drift | api |
| TC-SAL-003-79 | Partial applications (A19, E29) | An advance of Q112.00 | Q50.00 applied; Q62.01; Q62.00; then a two-line sale applying a second advance whole | `201`; `422 SAL_ADVANCE_ABOVE_BALANCE`; `201`; `201` | Bases Q44.64 and Q55.36 (the last takes what is left), IVA Q5.36 and Q6.64; `available` Q62.00 with `line` 1; the shares Q74.67 and Q37.33 | api |
| TC-SAL-003-80 | The refusals (E2, E3, E10, E30) | An advance; another customer; a pending advance | Each wrong body of A18 and A19; a sale or an unknown id applied; the full total applied; an advance applying one; another customer's; an earlier sale; a pending advance; the role cleared | `400` with the field codes; `422` with `reason` `ADVANCE_SALE`, `OTHER_CUSTOMER`, `LATER_DATE`, `NOT_CERTIFIED`; `422 SAL_SYSTEM_ACCOUNT_MISSING` | Only three sales issued; the balance unchanged | api |
| TC-SAL-003-81 | The database keeps an advance, its applications and their entries (BR-SAL-033, BR-SAL-034) | An advance, a sale applying part of it, a mixed sale applying part of it, a plain sale, another customer's advance, a quote | As the owner role, copies of the advance and the sales breaking each check and raise of `V20261212035600` (the kinds, amounts, split, totals, lines, the advance's asset, discount and quote arms, the role's line, the entry's applied base both ways and total and a mixed sale's line 3, the application's checks, guard and truncate, the applications' numbering, sums and customer, a pending cancellation and a void of an applied advance, two copies above its total); the arms other checks reach first are named in the test | Each refused, naming its check | An exact copy passes to its deferred checks; the advance unchanged; the application role cannot update or delete an application | api |
| TC-SAL-003-82 | A mixed sale applies an advance (A15, A19; BR-SAL-034) | An advance; the roles of the cash, the card and the advances | A cash sale of the advance's customer paid part in cash and part by card, applying the whole advance | `201` | Lines 1 and 2 the cash and the card, line 3 the advances' base, then the sales and the balance's IVA; the advance used up; no drift | api |
| TC-SAL-003-85 | The issuer of the DTE (slice 23e; E31, BR-INT-013) | A company with a profile and a branch with an active establishment, a branch with none, a company with no profile; the simulated certifier, and a stand-in with `real` true | Issue a sale at each branch under each certifier | With the real stand-in: `409 SAL_FEL_ISSUER_INCOMPLETE` with `missing` `ESTABLISHMENT` or `ISSUER` and nothing saved; with the simulated one `201` in both; a complete issuer: `201` and the document the certifier gets names the company's NIT, legal name and address and the establishment's code, as recorded | The sale's snapshot columns equal the profile's and the establishment's at the issue; a later change of the profile does not change the document built for the retry; as the owner, the snapshot groups all or none (`sale_issuer_snapshot_ck`, `sale_establishment_snapshot_ck`) and no change of a recorded column passes `sale_guard` | api |
| TC-SAL-003-86 | A real certifier that is not built (slice 23e) | `bba.fel.certifier=infile`, any profile | Start the application context | It refuses to start with a message naming the missing mapping (a-11); the table `fel_certifier_setting` exists, empty, readable and not writable by the application role | Only a reference to the secret store is ever kept, never the credentials | api |
| TC-SAL-003-69 | An authorisation requested, approved and invoiced on screen (slice 19c, A14; with TC-AST-011-16) | An asset of the spec's own; the accountant and the finance manager | Request at Q4,500.00; the page "Factura de activos fijos" with no authorisation in force; approve; the customer, the branch, the asset (the price starts at Q4,500.00), Q4,000.00 then Q5,000.00; "Emitir factura de activos", confirm | "No hay activos con una autorización de venta vigente"; "El precio no puede ser menor que el autorizado"; the sale's page shows the asset's code and no discount; the asset's page "Vendido" | The movement `APLICADO`; the finance manager voids the sale in `finally` | e2e |
| TC-SAL-003-83 | An advance issued and applied on screen (A18, A19; UC-SAL-002; slice 14f stage 4) | The seeded credit customer; the accountant's open cash session at 0101 (through the API) | "Anticipo": the consumer final first, then the customer, the branch and dimensions, a description and Q112.00, "Emitir factura"; a credit sale of 10 SV-001 to the customer, "Aplicar anticipo" on the advance, "Emitir factura"; the advance's page | The consumer final's notice, then "Contado" held, no lines nor discount, total Q112.00, base Q100.00, the preview's base and IVA; the advance's page tagged "Anticipo" with its balance Q112.00 and no sale; the panel offers the advance with balance 112.00 and proposes 112.00, "Anticipos aplicados" − Q112.00, total Q138.00; the sale's page with the applied advance, the line's share 112.00 and total Q138.00; the advance's balance Q0.00 and the sale listed | The finance manager voids the sale, then the advance, in `finally` | e2e |
| TC-SAL-003-87 | A `SOCIO`'s credit sale stamps its plan (A20, BR-SAL-046) | A matrix version in force (the example's ranges); a `SOCIO` customer with credit; items of the classes `AB`, `SO` and one of neither; an `INSTITUCIONAL` credit customer | A credit sale on 2026-12-20 of one line of each class (the `SO` line Q400.00), and the same to the `INSTITUCIONAL` customer; a cash sale to the `SOCIO` | `201` each | `sale_store_credit` of the first: `groceries`, `souvenirs`, `other` as the lines and adding to `total`, `first_month` 2027-01-01, `turn` 1, `instalments` 4 (the first range, first purchase), `matrix_id` the version in force; no row for the `INSTITUCIONAL` sale nor the cash sale | api |
| TC-SAL-003-88 | The turn and the pending Souvenirs (A20 step 3) | As above; the first sale's plan open | A second `SOCIO` credit sale with Q400.00 of Souvenirs; a third; a sale of Q2,500.00 of Souvenirs (above the last ceiling); a sale of Abarrotes only | `201` each | The second `turn` 2 and `instalments` 2; the third and the sale above the ceiling `turn`, `instalments` and `matrix_id` null (pending); the Abarrotes-only sale `souvenirs` 0 and no pending plan | api |
| TC-SAL-003-89 | No version in force | A company with no approved version; a `SOCIO` | A credit sale with Souvenirs | `201` | `matrix_id`, `turn` and `instalments` null; after a version is approved, the stored row does not change | api |
| TC-SAL-003-90 | The split with a discount and an applied advance (A20 step 2, A19) | A `SOCIO` with an open advance; lines of `AB` and `SO` | A credit sale dated 2026-12-31 (the clock moved there) with a header discount and the advance applied | `201` | `groceries` + `souvenirs` + `other` equal the sale's `total` after both; `first_month` 2027-01-01 | api |
| TC-SAL-003-91 | The plan's database guard as the owner role (A20 step 4) | Plans of live sales | As `bba_owner`: change `groceries`, `souvenirs`, `other`, `customer_id` or `first_month`; a split not adding to the sale's total; a row for a cash sale or a customer of another segment; change `matrix_id`, `turn` or `instalments` once resolved, or one of them without the others; `matrix_id` with no `turn`, a `turn` with no matrix; a matrix that is a draft, in approval or discarded; a new plan with instalments and no matrix (the instalments of a pending plan set by hand later pass, UC-SAL-057); `instalments` on a plan with no Souvenirs; a delete; the guard's `carried` change on a plan with a matrix | Each refused | Every write UC-SAL-003 makes passes; setting a pending plan's three fields together passes once | api |
| TC-SAL-003-92 | A refused or voided sale leaves no counted plan (A20 step 4) | A `SOCIO` over its credit limit; a plan whose sale is then voided | The sale refused with `SAL_CREDIT_LIMIT_EXCEEDED`; the void of a sale (UC-SAL-004); a new credit sale | `422`; `200`; `201` | No row from the refused sale; the voided sale's row stays but the new sale's `turn` does not count it | api |
| TC-SAL-003-93 | The migration's backfill classifies as the plan does (decision B4) | A matrix version in force; a `SOCIO` with three credit sales (one line each of `AB`, `SO` and neither; neither only; `SO` only) | Run the backfill's `SELECT` of the migration `sal_sale_store_credit` over the company | `200` | The rows it would write equal the plans the sales stamped: `groceries`, `souvenirs`, `other` and `first_month` | api |
| TC-SAL-003-94 | The migration's backfill on a scratch database (decision B4) | A database migrated to the version before `sal_sale_store_credit`, with a `SOCIO` credit sale of three classes, a voided one, a cash one, an institutional credit one and one dated on a month's last day | Run the migration | `200` | A plan for the two live `SOCIO` credit sales only, split by class and starting the month after; FORCE row level security restored on the five tables and set on the new one; the guard enabled; every plan pending | api |
| TC-SAL-003-95 | The cashier issues at the counter with the lookups only (BR-AUTH-017, 2026-12-21) | The seeded cashier (`cajero`: `account.lookup`, `dimension.lookup`, no `account.read` nor `dimension.read`) with an open session at 0101; as the administrator, the `SALES` role's account `411010101` made to require a cost centre (it names Ventas 02 as its default); the consumer final | "Punto de venta": a product line, "Efectivo", "Cobrar" | The cost centre Ventas is proposed with no dimension picker touched, and the sale is issued (`CERTIFICADO` or `PENDIENTE`, per the stack's certifier) | No request to `/accounts`, `/system-accounts` or `/dimensions/*` is sent and no `/api` answer is a 403; the entry has the cost centre on its sales line; the account's setting is restored in `finally` | e2e |
| TC-SAL-003-96 | "Emitir" pressed twice while the account is looked up (GEN-10) | The seeded cashier with a session at 0101; by `page.route`, every customer names a receivables account no role names, and its lookup is slow | "Punto de venta": AB-002, "Efectivo", "Cobrar", "Emitir" double-clicked | One sale is issued and its notice shows; no error | One lookup and one `POST /sales`; in `finally` the session is closed and the sale voided by the finance manager | e2e |
