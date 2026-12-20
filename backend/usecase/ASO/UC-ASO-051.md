### UC-ASO-051: Reject the release, with a reason

**Goal:** A seat holder refuses to release a loan, with the reason, so the loan ends.

**Description:** Body: `reason` (1-500 characters). `If-Match` required. The caller needs a seat code (any of `association_release.sign_presidency`, `association_release.sign_vice_presidency`, `association_release.sign_treasury`; the controller is `@AuthenticatedOnly` and the service checks them, as UC-ASO-050); a caller holding none is `403 AUTH_FORBIDDEN` with `params.permission` `association_release.sign_presidency`. The loan must be `EN_LIBERACION`. The round closes `REJECTED` with the reason (`Approvals.reject`) and the loan becomes `RECHAZADO` (a signer's rejection ends the loan, BR-ASO-020; provisional, the list's "Taken provisionally"). The engine bars the people it bars from signing: the request's creator and every author of the quote, the analyst, the approver and whoever filed the signed pagaré (`APR_SEGREGATION_OF_DUTIES`, `params.step` `REJECT`, `params.role` `EDITOR` or `SUBMITTER`; an `ADMIN` holding every code included); **the first signer may reject** (the engine bars the validator from approving, not from rejecting). No seat is named: a rejection carries the person, not a seat. The reason is kept on the round's step and on the loan's row (`rejection_reason`, with `rejected_by` and `rejected_at`, which `association_loan_rejected_ck` requires); the loan keeps its terms, plan, contract, pagaré and signed file as history, and the signed pagaré's hash is free again for another live loan (BR-ASO-019) while its contract reference stays taken. The log row is flagged; the audit event and the log carry no reason.

| Field | Value |
|---|---|
| Primary Actor | A seat holder (`association_release.sign_*`) |
| Trigger | "Rechazar" on a release of "Autorizaciones de crédito" |

**Preconditions:** The caller holds a seat code; the loan is `EN_LIBERACION`; the version the client read.

**Postconditions (Success):** The loan `RECHAZADO`, its release round `REJECTED` with the reason, version one higher; `association_loan.release_reject` in the log (flagged) and the audit (INFO; folio and the amount, never the reason).

**Rules:** BR-ASO-020, BR-ASO-015, BR-ASO-019, BR-APR-002

**Prototype:** V338's association layer (`ASOC338` L42264, L42276-42287; the list `docs/decisions/lists/v338/T-ASOC.md`, "S4: The credit workflow and the disbursement"): V338 has no rejection at the release; a signer's rejection is a provisional addition of the list.

**Counts:** none (an action on one loan).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/loans/{id}/release/reject` with the reason and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request"; the caller holds one of the three seat codes; validates the body |
| 3 | System | System locks the loan `FOR NO KEY UPDATE`, checks the version and that it is `EN_LIBERACION` |
| 4 | System | System calls `Approvals.reject`: the engine bars the creator, the authors, the analyst, the approver, the pagaré's issuer and the person who filed the pagaré (BR-APR-002) |
| 5 | System | System updates the loan to `RECHAZADO` with the rejecter, the time and the reason |
| 6 | System | System writes the log (flagged) and the audit event and answers `200` with the loan and its `ETag` |

#### Error Flows

**E1: No seat code** (at Step 2) `AUTH_FORBIDDEN` (BR-ASO-033, BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_release.sign_presidency` |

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
| 1 | System | `400` with `fieldErrors` (`reason` missing, blank or over 500 characters, an unknown field); `404` (no such loan, or another company's) |

**E5: Not in release** (at Step 3) `ASO_LOAN_STATUS_INVALID` (BR-ASO-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` and `params.action` `RELEASE_REJECT` |

**E6: Barred by segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-ASO-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.step` `REJECT` and `params.role` `EDITOR` or `SUBMITTER`; nothing changes |

#### Alternative Flows

**A1: After the first signature** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The first signer, or anyone else not barred, may reject; the signature row stays as history and the loan is `RECHAZADO` |

#### API Endpoint

`POST /api/v1/association/loans/{id}/release/reject`: synchronous. Body: `{reason}`. `If-Match` required (the loan's version); no `Idempotency-Key` (replayed it answers `412`, or `409 ASO_LOAN_STATUS_INVALID` once the version matches). Answers `200` with `ETag` and the loan. It writes an `audit_event` (`association_loan.release_reject`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `ASO_LOAN_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-051-01 | A seat holder rejects the release | A loan `EN_LIBERACION` with no signature; a seat holder S1 | `POST` with a reason | `200` | Loan `RECHAZADO`, version one higher, `rejectedBy` S1, `rejectedAt`, the reason in `rejectionReason` and on the round's `REJECT` step; the round `REJECTED`; the plan, the contract, the pagaré and the signed file are kept; `association_loan.release_reject` audited and logged flagged, with no reason in either | api |
| TC-ASO-051-02 | After the first signature | A loan with S1's signature | S1 rejects (another loan: S2 rejects) | `200` | `RECHAZADO`; S1's signature row is kept; a later signature is refused with `ASO_LOAN_STATUS_INVALID` (`params.action` `RELEASE_SIGN`) | api |
| TC-ASO-051-03 | The people who made the credit never reject | A loan `EN_LIBERACION`; its creator, another author, its analyst, its approver, whoever issued the pagaré (when not the approver), whoever filed it, each given a seat code (and an `ADMIN` holding all) | Each rejects | `422` each | `APR_SEGREGATION_OF_DUTIES` with `params.step` `REJECT` and `params.role` `EDITOR` or `SUBMITTER`; the loan stays `EN_LIBERACION` | api |
| TC-ASO-051-04 | The hash is free after a rejection; the reference is not | A loan rejected at the release; another loan with the same file's bytes and the same contract reference | Confirm the second loan's pagaré (UC-ASO-049) | `409` for the reference, `200` for a new one | `ASO_CONTRACT_REFERENCE_DUPLICATE` (`LOAN`) with the first loan's reference; with another reference the same bytes are accepted (no `ASO_PROMISSORY_DUPLICATE`); the rejected loan cannot be filed again (`ASO_PROMISSORY_ALREADY_FILED`) | api |
| TC-ASO-051-05 | The database ends a loan `RECHAZADO` at the release by its round's rejecter and keeps its plan | A loan `EN_LIBERACION` with its round | `RECHAZADO` with the round open, by another person than the round's rejecter, with a column changed, without the reason; after it, any change and a signature | Refused each, the whole one accepted | The guard's messages and the checks by name; the loan keeps its approval, plan and signature; a rejected loan changes no more | db |
| TC-ASO-051-06 | Status, version, body, permission, gate and tenant | Loans `APROBADO`, `AUTORIZADO`, `RECHAZADO`; a user holding `association_loan.read` only, an operator with no seat code and a credit approver; a company without settings; another company's loan | `POST` as a seat holder on each; a stale `If-Match`; none; no reason, a 501-character reason, an unknown field | `409` each; `412`; `428`; `400`; `403`; `409`; `404` | `ASO_LOAN_STATUS_INVALID` with `params.status` and `params.action` `RELEASE_REJECT`; `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `VALIDATION_FAILED`; `AUTH_FORBIDDEN` with `params.permission` `association_release.sign_presidency`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-051-07 | On screen: a seat holder rejects the release with a reason | A loan `EN_LIBERACION`; the Board's Presidencia | "Rechazar" on its row of the list, with a reason | The loan is `RECHAZADO` with the reason, leaves the list, and its page offers no signature (`aso.approvals.spec.ts`) | | e2e |

---
