### UC-ASO-043: Get a loan: terms, the plan, history

**Goal:** Read one loan with everything the loan screen shows: its terms, its plan, its decision and its history.

**Description:** The answer is `LoanResponse` (`id`, `folio`, `status`, `memberId`, `memberNumber`, `memberName`, `product`, `amount`, `rateBps`, `band`, `policy`, `vehicleNote`, `method`, `termMonths`, `fee`, `customInstalments`, `disbursedOn`, `maturityOn`, `dayBase`, `purpose`, `requestReference`, `analysisResult`, `analystId`, `approvedBy`, `approvedAt`, `approvalRoute`, `contractNumber`, `promissory` (`number`, `issuePlace`, `paymentPlace`, `issuedOn`; null while not issued), `creditRoundId`, `createdBy`, `createdAt`, `version`) plus `analysisText` (null before the reception), `route` (`GERENCIA` or `JUNTA`, computed from the limit in force now while the loan is `EN_APROBACION`, else null), `plan` (`source`, `instalments` as UC-ASO-030's rows and `totals`), `round` (the credit round: `id`, `status`, and its `steps` with `kind`, `actorId`, `at`; null before the reception) and `history` (the loan's rows of the association's log, newest first: `action`, `at`, `actorId`, `flagged` and `detail`, codes, numbers, dates and amounts only). **The plan is the stored one from `APROBADO` on** (`source` `STORED`: the rows written at the approval, never changed); before that, and in `RECHAZADO` and `DESCARTADO`, it is computed from the stored terms exactly as UC-ASO-030 would (`source` `COMPUTED`). `ETag` is the `version`. The member's identity hash, bank details and every other personal datum of the member stay out of the answer. **From S4 stage 2** the answer also carries `signedPromissory` (null until the signed pagaré is filed: `url` and `expiresAt`, a presigned `GET` link issued after `association_loan.read` and fresh at each read; `contentType`, `size`, `sha256`, `signedOn`, `contractSignedReference`, `uploadedBy`, `uploadedAt`), `releaseRound` (the `ASOC_RELEASE` round as `round` shows the credit's: `id`, `status` and its `steps`; null before the filing), `signatures` (one entry per signature in order: `seat`, `signerId`, `signedAt`, `actReference`; empty before the first), and, once authorised, `loanNumber` (`PR-YYYY-NNNNNN`), `orderNumber` (`SD-YYYY-NNNNNN`) and `releasedAt`; the payee fingerprint is never in the answer. `rejectedBy`, `rejectedAt` and `rejectionReason` are shown for a loan `RECHAZADO` (at the credit or at the release). **From S4 stage 3** the answer also carries `disbursement` (null until a disbursement is recorded; then the live one, and after a void the loan shows none: the voided ones are in `history`): `id`, `number` (`DS-YYYY-NNNNNN`), `method`, `bankAccountId`, `reference`, `disbursedOn`, `amount`, `receivableAccountId`, `entryId`, `status`, `createdBy`, `createdAt`, `version` (the `If-Match` of the disbursement's void, UC-ASO-054), and, once the loan is `VIGENTE`, `balance`, `interestDue`, `arrears` and `paymentsApplied` (cents and a count; null before the disbursement); the member's account number is never in the answer (UC-ASO-052 and UC-ASO-056 show it, masked or whole by `association_member.bank_read`). **From S5 stage 1 (specified 2026-12-20; the code follows in S5 stage 2)** the answer also carries, for a loan `VIGENTE` or `PAGADO`: `standing` (`balance`, `interestDue`, `arrears`, `paymentsApplied`, `instalmentsTaken`; null before the disbursement; the loan's own columns, which its live payments imply, BR-ASO-023), `payments` (the loan's payments, newest first, live and voided: `id`, `number` (`CB-YYYY-NNNNNN`), `kind`, `lotId`, `exceptionId`, `paidOn`, `reference`, `instalment`, `planned`, `requested`, `amount`, `interest`, `capital`, `reason`, `status`, `voidedAt`, `voidedBy`, `createdBy`, `createdAt`, `version` (the `If-Match` of the payment's void, UC-ASO-070)), `exceptions` (the loan's exceptions, newest first, with UC-ASO-073's fields), `openLot` (the lot `EMITIDO` or `ENVIADO` that holds the loan: `id`, `number`, `status`; or null) and `planSource` (`ORIGINAL`, or `REVISED` once an extra capital payment shortened the plan: the live plan is UC-ASO-078's, and `plan` stays the stored original, whose rows are never changed, BR-ASO-018, BR-ASO-023). `PAGADO` is final (BR-ASO-022); the payments' and the lot's `entryId` stay null until S6.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_loan.read` |
| Trigger | Opening a loan from "Solicitudes y cobros" |

**Preconditions:** Permission `association_loan.read`.

**Postconditions (Success):** Nothing is written.

**Implementation Status:** The live reads (`standing`, `payments`, `exceptions`, `openLot`, `planSource`) built (S5 stage B, 2026-12-20): api tests TC-ASO-043-12 and 043-13 in `AssociationLiveLoanApiTest`; web pending (S5 web built, 2026-12-20; its e2e case is written and not yet run). Numbering since 2026-12-21 (V338:Q17): `TIPO-YYYY-NNNNNN` from `NumberSequences` (migration `V20261219062400__aso_numbering`). UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): the credit round's steps and the loan's history rows give `actor` `{ id, name }` in place of `actorId` (`AsoLoanRecords.kt`, names read in one call from the company's user directory, `ActorDirectory`); tested in TC-ASO-043-01.

**Rules:** BR-ASO-013, BR-ASO-015, BR-ASO-018, BR-ASO-019, BR-ASO-020, BR-ASO-021, BR-ASO-022, BR-ASO-023, BR-ASO-026, BR-ASO-028, BR-AUD-005

**Revision UX-6 (designed 2026-12-21; the user's decision UX-6; BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional on the shape, Claude's recommendation, user pre-authorised 2026-12-21):** the credit round's `steps[]` and the loan's `history[]` give the person as `actor` `{ id, name }` instead of `actorId`; every write that answers the loan as this use case does carries the same. The page shows names, never ids.

**Prototype:** V338's association layer (`ASOC338` L42359-42410, the loan's stages and its header; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes.

**Counts:** none (one loan; its instalments are read whole).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/loans/{id}` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the loan with its member's number and name, its round and its log rows |
| 4 | System | System reads the stored instalments, or computes the plan from the terms (BR-ASO-013) |
| 5 | System | System answers `200` with the loan and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_loan.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Loan not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such loan, or another company's) |

#### Alternative Flows

**A1: An approved loan** (at Step 4) (BR-ASO-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `APROBADO` and later: the plan is the stored one; its rows equal the computed plan the loan showed before its approval |

**A2: A request in approval** (at Step 3) (BR-ASO-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `EN_APROBACION`: `route` is computed now from the limit, so it follows a lowered limit (BR-ASO-016) |


#### API Endpoint

`GET /api/v1/association/loans/{id}`: synchronous. Answers `200` with `ETag` (the version) and the loan. No `Idempotency-Key`, no `If-Match`, no list. The same answer serves the print and export views (UC-ASO-048, UC-ASO-057).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-043-01 | A quote shows its computed plan | A `COTIZACION` loan | `GET` | `200` | `plan.source` `COMPUTED`; the instalments equal UC-ASO-030's answer for the same terms; `route` is null; `round` is null; `history` has the `association_loan.quote` row | api |
| TC-ASO-043-02 | An approved loan shows its stored plan | A loan taken to `APROBADO` | `GET` | `200` | `plan.source` `STORED`; the instalments equal what the loan showed as `COMPUTED` before its approval; `approvalRoute`, `contractNumber`, `approvedBy` set; `round.status` `APPROVED` with its steps (`SUBMIT` by the analyst, `EDIT` by the creator, `APPROVE`) | api |
| TC-ASO-043-03 | The route follows the limit while in approval | A loan `EN_APROBACION` of Q50,000.00; the limit Q100,000.00, then lowered to Q40,000.00 (UC-ASO-014) | `GET` before and after | `200` | `route` `GERENCIA`, then `JUNTA` | api |
| TC-ASO-043-04 | The answer holds no personal datum beyond the member's number and name | A loan whose member has bank details and an identity hash | `GET` | `200` | No bank field, no identity hash, no work e-mail nor phone in the body | api |
| TC-ASO-043-05 | Permission, gate and tenant | Another company's loan; a user without `association_loan.read`; a company without settings | `GET` as each | `404`; `403`; `409` | `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN` with `params.permission` `association_loan.read`; `ASO_NOT_ENABLED` | api |
| TC-ASO-043-06 | The signed pagaré and the release | A loan `EN_LIBERACION` with one signature | `GET` | `200` | `signedPromissory` holds a link that downloads the bytes filed (its SHA-256 is `sha256`), `signedOn`, the reference and the filer; `releaseRound.status` `OPEN` with its steps; `signatures` has one entry (seat, signer, time); no `loanNumber`; the answer holds no payee fingerprint | api |
| TC-ASO-043-07 | An authorised loan and a loan rejected at the release | A loan `AUTORIZADO`; a loan `RECHAZADO` at the release | `GET` each | `200` | The first: two signatures, `loanNumber`, `orderNumber`, `releasedAt`, `releaseRound.status` `APPROVED`; the second: `releaseRound.status` `REJECTED`, `rejectionReason`, the plan and the signed pagaré kept | api |
| TC-ASO-043-08 | The disbursement in the detail | A loan `AUTORIZADO`; the same loan disbursed by an `ACH`; then the disbursement voided | `GET` each time | `200` | `disbursement` null; then the live one with its number, method, reference, bank account, date, amount, accounts, entry, status, `balance`, `interestDue`, `arrears` and `paymentsApplied`, and no account number of the member; null again after the void | api |
| TC-ASO-043-12 | The standing, the payments and the exceptions in the detail (S5, owed to the code stage) | A loan `VIGENTE` with a manual instalment payment, an `ABONO_CAPITAL`, a payment voided, a `PENDIENTE` exception and an open lot of the next month | `GET` | `200` | `standing` equals the last live payment's "after"; `payments` newest first with the voided one marked `ANULADO` and its voider; `exceptions` lists the exception; `openLot` names the lot; `planSource` `REVISED`; `plan` equals what the loan showed at its approval; no bank datum | api |
| TC-ASO-043-13 | A lot's payments and a settled loan (S5, owed to the code stage) | A loan whose last instalment a lot paid in full | `GET` | `200` | `status` `PAGADO`; `standing` all zero; the `LOTE` payment with `lotId` and, for a deduction below the request, its `reason`; `openLot` null | api |
| TC-ASO-043-14 | Payments on screen (S5) | A loan with payments, an exception and an open lot | Open the loan | Screen | The payments table, the standing, the exceptions and the lot that holds the loan; the payment form and the exception request offered only when the loan is `VIGENTE`, in no lot (`aso.payments.spec.ts`) | e2e |
| TC-ASO-043-09 | In approval on screen | A loan `EN_APROBACION` up to the Gerencia's limit and one above it | Open each as the operator and the accountant | Screen | Who decides (Gerencia, Junta); the stage's actions hidden from a reader; the plan stored after the approval (`aso.loans.spec.ts`) | e2e |
| TC-ASO-043-10 | Approved: issue the pagaré, file the signed one | A loan `APROBADO` | "Emitir pagaré" with its two places; "Archivar pagaré firmado" with a text file, then a PDF with the request's reference, then a valid one | Screen | The pagaré number appears; a file of another type and a repeated reference are refused in the dialog; the loan is `En liberación` with the signed file linked and its hash (`aso.loans.spec.ts`) | e2e |
| TC-ASO-043-11 | In release, authorised and rejected on screen | A loan `EN_LIBERACION` signed by two seats; another rejected at the release | Open both | Screen | The seats that signed, `PR-` and `SD-` numbers, the disbursement pending; the rejection reason; no action of an earlier stage (`aso.loans.spec.ts`) | e2e |

---
