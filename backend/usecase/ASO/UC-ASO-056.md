### UC-ASO-056: The data of a disbursement order's printable document

**Goal:** Give the browser the data of a loan's disbursement order to print, so the order the treasurer holds can never differ from the one the board authorised.

**Description:** The answer is JSON, never a PDF (ADR-0024; as UC-ASO-048): `loanId`, `folio`, `status`, `orderNumber` (`SD-YYYY-NNNNNN`), `loanNumber` (`PR-YYYY-NNNNNN`), `contractNumber`, `releasedAt`, `association` (the company's name as the books hold it), `member` (`number` and `name`), the approved terms (`product`, `amount`, `rateBps`, `termMonths`, `disbursedOn` the planned date, `purpose`), `methods` (the methods the order allows now: `CHEQUE` always, `ACH` and `ELECTRONICO` only while the member's bank details are verified and still the order's), `payee` (null when the member has none: `bankName`, `accountType`, `accountNumber`, `verified`, `changedSinceOrder`; **the number is masked for a caller without `association_member.bank_read` and whole for a holder of it**, as UC-ASO-052), `signatures` (each of the release's two: `seat`, `signerId`, `signedAt`), `termsHash` (the SHA-256 of the canonical approved terms, as UC-ASO-048's, so the order, the contract and the pagaré show one hash), `disbursement` (null while the order waits; once the loan is `VIGENTE` the live one: `number`, `method`, `disbursedOn`, `status`) and `notice` (`TEST_MODEL_PENDING_LEGAL_REVIEW`, V338's "Modelo de prueba · pendiente de revisión legal"; the wording is the web's). The order is read for a loan `AUTORIZADO` (waiting) or `VIGENTE` (a reprint after the payment); any other loan has no order. The account number never goes into an audit event, a log row or an error `params`. A read: nothing is written.

| Field | Value |
|---|---|
| Primary Actor | The treasurer (`association_disbursement.read`) |
| Trigger | "Imprimir / PDF" on a disbursement order |

**Preconditions:** Permission `association_disbursement.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-021, BR-ASO-004, BR-ASO-020

**Prototype:** V338's association layer (`ASOC338` L28380-28402 the order; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate change that **no PDF is made on the server** (ADR-0024, the coordinator's ruling of 2026-12-19): the web prints the data this use case answers.

**Counts:** none (one loan).

**Implementation Status:** Backend implemented (S4 stage 3, 2026-12-20): `AssociationDisbursementOrderService.document`, `GET /api/v1/association/disbursement-orders/{loanId}/document`, `AssociationDisbursementApiTest` (TC-ASO-056-01..06); web pending (stage 4: the screen is built, 2026-12-20, and its e2e cases are written, not yet run). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/disbursement-orders/{loanId}/document` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the loan and checks that it has an order (`AUTORIZADO` or `VIGENTE`) |
| 4 | System | System reads the member, the company's name, the signatures and, for a `VIGENTE` loan, the live disbursement; masks the account number unless the caller holds `association_member.bank_read`; computes `termsHash` and `methods` |
| 5 | System | System answers `200` with the order's data; the web prints it |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_disbursement.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Loan not found** (at Step 2) `RESOURCE_NOT_FOUND` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's; `loanId` not a UUID) |

**E4: The loan has no order** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `DOCUMENT`: the order exists from the second signature (`AUTORIZADO`), and a loan `RECHAZADO`, `PAGADO` or earlier than the release has none |

#### Alternative Flows

**A1: A transfer is not offered** (at Step 4) (BR-ASO-004, BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `methods` is `["CHEQUE"]` while the member's details are missing, unverified or changed since the order |

#### API Endpoint

`GET /api/v1/association/disbursement-orders/{loanId}/document`: synchronous, JSON (`application/json`). No query parameters, no `Idempotency-Key`, no `If-Match`, no list. Not audited (a read).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-056-01 | The order of an authorised loan | A loan `AUTORIZADO` with two signatures and verified bank details | `GET` as the treasurer | `200` | The numbers `SD-` and `PR-`, the member's number and name, the approved terms, the two signatures in order, `disbursement` null, `methods` all three, `notice` `TEST_MODEL_PENDING_LEGAL_REVIEW`, no wording text; the answer is JSON, never a file | api |
| TC-ASO-056-02 | The account number and the methods | The same loan; a second whose details were changed after the release; a third whose member has none | `GET` as a holder of `bank_read` and as a reader | `200` | `0001234567` and `****4567`; `methods` `["CHEQUE"]` and `payee.changedSinceOrder` true for the second; `payee` null and only `CHEQUE` for the third; the number is in no audit event or log row | api |
| TC-ASO-056-03 | The terms hash | The same loan; a second with one different term | Read both twice | `200` | The hash equals UC-ASO-048's of the same loan, is stable between reads, differs for the second loan and does not change when the purpose or a number does | api |
| TC-ASO-056-04 | A reprint after the payment | The loan disbursed (`VIGENTE`) | `GET` | `200` | `disbursement` holds `number` `DS-YYYY-NNNNNN`, the method, the date and the status `REGISTRADO`; the payee and the signatures as at the release | api |
| TC-ASO-056-05 | Status gates | Loans `APROBADO`, `EN_LIBERACION`, `RECHAZADO` | `GET` each | `409` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `DOCUMENT` | api |
| TC-ASO-056-06 | Permission, gate, tenant | A user without `association_disbursement.read`; a company without settings; another company's loan; a loan id that is no UUID | `GET` as each | `403`; `409`; `404`; `404` | `AUTH_FORBIDDEN` with `params.permission` `association_disbursement.read`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; no audit event is written by any read | api |
| TC-ASO-056-07 | On screen: the order prints from the API's data | A loan `AUTORIZADO` with verified details; then disbursed | The treasurer opens the order and prints; the accountant opens it; the treasurer reloads after the payment | The numbers, the test-model notice, the two signatures and the hash show; the print runs once; the number is whole for the treasurer and masked for the accountant; after the payment the order shows the `DS-` number (`aso.disbursements.spec.ts`) | | e2e |

---
