# BR-SAL: Sales, invoicing and notes

Final-consumer limit: BR-TAX-004. Legal identity of a DTE: BR-INT-001.

### BR-SAL-001: Cancelling an issued DTE
| Field | Value |
|---|---|
| Statement | An issued DTE can be cancelled through the certifier during the month it was issued and no later than the due date of that month's IVA return; later cancellations need SAT approval, and a DTE already included in the books, a withholding certificate or another SAT filing cannot be cancelled. The system lets a sale be voided only until its cancellation deadline, a dated parameter of `tax.api.SalesParameters` (`dteCancellationDeadline`): the last day of the month after the sale's month, standing for the IVA return's due date (Draft, to verify with the accountant); a cancellation the certifier refuses leaves the sale as it was. |
| Source | Prototype: no FEL cancellation exists (see BR-SAL-009). Law: SAT FEL Reglas y Validaciones v2.1 §§3.22.6 and 3.23 and the SAT cancellation manual (SAT technical documents, Oct 2026; the final-consumer branch of §3.22.6 could not be read); AD 13-2018 art. 9 gives the legal basis with no deadline (SAT, VERIFIED). The deadline as a dated parameter marked Draft: ADR-0018 (accepted 2026-11-24), designed with increment 7b-1 (2026-11-24); its value is the design's reading of "the due date of that month's IVA return", not verified law |
| Status | Draft |
| Enforced by | UC-SAL-004 (E5: `SAL_VOID_WINDOW_CLOSED`; E12: `SAL_FEL_CANCEL_REFUSED`), UC-SAL-002 (`voidableUntil`), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-TAX-007 (a credit note is the route once the cancellation window is over), BR-SAL-012 (the void's order), ADR-0018; BR-APR-007 (its author cannot void it, the user's decision 2026-11-25) |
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
| Enforced by | UC-SAL-003 (step 6, A4, E6 `SAL_CREDIT_NOT_ALLOWED`, E7 `SAL_CREDIT_LIMIT_EXCEEDED`), designed with increment 7b-1, backend built 2026-11-25; the aging from the due date: UC-SAL-006 (BR-SAL-021 refines it), designed and built with increment 7b-2 (2026-11-25, backend and web) |
| Related / Conflicts | BR-CLI-003, BR-CLI-005, BR-CLI-006 (superseded by this rule: conflict #7, decided 2026-11-24), BR-SAL-011 (a pending sale counts), BR-PAY-007 (the same for suppliers) |
| Last reviewed | 2026-11-25; 2026-11-24 |

### BR-SAL-005: IVA on a sale
| Field | Value |
|---|---|
| Statement | A sale's prices include IVA. Each line's net (its amount less its share of the discount, BR-SAL-006) is split into a base of round half up(net × 10 000 / (10 000 + rate)) at the IVA rate in force on the sale date (BR-TAX-001) and an IVA of the net minus the base; the sale's base and IVA are the sums of its lines'. IVA is zero for an exempt customer, whose base is the whole net. |
| Source | Prototype `desglosar` L694, `registrarVenta29` L7006 (one split of the document's total). Revised with the design of increment 7b-1 (2026-11-24): the split per line at the dated rate, as the supplier invoices do (BR-PAY-008), resting on the same pending answer a-04 (per line or per document); the DTE carries IVA per item. Answered on the Decisiones page: a-03 a and a-04 a; conflict #4 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: a-03 a and a-04 a; conflict #4 decided, on the Decisiones page; the accountant's review) |
| Enforced by | UC-SAL-003 (step 5, A7; the database's lines check, TC-SAL-003-24), UC-SAL-002 (the lines' base and IVA), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-BIL-002 (conflict #4, decided by the user 2026-12-02: contract rates include IVA, a-03 a, and IVA is rounded per line, a-04 a, so this rule wins and BR-BIL-002 is superseded), BR-TAX-001, BR-PAY-008, BR-SAL-006 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-24 |

### BR-SAL-006: Discounts
| Field | Value |
|---|---|
| Statement | A sale discount is one fixed amount for the whole sale, IVA included, from 0 to the subtotal, applied before IVA, of one kind: none, manual (above 0, with a supervisor's co-signature, BR-SAL-023) or the associate's (computed by the server, BR-SAL-024; no manual discount on top). It is it is shared among the lines in proportion to their amounts, each share rounded half up, the difference to the discount on the line with the largest amount (the first of equals), and no line's share above its amount. |
| Source | Prototype `registrarVenta29` L7006 (error "supera el subtotal"), wrapper L3870; `pintarTotales` L7004 caps the total at 0 instead (not ported). The sharing among lines designed with increment 7b-1 (2026-11-24), so each line's IVA can be split (BR-SAL-005) and the DTE can carry the discount per item |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 5, E2: `OUT_OF_RANGE` on `discount`; TC-SAL-003-04), designed with increment 7b-1, backend built 2026-11-25; the kind (`discountKind`, `sale_discount_shape_ck`) since slice 12d stage 3 (2026-12-07) |
| Related / Conflicts | BR-SAL-005, BR-SAL-023, BR-SAL-024. Revised 2026-12-07 with the slice 12d list (one header discount, manual or the associate's). Whether a discount must appear as its own DTE line, or per item, is not researched: to confirm with the certifier (a-11) |
| Last reviewed | 2026-12-07; 2026-11-24 |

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
| Enforced by | UC-SAL-004 (main flow; E6 `SAL_HAS_COLLECTIONS`, designed with 7b-1 and made live with increment 7b-2 (designed 2026-11-25, backend built 2026-11-25): a posted receipt applies to the sale, read under the sale's lock; database: `sale_guard` replaced by `V20261125120100__sal_receipt`, a sale with a posted receipt cannot leave CERTIFICADO for ANULACION_PENDIENTE nor become ANULADA; TC-SAL-009-16, TC-SAL-009-17), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-SAL-001 (the window), BR-SAL-012 (the order), BR-JRN-005, BR-JRN-014, BR-AUD-002, BR-INV-013, BR-SAL-017 (the receipts), BR-SAL-020 (a receipt is voided first); BR-SAL-022 (built with 10a-2: a returned cheque's receipt is no longer a collection applied to the sale, so a sale whose receipts are all returned or voided can be voided, and the return's void is then refused, UC-SAL-011 A4, UC-SAL-012 E8; no conflict: the statement already speaks of applied collections) |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Related); 2026-11-27 (10a-2, Related); 2026-11-25; 2026-11-24 |

### BR-SAL-010: The FEL states of a sale
| Field | Value |
|---|---|
| Statement | A sale is saved EMITIDA and PENDIENTE (of certification); the certifier's authorisation makes it CERTIFICADO, with the DTE's UUID, series, number and certification date; its rejection makes it RECHAZADO and ANULADA at once (BR-SAL-013); a void asked of a CERTIFICADO sale makes it ANULACION_PENDIENTE, which the certifier's cancellation turns into ANULADO and ANULADA and its refusal back into CERTIFICADO; ANULADA is terminal. No other change is allowed, and a sale's figures never change after its issue. |
| Source | ADR-0018 (accepted by the user 2026-11-24): the consequences' states `PENDIENTE`, `CERTIFICADO`, `RECHAZADO`, `ANULACION_PENDIENTE`, `ANULADO`. The prototype certifies nothing (`felEstado` `DEMO_SIN_CERTIFICACION`, L10980). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 12 to 14, A1 to A3), UC-SAL-004 (steps 4 to 6, E3, E12, A2), UC-SAL-001 (the filters), UC-SAL-002 (the labels); database: the status guard on `sale` (TC-SAL-003-24); UC-REP-006 (`sales`: the FEL states pending, rejected and with cancellation pending; TC-REP-006-05), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | BR-INT-001 (a sale is a DTE only once certified), BR-SAL-011, BR-SAL-012, BR-SAL-013, ADR-0018 |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-24 |

### BR-SAL-011: What a sale pending certification is
| Field | Value |
|---|---|
| Statement | A sale pending certification is in the books, the stock and, on credit, the customer's balance and credit limit like any issued sale; it is not in the sales book until certified, cannot be collected until certified (increment 7b-2), cannot be voided by a person until certified (BR-SAL-012), and is shown as "Pendiente de certificar". |
| Source | ADR-0018, "What a pending sale is" (accepted by the user 2026-11-24). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 6 and E7: a pending sale counts in the balance; A1), UC-SAL-005 (a pending sale is not in the book; TC-SAL-005-02), UC-SAL-004 (E4); UC-SAL-009 (E6 `SAL_SALE_NOT_COLLECTABLE`: a sale pending certification cannot be collected; TC-SAL-009-07), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-005 (E5 `POS_SALES_PENDING_CERTIFICATION`: a session is not closed while a sale it counts is pending), built with increment 7d (2026-11-26) |
| Related / Conflicts | BR-INT-001, BR-SAL-004, BR-SAL-010, BR-REP-002, BR-PER-005, BR-SAL-017 |
| Last reviewed | 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-SAL-012: The order of a sale's void
| Field | Value |
|---|---|
| Statement | Voiding a sale checks everything the system can check first (its state, version, cancellation window, collections and open period) and commits the sale as ANULACION_PENDIENTE before the certifier is asked to cancel its DTE; only after the certifier cancels it are its entries and stock reversed, in their own transaction; a refused cancellation returns it to CERTIFICADO and an unanswered one is retried by the system, asking the certifier first whether the DTE is already cancelled. A sale still pending certification is first resolved by asking the certifier whether it holds a DTE for it, and is not voided while that stays unknown. |
| Source | ADR-0018, "Void (UC-SAL-004)" (accepted by the user 2026-11-24): never cancel at the certifier before the local checks pass, since a DTE's cancellation cannot be undone and the local void can still be refused. The refusal of a void while the certification is unknown is the design's (increment 7b-1, 2026-11-24): a local void of a sale that may still get a DTE would leave a DTE with no sale; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (c)) |
| Status | Draft |
| Enforced by | UC-SAL-004 (steps 4 to 6, E4 `SAL_FEL_PENDING`, E12, A2, A3; TC-SAL-004-03 to TC-SAL-004-06) |
| Related / Conflicts | BR-SAL-001, BR-SAL-009, BR-SAL-010, BR-PER-005 (the period of a sale whose cancellation is pending cannot close), BR-JRN-005; BR-APR-007 (its author cannot void it, the user's decision 2026-11-25); BR-TRE-013 (from 10a, built 2026-11-26: the local checks also refuse a sale whose entry is matched in a closed bank reconciliation, before the certifier is asked; UC-SAL-004 E16); BR-TRE-012 (a reconciliation does not close while a matched sale waits for the certifier) |
| Last reviewed | 2026-11-24 |

### BR-SAL-013: A rejected sale is voided by the system at once
| Field | Value |
|---|---|
| Statement | When the certifier rejects a sale, the system voids it in the same step that records the rejection: its entries are reversed on the sale's date, its stock returns, its balance is lowered and it becomes RECHAZADO and ANULADA, with the certifier's code in the audit event; no person and no `sale.void` is needed, and a corrected sale is issued anew with its own number. |
| Source | ADR-0018, "Rejection" (decided by the user 2026-11-24): a rejected sale has no legal document and must not stand. Designed with increment 7b-1 (2026-11-24); the stock's return dated the business date of the rejection rather than the sale's (BR-INV-013, BR-INV-009), a departure from the ADR's "on the sale's own date", which holds for the entries; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (a)) |
| Status | Draft |
| Enforced by | UC-SAL-003 (A2; TC-SAL-003-16); UC-REP-004 (`SALE_FEL_REJECTED` over 30 days, a rejection being final; TC-REP-004-06), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); web 2026-11-30 (the rejected sales' line opens the sales list from `?desde=`) |
| Related / Conflicts | BR-SAL-010, BR-PER-005 (the period stays open while the sale is pending, so the reversal fits in it), BR-INV-013, BR-JRN-014 |
| Last reviewed | 2026-11-30 (slice 11a-2 web built: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-24 |

### BR-SAL-014: Posting a sale
| Field | Value |
|---|---|
| Statement | A sale posts, in its own transaction, one entry of type VE (origin SALES, document SALE, purpose MAIN) dated the sale date: a debit of the total to the customer's own receivables account or else the RECEIVABLES role's account for a credit sale, or for a cash sale to the ledger account of the company's bank account it was received on, or for a card sale to the CARD_RECEIVABLES role's account (from increment 7d, BR-POS-003), or else the CASH role's account; a credit of each line's base to the customer's own sales account, else the line's item's sales account (its own, else its nearest node's, BR-INV-015), else the SALES role's account (the order decided by the user, D3, 2026-12-01); and a credit of the IVA to the VAT_DEBIT role's account (the customer's own IVA debit account can only be that one, BR-CLI-012), with no IVA line when it is zero. The customer's own accounts are checked against BR-CLI-012 again at the posting; every line carries the sale's branch, cost centre and project, and the sale's business line, except a line's credit, which carries its item's effective business line (its own, else its nearest node's) when it has an active one (BR-DIM-002). |
| Source | Prototype `registrarVenta29` L7006 (VE, origin VENTAS; CxC on credit, CAJA for cash, BANCO for card and transfer). User decision 2026-11-24 with the 7b proposal: a cash sale debits the chosen bank account or the CASH role's account at issue, and only credit sales are receivables. The re-check of the customer's accounts is the carry-over of the security review of 7a (M1). Designed with increment 7b-1 (2026-11-24). The card sale added by the user 2026-11-26 with the 7d list (TARJETA to the card receivable role's account) Revised with slice 12b (user, 2026-12-02, review 4j: posting per item; the item's business line on its lines; V136 `registrarVenta29` L7453 and the local invoice's `plan()` L13633); V136 puts the item's sales account before the customer's, not ported (D3) |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 7 and 9, A6, A10, E10 `SAL_SYSTEM_ACCOUNT_MISSING`, E11 `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED`; TC-SAL-003-03, TC-SAL-003-05, TC-SAL-003-06); database: the sale and entry agreement check (TC-SAL-003-24); UC-SAL-003 (A11: a card sale to `CARD_RECEIVABLES`, 7d, TC-POS-003-06), built with increment 7d (2026-11-26); the item's sales account and business line from slice 12b (UC-SAL-003 step 7, `inventory.api.ItemAccounts`) |
| Related / Conflicts | BR-COA-007, BR-CLI-012, BR-JRN-014, BR-NUM-001, BR-TRE-008 (a bank account a cash sale is received on), BR-DIM-002, BR-SAL-015, BR-POS-003 (the counter's forms), BR-POS-004 (a cash or card sale is counted in a session), BR-INV-015 (the item's sales account and business line, slice 12b) |
| Last reviewed | 2026-12-02 (slice 12b designed: Statement, Source, Enforced by); 2026-11-26; 2026-11-24 |

### BR-SAL-015: The cost entry of a sale
| Field | Value |
|---|---|
| Statement | A sale with product lines posts, in the same transaction, a second entry of type VE (purpose COST) dated the sale date: for each product line whose stock exit took a value above zero at the average cost (BR-INV-001), in line order, a debit of that value to the item's cost account (its own, else its nearest node's, else the COST_OF_SALES role's, BR-INV-015) and a credit of the same value to the inventory account fixed on its product (BR-INV-015: the account its stock was posted to); both lines carry the item's effective business line when it has an active one (BR-DIM-002), else the sale's, and the sale's other dimensions. Lines valued at zero give no lines, and a sale whose cost is zero (or that sells only services) posts no cost entry. |
| Source | Prototype `registrarVenta29` L7006 (second entry "Costo de venta", COSTO_VENTAS / INVENTARIO at the weighted average; the customer's cost and inventory accounts, which were removed from the customer with increment 7a). Designed with increment 7b-1 (2026-11-24): one live entry per document and purpose (`ledger.api.Postings`), so the sale's two entries are MAIN and COST. Revised with slice 12b (user, 2026-12-02, review 4j): the item's cost account and one inventory credit per line on its product's fixed account, as V136 (`registrarVenta29` L7453, one credit per item; until 12b one summed credit to the INVENTORY role's account) |
| Status | Draft |
| Enforced by | UC-SAL-003 (steps 10 and 11, A8; TC-SAL-003-03, TC-SAL-003-07); database: the sale and entry agreement check (TC-SAL-003-24); from slice 12b UC-SAL-003 step 11 and the database's `sale_entry_agrees` (each credit of the cost entry on its product's fixed account) |
| Related / Conflicts | BR-INV-001, BR-INV-013, BR-COA-007, BR-SAL-014, BR-INV-015 (the cost and inventory accounts of an item, slice 12b), BR-DIM-002 |
| Last reviewed | 2026-12-02 (slice 12b designed: Statement, Source, Enforced by); 2026-11-24 |

### BR-SAL-016: The branch of a sale
| Field | Value |
|---|---|
| Statement | A sale names its branch, which is required and is the branch whose stock it moves and that its entries carry; the issue page proposes the branch of the user's only open cash session (from increment 7d), otherwise the customer's default branch, otherwise none; at the counter the sale's branch is its session's; and the server never fills it in. |
| Source | Prototype `registrarVenta29` L7006 (`sucId \|\| user.defaultBranch \|\| cliente.defaultBranch \|\| S.sucursal \|\| 1`) and the customer form's note (L6990); the rule candidate of increment 7a (`UseCase-CLI.md`, "Not written yet"). Designed with increment 7b-1 (2026-11-24): the user's default branch does not exist yet (deferred to UC-POS), and the server fills no dimension (BR-DIM-002), so the precedence is the page's proposal and the last fallbacks of the prototype are not ported. Revised with the design of increment 7d (2026-11-26, Claude's choice for the user): a user's default branch is not ported (its only readers, L7002 and L7006, are served by the session's branch, which a cash sale must match anyway, BR-POS-004) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 1, E2 `REQUIRED` on `branchId`, E3); UC-SAL-003 (step 1: the branch of the user's open session proposed, 7d); the counter (`UseCase-POS.md`, Module Overview), built with increment 7d (2026-11-26) |
| Related / Conflicts | BR-DIM-002, BR-CLI-004 (the customer's default branch is sensitive), BR-ORG-001 |
| Last reviewed | 2026-11-26; 2026-11-24 |

### BR-SAL-017: What a receipt collects
| Field | Value |
|---|---|
| Statement | A receipt (cobro) of a customer is applied, line by line, to 1 to 50 of that customer's live credit sales that the person recording it picks, each sale once: only an EMITIDA, CERTIFICADO, CREDITO sale dated on or before the receipt date, read under the sale's lock, can take an application (a sale pending certification, with its cancellation pending, annulled, or for cash cannot); each application is from 1 cent up to the sale's open balance, so a sale may be collected in part, and the receipt's amount equals the sum of its applications, so nothing is paid above a balance and nothing is left unapplied (no advance). A sale's open balance is its total less the applications of its posted (CONTABILIZADO) receipts, computed and never stored (from increment 10a-2, built 2026-11-27, a receipt whose cheque was returned, `DEVUELTO`, does not count, BR-SAL-022); the database refuses at commit any sale whose posted receipts together apply more than its total. A receipt needs no approval (money comes in), is numbered REC-YYYY-NNNNNN by the year of its date (BR-NUM-002), and does not depend on the customer's status: a customer sent back to approval or rejected after a sensitive change still owes and can pay. |
| Source | Prototype `registrarCobro` L1049-1087 (amount above 0 and not above the customer's debt; applied oldest sale first, partials allowed, no advance; REC series L1070) and `formCobro` L1904-1931 ("El abono se aplica a las facturas más antiguas primero."). User, 2026-11-25 (approved the 7b-2 list): applied to the customer's open CERTIFICADO credit sales the user picks, the screen prefilling the oldest due date first; partial application allowed; no overpayment; no advance; only certified sales are collectable (ADR-0018, BR-SAL-011); no approval; series REC. Claude's choices with the design of 7b-2 (2026-11-25, Draft): the amount sent and refused unless fully applied, the receipt date not before its sales' dates, 1 to 50 applications, the balance computed as a supplier invoice's (BR-PAY-013), and no check of the customer's status |
| Status | Draft |
| Enforced by | UC-SAL-009 (steps 3 to 6, E5 `SAL_RECEIPT_UNAPPLIED`, E6 `SAL_SALE_NOT_COLLECTABLE`, E7 `SAL_RECEIPT_ABOVE_BALANCE`, A2, A4; database: the receipt's amounts check, TC-SAL-009-18), UC-SAL-001 (`balance`, `open`, 7b-2), UC-SAL-002 (`balance`, `receipts`, 7b-2), UC-SAL-008 (the applications and each sale's balance), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-SAL-011 (the returned receipt stops counting), UC-SAL-012 (E7 `SAL_RECEIPT_ABOVE_BALANCE`, E8 `SAL_SALE_NOT_COLLECTABLE`: the return's void applies the receipt again), designed with increment 10a-2 (2026-11-27); backend built 2026-11-27 (10a-2 stage 2): UC-SAL-011 (a `DEVUELTO` receipt stops counting, TC-SAL-011-02, TC-SAL-011-10), UC-SAL-012 (E7, E8; TC-SAL-012-04, TC-SAL-012-05, TC-SAL-012-11); database: `sale_receipts_hold` run for a receipt back to `CONTABILIZADO` (`receipt_check`, `V20261127140100__sal_receipt_return`) |
| Related / Conflicts | BR-SAL-011 (a pending sale is not collectable), BR-CLI-005 (the customer's balance, lowered by the receipt), BR-SAL-009 (a sale with receipts is not voided), BR-SAL-018 (where the money is received), BR-SAL-019 (the posting), BR-PAY-013 (the same balance for a supplier invoice, without a pending state), BR-NUM-002, BR-SAL-022 (a returned cheque's receipt stops counting, 10a-2). **Decided by the user 2026-12-02, not yet built (review 4i, R2; c-26 b, a-44)**: a customer's advance is received only with its electronic invoice, issued at once with its IVA, kept as a liability and applied to later sales; no overpayment; revised in the advances increment |
| Last reviewed | 2026-12-02 (review 4i: Related); 2026-11-27 (10a-2 built and committed: Statement); 2026-11-27 (10a-2: a returned receipt does not count); 2026-11-25 |

### BR-SAL-018: Where a receipt is received
| Field | Value |
|---|---|
| Statement | A receipt is received in one of four forms: EFECTIVO, into the account the system role CASH names (BR-COA-007), with an optional reference; or TRANSFERENCIA, DEPOSITO or CHEQUE, into one active bank account of the company in GTQ that the receipt names, with the reference the bank gave or the customer's cheque number (1 to 40 of letters, digits, dashes, slashes and spaces) required. Naming a bank account needs `bank.read` besides `receipt.create`, decided on the server. A receipt into a bank account counts as one of that account's movements (BR-TRE-008). From increment 7d a cash receipt names the branch it is received at and needs its recorder's open cash session there, in which it is counted (BR-POS-004). Card receipts are not part of it yet; a cheque the bank returns is BR-SAL-022 (built with increment 10a-2). |
| Source | Prototype `formCobro` L1916-1918 (Efectivo or Transferencia) and `registrarCobro` L1074 (CAJA for cash, BANCO otherwise; no bank account, no reference). User, 2026-11-25 (approved the 7b-2 list): EFECTIVO to the CASH role's account, TRANSFERENCIA, DEPOSITO and CHEQUE to a chosen bank account, which needs `bank.read` as a cash sale does (UC-SAL-003 E17); card receipts and cash sessions deferred to 7d; with the 7d list (2026-11-26) every EFECTIVO receipt goes through the recorder's session (BR-POS-004), card receipts stay out of 7d. Claude's choices (Draft): the reference required for the three bank forms and optional for cash, the reference's characters as a supplier payment's (BR-PAY-006), no uniqueness of a customer's cheque number (cheques of different banks may share one) |
| Status | Draft |
| Enforced by | UC-SAL-009 (steps 3 and 7, E2, E3, E4 `AUTH_FORBIDDEN` with `bank.read`, E8 `SAL_SYSTEM_ACCOUNT_MISSING`, A3), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-SAL-009 (E2 `branchId` for `EFECTIVO`, E12 `POS_SESSION_REQUIRED`, 7d; TC-POS-003-05, TC-POS-003-09), built with increment 7d (2026-11-26); UC-SAL-011 (E4 `SAL_RETURN_NOT_CHEQUE`: only a `CHEQUE` receipt is returned), designed with increment 10a-2 (2026-11-27); UC-SAL-011 E4 backend built 2026-11-27 (10a-2 stage 2, TC-SAL-011-03; database: the return's guard, TC-SAL-011-14) |
| Related / Conflicts | BR-SAL-014 (a cash sale's "Recibido en", the same choice of accounts), BR-TRE-008, BR-TRE-002, BR-COA-007, BR-POS-001 (cash sessions, 7d), BR-POS-003 (card sales to their own account, 7d), BR-SAL-022 (a returned cheque, 10a-2) |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Statement); 2026-11-27 (10a-2); 2026-11-26; 2026-11-25 |

### BR-SAL-019: Posting a receipt
| Field | Value |
|---|---|
| Statement | Recording a receipt posts, in the same transaction, one journal entry of type IN (origin SALES, document RECEIPT, purpose MAIN) dated the receipt date (a missing or closed period refuses the receipt): line 1 the debit of the amount on the account it was received in (the CASH role's account, or the bank account's ledger account), with no dimension; then one credit per application, in line order, for its amount, on the account the sale's entry debited (the sale's own receivables account as issued) and carrying the sale's branch, cost centre, business line and project. Lines of the same account are not merged. The posting lowers the customer's stored balance by the amount (BR-CLI-005). |
| Source | Prototype `registrarCobro` L1071-1078 (entry type ING, origin COBROS, which the origin map L2850 gives IN; Debe CAJA or BANCO "Cobro", Haber CXC "Abono a cuenta por cobrar", reference the REC number; the credit on the role's CXC while the sale debited the customer's own `cuentaCxc`, a mismatch not ported). User, 2026-11-25 (approved the 7b-2 list): Dr cash or bank, Cr each sale's own receivables account, the account its sale entry debited. Claude's choices (Draft): type IN (BR-NUM-001: COBROS → IN, already a type), origin SALES (the posting module, as PURCHASING posts the supplier payments' EG), the debit first and without dimensions (as a supplier payment's bank line), the credits carrying the sale's dimensions |
| Status | Draft |
| Enforced by | UC-SAL-009 (steps 7 and 9, E9, A3; TC-SAL-009-02, TC-SAL-009-05); database: the receipt and entry agreement check (TC-SAL-009-18), designed and built with increment 7b-2 (2026-11-25, backend and web) |
| Related / Conflicts | BR-SAL-014 (the sale's debit this clears), BR-JRN-016 (the credit lines copy the sale's debit and are not refused for what changed since), BR-NUM-001 (type IN, shared with treasury's deposits), BR-JRN-014, BR-TRE-008, BR-PAY-018 (the same stance for a supplier payment, debits and credits swapped) |
| Last reviewed | 2026-11-25 |

### BR-SAL-020: Voiding a receipt
| Field | Value |
|---|---|
| Statement | A posted receipt is voided by a person with `receipt.void`, with a reason of 1 to 500 characters: its entry is reversed on the entry's date (a closed period refuses it, BR-JRN-005), its sales' balances and the customer's stored balance rise back by its amounts, and it stays listed as ANULADO, which is terminal, keeping its number. Later receipts of the same sales do not limit it, and neither does the customer's status (a customer stopped once its balance reached 0 owes again). From increment 10a-2 (built 2026-11-27) a receipt whose cheque was returned (`DEVUELTO`) is not voided until its return is voided (BR-SAL-022). |
| Source | Not in the prototype (no receipt is voided there, and `anularVenta` L1023 refuses a sale with collections, "Anúlelos primero", which leaves no way out). User, 2026-11-25 (approved the 7b-2 list): `receipt.void` for FIN_GER and ADMIN, with a reason and `If-Match`, reversing the entry, restoring the sales' balances, refused in a closed period. Claude's choices (Draft): the stance of BR-PAY-019; a void allowed whatever the customer's status |
| Status | Draft |
| Enforced by | UC-SAL-010 (E3 `SAL_RECEIPT_STATUS_INVALID`, E4, A2, A3); database: the receipt's status guard and its entry agreement check (TC-SAL-009-18), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-SAL-010 (E3 with `status` `DEVUELTO`), designed with increment 10a-2 (2026-11-27), tested under UC-SAL-011; UC-SAL-010 E3 with `DEVUELTO` backend built 2026-11-27 (10a-2 stage 2, TC-SAL-011-08; database: `receipt_guard` refuses `ANULADO` from `DEVUELTO`, TC-SAL-011-14) |
| Related / Conflicts | BR-JRN-005, BR-JRN-014, BR-PAY-019 (the same for a supplier payment), BR-SAL-009 (a sale whose receipts are voided can be voided), BR-CLI-009 (a stop needs a balance of 0; a void afterwards raises it again); BR-APR-007 (its author cannot void it, the user's decision 2026-11-25); BR-SAL-022 (a returned receipt is not voided, 10a-2) |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Statement); 2026-11-27 (10a-2); 2026-11-25 |

### BR-SAL-021: Receivables aging at a date
| Field | Value |
|---|---|
| Statement | Refines BR-SAL-004. At a date `asOf`, each open credit sale is aged by the days past its due date: current (not yet due, 0 days or less), 1-30, 31-60, 61-90 or over 90 days. At `asOf`, a credit sale counts when it is dated on or before `asOf`, was never rejected by the certifier, and is not annulled on or before `asOf` (the business date of its annulment); pending certification or with its cancellation pending it counts, as in the customer's balance (BR-CLI-005). Such a sale counts though it cannot be collected yet (a receipt applies only to a certified sale, BR-SAL-011), because its receivable posts at issue; a sale the certifier rejected never counts, its entries reversed by the system (BR-SAL-013). Its balance at that date is its total less the applications of the receipts dated on or before `asOf` that are posted, or voided after `asOf` (the void's business date); from increment 10a-2 (built 2026-11-27) a receipt whose cheque was returned on or before `asOf` (the return's date) by a return not voided on or before `asOf` (the return void's business date) does not count, and one returned after `asOf` still does (BR-SAL-022). At today the total of the aging equals the customers' stored balances. |
| Source | Prototype `VISTAS.cartera` L1933-1973 (EMITIDA credit sales with a balance, aged from the sale date plus a fixed 30 days against the constant HOY; not ported: BR-CLI-006 superseded). Conflict #7 decided by the user 2026-11-24 (c-02 (a)): from each sale's due date (BR-SAL-004). User, 2026-11-25 (approved the 7b-2 list): buckets Corriente, 1–30, 31–60, 61–90, +90 and Total, as of a date. The `asOf` clauses mirror the payables' (BR-PAY-007, increment 6c-2); leaving out a sale the certifier rejected (never a document the customer owes) is Claude's choice (Draft) |
| Status | Draft |
| Enforced by | UC-SAL-006 (main flow, A1; TC-SAL-006-02, TC-SAL-006-03, TC-SAL-006-09), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-SAL-006 (the returns at `asOf`, A1), designed with increment 10a-2 (2026-11-27), tested under UC-SAL-011 (TC-SAL-011-09); the returns at `asOf` backend built 2026-11-27 (10a-2 stage 2, `ReceivablesService`, TC-SAL-011-09; plans in `ReceiptReturnIndexPlanTest`); UC-REP-003 (`receivables` before today: the aging's total at the date; TC-REP-003-07), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | BR-SAL-004 (refined: the due date), BR-CLI-005, BR-CLI-006 (superseded), BR-PAY-007 (the same for suppliers), BR-SAL-013 (a rejected sale is annulled by the system), BR-SAL-022 (a returned cheque at a date, 10a-2) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-27 (10a-2 built and committed: Statement); 2026-11-27 (10a-2); 2026-11-25 |

### BR-SAL-022: A returned cheque
| Field | Value |
|---|---|
| Statement | A posted (`CONTABILIZADO`) `CHEQUE` receipt whose cheque the bank returned unpaid is marked returned (`DEVUELTO`) by a holder of `receipt.return`, with a reason of 1 to 500 characters, dated the return day (or, recorded from the bank's debit line and matched with it at once, a date in that line's window, BR-TRE-015), never before the receipt date. The return posts, in the same transaction, one entry of type `EG` (origin `SALES`, document `RECEIPT_RETURN`, purpose `MAIN`) that mirrors the receipt's: line 1 the credit of the receipt's amount on the account the receipt debited (its bank account's ledger account), with no dimension, then one debit per application, in line order, on the account and with the dimension values of the receipt's credit line for it (each sale's own receivables account as issued, BR-SAL-019). The receipt keeps its number and its entry, which is not voided; its applications stop counting, so each sale's open balance and the customer's stored balance rise back by them (BR-SAL-017, BR-CLI-005) and each sale keeps its due date. A receipt has at most one live return, and a returned receipt is not voided (BR-SAL-020) until its return is. The return is voided (the bank's error), with a reason of 1 to 500 characters, by a holder of `receipt.void` other than its author (BR-APR-007): its entry is reversed on its date and the receipt is `CONTABILIZADO` again, applying its amounts to its sales again, so the void is refused while a sale it applies to is no longer `EMITIDA` / `CERTIFICADO` or its open balance is below what the receipt applies to it (it was collected again, or voided, since). The customer is not stopped by a return; charging the customer a fee for the returned cheque, the bank's own fee and a cheque presented again are not part of it (a debit note, a bank movement, a new receipt). |
| Source | User, 2026-11-27 (approved 10a-2 list: "UC-SAL-011 Record a returned cheque on a CHEQUE receipt ... Dr each applied sale's own receivables account (the receipt's credit lines mirrored), Cr the receipt's bank ledger account, dated the return day (not the receipt's); the receipt becomes DEVUELTO; the sales' open balances (and the customer's balance) come back with their original due dates; optionally from the bank's debit line, matched at once; reason required"; "UC-SAL-012 Void a returned-cheque record (the bank's error) ... by another person than its author; refused when a sale it reopened has been paid again since"; out: the automatic stop, the fee (a-36, increment 7c), the bank's fee, a re-presented cheque). The id BR-SAL-022 is the one the accountant's question a-36 on the answer page already cites for the returned cheque. The prototype has no cheque and no return (receipts take only Efectivo or Transferencia, `formCobro` L1916-1918; prototype-scout 2026-11-27). The user's decisions of 2026-11-27 (answers to the design): the receipt's own recorder may record its return (a return raises what the customer owes, so it is not the direction a recorder's mistake or fraud would need), and the return's void stays barred to the return's author (BR-APR-007); the customer is stopped by hand with `customer.block` (UC-CLI-008; the list's "customer.stop" is that code). Claude's choices (Draft, to confirm): `CHEQUE` receipts only (a payment by a customer's cheque is recorded as `CHEQUE`, the form names how the customer paid); a table of returns of its own (the history of a return voided and a cheque returned again), type `EG` (money leaves the bank), the return's debit lines exempt as copies (BR-JRN-016, widened), the refusal of the return's void by the existing codes of a receipt (`SAL_SALE_NOT_COLLECTABLE`, `SAL_RECEIPT_ABOVE_BALANCE`) |
| Status | Draft |
| Enforced by | UC-SAL-011 (E4 `SAL_RETURN_NOT_CHEQUE`, E5 `SAL_RECEIPT_STATUS_INVALID`, E8, E9), UC-SAL-012 (E4 `SAL_RECEIPT_STATUS_INVALID`, E6 `JRN_VOID_BY_AUTHOR`, E7 `SAL_RECEIPT_ABOVE_BALANCE`, E8 `SAL_SALE_NOT_COLLECTABLE`), UC-SAL-010 (E3 with `DEVUELTO`), UC-SAL-006 (a returned receipt at `asOf`), UC-SAL-007 (the status `DEVUELTO`), UC-SAL-008 (the return on the receipt's page), designed with increment 10a-2 (2026-11-27); **backend built 2026-11-27 (10a-2 stage 2):** UC-SAL-011 (E3 to E10, A1; TC-SAL-011-02..17), UC-SAL-012 (E3 to E10; TC-SAL-012-02..12), UC-SAL-010 E3, UC-SAL-006, UC-SAL-007, UC-SAL-008; database (`V20261127140100__sal_receipt_return`): `receipt_return_guard`, `receipt_return_agrees` with `receipt_return_check_tg`, `journal_entry_receipt_return_tg` and `bank_statement_line_claim_return_tg`, `receipt_return_state_agrees` and `receipt_guard` (`DEVUELTO` exactly while a live return), `receipt_return_live_key`, `customer_balance_write()` and `sale_receipts_hold` on the status change (TC-SAL-011-14, TC-SAL-012-03, TC-SAL-012-12); web built 2026-11-27 (f98a692; TC-SAL-011-01, TC-SAL-012-01) |
| Related / Conflicts | BR-SAL-017, BR-SAL-018, BR-SAL-019 (the lines it mirrors), BR-SAL-020 (a returned receipt is not voided), BR-SAL-021 (a return at a date), BR-CLI-005, BR-CLI-009 (a stopped customer owes again after a return, as after a receipt's void), BR-JRN-014, BR-JRN-016 (widened: the return's debit lines copy the receipt's credit lines), BR-APR-007 (widened to the return's void), BR-TRE-013, BR-TRE-015, BR-TRE-016, BR-NUM-001 (type `EG`, shared) |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Source and Enforced by); 2026-11-27 |

### BR-SAL-023: A price other than the list needs a supervisor
| Field | Value |
|---|---|
| Statement | Every sale line, `PRODUCTO` or `SERVICIO`, on "Nueva factura" and at the till, whose unit price differs from its list price (the price at the sale's branch, BR-INV-024) in either direction carries a co-signature for that line, given by a holder of `price_override.approve` other than the seller, with a reason. A manual header discount above 0 is treated the same, with one co-signature for the sale. The co-signature is bound and consumed as BR-AUTH-011 states (a line's: branch, customer, product, quantity, list price and unit price; the discount's: branch, customer, subtotal and discount), and the sale keeps who authorised each price and the discount, and why. |
| Source | User decisions c-41 c and c-66 a (2026-12-07); the slice 12d list's decision 4 (service lines included until batch billing, slice 21), approved 2026-12-07. V136 lets the seller type any price (`PRICE67` gates the price list only) |
| Status | Draft |
| Enforced by | UC-SAL-003 (step 5, E21, E22, E23; TC-SAL-003-34..37, TC-SAL-003-39), UC-SAL-002 (the authorisations shown), UC-SAL-013 (the list), UC-AUTH-015 (the purposes `PRICE_OVERRIDE`, `SALE_DISCOUNT`); the database (`sale_cosignature_tg`, `V20261207140200__sal_price_cosignature`). Backend built 2026-12-07 (slice 12d stage 3) |
| Related / Conflicts | BR-SAL-006 (the manual discount), BR-SAL-024 (the associate discount takes none), BR-INV-024 (the list price at the branch), BR-AUTH-010, BR-AUTH-011, BR-APR-002 (the co-signer is not the seller). Meets c-97 a (a quote's prices copied to the sale, slice 15): for T4's list |
| Last reviewed | 2026-12-07 |

### BR-SAL-024: The associate discount
| Field | Value |
|---|---|
| Statement | A customer may be an associate (a flag on the customer, never on the consumer final; setting it is a sensitive change, BR-CLI-004). The associate price of a list price is round half up(price × (10 000 − rate) / 10 000), the rate being the company's (basis points, 0 to 5 000; 500 until the company changes it, by a holder of `sale_price.update`). The price list shows it beside the list price (UC-INV-023). At a sale, the associate discount applies only to a sale at the till, a sale counted in a cash session, whose customer is an associate: it is BR-SAL-006's header discount, computed by the server as round half up(subtotal × rate / 10 000), with the rate stored on the sale, shared per line and per DTE line, revenue posted net (as built). A Ventas invoice to an associate outside a cash session gets none, and an associate sale at the till takes no manual discount on top. |
| Source | User decisions D5 (2026-12-01: the associate flag, a sensitive field; the rate a company parameter, 5 %), c-65 c (2026-12-07: the associate discount only at the till), a-47 a (the discount per DTE line, revenue net); the slice 12d list's decisions 1 (at the till is a sale counted in a cash session) and 3 (no manual discount on top), approved 2026-12-07. V136 `PRICE_LISTS57` L11354 (the rate 5 % hard-coded) and `savings57` L11358 ("AHORRO ASOCIADO · 5%"); V136's member test (`tipoCliente` `ASOCIADO_GENTRAC`, the demo customer L11355) is not ported |
| Status | Draft |
| Enforced by | UC-INV-027 (the rate read), UC-INV-028 (the rate changed; E3 `OUT_OF_RANGE`), UC-INV-023 (the associate price shown); UC-SAL-003 (step 5, E2 `NOT_ALLOWED_VALUE` on `discount`; TC-SAL-003-38) and the database (`sale_discount_shape_ck`: the rate stored, the discount computed from it, only on a sale counted in a cash session); UC-SAL-002 (the kind and the rate shown); UC-CLI-003, UC-CLI-004 (the flag; `customer_associate_ck`). Backend of UC-INV-023, 027, 028 built 2026-12-07 (slice 12d stage 1), the sale's side and the flag the same day (stage 3) |
| Related / Conflicts | BR-SAL-005, BR-SAL-006 (one header discount), BR-INV-024, BR-INV-026 (the associate price is the below-cost test), BR-CLI-004 |
| Last reviewed | 2026-12-07 |
