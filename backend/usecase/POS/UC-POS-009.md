### UC-POS-009: Change the cash settings

**Goal:** The administrator sets the difference above which a close waits for review.

**Description:** Written in the fix round of 7d (2026-11-26, BR-POS-007). Sets the company's cash-difference limit, 0 or more cents up to Q1,000,000,000.00 (the count's own maximum); 0 sends every non-zero difference to review. The first change creates the company's row. The limit applies to the closes that run after it commits; a session already in review stays there. **Why a code of its own** (`cash.configure`, `ADMIN` only; the user asked which and why): the limit is a control over the cashiers' differences, not a setting of the chart, so `account.update` (which edits the chart and the system accounts) would let whoever keeps the chart loosen the till's control; no other code is about cash settings; and `ADMIN`, which holds every code, is the only profile that gets it, so no other profile changes.

| Field | Value |
|---|---|
| Primary Actor | Cash administrator |
| Trigger | "Límite de diferencias" on "Sesiones de caja", "Cambiar"; types the amount and saves |

**Preconditions:** Permission `cash.configure`.

**Postconditions (Success):** The company's limit set, `version` one higher (1 on the first change); an `audit_event` `cash_setting.update` (INFO) with `differenceLimit` before and after.

**Rules:** BR-POS-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | In the dialog "Límite de diferencias de caja", types the amount (Q) and saves; the dialog says a close whose difference is above it waits for review by another person |
| 2 | Web | Sends `PUT /api/v1/cash-settings` with `{ differenceLimit }` and `If-Match: "<version>"` (`"0"` when never set) |
| 3 | System | Validates the body (an integer 0 to 100 000 000 000; required; unknown fields refused) |
| 4 | System | In one transaction: locks the company's row (`FOR UPDATE`) or, with none, inserts it (`ON CONFLICT DO NOTHING`, as a system role's first change); checks the version (E2); with the same limit answers as it is (A1); else updates it raising the version; inserts the `audit_event`. Commits |
| 5 | System | Answers `200` with UC-POS-008's shape and the new `ETag` |
| 6 | Web | "Se guardó el límite de diferencias: Q…." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `cash.configure`: `403` with `params.permission` `cash.configure` |
| 2 | Web | "Cambiar" shows only for `cash.configure` |

**E2: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` differs from the row's version (0 without one), also when two first changes run at once: `412` with `params.current`. No `If-Match`: `428` |
| 2 | Web | Reloads the limit and asks to review it |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-POS-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing or `null` `differenceLimit`; `INVALID_FORMAT` on a non-integer; `OUT_OF_RANGE` below 0 (`params.min` 0) or above 100 000 000 000 (`params.max`); `UNKNOWN_FIELD` on `version` or any other field: `400` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same limit as stored (or the default without a row): `200` as it is, same version, no audit event; the version check still applies |

#### API Endpoint

`PUT /api/v1/cash-settings`: synchronous. `@RequiresPermission("cash.configure")`. **`If-Match` required** (`"0"` when never set). `Idempotency-Key` not used (the version guards it). The whole resource is sent, hence `PUT`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "differenceLimit": 5000 }
```

**Sample Response** `200`, `ETag: "1"`: `{ "differenceLimit": 5000, "version": 1, "updatedAt": "…", "updatedBy": "…" }`.

**Error codes:** `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-009-01 | Change on screen | The seeded administrator | "Sesiones de caja", "Límite de diferencias", "Cambiar", Q50.00, save; then Q100.00 back | The notice; the limit shown Q50.00, then Q100.00 | The treasurer sees the limit and no "Cambiar" | e2e |
| TC-POS-009-02 | Set, change, audit, versions, body, permission, tenant | A new company; the administrator; the treasurer | `PUT` 5000 with `"0"`; 0 with `"1"`; 0 again with `"2"`; `"0"` again; no `If-Match`; −1; 100 000 000 001; `"abc"`; `{}`; an extra field; as the treasurer; as a user of B | `200` (version 1), `200` (2), `200` (still 2, A1); `412` with `current` 2; `428`; `400` (`OUT_OF_RANGE` twice with `min`/`max`, `INVALID_FORMAT`, `REQUIRED`, `UNKNOWN_FIELD`); `403 AUTH_FORBIDDEN` with `cash.configure`; B's own row, A's unchanged | Two `cash_setting.update` events with `before` and `after`; two first changes at once: one `200`, one `412` | api |
| TC-POS-009-03 | The database keeps the setting | A company's row | As the owner role: a negative limit; a second row of the company; a change without raising the version; its tenant or id changed | The database refuses each | | api |
