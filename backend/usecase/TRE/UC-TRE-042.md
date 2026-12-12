### UC-TRE-042: See the planning settings

**Goal:** The treasurer sees the minimum reserve.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.read`) |
| Trigger | Opens "Flujo de caja histórico y proyectado" or its settings |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-023

**Prototype:** V231 `reserve110` L26382.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-flow/settings` |
| 2 | System | Reads the company's row; answers `200` with it, or `{ "minimumReserve": null, "version": 0 }` before the first change, with its `ETag` |

#### Error Flows

**E1: Unknown parameter** `QUERY_PARAM_INVALID` (400).

#### API Endpoint

`GET /api/v1/cash-flow/settings`: synchronous; answers `ETag`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-042-01 | None set, then set; permission; tenant | Tenant B with a reserve | `GET`; no code; A's session | `null`, version 0; `403`; never B's | | api |
