### UC-PAY-055: Approve a supplier's regularisation note, which posts it

**Goal:** The second person approves and the note posts.

**Description:** Slice 14d-2 (BR-PAY-051). Approval closes the round, posts the entry (type `AJ`, origin PURCHASING) and sets the note `CONTABILIZADA`: `CARGO` debits the role `SUPPLIER_DEBIT_BALANCES`'s account and credits the note's account; `ABONO` debits the note's account and credits the supplier's payables account, else the role `SUPPLIERS`'s, and adds to the supplier's payables (C-004).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar" on the note |

**Preconditions:** Permission `supplier_regularisation.approve`; not the requester.

**Postconditions (Success):** The note `CONTABILIZADA` with its entry and supplier-side account; the round approved; one `audit_event` `supplier_regularisation.approve` (CRITICAL).

**Rules:** BR-PAY-051, BR-APR-002, BR-JRN-014, BR-JRN-018

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/approve` with `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Approves |
| 2 | System | Locks the note, checks the status and version (E3, E4), approves the round (E2), locks the supplier and the accounts, posts, sets the status, audits |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN`.

**E2: The requester approves** `APR_SEGREGATION_OF_DUTIES` (422).

**E3: Not pending** `PAY_REGULARISATION_STATUS_INVALID` (409) with `params.status`.

**E4: Stale or missing version** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

**E5: The ledger refuses** `JRN_PERIOD_CLOSED` and the account codes of UC-PAY-054 E5 (the account is checked again).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-055-01 | Approve twice, with a stale version | A posted note | Approve again; approve a pending note at a stale version | `409 PAY_REGULARISATION_STATUS_INVALID`, `412 VERSION_CONFLICT` | status | api |
| TC-PAY-055-02 | On screen: approve a note (slice W1) | A pending CARGO requested by the accountant | The finance manager approves on the note's page | `CONTABILIZADA` with its entry | The entry's link, open Q300.00, held Q0.00 | e2e |
