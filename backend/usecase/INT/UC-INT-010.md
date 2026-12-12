### UC-INT-010: Record a day's exchange rate

**Goal:** The accountant stores Banguat's reference rate of a date once, so every foreign-currency document of that date uses the same rate.

**Description:** Slice 16a (designed and built 2026-12-11; the approved list `16-v231.md`, gap G-27; BR-INT-003). Records the rate of one date and currency: `BANGUAT`, typed from Banguat's official page (its web service is slice 16e), or `MANUAL`, from another documented source, with its note. A date has one rate: a second one is refused (`INT_RATE_EXISTS`), whatever its source, and a stored rate is never changed or removed (the list names no correction; a document keeps the rate it used, c-47 b). The date is no later than today in Guatemala. "Registrar tipo de cambio" opens a dialog: Fecha (today by default), Tipo de cambio (Q por US$1) (a point or a comma as the decimal mark, up to six places), Fuente ("Banguat" by default, or "Manual"), Nota de la fuente (required for "Manual"); "Registrar" sends it; the answer adds the row and "Tipo de cambio registrado."

| Field | Value |
|---|---|
| Primary Actor | Accountant (`exchange_rate.create`: `CONTADOR`, `FIN_GER`, `ADMIN`) |
| Trigger | "Registrar tipo de cambio" on "Tipo de cambio · Banguat"; "Registrar" |

**Preconditions:** Permission `exchange_rate.create`; `Idempotency-Key`.

**Postconditions (Success):** the rate stored (version 1); an `audit_event` `exchange_rate.create` (INFO), entity type `exchange_rate`, with `currency`, `rateDate`, `rate`, `source` and `sourceNote`.

**Rules:** BR-INT-003

**Prototype:** V231 `bba32ManualSave` L15320 (upsert by date, status MANUAL VALIDADO). Deliberate differences: rows of "Prototype parity", "Tipo de Cambio · Banguat".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the date, the rate, the source and, for a manual rate, its note; clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/exchange-rates` with the body and an `Idempotency-Key` for this intention |
| 3 | System | Checks `exchange_rate.create` (E1); validates the body (E2) |
| 4 | System | In one transaction: inserts the rate unless the company has one for that currency and date (E3); writes the audit event |
| 5 | System | Answers `201` with the rate, `Location: /api/v1/exchange-rates/{id}` and `ETag: "1"` |
| 6 | Web | Shows "Tipo de cambio registrado." and reads the list again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `exchange_rate.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `currency` missing (`REQUIRED`) or not `USD` (`NOT_ALLOWED_VALUE`, `allowed`); `rateDate` missing or not a date (`REQUIRED`, `INVALID_FORMAT`), before 2000-01-01 or after today in Guatemala (`OUT_OF_RANGE`, `min`, `max`); `rate` missing (`REQUIRED`), not a string of digits with an optional point and at most six places, a JSON number included (`INVALID_FORMAT`), or not above 0 and below 1 000 (`OUT_OF_RANGE`, `min` `"0"`, `max` `"1000"`, both excluded); `source` missing or not `BANGUAT` or `MANUAL`; `sourceNote` missing for `MANUAL` (`REQUIRED`), over 500 characters after trimming (`TOO_LONG`) or with a line break or a control character (`INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`). Every error in one answer; nothing stored |

**E3: The date has a rate** (at Step 4) `INT_RATE_EXISTS` (BR-INT-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The company has a rate of that currency and date, stored before or by a request committed while this one waited on the unique key: `409` with `params` `id`, `currency`, `rateDate`, `rate` and `source` of the stored rate; nothing stored |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key`: `400 VALIDATION_FAILED` naming the header; the same key with the same body: the first answer again, nothing stored twice; with another body: `422 IDEMPOTENCY_KEY_REUSED`; while the first still runs: `409 IDEMPOTENCY_IN_PROGRESS` |

#### Alternative Flows

**A1: Banguat's rate with a note** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `BANGUAT` rate may carry a note too (where it was read); stored as sent, trimmed |

**A2: Banguat's rate fetched by the system** (slice 16e, BR-INT-015, ADR-0027; no endpoint, no session) [job]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | At 07:00 and 15:00 America/Guatemala and once when the application is ready (off unless `bba.fx.banguat.enabled`), one instance holding the pass's advisory lock calls Banguat's `TipoCambioDia` once, through the port `BanguatRates` |
| 2 | System | A failed call, a reply that does not read, a rate not above 0 and below 1 000, one of more than 6 places or one dated later than today or more than 7 days before it: nothing is written, the next run tries again |
| 3 | System | For every company with users, in the company's own transaction: the rate is stored as `BANGUAT` with no note, `created_by` null, audited as the system actor, unless the date already has a rate of the company, live or voided; a company that fails is logged and the others still store it |
| 4 | Person | A rate they do not accept is voided by any user (the system is its author, BR-INT-014) and the date's rate is typed with UC-INT-010 |

Tests: TC-INT-010-11 (stored per company, one call), TC-INT-010-12 (a typed rate stays), TC-INT-010-13 (a failed or unusable reply writes nothing), TC-INT-010-14 (Banguat's reply read; a doctype refused), TC-INT-010-15 (the stored rate serves a document).

#### API Endpoint

`POST /api/v1/exchange-rates`: synchronous, tag `INT`. **`Idempotency-Key` required** (a create, `API_CONVENTIONS.md` section 8). No `If-Match` (a create). Body: `currency` (`USD`), `rateDate` (ISO date), `rate` (decimal string, up to six places, above 0 and below 1 000), `source` (`BANGUAT`, `MANUAL`), `sourceNote` (0 to 500, single line; required for `MANUAL`). Answer: UC-INT-009's item. The rate is stored as sent, never rounded (`numeric(18,6)`, ADR-0005). The unique key `exchange_rate_date_uq` answers the race: the insert skips a conflicting row (`ON CONFLICT DO NOTHING`) and the stored rate is read back for E3, never a `500`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "currency": "USD", "rateDate": "2026-12-11", "rate": "7.62635", "source": "MANUAL",
  "sourceNote": "Tipo de cambio de referencia publicado en banguat.gob.gt el 11/12/2026" }
```

**Sample Response** `201`, `Location: /api/v1/exchange-rates/{id}`, `ETag: "1"`: UC-INT-009's item.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `INT_RATE_EXISTS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-010-01 | Record Banguat's and a manual rate (BR-INT-003) | none | A `BANGUAT` rate of today `"7.62635"` with no note; a `MANUAL` rate of yesterday `"7.8"` with its note padded by spaces | `201` each with `Location` and `ETag: "1"` | `rate` `"7.626350"` and `"7.800000"`; the note trimmed; one `exchange_rate.create` event each with the actor and the five fields | api |
| TC-INT-010-02 | The body's checks (E2) | none | `currency` `EUR`; `rate` `0`, `"1000"`, `"7.1234567"`, `"7,5"`, the number 7.5, `"-1"`; `rateDate` tomorrow in Guatemala, `1999-12-31`, `2026-02-30`; `source` `WEB`; `MANUAL` with no note, with a note of 501 characters, with a line break; an unknown field | `400 VALIDATION_FAILED` with the field and its code each | Nothing stored | api |
| TC-INT-010-03 | One rate per date (E3); tenants | A `BANGUAT` rate of a date in tenant A | A `MANUAL` rate of that date in A; two first rates of a new date at once; the date's rate in tenant B | `409 INT_RATE_EXISTS` with the stored rate's `id`, `rate` and `source`; one `201` and one `409`; `201` in B | A's rate unchanged; one row per date | api |
| TC-INT-010-04 | Permission and the key (E1, E4) | The treasurer (no `exchange_rate.create`); a holder | `POST` as the treasurer; as the holder with no key; the same key and body twice; the same key with another rate | `403` with `exchange_rate.create`; `400` naming the header; `201` twice with one id; `422 IDEMPOTENCY_KEY_REUSED` | One row stored | api |
| TC-INT-010-05 | The rate of a document's date (`ledger.api.ExchangeRates.on`, BR-INT-003) | Rates on a Friday and the Thursday before, none since | `on` that Friday; the Sunday after; the 7th day after the Friday; the 8th; the Wednesday before the Thursday | The Friday's rate; the Friday's rate with its date; the Friday's; none; none | The answer names the date of the rate used; a later rate is never taken | api |
| TC-INT-010-06 | The database keeps the rates (BR-INT-003) | none | As the owner: a rate of `EUR`; a rate of 0 and of 1 000; a `MANUAL` rate with no note and with an empty one; a note of 501; a date before 2000; a second rate of a date; as the application role an `UPDATE` and a `DELETE` | Each refused | The checks, the unique key and the grants | api |
| TC-INT-010-07 | Record a manual rate on screen | The accountant | "Registrar tipo de cambio"; a free date before today, "7,8" and "Manual" with a note; "Registrar" | "Tipo de cambio registrado."; the row "7.80000", "Manual" and the note | Rates cannot be removed, so the spec picks a date with no rate and may run again; not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-010-11 | The fetched rate is stored for each company (A2, BR-INT-015) | Two companies; a stub of the port answers today's `7.62635` | The pass | One call; a `BANGUAT` row in each, no note, `created_by` null, one audit event as the system | `rows`, `audit_event` | api |
| TC-INT-010-12 | A date that has a rate is left alone (A2) | A `MANUAL` rate of today | The pass twice | Nothing stored; the `MANUAL` rate stays | `rows` | api |
| TC-INT-010-13 | A failed fetch or an unusable reply writes nothing (A2) | A stub answering null; a rate of 0, 1 000, seven places, tomorrow, 8 days ago; no client bean | The pass | No row; the pass reports no rate | `rows` | api |
| TC-INT-010-14 | Banguat's reply is read (A2) | Banguat's documented SOAP reply; `<a/>`, text, a doctype with an entity, a rate `abc` | `HttpBanguatRates.parse` | The date and the rate; null for the others | the parsed value | api |
| TC-INT-010-15 | The stored rate serves a document (A2, BR-INT-003) | A fetched rate of today | `ExchangeRates.on(today)` | The rate, source `BANGUAT` | `source` | api |
