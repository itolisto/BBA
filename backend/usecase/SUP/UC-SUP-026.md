### UC-SUP-026: Request an authorised third party

**Goal:** The purchasing assistant records a person a supplier authorises to collect its cheques, and sends it for approval.

**Description:** Creates the third party `PENDIENTE_APROBACION` with the next `TE` number and opens its `THIRD_PARTY` round (one step, ADR-0017 amendment 9, Proposed), with the requester as submitter. The proof is attached next (UC-SUP-027, UC-SUP-028), before anyone may approve it. The supplier may be in any status but RECHAZADO (approval needs it ACTIVO). Its data never changes afterwards: a correction is a new request, and the wrong one is rejected (BR-SUP-021). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo tercero" on "Terceros autorizados" |

**Preconditions:** Permissions `supplier.read` and `supplier.create`.

**Postconditions (Success):** A party `PENDIENTE_APROBACION` with its number; its round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `third_party.request` with the number, the supplier's code, the name and the DPI's last four digits.

**Rules:** BR-SUP-021, BR-NUM-002, BR-APR-001, BR-APR-005

**Prototype:** V231 `form` L27177, `create` L27178, its log `TERCERO_ALTA_SOLICITADA`. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills "Nombre completo", "DPI", "Teléfono", "Correo", "Proveedor responsable" and the proof's file; "Enviar a aprobación" |
| 2 | Web | Sends `POST /api/v1/third-parties` with an `Idempotency-Key`, then uploads and attaches the proof (UC-SUP-027, UC-SUP-028) |
| 3 | System | Validates the body; locks the supplier `FOR SHARE` (it exists, not RECHAZADO); checks the DPI is not taken by a party that is not RECHAZADO |
| 4 | System | Takes the next `TE` number for today's year in Guatemala; opens the round (`Approvals.submit`); inserts the party; writes the audit event |
| 5 | System | Answers `201` with the party, `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`supplierId`, `name`, `dpi`); `INVALID_FORMAT` (`dpi` not 13 digits once spaces and dashes are removed, `email`, `supplierId`); `TOO_LONG`; `UNKNOWN_FIELD`; the supplier not found: `REFERENCE_NOT_FOUND` on `supplierId`; RECHAZADO: `REFERENCE_NOT_ALLOWED` |

**E3: DPI already registered** (at Step 3) `SUP_THIRD_PARTY_DPI_DUPLICATE` (BR-SUP-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A party of the company that is not RECHAZADO has the DPI: `409` with `params.number` (the other party's number). Two requests at once: the partial unique index refuses the second the same way. No number is taken |
| 2 | Web | "Ya existe un tercero con ese DPI ({number}). Revise el maestro antes de solicitar otro." |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E5 |

#### Alternative Flows

**A1: The proof fails to upload** (after Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The party stays pending without a proof; its page offers "Adjuntar prueba" to its requester; nobody can approve it until then (UC-SUP-029 E4) |

#### API Endpoint

`POST /api/v1/third-parties`: synchronous. **`Idempotency-Key` required** (a number is taken). Body `{ "supplierId", "name", "dpi", "phone"?, "email"? }`; `dpi` stored as its 13 digits, `phone` up to 30, `email` up to 254.

**Sample Response** `201`, `Location: /api/v1/third-parties/{id}`, `ETag: "1"`: the party `TE-2026-000001`, `PENDIENTE_APROBACION`, `proof` null.

**Error codes:** `VALIDATION_FAILED` (400), `SUP_THIRD_PARTY_DPI_DUPLICATE` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-026-01 | Requested | An active supplier | Name, DPI `2345 67890 1234`, phone | `201`, `ETag: "1"` | `TE-<year>-000001`, `PENDIENTE_APROBACION`, DPI `2345678901234`; round 1 `OPEN` `THIRD_PARTY` with one `SUBMIT`, `step_count` 1; one `audit_event` `third_party.request` with the DPI's last four digits only | api |
| TC-SUP-026-02 | Invalid body and supplier | A rejected supplier | No name; DPI of 12 digits; the rejected supplier; an unknown id | `400` with `REQUIRED`, `INVALID_FORMAT`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND` | No number taken | api |
| TC-SUP-026-03 | The DPI is unique among parties not rejected | A pending party with a DPI; a rejected one with another | The first DPI; the rejected one's DPI | `409 SUP_THIRD_PARTY_DPI_DUPLICATE` with `number`; `201` | | api |
| TC-SUP-026-04 | Replay, permission | none | The same key twice; a user with `supplier.read` only | One party; `403` `supplier.create` | | api |
