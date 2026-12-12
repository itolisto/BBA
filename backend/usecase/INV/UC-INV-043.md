### UC-INV-043: Clear a margin-light rule

**Goal:** The price manager returns a part of the catalogue (or the company) to the rule above it.

**Description:** Deletes the rule of a node, or of the company (`root`), with a reason ("Usar regla superior"): the node's items take the rule of the nearest node above with one, else the company's, else 2 000 / 3 000 (BR-INV-027). Writes a record row with no thresholds after and an audit event. T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | "Semáforo de márgenes", "Usar regla superior" on a node or the root with a rule of its own, a reason, "Usar regla superior" |

**Preconditions:** Permission `sale_price.update`.

**Postconditions (Success):** The rule deleted; one `margin_light_rule_change` row with no `after`; an `audit_event` `margin_light_rule.clear` (INFO), entity type `margin_light_rule`, entity id the node's (the company's id for the root), with the bands before and the reason.

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231's margin rule editor (L25070).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Usar regla superior", a reason, confirms |
| 2 | Web | Sends `DELETE /api/v1/margin-light-rules/{nodeId or root}` with `{reason}` and the rule's `If-Match` |
| 3 | System | Checks `sale_price.update`; validates the body |
| 4 | System | In one transaction: reads the node (another company's answers `404`); locks its rule row and checks the version; deletes it; inserts the record row; writes the audit event |
| 5 | System | Answers `204` |

#### Error Flows

**E1: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another company's node, a random id, neither a UUID nor `root`: `404` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-027)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED`, `TOO_SHORT`, `TOO_LONG` or `INVALID_FORMAT` on `reason`; `UNKNOWN_FIELD` |

**E3: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale_price.update` |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A version other than the rule's: `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: No rule there** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `204`, nothing written (whatever the version sent) |

#### API Endpoint

`DELETE /api/v1/margin-light-rules/{id}`: synchronous; `{id}` is a catalogue node's id or `root`. **`If-Match` required**: the rule's version. Body: `reason` (5 to 200, one line). As UC-TRE-023's removal of a match, a `DELETE` with a body.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `DELETE …/margin-light-rules/{id}`, `If-Match: "1"`

```json
{ "reason": "Usar la regla de la empresa" }
```

**Sample Response** `204`, no body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-043-01 | Clear, clear again | A root rule; a rule on AB at 1 | Clear AB at `"1"`; again at `"0"` | `204` twice | AB's effective rule the root's; the record's newest row with no `after` and AB's thresholds before; one clear event | api |
| TC-INV-043-02 | Faults | A rule on AB at 1 | A reason of 3; `"5"`; a user with `stock_cost.read` only; a random id | `400`; `412`; `403`; `404` | | api |
