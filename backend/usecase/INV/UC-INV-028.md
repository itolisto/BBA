### UC-INV-028: Change a segment's discount rate

**Goal:** The price manager sets the discount one customer segment gets (SOCIO, EMPLEADO or INSTITUCIONAL).

**Description:** Sets the rate of one segment, 0 to 5 000 basis points, with a reason of 5 to 200 characters (BR-SAL-024). The first change creates the company's row. The price list follows at once (its store-segment price is at the higher of the SOCIO's and the EMPLEADO's rates, BR-INV-026); a sale already issued keeps the segment and the rate it stored. Slice 12d (backend built 2026-12-07, stage 1) as revised by T-PRICE stage 5: a segment and a reason replace the single associate rate, and every change writes a history row the database proves.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Descuentos por segmento", a segment's rate and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The segment's rate set, `version` + 1 (1 on the first change); one `price_setting_change` row; an `audit_event` `price_setting.update` (INFO) with the segment, the rate before and after and the reason.

**Rules:** BR-SAL-024, BR-APR-005

**Prototype:** V231 edits the rates with `client.approve` and from 0 to 100 % (L28540-28546); here 0 to 50 %, with `sale_price.update` and a reason (R-14 b).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a segment, types its rate as a percentage and a reason, "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/price-settings` with the segment, the basis points, the reason and the `If-Match` it read |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: locks the company's row (or inserts it at version 1, `ON CONFLICT DO NOTHING`), checks the version, writes the history row, updates the row, writes the audit event |
| 5 | System | Answers `200` with the settings and their `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` (also for a first change that lost the race to another); no `If-Match`: `428` |

**E3: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SAL-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`segment`, `rateBp`, `reason`), `INVALID_FORMAT` (a segment other than `SOCIO`, `EMPLEADO` or `INSTITUCIONAL`; a rate that is not an integer), `OUT_OF_RANGE` (a rate below 0 or above 5 000), `TOO_SHORT` and `TOO_LONG` (the reason, 5 to 200), `UNKNOWN_FIELD` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The segment's rate is already that: `200` with the settings as they are, no history row, no audit event, the same `ETag` |

#### API Endpoint

`PATCH /api/v1/price-settings`: synchronous, JSON merge patch. **`If-Match` required** (`"0"` while never set). Body: `segment`, `rateBp` (0 to 5 000) and `reason`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "0"`

```json
{ "segment": "SOCIO", "rateBp": 750, "reason": "Acuerdo de la gerencia" }
```

**Sample Response** `200`, `ETag: "1"`: the settings, with the change first in `changes`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-028-01 | Change, the list follows, the history, nothing changes | A product at 1 000 | SOCIO 1 000 bp at `"0"`; SOCIO 750 at `"1"`; EMPLEADO 1 200 at `"2"`; SOCIO 750 again at `"3"` | `200` `ETag` 1, 2, 3; `200` `ETag` 3 | The store-segment price 925, then 880 (the higher rate); three audit events; three history rows newest first | api |
| TC-INV-028-02 | Faults; another company | none | 5 001; an unknown segment with a short reason; no reason; `"3"`; a user with `product.update` only; a rate equal to the current; 0 at `"0"` | `400` on the field; `400`; `400`; `412`; `403`; `200` same `ETag`; `200` | Another company still at 500 | api |
| TC-INV-028-03 | The database proves each change has its history row | A company with a row | As the application role: a rate changed with no history row; with a row recording another change; with its own; as the owner: edit and delete a history row | The first two refused at commit; the third kept; the owner's refused | | api |
| TC-INV-028-04 | Change a rate on screen (stage 5) | The administrator of the second demo company | "Descuentos por segmento", SOCIO 7.5 %, a reason, "Guardar" | The price list shows the store-segment prices at the higher rate; the history lists the change | | e2e |
