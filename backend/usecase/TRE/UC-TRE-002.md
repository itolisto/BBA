### UC-TRE-002: See a bank account

**Goal:** The user reads a bank account's data and goes to its movements.

**Description:** Returns the bank account with its ledger account. The page shows the data, "Editar" for a user with `bank_account.update`, its balance and a link "Ver libro mayor" to the general ledger of its ledger account (UC-FIN-001, UC-FIN-003; for a user with `report.read`: the web decides to show them, the report checks the permission itself), the bank movements recorded on it (UC-TRE-005 filtered by the account) and "Registrar movimiento" for a user with `bank_movement.create` (UC-TRE-007). **6c-2 (built 2026-11-23):** the supplier payments posted from it lower its balance and show in its general ledger (they are not bank movements, BR-TRE-004); for a user with `payment.read` the page has "Ver pagos a proveedores" to the supplier payments filtered by the account (UC-PAY-006 with `bankAccountId`); `hasMovements` is also set by its first posted payment (BR-TRE-008). Tested under UC-PAY-009 (TC-PAY-009-02, TC-PAY-009-06). **10a** (built 2026-11-26): the shape gains `statementFormat`, the CSV column mapping saved by the account's last CSV import (UC-TRE-009; `null` until one), an additive field; `hasMovements` is also set by the account's first statement and first card settlement (BR-TRE-008); the page links to the account's statements (UC-TRE-010 filtered by it) for `bank.read`. Tested under UC-TRE-009 (TC-TRE-009-02).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a bank account from the list |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a bank account |
| 2 | Web | Sends `GET /api/v1/bank-accounts/{id}` |
| 3 | System | Reads the bank account under RLS and its ledger account |
| 4 | System | Answers `200` with the bank account's shape and `ETag` |
| 5 | Web | Shows the page and the link to the general ledger of the ledger account |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-accounts/{id}`: synchronous. Answers the bank account's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the shape of the sample of UC-TRE-001.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-002-01 | Page on screen | A seeded bank account; the administrator (the demo tenants have no finance manager user) | Open it from the list | Its data and the link "Ver libro mayor" to its ledger account; "Editar" shown | The link goes to the general ledger of `111020101` | e2e |
| TC-TRE-002-02 | Body, not found and tenant isolation | A bank account of tenant A | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `ledgerAccount` has `id`, `code`, `name`, `status`; no permission gives `403` with `bank.read` | api |
