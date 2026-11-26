# BR-APR: Approvals and segregation of duties

### BR-APR-001: Three-step approval plans
| Field | Value |
|---|---|
| Statement | Approvable objects (SUPPLIER, CUSTOMER, PO, PAY, JOURNAL, SAT, PAYROLL, ASSET, PERIOD) go through capture, then review, then approval. The number of steps after capture is the database's for each subject type, never the caller's (ADR-0017 amendments): a supplier and a customer each have review and approval; a stock transfer one approval; a purchase order one step (the review approves it) up to Q5,000.00 and two above (BR-PUR-001); a supplier payment one approval or rejection, for any amount (BR-PAY-017). |
| Source | Prototype `PLANS27` L6788 |
| Status | Draft |
| Enforced by | UC-PUR-005 (the round's step count, ADR-0017 amendment 2); database: the step guard of `approval_step` and the purchasing trigger on `approval_round` (TC-PUR-005-08, TC-PUR-007-08); UC-PAY-008 (step 9: a PAYMENT round of one step), UC-PAY-009 (TC-PAY-009-09); UC-CLI-003 (a CUSTOMER round of two steps, ADR-0017 amendment 4; TC-CLI-005-07), designed with increment 7a |
| Related / Conflicts | BR-APR-002, BR-PUR-001, BR-PER-002 (conflict #8, decided 2026-11-18: the PERIOD plan becomes a per-tenant option when UC-APR is written; until then a close is one action). JOURNAL is not applied: a manual entry posts on save (BR-JRN-006, user's decision 2026-11-20). In the prototype only SUPPLIER and PO are enforced; customers (L6997-6998) and stock transfers (L2701) also run approval steps but are not in this list: add them if confirmed. Stock transfers confirmed 2026-11-21 (c-08 a): one authorisation step by another person (BR-INV-005), not the three-step plan. Step count per subject type (ADR-0017 amended 2026-11-21): the number of steps is fixed in the database for each subject type and never chosen by a caller: SUPPLIER 2 (validate, then approve), STOCK_TRANSFER 1 (approve or reject straight after the submission). Amended 2026-11-23 (ADR-0017, amendment 2, increment 6b): the count is fixed per round, from the counts its subject type allows, and still never chosen by a caller: SUPPLIER {2}, STOCK_TRANSFER {1}, PURCHASE_ORDER {1, 2}, the purchase order's set by a purchasing trigger from its approval level (BR-PUR-001: level 1 one step, the review approves; level 2 and 3 a validation, then an approval). Designed with increment 6c-2 (2026-11-23): PAYMENT {1}, the supplier payment's round, approve or reject straight after the preparation (BR-PAY-017; ADR-0017, note of 2026-11-23, awaiting the user's approval with the slice; accepted 2026-11-23, ADR-0017 amendment 3). Designed with increment 7a (2026-11-24): CUSTOMER {2}, validate then approve, as SUPPLIER (BR-CLI-001; ADR-0017, amendment 4, accepted with the 7a list). The prototype's customer approval (L6997-6998) is now in the list |
| Last reviewed | 2026-11-24 |

### BR-APR-002: Segregation of duties
| Field | Value |
|---|---|
| Statement | Within one approval round, the person who submitted it and anyone who changed the object during it cannot validate it, and none of them nor the validator can give the final approval. People are told apart by user id, and the administrator is bound like anyone else. |
| Source | Prototype winners: suppliers L6828-6829, purchase orders L7317-7318, customers L6997-6998 (the earlier cite L6239 is overridden). The prototype compares display names (`actor27` L6824) with the creator only, so a person who edited and resubmitted could validate (`resubmittedBy` is recorded and never read). Rounds, editors and user ids approved by the user with the increment 4 proposal, 2026-11-21 (ADR-0017) |
| Status | Confirmed (user, 2026-11-21) |
| Enforced by | UC-SUP-005 E3, UC-SUP-006 E3, UC-SUP-007 E3, UC-SUP-004 (an edit binds the editor); UC-INV-010 E3, UC-INV-011 E3 (the requester of a stock transfer cannot authorise or reject it); UC-PUR-006 E3, UC-PUR-007 E3, UC-PUR-008 E3 (purchase orders), UC-PUR-002 (an action the person is barred from is shown disabled with the reason); UC-PAY-009 E3, UC-PAY-011 E3 (the preparer of a supplier payment cannot approve or reject it), UC-PAY-007 (shown disabled with the reason, in the web to follow); database: the trigger on `approval_step` (TC-SUP-005-07, TC-INV-010-08, ADR-0017); UC-SUP-002 (an action the person is barred from is shown disabled with the reason); UC-CLI-005 E3, UC-CLI-006 E3, UC-CLI-007 E3, UC-CLI-004 (an edit binds the editor), UC-CLI-002 (shown disabled with the reason), designed with increment 7a (TC-CLI-005-07) |
| Related / Conflicts | BR-APR-001, BR-PUR-002 (purchase orders also bar the reviewer from rejecting at authorisation, checked by purchasing; the engine still lets a validator reject, ADR-0017 amendment 2). Stock-transfer authorisation (L2701) had no creator check in the prototype; it applies from UC-INV-010 and UC-INV-011 (c-08 a, 2026-11-21, BR-INV-005). Not ported from the prototype because it never applied it: batch-billing review (L8558) and credit-note authorisation (L3085) have no creator check; BR-APR-007 (the same family outside a round: whoever recorded a document cannot void it, the user's decision 2026-11-25) |
| Last reviewed | 2026-11-21 |

### BR-APR-004: Legacy coarse roles
| Field | Value |
|---|---|
| Statement | Four roles (CAJERO, CONTADOR, GERENTE, AUDITOR) with coarse permissions (pos, ver, crear, contabilizar, anular, cerrar). |
| Source | Prototype L623 |
| Status | Superseded by BR-APR-005 |
| Enforced by | none (not ported) |
| Related / Conflicts | BR-APR-005 (conflict #2, decided 2026-11-04: fine-grained RBAC wins) |
| Last reviewed | 2026-11-04 |

### BR-APR-005: Fine-grained RBAC profiles
| Field | Value |
|---|---|
| Statement | Access is granted through profiles of fine-grained permissions (`supplier.approve`, `po.create`, `journal.post`, `sat.import`, `payment.approve`, `period.close`, ...); profiles in V52: ADMIN (`*`), COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR, and the sales profiles of a later V52 patch: VENTAS_AUX, VENTAS_REV, COM_GER. |
| Source | Prototype `PROFILES27` L6768; the sales profiles V52 L6958-6960. Widened by the user 2026-11-24 (increment 7a): VENTAS_AUX, VENTAS_REV and COM_GER |
| Status | Confirmed |
| Enforced by | `backend/PERMISSIONS.md` (registry); UC-AUTH "Every authenticated request" (check 5); UC-AUTH-004 (main flow, A2); UC-COA-001 (E1), UC-COA-002 (E1), UC-COA-003 (E2), UC-COA-004 (E6), UC-COA-005 (E6), UC-COA-006 (E1), UC-COA-007 (E5); UC-DIM-001 (E1), UC-DIM-002 (E1), UC-DIM-003 (E1), UC-DIM-004 (E5); UC-AUTH-005 (E2), UC-AUTH-006 (E2), UC-AUTH-007 (E3), UC-AUTH-008 (E6; assigning a profile to a user), UC-AUTH-009 (E3), UC-AUTH-014 (E1); UC-AUD-001 (E2), UC-AUD-002 (E2); UC-PER-001 (E1), UC-PER-002 (E1), UC-PER-003 (E1), UC-PER-004 (E1); UC-JRN-001 (E1), UC-JRN-002 (E1), UC-JRN-003 (E2), UC-JRN-004 (E1), UC-NUM-001 (E1), UC-FIN-001, UC-FIN-002, UC-FIN-003, UC-FIN-004, UC-FIN-005, UC-FIN-006 (common error flows); UC-SUP-001, UC-SUP-002, UC-SUP-003, UC-SUP-004, UC-SUP-005, UC-SUP-006, UC-SUP-007, UC-SUP-008, UC-SUP-009 (E1); UC-INV-001, UC-INV-002, UC-INV-003, UC-INV-004, UC-INV-005, UC-INV-006, UC-INV-007, UC-INV-008, UC-INV-009, UC-INV-010, UC-INV-011, UC-TRE-001, UC-TRE-002, UC-TRE-003, UC-TRE-004 (E1, or the common error flow of the use case); UC-TRE-005, UC-TRE-006, UC-TRE-007, UC-TRE-008; UC-PUR-001, UC-PUR-002, UC-PUR-003, UC-PUR-004, UC-PUR-005, UC-PUR-006, UC-PUR-007, UC-PUR-008, UC-PUR-009 (E1); UC-PUR-010, UC-PAY-001, UC-PAY-002, UC-PAY-003, UC-PAY-004, UC-PAY-005 (E1, designed with increment 6c-1); UC-PAY-006, UC-PAY-007, UC-PAY-008, UC-PAY-009, UC-PAY-010, UC-PAY-011 (E1); UC-CLI-001, UC-CLI-002, UC-CLI-003, UC-CLI-004, UC-CLI-005, UC-CLI-006, UC-CLI-007, UC-CLI-008, UC-CLI-009 (E1, built with increment 7a); UC-SAL-001, UC-SAL-002, UC-SAL-003, UC-SAL-004, UC-SAL-005 (increment 7b-1); UC-SAL-006, UC-SAL-007, UC-SAL-008, UC-SAL-009, UC-SAL-010 (E1; UC-SAL-009 E4, a bank form needs `bank.read`), designed and built with increment 7b-2 (2026-11-25, backend and web) |
| Related / Conflicts | Supersedes BR-APR-004 (conflict #2, decided by Mauricio 2026-11-04). The sales profiles VENTAS_AUX, VENTAS_REV and COM_GER (V52 L6958-6960) are seeded with increment 7a (`PERMISSIONS.md`) |
| Last reviewed | 2026-11-25; 2026-11-24 |

### BR-APR-006: Unknown profile has no permissions
| Field | Value |
|---|---|
| Statement | A user whose profile is missing or unknown has no permissions. |
| Source | Proposal. Prototype defect: `profile27` L6800 falls back to ADMIN when the profile is missing or unknown and the login sets ADMIN when absent (L6840); the demo profile FACTURADOR_DEMO (L11001) is not in `PROFILES27`, so it resolves to ADMIN |
| Status | Draft |
| Enforced by | UC-AUTH "Every authenticated request" (check 5), UC-AUTH-001 (A4), UC-AUTH-004 (A1), UC-AUTH-014 (A1) |
| Related / Conflicts | BR-APR-005 (Confirmed, unchanged). The prototype's legacy `puede()` (L703) still gates period close (L2913) alongside the fine-grained check; that dual system is the already-decided BR-APR-004 and is not ported |
| Last reviewed | 2026-11-20 |

### BR-APR-007: Whoever recorded a document cannot void it
| Field | Value |
|---|---|
| Statement | The person who recorded, issued or prepared a document cannot void it, and the person who posted a manual journal entry cannot void it; another person with the void permission does, the administrator bound like anyone else. It applies to the void by a person of: a sale invoice (its issuer, the sale's `created_by`; the void is its request), a receipt (its recorder), a supplier invoice (its recorder), a supplier payment (its preparer), a bank movement (its recorder) and a manual journal entry (who posted it). The system's own void of a sale the certifier rejected (ADR-0018) is not a person's void and is not barred. People are told apart by user id. |
| Source | The user's decision 2026-11-25, "Refuse for every void" (receipts, sale invoices, supplier invoices, supplier payments), widened the same day, "Yes, both" (bank movements and manual journal entries). The permission grants already gave each void to someone other than the recorders (`PERMISSIONS.md`: `bank_movement.void`, `supplier_invoice.void`, `payment.void`, `sale.void`, `receipt.void`); this rule binds the profiles that hold both: `ADMIN` for every document, and `FIN_GER` for bank movements (`bank_movement.create` and `bank_movement.void`). The prototype voids no receipt, supplier invoice, payment or bank movement, and its sale annulment (`anularVenta` L1018) is unreachable (UseCase-SAL.md, parity table "Anular venta") |
| Status | Draft |
| Enforced by | UC-SAL-004 E15 (before any certifier call, TC-SAL-004-10), UC-SAL-010 E9 (TC-SAL-010-09), UC-PAY-004 E13 (TC-PAY-004-14), UC-PAY-010 E9 (TC-PAY-010-10), UC-TRE-008 E8 (TC-TRE-008-07), UC-JRN-004 E11 (TC-JRN-004-23), each answering `JRN_VOID_BY_AUTHOR`; database: the guards `sale_guard` (the void request), `receipt_guard`, `supplier_invoice_guard`, `supplier_payment_guard`, `bank_movement_guard` and `journal_entry_void_only` (manual entries) refuse the void when its voider is the author (TC-SAL-004-11, TC-SAL-010-10, TC-PAY-004-15, TC-PAY-010-11, TC-TRE-008-08, TC-JRN-004-24; migrations `V20261125140000` to `V20261125140300`); the pages show the void disabled with the reason for its author (UC-SAL-002, UC-SAL-008, UC-PAY-002, UC-PAY-007, UC-TRE-006, UC-JRN-003) |
| Related / Conflicts | Refines the void rules, which name the permission and not the person: BR-SAL-012 and BR-SAL-001 (the sale's void), BR-SAL-020 (a receipt's), BR-PAY-011 (a supplier invoice's), BR-PAY-019 (a supplier payment's), BR-TRE-006 (a bank movement's), BR-JRN-008 (a manual entry's). The segregation family of BR-APR-002, outside an approval round. No conflict: no rule lets the author void |
| Last reviewed | 2026-11-25 |
