### UC-ASO-082: Void a movement's DI; the movement goes back to the queue

**Goal:** Undo a posting made by mistake, by another person than its poster, and leave the movement ready to post again.

**Description:** `POST /api/v1/association/postings/{kind}/{id}/void` with `If-Match` (the movement's `ETag`, the version UC-ASO-080 shows) and the body `{reason}` (1 to 200 characters, one line). The permission is `association_entry.void` (provisional: `CONTADOR`, `ADMIN`). The entry is reversed through the ledger (`Postings.voidFor`), the record's `entry_id`, `posted_by` and `posted_at` are cleared and its version rises: it is `UNPOSTED` again, in the queue. **The voider is not the poster** (BR-APR-007, the administrator included, `JRN_VOID_BY_AUTHOR`), in the service and in the database (the poster cannot clear the posting). **Only while the entry's own month is open** (`JRN_PERIOD_CLOSED` otherwise; Open conflict #61). There is no bar between a movement's recorder and its voider.

| Field | Value |
|---|---|
| Primary Actor | A holder of `association_entry.void`, another person than the poster |
| Trigger | "Anular contabilización" on a posted movement |

**Preconditions:** Permission `association_entry.void`; the movement is posted; the entry's month is open.

**Postconditions (Success):** The entry is reversed (an `RV` entry, the original `ANULADA`); the movement is unposted; one audit event and one flagged log row `association_entry.void`.

**Rules:** BR-ASO-029, BR-APR-007

**Prototype:** V338's void of the integration (`ASOC338` L41126-41160, checked 2026-12-20).

**Counts:** none.

**Implementation Status:** Backend built (T-ASOC S6 stage 1, 2026-12-20): controller, service, api and database tests `TC-ASO-082-*`. Web pending. A posting whose month has closed is not voided (BR-JRN-019's reversal in the current month does not apply, conflict #61); no new code: the ledger's `JRN_PERIOD_CLOSED`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/association/postings/SAVING/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Runs the checks of "Every authenticated request", the gate, the header and the body |
| 3 | System | Locks the movement in its order and compares the version with `If-Match` |
| 4 | System | Checks that it is posted and that the voider is not its poster |
| 5 | System | Checks that the entry's month is open, reverses the entry (`Postings.voidFor`) |
| 6 | System | Clears `entry_id`, `posted_by`, `posted_at`, raises the version |
| 7 | System | Writes the audit event and the flagged log row, answers `200` with the movement and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_entry.void` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: Bad body or precondition header** (at Step 2) `VALIDATION_FAILED, VERSION_REQUIRED` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `fieldErrors` (no reason, too long, a control character, an unknown field); `428` without `If-Match` |

**E4: Movement not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: an unknown kind, an id that is no UUID, an id of no movement of the company |

**E5: The movement changed meanwhile** (at Step 3) `VERSION_CONFLICT` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current` |

**E6: Not posted** (at Step 4) `ASO_NOT_POSTED` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (also a second void with the right version) |

**E7: The voider posted it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document`; an `ADMIN` holding both permissions is refused alike |

**E8: The entry's month is closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.year`, `params.month`; the movement stays posted (Open conflict #61) |

#### Alternative Flows

**A1: Post again** (after Step 7) (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is posted again by UC-ASO-081 with the same reference; its record may be voided at its own use case once unposted |

**A2: An attempt to clear a posting in the database** (not a request of this endpoint) [api] (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Database | An `UPDATE` clearing `entry_id` is refused unless the entry is `VOIDED` and the person who updates is not the poster; one with no updater is refused (fail closed) |

#### API Endpoint

`POST /api/v1/association/postings/{kind}/{id}/void`: synchronous, `If-Match` required, body `{reason}`. `200` with the movement and its `ETag`.

**Sample Request** (invented)

```json
{ "reason": "Cuenta de contrapartida equivocada" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `ASO_NOT_POSTED` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-082-01 | A void returns the movement to the queue | A posted saving, a payment and a lot; another person holding `.void` | `POST` void for each | `200` | The entry `ANULADA` with its reversal; the record's `entry_id`, `posted_by`, `posted_at` empty; `state` `UNPOSTED`; the version one more; `ETag` | api |
| TC-ASO-082-02 | The poster cannot void | The poster holds `.post` and `.void` (an `ADMIN`) | `POST` void as the poster; as another | `422`; `200` | `JRN_VOID_BY_AUTHOR`; the entry stays live after the first | api |
| TC-ASO-082-03 | Void, then post again | A voided posting | `POST` UC-ASO-081 | `200` | One live entry, one reversed; the same reference; the receivable's balance equals the outstanding capital | api |
| TC-ASO-082-04 | Not posted, version, body | An unposted movement; a stale version; no reason; no header | `POST` each | `409`; `412`; `400`; `428` | `ASO_NOT_POSTED`; `VERSION_CONFLICT`; `VALIDATION_FAILED`; `VERSION_REQUIRED` | api |
| TC-ASO-082-05 | The month closed | A posting whose month has since closed | `POST` void | `409` | `JRN_PERIOD_CLOSED`; the movement stays posted and the entry live | api |
| TC-ASO-082-06 | Permission, gate, tenant | No `association_entry.void`; a company without settings; another company's movement | `POST` each | `403`; `409`; `404` | `AUTH_FORBIDDEN` with `params.permission`; `ASO_NOT_ENABLED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-082-07 | Audit and log | A void | Read the audit and the log | One each | `association_entry.void`, the log row flagged | api |
| TC-ASO-082-08 | The ledger's own void refuses the entry | A posted movement; a person with `journal.void` | `POST /api/v1/journal-entries/{id}/void` | `409` | `JRN_ENTRY_BELONGS_TO_DOCUMENT`; the entry stays live and the record keeps it | api |
| TC-ASO-082-10 | The database bars the poster and the careless | A posted record; owner-role `UPDATE`s | Clear `entry_id` as the poster; with no updater; with the entry live; change another column with it; set posting columns on a posted record | Refused | Each refused with its guard's message; the voider who is not the poster succeeds only with the entry `VOIDED` | db |
| TC-ASO-082-12 | The three columns move together | A posted saving, payment and lot; the guards set aside | `UPDATE` `posted_by` or `posted_at` to NULL | Refused | The table's `*_posting_ck` | db |
| TC-ASO-082-11 | A lot's other columns are frozen | An applied, posted lot; its payment | `UPDATE` a lot's row count; a lot's payment's entry | Refused | "a APLICADO lot does not change"; "posted with its lot, never alone" | db |
| TC-ASO-082-20 | Void on screen | A posted movement | Void with a reason as another user | Screen | The movement returns to "Por contabilizar" (`aso.accounting.spec.ts`; web pending) | e2e |

---
