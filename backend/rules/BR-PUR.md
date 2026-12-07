# BR-PUR: Purchasing

### BR-PUR-001: PO approval level by amount
| Field | Value |
|---|---|
| Statement | A purchase order's approval level comes from its total, IVA included (each unit price is entered as the supplier quotes it, IVA included): level 1 up to Q5,000.00 (500 000 cents), approved in one step by one person other than its submitter, a holder of `purchase_order.review` or of `purchase_order.approve`; level 2 from Q5,000.01 to Q25,000.00 (2 500 000 cents), approved in one step by a holder of `purchase_order.approve`; level 3 above Q25,000.00, reviewed by a holder of `purchase_order.review` and then authorised by a third person holding both `purchase_order.approve` and `purchase_order.approve_unlimited` (R3). The steps follow the count the order's round opened with: a round opened before R3 (2026-12-07) with two steps for a level-2 order is still reviewed, then authorised with `purchase_order.approve`. Who reviews and authorises is decided by permissions, not by profile names, and a rejection needs the permission of the step it replaces (at a level-1 order's single step, either). |
| Source | Prototype `approvalRule` L7285 (single definition), thresholds 500000 and 2500000 cents; final approvers COMPRAS_REV, LOG_GER and ADMIN there (`bba34POApprove` L7318 checks the ADMIN profile for the top tier). Revised with increment 6b: user, 2026-11-23 (approved the 6b list, 'continue'). The IVA basis is c-11 option (a), answered on the answer page 2026-12-02. **Decided the same day, not yet built (review 4i, R3; c-32 c): up to Q25,000.00 one person other than the creator approves in one step (up to Q5,000.00 with the review or the approve permission, up to Q25,000.00 with approve), and above Q25,000.00 review then authorisation by two people**; this rule is revised, with BR-PUR-002, BR-APR-001 and an amendment of ADR-0017, in the next purchasing slice, and stays Draft until then. **Revised with slice 12c (list approved by the user 2026-12-07): R3 written into the statement; ADR-0017, amendment 5** |
| Status | Draft |
| Enforced by | UC-PUR-002 (the level and the steps it needs), UC-PUR-005 (the round's step count from the level), UC-PUR-006 (level 1: the review approves; a two-step round: it validates; E6: a level-2 order's single step is the authorisation's), UC-PUR-007 (a one-step round approved directly; E2: level 3 needs `purchase_order.approve_unlimited`), UC-PUR-008 (E1: the permission of the step), UC-PUR-001 (the `awaiting` filter: the trays by the step awaited), slice 12c stage 1; database: the generated `approval_level` and the purchasing trigger on `approval_round` (TC-PUR-005-08, TC-PUR-005-09; ADR-0017, amendments 2 and 5, `V20261207210000__pur_order_one_step_r3`) |
| Related / Conflicts | BR-APR-001, BR-APR-002, BR-PUR-003 (same threshold, same basis). The prototype's code uses the subtotal with no IVA term (quantity times "Precio estimado", L7283, L7308-7309) but reads the same unit value as IVA-inclusive on the invoice (L6036, L6038): c-11 (a) aligns the order with the invoice. Seeded demo POs give the middle tier to COMPRAS_REV (`ensurePO` L8006), contradicting `approvalRule`: not ported (no demo orders are seeded); UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-12-07 (slice 12c stage 1: R3 in the statement); 2026-12-02 (c-11 answered; c-32 decided, review 4i: Source); 2026-11-23 |

### BR-PUR-002: PO status lifecycle
| Field | Value |
|---|---|
| Statement | A purchase order is created as BORRADOR; submitting it makes it PENDIENTE_REVISION; a one-step round (level 1 or 2, BR-PUR-001 as revised by R3) is then approved straight to APROBADA, and a two-step round (level 3, or a level-2 round opened before R3) is reviewed to PENDIENTE_AUTORIZACION, whose authorisation makes it APROBADA; either pending status may end in RECHAZADA, with a reason, by anyone but the submitter and, at authorisation, the reviewer; a BORRADOR or an APROBADA order with nothing invoiced may end in CANCELADA, with a reason, keeping its number. A draft is changed, submitted and cancelled only by its creator; a pending order is neither changed nor cancelled, only rejected; once submitted, its content never changes; RECHAZADA and CANCELADA are terminal (a new order is created instead). FACTURADA_PARCIAL and FACTURADA follow APROBADA with the supplier invoices (BR-PUR-004, increment 6c). |
| Source | Prototype `statusText` L7287, `currentStep` L7288, review L7317, authorise L7318, reject L7319, `normalizeOrder` L7727 (the earlier cites L7267 and L7709 are script tags); the prototype's draft is a dead end (L7312) and its transitions check no status (inventory 14.5). Revised with increment 6b: user, 2026-11-23 (approved the 6b list, 'continue'): drafts editable, submittable and cancellable by their creator, cancel of an approved order added, the reviewer barred from rejecting at authorisation |
| Status | Draft |
| Enforced by | UC-PUR-001 (the status filter), UC-PUR-003 (a draft, its creator), UC-PUR-004 (E4, E5), UC-PUR-005 (E2, E3), UC-PUR-006 (E2), UC-PUR-007 (E4), UC-PUR-008 (E2, E3: the reviewer at authorisation, E4), UC-PUR-009 (E2, E3, E4; E3: an order with an invoice is FACTURADA_PARCIAL or FACTURADA and is not cancelled, increment 6c-1); database: the status guard on `purchase_order` and the guard on its lines (TC-PUR-005-08, TC-PUR-007-08); with increment 6c-1, in the guard's rewrite (migration `V20261123140200__pay_supplier_invoice`): CANCELADA only from BORRADOR or from APROBADA with no live invoice line naming the order, and RECHAZADA at PENDIENTE_AUTORIZACION refused when the rejecting step's actor is the round's validator (TC-PAY-003-23); UC-REP-004 (`PURCHASE_ORDER_AUTHORIZATION` leaves out the order's reviewer; TC-REP-004-03), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | BR-PUR-001, BR-PUR-004, BR-APR-002 (the engine bars the submitter and editors from a rejection; barring the reviewer at authorisation is this rule's, checked by purchasing, ADR-0017 amendment 2, and by the database from increment 6c-1). The prototype lets RECHAZADA be set from any status (L7319), wider than "either pending status": not ported; UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-12-07 (slice 12c stage 1: R3's steps in the statement); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-23 |

### BR-PUR-003: Quote reference above Q5,000
| Field | Value |
|---|---|
| Statement | A purchase order whose total, IVA included, exceeds Q5,000.00 (500 000 cents) cannot be submitted for approval without a quote reference (text, up to 60 characters); a draft may be saved without it. |
| Source | Prototype validation L7308 (strictly greater than 500000 cents, "adjunte o indique la referencia de la cotización / soporte", checked at save). Revised with increment 6b: user, 2026-11-23 (approved the 6b list, 'continue'): checked at submission, a text reference only (no file storage yet; the file name the prototype accepted instead is not ported until files are stored). Answered on the Decisiones page: c-11 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: c-11 a, on the Decisiones page) |
| Enforced by | UC-PUR-005 (E6); since increment 6c-1, in the guard's rewrite (migration `V20261123140200__pay_supplier_invoice`): the status guard refuses PENDIENTE_REVISION when the total is above 500 000 cents and `quote_reference` is empty (TC-PAY-003-23) |
| Related / Conflicts | BR-PUR-001 (same threshold, same basis: c-11 option (a)) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-23 |

### BR-PUR-004: Partial invoicing
| Field | Value |
|---|---|
| Statement | An order line's pending quantity is its quantity minus the quantities of the lines of live (not voided) supplier invoices that name it, computed from those lines (never stored), in thousandths exactly; an invoice line cannot bill more than its order line's pending quantity, read under the order's lock. After an invoice is recorded or voided, the order is FACTURADA when every line's pending quantity is 0, FACTURADA_PARCIAL when some quantity is invoiced and some is pending, and APROBADA again when no live invoice names it; no order line is ever invoiced above its quantity. |
| Source | Prototype `pendingQty` L7720, `isComplete` L7723, `normalizeOrder` L7727, `bba20PostInvoice` L7762 and L7764 (the pending check read the screen's rows by index, inventory 11.19). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): computed from live invoice lines, checked by the server under the order's lock, back to FACTURADA_PARCIAL or APROBADA on a void |
| Status | Draft |
| Enforced by | UC-PAY-003 (E8, step 10: the order's new status), UC-PAY-004 (step 4: the order's lines get their quantity back), UC-PUR-002 (the invoiced quantity per line), UC-PUR-010 (the pending quantity per line); database: the deferred check on `purchase_order` that its status agrees with its lines' invoiced sums and no line is over-invoiced (TC-PAY-003-23); UC-INT-003 (`CON_OC`: the orders whose pending amount equals the total; TC-INT-003-04), UC-INT-004 (A1: the row recorded with the order bills it; TC-INT-004-03), increment 10b, built 2026-11-27/28 |
| Related / Conflicts | BR-PUR-002, BR-PUR-005, BR-PAY-011. The prototype compares decimal quantities with an epsilon of 1e-6; quantities are integer thousandths here (ADR-0005, already decided) |
| Last reviewed | 2026-11-28 (10b built: Enforced by) |

### BR-PUR-005: Matching a PO to an invoice
| Field | Value |
|---|---|
| Statement | A supplier invoice bills a purchase order only when the order names the same supplier (by its id), its status is APROBADA or FACTURADA_PARCIAL and it has a pending quantity above zero; each invoice line then names one line of the order, at most once per invoice, with the same kind and product; the price may differ from the order's. |
| Source | Prototype `openOrdersForSupplier` L7724 (compares the normalised NIT), `bba20ConvertPO` L7755 ("La OC debe estar APROBADA o FACTURADA PARCIALMENTE.", "La orden ya está facturada completamente."); no price variance is checked there (inventory 11.20). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the supplier id, not the NIT (two suppliers never share a NIT, BR-SUP-007, but the id is what the order names) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E3: the order of another supplier, a line that does not match, E7: the order not open), UC-PUR-010 (only APROBADA and FACTURADA_PARCIAL orders with a pending quantity are listed); database: the commit-time check of an invoice and its lines, which also refuses an invoice naming another supplier's order (`V20261123150100__pay_invoice_order_supplier`, security review of 6c-1, L1; TC-PAY-003-23); UC-INT-003 (`CON_OC`: only the supplier's own `APROBADA` and `FACTURADA_PARCIAL` orders are suggested; TC-INT-003-04), UC-INT-004 (A1; TC-INT-004-03), increment 10b, built 2026-11-27/28 |
| Related / Conflicts | BR-PUR-004, BR-SUP-007 |
| Last reviewed | 2026-11-28 (10b built: Enforced by) |

### BR-PUR-006: Content of a purchase order
| Field | Value |
|---|---|
| Statement | A purchase order is in quetzales (GTQ) and has a branch that is active, an optional cost centre that is active, an order date not after today whose year is the year of its number, a required date not before the order date, and 1 to 50 lines; each line is INVENTARIO (naming an active product of kind PRODUCTO), ACTIVO_FIJO or GASTO (each with a description), with a quantity and a unit price above zero (since slice 12c, in the line's presentation and per presentation, with the base quantity they give, BR-PUR-008), and its amount is quantity times unit price rounded half up to the cent, from 1 cent to Q10,000,000,000.00; the order's total is the sum of its lines' amounts. The branch, cost centre and products are checked when the draft is saved and again when it is submitted. |
| Source | Prototype form `bba34NewPO` L7315 and `validate` L7308 (kinds, product for Inventario, description otherwise, quantity and price above zero), `productOptions` L7290 (PRODUCTO only), `cents` L7283 (floating point, not ported: ADR-0005). Designed with increment 6b: user, 2026-11-23 (approved the 6b list, 'continue'): GTQ only, the active checks, the dates, the 50-line and amount bounds |
| Status | Draft |
| Enforced by | UC-PUR-003 (E2, E3), UC-PUR-004 (E2, E3: the date stays in the number's year), UC-PUR-005 (E5); database: the line checks, the generated amount and the totals check at commit (TC-PUR-005-08) |
| Related / Conflicts | BR-INV-003 (an INVENTARIO line names a PRODUCTO, never a SERVICIO), BR-INV-010 (it bars an inactive product from new transfers; this rule adds the same refusal for purchase orders), BR-NUM-002 (the number's year), BR-DIM-001, BR-PUR-001, BR-PAY-009 (the content of a supplier invoice) |
| Last reviewed | 2026-12-07 (slice 12c stage 2: the line's presentation, BR-PUR-008); 2026-11-23 |

### BR-PUR-007: Only active suppliers on purchase orders
| Field | Value |
|---|---|
| Statement | A purchase order names a supplier whose status is ACTIVO when it is created, changed, submitted, reviewed and authorised; a supplier in any other status refuses the action. |
| Source | Prototype: the form offers active suppliers only (L7277), `validate` checks only that the supplier exists (L7308), and no transition checks it (L7317-7318). Designed with increment 6b: user, 2026-11-23 (approved the 6b list, 'continue') |
| Status | Draft |
| Enforced by | UC-PUR-003 (E3), UC-PUR-004 (E2), UC-PUR-005 (E4), UC-PUR-006 (E4), UC-PUR-007 (E5) |
| Related / Conflicts | BR-SUP-003 (only ACTIVO suppliers can be used by purchases), BR-PAY-001 (its sibling for supplier invoices) |
| Last reviewed | 2026-11-23 |

### BR-PUR-008: The presentation of a purchase line
| Field | Value |
|---|---|
| Statement | An INVENTARIO line of a purchase order or of a supplier invoice copies its item's purchase presentation and units (BR-INV-016) when it is saved, unless the line says it is in the base unit (Unidad, 1), which a remainder that is not a whole presentation needs. An ACTIVO_FIJO or GASTO line is in Unidad with 1. The line states its quantity in presentations and its price per presentation, IVA included; it stores the base quantity they give (presentations times units), which is what the stock, the order's billing, its pending quantity and every other quantity count, and its amount is presentations times the price, rounded half up once. A later change of the card never changes a line already written. |
| Source | User decisions B2 (2026-12-01: a presentation and a factor on purchase lines), c-60 a (one presentation per item, which each line copies), the 12c list's decision 2 approved by the user 2026-12-07 (a line in the card's presentation or in the base unit); V136 captures new lines in units (`line(p)` L13517, `factor:1, pack:'Unidad'`), which c-60 a goes beyond |
| Status | Draft |
| Enforced by | UC-PUR-003, UC-PUR-004 (the copy, `inBaseUnit`, E2 on the base quantity), UC-PUR-002 and UC-PUR-010 (shown), UC-PAY-003 (the copy at recording; the pending and the stock in base units), UC-PAY-002 (shown); UC-INT-003 (an order's pending amount per presentation); database: the lines' `presentation`, `factor`, generated `presentation_quantity` and `amount` and their checks (`V20261207210200__pur_line_presentation`); TC-PUR-003-10, TC-PUR-010-05, TC-PAY-003-39; slice 12c stage 2 |
| Related / Conflicts | BR-INV-016, BR-PUR-006 and BR-PAY-009 (the lines' content), BR-PUR-004 (billing in base units), the comparison of an invoice with its order per base unit (slice 12c stage 3) |
| Last reviewed | 2026-12-07 |
