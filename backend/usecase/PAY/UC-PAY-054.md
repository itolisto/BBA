### UC-PAY-054: Request a supplier's regularisation note

**Goal:** A balance owed to or by a supplier that no invoice carries is put right by a note that another person approves.

**Description:** Slice 14d-2 (BR-PAY-051, BR-NUM-002 as widened, conflict #31). The note is `CARGO` (the supplier owes the company) or `ABONO` (the company owes the supplier), for a local supplier, with a branch, an account (as an adjustment line's, BR-PAY-043), the dimensions the account requires, an amount and a reason; it takes its number `REG-YYYY-NNNNNN` and one approval round (`SUPPLIER_REGULARISATION`, one step) and posts nothing until approved.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Nueva regularización" (the screens are built in the web stage) |

**Preconditions:** Permission `supplier_regularisation.request`; the supplier is local.

**Postconditions (Success):** A note `PENDIENTE_APROBACION` at version 1 with its round; one `audit_event` `supplier_regularisation.request`.

**Rules:** BR-PAY-051, BR-PAY-043, BR-NUM-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations` with `Idempotency-Key`; answers `201` with the note and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills supplier, kind, date, branch, account, amount and reason |
| 2 | System | Validates the body (E2); locks the supplier; refuses one from abroad (E3); checks the date (E4) and the account (E5) |
| 3 | System | Takes the number, submits the round, inserts the note, writes the audit event, answers `201` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`.

**E2: Invalid body** `VALIDATION_FAILED` (kind, supplier, branch, account, amount, reason, date).

**E3: A supplier from abroad** `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE` (422).

**E4: A date out of range** `VALIDATION_FAILED` `noteDate` `OUT_OF_RANGE` (before 2026-01-01 or after today).

**E5: An account that cannot take it** `PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` (422) with `params.reason` (NOT_POSTING, INACTIVE, SYSTEM_ROLE, HELD, GROUP); a dimension the account requires `VALIDATION_FAILED` `REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-054-01 | Requested, approved by another, posted | Company with the roles | Request, approve by the requester (refused), by an approver | `201`, `422 APR_SEGREGATION_OF_DUTIES`, `200` | status, entry lines, C-004, drift | api |
| TC-PAY-054-02 | A CARGO posts a debit balance | As above | Request and approve a CARGO | Entry Dr 112040110 Cr account; C-004 unchanged | lines, balance | api |
| TC-PAY-054-03 | Validation and the account | As above | Bad bodies | `400` / `422` | field errors, codes | api |
| TC-PAY-054-04 | On screen: request a note (slice W1) | The accountant; the seeded supplier, branch and an expense account | "Nueva regularización" on "Regularizaciones": a CARGO of Q250.00 with its reason | The note's page, pending approval | The number `REG-`, the status, the amount, no entry; the list's row | e2e |
