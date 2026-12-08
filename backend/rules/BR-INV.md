# BR-INV: Inventory

Quantities are integer thousandths and money is integer cents (ADR-0005).

### BR-INV-001: Average-cost valuation
| Field | Value |
|---|---|
| Statement | Inventory is valued at moving weighted-average cost: an outflow takes round(value × quantity / stock quantity) and an outflow of all the stock takes the remaining value. |
| Source | Prototype `moverInventario` L864-868; label "costo promedio" L1862. Answered on the Decisiones page: a-22 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: a-22 a, on the Decisiones page; the accountant's review) |
| Enforced by | UC-INV-010 (step 5: the outflow takes the average cost, the inflow takes its value), UC-INV-003 (the kardex shows it), UC-INV-006 (the stock is valued by it); database: the trigger on `stock_movement` (TC-INV-010-06); UC-SAL-003 (step 10: a sale's exit at the average cost, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-REP-003 (`inventory`: the stock's value, at an earlier date the kardex's balance; TC-REP-003-08), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | Which valuation methods the tax law accepts is not researched: pending. Unit-cost displays round differently (L839-842, L875, L2898). BR-INV-012 refines it for a purchase void: the outflow takes the value its purchase put in, not the average (increment 6c-1). BR-INV-011 (a purchase enters at its base) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-24 |

### BR-INV-002: No negative stock
| Field | Value |
|---|---|
| Statement | An outflow larger than the stock of that product at that branch is rejected. |
| Source | Prototype `moverInventario` L861-863 |
| Status | Draft |
| Enforced by | UC-INV-009 (E4: the request checks the origin's current stock), UC-INV-010 (E4: checked again at authorisation); database: the trigger on `stock_movement` (TC-INV-010-06); UC-SAL-003 (E13: `inventory.api.StockEntries.saleOut` refuses with `INV_INSUFFICIENT_STOCK` under the product's lock, increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-INV-012 (a purchase void takes out what its purchase put in) |
| Last reviewed | 2026-11-24 |

### BR-INV-003: Services do not move stock
| Field | Value |
|---|---|
| Statement | A product of type SERVICIO never moves stock and has zero inventory value. |
| Source | Prototype `moverInventario` L846-848 |
| Status | Draft |
| Enforced by | UC-INV-004 (E2: a service has no minimum), UC-INV-006 (only products of kind PRODUCTO appear), UC-INV-009 (E3: a service is not transferable, `REFERENCE_NOT_ALLOWED`), UC-INV-010 (the movement is refused whoever sends it), UC-PUR-003 (E3), UC-PUR-004 (E2) (an INVENTARIO line of a purchase order names a PRODUCTO, `REFERENCE_NOT_ALLOWED` for a service); UC-PAY-003 (E3) (an INVENTARIO line of a supplier invoice names a PRODUCTO); database: the trigger on `stock_movement` (TC-INV-010-06); UC-SAL-003 (a sale's SERVICIO line moves no stock and has no cost, A8, increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-PUR-006 (an INVENTARIO line of a purchase order names a PRODUCTO), BR-PAY-009 (the same for a supplier invoice) |
| Last reviewed | 2026-11-24 |

### BR-INV-004: Low-stock flag
| Field | Value |
|---|---|
| Statement | A product is flagged low at a branch where it has a stock record (it has moved there) when its minimum is above zero and its quantity at that branch is at or below the minimum; a minimum of zero is never flagged, and neither is a branch where the product never moved. The flag is per branch, never on the total of all branches. |
| Source | Prototype: per branch on Productos (L1801-1802), across all branches on Existencias and alerts (`inventarioGlobal` L1312, `alertasStock` L1296-1302). Scope decided by the user 2026-11-21 (c-09 a: per branch, stock is held per branch) |
| Status | Confirmed (user, 2026-11-21: c-09 a) |
| Enforced by | UC-INV-001 (the `low` filter and `lowBranches`), UC-INV-002 (`low` per branch), UC-INV-004 (E2: a service has no minimum), UC-INV-005 (E3), UC-INV-006 (`low` per cell, none on the total); UC-REP-004 (`LOW_STOCK`: products low at one branch or more, never on the total; TC-REP-004-06), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); web 2026-11-30 (the `LOW_STOCK` line opens the stock list with `?bajo=1`) |
| Related / Conflicts | The prototype's total-of-branches flag on Existencias and alerts is not ported |
| Last reviewed | 2026-11-30 (slice 11a-2 web built: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-21 |

### BR-INV-005: Stock transfers
| Field | Value |
|---|---|
| Statement | A stock transfer needs different origin and destination, starts PENDIENTE, and is authorised by a person other than its requester (BR-APR-002); on authorisation it moves the stock out of the origin and into the destination at the origin's average cost, in one transaction, becoming COMPLETADO. |
| Source | Prototype `transferAdd` L2700, `transferApprove` L2701 (single definitions); number TRA-000001. Authorisation by another person decided by the user 2026-11-21 (c-08 a), through the approval engine (ADR-0017) |
| Status | Confirmed (user, 2026-11-21: c-08 a) |
| Enforced by | UC-INV-009 (E2, E3, E4: the request), UC-INV-010 (the authorisation moves the stock, E2: a transfer decided stays decided), UC-INV-011 (the rejection, E4), UC-INV-008 (the list); database: the guard trigger on `stock_transfer` |
| Related / Conflicts | BR-APR-001 (TRANSFER becomes an approvable object), BR-APR-002 (the prototype let the requester authorise: not ported). The prototype's non-atomic move (a failed inflow left the outflow) is not ported; UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-11-21 |

### BR-INV-006: Volume price tiers
| Field | Value |
|---|---|
| Statement | Every product has a price tier from quantity 0 (its base price) and its tiers have distinct "desde" quantities, at most 10; where a branch has no price of its own (BR-INV-024), the unit price of a sale is the tier with the largest "desde" that the quantity reaches. The tiers are named at a product's creation and changed only through UC-INV-025, by a holder of `sale_price.update` (slice 12d, c-64 a). |
| Source | Prototype `precioAplicable` L902-909 (V52: the branch table `preciosSucursal` is read at L904 and never written: a sketch, not ported; V136 writes it with a price history, `PRICE67` L15360, and the manual MT-IN-01 p.5 specifies prices per branch: adopted by the user on 2026-12-01 (B2, D5: slice 12d revises this rule), `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` 4a, 4f); the tier from 0 and the limit of 10 are the design of increment 5, 2026-11-21 |
| Status | Draft (refined 2026-11-21; revised 2026-12-07, slice 12d) |
| Enforced by | UC-INV-004 (E2: the tier from 0, distinct quantities, at most 10; E10, the tiers need `sale_price.update`), UC-INV-005 (E3 until slice 12d; since then `priceTiers` is an unknown field there), UC-INV-025 (E2, the same checks; the only change of tiers since slice 12d), UC-INV-023 (the tier where the branch has no price), UC-INV-002 (the tiers are shown); the application of a tier to a sale is UC-SAL (increment 7); UC-SAL-003 (step 5, A9: the list price is the line's `listPrice` and its default price, through `inventory.api.Products.salePrices` since slice 12d, `tierPrices` before); backend built 2026-11-25 (increment 7b-1); the revision of 12d backend built 2026-12-07 (stage 1); UC-SAL-022, UC-SAL-023 (slice 15a, quotes: a line's list price and default price through `Products.salePrices`, backend built 2026-12-07) |
| Related / Conflicts | The tiers are stored by UC-INV-004 and UC-INV-025; sales read them from increment 7 (UC-SAL). Revised 2026-11-21: the branch-table clause of the first statement is dropped. Revised 2026-12-07 (slice 12d, B2, D5, c-64 a): "Branch price tables are not ported" is dropped (BR-INV-024 adds them) and the tiers leave UC-INV-005. BR-INV-024, BR-INV-025, BR-INV-026 |
| Last reviewed | 2026-12-07 |

### BR-INV-007: Customer returns
| Field | Value |
|---|---|
| Statement | A customer return restores stock at the cost of the original sale line. |
| Source | Prototype annulment path L3082 (`DEVOLUCION_CLIENTE`) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-002 |
| Last reviewed | 2026-11-09 |

### BR-INV-008: Inventory book
| Field | Value |
|---|---|
| Statement | The inventory book shows, for a cut date, the last balance of each product and branch that has a non-zero quantity or value. |
| Source | Prototype `ledgerRenderInventoryBook` L2898 (`ledgerInventoryBook` L2897). Law: Código de Comercio art. 368 lists Inventarios among the mandatory books (ICNL copy, off-list, PARTIAL) |
| Status | Draft |
| Enforced by | UC-INV-007 (main flow, step 3) |
| Related / Conflicts | BR-REP-001, BR-INV-011 (a purchase counts at its stock date, the recording's) |
| Last reviewed | 2026-11-23 |

### BR-INV-009: Movements follow the sequence
| Field | Value |
|---|---|
| Statement | A stock movement is never dated before the last movement of its product and branch; the kardex and the inventory book follow the movement sequence of the product and branch. |
| Source | Designed 2026-11-21 and approved with increment 5; the prototype's kardex is an unordered array (`S.kardex`) whose "last movement at a date" depends on array order |
| Status | Confirmed (user, 2026-11-22: "go with recommendation") |
| Enforced by | UC-INV-010 (the transfer's two movements are dated the authorisation's Guatemala date, A1), UC-INV-003 (the kardex is ordered by sequence), UC-INV-007 (the last movement at a cut date is the highest sequence); UC-PAY-003 (E13: `inventory.api.StockEntries` refuses a purchase's entry dated before the last movement with `INV_MOVEMENT_BEFORE_LAST`), UC-PAY-004 (step 4: the void's stock exit is dated the void's business date; E11: refused with `INV_MOVEMENT_BEFORE_LAST` when a later movement exists); database: the trigger on `stock_movement` (TC-INV-010-06); UC-SAL-003 (E14), UC-SAL-004 (step 6) (increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-INV-008, BR-INV-001 (the running balance and value need one order), BR-INV-011 (a purchase enters on its recording date, so it is never before the last movement unless one is dated in the future), BR-INV-012 (a purchase void only while no other document's movement follows, an undone purchase aside), BR-INV-013 (a sale's exit is dated its issue, its return the void's day; increment 7b-1) |
| Last reviewed | 2026-11-24 |

### BR-INV-010: Products are never deleted
| Field | Value |
|---|---|
| Statement | A product's code never changes; its kind changes only while the product has no stock movement, stock transfer, purchase order line, supplier invoice line or sale line, and a SERVICIO has minimum 0 and no inventory or cost account (BR-INV-003, BR-INV-015); a product is never deleted, only deactivated; an inactive product cannot be requested in a transfer and is still listed with its stock. |
| Source | Designed 2026-11-21 and approved with increment 5: the prototype has no product maintenance at all, and a kardex that names a product must keep resolving it. Revised by the user 2026-12-01 (slice 12a; review of the V136 manuals, 4a and 4g): the kind may change before the product's first movement, purchase or sale (it was "code and kind never change"); V136's item master refuses a type change under the same condition (`INV60` `saveTab`, `astra-inv60-js` L13412: a Kardex row, or a sale or purchase line with the item's code) |
| Status | Confirmed (user, 2026-11-22: "go with recommendation"; revised by the user 2026-12-01: the kind changes while the product has no history) |
| Enforced by | UC-INV-001 (an inactive product is listed), UC-INV-004 (E3: the code is unique among all products, active or not), UC-INV-005 (E3: `code` is refused; E7: the kind of a product with history, `INV_PRODUCT_HAS_HISTORY`, built 2026-12-02, slice 12a stage 2b, the upper modules' lines asked through `inventory.api.ProductHistory`; A2: deactivate), UC-INV-009 (E3: `REFERENCE_INACTIVE`), UC-PAY-003 (E3: `REFERENCE_INACTIVE` on an invoice line's product; E18: a kind changed before the stock's lock, `INV_PRODUCT_KIND_CHANGED`, stage 2b); database: no delete grant on `product`, `product_guard` refusing a change of `code`, and of `kind` once a stock movement or transfer names the product, and the purchasing and sales triggers on `product` refusing it once one of their lines does (stage 2b); UC-SAL-003 (E3: `REFERENCE_INACTIVE` on a sale line's product, increment 7b-1; E19: a kind changed before the sale's lock, stage 2b); backend built 2026-11-25 (increment 7b-1); since slice 12c stage 4 a line of a purchase order's revision, of any status, is purchase history too (`product_purchase_history_guard` replaced by `V20261207235100__pur_order_revision`, `PurchaseProductHistory`; TC-PUR-011-08) |
| Related / Conflicts | BR-INV-003 (the kind decides whether stock exists), BR-TRE-003 (the same stance for bank accounts), BR-PUR-006 (a purchase order's line refuses an inactive product too), BR-INV-014 and BR-INV-015 (the class and the accounts of a product); revised 2026-12-01 with slice 12a, designed and not built: until it is built the rule stands as built, the kind is refused (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4a, 4g) |
| Last reviewed | 2026-12-02 (stage 2b built); 2026-12-01 (revised by the user; slice 12a designed); 2026-11-24 |

### BR-INV-011: A purchase's stock enters on the day its invoice posts
| Field | Value |
|---|---|
| Statement | The stock of a supplier invoice's INVENTARIO line enters as a movement of kind COMPRA dated the business date (Guatemala) on which the invoice posts, its stock date, at the line's quantity and at the line's base as its value (the amount without IVA when the IVA is credited, the whole amount otherwise); the invoice and its journal entry keep the invoice's date. An invoice posts when it is recorded, or, when it waits for the authorisation of its differences with its order (BR-PAY-021), the day it is authorised (BR-PAY-022); a waiting invoice moves no stock. When an invoice dated in one month posts in the next, its entry falls in the invoice's month and its stock in the month it posts, so the stock book and the ledger's inventory account can differ at a month end by the invoices posted late. |
| Source | User decision 2026-11-23, question c-16 answered (b) on the answer page: the stock enters on the day the invoice is recorded. The prototype dates the stock movement with the invoice date (`moverInventario` from `postInvoice20` L6063), which would break BR-INV-009 for an invoice recorded late. Revised by user decision 2026-12-07 (slice 12c, its list's conflict 1 approved): "recorded" read as posted, so the stock of an invoice that waits for an authorisation (D4, c-34 b) enters the day it is authorised |
| Status | Confirmed (user, 2026-11-23: c-16 b; revised by user decision 2026-12-07) |
| Enforced by | UC-PAY-003 (step 11: `inventory.api.StockEntries.purchaseIn`, E13); UC-INV-015 (a product's purchase history shows each line's base, the value its stock entered at; slice 12a-2 stage 3, built 2026-12-03, TC-INV-015-02); UC-PAY-012 (the stock of an authorised invoice dated the day of the authorisation; TC-PAY-012-01), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-INV-009 (a movement is never dated before the last: a purchase dated today satisfies it unless a movement is dated in the future, refused with `INV_MOVEMENT_BEFORE_LAST`), BR-INV-001 (the purchase's value enters the average), BR-PAY-008 (the base), BR-INV-008 (the book at a cut date), BR-INV-013 (the same stance for sales, increment 7b-1). **Decided by the user 2026-12-02, not yet built (review 4i, R1)**: with at most two open months (previous and current), a late invoice whose month is closed posts in the current month, not in the invoice's month; this rule's posting clause is revised with that slice's ADR |
| Last reviewed | 2026-12-07 (user decision: the day it posts, slice 12c stage 3); 2026-12-02 (review 4i: Related); 2026-11-23 |

### BR-INV-012: A purchase void takes out exactly what the purchase put in
| Field | Value |
|---|---|
| Statement | Voiding a supplier invoice takes the stock of each of its INVENTARIO lines out with a movement of kind ANULACION_COMPRA, dated the business date (Guatemala) of the void, of exactly the quantity and the value its COMPRA movement put in (not the average cost), and only while no movement of another document (or an opening) follows the invoice's first COMPRA movement of that product at that branch, except the movements of a document whose movements at that product and branch are all undone (as many of its undo kind as of the kind it undoes there: ANULACION_COMPRA for COMPRA of a supplier invoice, ANULACION_VENTA for VENTA of a sale): a transfer, an opening, a live purchase or a live sale still blocks the void; two lines of one product are taken out in the reverse order of their entries. After the void the product's stock and value at the branch are what they were before the invoice. |
| Source | Designed with increment 6c: user, 2026-11-23 (approved the 6c list: "voids with limits"); not in the prototype (no purchase is voided there, inventory section 8). Revised by the user on 2026-11-23 after the build of 6c-1: a later purchase that is itself undone no longer blocks (as built, an older purchase could never be voided once a newer one existed, even a voided one). Widened by the user on 2026-11-25 with the build of increment 7b-1: a later sale whose stock is all returned (voided or rejected) no longer blocks either; a live sale, a transfer or an opening still does, and the comparison of the stock after the void with the stock before the purchase stays |
| Status | Draft |
| Enforced by | UC-PAY-004 (step 4, E5; `inventory.api.StockEntries.purchaseVoid`); database: the trigger on `stock_movement` (`V20261123140100__inv_purchase_kinds`, the exception for undone purchases `V20261123150000__inv_purchase_void_undone`, widened to every document with an undo kind by `V20261125100100__inv_void_undone_any_document`) values an ANULACION_COMPRA at the COMPRA it mirrors and refuses it once another document moved the product, and the purchasing-owned deferred check on `stock_movement` for SUPPLIER_INVOICE (TC-PAY-004-03, TC-PAY-004-04, TC-PAY-004-11, TC-PAY-004-12, TC-PAY-003-23) |
| Related / Conflicts | BR-INV-001 (refines it: a purchase void's outflow is the value that entered, which keeps the average of the stock before the purchase exact), BR-INV-002, BR-INV-009, BR-PAY-011. BR-INV-013 (increment 7b-1): a live sale's VENTA is a movement of another document, so it blocks the void of an earlier purchase of the product at the branch; a voided or rejected sale (its VENTA and ANULACION_VENTA both stay) does not (the user, 2026-11-25) |
| Last reviewed | 2026-11-25 |

### BR-INV-013: A sale's stock leaves on the day it is issued, and its void returns exactly what it took
| Field | Value |
|---|---|
| Statement | The stock of a sale's PRODUCTO line leaves as a movement of kind VENTA dated the business date (Guatemala) on which the sale is issued, at the average cost (BR-INV-001), whose value is the line's cost; the sale and its entries keep the sale's date. A sale's void or rejection returns it with a movement of kind ANULACION_VENTA dated the business date of the void, of exactly the quantity and value the VENTA took; a SERVICIO line moves nothing (BR-INV-003). |
| Source | The stance of BR-INV-011 (c-16 b, Confirmed 2026-11-23) for sales, designed with increment 7b-1 (2026-11-24): a sale dated before today would otherwise break BR-INV-009 whenever its product moved since. The prototype dates the exit with the sale (`registrarVenta29` L7006) and its void's return at the line's cost (`anularVenta` L1025-1034, `DEVOLUCION_CLIENTE`, a kind kept for customer returns, BR-INV-007) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 10, A2, E13, E14; TC-SAL-003-07, TC-SAL-003-16, TC-SAL-003-26), UC-SAL-004 (step 6; TC-SAL-004-02); `inventory.api.StockEntries.saleOut` and `saleReturn`; database: the trigger on `stock_movement` (`V20261125100200__inv_sale_kinds`: an ANULACION_VENTA mirrors the latest VENTA not yet returned and takes its value) and the sales-owned deferred check for `SALE` (`stock_movement_sale_tg`, `V20261125100300__sal_sale`; TC-SAL-003-24); backend built 2026-11-25. The return's business date for a rejection as well as a void: ADR-0018 amendment 1 (a), accepted 2026-11-25 |
| Related / Conflicts | BR-INV-001, BR-INV-002, BR-INV-003, BR-INV-009, BR-INV-011 (the same for purchases), BR-SAL-015 (the cost entry), BR-INV-007. Consequence for BR-INV-012 (as widened 2026-11-25): a live sale of the product blocks the void of an earlier purchase of it at the branch; a voided or rejected one does not |
| Last reviewed | 2026-11-24 |


### BR-INV-014: The item catalogue
| Field | Value |
|---|---|
| Statement | A company's items are classified in a catalogue of nodes in up to three levels (class, family, subfamily). A node has a code of 1 to 6 capital letters or digits, unique among the nodes of its parent (the classes among themselves), a name of 1 to 100 characters, and a parent one level above it (a class has none); its code, its parent and its level never change. A node is never deleted, only deactivated: a node with active child nodes is not deactivated, a node whose parent is inactive is not reactivated, an inactive node cannot be chosen as the parent of a new node or as the class of a product, and the products that sit on it keep it. A product sits on no node or on one node of any level, and its class may change at any time. |
| Source | Manual MT-IN-01 (pp.4-5: class, family and subfamily); V136's item master holds five fixed classes AB, SO, RE, IN and SV with free-text families, a constant with no create, rename or deactivate (`INV60` `groups`, `astra-inv60-js` L13371). User decisions 2026-12-01 (review of the V136 manuals, 4g): a maintainable catalogue of three levels, an immutable code, deactivation allowed while products sit on the node, the class of a product changeable at any time |
| Status | Draft |
| Enforced by | UC-INV-012; UC-INV-013 (E2, E3, E4); UC-INV-014 (E3, E6, E7); UC-INV-001 (the class filter), UC-INV-002 (the class of a product); UC-INV-004 (E5); UC-INV-005 (E6, A4); database: the `item_class` checks and guards (`V20261201140000__inv_item_class`). Backend built 2026-12-01 (slice 12a stage 1; UC-INV-001, 002, 004 and 005 for the class, stage 2a, `V20261201160000__inv_product_accounts` with `product_class_guard`); web pending |
| Related / Conflicts | BR-INV-010 (the code of a product, its kind), BR-INV-015 (the accounts of a node and of a product), BR-DIM-003 (the same stance for dimension values) |
| Last reviewed | 2026-12-01 |

### BR-INV-015: The accounts of an item
| Field | Value |
|---|---|
| Statement | A catalogue node and a product may each name an inventory account, a sales account, a cost-of-sales account and a default business line. Each account is an active posting account (BR-COA-004) of the family 1 (assets) for inventory, 4 (income) for sales and 5 (costs) for cost of sales; it is named by no system role other than its own kind's (INVENTORY, SALES, COST_OF_SALES), is not a bank account's ledger account (active or not), and is not in the group (same parent account) of an account the role RECEIVABLES or SUPPLIERS names; a SERVICIO names no inventory and no cost account. The effective account of a product is its own, else its nearest ancestor node's, else its kind's system role's (BR-COA-007), and its effective business line its own, else its nearest ancestor's. From slice 12b the postings use these accounts: a supplier invoice's INVENTARIO line debits its product's inventory account (BR-PAY-012); a sale line's credit goes to the customer's own sales account, else its item's effective sales account (BR-SAL-014); its cost debits the item's effective cost account and credits its product's inventory account (BR-SAL-015); the lines that name an item carry its effective business line when it has one (BR-DIM-002). The account a product's stock is posted to (its effective inventory account) is written into its own inventory account (it is fixed) when its first stock movement is recorded, by a purchase under the product's lock just before it posts its entry and by the movement itself on any other path, and never changes afterwards, whatever its nodes or the role do; a product with no effective inventory account at that moment stays unfixed until a movement finds one, and a product that already had movements when slice 12b was built is fixed on the account the INVENTORY role named then, where its stock was posted. The sales and cost accounts and the business line follow the product and its nodes at each posting and change at any time. An account a node or a product names as inventory, sales or cost, and the group (same parent account) of one it names as inventory, is controlled, whether the node or the product is active or not (it can be reactivated; settled with stage 3, 2026-12-02, as a bank account's ledger account): no system role other than its own kind's names an account a node or a product names, and such an account is neither a bank account's ledger account (BR-TRE-007), nor the other side of a bank movement (BR-TRE-005), nor the account of an asset or expense line of a supplier invoice (BR-PAY-009). Expense accounts are not controlled. Naming an account or a business line needs `item_account.update`, on top of the code that opens the use case. |
| Source | Manual MT-IN-01 (p.5: accounts per item; the inventory account does not change once the item has Kardex); V136 `INV60` (`accounts`/`meta` L13375-13376: the item's accounts default from its class; the account selectors L13409: inventory under 113, sales under 41, cost under 5, here by family so that no module names chart codes, ADR-0016; the lock on the inventory account once there is a Kardex row, `saveTab` L13415, which also locks the class: here the stamp replaces both locks). User decisions 2026-12-01 (review, 4g): accounts on a node overridable on the item with the system roles as default; the stamp at the first movement; `item_account.update` for ADMIN only (as the system accounts, 2026-11-20); the controlled accounts include the inventory group (BR-TRE-005 widened); no expense account Slice 12b (user, 2026-12-02, review 4j): the posting per item, the fix before the purchase posts, the item's business line on its lines, one inventory credit per sale line. |
| Status | Draft |
| Enforced by | UC-INV-013 (E5, E6); UC-INV-014 (E8, E9); UC-INV-004 (E6, E7); UC-INV-005 (E8, E10, A4; E9 from slice 12b); UC-INV-002 (the effective accounts; `inventoryAccountFixed` from slice 12b), UC-INV-012 (the effective accounts of a node); UC-COA-007 (E6, as widened: a role cannot name an account a node or a product names); UC-TRE-003 (E3), UC-TRE-004 (E3) and UC-TRE-007 (E4), as widened; UC-PAY-003 (E3), as widened; UC-INT-003 (the expense check, TC-INT-003-13); database: the node and product account guards (`item_account_guard`), `system_account_item_guard` and `bank_account_item_guard` (`V20261202120000__inv_item_controlled_accounts`); a bank movement's other side and an invoice's expense line are the application's alone, as their other group clauses; the fixed inventory account built 2026-12-03 (slice 12b: `inventory.api.ItemAccounts`, `stock_movement_fix_account_tg`, `product_guard`, UC-INV-005 E9, TC-INV-005-09). UC-INV-013 and UC-INV-014 built 2026-12-01 (slice 12a stage 1, `ItemAccountRules`), UC-INV-002, 004 and 005 (E6..E8, E10, A4) built 2026-12-01 (stage 2a, through the shared `ItemAccountResolver`); the controlled-account flows built 2026-12-02 (stage 3: `ledger.api.ControlledAccounts`, answered by `ItemControlledAccounts`; TC-COA-007-15, TC-TRE-003-07, TC-TRE-004-07, TC-TRE-007-11, TC-PAY-003-35, TC-INT-003-13, TC-INV-013-09); the posting of a line on its item's account built 2026-12-03 (slice 12b: UC-PAY-003, UC-SAL-003; TC-PAY-003-36, TC-SAL-003-31; the database checks `supplier_invoice_line_inventory_tg`, `sale_line_inventory_tg`); gap (2026-12-03): the controlled-account clauses are checked when an account is named, not again at posting (an account that became controlled since, because a role moved beside it, is still posted to; the ledger still checks it is an active posting account); the fix of a product's inventory account writes no audit event of its own: it is part of the document whose movement fixes it, and that document's entry names the account (Claude's choice, to confirm) |
| Related / Conflicts | BR-COA-007 (the roles are the default), BR-COA-004, BR-INV-003, BR-INV-010, BR-INV-014, BR-TRE-005 and BR-TRE-007 (the controlled accounts), BR-PAY-009, BR-SAL-014, BR-CLI-012 (the precedence of a sale line's account is settled with slice 12b: the customer's own, else the item's, else the role's) |
| Last reviewed | 2026-12-02 (slice 12b designed: Statement, Source); 2026-12-02 (stage 3 built: active or not, Enforced by); 2026-12-01 |

### BR-INV-016: The purchase presentation of an item
| Field | Value |
|---|---|
| Statement | An item has one purchase presentation, on its card: Unidad, Docena, Caja or Paquete, with the number of base units it holds (its units per presentation, the factor), a whole number from 1 to 100 000. Unidad always holds 1; a new item, and every item from before, is Unidad with 1. A SERVICIO is never bought (BR-INV-017), so it stays Unidad with 1, and a change of kind to SERVICIO sets it back. The presentation and its units may change at any time: a purchase line copies them when it is saved (BR-PUR-008), so a change reaches new lines only and never a line already written. Stock, cost and every quantity of the inventory stay in base units. |
| Source | V136 item card (`astra-inv60-js`: the presentation list L13403, "Unidad, Docena, Caja, Paquete", and its units); user decisions B2 (2026-12-01: a presentation and a factor on purchase lines) and c-60 a (one presentation per item, on its card, which each line copies: "como el prototipo"); the 12c list approved by the user 2026-12-07 (the range 1 to 100 000, Unidad = 1, none on a SERVICIO); id reserved in review 4k and allowed for 12c by the orchestrator |
| Status | Draft |
| Enforced by | UC-INV-004 (E2, the defaults and the checks), UC-INV-005 (E2, A5: a change of kind to SERVICIO), UC-INV-002 and UC-INV-001 (shown); database: `product_purchase_presentation_ck`, `product_units_per_presentation_ck`, `product_presentation_unit_ck`, `product_presentation_service_ck` (`V20261207234100__inv_purchase_presentation`); TC-INV-004-17, TC-INV-005-27; slice 12c stage 2 |
| Related / Conflicts | BR-PUR-008 (a purchase line copies it), BR-INV-003, BR-INV-017 (a service is never bought), BR-INV-001 (the cost stays per base unit) |
| Last reviewed | 2026-12-07 |

### BR-INV-017: The use flags of an item
| Field | Value |
|---|---|
| Statement | A product is or is not available for purchase, for sale and for internal consumption. By default a PRODUCTO is for purchase and for sale and not for consumption; a SERVICIO is for sale, and never for purchase or for consumption (it never sits on a purchase line, BR-INV-003); a change of kind to SERVICIO turns both off. A purchase order line and a supplier invoice line of kind INVENTARIO name only a product for purchase, whether or not the invoice bills an order approved earlier; a sale line, at the counter too, names only a product for sale, and so does a quote line (revised 2026-12-07, slice 15a), checked at the quote's creation and at each change of its lines. The flags are checked when a line is created or changed, again under the product's lock that the document already takes, and never on a void, a sale's return, a transfer, a submission, review or authorisation of an order, or on a document already written: turning a flag off refuses new lines from then on. Nothing reads "for consumption" until internal consumption is built. |
| Source | V136 item card (`astra-inv60-js`: the flags L13403, their defaults `meta()` L13375, `INV61.canBuy/canSell` L13426), read by `registrarCompra` L1496 ("Artículo no habilitado para compras"), the purchase-order module L13499 and L13568, `registrarVenta29` L7453 ("Artículo no habilitado para ventas") and the counter L11415, L11447; manual MT-IN-01 (the use flags). User decisions: D9 (2026-12-01, the four groups of the item card), the 12b list (2026-12-02, the enforcement moved to 12a-2), the 12a-2 list (2026-12-03, review 4k: an approved order's line is refused too) |
| Status | Draft |
| Enforced by | Built 2026-12-03 (slice 12a-2 stage 2): UC-INV-004 (E2, the defaults), UC-INV-005 (E11, A5), UC-INV-001 (the filters the pickers use); UC-PUR-003 and UC-PUR-004 (`INV_PRODUCT_NOT_FOR_PURCHASE`, the order's products read `FOR SHARE`), UC-PAY-003 (the same, at validation and again under `inventory.api.ItemAccounts.fixInventory`'s lock; UC-INT-004 records through it), UC-SAL-003 (`INV_PRODUCT_NOT_FOR_SALE`, at validation and again under `Products.shareServices` and `StockEntries.saleOut`); database: `product_service_flags_ck` and `product_service_flags_tg` (`V20261203130000__inv_product_flags`); TC-INV-001-08, TC-INV-004-15, TC-INV-005-21/22/24/25, TC-PUR-003-09, TC-PUR-004-08, TC-PAY-003-38, TC-INT-004-18, TC-SAL-003-33, TC-SAL-004-13; UC-SAL-022 (E5) and UC-SAL-023 (E7), `INV_PRODUCT_NOT_FOR_SALE`, designed and backend built 2026-12-07 (slice 15a stage 1; TC-SAL-022-05); UC-PAY-012 (checked again at the authorisation, E4), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-INV-003 (a service never moves stock), BR-INV-010 (the kind), BR-PUR-006 (an order's line refuses an inactive product: the same stance), BR-SAL-014 |
| Last reviewed | 2026-12-07 (a quote line, slice 15a); 2026-12-03 |

### BR-INV-018: The code generated from the class and the family
| Field | Value |
|---|---|
| Statement | A product created without a code, placed on a family or on a subfamily (whose family is its parent), takes the code made of its class's code, a hyphen, its family's code, a hyphen and the family's next number in five digits (`AB-BEB-00001`; it goes on with more digits after 99 999), from a counter per family that has no year and skips a code another product already holds; a creation that fails gives its number back. A product placed on a class alone or on no node needs a typed code. The code, typed or generated, never changes afterwards (BR-INV-010), whatever its class becomes. This is an exception to BR-NUM-002's format. |
| Source | V136 `autoCode62` L13389 (`CLASS-KEY-NNNNN`, the next free number, editable before saving) and `family62` L13388; manual MT-IN-01 (the code by class and family). User decisions: D9 (2026-12-01), the 12a-2 list (2026-12-03, review 4k: this format, no year, typed codes still allowed, an exception to BR-NUM-002) |
| Status | Draft |
| Enforced by | UC-INV-004 (A2, E2); UC-INV-005 (the code never changes, a new class generates none); the table `item_code_counter` and its guard (`V20261203120000__inv_product_card`); backend built 2026-12-03 (slice 12a-2 stage 1, TC-INV-004-13) |
| Related / Conflicts | BR-NUM-002 (Confirmed; its format `TIPO-YYYY-NNNNNN` is not used for product codes, the user's decision of 2026-12-03 recorded there), BR-INV-010, BR-INV-014 (the node codes, never changed) |
| Last reviewed | 2026-12-03 |

### BR-INV-019: The photo of an item
| Field | Value |
|---|---|
| Statement | A product or a service may have one photo, optional and never needed to buy, sell or invoice it. The photo is kept as picked, a JPEG, PNG or WebP file of at most 10 MB, with a thumbnail made from it, a JPEG of at most 240 px on its longest side and 200 KB; the two are set together and removed together, and a new photo replaces both. The type of each is read from the file's own bytes, never taken from what the client declares. Setting or removing the photo is a change of the product (`product.update`), at any time, whatever the product's state. The lists and the product's page show the thumbnail; the photo itself opens from the page. |
| Source | V136 item card (`astra-inv60-js`: "Fotografía (opcional)", "JPG, PNG o WebP. No es necesaria para facturar.", the 10 MB limit and the 240 px reduction in `loadPhoto62` L13393, "Quitar" `removePhoto62` L13394, the 82 px preview L13403 and the list's 40 px thumbnail L13399). User decisions: the photo as its own slice (2026-12-03, review 4k); the 12a-3 list (2026-12-04: "thumbnails for previews and full size images when opening") |
| Status | Draft |
| Enforced by | UC-INV-016 (E3, the declared types and sizes), UC-INV-017 (E3, E4, E5: the read-back, the type's signature, both parts or none), UC-INV-018 (both removed together); UC-INV-001 and UC-INV-002 (the thumbnail and the photo's links); `platform.api.files.FileStorage` (ADR-0019); database: `product_photo_check_tg` and `product_photo_pair_ck` (`V20261204110000__inv_product_photo`). Backend built 2026-12-04 (slice 12a-3 stage 2, `ProductPhotoApiTest`) |
| Related / Conflicts | BR-INV-010 (what never changes on a product: not the photo), BR-APR-005 |
| Last reviewed | 2026-12-04 |

### BR-INV-024: The sale price at a branch
| Field | Value |
|---|---|
| Statement | The list price of a quantity of a product at a branch is the product's price at that branch when one is set, which replaces its tiers at that branch; otherwise it is the tier the quantity reaches, whose tier from 0 is the base price (BR-INV-006). Prices are integer cents with IVA included; a branch price is 1 or more, a tier 0 or more (0 is "Sin precio"). Only a holder of `sale_price.update` sets prices (a branch price, the base and tier prices, the first prices of a new product), and always with a reason of 5 to 200 characters, except the first prices a product's creation names. A price stays at a branch made inactive and may be removed there, but is not set there. |
| Source | User decisions B2 and D5 (2026-12-01: branch price, else tier, else base) and c-64 a (2026-12-07, slice 12d list: the price permission for `ADMIN` and `FIN_GER`; the base and tier prices move to it). V136 `PRICE67` L15360 (prices per branch; its `canEdit` L15362 checks the profiles `ADMIN` and `FIN_GER`), manual MT-IN-01 p.5 (prices per branch). Departure from V136, for D5's order: V136 refuses a branch price on a product with tiers (L15370); here the branch price replaces the tiers at that branch |
| Status | Draft |
| Enforced by | UC-INV-024 (E2 the reason, E4 the inactive branch; the permission), UC-INV-025 (the permission, the reason), UC-INV-004 (E10, the first prices need `sale_price.update`), UC-INV-023 (the list price and its source), UC-INV-002 (the branch prices shown); `inventory.api.Products.salePrices` for UC-SAL-003 (the list price at the sale's branch; behaviour-neutral until slice 12d stage 3 enforces the supervisor's co-signature). Backend built 2026-12-07 (slice 12d stage 1, `PricingApiTest`) |
| Related / Conflicts | BR-INV-006 (the tiers), BR-INV-025 (every change has a history row), BR-INV-026 (below the average cost), BR-SAL-024 (the associate price shown beside the list price), BR-APR-005 |
| Last reviewed | 2026-12-07 |

### BR-INV-025: The price history
| Field | Value |
|---|---|
| Statement | Every change of a base, tier or branch price writes one row of the price history in the same transaction: the date and time, the product, the branch (none for the base and tier prices), the prices before and after (empty before a first price, empty after a removal), the user, the reason, the average cost at the branch then (none for a base or tier change, a service or a branch without stock), and whether the price was confirmed below cost (BR-INV-026). A product's creation writes the first row of its base and tier prices, with no reason. A change that changes nothing writes no row. The rows are never changed or deleted, and the database refuses at commit a change of a price that has no row for its product and branch in the same transaction whose prices after are the prices as they then stand; a row with no reason only for a product the same transaction created. |
| Source | User decision c-64 a (2026-12-07, slice 12d list: history of every price change, base and tiers included). V136 `PRICE67` L15373 (a branch change records date, product, before, after, user and reason; the log entry `PRECIO_ACTUALIZADO`); V136 records branch changes only (deliberate: ours also records the base and tier changes) |
| Status | Draft |
| Enforced by | UC-INV-024 (a row per change; A1 none), UC-INV-025 (a row per change; A1 none), UC-INV-004 (the first row), UC-INV-026 (the history read); database (`V20261207120000__inv_sale_price`): `product_price_change` append-only (no update or delete, no truncate) the deferred `product_price_change_required` on `product_price_tier` and `product_branch_price` (a row of the same transaction whose `after_prices` are the prices at commit; the tiers written by the owner role are exempt, for the seeds, fixtures and backfills that insert products by plain SQL: db-reviewer, 2026-12-07), and `product_price_change_creation` (a row with no reason only for a product inserted by the same transaction at version 1). Backend built 2026-12-07 (slice 12d stage 1, TC-INV-025-04) |
| Related / Conflicts | BR-INV-024, BR-INV-026, BR-AUD-001 (the audit event is written as well; the history is the business record the screens read) |
| Last reviewed | 2026-12-07 |

### BR-INV-026: A price below the average cost
| Field | Value |
|---|---|
| Statement | When a price of a good (`PRODUCTO`) is set, its associate price net of IVA is compared with the average cost of the product at each branch it applies to and where the product has stock (stock value × 1 000 / quantity, BR-INV-001): a branch price at its branch; a base or tier price, through its lowest tier, at every branch where the product has stock and no branch price. The associate price is round half up(price × (10 000 − rate) / 10 000) at the company's rate (BR-SAL-024); the net is round half up(price × 10 000 / (10 000 + IVA)) at today's IVA rate (BR-SAL-005's split, BR-TAX-001). Below the cost at one branch or more, the change is refused with the branches, their prices, their costs and net prices, unless the request confirms it; confirmed, it is saved and its history row is marked below cost. Since the check tells how a price compares with the cost, setting a good's price (a branch price, the base or a tier) needs `stock_cost.read` besides `sale_price.update`, and without it the change is refused; a service's price needs `sale_price.update` alone (user decision 2026-12-07, after the security review of that day). A new product's first prices (UC-INV-004) are not a change and need `sale_price.update` alone: a new product has no stock, so no cost to compare. The mark is shown only with `stock_cost.read`. A service and a branch without stock are never checked, and the check runs only when a price is set, never at a sale. |
| Source | User decision c-67 a (2026-12-07, slice 12d list: a price below the average cost asks for confirmation and is noted in the history). V136 `PRICE67` L15373 (the confirmation compares the associate margin, ((v/1.12 − cost) / (v/1.12)), below 0). The lowest tier as the tiers' test and the branches without a price of their own: Claude's choices (Draft, to confirm) |
| Status | Draft |
| Enforced by | UC-INV-024 (E5 `INV_PRICE_BELOW_COST`, E6 the cost code), UC-INV-025 (E5 `INV_PRICE_BELOW_COST`, E4 the cost code), UC-INV-026 (`belowCost` on the row). Backend built 2026-12-07 (slice 12d stage 1, TC-INV-024-02, TC-INV-025-02) |
| Related / Conflicts | BR-INV-001 (the average cost), BR-INV-024, BR-INV-025, BR-SAL-005 (the split of a price with IVA), BR-SAL-024 (the associate rate), BR-TAX-001 |
| Last reviewed | 2026-12-07 |
