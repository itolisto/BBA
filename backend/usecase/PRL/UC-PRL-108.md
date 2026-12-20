### UC-PRL-108: Download a suspension's proof

**Goal:** Anyone who reads payroll opens the proof of an IGSS suspension.

**Description:** V338 HR-1 stage 2 (designed 2026-12-19; BR-PRL-073, ADR-0019). The proof is kept with its movement, a withdrawn one included (it is never deleted). The answer is a short-lived presigned `GET` (`{ url, expiresAt }`, 15 minutes, `API_CONVENTIONS.md`, section 10), issued after the permission check; a PDF's link signs `response-content-disposition=attachment`, an image's does not (as UC-SUP-020). Read the movement again for a fresh link.

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Ver respaldo" on a suspension's row or detail |

**Preconditions:** Permission `payroll.read`; the movement is a `SUSPENSION` that holds a proof.

**Postconditions (Success):** None (a read; a link is signed).

**Entities:** `payroll_personnel_movement`, `stored_file`.

**Rules:** BR-PRL-073

**Prototype:** V338's proof of a suspension (ASTRA338 L37365-37373).

**Counts:** none.

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-1 stage 2); the authorisation with the run (UC-PRL-022) and the finality of an authorised movement in stage 3; web built 2026-12-20 (stage 5): "Descargar constancia" in the detail opens the short-lived link in a new tab (e2e TC-PRL-103-07). `com.bbacore.payroll.prl.hr`: `MovementController.proof`, `SuspensionService.proof`; `SuspensionApiTest` TC-PRL-108-01, -02. The file's id is read from the stored key's last segment; the answer carries `mime`, not `contentType`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/movements/{id}/proof` |
| 2 | System | Checks `payroll.read`; finds the movement of the company; checks it holds a proof |
| 3 | System | Signs the link through `FileStorage.downloadLinks` and answers `200` with `{ url, expiresAt }` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an id that is not a UUID, not a movement of the company (another tenant's included), a movement that is not a suspension, a draft (it holds no proof) |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/movements/{id}/proof`: synchronous.

```json
{ "url": "https://…", "expiresAt": "2026-12-19T16:15:00Z", "name": "constancia-igss-55.pdf", "mime": "application/pdf", "size": 182044 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-108-01 | Download the proof | A `REGISTRADA` suspension with a PDF; a withdrawn one with a PNG | `GET` each as a holder of `payroll.read` | `200` | A link that reads back the stored bytes; the PDF's signs `response-content-disposition=attachment`, the PNG's does not; the withdrawn one still answers | api |
| TC-PRL-108-02 | Refusals | A Baja; a suspension draft; a suspension of company B; a user with no payroll permission | `GET` each; a text id | `404`, `404`, `404`; `403`; `404` | `RESOURCE_NOT_FOUND`; `params.permission` `payroll.read` | api |
