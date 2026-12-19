### UC-ASO-001: Association settings: enabled, limit, account defaults, the caller's seats

**Goal:** The screens know whether the company is an association, its Gerencia limit, the default accounts of its operations and which seats the caller holds.

**Description:** Answers `200` even when the company has no association settings (`enabled` false, nothing else but the caller's seats): the web uses it to show or hide the association area (BR-ASO-001). When enabled it carries the limit with its act reference, the nine default accounts (each with its account, or none yet) and `ETag` (the settings row's `version`, the `If-Match` of UC-ASO-002 and UC-ASO-014). `seats` lists the seat codes (`association_release.sign_presidency`, `.sign_vice_presidency`, `.sign_treasury`, `association_credit.approve`, `association_credit.approve_unlimited`) the caller holds.

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | The association area opens |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-001, BR-ASO-002

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/settings` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the settings row of the company, its default accounts and the caller's seat codes |
| 4 | System | System answers `200` with the settings and `ETag`, or `enabled` false |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

#### Alternative Flows

**A1: Not an association** (at Step 3): `200` with `enabled` false, `approvalLimit` null, no accounts, the caller's seats and no `ETag` (BR-ASO-001).

#### API Endpoint

`GET /api/v1/association/settings`: synchronous. Body: none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-001-01 | A company without settings | A company with no `association_settings` row | `GET` settings; `GET` members, rates and matrix; `POST` a member | `200` with `enabled` false; `409` `ASO_NOT_ENABLED` for the rest | The administrator's answer is the same | api |
| TC-ASO-001-02 | The settings of an association | Settings with the limit 0; a user holding a seat code | `GET` as a reader and as the seat holder; as a user without the permission | `200` with `ETag`; `403` | `enabled` true, `approvalLimit` 0, nine accounts all null, `seats` empty for the reader and the held code for the other | api |

---
