# BR-JRN: Journal entries

Seeded from prototype V52. The winning `crearPartida` is the override at L2848-2854; the original at L718 is dead (the earlier citations pointed to it). Periods have their own file: `BR-PER.md`. Status Draft until confirmed.

### BR-JRN-001: Entry must balance exactly
| Field | Value |
|---|---|
| Statement | The sum of debits equals the sum of credits, to the cent, or the entry is rejected. |
| Source | Prototype `crearPartida` L2852 (overrides L718 L741-743) |
| Status | Draft |
| Enforced by | UC-JRN-001 (E13); UC-TRE-007; UC-PAY-003 (step 9); UC-PAY-009 (step 7); UC-SAL-003 (steps 9 and 11, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (step 9: the receipt's entry balances, the debit of the amount against the credits of its applications), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (step 6), UC-POS-005 (step 5), built with increment 7d (2026-11-26); UC-POS-007 (step 5), fix round 2026-11-26; UC-POS-010, UC-SAL-011 (their postings), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2); UC-PRL-049 (E6), UC-PRL-026 (E9), UC-PRL-021 (E4) (the 500-line cap on the PL and the payment's EG) (T-PRL P1, built 2026-12-14) |
| Related / Conflicts | BR-JRN-002 |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-JRN-002: Minimum two lines, one side per line
| Field | Value |
|---|---|
| Statement | An entry has at least 2 lines with an amount, and no line carries both a debit and a credit. |
| Source | Prototype `crearPartida` L2851-2852 (overrides L718 L725-737); lines with zero debit and credit are dropped silently before counting |
| Status | Draft |
| Enforced by | UC-JRN-001 (E6, E7, E8) |
| Related / Conflicts | BR-JRN-001, BR-JRN-007 |
| Last reviewed | 2026-11-17 |

### BR-JRN-003: Posting accounts only
| Field | Value |
|---|---|
| Statement | Lines may only reference posting accounts (role `M`, not grouping accounts `S`). |
| Source | Prototype `crearPartida` L2851 (overrides L718 L726-729); account fields in `astraNomenclaturaOficialV41` L11235 |
| Status | Draft |
| Enforced by | UC-JRN-001 (E10); UC-TRE-007 |
| Related / Conflicts | BR-COA-001 |
| Last reviewed | 2026-11-17 |

### BR-JRN-004: Open period required
| Field | Value |
|---|---|
| Statement | An entry can only be created or posted in an accounting period whose status is open. |
| Source | Prototype `crearPartida` L2849 (overrides L718); a second posting guard with different texts exists at L5820 |
| Status | Draft |
| Enforced by | UC-JRN-001 (E5), UC-JRN-004 (E3); UC-TRE-007, UC-TRE-008; UC-PAY-003 (E12), UC-PAY-004 (E6); UC-PAY-009 (E8), UC-PAY-010 (E4); UC-SAL-003 (E12, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (E9: the period of the receipt date open), UC-SAL-010 (E4: the reversal in the receipt's period), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E8), UC-POS-005 (E9), built with increment 7d (2026-11-26); UC-POS-006 (E8), built with increment 7d (2026-11-26); UC-POS-007 (E7), fix round 2026-11-26; UC-POS-010 (E13), UC-POS-011 (E9), UC-SAL-011 (E9), UC-SAL-012 (E9), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2); UC-PAY-021 (E8: the open period of a payment to SAT's posting), slice 14a; UC-POS-019 (a shortage repayment's reversal, slice 15b stage 5), UC-SAL-033 |
| Related / Conflicts | BR-PER-001. The prototype creates a missing monthly period already open for any year (`ledgerEnsurePeriod` L2838-2842), which defeats the control: decision for the user whether periods must be created in advance Decided by default on 2026-11-17: periods are opened in advance (BR-PER-004), so a month with no period refuses the posting. The check and the posting happen under a lock on the period row, so a close that races a posting cannot be overtaken by it. Since slice 13b a module's document of a closed month posts in the current month instead (BR-JRN-018), so for a module's posting this rule binds the month the entry is dated in. |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-JRN-005: Voiding is a reversal
| Field | Value |
|---|---|
| Statement | A posted entry's lines and amounts are never edited or deleted; voiding creates a reversal entry (debits and credits swapped, referencing the original, carrying its partner, BR-JRN-017) and marks the original ANULADA with its motive. The reversal is dated like the original, except a manual entry's, which may be dated later (BR-JRN-008, ADR-0021), and, since slice 13b, a document's whose entry's month is closed, which is dated today (BR-JRN-019). |
| Source | Prototype `anularPartida` L758-774: only CONTABILIZADA entries can be voided; the reversal has type AJ and concept "ANULACIÓN de N: motivo"; L772 sets estado, motivo and reversaId on the original; the reversal goes through the same guards, so a closed period refuses it (L2848-2849). Law: Código de Comercio art. 373, entries without blanks or erasures (ICNL copy, off-list, PARTIAL) Revised 2026-12-07 (slice 12e): user decision D6 of 2026-12-01 and c-07 b, a manual entry's reversal on a date the person chooses (ADR-0021, accepted by the user 2026-12-07). |
| Status | Draft |
| Enforced by | UC-JRN-004 (main flow, E1 to E6); UC-TRE-008; UC-PAY-004 (step 4, E6); UC-PAY-010 (step 4, E4); UC-SAL-004 (E7 and step 6: the reversals on the sale's date, `Postings.checkVoid` first; increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-010 (step 4, E4: the receipt's entry reversed on its date), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-006 (the reversal on the deposit's date), built with increment 7d (2026-11-26); UC-POS-011, UC-SAL-012 (the reversal on the entry's date), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2); since slice 12e (2026-12-07): UC-JRN-004 (the reversal's date, E3 and E13), the database's `journal_entry_insert_guard` and `journal_entry_void_only` as replaced by `V20261207150200__jrn_entry_partner` (a document's reversal on its original's date and period, a manual entry's on its date or later; TC-JRN-004-29, TC-JRN-004-31); UC-AST-009 (E6: a depreciation run's reversal in its month, through `Postings.voidFor`, TC-AST-009-02), slice 19a stage 4, built 2026-12-08; since slice 13b, a document's reversal after a closed month: BR-JRN-019; UC-AST-015 (an asset's write-off's void, its reversal through `Postings.voidFor`: on the entry's date while its month is open, else today, BR-JRN-019; slice 19b stage 2, TC-AST-015-02, TC-AST-015-04); UC-PAY-023 (a payment to SAT's void), slice 14a, UC-SAL-033 |
| Related / Conflicts | BR-JRN-004, BR-FIN-001. The prototype writes no audit event when voiding (L758-774); ADR-0010 requires one. The open question about reversing into a closed period is answered by the prototype (refused); to confirm Reversal type is `AJ` in the prototype: its `crearPartida` takes `documentClass`, then the origin map (ANULACION gives AJ, L2850), and `anularPartida` passes no document class; since slice 12e (2026-12-07) the reversal's class is `RV` (BR-NUM-001, D1). Conflict #13 (BR-TRE-011: a manual reversal dated later than its original on a bank's ledger account), decided 2026-12-07 with option (a): BR-TRE-011 and BR-TRE-013 revised, this rule unchanged. BR-JRN-008 adds the reason, the permission and the closed-period refusal. |
| Last reviewed | 2026-12-08 (slice 19b at 13b's merge: Enforced by, UC-AST-015); 2026-12-08 (slice 13b stage 1: Statement and Enforced by, BR-JRN-019); 2026-12-08 (slice 19a stage 4: Enforced by); 2026-12-07 (slice 12e: Statement, the manual reversal's date); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-25; 2026-11-24 |

### BR-JRN-006: Entry states
| Field | Value |
|---|---|
| Statement | A journal entry is CONTABILIZADA on creation and can later become ANULADA; there is no draft state. |
| Source | Prototype `crearPartida` L2853 (overrides L750). Confirmed by the user on 2026-11-20 (question c-05, option a: posted on save, for now) |
| Status | Confirmed |
| Enforced by | UC-JRN-001 (main flow: posted on creation), UC-JRN-004 |
| Related / Conflicts | BR-APR-001 lists JOURNAL as approvable (capture, review, approval), but the user chose on 2026-11-20 that a manual entry posts when it is saved, with `journal.post` (c-05). Approval of entries can be added later as a draft state before posting, without changing what a posted entry is; `journal.create`, `journal.review` and `journal.approve` stay unused until then. |
| Last reviewed | 2026-11-20 |

### BR-JRN-007: Amounts are non-negative integer cents
| Field | Value |
|---|---|
| Statement | Debit and credit amounts are non-negative integers in cents. |
| Source | ADR-0005. Prototype gap: `crearPartida` L2851 rejects only both-sides lines; negative or non-integer amounts are flagged later by the ledger audit (L12124) |
| Status | Draft |
| Enforced by | UC-JRN-001 (E2) |
| Related / Conflicts | BR-JRN-002 |
| Last reviewed | 2026-11-17 |

### BR-JRN-008: Voiding needs a reason, and a reversal cannot be voided
| Field | Value |
|---|---|
| Statement | Voiding a posted entry needs a non-empty reason and the permission `journal.void`, and the entry must be in state POSTED; an entry that is itself a reversal cannot be voided; and the reversal is dated like the original, so it is refused when that date's period is closed. Since slice 12e (2026-12-07) a manual entry's void may name the reversal's date instead: on or after the original's date, in a period that is open (the original's own period may be closed by then; it is not written). A document's void keeps the original's date while the original's month is open, and is dated today once that month is closed (BR-JRN-019, slice 13b, c-75 a); a document has no chosen date. |
| Source | Proposal (Claude, 2026-11-17), accepted by default when the user answered "continue" to the plan. The prototype has no manual void of an entry: `anularPartida` L758-774 is reached only from the sale void `anularVenta` L1036 and checks neither a reason nor a permission (the sale void asks for a reason, L1019); it would void a reversal again, chaining reversals. The closed-period refusal follows from the reversal going through the posting guards (BR-JRN-005, BR-JRN-004) Revised 2026-12-07 (slice 12e, approved by the user with the 12e list): D6 of 2026-12-01 and c-07 b; ADR-0021 (accepted by the user 2026-12-07). |
| Status | Draft |
| Enforced by | UC-JRN-004 (E1 to E6); since slice 12e (2026-12-07): UC-JRN-004 (E3 for the reversal date's period, E13 `JRN_REVERSAL_DATE_BEFORE_ENTRY`; TC-JRN-004-25 to TC-JRN-004-27), the database's insert and void guards (`V20261207150200__jrn_entry_partner`; TC-JRN-004-29); since slice 13b (2026-12-08) a document's void: BR-JRN-019 |
| Related / Conflicts | BR-JRN-005, BR-JRN-004, BR-AUD-002; BR-APR-007 (its author cannot void it, the user's decision 2026-11-25); ADR-0021 (the manual reversal's date); conflict #13 (BR-TRE-011), decided 2026-12-07 with option (a): BR-TRE-011 and BR-TRE-013 revised |
| Last reviewed | 2026-12-08 (slice 13b stage 1: Statement, a document's void); 2026-12-07 (slice 12e: Statement, the manual reversal's date); 2026-11-17 |

### BR-JRN-009: An account that requires a dimension cannot be posted to yet
| Field | Value |
|---|---|
| Statement | A line may not use a posting account that requires a cost centre, a business line or a project (BR-COA-004) while a line cannot carry that dimension; the refusal lifts when the dimension use cases exist. |
| Source | Proposal (Claude, 2026-11-17), accepted by default when the user answered "continue" to the plan: the settings were built in UC-COA-004 and "take effect when the journal-entry use cases read them", but no dimension master exists (UC-DIM is not written). Refusing keeps the settings meaningful and leaves no free-text codes to migrate |
| Status | Superseded by BR-JRN-013 (2026-11-20: lines carry dimensions, ADR-0015) |
| Enforced by | none since 2026-11-20 (it was UC-JRN-001 E12); its error code `JRN_ACCOUNT_REQUIRES_DIMENSION` is retired |
| Related / Conflicts | BR-COA-004, BR-DIM-002, BR-JRN-013 |
| Last reviewed | 2026-11-20 |

### BR-JRN-010: Size limits and the optional concept
| Field | Value |
|---|---|
| Statement | An entry has at most 500 lines; its concept and each line description are at most 200 characters; the concept is optional and, when empty, is taken from the first non-empty line description. A manual entry may carry a reference (the number of the document behind it) of at most 30 characters on one line. |
| Source | The limits are a proposal (Claude, 2026-11-17; the prototype has none, its line counter only grows). The optional concept is the winning manual save `ledgerSaveJournal` L7438-7439 (falls back to the first line description, then "Partida manual"; the earlier save L2883 required it). The reference is the field "Referencia" of the prototype's entry form (`j18Ref` L9016, stored at L2853); kept by the user's approval of the roadmap, 2026-11-20 (review P2); the 30-character limit is the column's since 2026-11-17 |
| Status | Draft |
| Enforced by | UC-JRN-001 (E2, A2); UC-AST-007 (E6: a depreciation run's entry, aggregated by class account and dimensions so it stays within the lines' bound, BR-AST-009), slice 19a stage 4, built 2026-12-08; UC-INV-021 (slice 12f: 1 to 499 lines, the entry's credit making 500 at most) |
| Related / Conflicts | none |
| Last reviewed | 2026-12-08 (slice 12f: Enforced by); 2026-12-08 (slice 19a stage 4: Enforced by); 2026-11-20 |

### BR-JRN-011: Active accounts only
| Field | Value |
|---|---|
| Statement | Lines may only reference active posting accounts. |
| Source | Proposal (Claude, 2026-11-17). The prototype's checks (`crearPartida` L2851) do not read the account's status, so an inactive account can be posted to; the V41 chart has inactive grouping accounts only (the card of an inactive account says "Baja"). Raised as an open question for the user |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-JRN-001 (E11); UC-TRE-007; UC-PAY-003 (E12); UC-PAY-009 (E8: the bank's ledger account; the debit lines copied from the invoices are BR-JRN-015's); UC-SAL-003 (E12, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (E9: the cash or bank account of the debit line; the copied credit lines are BR-JRN-016's), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E8), UC-POS-005 (E9), built with increment 7d (2026-11-26); UC-POS-007 (E7), fix round 2026-11-26; UC-POS-010 (E13), UC-SAL-011 (E9: its credit line; the copied debits exempt, BR-JRN-016), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2) |
| Related / Conflicts | BR-JRN-003, BR-COA-001; BR-JRN-015 (refines it: a supplier payment's debit lines copied from its invoices are not refused for an account inactive now, user decision 2026-11-23) Slice 22 (conflict #24, decided 2026-12-11 under the standing decision and by the user on 2026-12-12, as built): a closing entry's lines are exempt, BR-JRN-020. |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-JRN-012: Largest amount of a line
| Field | Value |
|---|---|
| Statement | A line's debit or credit is at most 1 000 000 000 000 cents (GTQ 10 000 000 000.00), so an entry of 500 lines stays below 2^53 and the total is exact in the browser's numbers. |
| Source | Proposal (Claude, 2026-11-17): JSON numbers are doubles in JavaScript and integers are exact only to 2^53 (about 9.007e15); the prototype has no limit. The limit is a technical one; a smaller business limit is for the user to decide |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-JRN-001 (E2, TC-JRN-001-30); database check on `journal_entry_line` |
| Related / Conflicts | BR-JRN-007, ADR-0005 |
| Last reviewed | 2026-11-18 |
### BR-JRN-013: Dimensions of a line
| Field | Value |
|---|---|
| Statement | A line of a manual entry carries a cost centre, a business line and a project when its account requires them; every dimension value a line carries (branch, cost centre, business line, project) exists in the company and is active; a reversal's lines carry exactly the dimensions of the lines they reverse, whatever the values' state at the time of the void. |
| Source | The account flags of the prototype's card ("Exigir centro de costo / línea de negocio / proyecto", L11694-11698), which the prototype stores and never reads (L11553). Proposed with ADR-0015 and approved by the user with increment 2 (2026-11-20, "go with recommendation"). It supersedes BR-JRN-009 |
| Status | Draft |
| Enforced by | UC-JRN-001 (E12, E18), UC-JRN-004 (step 5); database: `journal_entry_line_account_guard` (required and active, skipped for a reversal) and `journal_entry_void_only` (a reversal's lines mirror the dimensions too); UC-TRE-007; UC-PAY-003 (E12: the invoice's branch, cost centre, business line and project on every line, no default filled in); UC-PAY-009 (step 7: each debit line carries its invoice's credit line's dimensions, which BR-JRN-015 does not refuse for being inactive now nor for a dimension its account requires now; E8: the bank's credit line keeps both tests); UC-SAL-003 (E12, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (step 9: the credit lines carry their sales' dimensions, the debit line none; E9), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E8), UC-POS-005 (E9), built with increment 7d (2026-11-26); UC-POS-007 (E7), fix round 2026-11-26; UC-TRE-015 (the settlement's lines carry its dimension values), built with increment 10a (2026-11-26); UC-POS-010 (E13), UC-SAL-011 (step 6: the debit lines carry the receipt's credit lines' values, exempt by BR-JRN-016), designed with increment 10a-2 (2026-11-27), backend and web built the same day (stages 1 and 2); UC-AST-007 (E6: a depreciation run's lines carry each asset's branch, cost centre and business line, checked by the ledger at the posting; the completion and the load refuse an asset without a dimension its class's expense account requires, `AST_DIMENSION_REQUIRED`), slice 19a stage 4, built 2026-12-08; UC-POS-017 (a shortage repayment's lines carry the dimensions its accounts require, slice 15b stage 5); UC-PAY-033 (a refund's credit line carries the advance's branch; an inactive branch refused first, E4), slice 14c-1 stage c |
| Related / Conflicts | BR-COA-004, BR-DIM-002, BR-JRN-005, BR-JRN-011 (the same "active only" rule for accounts), BR-JRN-015 (refines it for a supplier payment's copied lines: neither the active nor, since 2026-11-24, the required test) |
| Last reviewed | 2026-12-08 (slice 19a stage 4: Enforced by); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-JRN-014: A document's entries are voided from the document
| Field | Value |
|---|---|
| Statement | An entry that belongs to a document (posted by a module for an invoice, a payment, a payroll...) is voided only by voiding the document, which reverses every live entry of the document; a person cannot void it from the journal. |
| Source | ADR-0016 (accepted by the user with increment 3, 2026-11-20). In the prototype only a sale reverses its entries (`anularVenta` L1018 calling `anularPartida` L1036-1037); nothing stops voiding a document's entry by hand |
| Status | Draft |
| Enforced by | UC-JRN-004 (E6: an entry that belongs to a document is refused), `ledger.api.Postings.voidFor` (UC-TRE-008, the first document that posts, increment 6a); database: for a bank movement's entry, the deferred check `journal_entry_bank_movement_tg` (migration `tre_bank_movement`); UC-TRE-007; UC-PAY-003 (the entry names the invoice), UC-PAY-004 (step 4: `Postings.voidFor`); database, since increment 6c-1: the purchasing-owned deferred check `journal_entry_supplier_invoice_tg` on `journal_entry` for `SUPPLIER_INVOICE` (migration `V20261123140200__pay_supplier_invoice`; TC-PAY-003-23); since increment 6c-2: UC-PAY-009 (the entry names the payment), UC-PAY-010 (step 4: `Postings.voidFor`), and the purchasing-owned deferred check `journal_entry_supplier_payment_tg` for `SUPPLIER_PAYMENT` (migration `V20261123160200__pay_supplier_payment`; TC-PAY-009-09, TC-PAY-009-11); UC-SAL-003 (the two entries name the sale), UC-SAL-004 (step 6: `Postings.voidFor`); database, with increment 7b-1: the sales-owned deferred check on `journal_entry` for `SALE` (migration `sal_sale`; TC-SAL-003-24); backend built 2026-11-25 (increment 7b-1); UC-SAL-009 (the entry names the receipt), UC-SAL-010 (step 4: `Postings.voidFor`), and the sales-owned deferred check `journal_entry_receipt_tg` for `RECEIPT` (migration `V20261125120100__sal_receipt`; TC-SAL-009-18), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 and UC-POS-005 (the entries name the deposit and the session; the sales-owned deferred checks `journal_entry_cash_deposit_tg` and `journal_entry_cash_session_tg`; TC-POS-004-10, TC-POS-005-11), built with increment 7d (2026-11-26); UC-POS-006 (`Postings.voidFor(CASH_DEPOSIT)`), built with increment 7d (2026-11-26); UC-POS-007 (the confirmation's entry names the session), fix round 2026-11-26; UC-TRE-018 (a card settlement's entry, document `CARD_SETTLEMENT`, voided from it), built with increment 10a (2026-11-26); for a card settlement's entry, `journal_entry_card_settlement_tg` and `card_settlement_check_tg` (migration `tre_card_settlement`, 10a stage 2, TC-TRE-015-08); UC-POS-010 and UC-POS-011 (document `CASH_DEPOSIT_CORRECTION`, voided from it), UC-SAL-011 and UC-SAL-012 (document `RECEIPT_RETURN`, voided from it), designed with increment 10a-2 (2026-11-27); since 10a-2 stage 1 (2026-11-27): UC-POS-010 (the entry names the correction), UC-POS-011 (`Postings.voidFor`); database: the sales-owned deferred check `journal_entry_cash_deposit_correction_tg` for `CASH_DEPOSIT_CORRECTION` (`V20261127120300__pos_deposit_correction`; TC-POS-010-15, TC-POS-010-17); since 10a-2 stage 2 (2026-11-27): UC-SAL-011 (the entry names the return), UC-SAL-012 (`Postings.voidFor`); database: the sales-owned deferred check `journal_entry_receipt_return_tg` for `RECEIPT_RETURN` (`V20261127140100__sal_receipt_return`; TC-SAL-011-14, TC-SAL-011-15); UC-INV-022 (slice 12f: an opening load's entry reversed by its void, `Postings.voidFor`); UC-REP-020 and UC-REP-021 (a voided sale counts nowhere; T-PRICE stage 3); UC-POS-019 (a shortage repayment's void reverses its entry, slice 15b stage 5); UC-PAY-033 and UC-PAY-034 (an advance's refund posts its IN entry and its void reverses it, `Postings.voidFor`), slice 14c-1 stage c; UC-POS-022 (a confirmation's entry voided only with its confirmation; slice 14e), UC-SAL-033; UC-PAY-055 (slice 14d-2); UC-PAY-044 (an expense report's entry, slice 14c-2) |
| Related / Conflicts | BR-JRN-005, BR-JRN-008, BR-PAY-011, BR-PAY-012 (a supplier invoice's entry, voided from the invoice) |
| Last reviewed | 2026-12-11 (slice 14e: Enforced by, UC-POS-021..023); 2026-12-08 (slice 12f: Enforced by); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-25; 2026-11-24 |
### BR-JRN-015: A supplier payment's debit lines copy its invoices' credit lines
| Field | Value |
|---|---|
| Statement | Refines BR-JRN-011 and BR-JRN-013. A debit line of a supplier payment's entry (origin PURCHASING, type EG, document SUPPLIER_PAYMENT) carries the account and the branch, cost centre, business line and project of the credit line of the entry of the invoice it pays, for that payment line's amount; like a reversal's line, it is not refused because that account or those values are inactive now, nor because its account requires a dimension now that the copied line does not carry. It is still refused when its account is not a posting account, and every other line of the entry (the credit to the bank's ledger account included) keeps every test. The database enforces the exemption only for those debit lines and refuses at commit any of them that is not such a copy. |
| Source | User decision, 2026-11-23 (after the design of increment 6c-2): payments skip the "active" check on the values copied from the invoice, the exemption narrow and enforced by the database, not trusted from the application. Without it, a payment of an invoice whose cost centre or own payables account was deactivated since could never be posted, and the payable could not be cleared on the account it was booked on (BR-PAY-018). The required-dimension check added to the exemption by the user on 2026-11-24 (security review of 6c-2, decision 4): a payables account set to require a cost centre after the invoice was posted without one would otherwise block the payment |
| Status | Draft |
| Enforced by | UC-PAY-009 (step 7, E8; TC-PAY-009-07, TC-PAY-009-15); `ledger.api.Postings.post` (a `DocumentType` that copies its debits, `SUPPLIER_PAYMENT`); database: `journal_entry_line_account_guard` (migrations `V20261123160300__jrn_payment_line_exemption` and `V20261124100100__jrn_payment_required_dimension`: the exemption) and purchasing's `supplier_payment_entry_agrees`, run by `journal_entry_supplier_payment_tg` and the payment's own deferred check (migration `V20261123160200__pay_supplier_payment`: the proof; TC-PAY-009-09) |
| Related / Conflicts | BR-JRN-011 (Confirmed, refined: its statement unchanged), BR-JRN-013 (refined), BR-JRN-005 (the same stance for a reversal), BR-PAY-018 (what the payment posts), BR-PAY-012 (the invoice's credit line) |
| Last reviewed | 2026-11-24 |


### BR-JRN-016: A receipt's credit lines copy its sales' debit lines
| Field | Value |
|---|---|
| Statement | Refines BR-JRN-011 and BR-JRN-013, as BR-JRN-015 does for supplier payments. A credit line of a receipt's entry (origin SALES, type IN, document RECEIPT) carries the account and the branch, cost centre, business line and project of the debit line of the entry of the sale it collects, for that application's amount; it is not refused because that account or those values are inactive now, nor because its account requires a dimension now that the copied line does not carry. It is still refused when its account is not a posting account, and the receipt's debit line (the cash or bank account) keeps every test. The database enforces the exemption only for those credit lines and refuses at commit any of them that is not such a copy. From increment 10a-2 (built 2026-11-27) a returned cheque's entry (origin SALES, type EG, document RECEIPT_RETURN) mirrors its receipt's: each of its debit lines carries the account and the branch, cost centre, business line and project of the receipt's credit line it mirrors, for that application's amount, and is exempt in the same way; its credit line (the bank's ledger account) keeps every test, and the database refuses at commit any such debit that is not a copy of the receipt's credit line. Slice 20f's widening (a payroll run's entry, document PAYROLL_RUN, crediting each deducted sale's receivable as a copy of the sale's debit line) was removed by V270 slice A3 (2026-12-15): payroll deducts no store credit, so a PL entry has no receivable credit line to copy. |
| Source | Proposed with the design of increment 7b-2 (2026-11-25) and accepted by the user the same day ("Yes, same as payments"): the reason of the user's decisions of 2026-11-23 and 2026-11-24 for supplier payments (BR-JRN-015), applied to receipts. Without it, a credit sale whose cost centre or own receivables account was deactivated since, or whose receivables account was set to require a dimension it did not carry, could never be collected, and the receivable could not be cleared on the account it was booked on (BR-SAL-019). If the user declines, the receipt answers the ledger's refusal instead (UC-SAL-009 E9). Widened with the design of increment 10a-2 (2026-11-27, Claude's recommendation the caller asked for, Draft): a returned cheque reopens the sales on the accounts and values their receipt cleared, so without the exemption a receivables account or a cost centre deactivated since would leave a returned cheque unrecordable while the bank has already taken the money back |
| Status | Draft |
| Enforced by | UC-SAL-009 (step 9, E9; TC-SAL-009-06); `ledger.api.Postings.post` (a `DocumentType` that copies its credits, `RECEIPT`); database: the ledger's line guard widened by the migration `V20261125120200__jrn_receipt_line_exemption` and the sales check `receipt_entry_agrees` (`V20261125120100__sal_receipt`, run by `journal_entry_receipt_tg` and the receipt's own deferred check), which compares each credit with line 1 of its sale's entry (TC-SAL-009-18), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-SAL-011 (step 6, E9: the return's debit lines; TC-SAL-011-05), designed with increment 10a-2 (2026-11-27); built 2026-11-27 (10a-2 stage 2, committed 078ce6e): `DocumentType.RECEIPT_RETURN` copying its debits, the line guard widened by `V20261127140200__jrn_receipt_return_line_exemption`, and `receipt_return_agrees` (`V20261127140100__sal_receipt_return`) comparing each debit with the receipt's credit line of the same number (TC-SAL-011-05, TC-SAL-011-14); UC-SAL-030; UC-SAL-038. UC-SAL-056 (slice A2, designed 2026-12-14): the batch's receipts copy their sales' credit lines |
| Related / Conflicts | BR-JRN-015 (the same exemption for a supplier payment's debit lines; not changed), BR-JRN-011 (Confirmed, refined: its statement unchanged), BR-JRN-013 (refined), BR-JRN-005 (the same stance for a reversal), BR-SAL-019, BR-SAL-014 (the sale's debit line), BR-SAL-022 (the return's debits, 10a-2). Conflict #42 (T-PRL P2, 2026-12-14): BR-PRL-041's per-dimension balance of a PL against the dimensions the store-deduction receivable credits copy; slice A3 (2026-12-15) removes those credits, which takes the cause away, the row staying for the user to close |
| Last reviewed | 2026-12-15 (V270 slice A3: slice 20f's widening removed); 2026-12-11 (slice 20 designed: a payroll run's receivable lines, 20f); 2026-11-27 (10a-2 built and committed: Statement and Enforced by); 2026-11-27 (10a-2: the return's debit lines); 2026-11-25 |

### BR-JRN-017: The partner of a manual entry
| Field | Value |
|---|---|
| Statement | A manual entry may name one partner, a customer, a supplier or (since slice 14b stage 4) an employee of the company (BR-SUP-023), whatever the partner's status; the partner is copied to every line. It is required when a line is on an account that requires a partner kind (BR-COA-008), and it must be of that kind, so lines on accounts that require two kinds cannot share an entry. A reversal carries its original's partner, whatever the partner's status or the account's requirement at the void. The partner informs and filters the journal only: it never enters a customer's, supplier's or employee's balance, aging or credit, which move only through their own documents. A module's posting carries no partner. |
| Source | User, 2026-12-07 (the 12e list approved with its recommendations, plan §5f): c-17 a (one partner per manual entry, copied to its lines, as V136's j136 `partner` on the entry and its lines, `ASTRA_V136.html:9461-9533`), c-68 a and a-56 b (the account says which kind of partner it requires), c-69 c (informative only), decision 2 (any status), D2 of 2026-12-01 (module postings carry no partner) |
| Status | Draft |
| Enforced by | UC-JRN-001 (E19 the partner unknown to the company, E20 `JRN_PARTNER_REQUIRED`, E21 `JRN_PARTNER_KIND_MISMATCH`; TC-JRN-001-44, TC-JRN-001-45, TC-JRN-001-47; an employee, TC-JRN-001-56), UC-JRN-002 (the filter by partner; TC-JRN-002-16 to TC-JRN-002-18), UC-JRN-003 (the partner's code and name for `customer.read`, `supplier.read` or `employee.read`; TC-JRN-003-09), UC-JRN-004 (the reversal's partner; TC-JRN-004-30), UC-JRN-002 (the partner's name is searchable only for a kind the caller may read; TC-JRN-002-20) and the voucher (BR-JRN-023); `ledger.api.PartnerDirectory` (implemented by `partners`: the partner `FOR SHARE` until the commit); database: `journal_entry_partner_ck`, the line copy in `journal_entry_line_copy_entry`, the reversal's partner in `journal_entry_insert_guard` and `journal_entry_void_only`, and the fourth block of `journal_entry_line_account_guard` for manual entries (`V20261207150200__jrn_entry_partner`, the kind `EMPLOYEE` added by `V20261211120100__jrn_employee_partner_kind`; TC-JRN-001-46) |
| Related / Conflicts | BR-COA-008 (the account's partner kind), BR-JRN-005 (the reversal mirrors it), BR-CLI-005 and BR-PAY-007 (a customer's balance and the payables aging: unchanged, the partner moves no balance), BR-FIN-001 (the books show both entries; the partner in the journal book and the general ledger comes with UC-FIN-002/003, not in slice 12e), BR-SUP-023 (the employee record) |
| Last reviewed | 2026-12-11 (the employee, slice 14b stage 4, as 12e's text foresaw); 2026-12-07 |

### BR-JRN-018: A late document posts in the current month
| Field | Value |
|---|---|
| Statement | A document whose date falls in a closed month posts its entry in the current month, dated the day it is recorded; the document keeps its own date, which its book shows (purchases book, sales book). Which month's book lists it is provisional until the accountant answers card a-73: the month it is recorded. |
| Source | The user's R1 (2026-12-02, review 4i); the 13 list (its Decision 3, sent to the accountant as a-73); ADR-0023 (accepted 2026-12-08) |
| Status | Draft |
| Enforced by | Slice 13b stage 1 (2026-12-08): UC-JRN-001 A-late (`Postings.post` and `Postings.postingDate`; TC-JRN-001-51, TC-JRN-001-52); the database: `journal_entry.document_date`, `journal_entry_document_date_ck` and `journal_entry_insert_guard` (a later date only while the document's month is `CLOSED`, read `FOR SHARE`), and the documents' agreement functions comparing the document's date with `document_date` (`V20261209000700__jrn_posting_date`; TC-JRN-001-53); every module's posting through `Postings.post` (UC-PAY-003, UC-PAY-009, UC-SAL-003, UC-SAL-009, UC-POS-004, UC-POS-005, UC-POS-007, UC-TRE-007, UC-INT-004, UC-INT-005; stage 2 (2026-12-08): TC-JRN-001-55, a bank movement, a supplier invoice and its payment, a sale with its cost entry and a receipt dated in closed November posting on 3 December, and the four kinds recorded from a statement line refused). Not for a document whose own rule keeps it in its month (strict `Postings.checkPeriod` first): a depreciation run (BR-AST-009), an opening load of stock (BR-INV-021), and a document recorded from a bank statement line (BR-TRE-015, BR-TRE-016), a proposed amendment of ADR-0023 for the user. A supplier invoice waiting for its authorisation holds the month it would post in now (`Postings.postingDate`, BR-PAY-021); UC-PAY-021 (the posting date of a payment to SAT), slice 14a; UC-POS-017 (a shortage repayment's entry, slice 15b stage 5); UC-BIL-010 (designed, slice 21b: the batch's sales); UC-PAY-033 (a refund dated in a closed month posts today with its own date kept, TC-PAY-033-06), slice 14c-1 stage c; UC-POS-021 (a confirmation's entry on its own date; never later from a line; slice 14e); UC-PUR-024 (the DUCA's entry date, slice 16c); UC-PAY-050 (slice 14d-1), UC-SAL-030; UC-PAY-055 (slice 14d-2); UC-PAY-044 (the report's posting date, slice 14c-2) |
| Related / Conflicts | BR-PER-006, BR-PER-007, BR-JRN-004, BR-INV-011 (Confirmed: its entry's month follows R1, the user's decision of 2026-12-02, cited, not edited; its stock already enters on the day the invoice posts, so a late invoice's stock and entry now share that day, while its statement's "the invoice and its journal entry keep the invoice's date" no longer holds for the entry of a late one); a late invoice's fixed asset keeps the invoice date (ADR-0023 amendment 1, point 6), BR-NUM-001 (the entry's number takes the entry's year) |
| Last reviewed | 2026-12-11 (slice 14e: Enforced by, UC-POS-021..023); 2026-12-08 (slice 13b stage 1: Enforced by); 2026-12-08 |
### BR-JRN-019: A void across a closed month is dated today
| Field | Value |
|---|---|
| Statement | The void of a document whose entry's month is closed creates its reversal dated today, in the current month; the document and its entry keep their dates, and the books show the void in the month it occurs. The stock's return is dated the same day (BR-INV-012, which already dates a supplier invoice's return so; a sale's likewise, BR-INV-013). A sale of a closed month is not voided: its void is refused once its entries' month is closed, as before this rule (BR-SAL-001: a DTE already in the books is not cancelled), even while its window, the end of the following month, still runs (V344:R-76); a sale to a named customer is then undone only by a credit note; a cancellation or a rejection already pending when a forced close shuts the month is reversed today (BR-SAL-013, ADR-0023; the cancellation already asked: ADR-0023 amendment 2, accepted 2026-12-08, TC-PER-003-26). |
| Source | The user's c-75 a (2026-12-07); the 13 list; ADR-0023 (accepted 2026-12-08), widening ADR-0021. The sale's sentence is the list's and c-75 a's ("Las ventas siguen con nota de crédito (a-12)"); "after its month" is read as after its month is closed, the narrowing of BR-SAL-001's window to the sale's own calendar month staying with a-12 in slice 15d (the 15 split). V344:R-76 (the user, 2026-12-24; conflict #65) widens that window again to the following month; the closed month still refuses |
| Status | Draft |
| Enforced by | Slice 13b stage 1 (2026-12-08): UC-JRN-004 A4 (`Postings.voidFor`, `Postings.checkVoid`; TC-JRN-004-35, TC-JRN-004-36); the database: `journal_entry_insert_guard` and `journal_entry_void_only` (a document's reversal later than its original only while the original's period is `CLOSED`, read `FOR SHARE`; `document_date` frozen; `V20261209000700__jrn_posting_date`; TC-JRN-004-37); every module's void through `Postings.voidFor` (UC-PAY-004, UC-PAY-010, UC-SAL-004, UC-SAL-010, UC-SAL-012, UC-POS-006, UC-POS-011, UC-TRE-008, UC-TRE-018, UC-AST-009 (TC-AST-009-02), UC-INV-022 (TC-INV-022-07), and since slice 19b UC-AST-015 (an asset's write-off, A3, TC-AST-015-04)); stage 2 (2026-12-08): each type across a closed month, TC-JRN-004-38 (supplier invoice, cheque return and deposit correction, each with and without a statement line; a sale refused, `Postings.checkVoid` with `keepDate`, UC-SAL-004 E7), TC-TRE-013-18 (supplier payment, receipt, cash deposit, bank movement and card settlement, each matched in a closed reconciliation: conflict #14; a cash sale into a bank account refused), TC-TRE-008-03, TC-TRE-018-03, TC-PAY-010-04. The stock's return of a supplier invoice's and a sale's void was already dated the day of the void; an opening load's `ANULACION_APERTURA` stays on its cut date (BR-INV-022; ADR-0023 amendment 1, point 2, accepted by the user 2026-12-08); UC-PAY-023 (E4: the reversal's date of a payment to SAT's void), slice 14a; UC-POS-019 (a shortage repayment's void across a closed month dated today, TC-POS-019-03, slice 15b stage 5); UC-PAY-034 (a refund's void across a closed month dated today), slice 14c-1 stage c; UC-POS-022 (the reversal on the entry's date while its month is open, else today; slice 14e); UC-PAY-053 (slice 14d-1), UC-SAL-033; UC-PAY-059 (slice 14d-2); UC-SAL-041; UC-PAY-046 (the report's void date, slice 14c-2); TC-SAL-004-25 (V344:R-76: the closed month refuses a sale still inside its window) |
| Related / Conflicts | BR-JRN-005, BR-JRN-008 (revised in 13b stage 1), BR-PER-007, BR-INV-012, BR-INV-022, BR-TRE-013 and BR-TRE-011 (conflict #14, decided 2026-12-08: a document's void across a closed month is freed from a closed reconciliation of a month before its reversal, which is an unmatched book item of its own month; ADR-0023 amendment 1, point 5); BR-TRE-006 (conflict #15, decided 2026-12-08: this rule wins, BR-TRE-006 revised) |
| Last reviewed | 2026-12-24 (V344:R-76: the sale's sentence; TC-SAL-004-25); 2026-12-11 (slice 14e: Enforced by, UC-POS-021..023); 2026-12-08 (slice 19b at 13b's merge: Enforced by, UC-AST-015); 2026-12-08 (slice 13b stage 2: conflicts #14 and #15 decided, the tests of every type); 2026-12-08 (slice 13b stage 1: Statement, the posting date after a closed month, BR-JRN-018/019); 2026-12-08 (slice 13b stage 1: Enforced by); 2026-12-08 |

### BR-JRN-020: The year-end closing entry
| Field | Value |
|---|---|
| Statement | A fiscal year, once it has ended, is closed by an entry `CI` dated 31 December (origin `LEDGER`, document `YEAR_CLOSE`) that takes every result account (families 4 to 6) to zero for the year, by account and by branch, cost centre, business line and project, and puts the net on the role `YEAR_RESULT`'s account (V41's 311040101, provisional). It is requested by one holder of `year_close.post`, approved or rejected by another in one step (BR-APR-002), and voided by a third (neither its requester nor its approver, BR-APR-007 widened), which reverses every entry. A year with more than 499 result combinations is closed by several entries, each of at most 499 result lines and one on the year result account, posted together; a part whose lines net to zero has no line on it. The request fingerprints the result lines; the approval reads them again and refuses a changed book (`PER_YEAR_CLOSE_CHANGED`). Its lines are closing lines (`journal_entry_line.closing`), exempt from the active-account, active-dimension and required-dimension checks as a reversal's are, because they copy balances: a result account made inactive since is still closed. One closing is live per year. |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional (conflict #24, BR-JRN-011 refined) |
| Status | Draft |
| Enforced by | UC-PER-010..012, UC-JRN-005..007 (TC-PER-010-01..07, TC-PER-011-01..04, TC-PER-012-01..03, TC-JRN-006-01..02); the database: `year_close`, `year_close_part`, `year_close_guard` (the requester never decides; the voider is neither requester nor approver; December open at the post and the void; parts exist and are posted), `journal_entry_year_close_check` (a deferred agreement of a `CI` entry with its part: 31 December, closing lines only, at most one line on the year result account, a void of the entry alone refused), `journal_entry_line_copy_entry` (the `closing` flag, the database's), `journal_entry_line_account_guard` (the exemption); `V20261212075100__jrn_year_close`; TC-PER-011-06..04; UC-JRN-006, UC-JRN-007, UC-PER-011, UC-PER-012 (slice 22) |
| Related / Conflicts | BR-JRN-011 (refined by conflict #24), BR-JRN-014, BR-JRN-015, BR-APR-001, BR-APR-002, BR-APR-007, BR-COA-007, BR-FIN-007 (conflict #23), BR-FIN-015, BR-PER-012 |
| Last reviewed | 2026-12-12 (slice 22) |

### BR-JRN-021: A closed year takes no result line
| Field | Value |
|---|---|
| Statement | While a closing entry stands for a year (`CONTABILIZADO`), no entry may carry a line on a result account (families 4 to 6) dated in that year, and a void whose reversal would be so dated is refused (`JRN_YEAR_CLOSED`), for the app's postings, every module's and the manual entry alike. Lines on balance-sheet accounts are not affected. The way back is the closing's void (BR-JRN-020), which reopens the year's result accounts to postings. |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional |
| Status | Draft |
| Enforced by | The application's check in `JournalService.postEntry` and `reverse` (the codes `JRN_YEAR_CLOSED`, TC-PER-011-13..03); the database: `journal_entry_line_account_guard`'s last block, past the application too (TC-PER-011-08), read through `year_close_live_uq`; UC-JRN-006, UC-PER-011 (slice 22) |
| Related / Conflicts | BR-JRN-020, BR-JRN-018, BR-JRN-019, BR-PER-008 |
| Last reviewed | 2026-12-12 (slice 22) |

### BR-JRN-022: The closing posts and voids only while December is open
| Field | Value |
|---|---|
| Statement | The closing entry is dated 31 December and is posted, and voided, strictly in that period: December must be `OPEN` (BR-JRN-018's rule that a late document posts in the current month does not apply to it). The approval locks the year's periods `FOR NO KEY UPDATE` in month order, so a posting in flight finishes first and the later ones see the standing closing (BR-JRN-021). A closed December is reopened first (BR-PER-009). |
| Source | The user's c-20 c restricted by c-130 a, c-56 a and c-131 a (2026-12-07), the 22 list; the standing decision of 2026-12-11. The accountant's a-55 (the account of the year's result) is open: 311040101 is provisional |
| Status | Draft |
| Enforced by | UC-PER-010 E4 (`PER_DECEMBER_CLOSED`), UC-PER-011, UC-JRN-006 E5 (TC-PER-010-06, TC-JRN-006-04, TC-PER-011-12 the locks); the database: `year_close_guard` |
| Related / Conflicts | BR-JRN-018, BR-JRN-019, BR-PER-009, BR-PER-012 |
| Last reviewed | 2026-12-12 (slice 22) |

### BR-JRN-023: The voucher of an entry
| Field | Value |
|---|---|
| Statement | The "Comprobante contable" is the entry's own record, printed from it as it stands: it has no number, stored copy or status of its own. It shows the entry's facts (number, status, accounting date, reference, branch or "Varias", origin, concept, the partner), its lines with account, description and dimensions, and the totals; the recorder's current name and the time of recording in `America/Guatemala`; for a voided entry its reason and its reversal, for a reversal the entry it reverses. A partner shows only to who may read its kind (BR-JRN-017). Who may print it is who may read the entry (`journal.read`, BR-APR-005). |
| Source | V338 `receipts337` ASTRA338 L17499-17703 (C-JRN1, V338:Q6); the permission is `journal.read`, not V338's `reportes` (L17503): provisional call of the V338 build plan |
| Status | Draft |
| Enforced by | UC-JRN-003 (`createdByName`; TC-JRN-003-11, TC-JRN-003-12), UC-JRN-001 (the banner's "Imprimir"; TC-JRN-001-57) |
| Related / Conflicts | BR-JRN-017, BR-APR-005, BR-JRN-001 |
| Last reviewed | 2026-12-19 (V338 F1) |

### BR-JRN-024: The search of the register
| Field | Value |
|---|---|
| Statement | The register's text search (`q`) splits into at most 8 tokens, ignoring case and the Spanish accents on both sides; every token must match somewhere in the entry. A token may match the number, the reference or the concept; a line's account code or name; a line's branch, cost centre, business line or project by code or name; the recorder's name; the partner's code or name, only for a partner kind the caller may read (BR-JRN-017); an amount that the token reads as (the total or a line's debit or credit, to the cent); a date that the token reads as (`DD/MM/YYYY`, the entry's date). A search reads at most 366 days, because no index can serve it; for the same reason a line's description is not searched (provisional, V338 build plan: it reads every line of the tenant). A voided entry and its reversal are both found (BR-FIN-001). |
| Source | V338 "Consultar partidas" ASTRA338 L17636-17680, tokens L17649-17658 (C-JRN2, V338:Q6); deliberate differences: bounded to a year, an amount matches exactly, no origin labels, the date is a range |
| Status | Draft |
| Enforced by | UC-JRN-002 (A1, A2, E2; TC-JRN-002-19..23), UC-FIN-002 (A3: the journal book's "Consultar partidas"; TC-FIN-002-13); `ledger.api.PartnerDirectory.matching` and `audit.api.ActorDirectory.idsNamed` |
| Related / Conflicts | BR-JRN-017, BR-FIN-001, BR-APR-005 |
| Last reviewed | 2026-12-19 (V338 F1) |
