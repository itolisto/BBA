### UC-PAY-039: Change the payment settings

**Goal:** The accountant changes the account groups an adjustment line may not use.

**Description:** Designed and built with slice 14b-5 (BR-PAY-043). Replaces the whole list; a list equal to the current one changes nothing and writes no audit event. Nothing already prepared changes: a pending payment is checked against the settings at its approval.

| Field | Value |
|---|---|
| Primary Actor | Accountant or administrator |
| Trigger | "Guardar" on "Ajustes de pago" |

**Preconditions:** Permission `payment_setting.update`.

**Postconditions (Success):** The row written or its version one up; one `audit_event` `payment_setting.update` (WARNING) with the lists before and after.

**Rules:** BR-PAY-043

**Prototype:** None.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits the prefixes and saves |
| 2 | Web | Sends `PUT /api/v1/payment-settings` with `{ "excludedPrefixes": ["111", …] }` and `If-Match` (`"0"` when never saved) |
| 3 | System | Validates the body (E3: at most 20 prefixes of 1 to 9 digits, each once) and the version (E2) |
| 4 | System | Locks the row `FOR UPDATE` (a first save inserts it); writes with a conditional update; inserts the audit event |
| 5 | System | Answers `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`payment_setting.update`).

**E2: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E3: Invalid body** [api] `VALIDATION_FAILED`: no list, more than 20 prefixes, a prefix that is not 1 to 9 digits, a repeated prefix, an unknown field.

#### Alternative Flows

**A1: The same list**: answers `200` with the current settings and writes nothing.

#### API Endpoint

`PUT /api/v1/payment-settings` (`setPaymentSettings`): synchronous, `If-Match` required.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-039-01 | Save, change, the same list | A company that never saved | A stale version; the list with `"0"`; the same list; another with `"1"` | `412`; `200`, `ETag: "1"`; `200` unchanged; `200`, `ETag: "2"` | one audit event per change, none for the same list | api |
| TC-PAY-039-02 | Invalid bodies and permission | | No list; 21 prefixes; `"12a"`; a repeat; a user without the code | `400` with each field error; `403` | | api |
| TC-PAY-039-03 | The settings dialog | The accountant | Adds the prefix `612` and saves; then types `11a` | The saved list and its version; the second text is refused in the dialog | Nothing saved by the second; an adjustment on a `612` account is refused through the API (TC-PAY-038-01) | e2e |

---
