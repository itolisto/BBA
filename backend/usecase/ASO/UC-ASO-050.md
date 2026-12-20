### UC-ASO-050: Sign the release for one's seat; the second signature authorises the loan

**Goal:** A seat holder of the association's board signs the release of a loan, so that, with a second person's signature, the loan is authorised, numbered and its disbursement order issued.

**Description:** Body, optional: `seat` (`PRESIDENCIA`, `VICEPRESIDENCIA` or `TESORERIA`) and `actReference` (1-100 characters, the act that gives the signer the seat, when the signer cites one). `If-Match` required (the loan's version). The caller needs a seat code: `association_release.sign_presidency`, `association_release.sign_vice_presidency` or `association_release.sign_treasury` (BR-ASO-033). The controller is `@AuthenticatedOnly` and the service checks the codes, as UC-ASO-045 does: the access annotation takes one code, and the caller needs any of three. **The caller signs as ONE seat:** the one named, which they must hold (else `403 AUTH_FORBIDDEN` with `params.permission` that seat's code), or the only one they hold; holding several and naming none is `ASO_SEAT_AMBIGUOUS` (422, `params.seats` the seats they hold); a caller holding none is `403` with `params.permission` `association_release.sign_presidency`. The loan must be `EN_LIBERACION` (`ASO_LOAN_STATUS_INVALID`, `params.action` `RELEASE_SIGN`). A seat already signed in this release is `ASO_SEAT_ALREADY_SIGNED` (409, `params.seat`). **Two signatures, two people, two seats** (BR-ASO-020): the first signature is the round's `VALIDATE`, the second its `APPROVE`; the engine refuses one person both whatever seats they hold (`APR_SEGREGATION_OF_DUTIES`, `params.step` `APPROVE`, `params.role` `VALIDATOR`: an administrator holding the three seat codes signs once and is refused the second signature, a second person completes it), and bars the request's creator and every author of the quote, the analyst, the approver of the credit and whoever filed the signed pagaré (`params.role` `EDITOR` or `SUBMITTER`, the `ADMIN` included). **The stored pagaré is rechecked before each signature:** the service downloads the loan's attached file through its presigned link, hashes it and compares it with `promissory_sha256` (`ASO_PROMISSORY_HASH_MISMATCH`, 409): a file that changed in the store after the filing is never signed over. The lock order is the credit's (`backend/CLAUDE.md`): the loan `FOR NO KEY UPDATE`, the member `FOR SHARE`, the engine's round and step, then, for the second signature only, the company's advisory lock `association.loan:<tenant>` and the loan's update. The signature row (`association_release_signature`: seat, signer, time, the act reference) is written **before** the engine's step (the second signature's `APPROVE` closes the round, and a signature is written only while it is `OPEN`); if the engine refuses the step, the whole transaction rolls back. **The first signature** leaves the loan row as it is (same version, still `EN_LIBERACION`). **The second signature authorises the loan**, in the same transaction, after the engine's step: the company's advisory lock `association.loan:<tenant>`, the loan's number `PR-NNNNNN` and its disbursement order's `SD-NNNNNN` (one more than the company's highest of each series, no year, never reused, the same lock and `LoanNumbers` helper as `SC-`, `CT-` and `PG-`; Open conflict #55), the **payee fingerprint** (the lowercase hexadecimal SHA-256 of the canonical compact JSON `{"accountNumber":…,"accountType":…,"bankCode":…}` of the member's bank details at this moment, a field the member has not set being JSON `null`; the same idea as BR-PAY-041's: stage 3's disbursement refuses a transfer whose member's details no longer give it, `ASO_PAYEE_CHANGED`), the time of the second signature (`released_at`, equal to that signature's `signed_at`) and the loan's status `AUTORIZADO`, one more version, updated by the second signer. The audit event carries the folio, the seat, the position (`FIRST` or `SECOND`) and, for the second, the loan and order numbers; the free-text act reference is in neither the audit event nor the log.

| Field | Value |
|---|---|
| Primary Actor | A seat holder: Presidencia, Vicepresidencia or Tesorería de la Junta (`association_release.sign_*`) |
| Trigger | "Firmar" on a release of "Autorizaciones de crédito" (UC-ASO-055) |

**Preconditions:** The caller holds a seat code; the loan is `EN_LIBERACION`; the version the client read.

**Postconditions (Success):** A signature row of the caller as one seat, the round's `VALIDATE` (first) or `APPROVE` (second, the round `APPROVED`); after the second: the loan `AUTORIZADO` with `loan_number`, `order_number`, `payee_fingerprint` and `released_at`, version one higher; `association_loan.sign` in the log and the audit (INFO).

**Rules:** BR-ASO-020, BR-ASO-019, BR-ASO-033, BR-ASO-003, BR-APR-002

**Note:** the approval engine exposes only `GET /api/v1/approval-plans`; no route acts on a round by its id, so the only way to sign or reject a release is this endpoint and UC-ASO-051, behind the seat check and the engine's bars (TC-ASO-050-07 asserts it).

**Prototype:** V338's association layer (`ASOC338` L42264, L42276-42287 the release's two signatures and who is barred; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): ported with the deliberate changes of the list's notes (V338's officer passwords are replaced by permission codes and the approval engine, V338:Q6; "two people, not two seats", BR-ASO-020).

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/loans/{id}/release/sign` with the optional seat and act reference and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request"; the caller holds one of the three seat codes; validates the body |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `EN_LIBERACION` |
| 4 | System | System resolves the seat the caller signs as and checks that nobody signed it (`ASO_SEAT_AMBIGUOUS`, `ASO_SEAT_ALREADY_SIGNED`) |
| 5 | System | System rechecks the stored pagaré's hash (BR-ASO-020) |
| 6 | System | System counts the round's signatures: none is the first signature, one is the second (the signature's guard locks the member `FOR SHARE` after the loan) |
| 7 | System | System writes the signature row, then calls `Approvals.validate` (first) or `Approvals.approve` (second): the engine bars the creator, the authors, the analyst, the approver, the pagaré's issuer, the person who filed the pagaré and, for the second, the first signer (BR-APR-002) |
| 8 | System | For the second signature: System checks that the member is still `ACTIVO` (E11; the member is locked `FOR SHARE` already and the credit limit is not read again), takes the advisory lock `association.loan:<tenant>` (after the engine's round and step), numbers the loan `PR-NNNNNN` and its order `SD-NNNNNN`, freezes the payee fingerprint and updates the loan to `AUTORIZADO` |
| 9 | System | System writes the log and the audit event and answers `200` with the loan (UC-ASO-043's shape) and its `ETag` |

#### Error Flows

**E1: No seat code, or a seat not held** (at Step 2 or 4) `AUTH_FORBIDDEN` (BR-ASO-033, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission`: the named seat's code when the caller does not hold it, `association_release.sign_presidency` when they hold no seat code at all |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (`seat` outside the three values: `NOT_ALLOWED_VALUE`; `actReference` blank or over 100 characters; an unknown field); `404` (no such loan, or another company's) |

**E5: Not in release** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `RELEASE_SIGN` |

**E6: Several seats held and none named** (at Step 4) `ASO_SEAT_AMBIGUOUS` (BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.seats` (the seats the caller holds); nothing is written |

**E7: The seat signed already** (at Step 4) `ASO_SEAT_ALREADY_SIGNED` (BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.seat`: the caller, or another person, signed as that seat in this release |

**E8: The stored pagaré changed** (at Step 5) `ASO_PROMISSORY_HASH_MISMATCH` (BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`: the file's SHA-256 is not the one stored at the filing; nothing is written (no signature, no step) |

**E9: Barred by segregation of duties** (at Step 7) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `VALIDATE` or `APPROVE` and `params.role`: `EDITOR` (the creator, another author, the analyst, the approver or the pagaré's issuer), `SUBMITTER` (whoever filed the pagaré) or `VALIDATOR` (the first signer asking for the second signature, whatever seat they still hold); the transaction rolls back, so no signature row stays |

**E10: The store does not answer** (at Step 5) [api] `SERVICE_UNAVAILABLE` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 5`; nothing is written |

**E11: The member is no longer active** (at Step 8, second signature only) `ASO_MEMBER_NOT_ACTIVE` (BR-ASO-003, BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.status`: the member left or is not confirmed since the credit was approved; the second signature is refused, no signature row is written and the loan stays `EN_LIBERACION` (the first signature does not look at the member); the database's guard of the authorisation refuses it as well |

#### Alternative Flows

**A1: The second signature** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The loan is authorised, numbered, its payee fingerprint frozen and its disbursement order issued (the order is waiting in Treasury, stage 3, UC-ASO-052) |

**A2: The first signer rejects instead** (after Step 7)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-ASO-051 applies: the first signer is not barred from rejecting; their signature row stays as the release's history |

**A3: The administrator of the company** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ADMIN` holds the three seat codes in the association: naming no seat is E6; naming one signs once, and the second signature is E9 (`VALIDATOR`); two different people holding seat codes complete the release |

#### API Endpoint

`POST /api/v1/association/loans/{id}/release/sign`: synchronous. Body (optional): `{seat, actReference}`. `If-Match` required (the loan's version; the first signature does not change it, so the second signer's version stays valid); no `Idempotency-Key` (a replay is `409 ASO_SEAT_ALREADY_SIGNED` or `422 APR_SEGREGATION_OF_DUTIES`). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.sign`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `ASO_LOAN_STATUS_INVALID` (409), `ASO_SEAT_AMBIGUOUS` (422), `ASO_SEAT_ALREADY_SIGNED` (409), `ASO_PROMISSORY_HASH_MISMATCH` (409), `APR_SEGREGATION_OF_DUTIES` (422), `ASO_MEMBER_NOT_ACTIVE` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-050-01 | The first signature | A loan `EN_LIBERACION` (created by U1, analysed by U2, approved by U3, pagaré filed by U4); S1 holds only the Presidencia's code | `POST` as S1 with no body | `200` | One signature row (seat `PRESIDENCIA`, S1); the round's `VALIDATE` by S1, still `OPEN`; the loan still `EN_LIBERACION`, version unchanged, no number; `association_loan.sign` audited and logged with the position `FIRST` and no act reference | api |
| TC-ASO-050-02 | The second signature authorises the loan | The same loan, S2 holding the Tesorería's code only | `POST` as S2 | `200` | Status `AUTORIZADO`, version one higher; two signature rows of two seats; the round `APPROVED` (`APPROVE` by S2); `loanNumber` `PR-NNNNNN` and `orderNumber` `SD-NNNNNN` (one more than the highest of each series, apart from `SC-`, `CT-`, `PG-`); `payeeFingerprint` a 64-character hexadecimal that does not change when the member's bank details change afterwards; `releasedAt` the second signature's time; the audit event has the position `SECOND` and both numbers | api |
| TC-ASO-050-03 | A seat signs once; one person signs once | A loan with S1's signature as `PRESIDENCIA`; S3 holding the Presidencia's code too; a second loan `EN_LIBERACION`; `admin3`, holding the three codes in the demo association | S3 signs the first loan naming `PRESIDENCIA`; `admin3` signs the second loan naming `PRESIDENCIA`, then naming `TESORERIA`, then naming `PRESIDENCIA` again | `409`; `200`; `422`; `409` | `ASO_SEAT_ALREADY_SIGNED` with `params.seat` `PRESIDENCIA`; the first signature of `admin3`; then `APR_SEGREGATION_OF_DUTIES` (`params.step` `APPROVE`, `params.role` `VALIDATOR`) with nothing written; then `ASO_SEAT_ALREADY_SIGNED`; another seat holder then completes the release (the demo's `presidencia3@` and `tesoreriajd3@` never need `admin3@` twice) | api |
| TC-ASO-050-04 | The seat the caller signs as | A user holding two seat codes; another holding one; another holding none | The first signs naming no seat; naming a seat held; naming a seat not held; an unknown seat; the second signs naming none; the third signs | `422`; `200`; `403`; `400`; `200`; `403` | `ASO_SEAT_AMBIGUOUS` with `params.seats`; the signature's seat is the named one; `AUTH_FORBIDDEN` with `params.permission` the named seat's code; `VALIDATION_FAILED` with `NOT_ALLOWED_VALUE` on `seat`; the only held seat is used; `AUTH_FORBIDDEN` with `params.permission` `association_release.sign_presidency` | api |
| TC-ASO-050-05 | The people who made the credit never sign | A loan `EN_LIBERACION`; its creator, another author of the quote, its analyst, its approver, the person who issued the pagaré (when not the approver) and the person who filed it each given a seat code (and an `ADMIN` holding all) | Each signs | `422` each | `APR_SEGREGATION_OF_DUTIES` with `params.step` `VALIDATE` and `params.role` `EDITOR` (the creator, the author, the analyst, the approver, the issuer) or `SUBMITTER` (the filer); no signature row stays | api |
| TC-ASO-050-06 | The stored pagaré is rechecked before each signature | A loan `EN_LIBERACION` whose copy in the store was replaced after the filing (by the store's own credentials: no client holds a link for it, TC-ASO-049-12) | `POST` as a seat holder; the object restored, the first signature given, the object replaced again, `POST` as the second | `409`; `200`; `409` | `ASO_PROMISSORY_HASH_MISMATCH` each time; no signature row, no step written on a refusal | api |
| TC-ASO-050-07 | Status, version, body, permission, gate and tenant | Loans `APROBADO`, `AUTORIZADO`, `RECHAZADO`; a user holding `association_loan.read` only, an operator with no seat code and a credit approver; a company without settings; another company's loan | `POST` as a seat holder on each; a stale `If-Match`; none; an unknown field; `actReference` of 101 characters | `409` each; `412`; `428`; `400`; `400`; `403`; `409`; `404` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `RELEASE_SIGN`; `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `VALIDATION_FAILED`; `AUTH_FORBIDDEN` with `params.permission` `association_release.sign_presidency`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-050-08 | Two signers at once, and numbers under concurrency | One loan `EN_LIBERACION`, two seat holders; two loans, each with one signature | The two sign the one loan at once; the two second signatures are sent at once | `200` and `200` (the first, then the second); `200` each | The loan ends `AUTORIZADO` with two signatures; a second request that finds the loan authorised answers `ASO_LOAN_STATUS_INVALID`; the two authorised loans hold distinct, consecutive `PR-` and `SD-` numbers | api |
| TC-ASO-050-09 | The database keeps a signature per seat and per person, two per release, while the round is open | A loan `EN_LIBERACION` and its round | Signature rows for another status or round, for the barred people, a wrong seat, a repeated seat or person, a third, after the round closed; updates and deletes | Refused each | The guard's messages and the unique constraints by name; the owner too cannot change or remove a row | db |
| TC-ASO-050-10 | The database authorises a loan after two signatures of two seats by the round's two deciders | A loan with its round, signatures and steps in several shapes | `AUTORIZADO` with the round open, with one decider, with signatures of other people, in the wrong order, undated, by another updater, with a changed column; after it, any change | Refused each, the whole one accepted | The guard's messages, the `association_loan_released_ck`, the unique numbers; an authorised loan changes no more here | db |
| TC-ASO-050-11 | The database isolates the signatures and grants the application only its columns | Two companies | Read and write the signatures from the other company; the privileges of `bba_app` | Refused | No row seen; insert-only privilege on the signature's columns, update on the loan's new columns and none on `authors` | db |
| TC-ASO-050-13 | The database does not take a signer for a stranger while the authors hold a missing value | An `EN_LIBERACION` loan whose `authors` hold a missing value (the guard switched off to write it); another loan with its authors whole | As the owner role: a stranger signs each | Refused; accepted | The guard's "do not sign the release": an unknown is never a stranger (`AssociationReleaseDatabaseTest`) | db |
| TC-ASO-050-12 | The second signature needs the member still active | A loan `EN_LIBERACION` whose member left after the filing | The first signature; the second; the member made `ACTIVO` again; the second | `200`; `422`; `200` | `ASO_MEMBER_NOT_ACTIVE` with `params.status`; after the refusal the loan is `EN_LIBERACION` at the same version with one signature row and the round `OPEN`; then `AUTORIZADO`. The database refuses the authorisation of a loan whose member is not `ACTIVO` (TC-ASO-050-10) | api |
| TC-ASO-050-14 | On screen: one person signs once, a second person completes the release | A loan `EN_LIBERACION`; `admin3@` (all three seat codes); the Board's Tesorería | `admin3@` signs as Presidencia from the loan's page, then as Tesorería; the list as `admin3@`; the Board's Tesorería signs from the list | The first signature shows in the loan's signatures; the second is refused with the segregation text and nothing changes; the list says `VALIDATOR` for `admin3@`; the second person's signature leaves the list and the loan is `AUTORIZADO` with its `PR-` and `SD-` numbers (`aso.approvals.spec.ts`) | | e2e |

---
