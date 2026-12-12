### UC-INT-006: Discard a row

**Goal:** The accountant takes out of the pending list a received DTE that the company will not record from the batch (not its purchase, a duplicate already in the books, a note until 7c, an annulled DTE).

**Description:** Sets the row `DESCARTADA` with a reason (1 to 500 characters). Allowed for a row in any state but `DESCARTADA` and `REGISTRADA` with a live invoice; a `REGISTRADA` row whose invoice was voided can be discarded. A discard is terminal and never undone; since the fix round of 10b (the user's decision 2026-11-28) it frees the DTE, so a later file that lists it brings it in again as a new pending row, which can be recorded, the discarded row staying as it was (BR-INT-007).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Descartar" on a row of the batch's page; types the reason; confirms |

**Preconditions:** Permissions `dte_import.read` and `dte_import.create`.

**Postconditions (Success):** The row `DESCARTADA` with `discard_reason`, `discarded_at`, `discarded_by` and its `version` one higher; the batch's `version` one higher; an `audit_event` `dte_import_row.discard` (INFO) with the batch, the position, the DTE's NIT, series and number, the state it had and the reason.

**Rules:** BR-INT-005, BR-APR-005

**Prototype:** none (the prototype has no discard).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; the confirmation dialog shows the DTE and asks for the reason ("Motivo", required); "Descartar" |
| 2 | Web | Sends `POST /api/v1/dte-batches/{id}/rows/{rowId}/discard` with `reason` and `If-Match` the row's version |
| 3 | System | Validates the body (E2) |
| 4 | System | In one transaction: locks the batch (E3) and the row of that batch (E3); checks its version (E5); reads the linked invoice's status when `REGISTRADA`; the row must not be `DESCARTADA` nor linked to a live invoice (E4) |
| 5 | System | Sets the row `DESCARTADA`; raises the batch's `version`; inserts the `audit_event`; answers `200` with the row's shape and `ETag` |
| 6 | Web | Shows "Se descartó el DTE {serie}-{número}." and reloads the batch |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.create` |
| 2 | Web | A user without it sees no "Descartar" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`reason`, blank after trimming), `TOO_LONG` (over 500), `INVALID_FORMAT` (any control character, a tab or a line break included: a single line, as every reason of the schema), `UNKNOWN_FIELD` (any other field) |

**E3: Batch or row not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch or the row does not exist, belongs to another tenant, is not a UUID, or the row is of another batch: `404` |

**E4: The row cannot be discarded** (at Step 4) `INT_ROW_STATUS_INVALID` (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row is already `DESCARTADA`, or `REGISTRADA` with its invoice `CONTABILIZADA` (the invoice is voided first, UC-PAY-004). Answers `409` with `params.status` and `params.issues` (empty); nothing is saved |
| 2 | Web | Offers "Descartar" only on the rows that allow it |

**E5: Stale or missing version** (at Step 4) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `If-Match` is not the row's version: `412 VERSION_CONFLICT`; missing: `428 VERSION_REQUIRED`; nothing is saved |
| 2 | Web | Reloads the batch and asks the user to review |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A record of the batch (one row or a bulk) or an import that annuls one of its rows holds the batch past the lock timeout: `503` with `Retry-After: 1` |

#### Alternative Flows

**A1: A recorded row whose invoice was voided** (at Step 4) (BR-INT-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row is `REGISTRADA` and its invoice `ANULADA`: it is discarded; the voided invoice stays linked (history) |

#### API Endpoint

`POST /api/v1/dte-batches/{id}/rows/{rowId}/discard`: synchronous. **`If-Match` required** (the row's version, sent by the page itself as for UC-INT-004). No `Idempotency-Key`: the endpoint does not read one and a sent one is ignored (a repeat answers `409 INT_ROW_STATUS_INVALID` and changes nothing). Body: `reason` (1 to 500, trimmed).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Compra personal del gerente, no de la empresa" }
```

**Sample Response** `200`, `ETag: "2"`: the row with `version` 2, `status` `DESCARTADA`, `discardReason`, `discardedAt`, `discardedBy`.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `INT_ROW_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-006-01 | Discard a row on screen | The accountant; a batch the spec imports | "Descartar" on a row, the reason, confirm | The notice; the row "Descartada" with its reason | The confirmation required the reason; "Descartar" no longer offered on it | e2e |
| TC-INT-006-02 | The discard and its audit | A `LISTA` row at version 1; an `ANULADA_SAT` row; an `EXCEPCION` row | Discard each with a reason | `200` each, `ETag: "2"` | `DESCARTADA` with the reason, who and when; the batch's version raised each time; one `dte_import_row.discard` INFO each with the state it had (`LISTA`, `ANULADA_SAT`, `EXCEPCION`) and the reason | api |
| TC-INT-006-03 | Rows that cannot be discarded, and one that can | A `DESCARTADA` row; a `REGISTRADA` row with a live invoice; a `REGISTRADA` row whose invoice was voided | Discard each | `409 INT_ROW_STATUS_INVALID` with `status` `DESCARTADA`; `409` with `REGISTRADA`; `200` | The voided invoice stays linked to the discarded row | api |
| TC-INT-006-04 | Validation | none | No reason; spaces only; 501 characters; a control character; a tab; a line break; another field | `400 VALIDATION_FAILED` each | `REQUIRED`, `REQUIRED`, `TOO_LONG`, `INVALID_FORMAT` (the control character, the tab and the line break), `UNKNOWN_FIELD` on their fields | api |
| TC-INT-006-05 | Stale and missing version | A row at version 1 recorded by another user since (version 2) | Discard with `If-Match: "1"`; without it | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Nothing saved | api |
| TC-INT-006-06 | Tenant isolation and no permission | A row of tenant A; the auditor | As B, discard A's row; as the auditor | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `dte_import.create` | Nothing saved | api |
| TC-INT-006-07 | A discarded DTE is imported again (revised 2026-11-28, the user's decision; it was "not imported again") | A discarded row of an active supplier's DTE | Import a file with its DTE | `201` with `rowCount` 1 and nothing `skipped` | The old row stays `DESCARTADA`; the new one is `LISTA` | api |
