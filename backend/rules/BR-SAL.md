# BR-SAL: Sales, invoicing and notes

Final-consumer limit: BR-TAX-004. Legal identity of a DTE: BR-INT-001.

### BR-SAL-001: Cancelling an issued DTE
| Field | Value |
|---|---|
| Statement | An issued DTE can be cancelled through the certifier during the month it was issued and no later than the due date of that month's IVA return; later cancellations need SAT approval, and a DTE already included in the books, a withholding certificate or another SAT filing cannot be cancelled. The system lets a sale be voided only until its cancellation deadline, a dated parameter of `tax.api.SalesParameters` (`dteCancellationDeadline`): the last day of the month after the sale's month, standing for the IVA return's due date (Draft, to verify with the accountant); a cancellation the certifier refuses leaves the sale as it was. |
| Source | Prototype: no FEL cancellation exists (see BR-SAL-009). Law: SAT FEL Reglas y Validaciones v2.1 §§3.22.6 and 3.23 and the SAT cancellation manual (SAT technical documents, Oct 2026; the final-consumer branch of §3.22.6 could not be read); AD 13-2018 art. 9 gives the legal basis with no deadline (SAT, VERIFIED). The deadline as a dated parameter marked Draft: ADR-0018 (accepted 2026-11-24), designed with increment 7b-1 (2026-11-24); its value is the design's reading of "the due date of that month's IVA return", not verified law |
| Status | Draft |
| Enforced by | UC-SAL-004 (E5: `SAL_VOID_WINDOW_CLOSED`; E12: `SAL_FEL_CANCEL_REFUSED`), UC-SAL-002 (`voidableUntil`), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-TAX-007 (a credit note is the route once the cancellation window is over), BR-SAL-012 (the void's order), ADR-0018 |
| Last reviewed | 2026-11-24 |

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
| Statement | A credit sale is allowed only to an ACTIVO customer with credit enabled whose receivables balance (BR-CLI-005, sales pending certification included) plus the sale total, IVA included, stays within the credit limit, checked under the customer's lock; its due date is the sale date plus the customer's credit days at issue, frozen on the sale, and receivables are aged from that due date. The consumer final and a cash customer cannot buy on credit; a cash sale needs no credit. |
| Source | Prototype `registrarVenta29` L7006 (winner via L7007; its default of 30 days is not kept: a credit customer has its own days, BR-CLI-003). Conflict #7 decided by the user 2026-11-24, question c-02 answered (a): aging from each sale's due date, the sale date plus the customer's credit days (this rule wins, BR-CLI-006 superseded). Revised with the design of increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 6, A4, E6 `SAL_CREDIT_NOT_ALLOWED`, E7 `SAL_CREDIT_LIMIT_EXCEEDED`), designed with increment 7b-1, backend built 2026-11-25; the aging from the due date: increment 7b-2 |
| Related / Conflicts | BR-CLI-003, BR-CLI-005, BR-CLI-006 (superseded by this rule: conflict #7, decided 2026-11-24), BR-SAL-011 (a pending sale counts), BR-PAY-007 (the same for suppliers) |
| Last reviewed | 2026-11-24 |

### BR-SAL-005: IVA on a sale
| Field | Value |
|---|---|
| Statement | A sale's prices include IVA. Each line's net (its amount less its share of the discount, BR-SAL-006) is split into a base of round half up(net × 10 000 / (10 000 + rate)) at the IVA rate in force on the sale date (BR-TAX-001) and an IVA of the net minus the base; the sale's base and IVA are the sums of its lines'. IVA is zero for an exempt customer, whose base is the whole net. |
| Source | Prototype `desglosar` L694, `registrarVenta29` L7006 (one split of the document's total). Revised with the design of increment 7b-1 (2026-11-24): the split per line at the dated rate, as the supplier invoices do (BR-PAY-008), resting on the same pending answer a-04 (per line or per document); the DTE carries IVA per item |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 5, A7; the database's lines check, TC-SAL-003-24), UC-SAL-002 (the lines' base and IVA), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-BIL-002 (conflict #4, still open: whether contract rates exclude IVA and where batch billing rounds; this revision chooses per line for sales only, on the a-04 assumption), BR-TAX-001, BR-PAY-008, BR-SAL-006 |
| Last reviewed | 2026-11-24 |

### BR-SAL-006: Discounts
| Field | Value |
|---|---|
| Statement | A sale discount is one fixed amount for the whole sale, IVA included, from 0 to the subtotal, applied before IVA: it is shared among the lines in proportion to their amounts, each share rounded half up, the difference to the discount on the line with the largest amount (the first of equals), and no line's share above its amount. |
| Source | Prototype `registrarVenta29` L7006 (error "supera el subtotal"), wrapper L3870; `pintarTotales` L7004 caps the total at 0 instead (not ported). The sharing among lines designed with increment 7b-1 (2026-11-24), so each line's IVA can be split (BR-SAL-005) and the DTE can carry the discount per item |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 5, E2: `OUT_OF_RANGE` on `discount`; TC-SAL-003-04), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-SAL-005. Whether a discount must appear as its own DTE line, or per item, is not researched: to confirm with the certifier (a-11) |
| Last reviewed | 2026-11-24 |

### BR-SAL-007: IVA-exempt customers
| Field | Value |
|---|---|
| Statement | A customer exempt from IVA needs an exemption document and a validity date, and sales to it are blocked once the validity has ended: a sale is refused when the validity is before the sale's date; the exemption's document is kept on the sale as issued. |
| Source | Prototype `qualify29` L6974, `bba29SaveClient` L6993 ("El cliente exento requiere constancia y fecha de vigencia."), `registrarVenta29` L7006 ("La constancia de exención de IVA del cliente está vencida."). The comparison with the sale's date (the DTE's date) designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-CLI-003 E2 (the document and the date of an exempt customer; TC-CLI-003-07), UC-CLI-004 E3 and A3 (TC-CLI-004-12), designed with increment 7a; the block of a sale after the validity: UC-SAL-003 (E8 `SAL_EXEMPTION_EXPIRED`, A7; TC-SAL-003-11), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-SAL-005. The legal basis of exemptions is not researched. BR-CLI-010 (an exemption whose validity has ended cannot be validated), BR-CLI-004 (the exemption and its document and date are sensitive) |
| Last reviewed | 2026-11-24 |

### BR-SAL-008: Period and fiscal year
| Field | Value |
|---|---|
| Statement | A sale needs an open accounting period for its date (checked by the ledger at posting) and a date not after today in Guatemala, not before 2026-01-01 (the first IVA rate on record) and not more days before today than the certifier accepts for an emission date, a dated parameter of `tax.api.SalesParameters` (`dteEmissionBackDays`; a proposed 5 days, Draft, not law, to verify with the certifier). |
| Source | Prototype `registrarVenta29` L7006 (`periodoDe`; the fiscal year of the prototype is its hard-coded year). Revised with the design of increment 7b-1 (2026-11-24): the dates of the supplier invoices (BR-PAY-009) and the certifier's emission tolerance of ADR-0018 as a Draft dated parameter |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 3, E2: `OUT_OF_RANGE` on `saleDate`; E12: the ledger's `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`; TC-SAL-003-13, TC-SAL-003-15), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-JRN-004, BR-PER-001, BR-PER-004, BR-TAX-001, ADR-0018 (the emission-date tolerance) |
| Last reviewed | 2026-11-24 |

### BR-SAL-009: Direct annulment of a sale
| Field | Value |
|---|---|
| Statement | Voiding a sale needs `sale.void` and a reason, is refused when collections are applied to it, cancels its DTE through the certifier (BR-SAL-012), reverses its sale and cost entries on the sale's date, returns the stock of its product lines at the value it took out (BR-INV-013), marks it ANULADA and logs `sale.void` as CRITICAL. |
| Source | Prototype `anularVenta` L1018 (single definition, reachable only from the dead `verVenta` L1726; log VENTA_ANULADA CRITICO L1040). Revised with the design of increment 7b-1 (2026-11-24): the user's `sale.void` for `FIN_GER` and `ADMIN`, and the DTE's cancellation of ADR-0018 |
| Status | Draft |
| Enforced by | UC-SAL-004 (main flow; E6 `SAL_HAS_COLLECTIONS`, designed with 7b-1 and reachable from 7b-2, when collections exist), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-SAL-001 (the window), BR-SAL-012 (the order), BR-JRN-005, BR-JRN-014, BR-AUD-002, BR-INV-013 |
| Last reviewed | 2026-11-24 |

### BR-SAL-010: The FEL states of a sale
| Field | Value |
|---|---|
| Statement | A sale is saved EMITIDA and PENDIENTE (of certification); the certifier's authorisation makes it CERTIFICADO, with the DTE's UUID, series, number and certification date; its rejection makes it RECHAZADO and ANULADA at once (BR-SAL-013); a void asked of a CERTIFICADO sale makes it ANULACION_PENDIENTE, which the certifier's cancellation turns into ANULADO and ANULADA and its refusal back into CERTIFICADO; ANULADA is terminal. No other change is allowed, and a sale's figures never change after its issue. |
| Source | ADR-0018 (accepted by the user 2026-11-24): the consequences' states `PENDIENTE`, `CERTIFICADO`, `RECHAZADO`, `ANULACION_PENDIENTE`, `ANULADO`. The prototype certifies nothing (`felEstado` `DEMO_SIN_CERTIFICACION`, L10980). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 12 to 14, A1 to A3), UC-SAL-004 (steps 4 to 6, E3, E12, A2), UC-SAL-001 (the filters), UC-SAL-002 (the labels); database: the status guard on `sale` (TC-SAL-003-24) |
| Related / Conflicts | BR-INT-001 (a sale is a DTE only once certified), BR-SAL-011, BR-SAL-012, BR-SAL-013, ADR-0018 |
| Last reviewed | 2026-11-24 |

### BR-SAL-011: What a sale pending certification is
| Field | Value |
|---|---|
| Statement | A sale pending certification is in the books, the stock and, on credit, the customer's balance and credit limit like any issued sale; it is not in the sales book until certified, cannot be collected until certified (increment 7b-2), cannot be voided by a person until certified (BR-SAL-012), and is shown as "Pendiente de certificar". |
| Source | ADR-0018, "What a pending sale is" (accepted by the user 2026-11-24). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 6 and E7: a pending sale counts in the balance; A1), UC-SAL-005 (a pending sale is not in the book; TC-SAL-005-02), UC-SAL-004 (E4) |
| Related / Conflicts | BR-INT-001, BR-SAL-004, BR-SAL-010, BR-REP-002, BR-PER-005 |
| Last reviewed | 2026-11-24 |

### BR-SAL-012: The order of a sale's void
| Field | Value |
|---|---|
| Statement | Voiding a sale checks everything the system can check first (its state, version, cancellation window, collections and open period) and commits the sale as ANULACION_PENDIENTE before the certifier is asked to cancel its DTE; only after the certifier cancels it are its entries and stock reversed, in their own transaction; a refused cancellation returns it to CERTIFICADO and an unanswered one is retried by the system, asking the certifier first whether the DTE is already cancelled. A sale still pending certification is first resolved by asking the certifier whether it holds a DTE for it, and is not voided while that stays unknown. |
| Source | ADR-0018, "Void (UC-SAL-004)" (accepted by the user 2026-11-24): never cancel at the certifier before the local checks pass, since a DTE's cancellation cannot be undone and the local void can still be refused. The refusal of a void while the certification is unknown is the design's (increment 7b-1, 2026-11-24): a local void of a sale that may still get a DTE would leave a DTE with no sale; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (c)) |
| Status | Draft |
| Enforced by | UC-SAL-004 (steps 4 to 6, E4 `SAL_FEL_PENDING`, E12, A2, A3; TC-SAL-004-03 to TC-SAL-004-06) |
| Related / Conflicts | BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-PER-005 (the period of a sale whose cancellation is pending cannot close), BR-JRN-005 |
| Last reviewed | 2026-11-24 |

### BR-SAL-013: A rejected sale is voided by the system at once
| Field | Value |
|---|---|
| Statement | When the certifier rejects a sale, the system voids it in the same step that records the rejection: its entries are reversed on the sale's date, its stock returns, its balance is lowered and it becomes RECHAZADO and ANULADA, with the certifier's code in the audit event; no person and no `sale.void` is needed, and a corrected sale is issued anew with its own number. |
| Source | ADR-0018, "Rejection" (decided by the user 2026-11-24): a rejected sale has no legal document and must not stand. Designed with increment 7b-1 (2026-11-24); the stock's return dated the business date of the rejection rather than the sale's (BR-INV-013, BR-INV-009), a departure from the ADR's "on the sale's own date", which holds for the entries; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (a)) |
| Status | Draft |
| Enforced by | UC-SAL-003 (A2; TC-SAL-003-16) |
| Related / Conflicts | BR-SAL-010, BR-PER-005 (the period stays open while the sale is pending, so the reversal fits in it), BR-INV-013, BR-JRN-014 |
| Last reviewed | 2026-11-24 |

### BR-SAL-014: Posting a sale
| Field | Value |
|---|---|
| Statement | A sale posts, in its own transaction, one entry of type VE (origin SALES, document SALE, purpose MAIN) dated the sale date: a debit of the total to the customer's own receivables account or else the RECEIVABLES role's account for a credit sale, or for a cash sale to the ledger account of the company's bank account it was received on or else the CASH role's account; a credit of each line's base to the customer's own sales account or else the SALES role's account; and a credit of the IVA to the VAT_DEBIT role's account (the customer's own IVA debit account can only be that one, BR-CLI-012), with no IVA line when it is zero. The customer's own accounts are checked against BR-CLI-012 again at the posting; every line carries the sale's branch, cost centre, business line and project. |
| Source | Prototype `registrarVenta29` L7006 (VE, origin VENTAS; CxC on credit, CAJA for cash, BANCO for card and transfer). User decision 2026-11-24 with the 7b proposal: a cash sale debits the chosen bank account or the CASH role's account at issue, and only credit sales are receivables. The re-check of the customer's accounts is the carry-over of the security review of 7a (M1). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 7 and 9, A6, A10, E10 `SAL_SYSTEM_ACCOUNT_MISSING`, E11 `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED`; TC-SAL-003-03, TC-SAL-003-05, TC-SAL-003-06); database: the sale and entry agreement check (TC-SAL-003-24) |
| Related / Conflicts | BR-COA-007, BR-CLI-012, BR-JRN-014, BR-NUM-001, BR-TRE-008 (a bank account a cash sale is received on), BR-DIM-002, BR-SAL-015 |
| Last reviewed | 2026-11-24 |

### BR-SAL-015: The cost entry of a sale
| Field | Value |
|---|---|
| Statement | A sale with product lines posts, in the same transaction, a second entry of type VE (purpose COST) dated the sale date: a debit to the COST_OF_SALES role's account per product line of the value its stock exit took at the average cost (BR-INV-001), and a credit of their sum to the INVENTORY role's account; lines valued at zero give no debit, and a sale whose cost is zero (or that sells only services) posts no cost entry. |
| Source | Prototype `registrarVenta29` L7006 (second entry "Costo de venta", COSTO_VENTAS / INVENTARIO at the weighted average; the customer's cost and inventory accounts, which were removed from the customer with increment 7a). Designed with increment 7b-1 (2026-11-24): one live entry per document and purpose (`ledger.api.Postings`), so the sale's two entries are MAIN and COST |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 10 and 11, A8; TC-SAL-003-03, TC-SAL-003-07); database: the sale and entry agreement check (TC-SAL-003-24) |
| Related / Conflicts | BR-INV-001, BR-INV-013, BR-COA-007, BR-SAL-014 |
| Last reviewed | 2026-11-24 |

### BR-SAL-016: The branch of a sale
| Field | Value |
|---|---|
| Statement | A sale names its branch, which is required and is the branch whose stock it moves and that its entries carry; the issue page proposes the user's default branch once users have one (with the point of sale, UC-POS), otherwise the customer's default branch, otherwise none, and the server never fills it in. |
| Source | Prototype `registrarVenta29` L7006 (`sucId \|\| user.defaultBranch \|\| cliente.defaultBranch \|\| S.sucursal \|\| 1`) and the customer form's note (L6990); the rule candidate of increment 7a (`UseCase-CLI.md`, "Not written yet"). Designed with increment 7b-1 (2026-11-24): the user's default branch does not exist yet (deferred to UC-POS), and the server fills no dimension (BR-DIM-002), so the precedence is the page's proposal and the last fallbacks of the prototype are not ported |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 1, E2 `REQUIRED` on `branchId`, E3) |
| Related / Conflicts | BR-DIM-002, BR-CLI-004 (the customer's default branch is sensitive), BR-ORG-001 |
| Last reviewed | 2026-11-24 |
