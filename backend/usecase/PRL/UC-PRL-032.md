### UC-PRL-032: Void a contribution payment

**Goal:** A mistaken contribution payment is undone.

**Description:** Slice 20g. A `PAGADO` payment, by a holder of `payroll.void` other than its recorder, with a reason; its entry reversed; refused while matched in a closed reconciliation (BR-TRE-013).

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.void`) |
| Trigger | "Anular" |

**Preconditions:** Permission `payroll.void`.

**Postconditions (Success):** The payment `ANULADO`; an `audit_event` `payroll_contribution.void` (WARNING).

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/contribution-payments/{id}/void` with `If-Match` and `{reason}` |
| 2 | System | Locks; `Postings.voidFor`; updates |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: The recorder, reconciled, not `PAGADO`** (at Step 2) `JRN_VOID_BY_AUTHOR`, `TRE_ENTRY_RECONCILED`, `PRL_CONTRIBUTION_STATUS_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `409`, `409` |

#### API Endpoint

`POST /api/v1/payroll/contribution-payments/{id}/void`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `JRN_VOID_BY_AUTHOR` (422), `TRE_ENTRY_RECONCILED` (409), `PRL_CONTRIBUTION_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-032-01 | Voided | A `PAGADO` payment | Void by another person | `200` | Reversed | api |
| TC-PRL-032-05 | A run not yet closed is no hold | A month with one closed run and a second run `APROBADA`; the month's IGSS paid | Void the approved run | `200` | The run `ANULADA`; the payment stays `PAGADO` (the trigger watches the close and the void of a closed run only) | api |

---
