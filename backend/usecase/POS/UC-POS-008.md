### UC-POS-008: See the cash settings

**Goal:** Who handles cash knows the difference above which a close waits for review.

**Description:** Written in the fix round of 7d (2026-11-26, BR-POS-007). Returns the company's cash-difference limit: the absolute difference above which a close waits for a second person's review. A company that never set it has Q100.00 (`differenceLimit` 10000, `version` 0). The close dialog reads it to warn the cashier before sending (UC-POS-005 step 1); "Sesiones de caja" shows it to a holder of `cash.configure` with "Cambiar" (UC-POS-009).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens the close dialog, or "Límite de diferencias" on "Sesiones de caja" |

**Preconditions:** Any of `cash.read`, `cash.operate`, `cash.configure`.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-007, BR-APR-005

**Prototype:** none (no limit in either engine).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the close dialog or the settings |
| 2 | Web | Sends `GET /api/v1/cash-settings` |
| 3 | System | Checks the session holds `cash.read`, `cash.operate` or `cash.configure` (E1); reads the company's `cash_setting` row under RLS |
| 4 | System | Answers `200` with `{ differenceLimit, version, updatedAt, updatedBy }` (10000, 0, `null`, `null` without a row) and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None of the three codes: `403` with `params.permission` `cash.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400` with `params.param` |

#### Alternative Flows

**A1: Never set** (at Step 3) (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row: the default, `version` 0, which UC-POS-009 takes as `If-Match: "0"` |

#### API Endpoint

`GET /api/v1/cash-settings`: synchronous. Access: `@AuthenticatedOnly`, decided by the service (any of the three codes). One resource per company: no id in the path, no list.

**Sample Response** `200`, `ETag: "0"`

```json
{ "differenceLimit": 10000, "version": 0, "updatedAt": null, "updatedBy": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-008-01 | The limit, who reads it, tenant | A new company; then the limit set to 5000 in tenant A only; a cashier (`cash.operate`), the auditor (`cash.read`), an administrator, a user with none (`COM_GER`) | `GET` as each in A; as a user of B; `GET ?x=1` | `200` `{ 10000, version 0 }` before; after, `5000`, `version` 1 for the three in A; `403 AUTH_FORBIDDEN` with `cash.read`; B's `10000`, `version` 0; `400 QUERY_PARAM_INVALID` | `ETag` the version | api |
