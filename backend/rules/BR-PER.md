# BR-PER: Accounting periods

### BR-PER-001: Periods are the calendar months of the fiscal year
| Field | Value |
|---|---|
| Statement | Accounting periods are the twelve calendar months of the fiscal year, which is the calendar year (BR-TAX-014). |
| Source | Prototype `ledgerEnsurePeriod` L2838-2842 creates a monthly period on demand; `ledgerAddYear` L2914 makes 12 periods for a year typed with no range check; the year 2026 is hard-coded in several helpers (L567, L2618-2619, L2626, L2859) |
| Status | Draft |
| Enforced by | UC-PER-001, UC-PER-002 |
| Related / Conflicts | BR-TAX-014, BR-JRN-004 |
| Last reviewed | 2026-11-17 |

### BR-PER-002: Closing a period
| Field | Value |
|---|---|
| Statement | Closing a period sets it CLOSED in one action, after the user confirms, and logs `period.close` as CRITICAL. A tenant may later require the PERIOD approval plan before the close (BR-APR-001, once UC-APR exists). |
| Source | Prototype `cerrarPeriodo` L2337-2341 (log L2340), button `ledgerPeriods` L2913 |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-PER-003 |
| Related / Conflicts | BR-APR-001: conflict #8, decided 2026-11-18: one action now; when UC-APR exists a tenant can require the PERIOD approval plan, so BR-APR-001 wins where a tenant turns it on. BR-AUD-002; BR-PER-005 refines it (increment 7b-1: no close while a sale of the period waits for the certifier) |
| Last reviewed | 2026-11-18 |
### BR-PER-003: Reopening a period
| Field | Value |
|---|---|
| Statement | Reopening a closed period requires a non-empty motive and logs PERIODO_REABIERTO as CRITICO together with the motive. |
| Source | Prototype `abrirPeriodo` L2343-2357 (log L2354) |
| Status | Draft |
| Enforced by | UC-PER-004 |
| Related / Conflicts | BR-APR-001 (PERIOD plan), BR-AUD-002 The permission is `period.reopen`, apart from `period.close` (proposal, to confirm). |
| Last reviewed | 2026-11-17 |

### BR-PER-004: A fiscal year is opened explicitly
| Field | Value |
|---|---|
| Statement | A fiscal year is opened by one action that creates its twelve monthly periods, all open; a year can be opened once, from 2000 to the year after the current one; and an entry can only be posted into a period that has been opened this way. |
| Source | Proposal (Claude, 2026-11-17), accepted by default when the user answered "continue" to the plan: BR-JRN-004's note asked whether periods must be created in advance. The prototype creates a month on demand when something is posted (`ledgerEnsurePeriod` L2838-2842), and `ledgerAddYear` L2914 takes any typed year with no range check (the year 2026 is hard-coded elsewhere, L567). The range is also a proposal |
| Status | Draft |
| Enforced by | UC-PER-002 (main flow, E2, E3), UC-JRN-001 (E4); UC-TRE-007; UC-PAY-003 (E12); UC-PAY-009 (E8); UC-SAL-003 (E12, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (E9: `JRN_PERIOD_MISSING` for the receipt date), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E8), UC-POS-005 (E9), built with increment 7d (2026-11-26); UC-POS-007 (E7), fix round 2026-11-26; UC-POS-010 (E13), UC-SAL-011 (E9), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2) |
| Related / Conflicts | BR-PER-001, BR-JRN-004, BR-TAX-014. **Decided by the user 2026-12-02, not yet built (review 4i, R1; d-03, c-06)**: at most two months are open, the previous and the current (revised the same day from one open month, so a sale on the 1st always has an open month); the current opens on its own, a month two back cannot stay open: the system warns near the current month's end while the previous is open, and closes it by force when the next month starts (what it does with documents still waiting for an outside party, BR-PER-005, is for the design); a document posts in its own month while open, else in the current month, keeping its own date for the books; revised with an ADR in its own slice |
| Last reviewed | 2026-12-02 (review 4i: Related); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-PER-005: A period does not close while a document of it waits for an outside party
| Field | Value |
|---|---|
| Statement | Refines BR-PER-002. A period cannot be closed while a document dated in it waits for an outside party to settle what its entries must become: from increment 7b-1, a sale pending certification or with its cancellation pending (BR-SAL-010); from the 7d fix round (2026-11-26), a cash session whose close waits for a second person's review (`EN_REVISION`, BR-POS-007), dated by its close date, since its difference posts on that date when confirmed. Widened by the user's D4 (2026-12-01; the 12c list approved 2026-12-07) to a document waiting for another person: from slice 12c, a supplier invoice waiting for the authorisation of its differences with its order (`PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, BR-PAY-021), dated by its invoice date, since its authorisation posts on that date. The close asks each module that holds such documents after it holds the period's row, so a document posted or voided in the period meanwhile is counted. |
| Source | ADR-0018, "Period close" (accepted by the user 2026-11-24): every rejection of a pending sale can then be reversed in its own period, since the ledger refuses a reversal dated in a closed period. A pending cancellation is added by the design of increment 7b-1 (2026-11-24), beyond the ADR's text, for the same reason: the reversal after the certifier's cancellation is dated the sale's date; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (b)). The cash session in review: the user's decision 2026-11-26 (7d fix round, "period close and other holds must treat EN_REVISION as not closed"). The waiting supplier invoice: the user's D4 (a document waiting for another person holds its month) and the 13 list's "Bridge for 12c", until slice 13 takes the same read as its check 5 (c-72 b) |
| Status | Draft |
| Enforced by | UC-PER-003 (E7 `PER_DOCUMENTS_PENDING`, increment 7b-1, through `ledger.api.PeriodHolds`; TC-SAL-003-18, TC-SAL-004-05), UC-SAL-003 (A2: the reversal of a rejection fits in its period), UC-SAL-004 (A2); backend built 2026-11-25 (increment 7b-1); UC-POS-005 (A6: a close above the limit holds the period of today shared), UC-POS-007 (the confirmation dated the close date), and UC-PER-003 E7 with `holder` `CASH_SESSION` (`sales.pos.CashSessionPeriodHolds`; TC-POS-005-14), fix round 2026-11-26; UC-REP-006 (`periods[].holds`: the documents that would refuse the close; TC-REP-006-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); web 2026-11-30 (the control centre's "{n} documentos impiden el cierre" links the periods screen); UC-PER-003 E7 with `holder` `SUPPLIER_INVOICE` (`purchasing.pay.WaitingInvoices`, also `purchasing.api.WaitingSupplierInvoices` for slice 13; TC-PAY-003-42), slice 12c stage 3; UC-PAY-003 (A5: the invoice date's period checked open at recording) and UC-PAY-015 (a discard frees the close; TC-PAY-015-04), slice 12c stage 3 |
| Related / Conflicts | BR-PER-002 (Confirmed, refined; its statement unchanged), BR-JRN-005, BR-SAL-012, BR-SAL-013 |
| Last reviewed | 2026-12-07 (slice 12c stage 3: the waiting supplier invoice, D4); 2026-11-30 (slice 11a-2 web built: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-26; 2026-11-24 |
