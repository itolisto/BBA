### UC-ASO-046: Reject the credit

**Goal:** Decide that a credit is refused, with the reason, so the request ends.

**Description:** Body: `reason` (1-500 characters). `If-Match` required. The caller needs the same route permission as UC-ASO-045 (a holder of `association_credit.approve` up to the limit, inclusive; a holder of `association_credit.approve_unlimited` for any amount, BR-ASO-017); a caller without it is refused `AUTH_FORBIDDEN` with `params.permission` of the route. The loan must be `EN_APROBACION`. The engine bars the analyst and the request's creator from rejecting as from approving (`APR_SEGREGATION_OF_DUTIES`, `params.step` `REJECT`, `params.role` `SUBMITTER` or `EDITOR`; an `ADMIN` holding every code included). The round closes `REJECTED` with the reason (`Approvals.reject`) and the loan becomes `RECHAZADO`; its terms and folio are kept as history. The log row is flagged. The reason lives in the round's step only: neither the audit event nor the log carries it.

| Field | Value |
|---|---|
| Primary Actor | Approver of the route (`association_credit.approve` up to the limit, `association_credit.approve_unlimited` above it) |
| Trigger | "Rechazar" on a credit of "Autorizaciones de crédito" |

**Preconditions:** The caller holds `association_credit.approve` or `association_credit.approve_unlimited`; the loan is `EN_APROBACION`.

**Postconditions (Success):** The loan `RECHAZADO`, its round `REJECTED` with the reason (kept on the round's step and on the loan's row, `rejection_reason`, which the database's `association_loan_rejected_ck` requires; the loan's answer shows it through its `round` history), version one higher; `association_loan.reject` in the log (flagged) and the audit (INFO; folio, route and amount, never the reason).

**Rules:** BR-ASO-015, BR-ASO-016, BR-ASO-017, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage, the analysis and its guard, L42375-42380 the identity check and the issue, L42276-42281 who decides, L41993-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (V338's officer passwords are replaced by permission codes and the approval engine, V338:Q6).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans/{id}/reject` with the reason and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request"; the caller holds one of the two credit codes |
| 3 | System | System validates the body, locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `EN_APROBACION` |
| 4 | System | System computes the route from the limit in force and checks the caller's permission for it (BR-ASO-016, BR-ASO-017) |
| 5 | System | System calls `Approvals.reject`: the engine bars the analyst, the creator and whoever changed the quote (BR-APR-002) |
| 6 | System | System sets `RECHAZADO`, writes the log (flagged) and the audit event |
| 7 | System | System answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission for the route** (at Step 2, 4) `AUTH_FORBIDDEN` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` of the route, as UC-ASO-045 E1; nothing changes |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 3) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (no `reason`, 0 or over 500 characters, an unknown field); `404` (no such loan, or another company's) |

**E5: Not in approval** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `REJECT` |

**E6: The caller is barred** (at Step 5) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `SUBMITTER` or `EDITOR` (the creator, or a person who changed the quote; TC-ASO-045-17); an `ADMIN` that holds every code is refused alike; nothing changes |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/loans/{id}/reject`: synchronous. Body: `{reason}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`). The controller is `@AuthenticatedOnly` as UC-ASO-045's. Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.reject`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-046-01 | Reject by route | A loan under the limit and one above it, both `EN_APROBACION`; C (`approve`), D (`approve_unlimited`) | C rejects the first; C rejects the second; D rejects the second | `200`; `403`; `200` | `RECHAZADO`; the round `REJECTED` with the reason (UC-ASO-043's `round.steps`); C is refused on the second with `params.permission` `association_credit.approve_unlimited`; the log row is flagged | api |
| TC-ASO-046-02 | The analyst and the creator are barred, an administrator too | Loans created by A, analysed by B; `ADMIN` as creator and as analyst of two others | B rejects; A rejects; `ADMIN` rejects each of the two | `422` each | `APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `SUBMITTER`, `EDITOR`, `EDITOR`, `SUBMITTER`; nothing changes | api |
| TC-ASO-046-03 | The reason, the status and the version | A loan `EN_APROBACION`; loans in other statuses | No reason; a reason of 501 characters; reject a `COTIZACION`, an `APROBADO` and an already rejected loan; a stale `If-Match`; none | `400`; `400`; `409` each; `412`; `428` | `VALIDATION_FAILED`; `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `REJECT`; `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED` | api |
| TC-ASO-046-04 | A rejected request ends; a new one is a new quote | A rejected loan | Approve it (UC-ASO-045); change it (UC-ASO-041); a new quote | `409`; `409`; `201` | `ASO_LOAN_STATUS_INVALID`; the new quote has a new folio | api |
| TC-ASO-046-05 | Permission, gate and tenant | A user holding neither credit code (an operator, an analyst, a holder of a release seat code); a company without settings; another company's loan | Reject as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_credit.approve`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-046-06 | The audit event and the log carry no reason text | A rejection with a reason "text-of-reason" | Read the audit event and the log row | Rows | The folio, the route, the amount and the actor are there; the reason is in neither | api |
| TC-ASO-046-07 | On screen: a credit is rejected with its reason | A loan `EN_APROBACION`; C (`approve`) | C "Rechazar" on its row | The button waits for the reason; the loan is `RECHAZADO` with the reason and leaves the list (`aso.approvals.spec.ts`) | | e2e |

---
