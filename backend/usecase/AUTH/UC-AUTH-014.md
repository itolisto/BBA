### UC-AUTH-014: List the profiles and what they grant

**Goal:** The administrator sees each profile's permissions before assigning it.

**Description:** Lists the company's profiles with the permission codes each grants (only codes the backend declares, as in UC-AUTH-004) and how many users hold it. Read only: the seeded profiles are assigned, not edited (decided 2026-11-20); since slice 23b (UC-AUTH-016..019, BR-AUTH-012) each profile also carries `origin` (`SEEDED` or `CUSTOM`), `basedOnId` (the profile a custom one was copied from), `active` and `version` (the `ETag` of the edit), and an inactive profile is listed but not offered to UC-AUTH-007 and UC-AUTH-008.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens the tab "Perfiles y permisos", or the profile picker of UC-AUTH-007 and UC-AUTH-008 |

**Preconditions:** Permission `profile.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005, BR-APR-006

**Prototype:** tab "Perfiles y permisos" (L6814, matrix L6811). Differences: "Prototype parity" above.

**Web, revised with slice 23a (2026-12-07):** "Usuarios y perfiles" shows each tab only to a user who may open it: "Usuarios" with `user.read`, "Perfiles y permisos" with `profile.read`, and the two tabs of UC-APR-001, "Planes de autorización" (`/usuarios/planes`) and "Segregación de funciones" (`/usuarios/segregacion`), with `approval_plan.read`; the menu entry "Planes de autorización" opens the first of them, so an auditor without `user.read` reaches only those two.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Perfiles y permisos" |
| 2 | Web | Sends `GET /api/v1/profiles` |
| 3 | System | Reads the company's profiles under RLS, each with its declared permission codes sorted and its count of users that are not inactive |
| 4 | System | Answers `200` with the profiles ordered by name, then id |
| 5 | Web | Shows one card per profile: its name and code, its user count, and its permissions grouped by what they apply to ("Catálogo de cuentas": "Ver", "Crear"); an unknown code shows raw |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `profile.read` |
| 2 | Web | No "Perfiles y permisos" tab without `profile.read`; the invite dialog cannot be opened without it |

#### Alternative Flows

**A1: A profile with no permissions** (at Step 5) (BR-APR-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The card says it grants nothing |

#### API Endpoint

`GET /api/v1/profiles`: not paged (a company has about ten profiles); no sort parameter, the order is fixed (name, then id); no filters.

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193c1a0-0000-7000-8000-000000000105", "code": "AUDITOR", "name": "Auditor", "permissions": ["account.read", "audit.read", "journal.read"], "userCount": 1 }
  ]
}
```

**Counts:** `userCount` is a COUNT grouped by profile (justified: one company's users, hundreds at most, read when the tab opens; db/CLAUDE.md, "Counters", rule 5).

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-014-01 | See the profiles | Administrator | Open "Perfiles y permisos" | A card per seeded profile with its permissions | The tab is in the URL; the `AUDITOR` card lists "Bitácora" with "Ver" | e2e |
| TC-AUTH-014-02 | Order, codes and counts | Profiles "Zeta" and "Alfa" with codes, one stored code the backend does not declare; an active, a pending and an inactive user of "Alfa" | `GET /profiles` | `200` | "Alfa" first; `permissions` sorted, without the unknown code; "Alfa" `userCount` 2 | api |
| TC-AUTH-014-03 | Tenant isolation, no permission, a parameter | Profiles in A and B | As A's administrator; as a user without `profile.read`; `?sort=name` | Only A's profiles; `403 AUTH_FORBIDDEN`; `400 QUERY_PARAM_INVALID` | | api |

---
