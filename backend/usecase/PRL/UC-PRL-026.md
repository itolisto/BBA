### UC-PRL-026: Pay an approved run from a bank account

**Goal:** Treasury pays a run's whole net in one bank movement (c-124 b).

**Description:** Slice 20e. For an `APROBADA` run, unpaid, from an active GTQ bank account (`BankAccounts` shared, `markUsed`), only while every employee has verified bank details (BR-SUP-023): one EG entry (origin `PAYROLL`) debiting `SALARIES_PAYABLE` and crediting the bank's account on the payment's date. The run turns `PAGADA`; its number is the bank file's reference.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | "Pagar planilla" |

**Preconditions:** Permission `payroll.pay`.

**Postconditions (Success):** A `payroll_payment` with its entry; the run `PAGADA`; an `audit_event` `payroll_payment.create`.

**Rules:** BR-PRL-033, BR-NUM-001

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/payment` with `Idempotency-Key` and `{bankAccountId, date}` |
| 2 | System | Locks the period, then the run (it must be `APROBADA`), the employees in id order (their bank details verified, BR-SUP-023), the bank account (shared, `markUsed`); posts the entry EG (debit `SALARIES_PAYABLE` per branch, cost centre and business line of the run's lines, credit the bank) dated on the payment's date, not before the period's end (field `date`, `OUT_OF_RANGE`) |
| 3 | System | `201` with the run (`PAGADA`, its `payments` listing the payment), `ETag` the run's version; a run with a net of 0 answers `PRL_RUN_EMPTY` (built, slice 20e) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not approved or paid** (at Step 2) `PRL_RUN_STATUS_INVALID` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: An inactive or foreign-currency account** (at Step 2) `VALIDATION_FAILED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REFERENCE_INACTIVE` or `NOT_ALLOWED_VALUE` on `bankAccountId`. `400` |

**E4: Bank details not verified** (at Step 2) `PRL_BANK_NOT_VERIFIED` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.employees` |

**E5: A date before the period's end, or nothing to pay** (at Step 2) `VALIDATION_FAILED`, `PRL_RUN_EMPTY` (BR-PRL-033)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `OUT_OF_RANGE` on `date` (`400`); a run whose net is 0 answers `PRL_RUN_EMPTY` (`422`) |

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/payment`: synchronous. **`Idempotency-Key` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_BANK_NOT_VERIFIED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-026-01 | Paid | An approved run, all details verified | Pay | `201` | One EG entry for the net; `PAGADA` | api |
| TC-PRL-026-02 | Unverified details | One employee unverified | Pay | `422` | Its code | api |
| TC-PRL-026-03 | The database's guards | Owner SQL breaking each clause of the payment's guard and agreement | Write | Refused with the clause's own text | Nothing commits; no payment of a run that is not approved, of another net, before its period's end, from an inactive or foreign-currency account, with another document's entry, or voided alone; the run `PAGADA` exactly while one live payment stands | api |

---
