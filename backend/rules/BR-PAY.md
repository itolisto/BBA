# BR-PAY: Payables

### BR-PAY-001: Only active suppliers can be invoiced
| Field | Value |
|---|---|
| Statement | A supplier invoice is recorded only for a supplier of the company whose status is ACTIVO at the moment of recording, read under the supplier's lock; a supplier in any other status refuses the invoice. |
| Source | Prototype `postInvoice20` L6055 (chain `invoiceWorkspace` L6049, `bba20PostInvoice` L6070), the entry guard L6268 ("Proveedor no autorizado…") and the modal's guards L5938, L5939. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): checked under the supplier's lock, so a deactivation and an invoice serialise (BR-SUP-002) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E4) |
| Related / Conflicts | BR-SUP-003, BR-PUR-007 (its sibling for purchase orders), BR-SUP-002 (the other side of the same lock) |
| Last reviewed | 2026-11-23 |

### BR-PAY-002: Duplicate supplier invoices are rejected
| Field | Value |
|---|---|
| Statement | A supplier invoice is refused when a live (not voided) invoice of the same supplier has the same DTE series and the same DTE number, both compared ignoring case; a voided invoice's series and number can be recorded again. |
| Source | Prototype `postInvoice20` L6055 (same supplier and document text, case-insensitive). Law: a FEL document is identified by serie and número (Reglamento IVA art. 30, SAT). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): series and number as two fields, live invoices only |
| Status | Draft |
| Enforced by | UC-PAY-003 (E9); database: the partial unique index `supplier_invoice_dte_uq` on `(tenant_id, supplier_id, dte_series_key, dte_number_key) WHERE status <> 'ANULADA'`, the keys the upper-cased series and number (TC-PAY-003-13) |
| Related / Conflicts | BR-PAY-011 (a void frees the series and number) |
| Last reviewed | 2026-11-23 |

### BR-PAY-003: Credit check on credit purchases
| Field | Value |
|---|---|
| Statement | When a supplier's credit limit is above zero, an invoice is refused when the supplier's payables balance plus the invoice's total (IVA included) exceeds the limit; the balance is the stored one, read under the supplier's lock, so two invoices of one supplier are checked one after the other. A limit of zero means no limit. |
| Source | Prototype `postInvoice20` L6059 (credit invoices only; the prototype's cash invoices are not ported, every invoice here is a payable). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the stored balance `supplier_balance` and the lock |
| Status | Draft |
| Enforced by | UC-PAY-003 (E10) |
| Related / Conflicts | BR-SUP-008 (the supplier's credit terms), BR-SUP-002 (the same balance) |
| Last reviewed | 2026-11-23 |

### BR-PAY-004: ISR withheld at invoice time
| Field | Value |
|---|---|
| Statement | When a supplier in the Opcional Simplificado regime is set to automatic withholding and not paid directly, the ISR of BR-TAX-009 is computed on the invoice base without IVA and booked with the invoice: on a credit invoice as a separate AJ entry reducing the payable, on a cash invoice by paying the bank only the total less the retention. |
| Source | Prototype `calcISR20` L6006 (winner over `calcISR` L5912), booking L6061, L6064-6065; the retention account is the supplier's `ctaRetISR` with fallback 2118 (L6060) while SAT payments debit 2106 (L5893) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-009 (per-invoice versus per-month basis is open), BR-COA-002 (conflict #1: 2106 versus 2118), BR-PAY-005. The supplier payment itself deducts nothing (BR-PAY-006). Until withholding is built, BR-PAY-010 refuses the invoices of every supplier this rule would withhold from (user, 2026-11-23) |
| Last reviewed | 2026-11-23 |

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
| Statement | A supplier invoice is due on its invoice date plus the supplier's credit days read when it is recorded, stored with the invoice and never recomputed (a supplier with 0 credit days is due on the invoice date); at a date `asOf`, each open invoice is aged by the days past its due date: current (not yet due, 0 days or less), 1-30, 31-60, 61-90 or over 90 days. At `asOf`, an invoice counts when it is dated on or before `asOf` and not voided on or before `asOf`, with its balance at that date. |
| Source | Prototype `dueInfo` L3791 via `apView` L3792 (`VISTAS.cxp` L5843); supplier detail L5761-5762. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the due date frozen at recording; the prototype's default of 30 days when `diasCredito` is 0 (a supplier with 0 days aged as 30) and its fixed reference date 2026-08-18 are not ported |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 6: the due date is stored), UC-PAY-005 (main flow, A1) |
| Related / Conflicts | BR-CLI-006 ages receivables differently (conflict #7 is about receivables only) |
| Last reviewed | 2026-11-23 |

### BR-PAY-008: IVA on a supplier invoice
| Field | Value |
|---|---|
| Statement | A supplier invoice claims IVA credit only when its supplier's IVA regime is GENERAL_12 and the invoice says so. Each line's amount (quantity times unit price, IVA included, rounded half up to the cent) is split per line: with IVA credit, the line's base is round half up (amount × 10 000 / (10 000 + rate in basis points)) and its IVA is the amount minus the base; without it, the base is the whole amount and the IVA is 0 (the IVA is part of the cost). The rate is the IVA rate in force on the invoice date, read from the tax parameters (`tax.api`), and the invoice stores the rate it used. The invoice's base, IVA and total are the sums of its lines'. |
| Source | Prototype `splitTax20` L6005, `desglosar` L694-697 (base = round(gross / 1.12), per line in the bba20 path L6046), default "Sí" for GENERAL_12 (L6039). Revised with increment 6c: user, 2026-11-23 (approved the 6c list). **Rests on two answers still pending on the answer page: a-04 (whether the split is per line or per document) and c-14 (how the IVA rate is kept as a dated parameter)**; this rule stays Draft until both are answered, and a different answer changes the rounding or where the rate is read, not the regime condition |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 5, E6), UC-PAY-002 (the split shown per line); database: the line checks with the stored rate (TC-PAY-003-23) |
| Related / Conflicts | BR-TAX-001 (the rate), BR-TAX-006 (a small taxpayer's invoice gives no credit), BR-TAX-016 (no credit from simplified regimes), BR-SAL-005 (sales back IVA out of a total the same way; conflict #4 is about batch billing), BR-INV-011 (the base is the stock's value) |
| Last reviewed | 2026-11-23 |

### BR-PAY-009: Content of a supplier invoice
| Field | Value |
|---|---|
| Statement | A supplier invoice is in quetzales (GTQ) and has a supplier, a DTE series and number (each 1 to 20 of letters, digits and dashes), an optional DTE authorisation (a UUID), an invoice date not after today (Guatemala) and not before 2026-01-01 (the first date of the IVA rate on record) whose year is the year of its number, an active branch, an optional active cost centre, an optional active business line and an optional active project, and 1 to 50 lines. Each line is INVENTARIO (naming an active product of kind PRODUCTO, no account), ACTIVO_FIJO or GASTO (each with a description and an account); its quantity and unit price are above zero, and its amount is from 1 cent to Q10,000,000,000.00. The account of an ACTIVO_FIJO or GASTO line is an active posting account of the chart that no system role names, that is not in the group (same parent account) of the account the role RECEIVABLES, SUPPLIERS or INVENTORY names, and that is not a bank account's ledger account (active or not). The period of the invoice date must be open. |
| Source | Prototype `invoiceWorkspace20` L6049 ("hasta 50 líneas"), `postInvoice20` L6054-6058, `validateLine20` L6052. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the line account's test is the bank-movement counterpart test (BR-TRE-005) with cash refused too; the date floor follows the IVA rate on record (BR-TAX-001); business line and project added by the user, 2026-11-23 (the header names them, optional, as the cost centre, and they reach every entry line) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E2, E3, E12) |
| Related / Conflicts | BR-JRN-004 (open period), BR-TRE-005 (the same account test for a bank movement's other side), BR-PUR-006 (the content of a purchase order), BR-INV-003, BR-NUM-002 (the number's year), BR-TAX-001, BR-SUP-010 (the same stance for the supplier's own payables and IVA accounts) |
| Last reviewed | 2026-11-23 |

### BR-PAY-010: No invoice of a supplier whose ISR must be withheld
| Field | Value |
|---|---|
| Statement | Until ISR withholding is built, a supplier invoice is refused when the supplier does not pay its ISR directly (`isrPaidDirectly` false) and either its ISR withholding mode is AUTO or MANUAL or its ISR regime is OPCIONAL_SIMPLIFICADO or NO_RESIDENTE. |
| Source | User, 2026-11-23 (approved the 6c list; confirmed the regime clause): the 6c fork answered, a supplier that needs ISR withholding is refused until withholding is built, so no invoice is posted without the withholding the law asks for (BR-TAX-009). Stays Draft: when it ends rests on the unanswered a-01 and a-15..a-17 (the withholding questions) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E5) |
| Related / Conflicts | BR-PAY-004 (the withholding this rule waits for; when it is built this rule is retired), BR-TAX-009, BR-SUP-008 |
| Last reviewed | 2026-11-23 |

### BR-PAY-011: Voiding a supplier invoice
| Field | Value |
|---|---|
| Statement | A recorded supplier invoice is voided, with a reason of 1 to 500 characters, by a person with `supplier_invoice.void`, only while nothing is paid on it (its balance equals its total) and, for each of its inventory lines, no movement of another document follows its stock entry of that product at that branch (a supplier invoice whose stock there is all taken out does not count, BR-INV-012). The void reverses its journal entry on the entry's date (a closed period refuses it, BR-JRN-005), takes its stock out at exactly the quantity and value it put in (BR-INV-012), gives its order's lines back the quantity they invoiced (the order returns to FACTURADA_PARCIAL or APROBADA, BR-PUR-004), lowers the supplier's balance by its total, and leaves the invoice listed as ANULADA, which is terminal. |
| Source | Not in the prototype (no purchase document is voided there, inventory section 8; the UI text "No se borra; se reversa" L5796). Designed with increment 6c: user, 2026-11-23 (approved the 6c list: "voids with limits"); the undone purchase excepted by the user the same day (BR-INV-012 revised) |
| Status | Draft |
| Enforced by | UC-PAY-004 (E3, E4, E5, E6; TC-PAY-004-11) |
| Related / Conflicts | BR-JRN-014 (a document's entry is voided from the document), BR-INV-012, BR-PUR-004, BR-PAY-002 (a voided invoice's DTE can be recorded again), BR-TRE-006 (the same stance for a bank movement) |
| Last reviewed | 2026-11-23 |

### BR-PAY-012: Posting a supplier invoice
| Field | Value |
|---|---|
| Statement | Recording a supplier invoice posts one journal entry of type CO in the same transaction, dated the invoice date: one debit line per invoice line for its base (an INVENTARIO line on the account of the INVENTORY role, an ACTIVO_FIJO or GASTO line on its own account), one debit line for the invoice's IVA (when above zero) on the supplier's own IVA credit account or, when it has none, the account of the VAT_CREDIT role, and one credit line for the total on the supplier's own payables account or, when it has none, the account of the SUPPLIERS role; lines of the same account are not merged. A role the posting needs that names no account refuses the invoice. |
| Source | Prototype `postInvoice20` L6060-6066 (debit per account of the line base, IVA to `p.ctaIVA` or `CTA.IVA_CREDITO`, credit `p.ctaCXP` or `CTA.PROVEEDORES`); the prototype groups lines by account, not ported (one journal line per invoice line keeps the audit trail line by line). Designed with increment 6c: user, 2026-11-23 (approved the 6c list; the supplier's own accounts per BR-SUP-006 as written) |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 9, E11, E16) |
| Related / Conflicts | BR-COA-007 (refines it: a supplier's own payables or IVA account, when set, is posted instead of the role's; empty means the role's at posting time), BR-SUP-006 (the supplier's accounts are optional), BR-SUP-010 (which own accounts may be posted: beside the role's), BR-NUM-001 (type CO), BR-JRN-014 |
| Last reviewed | 2026-11-23 |
