# BR-TRE: Treasury

The prototype's bank reconciliation is a static mock-up (fixed 98 % and 94 % match scores, no import, no matching engine), so it yields no business rule. Cash sessions are in `BR-POS.md`.

### BR-TRE-001: Cash-flow classification
| Field | Value |
|---|---|
| Statement | The cash-flow statement uses the direct method on cash movements and classifies a movement as investing when its document type is AF or its origin is ACTIVOS, as financing when the type is AP or CI or the concept matches capital or loan, and as operating otherwise. |
| Source | Prototype `cashFlowRender` L3832-3836 (`VISTAS.flujo` L3900; overrides `renderCashFlow` L2685) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-002: the cash accounts are the legacy 110101-110104, not the V41 cash and bank accounts (111010101, 111020101), and `cashBalance` L2628 uses a different set (1101, 1102). A supplier payment's entry (type `EG`, origin `PURCHASING`, BR-PAY-018, increment 6c-2) is operating under this rule; checked 2026-11-23, no conflict |
| Last reviewed | 2026-11-09 |

### BR-TRE-002: Bank accounts
| Field | Value |
|---|---|
| Statement | A bank account is in quetzales only for now (dollar accounts come with increment 10), points to exactly one posting, active asset account (family 1) of the chart that no other active bank account names, and its number is unique within its bank among the active accounts (spaces, dashes and the case of the bank's name aside). A closed (inactive) account with no movements frees both; it is reactivated only while they are free. Once a bank account has a movement (BR-TRE-004) its ledger account never changes and stays its own, active or not: no other bank account may name it. |
| Source | Designed 2026-11-21 and approved with increment 5: the prototype has no bank-account master; a bank account is a ledger account picked by a name filter (`bankOptions` L5833), and the accounts called "$" carry `moneda` Q. Revised 2026-11-22 with increment 6a (user, "go with recommendation"): with movements, two bank accounts on one ledger account would share one history and the balance would stop matching either |
| Status | Confirmed (user, 2026-11-22: "go with recommendation") |
| Enforced by | UC-TRE-003 (E2: the currency; E3: the ledger account; E4: the number at the bank), UC-TRE-004 (E3; E6: a bank account with movements keeps its ledger account); database: the check `currency = 'GTQ'`, the unique index on the ledger account among the accounts that are active or have movements, the unique index on the bank and number among the active ones, and the guard that refuses a change of the ledger account once `has_movements` is set; UC-TRE-007; UC-PAY-008 (E3: an active bank account in GTQ); UC-POS-004 (step 5: a deposit counts as a movement of its bank account, BR-TRE-008), designed with increment 7d (2026-11-26), backend built 2026-11-26 |
| Related / Conflicts | BR-COA-007 (the system account `BANK`; a supplier payment always names a bank account and credits its ledger account, BR-PAY-006, so it never posts to the role's account: the note's earlier "a payment posts to it when no bank account is picked" was written before increment 6c-2 and no rule states it); BR-TRE-003, BR-TRE-004; BR-TRE-007 (refines it); BR-TRE-008 (refines it: a posted supplier payment counts as a movement, increment 6c-2) |
| Last reviewed | 2026-11-26; 2026-11-22 |

### BR-TRE-003: Bank accounts are never deleted
| Field | Value |
|---|---|
| Statement | A bank account is never deleted, only deactivated; an inactive bank account stays listed with its state and keeps its ledger account. |
| Source | Designed 2026-11-21 and approved with increment 5; the same stance as products (BR-INV-010): later payments and reconciliations name the account |
| Status | Confirmed (user, 2026-11-22: "go with recommendation") |
| Enforced by | UC-TRE-001 (an inactive account is listed), UC-TRE-004 (A2: deactivate); database: no delete grant on `bank_account` |
| Related / Conflicts | BR-TRE-002, BR-INV-010 |
| Last reviewed | 2026-11-22 |

### BR-TRE-004: The bank's own movements
| Field | Value |
|---|---|
| Statement | A bank movement records what already happened at the bank on an active bank account of the company: a deposit (`DEPOSITO`) or a bank credit note (`NOTA_CREDITO_BANCARIA`: interest, credits) brings money in, a bank debit note (`NOTA_DEBITO_BANCARIA`: fees, charges) takes it out, and a transfer (`TRANSFERENCIA`) moves it from one active bank account of the company to another. It carries a date, an amount above zero and at most Q10 000 000 000.00, the bank's reference (the slip or note number, required) and a concept. It has no number of its own: it is known by its journal entry's number and the bank's reference. It needs no approval: the bank has already done it. Withdrawals, cheques and payments to suppliers are payments (UC-PAY), not bank movements. |
| Source | Designed 2026-11-22 and approved with increment 6a (user, "go with recommendation"). The prototype has no deposit, own transfer, fee, interest or bank note (scout 2026-11-22); the only bank-side postings are the supplier payment (L5837) and the customer receipt (L1049), and the till's deposit posts nothing (L10993) |
| Status | Confirmed (user, 2026-11-23: "go with recommendation") |
| Enforced by | UC-TRE-007 (E2 to E5); UC-TRE-005 |
| Related / Conflicts | BR-TRE-002, BR-TRE-005, BR-TRE-006, BR-JRN-014; BR-POS-002 (the till's declared deposit, which is not a bank movement); BR-NUM-002 (no series added); BR-TRE-008 (a supplier payment is not a bank movement of this rule, but counts as one for the freeze of BR-TRE-002) |
| Last reviewed | 2026-11-23 |

### BR-TRE-005: What a bank movement may post against
| Field | Value |
|---|---|
| Statement | The other side of a deposit or a bank note is an active posting account of the chart that is not a bank account's ledger account (money between two bank accounts is a transfer), not named by any system role (BR-COA-007: receivables, suppliers, inventory, IVA, withholdings, sales, returns, cost of sales, and since 2026-11-26 cash too: cash reaches a bank account only through a cash session's deposit, BR-POS-002), and not in the group (same parent account) of an account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names: those are kept by the documents of their modules, and a bank movement must not move them past their subledgers. The accounts beside a bank or a tax account stay allowed ("Depósitos en tránsito" sits beside the banks and is the other side of a deposit of cash sent earlier). |
| Source | Designed 2026-11-22 and approved with increment 6a (user, "go with recommendation"): without it, `bank_movement.create` would post to any account without `journal.post`. Revised by the user 2026-11-26 (increment 7d, "all recommended"): the `CASH` role's account is no longer allowed, so cash cannot be deposited twice (by a bank movement and by a session's deposit) and every cash movement is counted in a session |
| Status | Confirmed (user, 2026-11-23: "go with recommendation", with the widening to the subledger groups; revised by the user 2026-11-26, the cash account refused) |
| Enforced by | UC-TRE-007 (E4; the cash account refused from 7d, designed 2026-11-26, TC-POS-004-11, backend built 2026-11-26); UC-POS-004 (the route for cash, built with increment 7d); database since 7d: `bank_movement_guard` refuses at insert an other side any system role names (`V20261126100300__tre_movement_no_role_counterpart`, TC-POS-004-11) |
| Related / Conflicts | BR-COA-007, BR-TRE-004, BR-JRN-003, BR-JRN-011, BR-PAY-009 (the same account test for an asset or expense line of a supplier invoice, cash refused too), BR-POS-002, BR-POS-004 (cash leaves Caja only by a session's deposit) |
| Last reviewed | 2026-11-26 (revised by the user: the cash account refused); 2026-11-23 (widened on 2026-11-22, before release, to the groups of the subledger roles' accounts: advisor review; confirmed with the widening) |

### BR-TRE-006: A bank movement posts at once and is voided only from itself
| Field | Value |
|---|---|
| Statement | Recording a bank movement posts its journal entry in the same transaction: a deposit or a credit note as `IN` (debit the bank account, credit the other account), a debit note as `EG` (debit the other account, credit the bank account), a transfer as `TB` (debit the receiving bank account, credit the sending one); the first line is always the bank account the movement is recorded on. The movement is `REGISTRADO` while its entry is posted and `ANULADO` once voided: voiding it needs a reason, reverses its entry on the entry's date (a closed period refuses it) and is done by a person with `bank_movement.void`, never from the journal (BR-JRN-014). A voided movement stays listed. |
| Source | Designed 2026-11-22 and approved with increment 6a (user, "go with recommendation"); ADR-0016 |
| Status | Confirmed (user, 2026-11-23: "go with recommendation") |
| Enforced by | UC-TRE-007 (step 5), UC-TRE-008 (E3, E4); database: the deferred checks, on the movement and on its journal entry, that a movement's state agrees with its entry's and that the entry's line 1 is its bank account; UC-TRE-005, UC-TRE-006 |
| Related / Conflicts | BR-JRN-005, BR-JRN-014, BR-NUM-001 (types `IN`, `EG`, `TB`), BR-PAY-011 (the same stance for a supplier invoice); BR-APR-007 (its author cannot void it, the user's decision 2026-11-25) |
| Last reviewed | 2026-11-23 |

### BR-TRE-007: A bank account's ledger account is not a controlled account
| Field | Value |
|---|---|
| Statement | Refines BR-TRE-002. The ledger account of a bank account is not named by a system role other than `BANK`, and is not in the group (same parent account) of an account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names; the same test as BR-TRE-005, with the bank's own role allowed instead of cash. It is checked when a bank account is created and when its ledger account changes (a bank account with movements never changes it, BR-TRE-002). In the other direction, a system role other than `BANK` cannot name an account a bank account names, active or not, and the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` cannot name an account in the group of a bank account's ledger account. Without it, `bank_account.create` and `bank_movement.create` together would post to receivables, suppliers or inventory past their subledgers without `journal.post`. |
| Source | Security review of increments 5 and 6a, 2026-11-23 (finding M1); user, 2026-11-23 ("continue" after the recommendation: option a) |
| Status | Draft |
| Enforced by | UC-TRE-003 (E3), UC-TRE-004 (E3), UC-COA-007 (E6); database: `bank_account_guard` and `system_account_bank_guard` |
| Related / Conflicts | BR-TRE-002 (refined), BR-TRE-005, BR-COA-007, BR-SUP-010 (a supplier's payables or IVA credit account is not a bank account's ledger account either) |
| Last reviewed | 2026-11-23 |

### BR-TRE-008: A posted supplier payment, cash sale, receipt or cash deposit counts as a movement of its bank account
| Field | Value |
|---|---|
| Statement | Refines BR-TRE-002. A supplier payment posted from a bank account, from increment 7b-1 a cash sale received on a bank account, from increment 7b-2 a receipt received into one, and from increment 7d a cash session's deposit into one, counts as one of that account's movements for BR-TRE-002: the payment's approval, the sale's issue, the receipt's recording or the deposit sets the account's `has_movements` in the same transaction (only while the account is active, in GTQ for a sale, a receipt or a deposit, and on the ledger account the document posts to), so the account's ledger account never changes afterwards and stays its own. None is a bank movement of BR-TRE-004: they are not listed among the bank movements, and show in the account's balance and general ledger. |
| Source | Designed with increment 6c-2 (2026-11-23, resolution R2 of the design): without it, a bank account could change its ledger account after a payment was posted to the old one, and its balance would stop matching its history (the reason of BR-TRE-002, revised 2026-11-22). The cash sale added with the design of increment 7b-1 (2026-11-24; the user's decision that a cash sale debits the chosen bank account at issue), for the same reason; the cash deposit with the design of increment 7d (2026-11-26; the user's decision that a deposit posts at once, BR-POS-002) |
| Status | Draft |
| Enforced by | UC-PAY-009 (step 6: `treasury.api.BankAccounts.markUsed`, which sets the flag only on an active account still on the payment's ledger account), UC-TRE-004 (E6, revised with 6c-2: tested under UC-PAY-009, TC-PAY-009-06); `treasury.api.BankAccounts.markUsed`; database: `supplier_payment_entry_agrees` (migration `V20261123160200__pay_supplier_payment`), whose posted or voided payment's bank account has `has_movements` and the ledger account the payment credited (TC-PAY-009-09); UC-SAL-003 (step 7, A6: `markUsed` on the account's first movement, else read `FOR SHARE`; E3; TC-SAL-003-05), designed with increment 7b-1, backend built 2026-11-25; UC-SAL-009 (step 7, A3: `markUsed` on the account's first movement, else read `FOR SHARE`; E3; TC-SAL-009-03), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (step 5, A2: `markUsed` on the account's first movement, else read `FOR SHARE`; E6; TC-POS-004-02), designed with increment 7d (2026-11-26), backend built 2026-11-26 |
| Related / Conflicts | BR-TRE-002 (refined, Confirmed, unchanged), BR-TRE-004 (a payment is not a bank movement there), BR-PAY-018, BR-SAL-018 (the bank forms of a receipt), BR-POS-002 (a cash deposit) |
| Last reviewed | 2026-11-26; 2026-11-25; 2026-11-24 |
