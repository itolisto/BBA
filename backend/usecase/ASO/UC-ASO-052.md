### UC-ASO-052: "Desembolso de préstamos": the disbursement orders waiting in Treasury

**Goal:** Show Treasury the orders of loans that are authorised and not yet paid out, with the payee's bank details, so the treasurer can pick one and record its disbursement.

**Description:** A list of the loans `AUTORIZADO` (an order is waiting exactly while its loan is `AUTORIZADO`: a loan with a live disbursement is `VIGENTE`, one whose disbursement was voided is `AUTORIZADO` again and its order waits anew). Offset paging with a total. Filters `memberId` and `product` (repeatable). Default sort: the release's date descending (the newest order first), then id; sortable by `releasedAt`, `orderNumber`, `amount`, `disbursedOn` and `memberName`. Each row: `loanId`, `orderNumber` (`SD-YYYY-NNNNNN`), `loanNumber` (`PR-YYYY-NNNNNN`), `folio`, `memberId`, `memberNumber`, `memberName`, `memberActive` (the member is `ACTIVO` now), `product`, `amount` (the approved amount), `disbursedOn` (the planned date), `releasedAt` (the second signature's time), `payee` (null when the member has no bank details: `bankName`, `accountType`, `accountNumber`, `verified` and `changedSinceOrder`) and `version` (the loan's). **The account number is masked for a caller without `association_member.bank_read`** (`****` and at most its last four characters, BR-ASO-004; the same function the member screens use) **and whole for a holder of it** (the treasurer needs it to make a transfer; `TESORERIA` and `ADMIN` hold it in the demo association). `verified` is the member's bank verification as it stands now (BR-ASO-004); `changedSinceOrder` is true when the member's current payee fingerprint (the SHA-256 of the bank code, the type and the number, the function UC-ASO-050 froze at the release) is no longer the order's, in which case a transfer is refused (`ASO_PAYEE_CHANGED`) until a new release. The number never goes into an audit or log param, an error `params` or the disbursement row, and the order's fingerprint is never in the answer. A read: nothing is written and nothing is audited.

| Field | Value |
|---|---|
| Primary Actor | The treasurer (`association_disbursement.read`) |
| Trigger | Opening "Desembolso de préstamos" in the Treasury menu |

**Preconditions:** Permission `association_disbursement.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-021, BR-ASO-004, BR-ASO-020

**Prototype:** V338's association layer (`ASOC338` L14496 the second entry of the Treasury group, L28380-28402 the orders and the form; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement").

**Counts:** none stored: the orders waiting are few (the partial index `association_loan_orders_ix` serves the list), so the total is a measured `COUNT` over it (db/CLAUDE.md, "Counters", the last rule).

**Implementation Status:** Backend implemented (S4 stage 3, 2026-12-20): `AssociationDisbursementOrderService.list`, `GET /api/v1/association/disbursement-orders`, `AssociationDisbursementApiTest` (TC-ASO-052-01..06); web pending (stage 4: the screen is built, 2026-12-20, and its e2e cases are written, not yet run). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/disbursement-orders` with the filters, the page and the sort |
| 2 | System | System runs the checks of "Every authenticated request" and validates the query |
| 3 | System | System reads the loans `AUTORIZADO` with their member, in the requested order, and `size + 1` rows |
| 4 | System | For each row System reads the member's bank details, masks the number unless the caller holds `association_member.bank_read`, and compares the member's current payee fingerprint with the loan's |
| 5 | System | System answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_disbursement.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: A bad query** (at Step 2) `QUERY_PARAM_INVALID, SORT_FIELD_INVALID, PAGE_SIZE_INVALID` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: an unknown parameter, a `memberId` that is not a UUID, a `product` outside the four; a `sort` outside the whitelist (`params.field`); a `size` above 200 or below 1 |

#### Alternative Flows

**A1: A member without bank details** (at Step 4) (BR-ASO-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `payee` is null: only a cheque can pay the order (UC-ASO-053 refuses a transfer with `ASO_BANK_MISSING`) |

**A2: Nothing waits** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with an empty `data` and `hasNext` false |

#### API Endpoint

`GET /api/v1/association/disbursement-orders?memberId=&product=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200, 50 by default); filter whitelist `memberId`, `product` (repeatable); sort whitelist `releasedAt`, `orderNumber`, `amount`, `disbursedOn`, `memberName`, default `-releasedAt`, then the loan's id. No `Idempotency-Key`, no `If-Match`. Not audited (a read).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-052-01 | The orders waiting, newest first | Three loans `AUTORIZADO` released at different times (two at the same instant); a loan `EN_LIBERACION`, a `VIGENTE` one and a `RECHAZADO` one | `GET` | `200` | Only the three, by `releasedAt` descending, ties by id; each row has `orderNumber` `SD-YYYY-NNNNNN`, `loanNumber`, the member's number and name, the approved amount and the planned date; no fingerprint in the answer | api |
| TC-ASO-052-02 | A voided disbursement puts the order back | A loan `VIGENTE` whose disbursement is then voided (UC-ASO-054) | `GET` before and after | `200` | The order is absent while the loan is `VIGENTE` and present again once it is `AUTORIZADO` | api |
| TC-ASO-052-03 | The account number is masked without `bank_read` | An order of a member with verified details `0001234567`; a caller with `association_disbursement.read` only; one holding `association_member.bank_read` too | `GET` as each | `200` | `****4567` for the first, `0001234567` for the second; `payee.verified` true; the number is in no audit event, log row or error | api |
| TC-ASO-052-04 | The payee as it stands now | An order whose member's bank details are changed after the release; another whose member has none | `GET` | `200` | `changedSinceOrder` true and `verified` false for the first; `payee` null for the second; the member `INACTIVO` shows `memberActive` false | api |
| TC-ASO-052-05 | Filters, sort, paging and invalid values | Orders of two members and products | `?memberId=`; `?product=` repeated; `?sort=-amount`; `?sort=name`; `?memberId=x`; `?size=201`; `?page=2&size=1` | `200`; `200`; `200`; `400`; `400`; `400`; `200` | Only matching rows; `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; ties break by id | api |
| TC-ASO-052-06 | Permission, gate and tenant | A user holding `association_loan.read` only; a company without settings; two companies | `GET` as each | `403`; `409`; only the caller's orders | `AUTH_FORBIDDEN` with `params.permission` `association_disbursement.read`; `ASO_NOT_ENABLED`; no foreign order | api |
| TC-ASO-052-07 | On screen | The treasurer opens "Desembolso de préstamos" | Read the list | The orders with their members, amounts and the payee, the number whole for the treasurer, masked for the accountant (`aso.disbursements.spec.ts`) | | e2e |

---
