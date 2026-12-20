### UC-ASO-042: "Solicitudes y cobros": list loans

**Goal:** Show the association's loan requests, newest first, filtered by member, status and product.

**Description:** Offset paging with a total. Filters `memberId`, `status` (repeatable; any status of BR-ASO-015) and `product` (repeatable). Default sort: folio descending (the newest first), then id; sortable by `folio`, `status`, `product`, `amount`, `disbursedOn`, `memberName` and `createdAt`. Each row: `id`, `folio`, `status`, `memberId`, `memberNumber`, `memberName`, `product`, `amount`, `rateBps`, `termMonths` (null for a single payment), `disbursedOn`, `requestReference`, `contractNumber`, `approvalRoute`, `createdAt`, `version`. A loan's plan, history and text fields are in UC-ASO-043. Slice S5's collections and balances join the list with their stage ("cobros").

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | Opening "Solicitudes y cobros" |

**Preconditions:** Permission `association_loan.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-015

**Prototype:** V338's association layer (`ASOC338` L42359-42410, the loan's stages and its header; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes.

**Counts:** COUNT (justified: filtered by status, member and product on `association_loan` through its tenant-first indexes; a company's loans are a few thousand at most; `page.total`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/loans?memberId=&status=&product=&page=&size=&sort=` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the query |
| 3 | System | System reads the loans of the company with their member's number and name, ordered, `size + 1` rows |
| 4 | System | System answers `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid query** (at Step 2) `QUERY_PARAM_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param`: an unknown parameter, a repeated `memberId`, a `status` or `product` outside the enums, a malformed id |

**E4: Invalid sort** (at Step 2) `SORT_FIELD_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.field` |

**E5: Page size** (at Step 2) `PAGE_SIZE_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (`size` above 200 or below 1) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/loans?memberId=&status=&product=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `memberId`, `status` (repeatable), `product` (repeatable); sort whitelist `folio`, `status`, `product`, `amount`, `disbursedOn`, `memberName`, `createdAt`, default `-folio`, then the loan's id. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-042-01 | The default order: newest folio first | Five loans of two members in several statuses | `GET` | `200` | Folios descending; each row has the member's number and name; `page.total` is 5; no plan and no text fields on a row | api |
| TC-ASO-042-02 | Filters | Loans of members A and B, products and statuses mixed | `?memberId=A`; `?status=COTIZACION&status=APROBADO`; `?product=BONO14`; the three together | `200` | Only matching loans; repeated values are OR, different parameters AND; `total` follows the filters | api |
| TC-ASO-042-03 | Sort, ties, invalid values | Two loans of one status | `?sort=status`; `?sort=-amount`; `?sort=name`; `?status=OTRO`; `?memberId=x`; `?foo=1`; `?size=201`; `?page=2&size=2` | `200`; `200`; `400`; `400`; `400`; `400`; `400`; `200` | Ties break by id; `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `hasNext` true on page 1 of 2 | api |
| TC-ASO-042-04 | Permission, gate and tenant | Two companies; a user without `association_loan.read`; a company without settings | `GET` as each | `403`; `409`; no foreign rows | `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED`; the list holds only the caller's loans | api |
| TC-ASO-042-05 | The list, its order and filters on screen | Two members with a quote each, one discarded | Open "Solicitudes y cobros"; filter by member, status and product; open a row | Screen | Newest folio first; each filter narrows with the API's count; a row opens the loan (`aso.loans.spec.ts`) | e2e |

---
