### UC-ASO-054: Void a disbursement: reverse its EG, free a transfer's reference, the loan returns to `AUTORIZADO`

**Goal:** Undo a disbursement recorded by mistake, while no payment has been applied to the loan, so that the entry is reversed and the order waits again.

**Description:** `POST /api/v1/association/disbursements/{id}/void` with `If-Match` (the disbursement's `ETag`) and the body `{reason}` (1 to 200 characters). The permission is `association_disbursement.void`, held in the demo association by `CONTADOR` and `ADMIN` (provisional; T-ASOC build log). **The voider is not the recorder**: `voided_by <> created_by`, the administrator included, even when the one profile holds both `.create` and `.void` (`JRN_VOID_BY_AUTHOR`, 422, `params.document` `ASSOCIATION_DISBURSEMENT`; BR-APR-007, user decision 2026-11-25; the check is `ledger.api.refuseVoidByAuthor` and the database refuses it too). The disbursement must be `REGISTRADO` (a voided one is `ANULADO` and answers `ASO_LOAN_STATUS_INVALID`, E5) and **the loan must still be `VIGENTE` with `payments_applied` 0 and its standing as the disbursement left it, and in no open lot** (S5, BR-ASO-022): once a payment is applied the disbursement stays (`ASO_DISBURSEMENT_HAS_PAYMENTS`, 409; the payments are voided first, UC-ASO-070), and an open lot holding the loan is `ASO_LOAN_IN_OPEN_LOT` (409). `Postings.voidFor` reverses the EG (origin `REVERSAL`, type `RV`; BR-JRN-005, BR-JRN-014) and raises its own refusals: the entry sits in a closed bank reconciliation (`TRE_ENTRY_RECONCILED`, BR-TRE-013) or its period cannot take the reversal (`JRN_PERIOD_CLOSED` cannot occur across a closed month, which BR-JRN-019 dates today; `JRN_PERIOD_MISSING` when today's month does not exist, BR-JRN-004). **The reference:** a voided transfer's (`ACH`, `ELECTRONICO`) is released (`BankReferences.release`, BR-TRE-018), so its number can be used again; **a voided cheque keeps its number** (BR-PAY-016, c-82 c: a cheque number is never reused on its account, the precedent of UC-PRL-029 and UC-PRL-072). The loan goes back to `AUTORIZADO` with no balance, no interest due and no arrears, and its order waits in UC-ASO-052; a new disbursement may then be recorded (the number `DS-` of the voided one is never reused). Lock order: the loan `FOR NO KEY UPDATE`, the disbursement, `Postings.voidFor` (the entry and its period), `BankReferences.release`, then the loan's update. Audit `association_disbursement.void` (WARN) and a flagged `association_log` row, with codes, numbers and amounts, never the account number or the reason's text.

| Field | Value |
|---|---|
| Primary Actor | The accountant (`association_disbursement.void`), another person than the recorder |
| Trigger | "Anular" on a disbursement of a loan not yet paid |

**Preconditions:** Permission `association_disbursement.void`; the disbursement is `REGISTRADO`; its loan is `VIGENTE` with no payment applied; the caller did not record it.

**Postconditions (Success):** The disbursement `ANULADO` (`voidReason`, `voidedAt`, `voidedBy`, version one higher); the EG reversed; a transfer's reference released (a cheque's kept); the loan `AUTORIZADO` (its version one higher); `association_disbursement.void` in the audit and the log.

**Rules:** BR-ASO-021, BR-ASO-022 (the other modules' rules it relies on are cited in its flows and in BR-ASO-021's Related)

**Prototype:** V338's association layer (no void: V338's disbursement cannot be undone): a deliberate addition of the list ("S4: The credit workflow and the disbursement") that the books need.

**Counts:** none.

**Implementation Status:** Backend implemented (S4 stage 3, 2026-12-20): `AssociationDisbursementService.void`, `POST /api/v1/association/disbursements/{id}/void`, `AssociationDisbursementApiTest` (TC-ASO-054-01..09); web pending (stage 4: the screen is built, 2026-12-20, and its e2e case is written, not yet run). **Open:** the void's `If-Match` needs the disbursement's `version`, and `LoanDisbursementResponse` (UC-ASO-043) does not carry it, so a second person's void from the screen answers `428` until it does; the web reads it as soon as it is there. **Revised in S5 stage 1 (2026-12-20):** the void also needs the loan's standing as the disbursement left it and no open lot holding the loan (E7, E10); the database refuses both already (`AssociationCollectionsDatabaseTest`, TC-ASO-070-11), the service's check and its api test cases follow in S5 stage 2. Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/disbursements/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | System runs the checks of "Every authenticated request" and validates the body; it reads the disbursement's loan unlocked |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, then the disbursement, and checks `If-Match`, that it is `REGISTRADO`, that the loan is `VIGENTE` with no payment applied, and that the caller did not record it |
| 4 | System | System reverses the EG with `Postings.voidFor` (the reversal is dated today when the entry's month is closed, BR-JRN-019) |
| 5 | System | System releases a transfer's bank reference (a cheque's stays claimed) |
| 6 | System | System marks the disbursement `ANULADO` and moves the loan back to `AUTORIZADO`, clearing its balance, interest due and arrears |
| 7 | System | System writes the audit event and the log row and answers `200` with the disbursement and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_disbursement.void` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: Not found** (at Step 2) `RESOURCE_NOT_FOUND` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such disbursement, another company's, or an id that is no UUID) |

**E4: Bad body or precondition header** (at Step 2) `VALIDATION_FAILED, VERSION_REQUIRED, VERSION_CONFLICT` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing (`REQUIRED`), empty or longer than 200 (`TOO_SHORT`, `TOO_LONG`), an unknown field (`UNKNOWN_FIELD`): `400`; no `If-Match`: `428`; a stale version: `412` |

**E5: Already voided** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `VOID_DISBURSEMENT`: the disbursement is `ANULADO` or its loan is not `VIGENTE`; nothing is written |

**E6: The voider recorded it** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `ASSOCIATION_DISBURSEMENT`: the caller recorded the disbursement, an administrator holding both permissions included; nothing is written |

**E7: A payment was applied** (at Step 3) `ASO_DISBURSEMENT_HAS_PAYMENTS` (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the loan has `payments_applied` above 0, or its standing is no longer the one the disbursement gave it (S5: a payment applied by UC-ASO-069 or UC-ASO-066 moves it); the disbursement stays and the loan's payments are voided first (UC-ASO-070) |

**E8: The entry is in a closed reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the EG's bank line was matched in a closed reconciliation; reopen the reconciliation first; nothing is written |

**E9: The period cannot take the reversal** (at Step 4) `JRN_PERIOD_CLOSED, JRN_PERIOD_MISSING` (BR-JRN-004, BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger refuses the reversal's date as it does every void: `409`, `params.year` and `params.month`; across a closed month the reversal is dated today and only today's month missing refuses it; nothing is written |

**E10: An open lot holds the loan** (at Step 3) `ASO_LOAN_IN_OPEN_LOT` (BR-ASO-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.lotId` and `params.number` (S5 stage 1, specified 2026-12-20; the service's part follows in S5 stage 2): the loan is in a lot that is `EMITIDO` or `ENVIADO`, which holds its standing as it froze it; the database refuses the void alike (TC-ASO-070-11); cancel the lot first (UC-ASO-068); nothing is written |

#### Alternative Flows

**A1: A cheque** (at Step 5) (BR-PAY-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The cheque's claim is not released: the number cannot be reused on that account |

**A2: Disbursed again** (after Step 7) (BR-ASO-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The loan is `AUTORIZADO` and appears in UC-ASO-052; a new disbursement (UC-ASO-053) takes a new `DS-` number and may use the released transfer reference |

#### API Endpoint

`POST /api/v1/association/disbursements/{id}/void`: synchronous. `If-Match` required (the disbursement's version); no `Idempotency-Key` (a second call finds the disbursement `ANULADO`). Body `{ "reason": "text" }`. Answers `200` with `DisbursementResponse` (UC-ASO-053's) and the new `ETag`. It writes an `audit_event` (`association_disbursement.void`, WARN).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_LOAN_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `ASO_DISBURSEMENT_HAS_PAYMENTS` (409), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `ASO_LOAN_IN_OPEN_LOT` (409, S5 stage 2).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-054-01 | A transfer's void | A loan `VIGENTE` by an `ACH` recorded by T; an accountant C who is not T | `POST` void as C with `If-Match` | `200` | The disbursement `ANULADO` with reason, time and voider; the EG reversed (a `REVERSAL` entry, the original `VOIDED`); the reference released (claimable again); the loan `AUTORIZADO` with no balance, interest due or arrears; the order is in UC-ASO-052 again; audit WARN and a flagged log row with no account number | api |
| TC-ASO-054-02 | A cheque keeps its number | A loan `VIGENTE` by a cheque | Void; then record a cheque with the same number on the same account | `200`; `409` | The cheque's claim stays; `TRE_REFERENCE_DUPLICATE` on the second use; a transfer reference of another voided disbursement is usable again | api |
| TC-ASO-054-03 | The recorder cannot void | T holds `.create` and `.void` (an `ADMIN`) and recorded a disbursement; another administrator A | `POST` void as T; as A | `422`; `200` | `JRN_VOID_BY_AUTHOR` with `params.document` `ASSOCIATION_DISBURSEMENT`; nothing changed by the refusal; the database refuses the same void written by the recorder (TC-ASO-054-10, 054-11) | api |
| TC-ASO-054-04 | A payment stops the void | A loan `VIGENTE` with a payment applied (a fixture: the guard the payment's writer, UC-ASO-069, shares is the same) | `POST` void | `409` | `ASO_DISBURSEMENT_HAS_PAYMENTS`; the disbursement, the entry and the loan unchanged: no reversal entry, a transfer's reference still claimed, no log row or audit event | api |
| TC-ASO-054-05 | Already voided, or not the loan's state | A voided disbursement; a loan not `VIGENTE` | `POST` void on each | `409` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `VOID_DISBURSEMENT`; nothing written | api |
| TC-ASO-054-06 | A reconciled entry | The disbursement's bank line matched in a closed reconciliation | `POST` void | `409` | `TRE_ENTRY_RECONCILED`; nothing written | api |
| TC-ASO-054-07 | Across a closed month | The EG's month closed; today's month open; another case with today's month missing | `POST` void | `200`; `409` | The reversal is dated today and the original keeps its date (BR-JRN-019); `JRN_PERIOD_MISSING` with `params.year` and `params.month` for the second | api |
| TC-ASO-054-08 | Body, version and tenant | A missing `If-Match`; a stale one; no `reason`; an unknown field; another company's disbursement | `POST` each | `428`; `412`; `400`; `400`; `404` | `VERSION_REQUIRED`; `VERSION_CONFLICT`; `VALIDATION_FAILED` with `REQUIRED` and `UNKNOWN_FIELD`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-054-09 | Permission and gate | A user with `.create` only; a company without settings | `POST` void as each | `403`; `409` | `AUTH_FORBIDDEN` with `params.permission` `association_disbursement.void`; `ASO_NOT_ENABLED` | api |
| TC-ASO-054-10 | The database refuses a bad void | Disbursements in several shapes | Void by the recorder; a voider other than the loan's updater; a changed frozen column; the loan not coming back; a payment applied; a commit leaving the entry unreversed or the claim kept for a transfer | Each refused; the whole void accepted | The guard's and the agreement's messages; a second live disbursement is possible only after the void (`AssociationDisbursementDatabaseTest`) | db |
| TC-ASO-054-11 | An administrator holding both codes | An `ADMIN` who recorded a disbursement; another person; a release signer | Void by the recorder; by another; a signer records | Refused; accepted; refused | `association_disbursement_void_author_ck` and the guard; the signer barred from recording whatever profile | db |
| TC-ASO-054-12 | On screen | The accountant opens a disbursed loan's order | Void with a reason | The order is back in "Desembolso de préstamos" (`aso.disbursements.spec.ts`) | | e2e |
| TC-ASO-054-13 | The reason is a single line | A disbursement `REGISTRADO` | `POST` void with a reason holding a line feed; a tab; a C1 control character (U+0085) | `400` | `VALIDATION_FAILED` on `reason` with `INVALID_FORMAT`; the disbursement, the entry and the loan unchanged | api |
| TC-ASO-054-14 | Disburse, void, disburse again | A loan `AUTORIZADO` | Record, void as another person, record again; a third `POST` | `201`; `200`; `201`; `409` | One `REGISTRADO` and one `ANULADO` disbursement, the first entry reversed once, one live `POSTED` entry, the loan `VIGENTE`; the third is `ASO_LOAN_STATUS_INVALID` and posts nothing | api |
| TC-ASO-054-15 | A manual payment stops the void | A loan `VIGENTE` with a payment recorded through `POST /association/loans/{id}/payments` (UC-ASO-069); the voider is another person than the treasurer | `POST` void | `409` | `ASO_DISBURSEMENT_HAS_PAYMENTS` (not the segregation bar); the disbursement, the loan and the entries unchanged | api |
| TC-ASO-054-16 | A lot applied stops the void | A loan whose lot was issued, sent, returned and applied through the lot endpoints (UC-ASO-066); the voider is another person than the treasurer | `POST` void | `409` | `ASO_DISBURSEMENT_HAS_PAYMENTS`; the disbursement, the loan and the entries unchanged | api |
| TC-ASO-054-17 | The version in the loan's detail is the void's `If-Match` | A loan `VIGENTE` | `GET` the loan; `POST` void with a stale version; with the detail's `disbursement.version` | `200`; `412`; `200` | `disbursement.version` equals the stored one; `VERSION_CONFLICT`, nothing written; the void applied | api |

---
