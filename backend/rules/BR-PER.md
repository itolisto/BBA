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
| Related / Conflicts | BR-APR-001: conflict #8, decided 2026-11-18: one action now; when UC-APR exists a tenant can require the PERIOD approval plan, so BR-APR-001 wins where a tenant turns it on. BR-AUD-002; BR-PER-005 refines it (increment 7b-1: no close while a sale of the period waits for the certifier). The forced close of R1 (user, 2026-12-02; BR-PER-007, ADR-0023) is a separate system path beside this person's close, not a change of it; BR-PER-008's checks block this close only (13 list, conflict 2, recorded and not reopened) |
| Last reviewed | 2026-12-08 (slice 13a: Related) |
### BR-PER-003: Reopening a period
| Field | Value |
|---|---|
| Statement | Reopening a closed period is a request with a non-empty reason by a holder of `period.reopen`, approved by another holder (BR-PER-009); nothing changes until the approval. The request, its approval and its rejection are each logged as CRITICAL, the reason kept. |
| Source | Prototype `abrirPeriodo` L2343-2357 (log L2354, a direct reopening with a motive); revised by the user's c-21 b (another person approves a reopening) and c-74 b (2026-12-07), and Decision 1 of the 13 list (one step, approved 2026-12-07) |
| Status | Draft |
| Enforced by | UC-PER-004 (the request), UC-PER-005 (its approval), UC-PER-009 (its rejection), slice 13a |
| Related / Conflicts | BR-PER-009 (the request and its limit), BR-APR-001 (revised: the reopening's own subject `PERIOD_REOPEN`, one step), BR-APR-002, BR-AUD-002. The permission is `period.reopen`, apart from `period.close` |
| Last reviewed | 2026-12-08 (slice 13a: a request approved by another holder) |

### BR-PER-004: A fiscal year is opened explicitly
| Field | Value |
|---|---|
| Statement | A fiscal year is opened by one action that creates its twelve monthly periods, the months after the current one `FUTURE` and the others `OPEN` (since slice 13a, BR-PER-006); a year can be opened once, from 2000 to the year after the current one; and an entry can only be posted into a period that has been opened this way. |
| Source | Proposal (Claude, 2026-11-17), accepted by default when the user answered "continue" to the plan: BR-JRN-004's note asked whether periods must be created in advance. The prototype creates a month on demand when something is posted (`ledgerEnsurePeriod` L2838-2842), and `ledgerAddYear` L2914 takes any typed year with no range check (the year 2026 is hard-coded elsewhere, L567). The range is also a proposal |
| Status | Draft |
| Enforced by | UC-PER-002 (main flow, E2, E3), UC-JRN-001 (E4); UC-TRE-007; UC-PAY-003 (E12); UC-PAY-009 (E8); UC-SAL-003 (E12, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (E9: `JRN_PERIOD_MISSING` for the receipt date), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E8), UC-POS-005 (E9), built with increment 7d (2026-11-26); UC-POS-007 (E7), fix round 2026-11-26; UC-POS-010 (E13), UC-SAL-011 (E9), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2) |
| Related / Conflicts | BR-PER-001, BR-JRN-004, BR-TAX-014. **Decided by the user 2026-12-02, not yet built (review 4i, R1; d-03, c-06)**: at most two months are open, the previous and the current (revised the same day from one open month, so a sale on the 1st always has an open month); the current opens on its own, a month two back cannot stay open: the system warns near the current month's end while the previous is open, and closes it by force when the next month starts (what it does with documents still waiting for an outside party, BR-PER-005, is for the design); a document posts in its own month while open, else in the current month, keeping its own date for the books; revised with an ADR in its own slice: ADR-0023 (accepted 2026-12-08), slices 13a (the states, BR-PER-006) and 13b (the posting date, the forced close). BR-PER-006 |
| Last reviewed | 2026-12-08 (slice 13a: the months after the current one FUTURE); 2026-12-02 (review 4i: Related); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-PER-005: A period does not close while a document of it waits for an outside party
| Field | Value |
|---|---|
| Statement | Refines BR-PER-002. A period cannot be closed by a person (the manual close; the forced close records them instead, BR-PER-007, c-71 a) while a document dated in it waits for an outside party to settle what its entries must become: from increment 7b-1, a sale pending certification or with its cancellation pending (BR-SAL-010); from the 7d fix round (2026-11-26), a cash session whose close waits for a second person's review (`EN_REVISION`, BR-POS-007), dated by its close date, since its difference posts on that date when confirmed. Widened by the user's D4 (2026-12-01; the 12c list approved 2026-12-07) to a document waiting for another person: from slice 12c, a supplier invoice waiting for the authorisation of its differences with its order (`PENDIENTE_AUTORIZACION` or `DIFERENCIA_RECHAZADA`, BR-PAY-021), dated by its invoice date, since its authorisation posts on that date. The close asks each module that holds such documents after it holds the period's row, so a document posted or voided in the period meanwhile is counted. Since slice 13a these holds are check 1 (sales, cash sessions) and check 5 (supplier invoices) of BR-PER-008, asked through `ledger.api.PeriodCloseChecks`. |
| Source | ADR-0018, "Period close" (accepted by the user 2026-11-24): every rejection of a pending sale can then be reversed in its own period, since the ledger refuses a reversal dated in a closed period. A pending cancellation is added by the design of increment 7b-1 (2026-11-24), beyond the ADR's text, for the same reason: the reversal after the certifier's cancellation is dated the sale's date; accepted by the user 2026-11-25 (ADR-0018, amendment 1 (b)). The cash session in review: the user's decision 2026-11-26 (7d fix round, "period close and other holds must treat EN_REVISION as not closed"). The waiting supplier invoice: the user's D4 (a document waiting for another person holds its month) and the 13 list's "Bridge for 12c", until slice 13 takes the same read as its check 5 (c-72 b) |
| Status | Draft |
| Enforced by | UC-PER-006 and UC-PER-003 E7 through `ledger.api.PeriodCloseChecks` (slice 13a); UC-PER-003 (E7 `PER_DOCUMENTS_PENDING`, increment 7b-1, through `ledger.api.PeriodHolds`; TC-SAL-003-18, TC-SAL-004-05), UC-SAL-003 (A2: the reversal of a rejection fits in its period), UC-SAL-004 (A2); backend built 2026-11-25 (increment 7b-1); UC-POS-005 (A6: a close above the limit holds the period of today shared), UC-POS-007 (the confirmation dated the close date), and UC-PER-003 E7 with `holder` `CASH_SESSION` (`sales.pos.CashSessionPeriodHolds`; TC-POS-005-14), fix round 2026-11-26; UC-REP-006 (`periods[].holds`: the documents that would refuse the close; TC-REP-006-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2); web 2026-11-30 (the control centre's "{n} documentos impiden el cierre" links the periods screen); UC-PER-003 E7 with `holder` `SUPPLIER_INVOICE` (`purchasing.pay.WaitingInvoices`, also `purchasing.api.WaitingSupplierInvoices` for slice 13; TC-PAY-003-42), slice 12c stage 3; UC-PAY-003 (A5: the invoice date's period checked open at recording) and UC-PAY-015 (a discard frees the close; TC-PAY-015-04), slice 12c stage 3 |
| Related / Conflicts | BR-PER-002 (Confirmed, refined; its statement unchanged), BR-PER-007, BR-PER-008, BR-JRN-005, BR-SAL-012, BR-SAL-013 |
| Last reviewed | 2026-12-08 (slice 13a: the manual close only; checks 1 and 5 of BR-PER-008); 2026-12-07 (slice 12c stage 3: the waiting supplier invoice, D4); 2026-11-30 (slice 11a-2 web built: Enforced by); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-26; 2026-11-24 |

### BR-PER-006: The open months
| Field | Value |
|---|---|
| Statement | A month is `FUTURE` ("Por abrir") until the calendar reaches it, by the business date of America/Guatemala (a company setting later); nothing posts into a `FUTURE` month. It opens on its own once the month starts: by the nightly job, or by the first posting or period check that needs it, under the period's row. At most the previous and the current month are open; the exceptions are a reopening (BR-PER-009) and December, which stays open until a company parameter's date (provisional a-60: default 31 March of the next year). |
| Source | The user's R1 (2026-12-02, review 4i); the 13 list approved 2026-12-07 with its Decision 2 (no posting into a future month); ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | UC-PER-001 (the state `FUTURE`), UC-PER-002 (the months after the current one created `FUTURE`), UC-JRN-001 E22 (`JRN_PERIOD_FUTURE`) and A-open (every posting through `ledger.api.Postings` opens a month that has started), the nightly opening (`UseCase-PER.md`, "The nightly pass"), slice 13a; at most two open months and December's date: the forced close, UC-PER-003 A3, slice 13b stage 3 (TC-PER-003-18, TC-PER-003-21; the pass at start-up, TC-PER-003-24) |
| Related / Conflicts | BR-PER-004, BR-PER-007, BR-PER-009, BR-JRN-004 |
| Last reviewed | 2026-12-08 |

### BR-PER-007: The forced close
| Field | Value |
|---|---|
| Statement | When a new month starts, the system closes any month two back that is still open, a reopened month past its limit (BR-PER-009) and December past its parameter's date (BR-PER-006). It never waits for a check or a holder: it marks the month `closed_with_pending` when any blocking check of BR-PER-008 fails and keeps what each counted; what resolves later posts in the current month (BR-JRN-018, BR-JRN-019). It is done by the system actor and logged as CRITICAL. |
| Source | The user's R1 (2026-12-02) and c-71 a (2026-12-07); the 13 list; ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | UC-PER-003 A3, slice 13b stage 3 (2026-12-08): `ledger.per.PeriodForcedClose` in the nightly pass (`PeriodOpening`, `ledger.api.PeriodJob`), TC-PER-003-18..24; the database: `accounting_period_guard` and `accounting_period_insert_guard` (`V20261209000900__per_forced_close`: a forced close names no person and keeps its snapshot, its marks change only with a close or a reopening, a closed month is not rewritten; TC-PER-003-23); what resolves later in the current month, TC-PER-003-26 (a cancellation already asked: ADR-0023 amendment 2, accepted 2026-12-08) |
| Related / Conflicts | BR-PER-002 (Confirmed: a person's close, unchanged; the forced close is a separate system path R1 decided, recorded as the 13 list's conflict 2), BR-PER-005, BR-PER-008, BR-SAL-013, BR-POS-007 |
| Last reviewed | 2026-12-08 |

### BR-PER-008: The close checks
| Field | Value |
|---|---|
| Statement | Before a person closes a month, each module answers its checks of that month. Blocking: (1) the holds of BR-PER-005 (sales pending certification or cancellation, cash closes in review); (2) each bank account with book items or a statement in the month has the month's reconciliation closed; (3) no cash session opened in the month is still open; (4) the last completed weekly balance check found no difference; (5) no supplier invoice of the month waits for the authorisation of its differences; (6) the month's depreciation is generated (once slice 19's depreciation merges). Warnings only: cash deposits in transit, with their age (once 14e merges). A blocking check refuses the manual close; a warning needs the person's confirmation. The warning of slice 14e counts the cash deposits still in transit (BR-POS-015) dated on or before the month's last day, with the oldest's age in days at that day (`oldestDays`, shown only to a holder of `cash.read`). |
| Source | The user's c-22 c, c-72 b, c-87 c and c-118 b (2026-12-07); the 13 list (its Decision 5: a bank account with book items in the month and no statement blocks); ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | UC-PER-003 (E7, E8), UC-PER-006, UC-REP-006, slice 13a (checks 1 to 5); check 6 by `assets`' `DepreciationPeriodChecks` (slice 19a stage 5, built at 13a's merge, 2026-12-08; TC-AST-008-04); the warning when 14e merges; the warning `POS_DEPOSITS_IN_TRANSIT` by `sales`' `CashSessionPeriodChecks` (slice 14e stage 1, 2026-12-11; `CloseCheck.oldestDays`; TC-POS-021-07); check 8 `ASO_MOVEMENTS_UNPOSTED` by `association`'s `AssociationPeriodChecks` (T-ASOC S6, 2026-12-20; BR-ASO-029; listed only for an association; TC-ASO-081-20) |
| Related / Conflicts | BR-PER-002 (Confirmed, refined: its statement unchanged), BR-PER-005, BR-PER-007, BR-TRE-012, BR-POS-007, BR-PAY-021; BR-POS-015 (slice 14e) |
| Last reviewed | 2026-12-11 (slice 14e: the warning built); 2026-12-08 |

### BR-PER-009: Reopening with a request and a limit
| Field | Value |
|---|---|
| Statement | A holder of `period.reopen` requests the reopening of any closed month with a reason (1 to 500 characters); another holder approves or rejects it, never the requester (one step). A month has at most one pending request. Approved, the month is open until the end of the 7th day counting the day of the approval (America/Guatemala), unless a person closes it before; past that it is closed by force (BR-PER-007). |
| Source | The user's c-21 b and c-74 b (2026-12-07); the 13 list's Decision 1 (one step by another holder, approved 2026-12-07, BR-APR-001 revised); ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | UC-PER-004, UC-PER-005, UC-PER-009, slice 13a; the forced close past the limit, UC-PER-003 A3, slice 13b stage 3 (TC-PER-003-20); the database since 13b: the limit set only by the approval and cleared only by a close (`accounting_period_guard`, TC-PER-003-23) |
| Related / Conflicts | BR-PER-003, BR-APR-001, BR-APR-002, BR-AUD-002 |
| Last reviewed | 2026-12-08 |

### BR-PER-010: The warnings to close the previous month
| Field | Value |
|---|---|
| Statement | From the 20th of a month while the previous month is still open, "Por atender" shows a line to every holder of `period.close`; an email reaches them on the 20th and on the last day of the month. |
| Source | The user's c-73 b (2026-12-07); the 13 list; ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | UC-REP-004 (the line `PERIOD_CLOSE_DUE`), slice 13a; the emails, UC-PER-003 A4, slice 13b stage 3 (`ledger.per.PeriodWarnings`, once per company, month and day through `period_close_warning`; TC-PER-003-25) |
| Related / Conflicts | BR-PER-006, BR-REP-009 |
| Last reviewed | 2026-12-08 |

### BR-PER-012: December does not close without its year's closing entry
| Field | Value |
|---|---|
| Statement | A blocking close check of December, `PER_YEAR_CLOSE_MISSING`, fails while some result account of the year has a balance and no closing entry stands (BR-JRN-020); a person's close is then refused (`PER_DOCUMENTS_PENDING`) and the month's forced close records it as closed with what was pending (BR-PER-007). Every other month passes it, and December passes it before 31 December of its year, when the closing cannot yet be requested (a December closed earlier is reopened to close its year, BR-PER-013). The request of the closing does not meet this check itself, but meets December's others (`PER_YEAR_CLOSE_CHECKS_FAILED`). |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional |
| Status | Draft |
| Enforced by | UC-PER-003 (the check list), UC-PER-006, UC-PER-012 (TC-PER-012-03); `ledger.per.YearCloseCheck`; UC-PER-010, UC-PER-011 (slice 22) |
| Related / Conflicts | BR-PER-007, BR-PER-008, BR-JRN-020, BR-JRN-022 |
| Last reviewed | 2026-12-12 (slice 22) |

### BR-PER-013: A closing after a forced close needs December reopened
| Field | Value |
|---|---|
| Statement | A December closed by force without its closing entry (BR-PER-012, BR-PER-007) is reopened by the request of BR-PER-009 before the closing is requested; the closing entry never posts in a closed month (BR-JRN-022). |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional |
| Status | Draft |
| Enforced by | UC-PER-010 E4 (`PER_DECEMBER_CLOSED`) |
| Related / Conflicts | BR-PER-009, BR-PER-012, BR-JRN-022 |
| Last reviewed | 2026-12-12 (slice 22) |
