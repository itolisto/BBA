### UC-ASO-025: Void an unposted savings record (another person)

**Goal:** Cancel a savings record recorded by mistake, by someone other than who recorded it, with a reason.

**Description:** Body: `reason` (1-300 characters). `If-Match` required. The record must be `REGISTRADO` and not posted to the ledger (slice S6 fills `entry_id`); a posted or already void record is `ASO_SAVING_POSTED` (`params.reason` `POSTED` or `VOIDED`). Whoever recorded it never voids it, `ADMIN` included: `JRN_VOID_BY_AUTHOR` with `document` `ASSOCIATION_SAVING` (BR-APR-007; the database's `association_saving_guard` refuses it alike). A void of a deposit or a payroll record is refused when it would take the ordinary or the extraordinary balance below zero at any date from the record's date on (BR-ASO-008, `ASO_SAVING_BELOW_ZERO`); a withdrawal's void always passes. The member is locked first, then the record is read again under the lock. The record is kept as `ANULADO` with who, when and why, and its number is never reused. Taken provisionally: V338 has no void (T-ASOC list, S2).

| Field | Value |
|---|---|
| Primary Actor | Association manager (`association_saving.void`) |
| Trigger | "Anular" on a record of the member's ledger |

**Preconditions:** Permission `association_saving.void`.

**Postconditions (Success):** The record `ANULADO`, with `voidedBy`, `voidedAt` and `voidReason`, version one higher; `association_saving.void` in the log and the audit.

**Rules:** BR-ASO-008, BR-APR-007

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (an action on one record).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST .../savings/{id}/void` with the reason and `If-Match` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the record's member, locks the member, and reads the record again under the lock |
| 4 | System | System checks the version, that the record is `REGISTRADO` and unposted, and that the voider is not who recorded it |
| 5 | System | For a deposit or a payroll record System replays the balances without it; a balance below zero refuses the void |
| 6 | System | System updates the record, writes the log and the audit event |
| 7 | System | System answers `200` with the record and its new `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_saving.void` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT, VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` |

**E4: Posted** (at Step 4) `ASO_SAVING_POSTED` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason` `POSTED` (the record has an `entry_id`) |

**E5: Already void** (at Step 4) `ASO_SAVING_POSTED` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.reason` `VOIDED` |

**E6: Below zero** (at Step 5) `ASO_SAVING_BELOW_ZERO` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.kind` and `params.date`: a later withdrawal lives on this deposit |

**E7: The same person** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `ASSOCIATION_SAVING` |

**E8: Invalid body, not found** (at Step 2) `VALIDATION_FAILED, RESOURCE_NOT_FOUND` (BR-ASO-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (no reason, over 300 characters); `404` (no such record, or another company's) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/savings/{id}/void`: synchronous. Body: `{reason}`. `If-Match` required (the record's version); no `Idempotency-Key` (an action on one version: replayed, it answers `412`). It writes an `audit_event` (`association_saving.void`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `ASO_SAVING_POSTED` (409), `ASO_SAVING_BELOW_ZERO` (422), `JRN_VOID_BY_AUTHOR` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-025-01 | A record voided by another person | A deposit recorded by the operator | The manager voids it with a reason | `200` | `status` `ANULADO`; `voidedBy` the manager; the version is 2; the ledger's balances drop it; `association_saving.void` audited; the number stays | api |
| TC-ASO-025-02 | The same person is refused | A record recorded by the user who voids it, `ADMIN` included | `POST` void | `422` | `JRN_VOID_BY_AUTHOR` with `params.document` `ASSOCIATION_SAVING`; nothing changes | api |
| TC-ASO-025-03 | A deposit that funds a later withdrawal | A deposit of 100000 and a later withdrawal of 80000 | Void the deposit; void the withdrawal; void the deposit again | `422`; `200`; `200` | `ASO_SAVING_BELOW_ZERO` with `params.kind` and `params.date`; a withdrawal's void always passes; the deposit then voids | api |
| TC-ASO-025-04 | Version, already void, posted | A record; one with `entry_id` set as the owner role | A stale `If-Match`; no `If-Match`; the void again; the posted one | `412`; `428`; `409`; `409` | `VERSION_CONFLICT` with `params.current`; `VERSION_REQUIRED`; `ASO_SAVING_POSTED` with `params.reason` `VOIDED` and `POSTED` | api |
| TC-ASO-025-05 | The database keeps the void | A record | As the owner role: void it as its author; void an `ANULADO` record again; change an amount; void a record with an entry | Each refused | The guard's messages | api |
| TC-ASO-025-06 | Permission, body, tenant | An operator without `association_saving.void`; another company | The operator voids; no reason; a reason of 301 characters; another company's record | `403`; `400`; `400`; `404` | `AUTH_FORBIDDEN` with `params.permission`; `VALIDATION_FAILED`; `RESOURCE_NOT_FOUND` | api |
| TC-ASO-025-07 | A void on the member's ledger | A record recorded by another user | "Anular" with a reason | Screen | The row shows `ANULADO`; the author sees "Anular" disabled with the reason (`aso.savings.spec.ts`) | e2e |
| TC-ASO-025-08 | The database names the voider and the person who updates | A record | As the owner role: void it with no voider and no updater; with a voider and no updater; with both the same other person | Refused; refused; accepted | The guard's "the voider is the person who updates", ahead of the status check; a missing author never passes the bar (`AssociationSavingApiTest`) | db |

---
