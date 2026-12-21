### UC-ASO-045: Approve the credit

**Goal:** Decide that a credit is granted: the plan is frozen, the contract numbered and, when the places are given, the pagaré issued.

**Description:** Body: `disbursementDate` (`YYYY-MM-DD`, the date confirmation: it must be the loan's planned date, else `ASO_TERMS_CHANGED` with `params.reason` `DATE` and `params.disbursedOn`; and not before today, `ASO_DATE_PASSED`) and, optionally, `issuePlace` and `paymentPlace` (1-100 characters; **both or neither**: one alone is `VALIDATION_FAILED`; when given, the pagaré is issued in the same transaction as UC-ASO-047 does). `If-Match` required. The caller holds the permission of the loan's route, computed now from `association_settings.approval_limit`: a holder of `association_credit.approve` when the amount is at most the limit, inclusive, else (and always when the limit is 0) a holder of `association_credit.approve_unlimited`; **a holder of `approve_unlimited` may approve any amount**, below the limit too (provisional; BR-ASO-017). A caller without the route's permission is refused `AUTH_FORBIDDEN` with `params.permission` the permission the route needs (`association_credit.approve` for `GERENCIA`, `association_credit.approve_unlimited` for `JUNTA`); the endpoint is open to a holder of either code (`@AuthenticatedOnly`) and the service decides, the shape of UC-PUR-007 E2. Checks, in this order: the loan is `EN_APROBACION` and the version is current; the route's permission; the date confirmation; the member's identity is unchanged since the reception (the SHA-256 of their name and employer code equals the stored `member_fingerprint`, else `ASO_MEMBER_CHANGED`); then `Approvals.approve` (the engine bars the analyst, the request's creator and, for the `APPROVE` step, anyone who submitted or edited: `APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `params.role` `SUBMITTER` or `EDITOR`; an `ADMIN` holding every code is barred like anyone, BR-APR-002). Approval stores the plan (`association_loan_instalment`: one row per instalment, computed by `Amortisation` from the stored terms exactly as the quote showed it, never changed afterwards), the contract number `CT-YYYY-NNNNNN` (the next of the counter of `CT-` of the year of the approval, BR-NUM-002; its row is the lock, taken after the loan's lock), `approved_by`, `approved_at`, `approval_route` and `credit_round_id`; the status becomes `APROBADO`. Lock order: the loan `FOR NO KEY UPDATE`, the member `FOR SHARE`, the round (the engine), the counters, the inserts.

| Field | Value |
|---|---|
| Primary Actor | Approver of the route (`association_credit.approve` up to the limit, `association_credit.approve_unlimited` above it) |
| Trigger | "Aprobar" on a credit of "Autorizaciones de crédito" |

**Preconditions:** The caller holds `association_credit.approve` or `association_credit.approve_unlimited`; the loan is `EN_APROBACION` with an `OPEN` round; the version the client read.

**Postconditions (Success):** The loan `APROBADO` with its stored plan, `CT-YYYY-NNNNNN`, `approvedBy`, `approvedAt` and `approvalRoute`, its round `APPROVED`, and (when the places were given) its pagaré `PG-YYYY-NNNNNN`; version one higher; `association_loan.approve` (and `association_loan.promissory_issue`) in the log and the audit (INFO; the detail carries the folio, the contract number, the route, the amount and the dates, never the reason nor any text).

**Rules:** BR-ASO-013, BR-ASO-015, BR-ASO-016, BR-ASO-017, BR-ASO-018, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage, the analysis and its guard, L42375-42380 the identity check and the issue, L42276-42281 who decides, L41993-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (V338's officer passwords are replaced by permission codes and the approval engine, V338:Q6).

**Counts:** none (an action on one loan; the plan's rows are written with it and read whole).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans/{id}/approve` with the date confirmation, the optional places and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request"; the caller holds one of the two credit codes |
| 3 | System | System validates the body, locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `EN_APROBACION` |
| 4 | System | System computes the route from the limit in force and checks the caller's permission for it (BR-ASO-016, BR-ASO-017) |
| 5 | System | System checks the date confirmation and that the date is not before today (BR-ASO-017) |
| 6 | System | System locks the member `FOR SHARE` and checks that their identity is unchanged (BR-ASO-017) |
| 7 | System | System calls `Approvals.approve`: the engine bars the analyst, the creator and whoever changed the quote (BR-APR-002) |
| 8 | System | System computes and stores the plan, takes the contract number from its counter (after the instalments: the loan, the round, the instalments, then the counter), sets `APROBADO` with the approver, the time and the route, and, when the places were given, issues the pagaré (BR-ASO-018) |
| 9 | System | System writes the log and the audit events and answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission for the route** (at Step 2, 4) `AUTH_FORBIDDEN` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission`: `association_credit.approve` when the caller holds neither code or the route is `GERENCIA`; `association_credit.approve_unlimited` when the route is `JUNTA` and the caller holds only `association_credit.approve`; nothing changes (no step, the round `OPEN`) |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 3) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors`: no `disbursementDate` or a malformed one, one place without the other, a place of 0 or over 100 characters, an unknown field; `404` (no such loan, or another company's) |

**E5: Not in approval** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `APPROVE` |

**E6: The date is not the loan's** (at Step 5) `ASO_TERMS_CHANGED` (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason` `DATE` and `params.disbursedOn` (the loan's planned date); a changed need is a new request |

**E7: The date has passed** (at Step 5) `ASO_DATE_PASSED` (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.date` and `params.today` |

**E8: The member's identity changed** (at Step 6) `ASO_MEMBER_CHANGED` (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: their name or employer code is not what it was at the reception; the request is reviewed or rejected, never approved |

**E9: The caller is barred** (at Step 7) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER` (the analyst) or `EDITOR` (the request's creator, or a person who changed the quote); an `ADMIN` that holds every code is refused alike; nothing changes |

#### Alternative Flows

**A1: The Junta approves below the limit** (at Step 4) (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A holder of `association_credit.approve_unlimited` approves a credit of any amount; `approvalRoute` is still the route computed from the limit (`GERENCIA` below it) |

**A2: A lowered limit re-routes the request** (at Step 4) (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The route is computed now: a credit that was `GERENCIA` when received is `JUNTA` after the limit is lowered below its amount, and a holder of `approve` only is refused with `approve_unlimited` |

**A3: The pagaré issued with the approval** (at Step 8) (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `issuePlace` and `paymentPlace` the pagaré is numbered `PG-YYYY-NNNNNN` in the same transaction; the answer carries it; without them the pagaré is issued later (UC-ASO-047) |


#### API Endpoint

`POST /api/v1/association/loans/{id}/approve`: synchronous. Body: `{disbursementDate, issuePlace?, paymentPlace?}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`). The controller is `@AuthenticatedOnly`: the service refuses a caller holding neither credit code with `AUTH_FORBIDDEN` and decides the route's permission. Answers `200` with `ETag` and the loan with its plan. It writes `audit_event`s `association_loan.approve` and, with the places, `association_loan.promissory_issue`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `ASO_TERMS_CHANGED` (409), `ASO_DATE_PASSED` (422), `ASO_MEMBER_CHANGED` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-045-01 | Gerencia approves at the limit exactly | The limit Q100,000.00; a loan of exactly Q100,000.00 created by A, analysed by B (`ASO_GERENCIA`), a third person C holding `association_credit.approve` | C approves with the loan's date | `200` | `APROBADO`; `approvalRoute` `GERENCIA`; `approvedBy` C; `contractNumber` `CT-YYYY-NNNNNN`; the round `APPROVED`; `association_loan.approve` audited | api |
| TC-ASO-045-02 | One cent over the limit needs the unlimited code | A loan of Q100,000.01 `EN_APROBACION`; C with `approve` only; D (`ASO_JUNTA`) | C approves; D approves | `403`; `200` | `AUTH_FORBIDDEN` with `params.permission` `association_credit.approve_unlimited` and the round still `OPEN` with no step; then `APROBADO` with `approvalRoute` `JUNTA` | api |
| TC-ASO-045-03 | A limit of 0 sends every credit to the Junta | The limit set to 0 (UC-ASO-014); a loan of Q500.00 (a 24-month plan refuses less) | C (`approve` only); D (`approve_unlimited`) | `403`; `200` | `params.permission` `association_credit.approve_unlimited`; the route `JUNTA` | api |
| TC-ASO-045-04 | A lowered limit re-routes an open request | A loan of Q50,000.00 `EN_APROBACION` under a limit of Q100,000.00; then the limit lowered to Q40,000.00 | UC-ASO-055 and UC-ASO-043 before and after; C approves; D approves | `200`; `403`; `200` | The route reads `GERENCIA` then `JUNTA`; C is refused with `approve_unlimited`; D approves with `approvalRoute` `JUNTA` | api |
| TC-ASO-045-05 | The Junta approves below the limit (provisional) | A loan of Q10,000.00 under a limit of Q100,000.00; D holds `approve_unlimited` only (a custom profile) and also one holding both | D approves | `200` | `APROBADO`; `approvalRoute` `GERENCIA` (the route from the limit); `approvedBy` D | api |
| TC-ASO-045-06 | The analyst is barred | A loan analysed by B, a holder of `association_credit.approve` | B approves | `422` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; the round `OPEN`, the loan `EN_APROBACION` | api |
| TC-ASO-045-07 | The creator is barred (three distinct people) | A created the quote and holds `association_credit.approve` (a custom profile); B analysed; C is a third person | A approves; C approves | `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR`; then C approves | api |
| TC-ASO-045-08 | An administrator holding every code is barred like anyone | `ADMIN` creates a quote; B analyses; `ADMIN` approves. Then B creates, `ADMIN` analyses and approves | `ADMIN` approves each | `422`; `422` | `params.role` `EDITOR`, then `SUBMITTER`; a second `ADMIN` user (another person) approves the second loan | api |
| TC-ASO-045-09 | Stale or missing version, wrong status | A loan `EN_APROBACION`; loans `COTIZACION`, `APROBADO`, `RECHAZADO` | A stale `If-Match`; none; approve each of the other three | `412`; `428`; `409` each | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `APPROVE`; a second approval of an `APROBADO` loan changes nothing | api |
| TC-ASO-045-10 | The member's identity changed | A loan `EN_APROBACION`; the member's name changed (UC-ASO-006) after the reception | C approves | `409` | `ASO_MEMBER_CHANGED`; the loan and round unchanged; rejecting it (UC-ASO-046) still works | api |
| TC-ASO-045-11 | The date confirmation | A loan planned for a date | A different date; the right date after the clock passed it; no date | `409`; `422`; `400` | `ASO_TERMS_CHANGED` with `params.reason` `DATE` and `params.disbursedOn`; `ASO_DATE_PASSED` with `params.date` and `params.today`; `VALIDATION_FAILED`; nothing changes | api |
| TC-ASO-045-12 | The plan is frozen and the contract numbered | A loan whose computed plan was read (UC-ASO-043) before the approval; a Board agreement then changes the band's rate | C approves; read the loan; read it after the agreement | `200` | The stored instalments (count = the term) equal the plan read before approval, row by row, and the rate agreement does not change them; `plan.source` `STORED`; `CT-YYYY-NNNNNN` numbers run from their own year's counter, separate from the `SC-` series; two concurrent approvals get distinct consecutive numbers; as the application role no instalment row can be updated or deleted | api |
| TC-ASO-045-13 | The pagaré issued with the approval | A loan `EN_APROBACION` | Approve with both places; with one place; with neither | `200`; `400`; `200` | With both: `promissory` holds `PG-YYYY-NNNNNN`, the places and today's date, and `association_loan.promissory_issue` audited; one place `VALIDATION_FAILED`; neither: `promissory` null and UC-ASO-047 issues it later | api |
| TC-ASO-045-14 | Permission, gate and tenant | A user holding neither credit code (an operator, an analyst, a holder of a release seat code); a company without settings; another company's loan | Approve as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_credit.approve`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-045-15 | The audit events and the log carry no free text | An approval with places | Read the audit events and the log rows | Rows | The folio, the contract number, the route, the amount, the dates and the actor are there; no purpose, analysis text nor place text; the places are in the pagaré row only | api |
| TC-ASO-045-16 | The database keeps the approval | A loan `EN_APROBACION` | As the owner role: set `APROBADO` with the round `OPEN`; with no contract number; with no approver or route; change the plan's instalments; change an approved loan's terms; set `APROBADO` and then back | Each refused | The guard's messages (`APROBADO` names an `APPROVED` round of the loan; the status checks need the contract, the approver, the time and the route; the terms are immutable from `EN_APROBACION`) | api |
| TC-ASO-045-17 | Whoever changed the quote is barred from the decision | A quote created by A and changed (UC-ASO-041) by B, who holds `association_loan.create` and `association_credit.approve`; analysed by D; a third approver C | B approves; B rejects (UC-ASO-046); C approves | `422`; `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `APPROVE` and `REJECT` and `params.role` `EDITOR`; the round stays `OPEN` after the two refusals; then C approves | api |
| TC-ASO-045-18 | On screen: the Gerencia approves, confirming the date | A loan `EN_APROBACION` under the limit; the Gerencia's approver C | C opens "Autorizaciones de crédito", "Aprobar"; a date that is not the loan's; one place alone; both places | The date is prefilled from the loan; the wrong date shows `ASO_TERMS_CHANGED`'s text and changes nothing; one place alone is refused before it is sent; then the loan is `APROBADO` with its `CT-` contract and its `PG-` pagaré and leaves the list (`aso.approvals.spec.ts`) | | e2e |
| TC-ASO-045-19 | On screen: the Junta decides above the limit, from the loan's page | A loan above the limit `EN_APROBACION`; C (`approve` only) and D (`approve_unlimited`) | C opens the loan; D opens it and "Aprobar" | C is offered no decision and reads "Decide la Junta"; D approves with the date confirmed and `approvalRoute` is `JUNTA` (`aso.approvals.spec.ts`) | | e2e |

---
