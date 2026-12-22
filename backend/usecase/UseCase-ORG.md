# UseCase-ORG

## Module Overview

The company's own data: its profile (legal name, trade name, NIT, fiscal address, DTE email) and its FEL establishments, each branch pointing to one (BR-ORG-002, BR-ORG-003). Backend module `org`, package `org.org`; web area `org`, screen "Empresa" (`/organizacion/empresa`, menu Configuración). The regions and branches are UC-DIM, in the same module.

Written 2026-12-07 (slice 23a, track T7; the user's approval of the list the same day, with its recommendations: the profile readable by any signed-in user, changed with `company.update`, ADMIN only; legal name and NIT on the printed books' header, the CSVs unchanged; a branch with no establishment allowed).

**Provisional** (the list's assumptions, for the user to confirm): the fields of the profile and of an establishment, and the code range 1 to 999, are Draft until checked against INFILE's specification in slice 23e; `docs/domain/guatemala.md` says nothing on a DTE's issuer data. The demo establishments 1 and 2 are synthetic (seeded with stage 5 of the slice, `db/seeds/130_demo_company_profiles.sql`); ASTRA's establishments registered with SAT are unknown (to confirm with the CFO).

Not written yet, with where each belongs:

- The certifier's use of an establishment (a DTE carries its branch's establishment, a sale from a branch with none refused): the INFILE connector, slice 23e. Until then the certifier stays simulated (c-57 a) and no establishment reaches it.
- `org.api` read of the profile or the establishments: with its first caller, the connector (23e).
- Creating a company: the onboarding plan (c-58 b), which fills this profile. The demo companies, the Asociación Solidarista included, are seeds (`db/seeds/README.md`, "The Asociación Solidarista": a demo seed, not a company-creation feature; its members' savings and loans are not designed).
- "IVA %", the rates and the threshold of V136's "Configuración y respaldos": legal parameters (ADR-0012, `tax`). The company's own IVA affiliation and ISR regime (V136's "régimen"): the profile's two fields since the UX audit, UX-28 (BR-ORG-006, UC-ORG-001 and UC-ORG-002 revised, designed 2026-12-21, not built). "Margen objetivo Junta %": slice 18 (T6). The server export of the company's data: slice 23d, UC-ORG-005..007; V231's browser-side "Exportar respaldo" is replaced by it.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `company_profile` | tenant, RLS (owner `org`) | One row per company, unique `tenant_id`: `legal_name` (1 to 200), `trade_name` (optional, 1 to 200), `nit` (digits and an optional final `K`, no leading zero, BR-SUP-007's form), `fiscal_address` (1 to 300), `dte_email` (optional, at most 254), and, since UX-28 (migration `V20261221110000`), `vat_regime` (`GENERAL_12`, `PEQUENO`, `EXENTO`, null) and `isr_regime` (`UTILIDADES`, `OPCIONAL_SIMPLIFICADO`, `EXENTO`, null) with check constraints, standard columns. No row until the first save (UC-ORG-002) |
| `fel_establishment` | tenant, RLS (owner `org`) | `code` (integer 1 to 999, unique in the company, never changed), `name` (1 to 120), `address` (1 to 300), `department` (optional, one of `branch.department`'s 22 codes, `UseCase-DIM.md`, "Entities"), `active`, standard columns. Never deleted |
| `company_export` | tenant, RLS (owner `org`) | One row per export asked for (slice 23d, UC-ORG-005): `job_id` (the `job` of `platform`), `requested_by`, `status` (`PENDING`, `READY`, `FAILED`, `EXPIRED`), and once `READY` the `file_id` on the file store, `sha256`, `size_bytes`, `table_count`, `row_count`, `expires_at` (seven days), `downloaded_count`, standard columns. One `PENDING` per company (a partial unique index). Never deleted; no company data inside. `company_export_guard` keeps the states forward, an expired row without its file and a ready row's file and counts |
| `job` | tenant, RLS (owner `platform`, ADR-0026) | Read by UC-ORG-008: `type`, `status` (`QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`), progress, result, error code and params, the lease. Written by the worker only |
| `branch.establishment_id` | (UC-DIM's `branch`) | Nullable; a composite foreign key `(tenant_id, establishment_id)` to `fel_establishment (tenant_id, id)`, with its index |

`fel_establishment_guard` refuses a change of the id, the tenant or the code, a version that does not go up by one, and a deactivation while an active branch points to the establishment. `branch_establishment_guard` refuses an active branch on an inactive establishment, whether the pointer is set or the branch is reactivated.

**Locks.** Setting a branch's establishment, or reactivating a branch that has one, takes the establishment `FOR SHARE`; a deactivation takes it `FOR NO KEY UPDATE` and then counts its active branches. The foreign key's `KEY SHARE` does not conflict with a deactivation, so the explicit lock is needed. The application takes the same locks first, then the database's guards check again under them.

**Counts:** none stored. A company has a handful of establishments and tens of branches; an establishment's active branches are counted under its lock through `branch_establishment_idx`.

## Actors

| Actor | Description |
|---|---|
| Signed-in user | Any session of the company: reads the profile, for prints and the branch picker |
| Administrator | A user whose profile grants `company.update` (`ADMIN` in the seeds) |

---

## Use Cases by Actor

### Signed-in user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ORG-001 | Get the company profile and its establishments | `GET /api/v1/company` | any session | BR-ORG-002, BR-ORG-003, BR-ORG-006 |
| UC-ORG-008 | Follow a background job | `GET /api/v1/jobs/{id}` | any session (the job's creator) | BR-ORG-004 |

### Administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ORG-002 | Change the company profile | `PATCH /api/v1/company` | `company.update` | BR-ORG-002, BR-ORG-006, BR-APR-005 |
| UC-ORG-003 | Add an FEL establishment | `POST /api/v1/company/establishments` | `company.update` | BR-ORG-003, BR-APR-005 |
| UC-ORG-004 | Change an establishment | `PATCH /api/v1/company/establishments/{id}` | `company.update` | BR-ORG-003, BR-APR-005 |
| UC-ORG-005 | Ask for the company's data | `POST /api/v1/company/exports` | `company.export` | BR-ORG-004, BR-ORG-005, BR-APR-005 |
| UC-ORG-006 | List the company's exports | `GET /api/v1/company/exports` | `company.export` | BR-ORG-004, BR-APR-005 |
| UC-ORG-007 | Download an export | `POST /api/v1/company/exports/{id}/download` | `company.export` | BR-ORG-004, BR-ORG-005, BR-APR-005 |

---

## Use Cases

The endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request"; their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are not described again.

- [UC-ORG-001: Get the company profile and its establishments](ORG/UC-ORG-001.md)

- [UC-ORG-002: Change the company profile](ORG/UC-ORG-002.md)

- [UC-ORG-003: Add an FEL establishment](ORG/UC-ORG-003.md)

- [UC-ORG-004: Change an establishment](ORG/UC-ORG-004.md)

- [UC-ORG-005: Ask for the company's data](ORG/UC-ORG-005.md)

- [UC-ORG-006: List the company's exports](ORG/UC-ORG-006.md)

- [UC-ORG-007: Download an export](ORG/UC-ORG-007.md)

- [UC-ORG-008: Follow a background job](ORG/UC-ORG-008.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-ORG-001 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) Revision UX-28 (the IVA affiliation and ISR regime on the profile, BR-ORG-006): backend built 2026-12-21 (`V20261221110000__org_company_regimes`, `CompanyApiTest` TC-ORG-001-06; web adoption pending). Final pass 2026-12-22 (track `ux-final-adopt`): web: the "Régimen fiscal" card. |
| UC-ORG-002 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) Revision UX-28 (the IVA affiliation and ISR regime on the profile, BR-ORG-006): backend built 2026-12-21 (`V20261221110000__org_company_regimes`, `CompanyApiTest` TC-ORG-001-06; web adoption pending). Final pass 2026-12-22 (track `ux-final-adopt`): web: the "Régimen fiscal" card saves through this endpoint. |
| UC-ORG-003 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |
| UC-ORG-004 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |
| UC-ORG-005 | Implemented (backend 2026-12-11, slice 23d; the web the same day). Not measured: the export of a company at production volume (each table streams with a fetch size, so memory does not grow with the company; its time is unmeasured) |
| UC-ORG-006 | Implemented (backend 2026-12-11, slice 23d; the web the same day) |
| UC-ORG-007 | Implemented (backend 2026-12-11, slice 23d; the web the same day) |
| UC-ORG-008 | Implemented (backend 2026-12-11, slice 23d; the web the same day) |

Web (stage 2): "Empresa" in the area `org` (`/organizacion/empresa`, menu Configuración, entry `company` behind `company.update`), the establishment dialog, and the branch dialog's picker "Establecimiento FEL" (UC-DIM-003, TC-DIM-003-15). Decision 4: the printed heading of the books and statements (`reporting`'s `bba-report-header`) names the company by its legal name and NIT, read from UC-ORG-001 when the user prints, and by its name in the system while the profile was never saved or cannot be read; the CSVs do not change, and the other printed screens (`bba-print-header` of `ui`: stock, payables, receivables, reconciliation) keep the name in the system.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-ORG-002..007 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-ORG-001..008 |
| `CSRF_TOKEN_INVALID` | 403 | UC-ORG-002..005, UC-ORG-007 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-ORG-003, UC-ORG-005 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-ORG-003, UC-ORG-005 |
| `ORG_ESTABLISHMENT_CODE_TAKEN` | 409 | UC-ORG-003 |
| `ORG_ESTABLISHMENT_IN_USE` | 409 | UC-ORG-004 |
| `ORG_EXPORT_EXPIRED` | 410 | UC-ORG-007 |
| `ORG_EXPORT_NOT_READY` | 409 | UC-ORG-007 |
| `ORG_EXPORT_RUNNING` | 409 | UC-ORG-005 |
| `QUERY_PARAM_INVALID` | 400 | UC-ORG-001, UC-ORG-006 |
| `RESOURCE_NOT_FOUND` | 404 | UC-ORG-004, UC-ORG-007, UC-ORG-008 |
| `SORT_FIELD_INVALID` | 400 | UC-ORG-006 |
| `SERVICE_UNAVAILABLE` | 503 | UC-ORG-004 |
| `VALIDATION_FAILED` | 400 | UC-ORG-002..004 |
| `VERSION_CONFLICT` | 412 | UC-ORG-002, UC-ORG-004 |
| `VERSION_REQUIRED` | 428 | UC-ORG-002, UC-ORG-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| any session | UC-ORG-001 (each establishment's branches only with `dimension.read`) | every profile |
| `company.update` | UC-ORG-002, UC-ORG-003, UC-ORG-004 | `ADMIN` |
| `company.export` | UC-ORG-005, UC-ORG-006, UC-ORG-007 | `ADMIN` |
| any session | UC-ORG-008 (the job's creator only) | every profile |

Audit actions written by this module's package `org.org`: `company.update` (entity type `company_profile`), `establishment.create`, `establishment.update` (entity type `fel_establishment`), all INFO; and, package `org.export` (slice 23d), `company_export.request` and `company_export.download` (entity type `company_export`), both CRITICAL. A branch's pointer travels in UC-DIM-003's `dimension.update` as `establishmentId`.
