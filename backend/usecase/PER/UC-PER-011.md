### UC-PER-011: Approve a year's closing

**Goal:** Another holder of `year_close.post` approves the closing, which posts the closing entry.

**Description:** The approval (one step, BR-APR-002 bars the requester) locks the closing, then the year's periods `FOR NO KEY UPDATE` in month order (a posting in flight finishes first and later postings see the standing closing, BR-JRN-022), takes December's other blocking checks with `lock`, approves the round, reads the preview again and refuses a changed book (`PER_YEAR_CLOSE_CHANGED`), then posts each part as an entry `CI` dated 31 December through `Postings` (BR-JRN-020) and marks the closing `CONTABILIZADO`. Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (the approver) |
| Trigger | Opens the pending closing and clicks "Aprobar y contabilizar" |

**Preconditions:** Permission `year_close.post`; the closing `PENDIENTE`; the person is not its requester; December `OPEN`.

**Postconditions (Success):** The closing `CONTABILIZADO` with `decidedBy`, `decidedAt` and its parts; one entry `CI-YYYY-NNNNNN` per part posted with closing lines; the stored balances' closing columns; the round `APPROVED`; an `audit_event` `year_close.approve` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-FIN-015, BR-PER-012, BR-APR-001, BR-APR-002, BR-AUD-002, BR-APR-005

**Prototype:** none. Deliberate: c-20 c restricted by c-130 a.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Reads the preview and the fingerprint, clicks "Aprobar y contabilizar" and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/approve` with `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request" |
| 4 | System | In one transaction: the closing `FOR NO KEY UPDATE`, the version and status, the year's periods `FOR NO KEY UPDATE`, December's other checks, the round's approval, the preview and its fingerprint, the year result account, each part's number, entry and `year_close_part` row, then the closing's update and the audit event |
| 5 | System | Answers `200` with the closing, its parts and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not found** (at Step 4) `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` for an unknown id, another tenant's id and a malformed one |

**E3: The requester approves** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.role` `SUBMITTER`; nothing changes |

**E4: Not pending** (at Step 4) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E5: Stale version; missing `If-Match`** (at Step 4) `VERSION_CONFLICT` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` `VERSION_REQUIRED` |

**E6: The books changed** (at Step 4) `PER_YEAR_CLOSE_CHANGED` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The preview's fingerprint differs from the request's: a result line was posted or voided since. Answers `409`; nothing posts; reject and request again |

**E7: December's other checks, or December closed** (at Step 4) `PER_YEAR_CLOSE_CHECKS_FAILED` (BR-PER-008, BR-JRN-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` `PER_YEAR_CLOSE_CHECKS_FAILED` with `params.failed`, or `409 PER_DECEMBER_CLOSED` |

**E8: No year result account; period or account refusals** (at Step 4) `PER_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; the posting's own codes (`JRN_PERIOD_CLOSED`, ...) otherwise; nothing posts |

#### Alternative Flows

**A1: Reject** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar" instead: UC-PER-012 |

#### API Endpoint

`POST /api/v1/year-closes/{id}/approve`: synchronous. **`If-Match` required.** `Idempotency-Key` not used (the version makes a repeat harmless).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
(no body)
```

**Sample Response** `200`, `ETag: "2"`: the closing as in UC-PER-010 with `"status": "CONTABILIZADO"`, `"decidedBy"`, `"decidedAt"` and `"parts": [{ "partNo": 1, "entryNumber": "CI-2025-000001", "lineCount": 3 }]`.

**Error codes:** `APR_SEGREGATION_OF_DUTIES` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `PER_YEAR_CLOSE_CHANGED` (409), `PER_YEAR_CLOSE_CHECKS_FAILED` (409), `PER_DECEMBER_CLOSED` (409), `PER_SYSTEM_ACCOUNT_MISSING` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PER-011-01 | Approve | A pending closing | `POST approve` by another holder | `200` `CONTABILIZADO` | One entry `CI-2025-000001` dated 2025-12-31, origin `LEDGER`, three lines all `closing`; the round `APPROVED`; one `year_close.approve` | api |
| TC-PER-011-02 | Every result account at zero | The 2025 books | Approve | Result accounts net zero | Sales and salaries net 0 at 2025-12-31 operations and closing together, the year result account holds 600.00 credit; the stored closing columns agree with the lines; no drift | api |
| TC-PER-011-03 | The requester cannot approve | A pending closing | Approve by its requester | `422 APR_SEGREGATION_OF_DUTIES` | Nothing posts | api |
| TC-PER-011-04 | The books changed since the request; a stale version | A pending closing, then a new sale in 2025 | Approve; approve with version 7 | `409 PER_YEAR_CLOSE_CHANGED`; `412 VERSION_CONFLICT` | No `CI` entry | api |
| TC-PER-011-05 | Approve from the screen | A pending closing by another user | Click "Aprobar y contabilizar" and confirm | The page shows "Contabilizado" with its entry |  | e2e |
| TC-PER-011-06 | The closing flag is the database's | A posted closing | Read the lines; try to update `closing` as the owner | Closing entries' lines are `closing`, others not; `never update` |  | api |
| TC-PER-011-07 | The stored closing columns and their drift | A posted closing | Tamper a stored closing column as the owner | `account_period_balance_drift()` returns the account until it is put back |  | api |
| TC-PER-011-08 | The line guard refuses a result line in a closed year | A posted closing | As the owner, insert a manual entry with a sales line dated 2025-12-20 | Refused: `BR-JRN-021` |  | api |
| TC-PER-011-09 | An entry of the closing agrees with its part | A posted closing | As the owner, void the `CI` entry alone | Refused at commit; the entry stays `POSTED` |  | api |
| TC-PER-011-10 | An inactive result account is still closed | An income account made inactive with its balance | Request and approve | `CONTABILIZADO`; the closing line on it posts | The exemption of conflict #24 | api |
| TC-PER-011-11 | The year result account is held by its closing | A posted closing | Inactivate `311040101` as the owner | Refused: a balance-sheet account is inactivated at a zero balance | The guard counts the closing columns | api |
| TC-PER-011-12 | The approval waits for a posting in flight | A posting holding December `FOR SHARE` | Approve meanwhile | The approval waits and then answers `200` | BR-JRN-022 | api |
| TC-PER-011-13 | A result line in a closed year | A posted closing | Post a sale dated 2025-12-20 | `409 JRN_YEAR_CLOSED` | BR-JRN-021 | api |
| TC-PER-011-14 | The void of a result entry in a closed year | A posted closing | Void a 2025 sale | `409 JRN_YEAR_CLOSED` |  | api |
| TC-PER-011-15 | A balance-sheet line in a closed year | A posted closing | Post cash against capital dated 2025-12-20 | `201` |  | api |
| TC-PER-011-16 | The readers answer the same before, after and after the void | The 2025 and 2026 books | Read the income statement, the balance sheets and the trial balances before, after and after the void | The income statement is identical; the sheets balance with the same totals; 2026 opens with 600.00 on the year result account and nothing in the earlier years' result; after the void the earlier years' result is 600.00 again | BR-FIN-015 | api |
| TC-PER-011-17 | The trial balance's closing columns | A posted closing | Read the 2025 trial balance | The movement columns are the operations; "Cierre" holds the closing entry and balances; the closing balances are zero on result accounts |  | api |
| TC-PER-011-18 | A closing line on another account | A posted closing | As the owner, move one closing line to the cash account and check at commit | Refused at commit by the closing's agreement | BR-JRN-020 | api |
| TC-PER-011-19 | A part only while pending | A posted closing | As the owner, insert another part | Refused by `year_close_part_guard` | BR-JRN-020 | api |
