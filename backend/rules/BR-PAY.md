# BR-PAY: Payables

### BR-PAY-001: Only active suppliers can be invoiced
| Field | Value |
|---|---|
| Statement | A supplier invoice can be booked only for a supplier with status ACTIVO. |
| Source | Prototype `postInvoice20` L6055 (chain `invoiceWorkspace` L6049, `bba20PostInvoice` L6070) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SUP-003, BR-PUR-007 (its sibling for purchase orders, increment 6b) |
| Last reviewed | 2026-11-09 |

### BR-PAY-002: Duplicate supplier invoices are rejected
| Field | Value |
|---|---|
| Statement | A supplier invoice with the same supplier and the same document number, ignoring case, is rejected. |
| Source | Prototype `postInvoice20` L6055 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | A FEL document is identified by serie and número (Reglamento IVA art. 30, SAT): the prototype uses the number only |
| Last reviewed | 2026-11-09 |

### BR-PAY-003: Credit check on credit purchases
| Field | Value |
|---|---|
| Statement | A purchase on credit is rejected when the supplier's balance plus the invoice gross exceeds its credit limit, when the limit is above zero. |
| Source | Prototype `postInvoice20` L6059 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SUP-008 |
| Last reviewed | 2026-11-09 |

### BR-PAY-004: ISR withheld at invoice time
| Field | Value |
|---|---|
| Statement | When a supplier in the Opcional Simplificado regime is set to automatic withholding and not paid directly, the ISR of BR-TAX-009 is computed on the invoice base without IVA and booked with the invoice: on a credit invoice as a separate AJ entry reducing the payable, on a cash invoice by paying the bank only the total less the retention. |
| Source | Prototype `calcISR20` L6006 (winner over `calcISR` L5912), booking L6061, L6064-6065; the retention account is the supplier's `ctaRetISR` with fallback 2118 (L6060) while SAT payments debit 2106 (L5893) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-009 (per-invoice versus per-month basis is open), BR-COA-002 (conflict #1: 2106 versus 2118), BR-PAY-005. The supplier payment itself deducts nothing (BR-PAY-006) |
| Last reviewed | 2026-11-09 |

### BR-PAY-005: Retention records and payment to SAT
| Field | Value |
|---|---|
| Statement | Each withholding creates a retention record PENDIENTE_SAT; paying SAT needs a reference, pays all pending records at once, debits the withholding account and credits the chosen bank, and marks them PAGADA_SAT. |
| Source | Prototype `bba19PayRetentionSAT` L5935, `retentionView` L5934, `VISTAS.retencionesProveedores` L5936, record created L6065 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-009: the prototype issues no certificate to the supplier and sets no filing deadline |
| Last reviewed | 2026-11-09 |

### BR-PAY-006: Supplier payments
| Field | Value |
|---|---|
| Statement | A supplier payment needs an amount above zero and not above the invoice balance, a reference and an open period, uses one of CHEQUE, TRANSFERENCIA, ACH or ELECTRONICO, and debits payables and credits the bank. |
| Source | Prototype `bba18PostPayment` L5837 (wrapper L5940 only refreshes) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-004, BR-APR-001 (PAY plan) |
| Last reviewed | 2026-11-09 |

### BR-PAY-007: Payables aging
| Field | Value |
|---|---|
| Statement | A payable is due on the invoice date plus the supplier's credit days (default 30) and is aged as current, 1-30, 31-60, 61-90 or over 90 days overdue. |
| Source | Prototype `dueInfo` L3791 via `apView` L3792 (`VISTAS.cxp` L5843); supplier detail L5761-5762 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-CLI-006 ages receivables differently |
| Last reviewed | 2026-11-09 |

### BR-PAY-008: IVA on a supplier invoice
| Field | Value |
|---|---|
| Statement | When the IVA credit applies, the base of a gross supplier invoice is round(gross / 1.12) and the IVA is the gross minus the base; otherwise the whole gross is the cost. |
| Source | Prototype `splitTax20` L6005, `desglosar` L694-697 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-001, BR-TAX-016, BR-SAL-005 |
| Last reviewed | 2026-11-09 |

### BR-PAY-009: Directly captured invoices
| Field | Value |
|---|---|
| Statement | A directly captured supplier invoice has at most 50 lines and needs an open period at its date. |
| Source | Prototype L6056-6057 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-004 |
| Last reviewed | 2026-11-09 |
