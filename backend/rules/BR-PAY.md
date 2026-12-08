# BR-PAY: Payables

### BR-PAY-001: Only active suppliers can be invoiced
| Field | Value |
|---|---|
| Statement | A supplier invoice is recorded only for a supplier of the company whose status is ACTIVO at the moment of recording, read under the supplier's lock; a supplier in any other status refuses the invoice. |
| Source | Prototype `postInvoice20` L6055 (chain `invoiceWorkspace` L6049, `bba20PostInvoice` L6070), the entry guard L6268 ("Proveedor no autorizado…") and the modal's guards L5938, L5939. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): checked under the supplier's lock, so a deactivation and an invoice serialise (BR-SUP-002) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E4); UC-INT-003 (`BLOQUEADA`, `SUPPLIER_NOT_ACTIVE`: a row of a supplier not `ACTIVO` is not recordable; TC-INT-003-02), increment 10b, built 2026-11-27; UC-PAY-012 (checked again at the authorisation, E4), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-SUP-003, BR-PUR-007 (its sibling for purchase orders), BR-SUP-002 (the other side of the same lock), BR-PAY-014 (its sibling for payments) |
| Last reviewed | 2026-11-28 (10b built: Enforced by) |

### BR-PAY-002: Duplicate supplier invoices are rejected
| Field | Value |
|---|---|
| Statement | A supplier invoice is refused when a live (not voided, not discarded) invoice of the same supplier has the same DTE series and the same DTE number, both compared ignoring case, or when a live invoice of the company, of any supplier, carries the same DTE authorisation; a voided or discarded invoice's series, number and authorisation can be recorded again. An invoice waiting for its authorisation (BR-PAY-021) is live. |
| Source | Prototype `postInvoice20` L6055 (same supplier and document text, case-insensitive). Law: a FEL document is identified by serie and número (Reglamento IVA art. 30, SAT). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): series and number as two fields, live invoices only. Widened by the user, 2026-11-28 (fix round of increment 10b, L3 of its security review): no two live invoices of a company share a DTE authorisation, held by a partial unique index; the code (`PAY_DUPLICATE_AUTHORIZATION`, a new code rather than `PAY_DUPLICATE_INVOICE` with a field: that one means "of the supplier" and always names the invoice) is Claude's choice. Revised with slice 12c (list approved by the user 2026-12-07): a discarded invoice (BR-PAY-023) frees its DTE, a waiting one keeps it |
| Status | Draft |
| Enforced by | UC-PAY-003 (E9; E17 since 2026-11-28, TC-PAY-003-32, TC-PAY-003-33); database: the partial unique indexes `supplier_invoice_dte_uq` on `(tenant_id, supplier_id, dte_series_key, dte_number_key) WHERE status NOT IN ('ANULADA', 'DESCARTADA')`, the keys the upper-cased series and number (TC-PAY-003-13), and, since 2026-11-28, `supplier_invoice_dte_authorization_uq` on `(tenant_id, dte_authorization) WHERE status NOT IN ('ANULADA', 'DESCARTADA') AND dte_authorization IS NOT NULL` (`V20261128120000__pay_dte_authorization_uq`; the authorisation is a `uuid`, one canonical form; TC-PAY-003-32), whose refusal at the insert, when two suppliers' invoices of one authorisation are recorded at the same moment, the service answers with the same code, never a `500` (TC-PAY-003-33); UC-INT-003 (`DUPLICADA`), UC-INT-004 (E3, E6), UC-INT-005 (E4, E5), designed with increment 10b (2026-11-27), backend built 2026-11-28 (stage 2: UC-PAY-003's check under the supplier's lock, and the record's check after it of another live invoice of the DTE by its authorisation; TC-INT-004-11, TC-INT-005-03; since the fix round of 2026-11-28 purchasing refuses another live invoice of the authorisation itself, TC-INT-004-15, TC-INT-005-13): a received DTE is checked by its series and number, and by its authorisation (BR-INT-004); since slice 12c stage 3 both indexes leave out `DESCARTADA` too (`V20261207234400__pay_waiting_invoice`; TC-PAY-015-02); UC-PAY-015 (a discarded invoice frees its DTE; TC-PAY-015-01), slice 12c stage 3 |
| Related / Conflicts | BR-PAY-011 (a void frees the series, the number and the authorisation); BR-INT-004 (a received DTE is a duplicate of a live invoice with its authorisation too, which this rule now states for every invoice) |
| Last reviewed | 2026-12-07 (slice 12c stage 3: a discarded invoice is not live); 2026-11-28 (10b fix round: the authorisation, the user's decision) |

### BR-PAY-003: Credit check on credit purchases
| Field | Value |
|---|---|
| Statement | When a supplier's credit limit is above zero, an invoice is refused when the supplier's payables balance plus the invoice's total (IVA included) exceeds the limit; the balance is the stored one (its live invoices less its posted payments), read under the supplier's lock, so two invoices of one supplier are checked one after the other. A posted payment frees credit; a payment pending approval does not. A limit of zero means no limit. The check runs when an invoice posts: at its recording, or at the authorisation of a waiting invoice (BR-PAY-022), which uses no credit while it waits. |
| Source | Prototype `postInvoice20` L6059 (credit invoices only; the prototype's cash invoices are not ported, every invoice here is a payable). Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the stored balance `supplier_balance` and the lock. Revised with the design of increment 6c-2 (2026-11-23): the balance is lowered by posted payments only (BR-PAY-018) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E10); UC-PAY-012 (E7; TC-PAY-012-05), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-SUP-008 (the supplier's credit terms), BR-SUP-002 (the same balance), BR-PAY-018 (a posted payment lowers it), BR-PAY-019 (a voided one raises it back) |
| Last reviewed | 2026-12-07 (slice 12c stage 3: checked when posting); 2026-11-23 |

### BR-PAY-004: ISR withheld at invoice time
| Field | Value |
|---|---|
| Statement | When a supplier in the Opcional Simplificado regime is set to automatic withholding and not paid directly, the ISR of BR-TAX-009 is computed on the invoice base without IVA and booked with the invoice: on a credit invoice as a separate AJ entry reducing the payable, on a cash invoice by paying the bank only the total less the retention. |
| Source | Prototype `calcISR20` L6006 (winner over `calcISR` L5912), booking L6061, L6064-6065; the retention account is the supplier's `ctaRetISR` with fallback 2118 (L6060) while SAT payments debit 2106 (L5893) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-009 (per-invoice versus per-month basis is open), BR-COA-002 (conflict #1; its ISR part decided 2026-12-02, a-01 c: the ISR withheld goes to 211020204 «Retenciones por pagar»), BR-PAY-005. The supplier payment itself deducts nothing (BR-PAY-006). Until withholding is built, BR-PAY-010 refuses the invoices of every supplier this rule would withhold from (user, 2026-11-23) |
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

### BR-PAY-006: Content of a supplier payment
| Field | Value |
|---|---|
| Statement | A supplier payment pays one supplier of the company, in quetzales (GTQ): 1 to 50 of that supplier's recorded (CONTABILIZADA) invoices, each named once with an amount from 1 cent to what is available on it (BR-PAY-013); from an active bank account of the company in GTQ, whose ledger account it credits; by one of CHEQUE, TRANSFERENCIA, ACH or ELECTRONICO; with a reference of 1 to 40 letters, digits, dashes, slashes and spaces, entered when it is prepared (the cheque number for a cheque; for the other methods the bank's reference of the transfer, loaded at the bank and awaiting release); dated not after today (Guatemala), not before 2026-01-01 and not before the latest invoice date among its invoices, the year of its date being the year of its PAG number; with optional notes of up to 500 characters. It withholds nothing (no ISR or IVA). |
| Source | Prototype `bba18PostPayment` L5837 (wrapper L5940 only refreshes), modal `bba18PayInvoice` L5835-5836 (one invoice, partial amounts, reference required). Revised with the design of increment 6c-2 (2026-11-23; the 6c list approved by the user, the fork answered "prepare, then approve"; the reference at preparation answered by the user, "At prepare"): several invoices of one supplier, a bank account of the treasury master instead of a ledger account picked by name, the reference's format and the dates (Claude's choices, Draft, to be confirmed with the slice) |
| Status | Draft |
| Enforced by | UC-PAY-008 (E2, E3, E4), UC-PAY-009 (E6: the bank account still active); database: `supplier_payment_guard` (an active bank account and its ledger account at the insert) and `supplier_payment_lines_agree` (the lines, the total, the supplier's invoices dated on or before the payment) (TC-PAY-009-09) |
| Related / Conflicts | BR-PAY-013 (the amounts), BR-PAY-016 (the cheque number), BR-PAY-017 (preparation and approval), BR-PAY-018 (the posting, where the open period is checked: BR-JRN-004), BR-APR-001 (the PAY plan), BR-TRE-002 (the bank account), BR-NUM-002 (the PAG number's year), BR-PAY-004 (no withholding until it is built) |
| Last reviewed | 2026-11-23 |

### BR-PAY-007: Payables aging
| Field | Value |
|---|---|
| Statement | A supplier invoice is due on its invoice date plus the supplier's credit days read when it is recorded, stored with the invoice and never recomputed (a supplier with 0 credit days is due on the invoice date); at a date `asOf`, each open invoice is aged by the days past its due date: current (not yet due, 0 days or less), 1-30, 31-60, 61-90 or over 90 days. At `asOf`, an invoice counts when it is dated on or before `asOf`, posted (read in its current state, as a payment is: since slice 12c a waiting or discarded invoice never counts, and one authorised or recorded after its date counts from its invoice date, the date of its entry) and not voided on or before `asOf`, with its balance at that date: its total less the amounts of the payments applied to it that are dated on or before `asOf` and posted, and not voided on or before `asOf` (the void's business date); a payment pending approval or rejected never counts. |
| Source | Prototype `dueInfo` L3791 via `apView` L3792 (`VISTAS.cxp` L5843); supplier detail L5761-5762. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the due date frozen at recording; the prototype's default of 30 days when `diasCredito` is 0 (a supplier with 0 days aged as 30) and its fixed reference date 2026-08-18 are not ported. Revised with the design of increment 6c-2 (2026-11-23): the payments' clause, mirroring the invoice's, so the aging at today equals the stored balance. Revised with slice 12c (list approved by the user 2026-12-07): by the posting's date, `posted_at`; invoices recorded before 12c take their recording's time. Revised again by the user, 2026-12-07 (after the merges, the demo's statement of account): an invoice counts from its invoice date once posted, so the aging at a past date ties to the ledger, whose entry carries the invoice date, and a payment dated before its invoice was recorded cannot leave a cut negative |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 6: the due date is stored), UC-PAY-005 (main flow, A1); the payments' clause tested with increment 6c-2 under UC-PAY-010 (TC-PAY-010-08); UC-REP-003 (`payables` before today: the aging's total at the date; TC-REP-003-07), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); UC-PAY-030 (slice 15a, statements of account, backend built 2026-12-07); UC-PAY-005 (a waiting invoice not counted, slice 12c stage 3; an invoice recorded after its date counted from it, TC-PAY-005-03 as rewritten again 2026-12-07); UC-PAY-030 (TC-PAY-030-04) |
| Related / Conflicts | BR-CLI-006 ages receivables differently (conflict #7 is about receivables only) |
| Last reviewed | 2026-12-07 (the user: from the invoice date once posted; TC-PAY-005-03, TC-PAY-030-04); 2026-12-07 (slice 12c stage 3: by the posting's date); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-23 |

### BR-PAY-008: IVA on a supplier invoice
| Field | Value |
|---|---|
| Statement | A supplier invoice claims IVA credit only when its supplier's IVA regime is GENERAL_12, its DTE type is not FPEQ, and the invoice says so. Each line's amount (quantity times unit price, IVA included, rounded half up to the cent) is split per line: with IVA credit, the line's base is round half up (amount × 10 000 / (10 000 + rate in basis points)) and its IVA is the amount minus the base; without it, the base is the whole amount and the IVA is 0 (the IVA is part of the cost). The rate is the IVA rate in force on the invoice date, read from the tax parameters (`tax.api`), and the invoice stores the rate it used. The invoice's base, IVA and total are the sums of its lines'. |
| Source | Prototype `splitTax20` L6005, `desglosar` L694-697 (base = round(gross / 1.12), per line in the bba20 path L6046), default "Sí" for GENERAL_12 (L6039). Revised with increment 6c: user, 2026-11-23 (approved the 6c list). **Rests on two answers still pending on the answer page: a-04 (whether the split is per line or per document) and c-14 (how the IVA rate is kept as a dated parameter)**; this rule stays Draft until both are answered, and a different answer changes the rounding or where the rate is read, not the regime condition. Revised by the user 2026-11-28 (slice 11a-1, decision D1): the invoice stores its DTE type, and an FPEQ gives no credit whether recorded by hand or from the import (BR-TAX-006) |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 5, E6), UC-PAY-002 (the split shown per line); UC-INT-005 (each bulk invoice through UC-PAY-003's own code, since 10b stage 2; TC-INT-005-02); database: the line checks with the stored rate (TC-PAY-003-23); UC-REP-001 (the purchases book shows each invoice's stored bases and IVA, nothing recomputed; TC-REP-001-02), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); UC-REP-001 (the FPEQ refused with credit on a hand-recorded invoice, UC-PAY-003 E6 as widened, TC-REP-001-08; the database check `dte_type = 'FPEQ'` implies no credit), designed 2026-11-28 (slice 11a-1), built 2026-11-28 (stage 1 of slice 11a-1; the database check `supplier_invoice_fpeq_vat_ck`, migration `pay_invoice_dte_type_supplier`); the form's "Factura pequeño contribuyente" turns the credit off, web 2026-11-28 (stage 1, TC-REP-001-14); the book's columns on screen 2026-11-30 (TC-REP-001-01); UC-PAY-012 (checked again at the authorisation, E4), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-TAX-001 (the rate), BR-TAX-006 (a small taxpayer's invoice gives no credit), BR-TAX-016 (no credit from simplified regimes), BR-SAL-005 (sales back IVA out of a total the same way; conflict #4 is about batch billing), BR-INV-011 (the base is the stock's value) |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 stage 1 built: Enforced by); 2026-11-28 (slice 11a-1, the user's decisions D1 and D3: Statement and Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by); 2026-11-23 |

### BR-PAY-009: Content of a supplier invoice
| Field | Value |
|---|---|
| Statement | A supplier invoice is in quetzales (GTQ) and has a supplier, a DTE type (FACT, FCAM or FPEQ), a DTE series and number (each 1 to 20 of letters, digits and dashes), an optional DTE authorisation (a UUID), an invoice date not after today (Guatemala) and not before 2026-01-01 (the first date of the IVA rate on record) whose year is the year of its number, an active branch, an optional active cost centre, an optional active business line and an optional active project, and 1 to 50 lines. Each line is INVENTARIO (naming an active product of kind PRODUCTO, no account), ACTIVO_FIJO or GASTO (each with a description and an account); its quantity and unit price are above zero (since slice 12c, in the line's presentation and per presentation, with the base quantity they give, BR-PUR-008), and its amount is from 1 cent to Q10,000,000,000.00. The account of an ACTIVO_FIJO or GASTO line is an active posting account of the chart that no system role names, that is not in the group (same parent account) of the account the role RECEIVABLES, SUPPLIERS or INVENTORY names, and that is not a bank account's ledger account (active or not); from slice 12a (designed 2026-12-01) it is also none an item or a catalogue node names as inventory, sales or cost, nor in the group of one it names as inventory (BR-INV-015). The period of the invoice date must be open. |
| Source | Prototype `invoiceWorkspace20` L6049 ("hasta 50 líneas"), `postInvoice20` L6054-6058, `validateLine20` L6052. Revised with increment 6c: user, 2026-11-23 (approved the 6c list): the line account's test is the bank-movement counterpart test (BR-TRE-005) with cash refused too; the date floor follows the IVA rate on record (BR-TAX-001); business line and project added by the user, 2026-11-23 (the header names them, optional, as the cost centre, and they reach every entry line). The DTE type added by the user, 2026-11-28 (slice 11a-1, decision D1: the purchases book's "Tipo Doc." and small taxpayer's column) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E2, E3, E12; E3's accounts of items and nodes, BR-INV-015, built 2026-12-02 with slice 12a stage 3, TC-PAY-003-35); UC-INT-004 (UC-PAY-003's parser, `purchasing.api.SupplierInvoices.parse`) and UC-INT-005 (each bulk invoice through UC-PAY-003's own code), since 10b stage 2; UC-REP-001 (the DTE type required, UC-PAY-003 E2 as widened, TC-REP-001-07), designed 2026-11-28 (slice 11a-1), built 2026-11-28 (stage 1 of slice 11a-1; the column `supplier_invoice.dte_type` and its check, migration `pay_invoice_dte_type_supplier`); the form's "Tipo de DTE", web 2026-11-28 (stage 1, TC-REP-001-14); UC-PAY-012 (checked again at the authorisation, E4), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-JRN-004 (open period), BR-TRE-005 (the same account test for a bank movement's other side), BR-PUR-006 (the content of a purchase order), BR-INV-003, BR-NUM-002 (the number's year), BR-TAX-001, BR-SUP-010 (the same stance for the supplier's own payables and IVA accounts), BR-INV-015 (the accounts of items and nodes) |
| Last reviewed | 2026-12-07 (slice 12c stage 2: the line's presentation, BR-PUR-008); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-28 (slice 11a-1 stage 1 built: Enforced by); 2026-11-28 (slice 11a-1, the user's decisions D1 and D3: Statement and Enforced by); 2026-11-23 |

### BR-PAY-010: No invoice of a supplier whose ISR must be withheld
| Field | Value |
|---|---|
| Statement | Until ISR withholding is built, a supplier invoice is refused when the supplier does not pay its ISR directly (`isrPaidDirectly` false) and either its ISR withholding mode is AUTO or MANUAL or its ISR regime is OPCIONAL_SIMPLIFICADO or NO_RESIDENTE. |
| Source | User, 2026-11-23 (approved the 6c list; confirmed the regime clause): the 6c fork answered, a supplier that needs ISR withholding is refused until withholding is built, so no invoice is posted without the withholding the law asks for (BR-TAX-009). Stays Draft: when it ends rests on the unanswered a-01 and a-15..a-17 (the withholding questions) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E5); UC-INT-003 (`BLOQUEADA`), UC-INT-004 and UC-INT-005 (the analysis, and UC-PAY-003's check under the supplier's lock), since 10b stage 2; UC-PAY-012 (checked again at the authorisation, E4), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-PAY-004 (the withholding this rule waits for; when it is built this rule is retired), BR-TAX-009, BR-SUP-008 |
| Last reviewed | 2026-11-23 |

### BR-PAY-011: Voiding a supplier invoice
| Field | Value |
|---|---|
| Statement | A posted (CONTABILIZADA) supplier invoice is voided, with a reason of 1 to 500 characters, by a person with `supplier_invoice.void`, only while nothing is paid on it (no posted payment applies to it: its balance equals its total), no payment pending approval applies to it, and, for each of its inventory lines, no movement of another document follows its stock entry of that product at that branch (a supplier invoice whose stock there is all taken out does not count, BR-INV-012). The void reverses its journal entry on the entry's date (a closed period refuses it, BR-JRN-005), takes its stock out at exactly the quantity and value it put in (BR-INV-012), gives its order's lines back the quantity they invoiced (the order returns to FACTURADA_PARCIAL or APROBADA, BR-PUR-004), lowers the supplier's balance by its total, and leaves the invoice listed as ANULADA, which is terminal. An invoice that waits for its authorisation is not voided: it is discarded (BR-PAY-023). |
| Source | Not in the prototype (no purchase document is voided there, inventory section 8; the UI text "No se borra; se reversa" L5796). Designed with increment 6c: user, 2026-11-23 (approved the 6c list: "voids with limits"); the undone purchase excepted by the user the same day (BR-INV-012 revised). Revised with the design of increment 6c-2 (2026-11-23; finding L2 of the security review of 6c-1): a pending payment refuses the void too, under the invoice's lock and by the database at commit |
| Status | Draft |
| Enforced by | UC-PAY-004 (E3, E4, E5, E6, E12; TC-PAY-004-11; E4 and E12 since increment 6c-2, tested under UC-PAY-008 and UC-PAY-010: TC-PAY-008-15, TC-PAY-010-03); database: `supplier_invoice_payments_hold`, run by the invoice's commit-time check when it changes (migration `V20261123160200__pay_supplier_payment`); UC-PAY-004 E3 refuses a waiting or discarded invoice (`PAY_INVOICE_STATUS_INVALID`, TC-PAY-015-03), slice 12c stage 3 |
| Related / Conflicts | BR-JRN-014 (a document's entry is voided from the document), BR-INV-012, BR-PUR-004, BR-PAY-002 (a voided invoice's DTE can be recorded again), BR-TRE-006 (the same stance for a bank movement), BR-PAY-013 (what a payment holds), BR-PAY-019 (a voided payment frees the invoice); BR-APR-007 (its author cannot void it, the user's decision 2026-11-25) |
| Last reviewed | 2026-12-07 (slice 12c stage 3: posted invoices only); 2026-11-23 |

### BR-PAY-012: Posting a supplier invoice
| Field | Value |
|---|---|
| Statement | Posting a supplier invoice, at its recording or, for an invoice that waited, at its authorisation (BR-PAY-021, BR-PAY-022), posts one journal entry of type CO in the same transaction, dated the invoice date: one debit line per invoice line for its base (an INVENTARIO line on its product's inventory account, BR-INV-015: the account fixed on the product, which the recording fixes under the product's lock before it posts when the product has none, from its own, else its nearest node's, else the INVENTORY role's account; an ACTIVO_FIJO or GASTO line on its own account), one debit line for the invoice's IVA (when above zero) on the supplier's own IVA credit account or, when it has none, the account of the VAT_CREDIT role, and one credit line for the total on the supplier's own payables account or, when it has none, the account of the SUPPLIERS role; lines of the same account are not merged. A role the posting needs that names no account refuses the invoice. An INVENTARIO line's entry line carries its product's effective business line (its own, else its nearest node's) when it has an active one (BR-DIM-002), else the invoice's; every other dimension of every line is the invoice's. |
| Source | Prototype `postInvoice20` L6060-6066 (debit per account of the line base, IVA to `p.ctaIVA` or `CTA.IVA_CREDITO`, credit `p.ctaCXP` or `CTA.PROVEEDORES`); the prototype groups lines by account, not ported (one journal line per invoice line keeps the audit trail line by line). Designed with increment 6c: user, 2026-11-23 (approved the 6c list; the supplier's own accounts per BR-SUP-006 as written) Revised with slice 12b (user, 2026-12-02, review 4j: posting per item; the item's business line on its lines; V136 `registrarVenta29` L7453 and the local invoice's `plan()` L13633). Revised with slice 12c (list approved by the user 2026-12-07): it posts at the recording or at the authorisation; the entry keeps the invoice date |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 9, E11, E16); UC-INT-005 (each bulk invoice through UC-PAY-003's own code, since 10b stage 2); from slice 12b UC-PAY-003 step 8 (`inventory.api.ItemAccounts.fixInventory`) and the database's `supplier_invoice_entry_agrees` (each INVENTARIO line's entry line debits its product's fixed account); UC-INV-015 (the history reads the inventory lines of the live invoices; slice 12a-2 stage 3, built 2026-12-03, TC-INV-015-02); UC-PAY-012 (the authorisation posts the same entry under the same locks; TC-PAY-012-01), slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-COA-007 (refines it: a supplier's own payables or IVA account, when set, is posted instead of the role's; empty means the role's at posting time), BR-SUP-006 (the supplier's accounts are optional), BR-SUP-010 (which own accounts may be posted: beside the role's), BR-NUM-001 (type CO), BR-JRN-014, BR-INV-015 (the account of an INVENTARIO line and its business line, slice 12b), BR-DIM-002 |
| Last reviewed | 2026-12-07 (slice 12c stage 3: at recording or at authorisation); 2026-12-02 (slice 12b designed: Statement, Source, Enforced by); 2026-11-23 |

### BR-PAY-013: Pending payments hold their amounts
| Field | Value |
|---|---|
| Statement | The balance of a supplier invoice is its total less the amounts of its posted (CONTABILIZADO) payments, computed and never stored (a voided invoice's is 0); what a payment may take from it is that balance less the amounts of its other payments pending approval. A payment's amount for an invoice is checked against it under the invoice's lock when the payment is prepared and again when it is approved, and the database refuses at commit any invoice whose posted and pending payments together exceed its total, so two pending payments never pay one invoice twice. A rejected or voided payment holds nothing. |
| Source | Designed with increment 6c-2 (2026-11-23, Claude's choice 4 and 15, Draft, to be confirmed with the slice). The prototype pays one invoice at once with `0 < amount <= saldo` and floors the balance at 0 (`bba18PostPayment` L5837) |
| Status | Draft |
| Enforced by | UC-PAY-008 (step 7, E5), UC-PAY-009 (step 6), UC-PAY-001 (`balance`, `pendingPayments`, `open`, revised with 6c-2), UC-PAY-002 (`balance`); database: `supplier_invoice_payments_hold`, the deferred check of the amounts on `supplier_payment_line` and `supplier_payment`, which locks the invoice (TC-PAY-008-03, TC-PAY-008-14, TC-PAY-009-09) |
| Related / Conflicts | BR-PAY-006, BR-PAY-011 (an invoice with a pending or posted payment is not voided), BR-PAY-007 (the balance at a date), BR-PAY-017 |
| Last reviewed | 2026-11-23 |

### BR-PAY-014: Only an active supplier is paid
| Field | Value |
|---|---|
| Statement | A supplier payment is prepared and approved only while its supplier is ACTIVO, read under the supplier's lock each time; a supplier back in approval after a sensitive change (BR-SUP-001, its bank details and tax fields among them) is not paid until it is approved again, and its pending payments wait or are rejected. |
| Source | Designed with increment 6c-2 (2026-11-23, Claude's choice 5, Draft): the sensitive list of BR-SUP-001 exists so that a changed bank account is not paid before a second person approves it. The prototype's modal does not check the supplier's status (`bba18PostPayment` L5837) |
| Status | Draft |
| Enforced by | UC-PAY-008 (E6), UC-PAY-009 (E4) |
| Related / Conflicts | BR-PAY-001 (its sibling for invoices), BR-SUP-001, BR-SUP-003, BR-PUR-007, BR-PAY-020 (refines it: the payee unchanged since the preparation) |
| Last reviewed | 2026-11-23 |

### BR-PAY-015: Electronic payments need verified bank details
| Field | Value |
|---|---|
| Statement | A supplier payment by TRANSFERENCIA, ACH or ELECTRONICO is prepared and approved only while the supplier's "datos bancarios verificados" (`bankVerified`) is set, read under the supplier's lock; a CHEQUE needs no verification. |
| Source | Prototype: the supplier's qualification requires `verificadoBancario` for TRANSFERENCIA, ACH and ELECTRONICO (L6825, L6194-6201); the payment modal does not check it (L5835-5837). Designed with increment 6c-2 (2026-11-23, Claude's choice 6, Draft) |
| Status | Draft |
| Enforced by | UC-PAY-008 (E7), UC-PAY-009 (E5) |
| Related / Conflicts | BR-SUP-006 (the qualification), BR-SUP-009 (a change of the bank details clears the mark), BR-PAY-014 |
| Last reviewed | 2026-11-23 |

### BR-PAY-016: A cheque number is used once per bank account
| Field | Value |
|---|---|
| Statement | The reference of a CHEQUE is its number, 1 to 20 digits. Among the supplier payments of one bank account that are not RECHAZADO (pending, posted or voided), a cheque number, compared without its leading zeros ("0123" is "123"), is unique; the references of the other methods keep their format (BR-PAY-006) and need not be unique. A rejected payment frees its cheque number; a voided one keeps it (the cheque was annulled, not reissued). |
| Source | Designed with increment 6c-2 (2026-11-23, Claude's choice 8, Draft): a cheque number used twice is a mistake or a fraud. The prototype does not check the reference (scout 2026-11-23). Digits only, compared without leading zeros: user decision 2026-11-24 (security review of 6c-2, L2: letters, spaces and zeros let one cheque number be entered twice) |
| Status | Draft |
| Enforced by | UC-PAY-008 (E2, E8); database: the trigger `supplier_payment_insert_check` (digits, on insert) and the partial unique index `supplier_payment_cheque_uq` on `(tenant_id, bank_account_id, reference_key) WHERE method = 'CHEQUE' AND status <> 'RECHAZADO'`, the key the digits without leading zeros (migration `V20261124100000__pay_cheque_number_payee`; TC-PAY-008-07, TC-PAY-008-10) |
| Related / Conflicts | BR-PAY-006 (the reference), BR-PAY-019 (a voided payment keeps its number) |
| Last reviewed | 2026-11-24 |

### BR-PAY-017: Preparing and approving a supplier payment
| Field | Value |
|---|---|
| Statement | A supplier payment is prepared by a person with `payment.prepare`, which takes its PAG number and leaves it PENDIENTE_APROBACION with an approval round of one step (ADR-0017); a person with `payment.approve` who did not prepare it either approves it, which posts it (CONTABILIZADO, BR-PAY-018), or rejects it with a reason of 1 to 500 characters (RECHAZADO, terminal, keeping its number). A pending payment is neither changed nor withdrawn: a wrong one is rejected and prepared again. The database ties the status to the round: CONTABILIZADO needs the payment's current round APPROVED, RECHAZADO a REJECTED one. |
| Source | Prototype: role matrix and plan only, not enforced: TESORERIA `payment.prepare` (L6774), FIN_GER `payment.approve` (L6775), plan 'PAY' "Tesorería prepara / Gerencia Financiera autoriza / Tesorería ejecuta", "Quien prepara no debe ser quien autoriza" (L6791); the live modal posts at once. The fork answered by the user with the 6c list (2026-11-23): prepare, then approve through the approval engine. One step for any amount, no edit and no withdrawal: Claude's choices 2 and 3 (Draft) |
| Status | Draft |
| Enforced by | UC-PAY-008 (step 9), UC-PAY-009 (E2, E3), UC-PAY-011 (E2, E3, E4); database: the status guard of `supplier_payment` and the step guard of `approval_step` (TC-PAY-009-09) |
| Related / Conflicts | BR-APR-001 (PAYMENT has one step), BR-APR-002 (the preparer cannot approve or reject), BR-PAY-006, BR-PAY-018, BR-NUM-002 (a rejected payment keeps its number, as a cancelled order); UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-11-23 |

### BR-PAY-018: Posting a supplier payment
| Field | Value |
|---|---|
| Statement | Approving a supplier payment posts one journal entry of type EG in the same transaction, dated the payment date (a missing or closed period refuses the approval, and the payment stays pending): one debit line per paid invoice, in line order, for its amount, on the payables account that invoice's entry credited and carrying that credit line's branch, cost centre, business line and project, which are not refused for being inactive now nor for a dimension the account requires now (BR-JRN-015); and one credit line for the total on the bank account's ledger account, which must be the one read when the payment was prepared (a change refuses the approval). The posting lowers the supplier's stored balance by the total and marks the bank account as having movements (BR-TRE-008). |
| Source | Prototype `bba18PostPayment` L5837 (entry EG, Debe `CTA.PROVEEDORES` "Aplicación factura X", Haber the chosen bank "<METHOD> · <ref>", reference the PAG number). Designed with increment 6c-2 (2026-11-23, Claude's choices 9, 11 and 12, Draft; the stored ledger account answered in the resolutions, R2): the payables account is read from the invoice's own entry, so a supplier whose own account changed between invoice and payment clears the right account. The copied values exempted from the active check: user, 2026-11-23 (BR-JRN-015); and from the required-dimension check: user, 2026-11-24 |
| Status | Draft |
| Enforced by | UC-PAY-009 (step 7, E7, E8; TC-PAY-009-02, TC-PAY-009-03, TC-PAY-009-07, TC-PAY-009-15); database: `supplier_payment_entry_agrees`, run by the payment's deferred check and by `journal_entry_supplier_payment_tg` (TC-PAY-009-09) |
| Related / Conflicts | BR-PAY-012 (the invoice's posting, whose credit line this clears), BR-JRN-004, BR-JRN-013 (the dimensions carried; none filled in, BR-DIM-002), BR-JRN-015 (the copied account and values are not refused for being inactive now, user decision 2026-11-23, nor for a dimension the account requires now, 2026-11-24), BR-JRN-014, BR-NUM-001 (type EG, shared with treasury), BR-PAY-003 (posted payments free credit), BR-TRE-008, BR-TRE-001 (an EG of origin PURCHASING is operating cash flow) |
| Last reviewed | 2026-11-24 |

### BR-PAY-019: Voiding a supplier payment
| Field | Value |
|---|---|
| Statement | A posted supplier payment is voided by a person with `payment.void`, with a reason of 1 to 500 characters: its entry is reversed on the entry's date (a closed period refuses it, BR-JRN-005), its invoices' balances and the supplier's stored balance rise back by its amounts, and it stays listed as ANULADO, which is terminal, keeping its number and its cheque number. Later payments of the same invoices do not limit it. A pending payment is rejected, not voided. |
| Source | Not in the prototype (no payment is voided there; `anularPartida` L758-774 is not wired to payments). Designed with increment 6c-2 (2026-11-23, Claude's choice 13, Draft), the stance of BR-PAY-011 and BR-TRE-006 |
| Status | Draft |
| Enforced by | UC-PAY-010 (E3, E4); database: `supplier_payment_guard` (`CONTABILIZADO` to `ANULADO` only, keeping the entry) and `supplier_payment_entry_agrees` (the entry `VOIDED`) (TC-PAY-009-09) |
| Related / Conflicts | BR-JRN-005, BR-JRN-014, BR-PAY-011 (the invoice's void), BR-PAY-016, BR-TRE-006 (the same stance for a bank movement), BR-PAY-003; BR-APR-007 (its author cannot void it, the user's decision 2026-11-25) |
| Last reviewed | 2026-11-23 |

### BR-PAY-020: A supplier payment is approved only for the payee it was prepared for
| Field | Value |
|---|---|
| Statement | A supplier payment keeps, from its preparation, a fingerprint of its payee as the payment's page shows it (the beneficiary, or the supplier's legal name when it has none; the bank; the account type; the account number), and is approved only while the supplier's current payee has the same fingerprint, read under the supplier's lock; otherwise it stays pending, to be rejected and prepared again. The approval's audit event names the payee paid, its account number masked to its last four characters. A payment prepared before the fingerprint was kept (2026-11-24) has none and is refused too, so it is rejected and prepared again. |
| Source | Security review of 6c-2, finding L1 (2026-11-24, fix requested by the user): BR-PAY-014 stops a payment while its supplier is back in approval after a change of bank details, but once the supplier is approved again a payment prepared for the old account would be approved and sent to the new one, which neither the preparer nor the approver chose. Claude's choice (Draft): a fingerprint of the bank details rather than the supplier's version, which changes for other edits too; the legal name stands in for an empty beneficiary because the page shows it as the payee |
| Status | Draft |
| Enforced by | UC-PAY-008 (step 9: the fingerprint stored), UC-PAY-009 (E11; the audit event, TC-PAY-009-13, TC-PAY-009-14); database: `supplier_payment_insert_check` (a new payment has a fingerprint) and `supplier_payment_guard` (it never changes) (migration `V20261124100000__pay_cheque_number_payee`; TC-PAY-009-09) |
| Related / Conflicts | BR-PAY-014 (refines it: an ACTIVO supplier whose payee changed since the preparation), BR-PAY-015, BR-SUP-001 (a change of bank details restarts the supplier's approval), BR-PAY-017 (a pending payment is not changed: rejected and prepared again) |
| Last reviewed | 2026-11-24 |

### BR-PAY-021: A supplier invoice that differs from its order waits
| Field | Value |
|---|---|
| Statement | A supplier invoice with a difference from its order (BR-PUR-009), or a bulk-recorded received DTE whose supplier has an order open for invoicing (BR-INT-005), is recorded PENDIENTE_AUTORIZACION: it takes its CMP number, is live for duplicates (BR-PAY-002) and holds its lines' base quantities against its order (BR-PUR-004), and its invoice date's period must be open when it is recorded; it posts no entry, moves no stock, owes the supplier nothing, uses no credit (BR-PAY-003), is in no purchases book and takes no payment, and its order's status does not change. It waits until it posts (BR-PAY-022, BR-PAY-023) or is discarded (BR-PAY-023); a month does not close while an invoice dated in it waits (BR-PER-005). |
| Source | User decisions D4 (2026-12-01), c-34 b, c-61 a, c-62 b, c-72 b; the 12c list approved by the user 2026-12-07 with its decision 1 (a bulk row of a supplier with open orders and no exact match waits, c-63 a) |
| Status | Draft |
| Enforced by | UC-PAY-003 (A5; TC-PAY-003-40), UC-PAY-001 and UC-PAY-002 (its status and differences), UC-INT-004 (A4), UC-INT-005 (A3), UC-PUR-009 (E7), UC-PER-003 (E7, `SUPPLIER_INVOICE`); database: the invoice's guard (a waiting invoice inserted with no entry, its own open round submitted by its recorder), its checks (`supplier_invoice_posted_ck`, `supplier_invoice_waiting_ck`) and `supplier_balance_write` (the total added when it posts) (`V20261207234400__pay_waiting_invoice`; TC-PAY-003-43); slice 12c stage 3; UC-PAY-005 (a waiting invoice is in no aging) and UC-PUR-002 (`heldQuantity`), slice 12c stage 3 |
| Related / Conflicts | BR-PUR-009, BR-PAY-022, BR-PAY-023, BR-INV-011 (its stock enters the day it posts), BR-PER-005, BR-PUR-002 (its order is not cancelled), BR-INT-005 |
| Last reviewed | 2026-12-07 |

### BR-PAY-022: Authorising or rejecting an invoice's differences
| Field | Value |
|---|---|
| Statement | A waiting supplier invoice's differences are authorised or rejected, in one decision covering all of them, by a holder of `supplier_invoice.approve` who is not the invoice's recorder, in any round, nor the round's submitter; the decision is refused when the differences, compared again under the order's lock, are not those its round was opened on (their fingerprint, stored at the round's opening). Authorising posts the invoice now with every check of its recording run again under its locks (supplier active and its ISR, IVA credit, credit limit, accounts, items' flags, the invoice date's period), writes each line's base quantity above its order line's pending as its authorised excess, and brings its stock in that day (BR-INV-011); rejecting needs a reason of 1 to 500 characters and leaves the invoice DIFERENCIA_RECHAZADA, waiting for its order's revision. While a revision of the invoice's order is pending, its differences are not authorised (BR-PUR-010, user decision 2026-12-07); an invoice whose differences changed is compared again instead (BR-PAY-023). |
| Source | User decisions D4, c-34 b and c-62 b; the 12c list approved by the user 2026-12-07 (one decision, the recorder barred, the fingerprint after BR-PAY-020's precedent) |
| Status | Draft |
| Enforced by | UC-PAY-012 (E3..E8; TC-PAY-012-01..06), UC-PAY-013 (E3, E4, E6; TC-PAY-013-01..03); the engine's bar of the round's submitter (BR-APR-002); database: the invoice's guard (to CONTABILIZADA from PENDIENTE_AUTORIZACION only with its round APPROVED by the person who posts it, never its recorder; to DIFERENCIA_RECHAZADA only with its round REJECTED by another than its recorder) and the line guard (the excess written once while the invoice waits) (`V20261207234400__pay_waiting_invoice`; TC-PAY-003-43); slice 12c stage 3; slice 12c stage 4, backend: UC-PAY-014 (the comparison again of a rejected invoice: it posts as a recorded one, or waits in a new round) |
| Related / Conflicts | BR-PAY-021, BR-PUR-009, BR-APR-002, BR-PAY-020 (the fingerprint's precedent), BR-PAY-003, BR-PAY-012, BR-INV-011, BR-PUR-004 (the excess) |
| Last reviewed | 2026-12-07 |

### BR-PAY-023: Comparing again and discarding a waiting invoice
| Field | Value |
|---|---|
| Statement | A waiting supplier invoice (PENDIENTE_AUTORIZACION or DIFERENCIA_RECHAZADA) is discarded by a holder of `supplier_invoice.post`, with a reason of 1 to 500 characters: it keeps its number, frees its DTE (BR-PAY-002) and what it held of its order, and posts nothing; DESCARTADA is terminal, and a discard is the only end of an invoice that does not post. A DIFERENCIA_RECHAZADA invoice, or a PENDIENTE_AUTORIZACION one whose differences are no longer those its round was opened on (an approved revision of its order among the causes), is compared again with its order's current content under the order's lock, never while a revision of the order is pending (BR-PUR-010): a waiting invoice's open round is first withdrawn by the person comparing; then with no difference it posts; with a difference a new round opens, submitted by the person comparing, and its recorder's bar still holds. A waiting invoice whose differences are unchanged is not compared: it waits for their authorisation. |
| Source | User decisions c-62 b and the 12c list approved by the user 2026-12-07 (its decisions 4: who discards, and 5: compare again by hand); user decision 2026-12-07 (b): after an approved revision, a waiting invoice whose differences changed is compared again as a rejected one is, nobody retyping it |
| Status | Draft |
| Enforced by | UC-PAY-015 (E1..E4; TC-PAY-015-01..04), slice 12c stage 3; UC-PAY-014 (the comparison again: E2..E6, A1; TC-PAY-014-01..03), slice 12c stage 4; database: the invoice's guard (to DESCARTADA from a waiting status with its discard fields; from DIFERENCIA_RECHAZADA to CONTABILIZADA only with no difference, `supplier_invoice_posting_agrees`; to PENDIENTE_AUTORIZACION only with a new open round) and the partial unique indexes of BR-PAY-002 (`V20261207234400__pay_waiting_invoice`); user decision 2026-12-07 (b): UC-PAY-014 A2 (TC-PAY-014-05..07) and `V20261207235500__pay_compare_waiting_invoice` (from PENDIENTE_AUTORIZACION to CONTABILIZADA on a round the poster withdrew, proved without a difference at commit; to PENDIENTE_AUTORIZACION again with its old round withdrawn by the same person; a withdrawn invoice round only with its discard or its comparison) |
| Related / Conflicts | BR-PAY-021, BR-PAY-022, BR-PAY-002, BR-PAY-011 (a posted invoice is voided, a waiting one discarded); the order's revision of stage 4 |
| Last reviewed | 2026-12-07 |


### BR-PAY-040: A supplier's statement of account
| Field | Value |
|---|---|
| Statement | A supplier's statement of account over a range `from`..`to` (at most 366 days, `to` not after today in Guatemala) shows its opening balance, the payables aging's total of the supplier at `from - 1` (BR-PAY-007), and its closing balance, the aging's total at `to`; between them, the movements dated in the range, on BR-PAY-007's dates: a supplier invoice once posted (a charge of its total, on its invoice date, even when recorded or authorised later; since slice 12c a waiting or discarded invoice, never posted, never appears) and its void (a credit, on the Guatemala date of the void); a posted payment (a credit of its total, on its payment date, never before the date of an invoice it pays: UC-PAY-008 refuses it, E3, TC-PAY-008-09, so a payment's credit never comes before the charge it settles) and its void (a charge, on the date of the void). A payment pending approval or rejected never appears; one approved later shows on its payment date. Movements are ordered by their date, then the time of the event, then the document's id, each with the running balance from the opening. Opening plus charges less credits is the closing, and the closing at today equals the supplier's stored balance (C-004). The open documents are the invoices with a balance at `to`, with their due date and the days past it at `to`. Documents are read in their current state. |
| Source | User, 2026-12-07: answer c-98 b, the approved 15a list (plan section 5f: read with `supplier_invoice.read` and `payment.read`; the id reserved in plan section 5e). Prototype V136 `supplierAccountRows` L6158 and the tab "Estado de cuenta" L6188 (every invoice and payment with a running balance, no range; its CSV disabled, L6271); the range, the opening balance, the voids as dated movements and a working CSV are this rule's (Draft) |
| Status | Draft |
| Enforced by | UC-PAY-030, designed and backend built 2026-12-07 (slice 15a stage 2; the invariant tests in `SupplierStatementApiTest`); TC-PAY-030-04 (a waiting invoice, slice 12c) |
| Related / Conflicts | BR-PAY-007 (its clauses give the balances), BR-PAY-013, BR-SUP-002 (C-004), BR-SAL-032 (the customer's statement) |
| Last reviewed | 2026-12-07 (12c's merge: a waiting or discarded invoice never charged, an invoice charged on its date once posted, BR-PAY-007 as revised by the user; TC-PAY-030-04); 2026-12-07 |
