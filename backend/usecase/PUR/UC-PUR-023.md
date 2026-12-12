### UC-PUR-023: Change an import file

**Goal:** Correct a file's arrival date, shipment and lines while it is open, and tick a cost rubro reviewed.

**Description:** A holder of `import_file.create` changes the expected arrival, the shipment reference and the rubros ticked "reviewed with no document" (the close's control, slice 16d) of an `ABIERTO` file, merge-patch style. The lines are replaced whole, and only while the file has no DUCA, no live invoice and no attached advance. Cancelling an empty file is UC-PUR-030.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Guardar" on the file |

**Preconditions:** Permission `import_file.create`; the file is `ABIERTO`.

**Postconditions (Success):** The file changed, version up by one; an `audit_event` `import_file.update`.

**Rules:** BR-PUR-015

**Prototype:** none (the prototype edits the file freely).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PATCH /api/v1/import-files/{id}` with `If-Match` |
| 2 | System | Locks the file `FOR NO KEY UPDATE`; checks the version and the status; applies the change by a conditional update; audits; answers `200` with the file |

#### Error Flows

**E1: Wrong status** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: The file already holds a DUCA, a live invoice or an advance** `PUR_IMPORT_NOT_EMPTY`, `409`: the lines are replaced.

**E3: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

**E4: Invalid field** `VALIDATION_FAILED`, `400`.

#### Alternative Flows

none.

#### API Endpoint

`PATCH /api/v1/import-files/{id}`: synchronous, **`If-Match` required**. Body: `eta`, `shipmentRef`, `rubrosReviewed`, `lines`, each optional.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_NOT_EMPTY` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-023-01 | A change, then a refusal | An open file | A `PATCH` of the dates, a rubro ticked and the lines; the lines again once a DUCA holds the file | `200`; `409 PUR_IMPORT_NOT_EMPTY`; `400` for the merchandise ticked; `412` for a stale version | The shipment, the total and the rubro's `reviewed` changed | api |
