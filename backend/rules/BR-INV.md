# BR-INV: Inventory

Quantities are integer thousandths and money is integer cents (ADR-0005).

### BR-INV-001: Average-cost valuation
| Field | Value |
|---|---|
| Statement | Inventory is valued at moving weighted-average cost: an outflow takes round(value × quantity / stock quantity) and an outflow of all the stock takes the remaining value. |
| Source | Prototype `moverInventario` L864-868; label "costo promedio" L1862 |
| Status | Draft |
| Enforced by | UC-INV-010 (step 5: the outflow takes the average cost, the inflow takes its value), UC-INV-003 (the kardex shows it), UC-INV-006 (the stock is valued by it); database: the trigger on `stock_movement` (TC-INV-010-06); UC-SAL-003 (step 10: a sale's exit at the average cost, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-REP-003 (`inventory`: the stock's value, at an earlier date the kardex's balance; TC-REP-003-08), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | Which valuation methods the tax law accepts is not researched: pending. Unit-cost displays round differently (L839-842, L875, L2898). BR-INV-012 refines it for a purchase void: the outflow takes the value its purchase put in, not the average (increment 6c-1). BR-INV-011 (a purchase enters at its base) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-24 |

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
| Related / Conflicts | BR-APR-001 (TRANSFER becomes an approvable object), BR-APR-002 (the prototype let the requester authorise: not ported). The prototype's non-atomic move (a failed inflow left the outflow) is not ported |
| Last reviewed | 2026-11-21 |

### BR-INV-006: Volume price tiers
| Field | Value |
|---|---|
| Statement | Every product has a price tier from quantity 0 (its base price) and its tiers have distinct "desde" quantities, at most 10; the unit price of a sale is the tier with the largest "desde" that the quantity reaches. Branch price tables are not ported. |
| Source | Prototype `precioAplicable` L902-909 (V52: the branch table `preciosSucursal` is read at L904 and never written: a sketch, not ported; V136 writes it with a price history, `PRICE67` L15360, and the manual MT-IN-01 p.5 specifies prices per branch: open question for the user, `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` B); the tier from 0 and the limit of 10 are the design of increment 5, 2026-11-21 |
| Status | Draft (refined 2026-11-21) |
| Enforced by | UC-INV-004 (E2: the tier from 0, distinct quantities, at most 10), UC-INV-005 (E3), UC-INV-002 (the tiers are shown); the application of a tier to a sale is UC-SAL (increment 7); UC-SAL-003 (step 5, A9: the tier price is the line's `listPrice` and its default price, through `inventory.api.Products.tierPrices`, increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | The tiers are stored by UC-INV-004 and UC-INV-005; sales read them from increment 7 (UC-SAL). Revised 2026-11-21: the branch-table clause of the first statement is dropped |
| Last reviewed | 2026-11-24 |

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
| Statement | A product's code and kind never change; a product is never deleted, only deactivated; an inactive product cannot be requested in a transfer and is still listed with its stock. |
| Source | Designed 2026-11-21 and approved with increment 5: the prototype has no product maintenance at all, and a kardex that names a product must keep resolving it |
| Status | Confirmed (user, 2026-11-22: "go with recommendation") |
| Enforced by | UC-INV-001 (an inactive product is listed), UC-INV-004 (E3: the code is unique among all products, active or not), UC-INV-005 (E3: `code` and `kind` are refused; A2: deactivate), UC-INV-009 (E3: `REFERENCE_INACTIVE`), UC-PAY-003 (E3: `REFERENCE_INACTIVE` on an invoice line's product); database: no delete grant on `product`, and a trigger refusing a change of `code` or `kind`; UC-SAL-003 (E3: `REFERENCE_INACTIVE` on a sale line's product, increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-INV-003 (the kind decides whether stock exists), BR-TRE-003 (the same stance for bank accounts), BR-PUR-006 (a purchase order's line refuses an inactive product too); revision decided by the user 2026-12-01 (the kind may change until the product's first movement, purchase or sale; the code never changes), written with its use case in the foundations increment: this rule stands as built until then (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4a) |
| Last reviewed | 2026-11-24 |

### BR-INV-011: A purchase's stock enters on the day it is recorded
| Field | Value |
|---|---|
| Statement | The stock of a supplier invoice's INVENTARIO line enters as a movement of kind COMPRA dated the business date (Guatemala) on which the invoice is recorded, its stock date, at the line's quantity and at the line's base as its value (the amount without IVA when the IVA is credited, the whole amount otherwise); the invoice and its journal entry keep the invoice's date. When an invoice dated in one month is recorded in the next, its entry falls in the invoice's month and its stock in the month of recording, so the stock book and the ledger's inventory account can differ at a month end by the invoices recorded late. |
| Source | User decision 2026-11-23, question c-16 answered (b) on the answer page: the stock enters on the day the invoice is recorded. The prototype dates the stock movement with the invoice date (`moverInventario` from `postInvoice20` L6063), which would break BR-INV-009 for an invoice recorded late |
| Status | Confirmed (user, 2026-11-23: c-16 b) |
| Enforced by | UC-PAY-003 (step 11: `inventory.api.StockEntries.purchaseIn`, E13) |
| Related / Conflicts | BR-INV-009 (a movement is never dated before the last: a purchase dated today satisfies it unless a movement is dated in the future, refused with `INV_MOVEMENT_BEFORE_LAST`), BR-INV-001 (the purchase's value enters the average), BR-PAY-008 (the base), BR-INV-008 (the book at a cut date), BR-INV-013 (the same stance for sales, increment 7b-1) |
| Last reviewed | 2026-11-23 |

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
