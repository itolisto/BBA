### UC-INT-018: Void a stored exchange rate

**Goal:** The accountant corrects a mistyped rate: another person voids it, and the date takes the rate typed again.

**Description:** Slice 16b stage 1 (designed and built 2026-12-11; the "As built, 16a" note of the approved list `16-v231.md`, the standing decision of 2026-12-11; BR-INT-014). Voids one stored rate with a reason of 3 to 500 characters. The rate is locked `FOR UPDATE`, so a supplier invoice that cites it (`FOR SHARE`, UC-PAY-003) either committed before the void reads its holds or waits and finds the rate voided. The void is refused when the typist asks for it (`JRN_VOID_BY_AUTHOR`, BR-APR-007) and while a posted supplier invoice converted at the rate (`INT_RATE_IN_USE`; from slice 16c also an import file or a DUCA). A voided rate is no rate for `ledger.api.ExchangeRates`; its date takes a new one (UC-INT-010) and the voided row stays in the list with its status, who voided it, when and why. A document keeps the rate it cited.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`exchange_rate.create`: `CONTADOR`, `FIN_GER`, `ADMIN`), not the one who typed the rate |
| Trigger | "Anular" on a rate's row of "Tipo de cambio · Banguat" |

**Preconditions:** Permission `exchange_rate.create` (the void takes no code of its own: the standing decision of 2026-12-11); `If-Match` with the version read.

**Postconditions (Success):** the rate `VOIDED` (version up by one) with `voidedAt`, `voidedBy` and `voidReason`; an `audit_event` `exchange_rate.void` (INFO), entity type `exchange_rate`, with `currency`, `rateDate`, `rate` and `reason`.

**Rules:** BR-INT-014, BR-INT-003, BR-APR-007

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular" on a rate, types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/exchange-rates/{id}/void` with `If-Match` and `{ "reason" }` |
| 3 | System | Checks `exchange_rate.create` (E1), the version (E2) and the reason (E2) |
| 4 | System | Locks the rate `FOR UPDATE`; refuses it voided already (E3), typed by the caller (E4) or cited by a posted document (E5) |
| 5 | System | Marks it `VOIDED`; writes the audit event; answers `200` with the rate and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-INT-014): `403` with `params.permission` = `exchange_rate.create`.

**E2: Version or body** (at Step 3) `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `VALIDATION_FAILED` (`reason` missing, under 3 or over 500 characters, or with a control character).

**E3: Already voided** (at Step 4) `INT_RATE_VOIDED` (409, BR-INT-014).

**E4: Voided by its typist** (at Step 4) `JRN_VOID_BY_AUTHOR` (422, BR-APR-007) with `params.document` = `EXCHANGE_RATE`.

**E5: A document converted at it** (at Step 4) `INT_RATE_IN_USE` (409, BR-INT-014) with `params.document` (`SUPPLIER_INVOICE`). The invoice must be voided first.

**E6: Not found** (at Step 4) `RESOURCE_NOT_FOUND` (404): an unknown id or another company's.

#### Alternative Flows

**A1: Retyping** (after Step 5): the date is free: UC-INT-010 records the corrected rate.

#### API Endpoint

`POST /api/v1/exchange-rates/{id}/void`: synchronous, tag `INT`, `If-Match` required, no `Idempotency-Key` (a second call answers `INT_RATE_VOIDED`). Body `{ "reason": string }`. `200` with the rate (UC-INT-009's item with `status`, `voidedAt`, `voidedBy`, `voidedByName`, `voidReason`) and `ETag`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "reason": "Cotización mal digitada" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_REQUIRED` (428), `VERSION_CONFLICT` (412), `JRN_VOID_BY_AUTHOR` (422), `INT_RATE_VOIDED` (409), `INT_RATE_IN_USE` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-018-01 | A rate is voided by another person and typed again (E1..E5, A1) | A rate typed by the accountant | The typist voids it; another holder voids with a stale version, with a 2-character reason, then rightly; the same again; a user without the code; the date's rate typed again; the list | `422 JRN_VOID_BY_AUTHOR`; `412 VERSION_CONFLICT`; `400`; `200` with `status` `VOIDED` and `ETag: "2"`; `409 INT_RATE_VOIDED`; `403`; `201`; both rows listed | `voidedBy`, `voidedAt`, `voidReason`; the date's lookup finds the new rate; one `exchange_rate.void` event | api |
| TC-INT-018-02 | The database keeps the void (BR-INT-014) | A voided rate | As the owner: an `UPDATE` of a voided rate, of the rate's value, of a rate that is not voided with no reason or one of a character, a `DELETE`, a second active rate of the date | Each refused | `exchange_rate_guard`, `exchange_rate_void_ck`, `exchange_rate_void_reason_ck`, `exchange_rate_date_uq` | api |
| TC-INT-018-03 | A rate is voided on screen | A rate typed by the accountant | The finance manager clicks "Anular" on its row, types the reason | The row says "Anulado" and has no "Anular" | the toast | e2e |
