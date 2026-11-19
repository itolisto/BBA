# Counter register

Every stored counter has a row here (rules and thresholds: `CLAUDE.md`, "Counters"). A counter without a row, a test or a reconciliation entry is a defect. Ids are never reused.

| Id | Table.column | Counts | Why stored (read/write numbers, measured p95) | Maintained by | Reconciled by | Test | Use case |
|---|---|---|---|---|---|---|---|
| C-001 | `account_period_balance.debit`, `.credit` | Debits and credits of an account in an accounting period (cents) | Rule 1: exact money figures (user decision 2026-11-18). The trial balance and the statements read one row per account and period instead of every line of the range; the two books take from it the whole months of a range's totals and the opening balance of an account, so a request sums at most two cut months of lines | Statement trigger `journal_entry_line_balance_tg` (delta per statement, rows taken in account order; migration `V20261119100000`) | `account_period_balance_drift()` (the bound tenant's rows that differ from their lines), run by the ledger's weekly check and by `BalanceDatabaseTest` | `BalanceDatabaseTest` (ledger) | UC-FIN-001..006 |

Candidate from the prototype: pending approvals per profile (dashboards).

Decided as a plain `COUNT`, not a counter: accounts and posting accounts per family (UC-COA-001, 2026-11-12: about 364 rows per tenant and no use case that writes accounts yet). Decide again when a use case creates accounts.
