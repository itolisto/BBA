### UC-INV-027: See the pricing settings

**Goal:** The price manager sees the company's discount rate of each customer segment and who changed them.

**Description:** The rates of the three segments that carry a discount, in basis points (BR-SAL-024): `socioBp` (500 while the company has never changed it), `empleadoBp` and `institucionalBp` (0), the settings' version (0 while never changed), and the latest 50 changes of any rate, newest first, each with its segment, the rate before and after, its reason, who and when. PUBLICO and ANTERIOR have no rate. Slice 12d (backend built 2026-12-07, stage 1) as revised by T-PRICE stage 5 (R-14 b: a rate per segment, with its history).

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Descuentos por segmento" |

**Preconditions:** Permission `product.read`.

**Postconditions (Success):** None (read only).

**Rules:** BR-SAL-024, BR-APR-005

**Prototype:** V231's rates by segment (`ClientesAR`, L28189-28192, edited L28540-28546); V136 hard-coded 5 % (`PRICE_LISTS57` L11354).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Descuentos por segmento" |
| 2 | Web | Sends `GET /api/v1/price-settings` |
| 3 | System | Checks `product.read`; reads the company's row (or the defaults) and the latest changes |
| 4 | System | Answers `200` with the settings and their `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `product.read` |

**E2: A query parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400` with `params.param` |

#### Alternative Flows

**A1: Never changed** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `socioBp` 500, `empleadoBp` 0, `institucionalBp` 0, `version` 0, `updatedAt` and `updatedBy` `null`, `changes` empty |

#### API Endpoint

`GET /api/v1/price-settings`: synchronous.

**Sample Response** `200`, `ETag: "0"`

```json
{ "socioBp": 500, "empleadoBp": 0, "institucionalBp": 0, "version": 0, "updatedAt": null, "updatedBy": null, "changes": [] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-027-01 | The default rates and, after changes, the history | A new company | `GET`; after UC-INV-028 | `200` 500 / 0 / 0 at `ETag` 0; then the new rates and the changes newest first | `changes` carry segment, before, after, reason and author | api |
