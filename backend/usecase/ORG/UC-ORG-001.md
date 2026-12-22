### UC-ORG-001: Get the company profile and its establishments

**Goal:** Anyone in the company reads its legal identity: the printed books' header (decision 4), the branch picker of "Dimensiones" and the screen "Empresa".

**Description:** Answers the profile, or empty fields and `version` 0 while it was never saved, and every establishment, active or not, by code. Each establishment lists the branches that point to it only for a holder of `dimension.read`; otherwise `branches` is `null`.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Empresa", prints a book or statement, or opens the branch dialog of "Dimensiones" |

**Preconditions:** A session (`@AuthenticatedOnly`).

**Postconditions (Success):** none; a read.

**Rules:** BR-ORG-002, BR-ORG-003, BR-ORG-006

**Revision UX-28 (designed 2026-12-21; the user's decision UX-28; BR-ORG-006; backend built 2026-12-21, web adoption pending; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** the answer also carries `vatRegime` (`GENERAL_12`, `PEQUENO`, `EXENTO` or `null`) and `isrRegime` (`UTILIDADES`, `OPCIONAL_SIMPLIFICADO`, `EXENTO` or `null`), both `null` until set (UC-ORG-002). "Empresa" shows them in a card "Régimen fiscal" with an ⓘ saying that the company's status is declared here and that no calculation reads it yet. Any session reads them, as the rest of the profile.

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
  "vatRegime": "GENERAL_12", "isrRegime": "UTILIDADES",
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
| TC-ORG-001-06 | The regimes (revision UX-28) | A profile with `GENERAL_12` and `UTILIDADES`; a company never saved | `GET /company` for each | `200` | The two values; `null` and `null` for the unsaved one; any session sees them | api |
| TC-ORG-001-07 | "Régimen fiscal" on screen (revision UX-28) | The administrator | Open "Empresa" | The card with both regimes in Spanish and the ⓘ | A company with none set shows "Por definir" | e2e (designed UX-28, not built) |
