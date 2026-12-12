### UC-AUTH-005: List the company's users

**Goal:** The administrator sees who can enter the company, with what profile, and who has not accepted an invitation yet.

**Description:** Lists the users of the session's company, by name, with their profile and status. A user is `PENDING` from the invitation until the person accepts it, `ACTIVE` afterwards, and `INACTIVE` when deactivated (at any point). Whether an invited email already belonged to a person is never shown.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Opens "Usuarios y perfiles" |

**Preconditions:** Permission `user.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-AUTH-004 (a pending user looks the same whether or not the person existed), BR-APR-005

**Prototype:** tab "Usuarios" of `VISTAS.seguridadUsuarios` L6817 (table L6810). Differences: "Prototype parity" above.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Opens "Usuarios y perfiles"; the tab "Usuarios" is shown |
| 2 | Web | Sends `GET /api/v1/users` with the sort, filters and page in the address bar |
| 3 | System | Validates the parameters, then reads the company's users under RLS in the requested order, with their profile, one row more than the page |
| 4 | System | Answers `200` with the items, `hasNext` and `total` |
| 5 | Web | Shows a table: Usuario (name and email), Perfil, Estado ("Activo", "Pendiente", "Inactivo"); a pending user also shows until when the invitation works, or "Invitación vencida". The header says how many users the company has |

#### Error Flows

**E1: Unknown sort field or filter** (at Step 3) [api] `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.field` and `params.allowed`, or `params.param` |

**E2: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.read` |
| 2 | Web | The menu has no "Usuarios y perfiles" for a user without `user.read` |

#### Alternative Flows

**A1: Filtered** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Picks a status or a profile, or types in "Buscar" |
| 2 | System | Lists only the matching users; with none, the web says no user matches and offers to clear the filters |

#### API Endpoint

`GET /api/v1/users`: offset mode (a company has tens to a few hundred users).

**Query parameters:** `sort` (default `name`; whitelist `name`, `email`, `createdAt`; the id is always the last key); `status` (`PENDING`, `ACTIVE`, `INACTIVE`, repeatable); `profileId` (UUID); `q` (case-insensitive, in the name or the email, at most 100 characters); `page`, `size`.

**Sample Response** `200`

```json
{
  "items": [
    {
      "id": "0193c1a0-0000-7000-8000-000000000201",
      "name": "Ana López",
      "email": "ana@example.test",
      "profile": { "id": "0193c1a0-0000-7000-8000-000000000101", "code": "CONTADOR", "name": "Contador" },
      "status": "PENDING",
      "invitationExpiresAt": "2026-11-23T15:00:00Z",
      "acceptedAt": null,
      "createdAt": "2026-11-20T15:00:00Z",
      "createdBy": "0193c1a0-0000-7000-8000-000000000200",
      "updatedAt": "2026-11-20T15:00:00Z",
      "updatedBy": "0193c1a0-0000-7000-8000-000000000200",
      "version": 1
    }
  ],
  "page": { "size": 50, "hasNext": false, "total": 1 }
}
```

`invitationExpiresAt` is set only while the user is `PENDING`: the time the last invitation's link stops working (BR-AUTH-007), possibly already past. `profile` is null for a user without one (BR-APR-006).

**Counts:** `total` is a COUNT (justified: one company's users, in the hundreds at most, read when an administrator opens the screen; db/CLAUDE.md, "Counters", rule 5).

**Error codes:** `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-005-01 | See the users | Administrator of the demo company | Open "Usuarios y perfiles" | The table lists the company's users with profile and status | Name, email, profile and an "Activo" tag on each seeded user | e2e |
| TC-AUTH-005-02 | Default order and a tie | Users "Beatriz", "ana" and two named "Carlos" | `GET /users` | `200` | Ordered by name case-insensitively, then id; `total` 4 plus the caller | api |
| TC-AUTH-005-03 | Sort by email descending, invalid sort | Several users | `sort=-email`; then `sort=password` | `200` ordered by email descending; then `400 SORT_FIELD_INVALID` | `params.allowed` is `name`, `email`, `createdAt` | api |
| TC-AUTH-005-04 | Filters | An active, a pending and an inactive user, two profiles | `status=PENDING`, `status=INACTIVE&status=PENDING`, `profileId`, `q=LÓPEZ`, an unknown parameter | Only the matching users; the unknown parameter gives `400 QUERY_PARAM_INVALID` | `total` follows the filter | api |
| TC-AUTH-005-05 | Tenant isolation | A person with users in A and B, named differently in each | `GET /users` as A's administrator | Only A's users | The shared person appears once, with A's name and profile; no row of B | api |
| TC-AUTH-005-06 | No permission | User without `user.read` | `GET /users` | `403 AUTH_FORBIDDEN` | `params.permission` is `user.read` | api |
| TC-AUTH-005-07 | A pending user reveals nothing | Two invitations: an email nobody has, and the email of a person who is a user of another company | `GET /users` | Both `PENDING` | The two items have the same fields and differ only in ids, names, emails and times | api |
