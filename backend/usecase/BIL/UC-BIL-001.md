### UC-BIL-001: Record an extra service

**Goal:** The preparer records hours the customer asked for beyond a post's contract, so they are billed when covered.

**Description:** An extra service is the customer's request for a post on a day, kept with its reference (BR-BIL-007). It bills nothing by itself: the period's pre-invoice bills it only for the hours verified beyond the contracted ones (UC-BIL-004 step 5).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Nuevo servicio adicional" on the tab "Servicios adicionales" of "Facturación masiva" |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** One `billing_extra_service` `PENDIENTE`; an `audit_event` `billing_extra.record`.

**Rules:** BR-BIL-007, BR-BIL-005, BR-APR-005

**Prototype:** V231's drafts take the extras as a typed number of hours (parity table); no per-day record.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the customer, the contract, the post, the day, the hours and the customer's reference; saves |
| 2 | Web | Sends `POST /api/v1/billing/extra-services` with an `Idempotency-Key` |
| 3 | System | Validates the body (E2); reads the line through `partners.api.CustomerContracts` `FOR SHARE`: a `PUESTO` line in force on the day, of an `INSTITUCIONAL` customer's contract (E3) |
| 4 | System | Checks that the contract's period holding the day has no `EMITIDA` pre-invoice (E4) |
| 5 | System | Inserts the extra service `PENDIENTE` and the audit event; answers `201` with it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contractLineId` `REQUIRED`, `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`; `workDate` `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE` (before 2026-01-01 or after today in Guatemala); `hours` `REQUIRED`, `OUT_OF_RANGE` (1 to 24 000); `reference` `REQUIRED`, `TOO_LONG` (60), `INVALID_FORMAT` (a line break); an unknown field `UNKNOWN_FIELD` |

**E3: Not a post in force** (at Step 3) `VALIDATION_FAILED` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contractLineId` `REFERENCE_NOT_ALLOWED` with `params.reason` `NOT_POST` (a `RENTA` line) or `NOT_IN_FORCE` (the line or its contract not in force on the day) |

**E4: The period is already billed** (at Step 4) `BIL_BILL_EXISTS` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.bill`: an emitted pre-invoice cannot take it; once that sale is voided (BR-BIL-011) the extra may be recorded and billed again. A `BORRADOR` or `REVISADA` one does not refuse: a rebuild (UC-BIL-008) takes the extra |

**E5: Key** (at Step 2) `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No key `400`; the same key with another body `422`; while the first runs `409`; the same key and body answer the stored `201` |
| 2 | Web | Keeps one key for the dialog, after any failure too. After a refusal the corrected data is saved with it; after a lost answer, saving again gets the stored `201`; with changed data it shows `IDEMPOTENCY_KEY_REUSED`'s text, since the first one was saved |

#### Alternative Flows

**A1: From the coverage** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Agregar servicio adicional" on a post's row of "Cobertura" (UC-BIL-012) opens the form with the customer, contract and post chosen |

#### API Endpoint

`POST /api/v1/billing/extra-services` with `{ "contractLineId": "…", "workDate": "2026-11-12", "hours": 8000, "reference": "Solicitud del cliente 118" }`: synchronous. **`Idempotency-Key` required.** Answers `201` with `id`, `contract` `{ id, reference }`, `line` `{ id, number, description }`, `customer` `{ id, code, legalName }`, `workDate`, `hours`, `reference`, `status`, `bill` (`null`), `recordedBy`, `version`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_BILL_EXISTS` (409), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-001-01 | Recorded on screen | The demo institutional contract with two posts | The preparer records 8 hours at the first post | The row on "Servicios adicionales" | "Pendiente", the reference shown | e2e |
| TC-BIL-001-02 | Recorded, and the key replayed | A post in force | Record it; the same key and body; the same key with 9 hours | `201`; the same `201`; `422 IDEMPOTENCY_KEY_REUSED` | One row, one `billing_extra.record` | api |
| TC-BIL-001-03 | Body and post (E2, E3) | A `RENTA` line; a post ended on the 10th | Each field wrong; the rental; the post on the 11th; tomorrow | `400` with each code, `NOT_POST`, `NOT_IN_FORCE`, `OUT_OF_RANGE` | Nothing written | api |
| TC-BIL-001-04 | An emitted period (E4) | The first quincena's pre-invoice `EMITIDA`; the second's `BORRADOR` | An extra on the 10th; one on the 20th | `409 BIL_BILL_EXISTS` with `bill`; `201` | | api |
| TC-BIL-001-05 | Permission and tenancy | A line of company A | As `VENTAS_REV`; as a user of B with `billing.prepare` | `403`; `400` `contractLineId` `REFERENCE_NOT_FOUND` | | api |
| TC-BIL-001-06 | The answer is lost, saved again (E5) | The first `201` never reaches the page | The preparer saves 8 hours twice | The dialog closes on the second | One extra service; both requests carry the same key | e2e |
| TC-BIL-001-07 | The answer is lost, changed and saved again (E5) | The first `201` never reaches the page | Save 8 hours; change to 9; save | The dialog stays and says the first request was saved | One extra service of 8 hours; the same key | e2e |
