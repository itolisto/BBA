### UC-CLI-016: See a roster batch

**Goal:** The reviewer and the approver see a batch's members and what each waits for.

**Description:** One batch with its counts (UC-CLI-011's item) and its members, each with the step of the batch it waits at (BR-CLI-014), and the batch's read token for the bulk actions (UC-CLI-012, UC-CLI-017, UC-CLI-018).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer, commercial manager |
| Trigger | A batch in the tab "Lotes"; the page after a load (UC-CLI-010) |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-014, BR-APR-005

**Prototype:** V231 `ClientesAR`. Deliberate differences: as UC-CLI-011.

**Counts:** as UC-CLI-011, for one batch; its members (at most 500) through `customer_batch_member_idx`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a batch |
| 2 | Web | Sends `GET /api/v1/customer-batches/{id}` |
| 3 | System | Answers `200` with the batch and its members, `ETag` the token |
| 4 | Web | Shows the tiles (Filas, Por revisar, Por aprobar, Activos, Rechazados) and the members (Código, Código de empleado, Nombre, Documento, Estado, Paso del lote); "Validar lote", "Aprobar lote" and "Rechazar lote" by permission and what waits |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, one that is not a UUID, or another company's (ADR-0004) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/customer-batches/{id}`: UC-CLI-011's item plus `members` in employee code order (then the id): `{ id, code, legalName, idKind, nit, employeeCode, status, version, batchStep }`, where `batchStep` is `VALIDATION` or `APPROVAL` while the member waits at that step of the batch, else `null`. **`ETag`:** the sum of the members' versions, the batch's read token for the `If-Match` of UC-CLI-012, UC-CLI-017 and UC-CLI-018 (a version only rises, so any change to any member changes it).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-016-01 | A batch's members and token | A batch of 3, one member edited in place, one validated alone | `GET /customer-batches/{id}` | `members` by employee code; `batchStep` `VALIDATION`, `null` (the edited one), `APPROVAL` | `ETag` the sum of the versions, changing after another edit | api |
| TC-CLI-016-02 | Permission and not found | A batch | As a user without `customer.read`; another tenant's batch; an id that is not a UUID | `403`; `404`; `404` | | api |
