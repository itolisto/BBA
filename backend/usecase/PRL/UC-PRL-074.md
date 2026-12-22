### UC-PRL-074: See a payment lot with its lines (method and the bank details' snapshot)

**Goal:** Treasury, the reviewer and the approver read one payment lot of a run: its number, status, bank, amount and the people it pays, each with the payment method and the bank details taken when the run was submitted.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 `PayrollGT` L35417, L35442-35480, L35896). A `payroll` read. The lot's `number` is `LOT-YYYY-NNNNNN` from the `LOT` counter, the year that of the run's period end (BR-PRL-051; BR-NUM-002, the user's decision of 2026-12-21 that closes conflict #44); the month, the cut and the complementary sequence are the lot's own fields (`periodMonth`, `periodKind`, `sequence`). The answer holds the lot (`id`, `number`, `sequence`, `status` `POR_PAGAR`, `PAGADO` or `ANULADO`, `amount`, `bankAccount` (`id`, name; null until the first lot's payment fixes the run's bank), the run (`id`, `number`, `kind`, period), `createdBy`/`createdAt`, the live payment (`id`, `date`, `transferReference`, `entryNumber` of NOM and `provisionEntryNumber`) once paid) and its `lines`, sorted by employee code: the employee (`id`, `code`, name), `source` (`RUN`, or `CASE` with the `heldCaseId`), `method` (`TRANSFERENCIA` or `CHEQUE`), for a transfer the `bankName`, `accountType` and `accountNumberMasked` (its last four digits only: the full number is read only by the bank file, UC-PRL-027), the cheque number once paid, and `net`. The lines are the snapshot of the submission (BR-PRL-051), never re-read from the employee's record. A lot of another company answers `404`.

**Final pass (2026-12-22, PAY-05; built):** `payment` also answers `entryId` and `provisionEntryId`, the ids of the payment's entry and of the lot's PROV entry (null when the lot has none), so the page links each number to its entry; TC-PRL-074-01 asserts them.

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`), reviewer, approver or any reader (`payroll.read`) |
| Trigger | Opens a lot from "Lotes de pago" or from its run |

**Preconditions:** Permission `payroll.pay` or `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-051, BR-PRL-033

**Prototype:** V338 `PayrollGT` L35417 (the recipients taken at the send), L35442-35480 (the lot and its lines), L35896 (the approver sees the recipients).

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web). **Updated 2026-12-21 (NUM stage 2, the user's V338 wave-end decision; BR-NUM-002):** the lot's number is drawn from the `LOT` counter as `LOT-YYYY-NNNNNN` (the year of the run's period end); `payroll_lot_number_ck` follows; TC-PRL-074-05 (api); the lot page and the run's lot row show the sequence of a complementary lot from `sequence`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/lots/{id}` |
| 2 | System | Reads the lot and its lines of the company; masks the account numbers |
| 3 | System | `200` with the lot, `ETag` its version |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Not found** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, another company's lot included |

#### API Endpoint

`GET /api/v1/payroll/lots/{id}`: synchronous, no body, not a list (**pagination** none; no filters; the lines are all returned: a lot holds at most the run's employees, and `PRL_ENTRY_TOO_LARGE` bounds the entries, not the lines). **`If-Match` and `Idempotency-Key` not used.** `ETag` the lot's version.

**Counts:** none (the lines of one lot).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-074-01 | A lot with its lines | A run approved with two transfer employees and one cheque employee; the lot unpaid; then paid | Read the lot | `200` | The number `LOT-2026-000001`; three lines with their method and bank snapshot; the account numbers masked to four digits; `bankAccount` null until paid, then set; the payment and both entries' numbers once paid | api |
| TC-PRL-074-02 | The snapshot is not re-read | An employee's bank details changed after the submission | Read the lot | `200` | The line still shows the snapshot's bank and account | api |
| TC-PRL-074-03 | No permission, another company, unknown id | A session with neither `payroll.pay` nor `payroll.read`; a lot of company B; an unknown id | Read each | `403`, `404`, `404` | `AUTH_FORBIDDEN` with `params.permission`; `RESOURCE_NOT_FOUND`; a session with `payroll.pay` alone reads the lot (`200`: the treasurer's "Por atender" line opens on it, TC-REP-004-23) | api |
| TC-PRL-074-04 | On screen | Treasury opens a lot | Opens the lot | The lines with their method and masked account; the status | | e2e |
| TC-PRL-074-05 | The number is the series', not the cut's | Two runs of one company approved one after the other; a lot inserted by the owner with the old shape `LOT-2026-11-Q2-C09` | Read both lots; insert | `200`; refused | `LOT-2026-000001` and `LOT-2026-000002` in order of creation, the month, the cut and the sequence in their own fields; the insert refused by `payroll_lot_number_ck` (BR-NUM-002, BR-PRL-051) | api |

---
