### UC-SUP-025: See an authorised third party

**Goal:** The user reads a third party with its proof and its approval.

**Description:** The third party's page: its data, the responsible supplier, the proof with a 15-minute link (a PDF downloads, an image opens; ADR-0019 as amended), the round with who requested and who approved or rejected it and why, and the inactivation with its reason. Actions by status and permission: "Adjuntar prueba" (its requester, while pending), "Aprobar" and "Rechazar" (another person with `supplier.approve`), "Inactivar" (`supplier.block`, an ACTIVO one). Slice T-SUP; a real case to confirm with the client (UC-SUP-024).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | A row of "Terceros autorizados" |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-021, BR-APR-005

**Prototype:** V231 `row` L27175, `displayProof` L27173. Deliberate differences: rows of "Prototype parity", V231.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/third-parties/{id}` |
| 2 | System | Checks `supplier.read`; reads the party, its supplier, its proof's link and its rounds |
| 3 | System | Answers `200` with the party and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/third-parties/{id}`: synchronous. **The third party's shape:** `id`, `number` (`TE-YYYY-NNNNNN`), `status` (`PENDIENTE_APROBACION`, `ACTIVO`, `RECHAZADO`, `INACTIVO`), `supplier` (`{ id, code, legalName, status }`), `name`, `dpi`, `phone`, `email`, `proof` (`{ contentType, size, download: { url, expiresAt } }` or `null`), `round` (`{ number, status, submittedBy }`), `rounds` (UC-SUP-025 only: the steps with who and when), `rejectReason`, `deactivateReason`, `deactivatedAt`, `deactivatedBy`, and the standard columns.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-025-01 | The page | An approved party with a PDF proof | `GET` | `200`, `ETag` | The proof's link signs the attachment disposition; the round `APPROVED` with its steps and actors' names | api |
| TC-SUP-025-02 | Permission, not found, isolation | A party of tenant A | A user without `supplier.read`; a user of B; `abc` | `403`; `404`; `404` | | api |
