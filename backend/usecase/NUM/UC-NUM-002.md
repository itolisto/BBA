### UC-NUM-002: Set the prefix and the start number of a series

**Goal:** An administrator chooses, for one type of document and one year, the prefix its numbers carry and the number the year's series starts from, before the year's first number is given.

**Description:** Designed 2026-12-21 (UX audit decision UX-15; BR-NUM-003; **provisional**: Claude's recommendation, user pre-authorised 2026-12-21, for the two limits below). The type's code identifies the series everywhere; the setting changes only the text of the numbers given afterwards (`PREFIX-YYYY-NNNNNN`) and where the count begins. It is allowed only while no number of that type and year has been given, and a prefix may not be one another type of that year already carries (the type's own code counts for a type with no setting). Setting the defaults again (the type's code and 1) is how a setting is undone. Nothing already given changes.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | On "Series de numeración" clicks "Configurar" on a row whose series has not started, edits the prefix and the start number, "Guardar" |

**Preconditions:** Permission `company.update` (the company's configuration, `ADMIN` in the seeds; reading the list stays `numbering.read`, UC-NUM-001).

**Blocked on open conflict #64** (BR-NUM-002, Confirmed, says every series restarts at 1 each year with the type as its prefix; the rule is not edited): this use case is not to be built until the user confirms BR-NUM-003 as the winner. Recommendation noted in the conflict row: BR-NUM-003.

**Postconditions (Success):** The setting of the type and year holds the prefix and the start number; the next number the series gives is `PREFIX-YYYY-` with the start number's six digits; an `audit_event` `number_series.configure` (entity type `number_series`, entity id the type and year, `INFO`) holds `type`, `year`, and `prefix` and `startNumber` before and after.

**Rules:** BR-NUM-003, BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** none: `correlativo()` L705-707 has fixed prefixes and no setting (`UseCase-NUM.md`, "Prototype parity"). Deliberate difference: the setting exists, per year, audited.

**Clients:** web and api.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | On "Series de numeración", picks the year and a row marked "Sin iniciar"; "Configurar" opens a dialog with the prefix (the type's code by default) and the start number (1 by default) |
| 2 | Web | Sends `PUT /api/v1/number-series/OC/2027` with `{ "prefix": "ORD", "startNumber": 5000 }` |
| 3 | System | Validates the type (one of the catalogue), the year (2000 to 2999) and the body: `prefix` 2 to 4 capital letters A to Z, `startNumber` a whole number from 1 to 999 999, both required |
| 4 | System | In one transaction, takes the lock that every number of this type and year takes (so a number cannot be given in between), and checks that the series has not started: no counter row, or none whose value is above 0 |
| 5 | System | Checks that the prefix is not the effective prefix of another type of that year (the setting of another type, or its code when it has none) |
| 6 | System | Writes the setting (inserts or replaces the one row of the type and year) and the `audit_event` |
| 7 | System | Answers `200` with the series' item as UC-NUM-001 shows it |
| 8 | Web | Shows "Serie configurada" and the row with its new prefix and "Próximo número" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update` |
| 2 | Web | "Configurar" is offered only with it |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-NUM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` on a missing or null `prefix` or `startNumber`; `INVALID_FORMAT` on a prefix that is not 2 to 4 capital letters; `OUT_OF_RANGE` (`min` 1, `max` 999 999) on a start number outside the range or not whole; `UNKNOWN_FIELD` on any other field. Every error in one answer |

**E3: Unknown type or year** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A type outside the catalogue, or a year that is not an integer from 2000 to 2999: `404` (the path names no resource) |

**E4: The prefix is another type's** (at Step 5) `VALIDATION_FAILED` (BR-NUM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `NOT_UNIQUE` on `prefix`; nothing is written. A prefix equal to the type's own code is always allowed (it is the default) |
| 2 | Web | Shows the error under the prefix field |

**E5: The series has started** (at Step 4) `NUM_SERIES_STARTED` (BR-NUM-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A number of this type and year has been given: `409` with `params.type`, `params.year` and `params.lastNumber`; nothing is written |
| 2 | Web | The row shows "Iniciada" with an ⓘ saying a started series cannot be changed (the prefix and the start number are fixed once the first number is given); the dialog is not offered |

#### Alternative Flows

**A1: Nothing changes** (at Step 6) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body repeats the stored values (or the defaults with no setting stored): `200`, no audit event |

**A2: Back to the defaults** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Restablecer" sends the type's code and 1 |
| 2 | System | Stores them as any other setting (audited); the series gives `OC-2027-000001` again |

#### API Endpoint

`PUT /api/v1/number-series/{type}/{year}`: synchronous, a full replacement of the two-field setting. **No `If-Match` and no `Idempotency-Key`** (deliberate difference from `API_CONVENTIONS.md`, sections 7 and 8: the setting has no id or version of its own, a repeat leaves it as it is, and the state that matters, "not started", is checked under the lock of step 4). No pagination, no filters.

**Sample Request** `PUT /api/v1/number-series/OC/2027`

```json
{ "prefix": "ORD", "startNumber": 5000 }
```

**Sample Response** `200`

```json
{ "type": "OC", "year": 2027, "prefix": "ORD", "startNumber": 5000, "lastValue": 0, "lastNumber": null,
  "nextNumber": "ORD-2027-005000", "given": 0, "settable": true }
```

**Counts:** none.

**Build consequences** (not behaviour; for the build's plan): a table of the settings (tenant, type, year, prefix, start number, standard columns; primary key `(tenant_id, type, year)`; a unique `(tenant_id, year, prefix)` across the rows with a setting; the "effective prefix of a type with no setting" part of E4 is checked in the service under the lock). `NumberSequences.next` and `peek` read it; `number_sequence_start` (a counter starts at 1) becomes "a counter starts at its start number"; the type check `^[A-Z]{2,4}$` on the counter stays (the type, not the prefix); `journal_entry_number_guard` rebuilds the entry's number from the type and must use the prefix: **ledger-core work, one track at a time**. The documents that store a number as text keep their numbers; each module's `number` column checks must not assume the prefix equals the type.

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `NUM_SERIES_STARTED` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401). **`NUM_SERIES_STARTED` is new** (`409`, params `type`, `year`, `lastNumber`, rule BR-NUM-003); it joins `backend/ERROR_CODES.md` under a new heading `NUM` and the web's translations in the build, not before: a row with no enum fails the registry test and the web's `i18n-check`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-NUM-002-01 | Configure a series on screen | The administrator; 2027 with no numbers | "Configurar" the OC row of 2027, prefix ORD, start 5000, "Guardar" | The notice; the row reads ORD with "Próximo número" ORD-2027-005000 | The row of a started series offers no "Configurar" | e2e |
| TC-NUM-002-02 | The setting and the first number | No number of OC in 2027 | `PUT` ORD and 5000; then a purchase order dated 2027 | `200`; the order's number | `ORD-2027-005000`, the next `ORD-2027-005001`; `lastValue` 5001; `given` 2; the 2026 numbers of OC unchanged | api |
| TC-NUM-002-03 | Audit event | A series with no setting | `PUT` ORD and 5000 | `200` | One `audit_event` `number_series.configure` with the actor, `type`, `year`, and `prefix` and `startNumber` before (`OC`, 1) and after | api |
| TC-NUM-002-04 | Invalid body | none | No `prefix`; `"prefix": "or"`; `"ORDEN5"`; `"startNumber": 0`; `1000000`; `1.5`; `"year": 2027` in the body | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `OUT_OF_RANGE`, `OUT_OF_RANGE`, `UNKNOWN_FIELD`; nothing written | api |
| TC-NUM-002-05 | Unknown type or year | none | `/number-series/ZZ/2027`; `/number-series/OC/1999`; `/number-series/OC/abc` | `404 RESOURCE_NOT_FOUND` each | | api |
| TC-NUM-002-06 | A prefix another type carries | OC set to ORD for 2027; no setting on TRA | `PUT` TRA with ORD; `PUT` OC with TRA; `PUT` TRA with OC; the first again for 2028 | `400 VALIDATION_FAILED`; `400`; `200`; `200` | `NOT_UNIQUE` on `prefix` for the first two (ORD is OC's, TRA is TRA's own code); OC's own code is free once OC has ORD, so the third passes; another year takes ORD | api |
| TC-NUM-002-07 | A started series is fixed | A purchase order numbered in 2026 | `PUT /number-series/OC/2026` | `409 NUM_SERIES_STARTED` | `params.type` `OC`, `params.year` 2026, `params.lastNumber` `OC-2026-000001`; the setting unchanged | api |
| TC-NUM-002-08 | A number cannot slip in | A setting being written; a purchase order being saved at once | Both in parallel | One of the two orders; never a number under the old prefix after the setting committed | Either the order took `OC-…` and the `PUT` answered `409`, or the setting won and the order took `ORD-…` | api |
| TC-NUM-002-09 | Defaults and no change | A setting ORD, 5000 | `PUT` OC and 1; the same again | `200` twice | The first audited; the second no event; `nextNumber` `OC-2027-000001` | api |
| TC-NUM-002-10 | No permission | A user with `numbering.read` only | `PUT` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-NUM-002-11 | Tenant isolation | Settings in tenants A and B | As a user of B, `PUT` OC 2027; read as A | `200` | A's setting and numbers unchanged; the same prefix in A and B does not clash | api |
| TC-NUM-002-12 | A journal entry under a prefix | `DI` set to `PD` for 2027, an entry dated 2027 | Post a manual entry (UC-JRN-001) | The entry's number | `PD-2027-000001`; its `type` still `DI`; the books and filters that select by type still find it | api |
