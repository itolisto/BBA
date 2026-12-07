# UseCase-ORG

## Module Overview

The company's own data: its profile (legal name, trade name, NIT, fiscal address, DTE email) and its FEL establishments, each branch pointing to one (BR-ORG-002, BR-ORG-003). Backend module `org`, package `org.org`; web area `org`, screen "Empresa" (`/organizacion/empresa`, menu Configuración). The regions and branches are UC-DIM, in the same module.

Written 2026-12-07 (slice 23a, track T7; the user's approval of the list the same day, with its recommendations: the profile readable by any signed-in user, changed with `company.update`, ADMIN only; legal name and NIT on the printed books' header, the CSVs unchanged; a branch with no establishment allowed).

**Provisional** (the list's assumptions, for the user to confirm): the fields of the profile and of an establishment, and the code range 1 to 999, are Draft until checked against INFILE's specification in slice 23e; `docs/domain/guatemala.md` says nothing on a DTE's issuer data. The demo establishments 1 and 2 are synthetic (seeded with stage 5 of the slice, `db/seeds/130_demo_company_profiles.sql`); ASTRA's establishments registered with SAT are unknown (to confirm with the CFO).

Not written yet, with where each belongs:

- The certifier's use of an establishment (a DTE carries its branch's establishment, a sale from a branch with none refused): the INFILE connector, slice 23e. Until then the certifier stays simulated (c-57 a) and no establishment reaches it.
- `org.api` read of the profile or the establishments: with its first caller, the connector (23e).
- Creating a company: the onboarding plan (c-58 b), which fills this profile. The demo companies, the Asociación Solidarista included, are seeds (`db/seeds/README.md`, "The Asociación Solidarista": a demo seed, not a company-creation feature; its members' savings and loans are not designed).
- "IVA %", the ISR regime, the rates and the threshold of V136's "Configuración y respaldos": legal parameters (ADR-0012, `tax`). "Margen objetivo Junta %": slice 18 (T6). Backups: slice 23d.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `company_profile` | tenant, RLS (owner `org`) | One row per company, unique `tenant_id`: `legal_name` (1 to 200), `trade_name` (optional, 1 to 200), `nit` (digits and an optional final `K`, no leading zero, BR-SUP-007's form), `fiscal_address` (1 to 300), `dte_email` (optional, at most 254), standard columns. No row until the first save (UC-ORG-002) |
| `fel_establishment` | tenant, RLS (owner `org`) | `code` (integer 1 to 999, unique in the company, never changed), `name` (1 to 120), `address` (1 to 300), `department` (optional, one of `branch.department`'s 22 codes, `UseCase-DIM.md`, "Entities"), `active`, standard columns. Never deleted |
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
| UC-ORG-001 | Get the company profile and its establishments | `GET /api/v1/company` | any session | BR-ORG-002, BR-ORG-003 |

### Administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-ORG-002 | Change the company profile | `PATCH /api/v1/company` | `company.update` | BR-ORG-002, BR-APR-005 |
| UC-ORG-003 | Add an FEL establishment | `POST /api/v1/company/establishments` | `company.update` | BR-ORG-003, BR-APR-005 |
| UC-ORG-004 | Change an establishment | `PATCH /api/v1/company/establishments/{id}` | `company.update` | BR-ORG-003, BR-APR-005 |

---

## Use Cases

All four endpoints run the checks of `UseCase-AUTH.md`, "Every authenticated request"; their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are not described again.

### UC-ORG-001: Get the company profile and its establishments

**Goal:** Anyone in the company reads its legal identity: the printed books' header (decision 4), the branch picker of "Dimensiones" and the screen "Empresa".

**Description:** Answers the profile, or empty fields and `version` 0 while it was never saved, and every establishment, active or not, by code. Each establishment lists the branches that point to it only for a holder of `dimension.read`; otherwise `branches` is `null`.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Empresa", prints a book or statement, or opens the branch dialog of "Dimensiones" |

**Preconditions:** A session (`@AuthenticatedOnly`).

**Postconditions (Success):** none; a read.

**Rules:** BR-ORG-002, BR-ORG-003

**Prototype:** V136 `VISTAS.fel` L3110 (`ENT.fel` L2964) and `VISTAS.configEnt` L3773. Differences: "Prototype parity" in the slice 23a docs (stage 5).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/company` |
| 2 | System | Reads the profile and the establishments under RLS; for a holder of `dimension.read`, the branches of each (code, name, active), by code |
| 3 | System | Answers `200` with `ETag` the profile's version (`"0"` with no row) |
| 4 | Web | "Empresa": the profile's form and the table of establishments (Código, Nombre, Dirección, Departamento, Sucursales, Estado) |

#### Error Flows

**E1: A query parameter** (at Step 2) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The read takes none: `400` with `params.param` |

#### Alternative Flows

**A1: Never saved** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row: every field `null`, `version` 0, `updatedAt` and `updatedBy` `null` |
| 2 | Web | The printed header falls back to the tenant's name |

#### API Endpoint

`GET /api/v1/company`: synchronous, no parameters, no pages (a handful of establishments; their branches tens at most). Establishments by `code`; each one's branches by `code`.

**Sample Response** `200`, `ETag: "2"`

```json
{
  "legalName": "Seguridad Demo, S.A.", "tradeName": "ASTRA Demo", "nit": "1234567K",
  "fiscalAddress": "6a avenida 1-23 zona 4, Guatemala", "dteEmail": "dte@example.test",
  "version": 2, "updatedAt": "2026-12-07T16:00:00Z", "updatedBy": "0193c1a0-0000-7000-8000-000000000200",
  "establishments": [
    { "id": "0193c1b2-0000-7000-8000-000000000e01", "code": 1, "name": "ASTRA Zona 4", "address": "6a avenida 1-23 zona 4",
      "department": "GUA", "active": true, "version": 1,
      "createdAt": "2026-12-07T16:00:00Z", "createdBy": null, "updatedAt": "2026-12-07T16:00:00Z", "updatedBy": null,
      "branches": [ { "id": "0193c1a0-1b00-7a10-8c01-000000000b01", "code": "0101", "name": "ASTRA Zona 12", "active": true } ] }
  ]
}
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-001-01 | "Empresa" on screen | Seeded demo company | The administrator opens "Empresa" | The profile's fields and establishments 1 and 2 with their branches | The auditor reaches no "Empresa" in the menu | e2e |
| TC-ORG-001-02 | Never saved | A new company | `GET /company` | `200`, `ETag: "0"` | Every field `null`, `version` 0, no establishment | api |
| TC-ORG-001-03 | Body, order and branches | A profile, establishments 2 and 1 (one inactive), two branches on 1 | `GET` with `dimension.read`; with no permission at all | Establishments 1, 2; branches of 1 by code | Without `dimension.read`, `branches` is `null` and the rest is the same | api |
| TC-ORG-001-04 | Tenant isolation | Profiles and establishments in A and B | `GET` as a user of B | Only B's profile and establishments | A's codes and names do not show | api |
| TC-ORG-001-05 | A query parameter | none | `GET /company?x=1` | `400 QUERY_PARAM_INVALID` | `params.param` is `x` | api |

### UC-ORG-002: Change the company profile

**Goal:** The administrator records the company's legal name, trade name, NIT, fiscal address and DTE email.

**Description:** A merge patch of the profile. The first save inserts the row (`If-Match: "0"`) and must bring the legal name, the NIT and the fiscal address; later saves send only what changed. The tenant's name (`UseCase-AUTH.md`) never changes here.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Edits "Empresa" and clicks "Guardar" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The profile holds the values, `version` one higher (1 after the first save); an `audit_event` `company.update` (entity type `company_profile`) holds the changed fields before and after.

**Rules:** BR-ORG-002, BR-APR-005

**Prototype:** V136 `VISTAS.fel` L3110 ("NIT emisor", "Correo para DTE"), `VISTAS.configEnt` L3773 ("Nombre de empresa"). Differences: a permission, an audit event, a stale save refused.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Changes fields on "Empresa" and clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/company` with the changed fields and `If-Match` the version it read (the web sends the header itself: the path has no id) |
| 3 | System | Validates the body: `legalName` 1 to 200 characters, `fiscalAddress` 1 to 300, both trimmed, single line and not `null`; `tradeName` at most 200 and `dteEmail` at most 254 with one `@` and a dot after it, both `null` to clear; `nit` a NIT, normalised (BR-SUP-007: digits and K, upper case, without punctuation or leading zeros) |
| 4 | System | Locks the profile's row (`FOR UPDATE`) and checks the version (0 with no row) |
| 5 | System | In one transaction: inserts the row (no row) or updates it where the version matches, raising the version, and inserts the `audit_event` `company.update` |
| 6 | System | Answers `200` with the profile (as UC-ORG-001) and the new `ETag` |
| 7 | Web | Shows "Datos de la empresa guardados" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update` |
| 2 | Web | The menu offers "Empresa" only with it; its address opens the no-access page without it |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A blank or `null` `legalName`, `fiscalAddress` or `nit` gives `REQUIRED`; over-long text `TOO_LONG` with `max`; a control character or a line break, or an email without its shape, `INVALID_FORMAT`; any other field `UNKNOWN_FIELD`. Every error in one answer |

**E3: Not a NIT** (at Step 3) `VALIDATION_FAILED` (BR-ORG-002, BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A letter other than a final K, or fewer than 2 or more than 13 characters left: `INVALID_FORMAT` on `nit` |

**E4: The first save without its required fields** (at Step 4) [api] `VALIDATION_FAILED` (BR-ORG-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row yet and the body lacks `legalName`, `nit` or `fiscalAddress`: `REQUIRED` on each missing one; nothing is written |

**E5: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version sent is not the stored one (0 with no row). Two first saves at once: the second waits on the unique tenant key, inserts nothing and answers `412` too. `params.current` holds the version |
| 2 | Web | Says someone else changed the profile, reads it again for its version and keeps the form's values for the user to review and save again |

**E6: Missing or malformed `If-Match`** (at Step 2) [api] `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Missing: `428`. Not a quoted number: `400` with `INVALID_FORMAT` on `If-Match` |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body repeats the stored values (or is `{}` on a saved profile): `200` with the profile as it is, the same version, no audit event. The version is still checked |

#### API Endpoint

`PATCH /api/v1/company`: synchronous, JSON merge patch. **`If-Match` required** (`"0"` before the first save). `Idempotency-Key` not used (guarded by the version).

**Sample Request** `If-Match: "1"`

```json
{ "tradeName": "ASTRA Demo", "dteEmail": "dte@example.test" }
```

**Sample Response** `200`, `ETag: "2"`: the profile as in UC-ORG-001.

**Error codes:** `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-002-01 | Save on screen | The administrator on "Empresa" | Change the trade name, "Guardar" | Notice; the field keeps the value after a reload | | e2e |
| TC-ORG-002-02 | First save, then a change | A new company | `PATCH` with `If-Match: "0"` and the three required fields; then `If-Match: "1"` with the trade name | `200`, `ETag: "1"`, then `"2"` | The row holds the values; `updatedBy` the caller; the tenant's name unchanged | api |
| TC-ORG-002-03 | Audit event | A saved profile | Change the NIT | `200` | One `audit_event` `company.update`, entity type `company_profile`, `before` and `after` holding `nit` only | api |
| TC-ORG-002-04 | NIT normalised and refused | none | `"nit": "001234567-k"`; `"nit": "12A4"`; `"nit": "1"` | `1234567K` stored; `400` twice | `INVALID_FORMAT` on `nit` | api |
| TC-ORG-002-05 | Invalid body and the first save's required fields | A new company | `{ "legalName": "Demo" }` with `"0"`; a name of 201 characters; `"dteEmail": "sin-arroba"`; `"active": true` | `400 VALIDATION_FAILED` | `REQUIRED` on `nit` and `fiscalAddress`; `TOO_LONG`; `INVALID_FORMAT`; `UNKNOWN_FIELD`; nothing written | api |
| TC-ORG-002-06 | Stale `If-Match` gives 412 | A profile at version 2 | `If-Match: "1"`; a new company with `If-Match: "1"`; two first saves at once | `412 VERSION_CONFLICT` | `params.current` 2, then 0; of the two first saves one wins and the other answers `412`; no audit event for a refusal | api |
| TC-ORG-002-07 | Missing `If-Match` | none | No header | `428 VERSION_REQUIRED` | | api |
| TC-ORG-002-08 | Nothing changes | A profile at version 1 | The stored trade name again | `200`, `version` 1 | No audit event | api |
| TC-ORG-002-09 | No permission | A user with no permission | `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-002-10 | Tenant isolation | Profiles in A and B | Save B's | `200` | A's row unchanged | api |
| TC-ORG-002-11 | The database keeps the row | A saved profile | As the owner role: a second row for the tenant; a NIT with a leading zero; the tenant changed | Each refused | BR-ORG-002 holds without the application | api |

### UC-ORG-003: Add an FEL establishment

**Goal:** The administrator records a place of business the company registered with SAT.

**Description:** Creates an active establishment with its code, name, address and, optionally, its department. The code never changes afterwards (BR-ORG-003).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Nuevo establecimiento" on "Empresa", fills the dialog and clicks "Crear" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The establishment exists, active, `version` 1; an `audit_event` `establishment.create` (entity type `fel_establishment`) holds its fields in `after`; the idempotency record is stored.

**Rules:** BR-ORG-003, BR-APR-005

**Prototype:** V136 `VISTAS.fel` L3110 (a single "Establecimiento" field). Differences: a list, a permission, an audit event.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens the dialog: the code proposed (the largest plus one), the name, the address and the department |
| 2 | Web | Sends `POST /api/v1/company/establishments` with an `Idempotency-Key` kept for the dialog |
| 3 | System | Validates the body: `code` an integer 1 to 999; `name` 1 to 120 and `address` 1 to 300, trimmed, single line; `department` one of the 22 codes, optional |
| 4 | System | In one transaction: inserts the establishment (the unique code refuses a code in use) and the `audit_event` `establishment.create`; stores the idempotency record |
| 5 | System | Answers `201` with `Location: /api/v1/company/establishments/{id}`, `ETag: "1"` and the establishment (as an item of UC-ORG-001, `branches` as there) |
| 6 | Web | Shows "Establecimiento 3 creado" and the new row |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; a code that is not an integer `INVALID_FORMAT`, one outside 1 to 999 `OUT_OF_RANGE` with `min` and `max`; over-long text `TOO_LONG`; a control character or an unknown department `INVALID_FORMAT`; `active` or any other field `UNKNOWN_FIELD` |

**E3: Code in use** (at Step 4) `ORG_ESTABLISHMENT_CODE_TAKEN` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another establishment of the company has the code, active or not: `409` with `params.code`; nothing is written |
| 2 | Web | Shows the error on the code field |

**E4: Idempotency key missing or reused** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As in `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body answers the first `201` again and writes nothing |

#### API Endpoint

`POST /api/v1/company/establishments`: synchronous. **`Idempotency-Key` required.** No `If-Match`.

**Sample Request**

```json
{ "code": 3, "name": "ASTRA Quetzaltenango", "address": "4a calle 10-20 zona 1, Quetzaltenango", "department": "QUE" }
```

**Error codes:** `ORG_ESTABLISHMENT_CODE_TAKEN` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-003-01 | Add on screen | The administrator on "Empresa" | "Nuevo establecimiento", the code proposed, name and address, "Crear" | Notice and the new row | | e2e |
| TC-ORG-003-02 | Create | none | A valid body | `201`, `Location`, `ETag: "1"` | `active` true, `branches` empty for `dimension.read`; `createdBy` the caller | api |
| TC-ORG-003-03 | Audit event | none | Create establishment 3 | `201` | One `audit_event` `establishment.create`, entity type `fel_establishment`, `after` holding `code`, `name`, `address`, `department` | api |
| TC-ORG-003-04 | Code in use | Establishment 1, inactive | Create code 1 | `409 ORG_ESTABLISHMENT_CODE_TAKEN` | `params.code` is 1; nothing written | api |
| TC-ORG-003-05 | Invalid body | none | Code 0; code 1000; code `"1"`; no name; an unknown department; `active: false` | `400 VALIDATION_FAILED` | `OUT_OF_RANGE` twice, `INVALID_FORMAT`, `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD` | api |
| TC-ORG-003-06 | Replayed and missing key | none | The same request twice with one key; no key | The same `201` twice; `400` | One establishment, one audit event | api |
| TC-ORG-003-07 | No permission | A user with `dimension.read` only | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-003-08 | Tenant isolation | Establishment 1 in A | Create code 1 in B | `201` | Codes are unique per company; A's unchanged | api |

### UC-ORG-004: Change an establishment

**Goal:** The administrator corrects an establishment's name, address or department, or makes it inactive or active again.

**Description:** A merge patch of `name`, `address`, `department` and `active`. The code never changes. An establishment an active branch points to cannot be made inactive: the branches are moved to another first, or made inactive (BR-ORG-003).

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Edits a row of "Establecimientos" and clicks "Guardar", or clicks "Inactivar" / "Reactivar" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The establishment changed, `version` one higher; an `audit_event` `establishment.update` holds `code` and the changed fields before and after.

**Rules:** BR-ORG-003, BR-APR-005

**Prototype:** none (V136 has a single establishment field).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Edits the row (the code read only) or clicks "Inactivar" (with a confirmation) or "Reactivar" |
| 2 | Web | Sends `PATCH /api/v1/company/establishments/{id}` with the changed fields and `If-Match` |
| 3 | System | Validates the body as UC-ORG-003 step 3, plus `active` a boolean; `code` gives `UNKNOWN_FIELD` |
| 4 | System | Locks the establishment `FOR NO KEY UPDATE` and checks the version; a deactivation then counts its active branches (E3) |
| 5 | System | In one transaction: updates the row, raising the version, and inserts the `audit_event` `establishment.update` |
| 6 | System | Answers `200` with the establishment and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update`, whether or not the id exists |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-ORG-003 E2; `code` gives `UNKNOWN_FIELD`; `name`, `address` or `active` `null` gives `REQUIRED`; `department` `null` clears it |

**E3: In use by an active branch** (at Step 4) `ORG_ESTABLISHMENT_IN_USE` (BR-ORG-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation while active branches point to it: `409` with `params.branches` (their number); nothing changes. A branch's pointer set at the same moment waits for the lock, then is refused (UC-DIM-003 E9), or the deactivation waits for it, then counts it |
| 2 | Web | Says which branches use it and that they must point elsewhere first |

**E4: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` |

**E5: Not found, missing `If-Match`** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another company's, or not a UUID: `404`. No `If-Match`: `428` |

**E6: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Past the lock timeout behind a branch's change: `503` with `Retry-After: 1`; nothing changes |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{}` or the stored values: `200`, the same version, no audit event; the version still checked |

#### API Endpoint

`PATCH /api/v1/company/establishments/{id}`: synchronous, JSON merge patch. **`If-Match` required.** No `Idempotency-Key`.

**Sample Request** `If-Match: "1"`

```json
{ "active": false }
```

**Error codes:** `ORG_ESTABLISHMENT_IN_USE` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-004-01 | Edit and inactivate on screen | Establishment 2 with no branch | Rename it, save; "Inactivar", confirm; "Reactivar" | Notices; the row follows | The code is read only in the dialog | e2e |
| TC-ORG-004-02 | Partial update and audit | Establishment at version 1 | `{ "address": "Nueva dirección" }` | `200`, `ETag: "2"` | One `audit_event` `establishment.update` with `code` and `address` before and after; name unchanged | api |
| TC-ORG-004-03 | In use by an active branch | Establishment 1 with an active and an inactive branch | `{ "active": false }` | `409 ORG_ESTABLISHMENT_IN_USE` | `params.branches` is 1; once the branch points elsewhere, the same request succeeds | api |
| TC-ORG-004-04 | A deactivation races a pointer change | Establishment 2 active, no branch; a branch's `PATCH` to it holds the establishment shared, uncommitted | `{ "active": false }`, then let the branch commit | The deactivation waits, then `409 ORG_ESTABLISHMENT_IN_USE` | The branch points to an active establishment | api |
| TC-ORG-004-05 | The code refused | An establishment | `{ "code": 5 }`; as the owner role, an `UPDATE` of the code | `400` with `UNKNOWN_FIELD` on `code`; the database refuses | | api |
| TC-ORG-004-06 | Stale and missing `If-Match` | Version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT`; `428 VERSION_REQUIRED` | Row unchanged; no audit event | api |
| TC-ORG-004-07 | Not found and tenant isolation | An establishment of A | `PATCH` as a user of B; a random id | `404 RESOURCE_NOT_FOUND` | A's row unchanged | api |
| TC-ORG-004-08 | No permission | A user with `dimension.read` only | `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-004-09 | Nothing changes and invalid body | Version 1 | `{}`; `{ "active": "no", "name": null }` | `200` version 1, no event; `400` | `INVALID_FORMAT` on `active`, `REQUIRED` on `name` | api |
| TC-ORG-004-10 | The database's guards | Establishment 1 with an active branch; establishment 2 inactive | As the owner role: deactivate 1; point an active branch to 2; reactivate an inactive branch on 2 | Each refused | BR-ORG-003 holds without the application | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-ORG-001 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |
| UC-ORG-002 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |
| UC-ORG-003 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |
| UC-ORG-004 | Implemented (backend and web; backend 2026-12-07, slice 23a stage 1; web the same day, stage 2) |

Web (stage 2): "Empresa" in the area `org` (`/organizacion/empresa`, menu Configuración, entry `company` behind `company.update`), the establishment dialog, and the branch dialog's picker "Establecimiento FEL" (UC-DIM-003, TC-DIM-003-15). Decision 4: the printed heading of the books and statements (`reporting`'s `bba-report-header`) names the company by its legal name and NIT, read from UC-ORG-001 when the user prints, and by its name in the system while the profile was never saved or cannot be read; the CSVs do not change, and the other printed screens (`bba-print-header` of `ui`: stock, payables, receivables, reconciliation) keep the name in the system.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-ORG-002..004 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-ORG-001..004 |
| `CSRF_TOKEN_INVALID` | 403 | UC-ORG-002..004 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-ORG-003 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-ORG-003 |
| `ORG_ESTABLISHMENT_CODE_TAKEN` | 409 | UC-ORG-003 |
| `ORG_ESTABLISHMENT_IN_USE` | 409 | UC-ORG-004 |
| `QUERY_PARAM_INVALID` | 400 | UC-ORG-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-ORG-004 |
| `SERVICE_UNAVAILABLE` | 503 | UC-ORG-004 |
| `VALIDATION_FAILED` | 400 | UC-ORG-002..004 |
| `VERSION_CONFLICT` | 412 | UC-ORG-002, UC-ORG-004 |
| `VERSION_REQUIRED` | 428 | UC-ORG-002, UC-ORG-004 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| any session | UC-ORG-001 (each establishment's branches only with `dimension.read`) | every profile |
| `company.update` | UC-ORG-002, UC-ORG-003, UC-ORG-004 | `ADMIN` |

Audit actions written by this module's package `org.org`: `company.update` (entity type `company_profile`), `establishment.create`, `establishment.update` (entity type `fel_establishment`), all INFO. A branch's pointer travels in UC-DIM-003's `dimension.update` as `establishmentId`.
