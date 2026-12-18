### UC-PRL-072: Void a paid application

**Goal:** A paid benefit application made by mistake is undone: its entry reversed and its amount back in the cycle's balance.

**Description:** T-PRL P4 (N-41; built 2026-12-15). For a `PAGADA` application, by a holder of `payroll.void` **other than the payer** (BR-APR-007: whoever recorded the payment does not void it, an administrator included; the requester and the approver are not barred by the list, only the payer, `JRN_VOID_BY_AUTHOR` with `params.document` `PAYROLL_BENEFIT_PAYMENT`; the database proves it too), with a reason. **It is refused once a 20h run nets the application** (`PRL_APPLICATION_NETTED`, `params.run`): the run's close sets `netted_run_id`, and the run is voided first (UC-PRL-025), which clears it. It is refused while its entry is matched in a closed reconciliation (`TRE_ENTRY_RECONCILED`, BR-TRE-013). `Postings.voidFor` reverses the entry (BR-JRN-019); the application turns `ANULADA` with `voided_by`, `voided_at` and `void_reason`, and the amount leaves `applied` (UC-PRL-060). **The bank reference is treated as UC-PRL-029 does for a run's payment** (the user's list says "released"; the registry's own rule keeps a cheque's number claimed when its document is voided, c-82 c, BR-TRE-018): a transfer's reference is released and a cheque's number stays claimed, so a new payment of an application takes a new cheque number. Lock order: the application (read for `netted_run_id` under its lock, which the run's close also takes), then `Postings.voidFor`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular pago" on a paid application |

**Preconditions:** Permission `payroll.void`; the caller did not pay the application.

**Postconditions (Success):** The application `ANULADA`; the entry reversed; an `audit_event` `payroll_benefit_application.void` (WARNING) with the reason.

**Rules:** BR-PRL-050, BR-APR-007, BR-TRE-013, BR-TRE-018

**Prototype:** None: V270 voids no paid application.

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)). Provisional: the cheque keeps its claim as UC-PRL-029's. TC-PRL-072-04 (`PayrollRunApiTest`) and TC-PRL-072-05 (`BenefitApiTest`) written 2026-12-18.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/benefit-applications/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks the application; compares the version; checks it `PAGADA` and not netted; validates the reason |
| 3 | System | Refuses the payer (`refuseVoidByAuthor`) |
| 4 | System | `Postings.voidFor` reverses the entry (refused while it is reconciled); releases a transfer's reference |
| 5 | System | Marks the application `ANULADA`; writes the audit event |
| 6 | System | `200` with the application and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.void` |

**E2: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |

**E3: Not paid** (at Step 2) `PRL_BENEFIT_STATUS_INVALID` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The application is not `PAGADA` (a second void included): `409`, `params.status` |

**E4: A 20h run nets it** (at Step 2) `PRL_APPLICATION_NETTED` (BR-PRL-050, BR-PRL-036)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `netted_run_id` is set: `409`, `params.run` (the run's id); nothing written |

**E5: The payer voids** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.document` `PAYROLL_BENEFIT_PAYMENT`, an administrator included; nothing is written |

**E6: The entry is reconciled** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the entry is matched in a `CERRADO` reconciliation: `409`; nothing is written until it is reopened |

**E7: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing (`REQUIRED`), outside 1 to 500 characters (`TOO_LONG`) or with a control character (`INVALID_FORMAT`): `400` |

**E8: The reversal's period is not open** (at Step 4) `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` (BR-JRN-004, BR-JRN-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger refuses the reversal's date as it does every void: `409`; nothing is written |

#### API Endpoint

`POST /api/v1/payroll/benefit-applications/{id}/void`: synchronous. **`If-Match` required** (the application's version).

```json
{ "reason": "Transferencia a una cuenta equivocada" }
```

The answer is UC-PRL-067's shape with `status` `ANULADA`, `voidedBy`, `voidedAt` and `voidReason`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_STATUS_INVALID` (409), `PRL_APPLICATION_NETTED` (409), `JRN_VOID_BY_AUTHOR` (422), `TRE_ENTRY_RECONCILED` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-072-01 | A paid application voided | A paid application; another holder of `payroll.void` | Void with a reason | `200` | `ANULADA`; the entry reversed; `audit_event` `payroll_benefit_application.void`; UC-PRL-060's `applied` back to 0; a transfer's reference free again | api |
| TC-PRL-072-02 | A cheque keeps its claim | A paid application by cheque, voided | Pay a new application with the same number; with a new one | `409`, `201` | `TRE_REFERENCE_DUPLICATE` for the old number (c-82 c, as TC-PRL-029-02) | api |
| TC-PRL-072-03 | The payer | The payer holds `payroll.void` (an administrator among them) | Void | `422` | `JRN_VOID_BY_AUTHOR` with `document` `PAYROLL_BENEFIT_PAYMENT`; the application `PAGADA`; the owner role writing `voided_by` equal to `paid_by` is refused by the check; the requester and the approver may void | api |
| TC-PRL-072-04 | Netted by a run | An aguinaldo run closed with the application netted; then the run voided | Void the application; void the run; void the application | `409`, `200`, `200` | `PRL_APPLICATION_NETTED` with `params.run`; the run's void clears `netted_run_id` | api |
| TC-PRL-072-05 | Reconciled | The entry's bank line matched in a closed reconciliation | Void | `409` | `TRE_ENTRY_RECONCILED`; nothing written | api |
| TC-PRL-072-06 | Not paid, stale, bad reason, no permission, another tenant | An `AUTORIZADA` application; a stale version; no reason; a holder of `payroll.pay` only; company B's application | Void each | `409`, `412`, `400`, `403`, `404` | `PRL_BENEFIT_STATUS_INVALID` with `params.status`; `params.permission` `payroll.void` | api |
| TC-PRL-072-07 | On screen | A finance manager; a paid application | "Anular pago" with a reason | The application "Anulada" in the tab | | e2e |

---
