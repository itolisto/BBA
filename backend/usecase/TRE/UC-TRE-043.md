### UC-TRE-043: Change the minimum reserve

**Goal:** The treasurer sets the cash the company should never fall below.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Reserva mínima" on the projection's page |

**Preconditions:** Permission `cash_flow_plan.update`; the settings' version as `If-Match` (`"0"` the first time).

**Postconditions (Success):** the reserve set or cleared (`null`); an audit event `cash_flow_setting.update` (WARNING) with the old and new reserve.

**Rules:** BR-TRE-023

**Prototype:** V231 `reserve110` L26382.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the reserve, or clears it |
| 2 | Web | Sends `PUT /api/v1/cash-flow/settings` with `If-Match` and `{ "minimumReserve": 2500000 }` |
| 3 | System | Locks the company's row (or inserts it, its first time), compares the version, writes it and the audit event; answers `200` with `ETag` |

#### Alternative Flows

**A1: Same value** `200` with no write and no event.

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `minimumReserve` absent, not a whole number of cents or outside 0 to 10^12; an unknown field.

**E2: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; `VERSION_REQUIRED` (428).

#### API Endpoint

`PUT /api/v1/cash-flow/settings`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-043-01 | Set, change, clear | | `"0"` with Q25,000.00; `"1"` with Q30,000.00; `"2"` with `null` | `200` each, versions 1, 2, 3 | The `audit_event` `cash_flow_setting.update` WARNING with old and new | api |
| TC-TRE-043-02 | Invalid, stale, permission, tenant | Tenant B's settings | `-1`; `"0"` again; no code | `400`; `412`; `403`; B's row untouched | | api |

---
