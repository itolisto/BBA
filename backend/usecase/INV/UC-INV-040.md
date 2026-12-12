### UC-INV-040: Set a margin-light rule

**Goal:** The price manager sets the thresholds of the lights for the company or for a part of the catalogue.

**Description:** Sets or changes the rule of a node (or of the company, `root`) with a start and an end in basis points and a reason; UC-INV-043 clears it. Each change writes a record row (BR-INV-027) and an audit event. A rule may be set on an inactive node. T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Semáforo de márgenes", "Editar regla" on the root or a node, the thresholds and a reason, "Guardar" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The rule inserted (version 1) or changed (version + 1); one `margin_light_rule_change` row; an `audit_event` `margin_light_rule.update` (INFO), entity type `margin_light_rule`, entity id the node's (the company's id for the root), with the bands before and after and the reason.

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231's margin rule editor (L25070).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar regla", the start and end (percent), the reason, "Guardar" |
| 2 | Web | Sends `PUT /api/v1/margin-light-rules/{nodeId or root}` with the `If-Match` of the rule's version (`"0"` when the node has none of its own) |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: reads the node (any state; another company's answers `404`); locks its rule row and checks the version |
| 5 | System | Inserts or updates the rule; inserts the record row; writes the audit event |
| 6 | System | Answers `200` with the node, the bands and the version (`ETag`) |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's node, a random id, neither a UUID nor `root`: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`startBp`, `endBp`, `reason`), `OUT_OF_RANGE` (a threshold outside 0 to 9 999), `NOT_ALLOWED_VALUE` on `endBp` (not above the start), `TOO_SHORT` or `TOO_LONG` (`reason` outside 5 to 200 after trimming), `INVALID_FORMAT` (a line break in the reason), `UNKNOWN_FIELD` |

**E3: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the rule's (0 when none): `412` with `params.current`; two first rules at once: the second `412`; no `If-Match`: `428` |

**E4: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

#### Alternative Flows

**A1: Nothing changes** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same thresholds: `200` at the same version, no record row, no audit event |

#### API Endpoint

`PUT /api/v1/margin-light-rules/{id}`: synchronous; `{id}` is a catalogue node's id or `root`. **`If-Match` required**: the rule's version, `"0"` when none. `Idempotency-Key` not used (guarded by the version). Body: `startBp`, `endBp` (0 to 9 999, start below end), `reason` (5 to 200, one line).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `PUT …/margin-light-rules/root`, `If-Match: "0"`

```json
{ "startBp": 1500, "endBp": 2500, "reason": "Regla general de la empresa" }
```

**Sample Response** `200`, `ETag: "1"`

```json
{ "nodeId": null, "startBp": 1500, "endBp": 2500, "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-040-00 | The margin formula (BR-INV-040) | none | `priceFor` | 11.95, 8.96, 11.20, 112.00 | | unit |
| TC-INV-040-01 | Set, change, nothing changes; the record, the audit | A class AB | root 10 %/20 %; 12 %/20 %; the same; AB 15 %/25 % | `ETag` 1, 2, 2; AB 1 | Three record rows newest first, the first with no `before`; three update events | api |
| TC-INV-040-02 | Faults | A rule on AB at 1 | Start = end with a reason of 3; −1 and 10 000; an unknown field; no `If-Match`; `"0"`; a random id; `abc`; a user with `stock_cost.read` only; a reader without `stock_cost.read`; a query parameter | `400` on `endBp` and `reason`; `400`; `400`; `428`; `412` `current` 1; `404`; `404`; `403`; `403` on the `GET`; `400` | | api |
| TC-INV-040-03 | Tenant isolation | Companies A and B, a node and a root rule in A | B sets a rule on A's node; B reads | `404`; B sees no root, no node, no record | | api |
| TC-INV-040-04 | The database's guards | A root rule 1 %/2 % | As the owner: the record updated or deleted; the rule's start moved past its end; its version raised by 2. As the application: the rule changed with no record row, with one whose thresholds after differ, with its matching row; deleted with none, with its row; a root rule inserted with none | Each refused but the two with their matching row | The record's guard `margin_light_rule_history_tg` names BR-INV-027 | api |
| TC-INV-040-05 | Set and clear a rule on screen | The administrator of the second demo company | "Editar regla" on a family of the demo catalogue, 15 % and 25 %, a reason; then "Usar regla superior" (UC-INV-043) with a reason | The family shows its own rule ("Regla propia") and the change in the record, then no rule of its own | | e2e |
