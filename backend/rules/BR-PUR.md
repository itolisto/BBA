# BR-PUR: Purchasing

### BR-PUR-001: PO final approver by amount
| Field | Value |
|---|---|
| Statement | PO subtotal up to Q5,000: final approver COMPRAS_REV; up to Q25,000: LOG_GER; above Q25,000: ADMIN. |
| Source | Prototype `approvalRule` L7285 (single definition), thresholds 500000 and 2500000 cents |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001, BR-APR-002. The code uses the subtotal (quantity times unit price, no IVA term; L7283, L7308-7309), but the same unit value is read as IVA-inclusive on the invoice (L6036, L6038): the IVA basis stays a decision. Seeded demo POs give the middle tier to COMPRAS_REV (L8006), contradicting the function |
| Last reviewed | 2026-11-09 |

### BR-PUR-002: PO status lifecycle
| Field | Value |
|---|---|
| Statement | BORRADOR → PENDIENTE_REVISION → PENDIENTE_AUTORIZACION or APROBADA → FACTURADA_PARCIAL → FACTURADA; any review step may end in RECHAZADA. |
| Source | Prototype `statusText` L7287, `currentStep` L7288, review L7317, authorise L7318, reject L7319, `normalizeOrder` L7727 (the earlier cites L7267 and L7709 are script tags) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PUR-001. The code lets RECHAZADA be set from any status (L7319), wider than "any review step": not ported |
| Last reviewed | 2026-11-09 |

### BR-PUR-003: Quote reference above Q5,000
| Field | Value |
|---|---|
| Statement | A PO whose subtotal exceeds Q5,000 needs a quote reference or a support file name before it can be saved. |
| Source | Prototype validation L7308 (strictly greater than 500000 cents) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PUR-001 (same threshold, same basis question) |
| Last reviewed | 2026-11-09 |

### BR-PUR-004: Partial invoicing
| Field | Value |
|---|---|
| Statement | An invoice line cannot exceed the pending quantity of its PO line; the PO becomes FACTURADA when every line is complete, FACTURADA_PARCIAL when some quantity is invoiced, and APROBADA again when no invoice remains. |
| Source | Prototype `pendingQty` L7720, `isComplete` L7723, `normalizeOrder` L7727, `bba20PostInvoice` L7762 and L7764 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PUR-002. The prototype compares decimal quantities with an epsilon of 1e-6; quantities are integer thousandths here (ADR-0005, already decided) |
| Last reviewed | 2026-11-09 |

### BR-PUR-005: Matching a PO to an invoice
| Field | Value |
|---|---|
| Statement | A PO can be matched to a supplier invoice only for the same supplier NIT, with status APROBADA or FACTURADA_PARCIAL and a pending amount above zero. |
| Source | Prototype `openOrdersForSupplier` L7724 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PUR-004 |
| Last reviewed | 2026-11-09 |
