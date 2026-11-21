# BR-TRE: Treasury

The prototype's bank reconciliation is a static mock-up (fixed 98 % and 94 % match scores, no import, no matching engine), so it yields no business rule. Cash sessions are in `BR-POS.md`.

### BR-TRE-001: Cash-flow classification
| Field | Value |
|---|---|
| Statement | The cash-flow statement uses the direct method on cash movements and classifies a movement as investing when its document type is AF or its origin is ACTIVOS, as financing when the type is AP or CI or the concept matches capital or loan, and as operating otherwise. |
| Source | Prototype `cashFlowRender` L3832-3836 (`VISTAS.flujo` L3900; overrides `renderCashFlow` L2685) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-002: the cash accounts are the legacy 110101-110104, not the V41 cash and bank accounts (111010101, 111020101), and `cashBalance` L2628 uses a different set (1101, 1102) |
| Last reviewed | 2026-11-09 |

### BR-TRE-002: Bank accounts
| Field | Value |
|---|---|
| Statement | A bank account is in quetzales only for now (dollar accounts come with increment 10), points to exactly one posting, active asset account (family 1) of the chart that no other active bank account names, and its number is unique within its bank among the active accounts (spaces, dashes and the case of the bank's name aside). A closed (inactive) account frees both; it is reactivated only while they are free. |
| Source | Designed 2026-11-21 and approved with increment 5: the prototype has no bank-account master; a bank account is a ledger account picked by a name filter (`bankOptions` L5833), and the accounts called "$" carry `moneda` Q |
| Status | Draft |
| Enforced by | UC-TRE-003 (E2: the currency; E3: the ledger account; E4: the number at the bank), UC-TRE-004 (E3); database: the check `currency = 'GTQ'` and the unique indexes on the ledger account and on the bank and number |
| Related / Conflicts | BR-COA-007 (the system account `BANK` is the ledger account a payment posts to when no bank account is picked); BR-TRE-003 |
| Last reviewed | 2026-11-21 |

### BR-TRE-003: Bank accounts are never deleted
| Field | Value |
|---|---|
| Statement | A bank account is never deleted, only deactivated; an inactive bank account stays listed with its state and keeps its ledger account. |
| Source | Designed 2026-11-21 and approved with increment 5; the same stance as products (BR-INV-010): later payments and reconciliations name the account |
| Status | Draft |
| Enforced by | UC-TRE-001 (an inactive account is listed), UC-TRE-004 (A2: deactivate); database: no delete grant on `bank_account` |
| Related / Conflicts | BR-TRE-002, BR-INV-010 |
| Last reviewed | 2026-11-21 |
