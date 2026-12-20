### UC-ASO-047: Issue the pagaré

**Goal:** Issue the promissory note of an approved loan with its places of issue and of payment, numbered, once.

**Description:** Body: `issuePlace` and `paymentPlace` (1-100 characters each, both required). `If-Match` required. The loan must be `APROBADO` (`ASO_LOAN_STATUS_INVALID`) and hold no pagaré yet: issuing twice is `ASO_PROMISSORY_ALREADY_ISSUED` (409, `params.number` the issued pagaré's). The pagaré is numbered `PG-NNNNNN` (one more than the company's highest, no year, under the advisory lock `association.loan:<tenant>` taken after the loan's lock; Open conflict #55) and stores its places and the date of issue, today. It carries the approved terms by reference: the loan's terms are immutable, so the document UC-ASO-048 prints for it shows the approved terms and the same `termsHash`. The signed file, its hash and the release are stage 2's (UC-ASO-049..051). The status stays `APROBADO`. The approval also issues it when it is given the places (UC-ASO-045 A3).

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_loan.create`) |
| Trigger | "Emitir pagaré" on an approved loan |

**Preconditions:** Permission `association_loan.create`; the loan is `APROBADO` with no pagaré; the version the client read.

**Postconditions (Success):** The loan holds `PG-NNNNNN`, its places and `promissoryIssuedOn`, version one higher; `association_loan.promissory_issue` in the log and the audit (INFO; folio, contract number, pagaré number and date, never the places).

**Rules:** BR-ASO-015, BR-ASO-018

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage, the analysis and its guard, L42375-42380 the identity check and the issue, L42276-42281 who decides, L41993-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (V338's officer passwords are replaced by permission codes and the approval engine, V338:Q6).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans/{id}/promissory-note` with the two places and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, checks the version, that it is `APROBADO` and that it holds no pagaré |
| 4 | System | System takes the advisory lock `association.loan:<tenant>` and numbers the pagaré (BR-ASO-018) |
| 5 | System | System stores the number, the places and today's date, writes the log and the audit event |
| 6 | System | System answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (a place missing, of 0 or over 100 characters, an unknown field); `404` (no such loan, or another company's) |

**E5: Not approved** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `PROMISSORY_ISSUE` |

**E6: Already issued** (at Step 3) `ASO_PROMISSORY_ALREADY_ISSUED` (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.number`; the pagaré is never reissued nor changed |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/loans/{id}/promissory-note`: synchronous. Body: `{issuePlace, paymentPlace}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`, or `409` once the version matches). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.promissory_issue`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `ASO_PROMISSORY_ALREADY_ISSUED` (409), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-047-01 | The pagaré of an approved loan | A loan `APROBADO` with no pagaré | `POST` with two places | `200` | `promissory` holds `PG-NNNNNN` (one more than the highest, no year, a series apart from `SC-` and `CT-`), the places and today's date; the loan's terms and plan are unchanged; status `APROBADO`; `association_loan.promissory_issue` audited | api |
| TC-ASO-047-02 | A second issue is refused | A loan with its pagaré (issued by UC-ASO-047 or with the approval) | `POST` again with the current version | `409` | `ASO_PROMISSORY_ALREADY_ISSUED` with `params.number`; nothing changes | api |
| TC-ASO-047-03 | Only an approved loan | Loans `COTIZACION`, `EN_APROBACION`, `RECHAZADO`, `DESCARTADO` | `POST` on each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `PROMISSORY_ISSUE` | api |
| TC-ASO-047-04 | The places, the version, the numbers under concurrency | A loan `APROBADO`; two approved loans | A place of 0 or 101 characters; one place only; a stale `If-Match`; none; two issues at once on two loans | `400`; `400`; `412`; `428`; `200` each | `VALIDATION_FAILED`; `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; distinct consecutive `PG-` numbers | api |
| TC-ASO-047-05 | Permission, gate and tenant | A user holding `association_loan.read` only; a company without settings; another company's loan | `POST` as each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_loan.create`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-047-06 | The audit event and the log carry no places | An issue with two places | Read the audit event and the log row | Rows | The folio, the contract number, the pagaré number, the date and the actor are there; the places are in neither | api |

---
