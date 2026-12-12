### UC-BIL-007: Correct a pre-invoice

**Goal:** The preparer adjusts what a pre-invoice bills before it is emitted, each change with its reason.

**Description:** The amount changes only through a line's billable hours (BR-BIL-009), between 0 and its bound (a post's the lesser of its verified and contracted hours, since hours above the contract bill only on the extras line and so never twice, decided 2026-12-11 under the user's standing decision; an extras line its own bound, BR-BIL-007), with a reason; the invoice date (within the period's month) and the description may change. The line's amount, base and IVA and the total are computed again (BR-SAL-005). The corrector joins `changed_by`; a reviewed one returns to `BORRADOR` (A1).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Corregir" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`; the pre-invoice `BORRADOR` or `REVISADA`.

**Postconditions (Success):** The lines, date or description changed; `changed_by` holds the corrector; version one higher; an `audit_event` `billing_bill.correct` with each line's hours before and after and the reasons.

**Rules:** BR-BIL-009, BR-BIL-003, BR-BIL-004, BR-SAL-005, BR-APR-005

**Prototype:** V231's editable draft (no reason, no bound).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes billable hours of some lines with a reason each, the date or the description; saves |
| 2 | Web | Sends `PATCH /api/v1/billing/bills/{id}` with `{ invoiceDate, description, lines: [{ lineNo, billableHours, reason }] }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the pre-invoice `FOR UPDATE`; compares the version (E5); checks its status (E3) and each line's bound (E4) |
| 4 | System | Writes the lines with their amounts, base and IVA, the total, the date and description, adds the person to `changed_by`, writes the audit event; answers `200` with the pre-invoice and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-BIL-003, BR-BIL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceDate` `INVALID_FORMAT`, `OUT_OF_RANGE` with `params.min` and `max` (outside the period's month); `description` `REQUIRED` (`null`), `TOO_LONG` (200); `lines[n].lineNo` `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`; `lines[n].billableHours` `REQUIRED`, `OUT_OF_RANGE` (below 0; above the line's bound is E4); `lines[n].reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200); a `RENTA` line's quantity `NOT_ALLOWED_VALUE` (a rental bills its contract's quantity); an empty patch `REQUIRED`; an unknown field `UNKNOWN_FIELD` |

**E3: Not correctable** (at Step 3) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`EMITIDA`, `DESCARTADA` or `ANULADA`) |

**E4: Above the line's bound** (at Step 3) `BIL_HOURS_ABOVE_VERIFIED` (BR-BIL-009, BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.line` and `params.max`: a post's lesser of its verified and contracted hours (decided 2026-12-11 under the user's standing decision; the code keeps its registered name), an extras line's min(extras, verified − contracted) |

**E5: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: A reviewed pre-invoice** (at Step 4) (BR-BIL-004, BR-BIL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `REVISADA` one returns to `BORRADOR`; `reviewed_by` and `reviewed_at` cleared; it waits for a review again |

#### API Endpoint

`PATCH /api/v1/billing/bills/{id}`: synchronous, a merge patch. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `Content-Type: application/merge-patch+json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_STATUS_INVALID` (409), `BIL_HOURS_ABOVE_VERIFIED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-007-01 | Corrected, and a reviewed one back to draft (A1) | A `REVISADA` pre-invoice, post A 180 h of 190 verified | Post A 170 h with a reason; the date the 14th | `200`, `BORRADOR` | The line's amount, base and IVA and the total again; `changed_by` holds the corrector; `reviewedBy` `null`; the event with 180 → 170 | api |
| TC-BIL-007-02 | Bounds (E2, E4) | As above | 181 h (above the 180 contracted, within the 190 verified); −1 h; no reason; the date in the next month; a rental's quantity | `422 BIL_HOURS_ABOVE_VERIFIED` `max` 180000; `400` each | Nothing changed | api |
| TC-BIL-007-03 | Status, version, tenancy (E3, E5) | An `EMITIDA` and a `DESCARTADA` pre-invoice; a draft at version 2 | Correct each; `If-Match: "1"`; none; as company B | `409` each; `412`; `428`; `404` | | api |
| TC-BIL-007-05 | Nothing billed twice (BR-BIL-009, BR-BIL-007; decided 2026-12-11 under the user's standing decision) | Post A 180 h contracted, 190 h verified, 12 h of extras | Post A to 190 h with a reason | `422 BIL_HOURS_ABOVE_VERIFIED` `max` 180000 | The extras line still bills 10 h; nothing changed | api |
| TC-BIL-007-04 | On screen | TC-BIL-004-01's pre-invoice | "Corregir", one post's hours lower with a reason | The new total | The reason under the line | e2e |
