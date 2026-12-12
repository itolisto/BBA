### UC-ORG-007: Download an export

**Goal:** The administrator downloads the file of a ready export.

**Description:** Answers a presigned link to the ZIP on the file store, valid fifteen minutes and served as an attachment (ADR-0019). Each request is counted and audited (CRITICAL `company_export.download`), because the file is the company's whole data. After seven days the export is `EXPIRED`, its file released and deleted by the nightly purge (BR-ORG-005).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Descargar" on a ready export |

**Preconditions:** Permission `company.export`; the export is `READY` and within its seven days.

**Postconditions (Success):** `downloaded_count` one higher; an `audit_event` `company_export.download`, CRITICAL.

**Rules:** BR-ORG-004, BR-ORG-005, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/company/exports/{id}/download` |
| 2 | System | Locks the export, checks it is `READY` and not past its expiry |
| 3 | System | Signs the link, raises the counter and inserts the `audit_event` |
| 4 | System | Answers `200` with `{ url, expiresAt }`; the web opens the link |

#### Error Flows

**E1: Unknown or another company's** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` |

**E2: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.export` |

**E3: Past its seven days** (at Step 2) `ORG_EXPORT_EXPIRED` (BR-ORG-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `410`, also for an export already `EXPIRED`; the web offers a new export |

**E4: Not ready** (at Step 2) `ORG_EXPORT_NOT_READY` (BR-ORG-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` for a `PENDING` or `FAILED` export |

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/company/exports/{id}/download`: no body; a `POST` because it counts and audits. Answers `200` `{ url, expiresAt }`.

**Error codes:** `ORG_EXPORT_NOT_READY` (409), `ORG_EXPORT_EXPIRED` (410), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-007-01 | Not ready, unknown, another company's | A `PENDING` export; B's administrator | Download; a random id; B downloads A's | `409 ORG_EXPORT_NOT_READY`; `404`; `404`; after the job `200` | The link is signed | api |
| TC-ORG-007-02 | The seven days | A `READY` export | Six days on, the pass runs; two days more, download; the pass runs; download | `READY` still; `410 ORG_EXPORT_EXPIRED`; `EXPIRED` with no file; `410` | The file's register row is `RELEASED`; the download counter and the audit events as before | api |
