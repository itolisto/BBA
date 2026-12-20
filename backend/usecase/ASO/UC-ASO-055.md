### UC-ASO-055: "Autorizaciones de crédito": the credits the caller may decide

**Goal:** Show the approver the credits waiting for a decision and which of them they may decide, so a person is never offered a decision they will be refused.

**Description:** The open `ASOC_CREDIT` rounds as the caller sees them (`Approvals.open`), joined to their loans in `EN_APROBACION`. Each row: `kind` (`CREDIT`; stages S5 and later add `RELEASE` and `EXCEPTION` rows to the same list by `kind`), `loanId`, `folio`, `memberNumber`, `memberName`, `product`, `amount`, `route` (`GERENCIA` or `JUNTA`, computed from the limit in force now, BR-ASO-016), `analystId` and `analystName`, `openedAt` (the date of the reception), `version` (the loan's, for `If-Match`), `barredAs` (`SUBMITTER`, `EDITOR` or null: null when the engine would take the decision from the caller) and `mayDecide` (true when the caller holds the route's permission and `barredAs` is null). A row is listed whatever the caller's permission, so a Gerencia approver sees the Junta's credits (`mayDecide` false, `barredAs` null) too. Offset paging, default sort oldest opened first (`openedAt`), then id; filters `kind` and `mayDecide`; sortable by `openedAt`, `folio`, `amount`. Permission is any of the two credit codes: the controller is `@AuthenticatedOnly` and the service refuses a caller holding neither with `AUTH_FORBIDDEN` and `params.permission` `association_credit.approve`.

| Field | Value |
|---|---|
| Primary Actor | Approver of a credit (`association_credit.approve` or `association_credit.approve_unlimited`) |
| Trigger | Opening "Autorizaciones de crédito" |

**Preconditions:** The caller holds `association_credit.approve` or `association_credit.approve_unlimited`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-016, BR-ASO-017, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42359-42410, L42059-42093; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes.

**Counts:** none (hasNext; the company's open rounds are tens, read whole by `Approvals.open`, and the page is cut in the service).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/approvals?kind=&mayDecide=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request", validates the query and checks that the caller holds one of the two credit codes |
| 3 | System | System reads the open `ASOC_CREDIT` rounds with `Approvals.open` (the caller's `barredAs`) and the loans, member and analyst they name |
| 4 | System | System computes each route from the limit in force and each `mayDecide`, sorts and cuts the page |
| 5 | System | System answers `200` with `items` and `page` |

#### Error Flows

**E1: The caller holds neither credit code** (at Step 2) `AUTH_FORBIDDEN` (BR-ASO-016)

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
| 1 | System | `400` with `params.param`: an unknown parameter, a `kind` outside the enum, a `mayDecide` that is not a boolean |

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


#### API Endpoint

`GET /api/v1/association/approvals?kind=&mayDecide=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `kind` (`CREDIT`), `mayDecide`; sort whitelist `openedAt`, `folio`, `amount`, default `openedAt` ascending (the oldest first), then the loan's id. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-055-01 | The open credits with their route, oldest first | Three loans `EN_APROBACION` received on different days; one `APROBADO` | C (`approve` and `approve_unlimited`) reads the list | `200` | Only the three open credits; the oldest first; a tie of `openedAt` breaks by the loan's id; each row has the folio, the member's number and name, the product, the amount, the route from the limit now, the analyst and `version` | api |
| TC-ASO-055-02 | `mayDecide` and `barredAs` | A credit under the limit created by A and analysed by B; one above the limit; C holds `approve` only; B holds `approve` | C reads; B reads; A (a custom profile with `approve`) reads | `200` | For C: the first credit `barredAs` null and `mayDecide` true; the second `barredAs` null and `mayDecide` false (above the authority). For B: `barredAs` `SUBMITTER` and `mayDecide` false on the first. For A: `barredAs` `EDITOR` | api |
| TC-ASO-055-03 | The route follows the limit | A credit of Q50,000.00; the limit lowered below it | Read before and after | `200` | `route` `GERENCIA`, then `JUNTA`; `mayDecide` for C follows | api |
| TC-ASO-055-04 | A decided credit leaves the list | An open credit | Approve it; reject another | `200` | Neither is listed any more | api |
| TC-ASO-055-05 | Sort, ties, filters and invalid values | Two credits received the same day | `?sort=-amount`; `?sort=name`; `?kind=RELEASE`; `?mayDecide=yes`; `?mayDecide=true`; `?size=201`; `?foo=1` | `200`; `400`; `400`; `400`; `200`; `400`; `400` | `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `?mayDecide=true` holds only the rows the caller may decide | api |
| TC-ASO-055-06 | Permission, gate and tenant | A user holding neither credit code; a company without settings; two companies | `GET` as each | `403`; `409`; no foreign rows | `AUTH_FORBIDDEN` with `params.permission` `association_credit.approve`; `ASO_NOT_ENABLED`; the list holds only the caller's company's credits | api |

---
