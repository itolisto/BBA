### UC-ASO-055: "Autorizaciones de crédito": the credits the caller may decide and the releases to sign

**Goal:** Show the approver the credits waiting for a decision, and the seat holder the releases waiting for a signature, and which of them the caller may take, so a person is never offered a decision they will be refused.

**Description:** The open `ASOC_CREDIT` rounds as the caller sees them (`Approvals.open`), joined to their loans in `EN_APROBACION`, and, from S4 stage 2, the open `ASOC_RELEASE` rounds joined to their loans in `EN_LIBERACION`; S5 adds `EXCEPTION` rows to the same list by `kind`. A caller holding a credit code sees the `CREDIT` rows; a caller holding a seat code sees the `RELEASE` rows (all of them, whatever the seat): the kinds follow the caller's codes. Each row: `kind` (`CREDIT` or `RELEASE`), `loanId`, `folio`, `memberNumber`, `memberName`, `product`, `amount`, `route` (`GERENCIA` or `JUNTA`, computed from the limit in force now, BR-ASO-016), `analystId` and `analystName`, `openedAt` (the date of the reception), `version` (the loan's, for `If-Match`), `barredAs` (`SUBMITTER`, `EDITOR`, `VALIDATOR` or null: null when the engine would take the step from the caller; `VALIDATOR` only on a release the caller has signed as the first signer) and `mayDecide` (for a credit: true when the caller holds the route's permission and `barredAs` is null; for a release: true when `barredAs` is null and `seats` is not empty). **A `RELEASE` row** carries the same loan fields with `route` null and `analystId` and `analystName` the credit's, `openedAt` the day the signed pagaré was filed, plus `nextStep` (`VALIDATE` for the first signature, `APPROVE` for the second), `signedSeats` (the seats already signed, in order: `PRESIDENCIA`, `VICEPRESIDENCIA`, `TESORERIA`) and `seats` (the seats the caller holds that have not signed: the ones they may sign as, empty when `mayDecide` is false for want of a seat); a `CREDIT` row has `nextStep` null and `signedSeats` and `seats` empty. A row is listed whatever the caller's permission, so a Gerencia approver sees the Junta's credits (`mayDecide` false, `barredAs` null) too. Offset paging, default sort oldest opened first (`openedAt`), then id; filters `kind` and `mayDecide`; sortable by `openedAt`, `folio`, `amount`. Permission is any of the five deciding codes, the two credit codes and the three seat codes (`association_release.sign_presidency`, `association_release.sign_vice_presidency`, `association_release.sign_treasury`): the controller is `@AuthenticatedOnly` and the service refuses a caller holding none of them with `AUTH_FORBIDDEN` and `params.permission` `association_credit.approve`.

| Field | Value |
|---|---|
| Primary Actor | Approver of a credit (`association_credit.approve` or `association_credit.approve_unlimited`) or seat holder (`association_release.sign_*`) |
| Trigger | Opening "Autorizaciones de crédito" |

**Preconditions:** The caller holds one of the two credit codes or one of the three seat codes.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-016, BR-ASO-017, BR-ASO-020, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42359-42410, L42059-42093; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes.

**Counts:** none (hasNext; the company's open rounds are tens, read whole by `Approvals.open`, and the page is cut in the service).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/approvals?kind=&mayDecide=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request", validates the query and checks that the caller holds one of the five deciding codes |
| 3 | System | System reads the open `ASOC_CREDIT` rounds (for a caller with a credit code) and `ASOC_RELEASE` rounds (for a caller with a seat code) with `Approvals.open` (the caller's `barredAs`), the loans, member and analyst they name and, for a release, its signatures |
| 4 | System | System computes each route from the limit in force and each `mayDecide`, sorts and cuts the page |
| 5 | System | System answers `200` with `items` and `page` |

#### Error Flows

**E1: The caller holds none of the deciding codes** (at Step 2) `AUTH_FORBIDDEN` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_credit.approve` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid query** (at Step 2) `QUERY_PARAM_INVALID` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param`: an unknown parameter, a `kind` outside `CREDIT` and `RELEASE`, a `mayDecide` that is not a boolean |

**E4: Invalid sort** (at Step 2) `SORT_FIELD_INVALID` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.field` |

**E5: Page size** (at Step 2) `PAGE_SIZE_INVALID` (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### Alternative Flows

**A1: A credit the caller may not take** (at Step 4) (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller analysed or created the request: `barredAs` `SUBMITTER` or `EDITOR` and `mayDecide` false; the row stays listed with the reason |

**A2: A credit above the caller's authority** (at Step 4) (BR-ASO-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller holds `approve` only and the route is `JUNTA`: `barredAs` null and `mayDecide` false |


**A3: A release the caller may not take** (at Step 4) (BR-APR-002, BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller made the credit or filed the pagaré: `barredAs` `EDITOR` or `SUBMITTER` and `mayDecide` false; the caller signed it as the first signer: `barredAs` `VALIDATOR`, `seats` the other seats they hold (the engine still refuses the second signature, so `mayDecide` is false) |

**A4: A release already signed once** (at Step 4) (BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `nextStep` `APPROVE`, `signedSeats` holding the first seat; a holder of that seat only has `seats` empty and `mayDecide` false |

#### API Endpoint

`GET /api/v1/association/approvals?kind=&mayDecide=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `kind` (`CREDIT`, `RELEASE`), `mayDecide`; sort whitelist `openedAt`, `folio`, `amount`, default `openedAt` ascending (the oldest first), then the loan's id. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-055-01 | The open credits with their route, oldest first | Three loans `EN_APROBACION` received on different days; one `APROBADO` | C (`approve` and `approve_unlimited`) reads the list | `200` | Only the three open credits; the oldest first; a tie of `openedAt` breaks by the loan's id; each row has the folio, the member's number and name, the product, the amount, the route from the limit now, the analyst and `version` | api |
| TC-ASO-055-02 | `mayDecide` and `barredAs` | A credit under the limit created by A and analysed by B; one above the limit; C holds `approve` only; B holds `approve` | C reads; B reads; A (a custom profile with `approve`) reads | `200` | For C: the first credit `barredAs` null and `mayDecide` true; the second `barredAs` null and `mayDecide` false (above the authority). For B: `barredAs` `SUBMITTER` and `mayDecide` false on the first. For A: `barredAs` `EDITOR` | api |
| TC-ASO-055-03 | The route follows the limit | A credit of Q50,000.00; the limit lowered below it | Read before and after | `200` | `route` `GERENCIA`, then `JUNTA`; `mayDecide` for C follows | api |
| TC-ASO-055-04 | A decided credit leaves the list | An open credit | Approve it; reject another | `200` | Neither is listed any more | api |
| TC-ASO-055-05 | Sort, ties, filters and invalid values | Two credits received the same day | `?sort=-amount`; `?sort=name`; `?kind=EXCEPTION`; `?mayDecide=yes`; `?mayDecide=true`; `?size=201`; `?foo=1` | `200`; `400`; `400`; `400`; `200`; `400`; `400` | `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `?mayDecide=true` holds only the rows the caller may decide | api |
| TC-ASO-055-06 | Permission, gate and tenant | A user holding none of the five deciding codes; a company without settings; two companies | `GET` as each | `403`; `409`; no foreign rows | `AUTH_FORBIDDEN` with `params.permission` `association_credit.approve`; `ASO_NOT_ENABLED`; the list holds only the caller's company's credits | api |
| TC-ASO-055-07 | The releases to sign | Two loans `EN_LIBERACION` filed on different days; one `AUTORIZADO`; S1 holds the Presidencia's code, S2 the Tesorería's; U holds a credit code only | S1 reads; U reads | `200` | S1 sees the two releases oldest filed first (`kind` `RELEASE`, `nextStep` `VALIDATE`, no `signedSeats`, `seats` `["PRESIDENCIA"]`, `mayDecide` true, `route` null) and none of the credits or the authorised loan; U sees credits only; `?kind=RELEASE` and `?kind=CREDIT` filter | api |
| TC-ASO-055-08 | After the first signature | A release signed by S1 as `PRESIDENCIA` | S1 reads; S2 reads; S3 (also holding the Presidencia's code only) reads | `200` | For S1: `barredAs` `VALIDATOR`, `mayDecide` false; for S2: `nextStep` `APPROVE`, `signedSeats` `["PRESIDENCIA"]`, `seats` `["TESORERIA"]`, `mayDecide` true; for S3: `seats` empty, `mayDecide` false | api |
| TC-ASO-055-09 | The people who made the credit | A release whose creator, analyst, approver and filer each hold a seat code | Each reads | `200` | `barredAs` `EDITOR` for the creator, the analyst and the approver, `SUBMITTER` for the filer, `mayDecide` false, the row still listed | api |
| TC-ASO-055-10 | A decided release leaves the list | An open release | Authorise it with two signatures; reject another | `200` | Neither is listed any more | api |
| TC-ASO-055-11 | On screen: the list says why a row is not the caller's | A credit under the limit and one above it; a credit created and one analysed by `admin3@` | The Gerencia, the Junta and `admin3@` open "Autorizaciones de crédito"; "Solo las que puedo decidir" | The Gerencia takes the first and reads "Junta" with no action on the second; `admin3@` reads the `EDITOR` and `SUBMITTER` reasons and has no action; the filter leaves the barred rows out (`aso.approvals.spec.ts`) | | e2e |
| TC-ASO-055-12 | On screen: a release shows its next signature | A release `EN_LIBERACION`; then signed once by the Presidencia | The Presidencia and the Board's Tesorería open the list | "Primera firma" with "Firmar"; after the first signature the signer reads `VALIDATOR` and the other seat holder "Segunda firma" with the first seat named (`aso.approvals.spec.ts`) | | e2e |

---
