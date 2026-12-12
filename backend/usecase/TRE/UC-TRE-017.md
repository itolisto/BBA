### UC-TRE-017: See a card settlement

**Goal:** The user reads a settlement and goes to its entry and its match.

**Description:** Returns the settlement's shape. The page shows its data, the entry's number as a link (`journal.read`), the match's statement as a link, and "Anular liquidación" only for a holder of `bank_movement.void` while it is `REGISTRADA`, disabled for its recorder with "Usted registró esta liquidación: debe anularla otra persona." (BR-APR-007). Of the seeded profiles only `ADMIN` both records (`bank.reconcile` with `bank_movement.create`) and voids, so the disabled state is the administrator's (or a custom profile's); the treasurer, who records them, holds no `bank_movement.void` and sees no button.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a settlement from the list, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-014, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a settlement |
| 2 | Web | Sends `GET /api/v1/card-settlements/{id}` |
| 3 | System | Reads it under RLS with its bank account, dimensions, entry, reversal and match |
| 4 | System | Answers `200` with its shape and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/card-settlements/{id}`: synchronous. Answers the settlement's shape; `ETag` is the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-017-01 | Page on screen | A settlement the spec records as the administrator | The administrator opens it; the treasurer opens it; the finance manager opens it | Its data and the entry's number as a link; "Anular liquidación" disabled with the reason for the administrator (its recorder), absent for the treasurer (no `bank_movement.void`), enabled for the finance manager | In `finally` the finance manager voids it | e2e |
| TC-TRE-017-02 | Body, not found, isolation | A settlement of tenant A | `GET` (`200`, `ETag`); as B; a random id; `abc` | The whole shape; `404` each time | `statementLine` and `match` set; `entry` with `number` and `status`; no permission `403` with `bank.read` | api |
