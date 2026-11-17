# Counter register

Every stored counter has a row here (rules and thresholds: `CLAUDE.md`, "Counters"). A counter without a row, a test or a reconciliation entry is a defect. Ids are never reused.

| Id | Table.column | Counts | Why stored (read/write numbers, measured p95) | Maintained by | Reconciled by | Test | Use case |
|---|---|---|---|---|---|---|---|

Empty: no schema exists yet. Candidate from the prototype: pending approvals per profile (dashboards).

Decided as a plain `COUNT`, not a counter: accounts and posting accounts per family (UC-COA-001, 2026-11-12: about 364 rows per tenant and no use case that writes accounts yet). Decide again when a use case creates accounts.
