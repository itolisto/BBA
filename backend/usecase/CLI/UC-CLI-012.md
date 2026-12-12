### UC-CLI-012: Validate a roster batch

**Goal:** The reviewer validates a batch's members in one action.

**Description:** The action acts on the members at the batch's validation (BR-CLI-014): those PENDIENTE_VALIDACION in their first round unchanged since the load (version 1). Each member takes its own engine step (`Approvals.validate`) with segregation of duties as one by one (BR-APR-002), and its own status change and `audit_event` as UC-CLI-005. All or none: a refusal for one member acted on refuses the action. The approval is UC-CLI-017 and the rejection UC-CLI-018, with the same shape.

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer |
| Trigger | "Validar lote" on the batch's page, then confirms |

**Preconditions:** Permission `customer.review`.

**Postconditions (Success):** Each member acted on PENDIENTE_APROBACION, its round's `VALIDATE` step by the caller, `version` one higher, its `audit_event` `customer.validate` (with `batchId`); one `audit_event` `customer_batch.validate` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR` (the batch's bulk approval, 5-M). Deliberate differences: two steps by two people (BR-APR-002), each member's own round kept.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the batch's page clicks "Validar lote"; the confirmation says how many members it acts on; confirms |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/validate` with `If-Match` the batch's token (UC-CLI-016) |
| 3 | System | Locks the batch's members `FOR UPDATE` in id order (the lock a single action takes on one customer, so the two cannot deadlock; a single action or a credit sale on a member waits for the bulk's commit, up to the lock timeout's `503`); compares the token; picks the members at the step; checks BR-CLI-010 for each |
| 4 | System | In one transaction, for each member acted on: the engine's step, the status, the `audit_event`; then the batch's `audit_event` |
| 5 | System | Answers `200` with `{ acted, leftOut: [{ code, status, reason }], batch }` (`reason` `STATUS` when not at the step, `CHANGED` when changed since or in a later round; `batch` with its members) and the new `ETag` |
| 6 | Web | "N socios validados"; the members left out are listed |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.review` |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step` `VALIDATION`; nothing changes |

**E3: A member not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.members` `[{ code, missing }]`, every member acted on that misses a qualification (as UC-CLI-005 E2); nothing changes |
| 2 | Web | Lists them on the page: the assistant completes each, or the reviewer rejects them one by one; the action can then be repeated |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller loaded the batch (submitted its members' rounds): the engine's refusal for the first such member, `422` with `params.step` and `params.role`; nothing changes. One such member refuses the whole action (all or none). A member the caller edited is not acted on: the edit raised its version, so it goes on alone |

**E5: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` (the batch's token now); `428`; `404` |
| 2 | Web | On `412` reloads the batch and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/validate` (no body): synchronous. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "8"`: `{ "acted": 4, "leftOut": [ { "code": "CLI-2026-000031", "status": "PENDIENTE_VALIDACION", "reason": "CHANGED" } ], "batch": { …, "members": [ … ] } }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-012-01 | Validate on screen | TC-CLI-010-01's batch | The reviewer "Validar lote", confirms | 5 members "Pendiente de aprobación" | "Validar lote" no longer offered | e2e |
| TC-CLI-012-02 | Validated in bulk | A batch of 3 loaded by A | B validates | `200`, `acted` 3; each PENDIENTE_APROBACION, version 2, round 1 VALIDATE by B | 3 `customer.validate` and 1 `customer_batch.validate`; the new `ETag` | api |
| TC-CLI-012-03 | Changed members go on alone | A batch of 3: one edited in place (an EDIT step), one with a sensitive change (round 2) | B validates | `acted` 1; `leftOut` the two with `CHANGED` | The edited one still PENDIENTE_VALIDACION | api |
| TC-CLI-012-04 | Not qualified | A batch with one row not verified | B validates | `422 CLI_NOT_QUALIFIED`, `params.members` the one with `FISCAL_VERIFIED` | Nothing changed | api |
| TC-CLI-012-05 | Segregation, the loader | A batch loaded by A, who also holds `customer.review` | A validates | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER` | Nothing changed | api |
| TC-CLI-012-06 | Token, permission, not found | A batch | `If-Match: "0"`; no `If-Match`; validate as the manager; another tenant's batch | `412` with the token; `428`; `403` `customer.review`; `404` | | api |
| TC-CLI-012-07 | 500 members | A batch of 500 | Validate | `200`, `acted` 500 | Under the request limit of the test stack | api |
