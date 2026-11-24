# BR-SAL: Sales, invoicing and notes

Final-consumer limit: BR-TAX-004. Legal identity of a DTE: BR-INT-001.

### BR-SAL-001: Cancelling an issued DTE
| Field | Value |
|---|---|
| Statement | An issued DTE can be cancelled through the certifier during the month it was issued and no later than the due date of that month's IVA return; later cancellations need SAT approval, and a DTE already included in the books, a withholding certificate or another SAT filing cannot be cancelled. |
| Source | Prototype: no FEL cancellation exists (see BR-SAL-009). Law: SAT FEL Reglas y Validaciones v2.1 §§3.22.6 and 3.23 and the SAT cancellation manual (SAT technical documents, Oct 2026; the final-consumer branch of §3.22.6 could not be read); AD 13-2018 art. 9 gives the legal basis with no deadline (SAT, VERIFIED) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-007 (a credit note is the route once the cancellation window is over) |
| Last reviewed | 2026-11-09 |

### BR-SAL-002: Credit notes, fiscal flow
| Field | Value |
|---|---|
| Statement | A credit note against an issued invoice goes through request (PENDIENTE), authorisation (AUTORIZADO) and posting (CONTABILIZADO); a full annulment must equal the invoice total, marks the sale ANULADA_CON_NCV, and is refused after the configured window. |
| Source | Prototype `controlCreateFiscalDocument` L3082-3086, entry "Crear nota relacionada" in `verVenta` L3115; accounts 4190, IVA débito and receivable, cash or bank |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-003 (conflict #6), BR-TAX-003, BR-TAX-007. Authorisation has no requester check (L3085): not ported, BR-APR-002 applies |
| Last reviewed | 2026-11-09 |

### BR-SAL-003: Credit and debit notes, partner-notes flow
| Field | Value |
|---|---|
| Statement | A partner credit or debit note goes BORRADOR → AUTORIZADA, is eligible while the note date is not before the invoice and within the configured days, and a full note with motive ANULACION sets the sale ANULADA at once with no separate approval. |
| Source | Prototype `notesView` L3786 (wired `VISTAS.notasSocios` L3900), `finalSaveNote` L3773 and L3775, `finalAuthorizeNote` L3779 and L3783, `noteEligible` L3764; numbers NCV-000001 and NDV-000001; accounts 410301, 210201 and 110201, 110101, 110103 (legacy) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-002 (conflict #6): same business event, different steps, accounts and approvals. BR-TAX-003, BR-COA-002 |
| Last reviewed | 2026-11-09 |

### BR-SAL-004: Credit sales
| Field | Value |
|---|---|
| Statement | A credit sale is allowed only to an ACTIVO customer with credit enabled whose balance plus the sale total, IVA included, stays within the credit limit, and its due date is the sale date plus the customer's credit days (default 30). |
| Source | Prototype `registrarVenta29` L7006 (winner via L7007) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-CLI-003, BR-CLI-005, BR-CLI-006 (conflict #7) |
| Last reviewed | 2026-11-09 |

### BR-SAL-005: IVA on a sale
| Field | Value |
|---|---|
| Statement | A sale total includes IVA: the base is round(total / 1.12) and the IVA is the total minus the base; IVA is zero for an exempt customer. |
| Source | Prototype `desglosar` L694, `registrarVenta29` L7006 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-BIL-002 (conflict #4), BR-TAX-001 |
| Last reviewed | 2026-11-09 |

### BR-SAL-006: Discounts
| Field | Value |
|---|---|
| Statement | A sale discount is a fixed amount that cannot exceed the subtotal and is applied before IVA. |
| Source | Prototype `registrarVenta29` L7006 (error "supera el subtotal"), wrapper L3870 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Whether a discount must appear as its own DTE line is not researched |
| Last reviewed | 2026-11-09 |

### BR-SAL-007: IVA-exempt customers
| Field | Value |
|---|---|
| Statement | A customer exempt from IVA needs an exemption document and a validity date, and sales to it are blocked once the validity has ended. |
| Source | Prototype `qualify29` L6974, `bba29SaveClient` L6993 ("El cliente exento requiere constancia y fecha de vigencia."), `registrarVenta29` L7006 |
| Status | Draft |
| Enforced by | UC-CLI-003 E2 (the document and the date of an exempt customer; TC-CLI-003-07), UC-CLI-004 E3 and A3 (TC-CLI-004-12), designed with increment 7a; the block of a sale after the validity: UC-SAL (7b) |
| Related / Conflicts | BR-SAL-005. The legal basis of exemptions is not researched. BR-CLI-010 (an exemption whose validity has ended cannot be validated), BR-CLI-004 (the exemption and its document and date are sensitive) |
| Last reviewed | 2026-11-24 |

### BR-SAL-008: Period and fiscal year
| Field | Value |
|---|---|
| Statement | A sale needs an open accounting period and a date inside the fiscal year. |
| Source | Prototype `registrarVenta29` L7006 (`periodoDe`) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-004, BR-PER-001 |
| Last reviewed | 2026-11-09 |

### BR-SAL-009: Direct annulment of a sale
| Field | Value |
|---|---|
| Statement | Annulling a sale needs a motive, is refused when a credit sale already has collections, returns the stock, reverses its entries, marks it ANULADA and logs VENTA_ANULADA as CRITICO. |
| Source | Prototype `anularVenta` L1018 (single definition) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-001: the prototype has no FEL cancellation, so this path alone does not cancel the DTE. BR-JRN-005, BR-AUD-002 |
| Last reviewed | 2026-11-09 |
