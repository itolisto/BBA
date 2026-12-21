### UC-ASO-048: The data of a loan's printable document

**Goal:** Give the browser the data of a loan's request, contract or pagaré to print, so the document can never differ from the approved terms.

**Description:** Path `kind`: `SOLICITUD` (the request), `CONTRATO` (the contract) or `PAGARE` (the pagaré with its plan annex). **The answer is JSON, never a PDF** (ADR-0024): `kind`, `loanId`, `folio`, `status`, `requestReference`, `contractNumber` (null for `SOLICITUD` before the approval), `promissoryNumber`, `issuePlace`, `paymentPlace` (the pagaré's, null otherwise), `documentDate` (the reception's date for `SOLICITUD`, the approval's for `CONTRATO`, the pagaré's issue date for `PAGARE`), `association` (the company's name as the books hold it), `member` (`number` and `name` as the books hold them), the approved terms (`product`, `amount`, `rateBps`, `band`, `policy`, `method`, `termMonths`, `fee`, `disbursedOn`, `maturityOn`, `dayBase`, `purpose`), `plan` (`instalments` and `totals` as UC-ASO-043's; the stored plan once approved, the computed one before), `termsHash` and `notice` (the code `TEST_MODEL_PENDING_LEGAL_REVIEW`: the web prints "Modelo de prueba · pendiente de revisión legal"). **The server sends codes and data, never the document's wording**: the texts of the request, the contract and the pagaré are the web's, translated there. `termsHash` is the lowercase hexadecimal SHA-256 of the canonical approved terms: the UTF-8 bytes of a compact JSON object (no spaces) with the keys in alphabetical order `amount`, `band`, `dayBase`, `disbursedOn`, `fee`, `maturityOn`, `memberId`, `method`, `overrides` (`[{number, payment}]` by number, `[]` when none), `policy`, `product`, `rateBps`, `termMonths`, integers as decimal digits, dates as ISO, an absent value as `null`; the free texts and the numbers are not in it. The three documents of one loan carry the same hash, which the print view puts in its footer. **Status gates** (BR-ASO-018): `SOLICITUD` from `EN_APROBACION` (and every later status but `RECHAZADO` and `DESCARTADO`); `CONTRATO` from `APROBADO`; `PAGARE` only once issued (UC-ASO-047); any other combination is `ASO_LOAN_STATUS_INVALID` (409, `params.status`, `params.action` `DOCUMENT`, `params.kind`); an unknown `kind` is `VALIDATION_FAILED`. Because the print view renders only this answer, a printed document cannot differ from the approved terms. A read: not audited. Provisional: the print view instead of a PDF (log line 2026-12-19).

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | "Imprimir / PDF" on the request, the contract or the pagaré |

**Preconditions:** Permission `association_loan.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-015, BR-ASO-018

**Prototype:** V338's association layer (`ASOC338` L42161-42189 the documents, L42377-42380 the contract and the pagaré; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate change that **no PDF is made on the server** (ADR-0024, the coordinator's ruling of 2026-12-19): the web prints the data this use case answers ("Imprimir / PDF"); V338's texts are marked "Modelo de prueba · pendiente de revisión legal" and are the web's.

**Counts:** none (one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/loans/{id}/documents/{kind}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates `kind` |
| 3 | System | System reads the loan and checks that its status allows the document (BR-ASO-018) |
| 4 | System | System reads the member's number and name, the company's name and the plan (stored or computed), and computes `termsHash` |
| 5 | System | System answers `200` with the document's data; the web prints it |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Loan not found, unknown kind** (at Step 2) `RESOURCE_NOT_FOUND, VALIDATION_FAILED` (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's); `400` with the field error `kind` `NOT_ALLOWED_VALUE` |

**E4: The status does not allow the document** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, `params.action` `DOCUMENT` and `params.kind`: the request before `EN_APROBACION`, the contract before `APROBADO`, the pagaré before its issue, any document of a `RECHAZADO` or `DESCARTADO` loan |

#### Alternative Flows

**A1: The pagaré with its plan annex** (at Step 4) (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `PAGARE` carries the places, the number and the plan, the annex the web prints after the note |

**A2: A request in approval** (at Step 4) (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `SOLICITUD` of an `EN_APROBACION` loan prints the computed plan, with no contract nor pagaré number |


#### API Endpoint

`GET /api/v1/association/loans/{id}/documents/{kind}`: synchronous, JSON (`application/json`), `kind` in `SOLICITUD`, `CONTRATO`, `PAGARE`. No query parameters, no `Idempotency-Key`, no `If-Match`, no list. Not audited (a read).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `ASO_LOAN_STATUS_INVALID` (409), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-048-01 | The request, the contract and the pagaré of an approved loan | A loan `APROBADO` with its pagaré | `GET` each of the three kinds | `200` | Each answer has the approved terms, the member's number and name, the company's name, the plan equal to UC-ASO-043's stored plan, `notice` `TEST_MODEL_PENDING_LEGAL_REVIEW` and no wording text; `PAGARE` carries `PG-YYYY-NNNNNN`, the places and the issue date; `CONTRATO` the `CT-` number and the approval date; the answer is JSON, never a file | api |
| TC-ASO-048-02 | The terms hash | The same loan | Read the three documents twice; compute SHA-256 of the canonical terms in the test; a second loan with one different term | `200` | The three carry the same `termsHash`, stable between reads, equal to the independently computed lowercase hexadecimal SHA-256; the second loan's differs; the hash does not change when the purpose or the numbers do | api |
| TC-ASO-048-03 | Status gates | Loans `COTIZACION`, `EN_APROBACION`, `APROBADO` with no pagaré, `RECHAZADO`, `DESCARTADO` | Every kind on each | `200` for `SOLICITUD` on `EN_APROBACION` and `APROBADO`, `CONTRATO` and (issued) `PAGARE` from `APROBADO`; else `409` | `ASO_LOAN_STATUS_INVALID` with `params.status`, `params.action` `DOCUMENT` and `params.kind`; a `COTIZACION` has no document; a `PAGARE` before its issue is refused | api |
| TC-ASO-048-04 | The document equals the approved terms | A loan approved at a rate; a Board agreement then changes the band's rate | `GET` the contract after the agreement | `200` | The rate, the plan and the hash are the approved ones, not the table's now | api |
| TC-ASO-048-05 | Unknown kind, permission, gate, tenant, no audit | An approved loan; a user without `association_loan.read`; a company without settings; another company's loan | `kind` `SOBRE`; as each | `400`; `403`; `409`; `404` | `VALIDATION_FAILED` with the field error `kind`; `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND`; no audit event is written by any read | api |
| TC-ASO-048-06 | The documents print from the API's data | A loan `EN_LIBERACION` with its pagaré | "Imprimir" the contract, the pagaré and the request; the pagaré's answer with another terms hash; an unknown kind | Screen | The test-model notice, the numbers, the parties, the plan and the hash; one print; a mismatched hash is not printed; an unknown kind is an error (`aso.loans.spec.ts`) | e2e |
| TC-ASO-048-07 | A quote has no document | A quote | Open the contract's print route | Screen | The status error is shown and nothing is printed (`aso.loans.spec.ts`) | e2e |

---
