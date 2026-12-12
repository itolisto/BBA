### UC-ORG-005: Ask for the company's data

**Goal:** The administrator asks for a copy of the company's own data, as a ZIP of CSV files, to keep or to move elsewhere.

**Description:** Slice 23d, ADR-0026 (Accepted, the user, 2026-12-12), decided first under the standing decision of 2026-12-11. The request answers at once with `202` and the export's job; a worker builds the file after the commit (UC-ORG-008 follows it). One export per company at a time (BR-ORG-004). The file holds one CSV per table of the company's data and a `manifest.json` (schema version, date, company, per table the row count and a SHA-256); it never holds credentials, tokens, sessions, mail or job rows, and no other company's rows (BR-ORG-004). The tables are declared by the module that owns them (`ExportPart`); a test fails for a table nobody claimed. Every column is exported as the database stores it: money in integer cents, quantities in thousandths, dates in ISO form, instants in UTC. The file carries suppliers' and the company's bank account numbers, users' emails, the file store's object keys and the audit log in clear, none of these masked (an employee's account number stays out of the file, BR-ORG-004; accepted by the user on 2026-12-12 as intended: it is the company's own backup, for the administrator only, behind `company.export`, every request and download audited, BR-ORG-005; backlog B-016's export part closed).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Exportar datos" on "Configuración y respaldos" |

**Preconditions:** Permission `company.export`; no export of the company is `PENDING`.

**Postconditions (Success):** A `company_export` row `PENDING` and its job `QUEUED`; an `audit_event` `company_export.request`, CRITICAL. After the job: the row `READY` with the file on the file store (purpose `company-export`, ADR-0019 amendment 3), its size, SHA-256, table and row counts, and an expiry seven days on (BR-ORG-005).

**Rules:** BR-ORG-004, BR-ORG-005, BR-APR-005

**Prototype:** V231's "Configuración y respaldos" has a local "Exportar respaldo" of the browser's data; the server export replaces it.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Exportar datos" and confirms |
| 2 | Web | Sends `POST /api/v1/company/exports` with an `Idempotency-Key` |
| 3 | System | Checks the permission and that no export of the company is `PENDING` (E2) |
| 4 | System | In one transaction: enqueues the job, inserts the `company_export` row and the `audit_event` |
| 5 | System | After the commit the worker takes the job (UC-ORG-008): reads every table in one REPEATABLE READ read-only snapshot bound to the company, writes the ZIP, stores it and marks the row `READY` |
| 6 | System | Answers `202` with `Location: /api/v1/jobs/{jobId}` and the export |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.export` |

**E2: One export is already being prepared** (at Step 3) `ORG_EXPORT_RUNNING` (BR-ORG-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`; nothing is written. Two requests at once: the partial unique index lets one in and the other gets the same answer |

**E3: The export fails** (at Step 5) (BR-ORG-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The row becomes `FAILED` (which frees the company to ask again) and the job `FAILED` with its error code; nothing is stored |

#### Alternative Flows

**A1: The application stops while the job runs** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The job's lease runs out (ten minutes without progress); the recovery pass (at start-up and every five minutes) takes it again and builds the file from the start |

#### API Endpoint

`POST /api/v1/company/exports`: no body. **`Idempotency-Key` required**; a replay answers the same `202`. Answers `202` with `Location: /api/v1/jobs/{jobId}` and `{ id, jobId, status, requestedBy, createdAt, expiresAt, sizeBytes, tableCount, rowCount, sha256, downloadedCount, progressDone, progressTotal }`.

**Error codes:** `ORG_EXPORT_RUNNING` (409), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-005-01 | The request, the job, the file | Companies A and B, each with a branch | A's administrator requests; the worker runs; downloads | `202` and `Location`; the job `SUCCEEDED`; the export `READY`; a link to a ZIP | The ZIP holds `manifest.json` and `branch.csv` with A's branch; no file holds B's id or branch; no `auth_*`, `job`, `outgoing_email` or `co_signature` file; no column named like a secret; one CRITICAL `company_export.request` and one `company_export.download` | api |
| TC-ORG-005-02 | One at a time, and the permission | An export `PENDING` | A second request; a user with `company.update` only; a request after the first ran | `409 ORG_EXPORT_RUNNING`; `403`; `202` | Nothing written by the refused ones | api |
| TC-ORG-005-03 | The database's guards | A `READY` export and a `PENDING` one | As the owner role: delete; change the requester; change a counter without the version; change a ready export's counts; go back to `PENDING`; truncate; expire it holding its file; make it `READY` with no file; a bad SHA-256; change a failed one | Each refused | The guard's own text or the check's name; the second `PENDING` row refused by the unique index | api |
| TC-ORG-005-04 | The schema is covered | The live schema | Every table with `tenant_id` against the `ExportPart`s | None unclaimed, none claimed that is not a tenant table | The failure names the tables | architecture |
| TC-ORG-005-05 | A whole export of two companies | Two companies with a branch each | The engine writes the first | One CSV per exported table plus the manifest; progress ends complete | No file holds the other company's id or names; every CSV header has `tenant_id` and no secret-like column; a branch named `=HYPERLINK(...)` is written with an apostrophe in front and no cell starts with an unneutralised formula; the manifest has its `csv` note | architecture |
| TC-ORG-005-07 | A retry lets go of an earlier attempt's file | A `PENDING` export and an `ATTACHED` file of its purpose and owner that the row does not name (a crashed attempt's) | The recovery pass runs the job | The orphan file is `RELEASED`; the export is `READY` on another file; exactly one attached file is left for it | | api |
| TC-ORG-005-08 | An export whose job failed without saying so | A `PENDING` export whose job is `FAILED` (the handler died before it could mark the row) | A new request; the recovery pass; a new request | `409 ORG_EXPORT_RUNNING`; the first export becomes `FAILED`; `202` | | api |
| TC-ORG-005-06 | The administrator exports on screen | Signed in as the administrator | "Exportar datos" on "Configuración y respaldos"; wait; "Descargar" | The row goes from "En preparación" to "Listo"; the download starts | The button is disabled while one is preparing | e2e |
