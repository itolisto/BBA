### UC-TRE-006: See a bank movement

**Goal:** The user reads a bank movement and goes to its entry.

**Description:** Returns the movement with its accounts, its entry and, once voided, its reversal and reason. The page shows the data, a link to the entry (for a user with `journal.read`), and "Anular movimiento" for a user with `bank_movement.void` while it is `REGISTRADO` (UC-TRE-008), disabled for its recorder with "Usted registró este movimiento: debe anularlo otra persona." (BR-APR-007, UC-TRE-008 E8).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a movement from a list, or follows the link of its entry (UC-JRN-003) |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-006, BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a movement |
| 2 | Web | Sends `GET /api/v1/bank-movements/{id}` |
| 3 | System | Reads the movement under RLS with its bank accounts, its other account, its dimension values and its entry |
| 4 | System | Answers `200` with the movement's shape and `ETag` |
| 5 | Web | Shows kind, date, bank account (and the receiving one for a transfer), amount, the bank's reference, concept, the other account, the dimensions it carries, the state, the entry's number as a link, and for a voided movement its reason, who voided it and when, and the reversal's number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-movements/{id}`: synchronous. Answers the movement's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the item of UC-TRE-005's sample.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-006-01 | Page on screen | A transfer the spec records as the finance manager between the two demo bank accounts (voided in `finally` by the administrator: its recorder cannot void it, BR-APR-007) | Open it from the list | Kind, both bank accounts, amount, reference, the entry's number `TB-…` as a link | The link opens the entry (UC-JRN-003) | e2e |
| TC-TRE-006-02 | Body, not found and tenant isolation | A deposit of tenant A carrying a branch | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `entry` has `id`, `number`, `status`; `branch` has code and name; `reversal` null; no permission gives `403` with `bank.read` | api |
