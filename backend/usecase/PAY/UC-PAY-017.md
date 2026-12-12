### UC-PAY-017: Record a withholding's SAT certificate

**Goal:** The accountant keeps the number and the date of the certificate SAT issued for a withholding.

**Description:** Sets or clears the certificate number (1 to 40 letters, digits, dashes, slashes and spaces) and its date of a withholding that is not `ANULADA`. The certificate is issued in SAT's portal; the company only keeps its number (a-38 c). Paying SAT does not wait for it. Both are given, or both are cleared; the date is not after today in Guatemala and not before the withholding's date.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar constancia" on a row of "Retenciones ISR"; fills the dialog; confirms |

**Preconditions:** Permissions `payment.read` and `isr_withholding.update`.

**Postconditions (Success):** The withholding's certificate fields changed, `version` one higher; an `audit_event` `isr_withholding.update` (INFO) with the old and the new values and the withholding's payment and invoice.

**Rules:** BR-PAY-005

**Prototype:** none: the prototype issues no certificate (BR-TAX-009's note).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar constancia"; types the number and the date; confirms |
| 2 | Web | Sends `PATCH /api/v1/isr-withholdings/{id}` with `{ "certificateNumber": "…", "certificateDate": "2026-12-10" }` and `If-Match` |
| 3 | System | Validates the body; in one transaction locks the withholding `FOR NO KEY UPDATE`; checks it is not `ANULADA`, then the version |
| 4 | System | Writes the two fields (the database's guard allows nothing else to change) and the audit event |
| 5 | System | Answers `200` with the withholding and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN`: `403` with `params.permission` = `isr_withholding.update`.

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`: a field other than the two, `UNKNOWN_FIELD`; only one of them given, `REQUIRED` on the other; the number blank or outside 1 to 40 characters or its characters, `INVALID_FORMAT`/`TOO_LONG`; the date not a date, after today or before the withholding's date, `OUT_OF_RANGE`.

**E3: Annulled** (at Step 3) `PAY_WITHHOLDING_STATUS_INVALID` (BR-PAY-005): `409` with `params.status` `ANULADA`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

**A1: Clear** (at Step 2): both fields `null` clear the certificate.

#### API Endpoint

`PATCH /api/v1/isr-withholdings/{id}`: synchronous, a merge patch. **`If-Match` required.** Body `{ "certificateNumber": "…" | null, "certificateDate": "YYYY-MM-DD" | null }`.

**Sample Response** `200`, `ETag: "2"`: the withholding as UC-PAY-016 shows it.

**Error codes:** `VALIDATION_FAILED` (400), `PAY_WITHHOLDING_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-017-01 | Register on screen | A pending withholding | The accountant opens "Registrar constancia", types a number and a date | The row shows the number | The certificate shows in the list | e2e |
| TC-PAY-017-02 | Set, change and clear | A pending withholding and one `PAGADA_SAT` | Set; change; clear; set on the paid one | `200` each; the paid one accepts it | One `isr_withholding.update` event each with the old and new values; `version` rises; the status is unchanged | api |
| TC-PAY-017-03 | Refusals | An `ANULADA` withholding | Patch it; only the number; a date in the future; a date before the withholding's; a 41-character number; `status` in the body; as the treasurer (no `isr_withholding.update`); without `If-Match`; `If-Match: "0"`; another tenant's id | `409 PAY_WITHHOLDING_STATUS_INVALID`; `400`s; `403`; `428`; `412`; `404` | Nothing changed after each | api |
| TC-PAY-017-04 | The database freezes the rest | A posted withholding | As the owner role, update its amount, its month and its status to `ANULADA` after `EN_PAGO_SAT` | Each refused | The certificate columns alone accept an update | api |

---
