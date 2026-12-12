### UC-JRN-007: Get a year's closing

**Goal:** A reader opens one closing with its entries.

**Description:** The closing with its status, the people and times of its request, decision and void, its fingerprint and its parts (entry id, number, line count) so the web links the entries (UC-JRN-003). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens a closing from the list |

**Preconditions:** Permission `period.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-JRN-020, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the closing |
| 2 | Web | Sends `GET /api/v1/year-closes/{id}` |
| 3 | System | Runs the checks and reads the closing |
| 4 | System | Answers `200` with the closing and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, the same for another tenant's id |

#### Alternative Flows

#### API Endpoint

`GET /api/v1/year-closes/{id}`: synchronous.

**Headers Required:** none.

**Sample Request**

```json
(none)
```

**Sample Response** `200`, `ETag`: the closing as in UC-PER-010.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-007-01 | Get | A posted closing | `GET /{id}` | `200` with `parts` | `status`, `fingerprint`, each part's `entryNumber` and `lineCount` | api |
| TC-JRN-007-02 | No permission; another tenant | A closing of tenant A | Without `period.read`; as a holder of B | `403`; `404` |  | api |
