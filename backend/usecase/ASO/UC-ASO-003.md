### UC-ASO-003: List members

**Goal:** Find an associate by name, employer code, legacy code or number, and filter by status.

**Description:** Offset paging with a total. Filters `q` (name, employer code, legacy code or number, case-insensitive, up to 50 characters) and `status` (repeatable). Default sort: name ascending, then id; sortable by `name` and `number`. Savings and loan totals join the list with their slices.

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | "Maestro de asociados" opens |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-003

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none stored: the page's total is a `count(*)` over the filtered list, measured acceptable for a company's member table (a few hundred rows; revisit if it passes 5 000).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/members` with the filters |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System lists the company's members in the sort order |
| 4 | System | System answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Bad filters** (at Step 2) `QUERY_PARAM_INVALID, SORT_FIELD_INVALID` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/members`: synchronous. Body: none (query: `q`, `status`, `page`, `size`, `sort`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-003-01 | Default order, a tie, filters and the total | Three members | `GET`; with `status=ACTIVO`; with `q`; with `sort=-name` | `200` | Name order, then id; the total 3; each filter answers its member | api |
| TC-ASO-003-02 | Bad filters, another company, no permission | Members in two companies | `status=NOPE`; `sort=salary`; the other company's reader; a user without the permission | `400`; `400`; `200` empty; `403` | `QUERY_PARAM_INVALID`; `SORT_FIELD_INVALID` | api |
| TC-ASO-003-03 | The list on screen | The demo association | Open "Maestro de asociados" as the operator; search by employer code; filter by status; a search with no match | Screen | The list with each member's bank and instruction state; one row; the filtered rows; the filtered empty state (`aso.members.spec.ts`) | e2e |

---
