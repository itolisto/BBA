### UC-REP-015: Approve a budget version

**Goal:** A person other than the preparer approves the year's figures, which then are in force.

**Description:** One step after the submission (ADR-0017, amendment 7). The approval closes the round `APPROVED`, sets the version `APROBADA` and, when the year had a version in force, sets that one `REEMPLAZADA` first in the same transaction (the database checks the pair at commit; BR-REP-015). The rejection is UC-REP-024. The submitter never approves (BR-APR-002), the administrator bound like anyone.

| Field | Value |
|---|---|
| Primary Actor | Budget approver |
| Trigger | "Aprobar" on a version in approval |

**Preconditions:** Permission `budget.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `APPROVED` with the `APPROVE` step by the caller; the version `APROBADA`; the previous version in force `REEMPLAZADA` with `superseded_at`; `version` one higher on each; an `audit_event` `budget_version.approve` (with the replaced version's number).

**Rules:** BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005, BR-REP-033

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar" and confirms (the confirmation names the version it replaces) |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/approve` with `If-Match` |
| 3 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round (ADR-0017, "Lock order"), then the year's advisory lock (the one a creation takes, UC-REP-012) and the year's version in force; checks it is `EN_APROBACION` and its year the current or the next one |
| 4 | System | For a modification, checks the closed months again (BR-REP-018) |
| 5 | System | In one transaction: `Approvals.approve` (the engine refuses the submitter, BR-APR-002); sets the version in force `REEMPLAZADA`, then this one `APROBADA`; inserts the `audit_event` |
| 6 | System | Answers `200` with the version and its new `ETag` |
| 7 | Web | Shows "Se aprobó el presupuesto: es el vigente para {año}." |

#### Error Flows

**E1: Segregation of duties** (at Step 5) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-REP-016): the caller submitted the round: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The web shows the actions disabled for the submitter with the reason (UC-REP-011). Without `budget.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`, `params.min`, `params.max`; the approver rejects it (UC-REP-024) so the creator can discard it.

**E4: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): for the current or a later year, a period closed since the submission and the version differs there: `422` with `params.accountId`, `params.month`; the approver rejects it (UC-REP-024) for its preparer to correct.

**E5: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

**E6: The version in force is no longer the one this draft copied** (at Step 3) `REP_BUDGET_BASE_CHANGED` (BR-REP-015, BR-REP-030): `409` with `params.year`; an approved segment (UC-REP-037) made a newer version in force while the draft was open. The approver rejects it (UC-REP-024) for its creator to discard and make a new one from the version in force. *V270, T-BUD B2.*

**E7: Under the floor** (at Step 4) `REP_BUDGET_BELOW_FLOOR` (BR-REP-032): for the current or a later year, a month the draft lowers (or sets on a cell the version in force does not carry) below the cell's Real + Comprometido, its period open: `422` with `params.accountId`, the dimensions, `params.month`, `params.amount` and `params.floor`. *V270, T-BUD B2.*

#### Alternative Flows

**A1: The first version of a year** (at Step 5): no version in force; the version becomes `APROBADA`, and is the year's original (BR-REP-017).

**A2: The database ties the status to the round** [api]: `budget_version_guard` lets `APROBADA` follow only an `APPROVED` round of the version, `BORRADOR` from `EN_APROBACION` only a `REJECTED` one, and `REEMPLAZADA` only when a newer version of the year is `APROBADA` at commit (TC-REP-015-06). The tie is one way, as a supplier payment's (ADR-0017, amendment 3): nothing of `reporting` sits on `approval_round`, so a round closed by direct SQL leaves its version `EN_APROBACION` until a writer of the version acts.

#### API Endpoint

`POST /api/v1/budget-versions/{id}/approve`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version: a second call finds it `APROBADA` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_BASE_CHANGED` (409), `REP_BUDGET_BELOW_FLOOR` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-015-01 | Approve as another user on screen | A version in approval submitted by `admin@`, who holds both `budget.prepare` and `budget.approve` (prepared by the spec; `contador@` holds no `budget.approve` and sees no button, step 4 of UC-REP-011) | As `admin@`: the actions disabled with the reason; as `finanzas@` (budget.approve), from "Por atender": "Aprobar", confirms | The version shows "Aprobada" and is the year's version in force | The spec prepares its own version of the next year; an approved version is never deleted, so it stays approved on the spec's stack, which no other spec reads | e2e |
| TC-REP-015-02 | Segregation (BR-APR-002) | A version submitted by U, who also holds `budget.approve`; ADMIN U | Approve as U | `422 APR_SEGREGATION_OF_DUTIES` `role` `SUBMITTER` | | api |
| TC-REP-015-03 | The first approval and a replacement | Version 1 in approval; then version 2 copying it | Approve 1 as A; create, change, submit 2; approve 2 as A | 1 `APROBADA`; then 1 `REEMPLAZADA`, 2 `APROBADA` | The round `APPROVED` with `stepCount` 1; `audit_event`s; UC-REP-010's `inForce` 2, `original` 1 | api |
| TC-REP-015-04 | Refusals | A draft; a version of a year out of range in approval (fixture); a modification whose February closed after its submission | Approve each | `409 REP_BUDGET_STATUS_INVALID`; `422 REP_BUDGET_YEAR_INVALID`; `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 2 | The two in approval are then rejected with `200` (UC-REP-024) | api |
| TC-REP-015-05 | Concurrency, permission and tenant | | A stale `If-Match`; none; a user without `budget.approve`; another company's id | `412`; `428`; `403`; `404` | | api |
| TC-REP-015-06 | The status tied to the round, and the engine's `BUDGET` breaks, as the owner role (ADR-0017, amendment 7) | Versions in each state with their rounds | As `bba_owner`: a `BUDGET` round with `step_count` 2; a `VALIDATE` step on a `BUDGET` round; a `WITHDRAW` of one; a version set `EN_APROBACION` naming no round, a round not `OPEN`, another version's round, or a round another user submitted; `APROBADA` while its round is `OPEN`; `BORRADOR` from `EN_APROBACION` while the round is not `REJECTED`; `REEMPLAZADA` with no newer version of the year `APROBADA` at commit | Each refused | Every transition UC-REP-014 and UC-REP-015 make passes | api |
| TC-REP-015-07 | A draft whose base is no longer the version in force (V270, T-BUD B2) | A version in force; a whole draft copying it, submitted; a segment approved meanwhile (UC-REP-037) | Approve the draft | `409 REP_BUDGET_BASE_CHANGED` | The draft stays `EN_APROBACION` | api |
| TC-REP-015-08 | A whole draft under the floor (V270, T-BUD B2) | Real in March of a cell; a draft copying the version in force that lowers it | Submit, approve | `422 REP_BUDGET_BELOW_FLOOR` with `month` 3 and the `floor` | The draft stays `EN_APROBACION` | api |

---
