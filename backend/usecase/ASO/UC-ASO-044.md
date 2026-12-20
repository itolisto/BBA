### UC-ASO-044: Receive the signed request and record the analysis

**Goal:** Record that the member's signed request arrived and what the analyst concluded; a favourable analysis sends the credit to its approval.

**Description:** Body: `requestReference` (1-40 characters, the reference of the signed request, unique among the company's loans), `analysisResult` (`FAVORABLE` or `DESFAVORABLE`) and `analysisText` (1-1000 characters). The caller is the analyst (`analyst_id`). `If-Match` required. Checks, in this order: the loan is `COTIZACION` (`ASO_LOAN_STATUS_INVALID`); the planned `disbursedOn` is not before today (`ASO_DATE_PASSED`); the season of a single-payment product still holds (`ASO_SEASON_INVALID`); the rate is still the one the table gives at that date (`ASO_TERMS_CHANGED`, `params.reason` `RATE`, `params.rateBps` the rate now, when a Board agreement changed it since the quote); the member is still `ACTIVO` (`ASO_MEMBER_NOT_ACTIVE`); the reference is not another loan's (`ASO_REQUEST_REFERENCE_DUPLICATE`). **A `DESFAVORABLE` analysis** records the analysis and ends the loan `RECHAZADO` with no round, flagged in the log; the date, season, rate and member checks do not apply to it (a request being refused is not held to terms it will never use; provisional). **A `FAVORABLE` one** moves the loan to `EN_APROBACION`, submits the `ASOC_CREDIT` round (`Approvals.submit`, the analyst the submitter), notes on it, with `Approvals.recordEdit` (the editor), the loan's creator and every other person who changed the quote (UC-ASO-041; the loan's `authors`, which the database's guard keeps: the creator, then each person who changed the quote), and stores a SHA-256 of the member's identity (name and employer code) as `member_fingerprint`, a hash and never the data. From then on the terms are immutable (BR-ASO-015). **The analyst is none of the quote's authors** (BR-ASO-017, BR-APR-007): right after the status check, before anything is written and whatever the result, a caller who created the quote or changed it (the loan's `authors`) is refused `APR_SEGREGATION_OF_DUTIES` (`params.step` `VALIDATE`, `params.role` `EDITOR`), an `ADMIN` holding every code included; an unfavourable analysis opens no round, so this check and the database's guard are its only bars. Creator, analyst and decider are three distinct people. Provisional: who holds `association_loan.analyze` (`ASO_OPERACIONES`, the seat V338 gives the analysis, ASOC338 L42469, and `ADMIN`).

| Field | Value |
|---|---|
| Primary Actor | Association manager (`association_loan.analyze`) |
| Trigger | "Registrar solicitud y análisis" on a quote |

**Preconditions:** Permission `association_loan.analyze`; the loan is `COTIZACION`; the version the client read.

**Postconditions (Success):** The loan `EN_APROBACION` (a favourable analysis) with an `OPEN` `ASOC_CREDIT` round, its analyst, analysis, request reference and member fingerprint, or `RECHAZADO` (an unfavourable one) with the same but no round and no fingerprint; version one higher; `association_loan.receive` in the log and the audit (INFO; flagged on an unfavourable analysis; the detail carries the folio, the result, the reference and the route, never the analysis text).

**Rules:** BR-ASO-003, BR-ASO-010, BR-ASO-011, BR-ASO-015, BR-ASO-017, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42359-42410 the stage, the analysis and its guard, L42375-42380 the identity check and the issue, L42276-42281 who decides, L41993-41996 the rate at the date; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (V338's officer passwords are replaced by permission codes and the approval engine, V338:Q6).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/loans/{id}/receive` with the reference, the result, the text and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body's shape |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `COTIZACION`, then that the caller is none of the quote's authors (E11) |
| 4 | System | For a favourable analysis System checks the planned date, the season, the rate at the date and that the member is still `ACTIVO` (BR-ASO-015, locking the member `FOR SHARE`) |
| 5 | System | System checks that the request reference is no other loan's of the company |
| 6 | System | System records the analysis; a favourable one sets `EN_APROBACION`, stores the member's fingerprint, submits the `ASOC_CREDIT` round with the caller and notes on it the creator and every person who changed the quote; an unfavourable one sets `RECHAZADO` |
| 7 | System | System writes the log (flagged when unfavourable) and the audit event |
| 8 | System | System answers `200` with the loan and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.analyze` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (a reference of 0 or over 40 characters, a result outside the two, a text of 0 or over 1000 characters, an unknown field); `404` (no such loan, or another company's) |

**E5: Not a quote** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `RECEIVE` |

**E6: The date has passed** (at Step 4) `ASO_DATE_PASSED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.date` and `params.today`: a new request with a current date is needed |

**E7: Disbursement outside the season** (at Step 4) `ASO_SEASON_INVALID` (BR-ASO-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.product` and `params.month` |

**E8: The rate changed since the quote** (at Step 4) `ASO_TERMS_CHANGED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason` `RATE` and `params.rateBps`: the Board's agreement changed the rate at that date; a new request is needed |

**E9: Member not active** (at Step 4) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status` |

**E10: Reference already used** (at Step 5) `ASO_REQUEST_REFERENCE_DUPLICATE` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (another loan of the company, any status, holds the reference; the database's unique index is the backstop) |

#### Alternative Flows

**A1: An unfavourable analysis** (at Step 4) (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `DESFAVORABLE`: the loan ends `RECHAZADO` with its analysis and reference, no round, no fingerprint; the log row is flagged; the quote's terms are kept for history |

**A2: The creator is not the analyst** (at Step 3) (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The creator, and everyone who changed the quote, is barred from analysing it (E11): creator, analyst and decider are three distinct people; the decider (UC-ASO-045) is also someone else (BR-APR-002) |

**A3: Someone else changed the quote** (at Step 6) (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A person who changed the quote (UC-ASO-041) without creating it is noted on the round as an editor too: the engine bars them from approving and from rejecting it as it bars the creator (BR-APR-002); each distinct person is noted once |


#### API Endpoint

`POST /api/v1/association/loans/{id}/receive`: synchronous. Body: `{requestReference, analysisResult, analysisText}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.receive`).

**E11: The caller wrote the quote** (at Step 3, after the status check) `APR_SEGREGATION_OF_DUTIES` (BR-ASO-017, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `VALIDATE` and `params.role` `EDITOR` when the caller created the quote or changed it (UC-ASO-041), for a favourable and an unfavourable analysis alike, an `ADMIN` holding every code included; nothing is written (no round, no analysis, the version unchanged). The database's guard refuses the same write if the service is bypassed |

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `ASO_DATE_PASSED` (422), `ASO_SEASON_INVALID` (422), `ASO_TERMS_CHANGED` (409), `ASO_MEMBER_NOT_ACTIVE` (422), `ASO_REQUEST_REFERENCE_DUPLICATE` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-044-01 | A favourable analysis submits the round and notes the creator | A quote created by user A; user B holds `association_loan.analyze` | B receives it with a reference and `FAVORABLE` | `200` | `EN_APROBACION`; `analystId` B; `creditRoundId` is an `OPEN` `ASOC_CREDIT` round whose history holds the `SUBMIT` step by B and an `EDIT` by A; `member_fingerprint` is 64 hexadecimal characters and is neither the name nor the employer code; `association_loan.receive` audited; the version is 2 | api |
| TC-ASO-044-02 | An unfavourable analysis ends the request with no round | A quote | `DESFAVORABLE` with a text | `200` | `RECHAZADO`; the analysis and reference stored; no round for the loan; no fingerprint; the log row is flagged; the terms and folio kept; UC-ASO-041 and UC-ASO-058 now answer `ASO_LOAN_STATUS_INVALID` | api |
| TC-ASO-044-03 | A duplicate request reference | Loan 1 received with "REF-1"; a second quote; another company with its own "REF-1" | Receive the second with "REF-1"; with "REF-2"; the other company's loan with "REF-1" | `409`; `200`; `200` | `ASO_REQUEST_REFERENCE_DUPLICATE`; the second loan stays `COTIZACION` after the refusal; references are unique per company | api |
| TC-ASO-044-04 | The planned date has passed | A quote for a date; the clock moved one day past it | Receive it | `422` | `ASO_DATE_PASSED` with `params.date` and `params.today`; the loan stays `COTIZACION`; an unfavourable analysis of the same loan is still recorded | api |
| TC-ASO-044-05 | A Board agreement changed the rate since the quote | A quote for a date two weeks ahead at a band's agreement 1450; a new agreement 1500 effective a week ahead (UC-ASO-012) | Receive it | `409` | `ASO_TERMS_CHANGED` with `params.reason` `RATE` and `params.rateBps` 1500; the loan stays `COTIZACION`, with its stored rate 1450; a new quote takes 1500 | api |
| TC-ASO-044-06 | The season and the member still hold | A `BONO14` loan whose stored date is in an `AGUINALDO` month (written by the owner role: a stored date's season never changes after the quote, and the date check runs first, so the season is a second line of defence the API cannot reach); a member made `INACTIVO` after the quote | Receive each as `FAVORABLE` | `422`; `422` | `ASO_SEASON_INVALID` with `params.month`; `ASO_MEMBER_NOT_ACTIVE` with `params.status`; no round opened | api |
| TC-ASO-044-07 | Only a quote is received | Loans `EN_APROBACION`, `APROBADO`, `RECHAZADO`, `DESCARTADO` | Receive each | `409` each | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `RECEIVE`; nothing changes; a second round is never opened | api |
| TC-ASO-044-08 | Version, body, permission, tenant | A quote; a user holding `association_loan.create` only; another company's loan | A stale `If-Match`; none; no reference; a result `QUIZAS`; a text of 1001 characters; the creator-only user; the other company's loan | `412`; `428`; `400`; `400`; `400`; `403`; `404` | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `VALIDATION_FAILED`; `AUTH_FORBIDDEN` with `params.permission` `association_loan.analyze`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-044-09 | The creator is barred from analysing, whatever the result | A quote created by a user holding `association_loan.create` and `.analyze`; an `ADMIN` who created another quote | The creator receives it `FAVORABLE`; `DESFAVORABLE`; the `ADMIN` receives their own; a second `ADMIN` receives it | `422`; `422`; `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `VALIDATE` and `params.role` `EDITOR`; the loan stays `COTIZACION`, its version unchanged, no round, no analyst; the second administrator, a stranger to the quote, may analyse it | api |
| TC-ASO-044-10 | The audit event and the log carry no free text | A reception with an analysis text and a reference | Read the audit event and the log row of `association_loan.receive` | Rows | The folio, the result, the reference, the route and the actor are there; the analysis text is in neither; the unfavourable row is flagged | api |
| TC-ASO-044-11 | The database keeps the status | A `COTIZACION` loan | As the owner role: set `EN_APROBACION` with no round; with no analyst; with no fingerprint; set `EN_LIBERACION`, `AUTORIZADO`, `VIGENTE` and `PAGADO` | Each refused | The guard's messages (this stage's guard fails closed on the later statuses; the status checks need the analyst, the analysis and the request reference from `EN_APROBACION`) | api |
| TC-ASO-044-12 | Whoever changed the quote is noted on the round as an editor | A quote created by A and changed (UC-ASO-041) by B, who holds `association_loan.create` and `association_credit.approve`; user C holds `association_loan.analyze` | C receives it with `FAVORABLE` | `200` | The round's steps are the `SUBMIT` by C and one `EDIT` each by A and B; a quote nobody else changed has the creator's `EDIT` only; the log and the audit event carry no new field | api |
| TC-ASO-044-13 | Whoever changed the quote is barred from analysing it | A quote created by A and changed (UC-ASO-041) by B, both holding `association_loan.analyze`; C holds it too and wrote nothing | B receives it `FAVORABLE` and `DESFAVORABLE`; C receives it; with the roles of two quotes reversed, A and B each receive | `422`; `422`; `200`; `422` | `APR_SEGREGATION_OF_DUTIES` with `params.step` `VALIDATE` and `params.role` `EDITOR`; nothing written by a refusal; C's reception opens the round | api |
| TC-ASO-044-14 | A wrong status answers its own code first | A quote its creator holding `association_loan.analyze` wrote, then discarded | The creator receives it | `409` | `ASO_LOAN_STATUS_INVALID` with `params.action` `RECEIVE` (the status check comes before the segregation check) | api |
| TC-ASO-044-15 | Creator, analyst and decider are three distinct people | A quote created by A, analysed by B, with C holding `association_credit.approve` (A and B hold it too) | A approves; B approves; C approves | `422`; `422`; `200` | `APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR`; `SUBMITTER`; the loan `APROBADO` | api |
| TC-ASO-044-16 | The database keeps the analyst none of the quote's authors | A `COTIZACION` loan, its creator and a person who changed it (the guard's `authors`) | As the owner role: the creator writes a favourable analysis with their own round; an unfavourable one; the editor writes either; a stranger writes the unfavourable one | Refused; refused; refused; accepted | The guard's "analyst is not an author of the quote"; `authors` keeps the creator then the editor (service check bypassed; test `AssociationLoanDatabaseTest`) | api |
| TC-ASO-044-17 | The analysis by another person on screen | A quote of the operator, who also holds `association_loan.analyze` | The operator receives it; the analyst receives it; a repeated reference; an unfavourable analysis | Screen | `APR_SEGREGATION_OF_DUTIES` shown in the dialog; `En aprobación` with the route and the credit round; the repeated reference refused; `Rechazado` with the analysis (`aso.loans.spec.ts`) | e2e |
| TC-ASO-044-18 | The database keeps the analyst none of the authors when the authors hold a missing value | A `COTIZACION` loan whose `authors` hold a missing value (the guard switched off to write it) | As the owner role: the analyst writes a favourable analysis with its round; another person changes the quote | Refused; accepted, and they join `authors` | The guard's "the analyst is not an author of the quote": an unknown is never a stranger (`AssociationLoanDatabaseTest`) | db |

---
