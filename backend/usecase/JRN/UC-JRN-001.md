### UC-JRN-001: Post a manual journal entry

**Goal:** The user records an accounting entry that is in the books at once.

**Description:** The user gives a date, the entry's class (`DI` diario, `AJ` ajuste or `AP` apertura; `DI` when none is given; since slice 12e), an optional partner (a customer, a supplier or, since slice 14b stage 4, an employee of the company, copied to every line; required when a line's account says so, BR-JRN-017; since slice 12e), an optional concept, an optional reference (the number of the document behind the entry) and the lines (account, debit or credit, optional description, and the branch, cost centre, business line and project the line belongs to; each optional unless its account requires it, BR-JRN-013). The system checks the entry, gives it a number and posts it in the same transaction. An entry is never edited afterwards: a mistake is voided by a reversal (UC-JRN-004).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Contabilizar" on the entry screen |

**Preconditions:** Permission `journal.post`. The period of the date has been opened (UC-PER-002) and is open.

**Postconditions (Success):** One `journal_entry` with status `POSTED`, the type sent (`DI` when none), origin `MANUAL`, its number and its partner, if any, exists with its lines, each carrying the entry's partner; the counter of that type and the entry's year has moved by one; an `audit_event` `journal_entry.post` exists; the request's idempotency record is stored. Nothing else changes: no balance is stored (balances are computed by reports).

**Rules:** BR-JRN-001, BR-JRN-002, BR-JRN-003, BR-JRN-004, BR-JRN-006, BR-JRN-007, BR-JRN-012, BR-JRN-010, BR-JRN-011, BR-JRN-013, BR-JRN-017, BR-COA-008, BR-DIM-002, BR-PER-004, BR-NUM-001, BR-JRN-023, BR-APR-005

**Prototype:** `crearPartida` L2848-2854 (the override; the base at L718-756 is dead), the manual screen `partidaManual` L8448 with its save `ledgerSaveJournal` L7430-7468. Kept from the prototype's form: the optional reference (`j18Ref` L9016, stored at L2853; added 2026-11-20 after the coverage review, P2). Deliberate differences: the number comes from a counter row, not a count of existing entries (BR-NUM-001); a month with no period is refused instead of created (BR-PER-004); a line with no amount is refused instead of dropped silently; amounts are validated as integers; inactive accounts are refused (BR-JRN-011), and a line on an account that requires a dimension must carry it (BR-JRN-013; the prototype stores the flags and never reads them); a dimension value must exist and be active (the prototype keeps a typed cost centre or project that matches none); the action needs a permission and is audited (the prototype checks neither); the origin of the lines is not in this slice. Since slice 12e (2026-12-07) the class and the partner of V136's entry form are ported (D1, c-17 a, c-68 a).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the date, the class ("Diario" by default, "Ajuste" or "Apertura"; since slice 12e, the web with stage 2), optionally the partner (required when a line's account says so; since slice 12e), the concept, the reference and the entry's "Sucursal" (active branches by region; sent on each line), and the lines on the entry screen. Picking a line's account fills its empty cost centre, business line and project with the account's defaults that are active (BR-DIM-002), and marks the ones the account requires. The pickers offer active values only (UC-DIM-001). The screen shows the running totals and the difference, and enables "Contabilizar" only when debits equal credits and are above zero and every required dimension is filled |
| 2 | Web | Sends `POST /api/v1/journal-entries` with `Idempotency-Key` (one key per entry on screen, kept on a retry) and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request", then validates the body: `date` a valid date; `type` absent, `null` (both `DI`) or one of `DI`, `AJ`, `AP`; `partner` absent, `null` (no partner) or `{ "kind", "id" }` with `kind` `CUSTOMER`, `SUPPLIER` or `EMPLOYEE` (since slice 14b stage 4) and `id` a UUID; `concept` at most 200 characters; `reference` at most 30 characters, without control characters, trimmed (blank is no reference); `lines` between 2 and 500 items; each line with `accountId` a UUID, `branchId`, `costCenterId`, `businessLineId` and `projectId` each a UUID or `null` (or absent), `description` at most 200 characters, `debit` and `credit` JSON integers, not negative and at most 1 000 000 000 000 cents (BR-JRN-012), and both present. Then, when the entry names a partner, asks `ledger.api.PartnerDirectory` (implemented by `partners`) whether it is a customer, supplier or employee of the company, of any status, and holds its row `FOR SHARE` until the commit (E19, BR-JRN-017; since slice 12e; before the accounts, as every writer that names a partner locks it first) |
| 4 | System | Checks each line's amounts: not both above zero, not both zero (BR-JRN-002) |
| 5 | System | Checks that at least two lines remain (BR-JRN-002) |
| 6 | System | Reads the accounts of the lines in one query under RLS. Each must exist, be a posting account and be active (BR-JRN-003, BR-JRN-011). Where a line's account requires a partner kind (BR-COA-008), the entry must name a partner (E20) of that kind (E21), in line order; a partner on lines whose accounts require none is accepted and only informs. Then reads the dimension values the lines name, one query per kind, through `org` (`org.api.Dimensions`): each must be a value of its kind in the tenant; a line whose account requires a cost centre, a business line or a project carries it; every value carried is active (BR-JRN-013). The values are read locked shared (one statement for the four kinds), so an inactivation waits for the posting and one in progress is read as it committed. The database checks the same once per insert of the lines (`journal_entry_line_account_guard`, a statement trigger over the inserted lines) |
| 7 | System | Adds the debits and the credits and checks that they are equal (BR-JRN-001) |
| 8 | System | In one transaction: takes a shared lock on the row of the date's period and checks that it exists and is open (BR-PER-004, BR-JRN-004); takes the next number of the entry's type and year from `number_sequence` (BR-NUM-001); inserts the entry and its lines; inserts the `audit_event` `journal_entry.post` (entity: the entry; `after` holds the number, the date, the total and the line count, and since slice 12e the partner's kind and id); stores the idempotency record |
| 9 | System | Answers `201` with `Location: /api/v1/journal-entries/{id}`, `ETag` and the entry with its lines |
| 10 | Web | Shows "DI-2026-000001 contabilizada", and offers to start a new entry or open the one just posted |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.post` |
| 2 | Web | The menu does not offer the screen to this user; on a direct link it shows the no-access page |

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-007, BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing field gives `REQUIRED`; an invalid date or an amount that is not an integer gives `INVALID_FORMAT`; a negative amount or one over the cap gives `OUT_OF_RANGE` with `min` and `max`; more than 500 lines, or a text over its limit, gives `TOO_LONG` with `max`; fewer than two items in `lines` is E8; any other field gives `UNKNOWN_FIELD`. The `field` names the path, such as `lines[2].debit`. Answers `400` with every error found and writes nothing |

**E3: Missing `Idempotency-Key`** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `fieldErrors` naming the header |

**E4: No period for the date** (at Step 8) `JRN_PERIOD_MISSING` (BR-PER-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year of the date has not been opened. Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken |
| 2 | Web | Says the year is not open and, for a user with `period.open`, offers "Abrir ejercicio" (UC-PER-002) |

**E5: Period closed** (at Step 8) `JRN_PERIOD_CLOSED` (BR-JRN-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period exists but is closed, including when it was closed after the entry was validated: the check is made under the lock. Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken. Since slice 13b a module's posting of a document whose month is closed posts in the current month instead (A-late); it answers this code only when the current month is closed too (its `year` and `month`), or when the document's month is the current one or later (that month). A manual entry has no document date to keep and is refused as before |

**E6: A line with both sides** (at Step 4) `JRN_LINE_BOTH_SIDES` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line has a debit and a credit above zero. Answers `422` with `params.line` (1-based), the first such line |

**E7: A line with no amount** (at Step 4) `JRN_LINE_NO_AMOUNT` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line has debit and credit both zero. Answers `422` with `params.line`. The web drops empty rows before sending, so a user does not reach this flow |

**E8: Fewer than two lines** (at Step 5) `JRN_TOO_FEW_LINES` (BR-JRN-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lines` holds fewer than two items. Answers `422` with `params.minimum` 2 |

**E9: Unknown account** (at Step 6) [api] `VALIDATION_FAILED` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `accountId` does not exist or belongs to another tenant. Answers `400`, with `REFERENCE_NOT_FOUND` on `lines[i].accountId`, the same in both cases |

**E10: Grouping account** (at Step 6) `JRN_ACCOUNT_NOT_POSTING` (BR-JRN-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line uses an account whose role is `GROUP`. Answers `422` with `params.account` (the code of the first such account) |

**E11: Inactive account** (at Step 6) `JRN_ACCOUNT_INACTIVE` (BR-JRN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line uses an account whose status is `INACTIVE`. Answers `422` with `params.account` |

**E12: A required dimension is missing** (at Step 6) `JRN_LINE_DIMENSION_REQUIRED` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line's account has `requireCostCenter`, `requireBusinessLine` or `requireProject` on and the line carries no value of that kind. Answers `422` with `params.line` (1-based), `params.account` (its code) and `params.dimension` (`COST_CENTER`, `BUSINESS_LINE` or `PROJECT`), the first such case in line order and in that order of kinds. Until 2026-11-20 the account itself was refused with `JRN_ACCOUNT_REQUIRES_DIMENSION` (BR-JRN-009, retired) |
| 2 | Web | Does not reach this flow: a required dimension is marked on the line and "Contabilizar" stays disabled until it is filled |

**E13: Unbalanced** (at Step 7) `JRN_ENTRY_UNBALANCED` (BR-JRN-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sum of the debits differs from the sum of the credits. Answers `422` with `params.debit` and `params.credit` in cents; nothing is written |

**E14: Same key, different request, or the first still running** (at Step 3) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` for the reused key, `409` while the first request runs (`API_CONVENTIONS.md`, section 8) |

**E15: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and writes nothing |

**E17: Unknown dimension value** (at Step 6) [api] `VALIDATION_FAILED` (ADR-0004, ADR-0015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `branchId`, `costCenterId`, `businessLineId` or `projectId` is not a value of that kind in the tenant (a value of another kind, another tenant's, none). Answers `400` with `REFERENCE_NOT_FOUND` on the field, such as `lines[1].costCenterId`, the same in every case |

**E18: Inactive dimension value** (at Step 6) `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line carries a value that is inactive, including one made inactive while the entry was on screen. Answers `422` with `params.line`, `params.dimension` (`BRANCH`, `COST_CENTER`, `BUSINESS_LINE` or `PROJECT`) and `params.code` |
| 2 | Web | Says which line and value, and reloads the pickers |

**E19: Unknown partner** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-017, ADR-0004), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `partner.id` is not a customer (for `CUSTOMER`), a supplier (for `SUPPLIER`) or an employee (for `EMPLOYEE`) of the company: another kind's id, another tenant's, none. Answers `400` with `REFERENCE_NOT_FOUND` on `partner.id`, the same in every case; nothing is written and no number is taken |

**E20: A partner is required** (at Step 6) `JRN_PARTNER_REQUIRED` (BR-JRN-017, BR-COA-008), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is on an account that requires a partner kind and the entry names no partner. Answers `422` with `params.line` (1-based), `params.account` (its code) and `params.partnerKind`, the first such line |
| 2 | Web | Marks the partner as required as soon as such an account is picked, and keeps "Contabilizar" disabled until one is chosen (stage 2) |

**E21: A partner of another kind** (at Step 6) `JRN_PARTNER_KIND_MISMATCH` (BR-JRN-017), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is on an account that requires one kind and the entry's partner is of the other, including an entry whose lines' accounts require both kinds. Answers `422` with `params.line`, `params.account` and `params.partnerKind` (the kind the account requires), the first such line |

**E22: A month the calendar has not reached** (at Step 8) `JRN_PERIOD_FUTURE` (BR-PER-006), since slice 13a

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the date is `FUTURE` and its first day is after today (America/Guatemala). Answers `409` with `params.year` and `params.month`; nothing is written and no number is taken. A `FUTURE` period whose month has started is opened first (A-open below), so it never answers this code |

**A-open: The month has started but is still `FUTURE`** (at Step 8) [api], since slice 13a (BR-PER-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Before taking the period's shared lock, a conditional update opens it (`FUTURE` to `OPEN` where its first day is on or before today), with the audit event `period.open` (CRITICAL, the system actor, `after.status` `OPEN`). Two first postings of a month do not deadlock: the second waits for the first's update, finds the month open and goes on. Every module's posting and `Postings.checkPeriod`, `checkVoid` share this step |

**A-late: A document of a closed month** (at Step 8) [api], since slice 13b (BR-JRN-018; ADR-0023, ADR-0016 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only a module's posting through `ledger.api.Postings` (never a manual entry). The module passes its document's date; the period of that date is read under its shared lock (A-open first). Open: the entry is dated the document's date, as before. Closed, and today (America/Guatemala) in a later month: the current month's period is taken under its shared lock too (A-open first, so a missed nightly opening never blocks it), and the entry is dated today, numbered in today's year (BR-NUM-001); the closed month stays locked shared, so a reopening waits for the posting. Missing or `FUTURE`: E4 or E22 for the document's month (Decision 2 of the 13 list: no posting into a future month) |
| 2 | System | The entry stores the document's date (`document_date`, written once) beside its own; `Postings.post` answers the entry's date (`PostedEntry.date`), the audit event `journal_entry.post` carries both (`after.date`, `after.documentDate`), and UC-JRN-003 shows it (`document.date`). The database proves the pair at the insert: the entry's date is the document's, or later only while the document's month is `CLOSED`, read `FOR SHARE` (`journal_entry_insert_guard`, `V20261209000700__jrn_posting_date`), and the document's agreement function compares the document's date with `document_date` |
| 3 | System | A document whose own rule keeps it in its month checks its period strictly first with `Postings.checkPeriod` and is refused E5 for a closed month: a depreciation run (BR-AST-009), an opening load of stock (BR-INV-021), and a document recorded from a bank statement line, which is matched with that line in its month (BR-TRE-015: a bank movement, a card settlement, a deposit's correction, a cheque's return). A supplier invoice that waits for its authorisation holds the month it would post in now (`Postings.postingDate`, BR-PAY-021) |

**E16: Waited too long for a lock** (at Step 8) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The counter row or the period row stayed locked by other work longer than the database's lock timeout (5 seconds). Everything is rolled back, so no entry and no number exist. Answers `503` with `Retry-After: 1` |
| 2 | Web | Keeps the entry on screen and offers "Reintentar" with the same `Idempotency-Key` |

The checks run in the order of the steps: when an entry has several faults, the answer is the first of that order (a bad body before an unknown partner, an unknown partner before a bad line, a bad line before an unknown account, an unknown account before a partner the accounts require, the partner before a dimension, an unknown dimension value before a missing one and a missing one before an inactive one, an unbalanced entry before a closed period).

#### Alternative Flows

**A1: Replayed request** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same key with the same body returns the original `201`, with the same number, and writes nothing more |

**A2: Empty concept** (at Step 8) (BR-JRN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Stores the first non-empty line description as the concept; with none, the concept stays `null` and the register shows "—" |

**A3: Entries posted at the same moment** (at Step 8) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Postings of the same type and year queue on the counter row, one after another. Each gets the next number; there is no duplicate and no gap, because a posting that fails rolls the counter back with the rest |

**A4: Print the voucher from the banner** (after Step 9, web only) (V338, C-JRN1; BR-JRN-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The posting banner adds "Imprimir" beside "Ver la partida" and "Registrar otra", for a holder of `journal.read` |
| 2 | Web | It opens the entry's page with `?imprimir=1`; once the entry has loaded the page prints its voucher (UC-JRN-003 A1) and drops the parameter |

#### API Endpoint

`POST /api/v1/journal-entries`: synchronous. **`Idempotency-Key` required** (a create that writes accounting data, so a retry must not post twice). No `If-Match` (nothing exists to guard).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{
  "date": "2026-11-12",
  "type": "DI",
  "partner": { "kind": "SUPPLIER", "id": "0193c0a1-4e00-7a10-8c01-000000000s01" },
  "concept": "Pago en efectivo a proveedor local",
  "reference": "FAC-4471",
  "lines": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000d3", "description": "Factura 4471", "debit": 12500, "credit": 0,
      "branchId": "0193c1a0-1b00-7a10-8c01-000000000101", "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c03" },
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a7", "description": null, "debit": 0, "credit": 12500,
      "branchId": "0193c1a0-1b00-7a10-8c01-000000000101" }
  ]
}
```

**Sample Response** `201`, `Location: /api/v1/journal-entries/0193b2a4-5c00-7d20-8e02-000000000101`, `ETag: "1"`

```json
{
  "id": "0193b2a4-5c00-7d20-8e02-000000000101",
  "number": "DI-2026-000001", "type": "DI", "origin": "MANUAL",
  "date": "2026-11-12", "periodId": "0193b1d0-3a00-7a10-8c01-00000000000b",
  "concept": "Pago en efectivo a proveedor local",
  "status": "POSTED", "currency": "GTQ", "total": 12500, "lineCount": 2,
  "reference": "FAC-4471", "reversalOf": null, "reversedBy": null, "voidReason": null,
  "partner": { "kind": "SUPPLIER", "id": "0193c0a1-4e00-7a10-8c01-000000000s01", "code": "PRV-0007", "name": "Distribuidora La Paz, S.A." },
  "lines": [
    { "lineNo": 1, "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000d3", "code": "211010101", "name": "Proveedores Locales de articulos para la vent" },
      "description": "Factura 4471", "debit": 12500, "credit": 0,
      "branch": { "id": "0193c1a0-1b00-7a10-8c01-000000000101", "code": "0101", "name": "ASTRA Zona 12", "active": true },
      "costCenter": { "id": "0193c1a0-1b00-7a10-8c01-000000000c03", "code": "03", "name": "Operaciones", "active": true },
      "businessLine": null, "project": null },
    { "lineNo": 2, "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda" },
      "description": null, "debit": 0, "credit": 12500,
      "branch": { "id": "0193c1a0-1b00-7a10-8c01-000000000101", "code": "0101", "name": "ASTRA Zona 12", "active": true },
      "costCenter": null, "businessLine": null, "project": null }
  ],
  "version": 1, "createdAt": "2026-11-12T16:20:00Z", "createdBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11",
  "updatedAt": "2026-11-12T16:20:00Z", "updatedBy": "0193a5c2-7d10-7c3a-9f41-2b6e8d0c1a11"
}
```

`partner` is `null` on an entry with none; its `code` and `name` are sent only to a caller holding `supplier.read` (for a supplier) or `customer.read` (for a customer), and are `null` otherwise (UC-JRN-003).

**Sample Error** `422`

```json
{ "code": "JRN_ENTRY_UNBALANCED", "params": { "debit": 12500, "credit": 12000 }, "fieldErrors": [],
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_FUTURE` (409, slice 13a), `JRN_LINE_BOTH_SIDES` (422), `JRN_LINE_NO_AMOUNT` (422), `JRN_TOO_FEW_LINES` (422), `JRN_ACCOUNT_NOT_POSTING` (422), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `JRN_PARTNER_REQUIRED` (422), `JRN_PARTNER_KIND_MISMATCH` (422), `JRN_ENTRY_UNBALANCED` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-001-01 | Post from the screen | User with `journal.post`, an open period | Pick the date, two accounts, type 125.00 on each side, click "Contabilizar" | A notice with the number; the screen is ready for a new entry | "Contabilizar" was disabled until debits equalled credits; the entry opens from the notice | e2e |
| TC-JRN-001-02 | Running totals | Entry screen | Type amounts that differ | The difference is shown and the button is disabled | A line with both sides filled shows an inline error and keeps the button disabled | e2e |
| TC-JRN-001-03 | Post | Open period, two posting accounts | The sample request | `201`, `Location`, `ETag: "1"` | Number `DI-<year>-000001`, `status` `POSTED`, `total` 12500, `lineCount` 2, lines in order with their accounts; `periodId` is the date's period | api |
| TC-JRN-001-04 | Audit event | Same | `POST` | `201` | One `audit_event` `journal_entry.post` with the actor, the entry id and `after` holding number, date, total, line count | api |
| TC-JRN-001-05 | Numbers follow the year | Open 2026 and 2027, one entry posted in 2026 | Post dated 2027, then dated 2026 | `DI-2027-000001`, then `DI-2026-000002` | The sequence is per year and type | api |
| TC-JRN-001-06 | Numbers at the same moment | Open period | 20 postings sent together | Twenty `201` | Numbers 1 to 20 each used once, no gap | api |
| TC-JRN-001-07 | A failed posting leaves no gap | Open period | A posting that fails after taking its number (the audit insert is made to fail), then a normal one | The failure is `500 INTERNAL_ERROR`, the next posting is `201` | The next number is the one the failed posting would have taken; no entry or line of the failure exists | api |
| TC-JRN-001-08 | Empty concept | Open period | No `concept`; first line described "Factura 4471" | `201` | `concept` is "Factura 4471"; with no description either, `concept` is null | api |
| TC-JRN-001-09 | Invalid body | none | No `date`; `"2026-02-30"`; `"debit": 12.5`; `"debit": -1`; 501 lines; a 201-character concept; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `INVALID_FORMAT`, `INVALID_FORMAT`, `OUT_OF_RANGE`, `TOO_LONG`, `TOO_LONG`, `UNKNOWN_FIELD`, each on its path; nothing written | api |
| TC-JRN-001-10 | Every fault in one answer | none | A bad date and a bad amount together | `400` | `fieldErrors` lists both | api |
| TC-JRN-001-11 | Both sides on a line | Open period | Line 2 with debit and credit above zero | `422 JRN_LINE_BOTH_SIDES` | `params.line` is 2; nothing written | api |
| TC-JRN-001-12 | A line with no amount | Open period | Line 2 with debit 0 and credit 0 | `422 JRN_LINE_NO_AMOUNT` | `params.line` is 2 | api |
| TC-JRN-001-13 | One line, or two lines of which one is empty | Open period | One line; two lines with one at zero | `422 JRN_TOO_FEW_LINES` for the first, `422 JRN_LINE_NO_AMOUNT` for the second | `params.minimum` is 2 | api |
| TC-JRN-001-14 | Unbalanced | Open period | Debit 12500, credit 12000 | `422 JRN_ENTRY_UNBALANCED` | `params.debit` 12500, `params.credit` 12000; nothing written; no number taken | api |
| TC-JRN-001-15 | One cent of difference | Open period | Debit 10000, credit 10001 | `422 JRN_ENTRY_UNBALANCED` | Compared as integers, no tolerance | api |
| TC-JRN-001-16 | Grouping account | Open period | A line on account `1` (`GROUP`) | `422 JRN_ACCOUNT_NOT_POSTING` | `params.account` is `1` | api |
| TC-JRN-001-17 | Inactive account | A posting account set inactive by a fixture | A line on it | `422 JRN_ACCOUNT_INACTIVE` | `params.account` is its code | api |
| TC-JRN-001-18 | Account that requires a dimension | A posting account with `requireCostCenter` and `requireProject` on | A line on it with neither; with the cost centre only; with both | `422 JRN_LINE_DIMENSION_REQUIRED`, `dimension` `COST_CENTER`; then `PROJECT`; then `201` | `params.line` and `params.account`; nothing written by the refusals | api |
| TC-JRN-001-19 | Unknown account and another tenant's | Account of tenant A | A random id; the id of A's account as a user of B | `400 VALIDATION_FAILED` for both | `REFERENCE_NOT_FOUND` on `lines[0].accountId`, the same body | api |
| TC-JRN-001-20 | No period for the date | 2030 not opened | Date in 2030 | `409 JRN_PERIOD_MISSING` | `params.year` 2030, `params.month`; no number taken | api |
| TC-JRN-001-21 | Closed period | Period of the date closed | `POST` | `409 JRN_PERIOD_CLOSED` | `params.year` and `params.month`; nothing written | api |
| TC-JRN-001-22 | Period closed between validation and posting | Open period; the posting held after validation | Close the period, then let the posting continue | `409 JRN_PERIOD_CLOSED` | The check is made under the lock; no entry, no number | api |
| TC-JRN-001-23 | Checks run in order | Closed period, unbalanced entry | `POST` | `422 JRN_ENTRY_UNBALANCED` | The balance is checked before the period | api |
| TC-JRN-001-24 | Replayed key | Open period | The same request twice with one key | The same `201` twice | One entry, one audit event, one number | api |
| TC-JRN-001-25 | Missing key, reused key | Open period | No header; one key with two different bodies | `400 VALIDATION_FAILED`; `422 IDEMPOTENCY_KEY_REUSED` | Nothing posted in either case | api |
| TC-JRN-001-26 | Posted lines cannot change | A posted entry | `UPDATE` and `DELETE` of its lines as the application role; `UPDATE` of its date, total or number | The database refuses each | `permission denied` for the lines; the entry accepts only the columns of a void, and `status` moves only from `POSTED` to `VOIDED` | api |
| TC-JRN-001-27 | No permission | User without `journal.post` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.post`; nothing written | api |
| TC-JRN-001-28 | Missing XSRF header | User with `journal.post` | No header | `403 CSRF_TOKEN_INVALID` | Nothing written | api |
| TC-JRN-001-29 | Tenant isolation | Open periods in tenants A and B | Post as a user of B | `201` with B's own number sequence | A's counter and entries unchanged; B's first number is 1 | api |
| TC-JRN-001-30 | Amounts at the cap | Open period | Debit and credit of 1 000 000 000 000; then 1 000 000 000 001 | `201`; then `400 VALIDATION_FAILED` | `OUT_OF_RANGE` on `lines[0].debit` with `min` and `max` | api |
| TC-JRN-001-31 | A lock held too long | Open period; another posting holds the counter row | `POST` | `503 SERVICE_UNAVAILABLE` with `Retry-After` | Nothing is written; the same request goes through when the lock is gone and gets the next number | api |
| TC-JRN-001-32 | The calendar keeps the day | Browser 14 hours ahead of UTC, and 11 behind | Open the calendar of the date field and pick the 15th | The field reads the 15th of that month | The same in both browsers: the day picked never shifts | e2e |
| TC-JRN-001-33 | Reference | Open period | `"reference": "  FAC-4471 "`; then 31 characters; then one with a tab | `201`; then `400 VALIDATION_FAILED` twice | Stored and answered as `FAC-4471`, also in the audit event's `after`; `TOO_LONG` with `max` 30, then `INVALID_FORMAT`, on `reference`; a blank reference is no reference | api |
| TC-JRN-001-34 | Reference on screen | Open period | Type a reference on the entry screen and post | The entry's detail shows it | In the journal book: TC-FIN-002-01 | e2e |
| TC-JRN-001-35 | Dimensions stored and answered | Open period, one value of each kind | Line 1 with all four, line 2 with the branch only | `201` | Each line answers its values with id, code and name, the others `null`; the stored columns hold the ids | api |
| TC-JRN-001-36 | Unknown dimension values | A business line's id; a cost centre of another tenant; a random id | As `costCenterId` of line 2 | `400 VALIDATION_FAILED` each time | `REFERENCE_NOT_FOUND` on `lines[1].costCenterId`, the same body; nothing written | api |
| TC-JRN-001-37 | Inactive dimension value | An inactive project; an inactive branch | On line 1 | `422 JRN_LINE_DIMENSION_INACTIVE` | `params.line` 1, `params.dimension` and `params.code`; nothing written | api |
| TC-JRN-001-38 | The database keeps the dimension rules | An account requiring a cost centre; an inactive business line; a business line's id | As the owner role: a manual line without the cost centre; a line carrying the inactive value; the business line's id in `cost_center_id` | The database refuses each | The guard for the first two, the foreign key for the third; a reversal's line with the inactive value is accepted (TC-JRN-004-19) | api |
| TC-JRN-001-39 | Dimensions on the entry screen | Seeded demo tenant (`411010101` requires a cost centre and a business line, defaults 02 and 05) | Pick the branch, a line on `411010101` and one on a cash account, post | The first line is filled with 02 and 05 and marked required; the detail shows both lines' values | Clearing a required value disables "Contabilizar" | e2e |
| TC-JRN-001-40 | An inactivation waits for the posting | A cost centre; a posting with it held after its lines are inserted | Make the value inactive from another session, then let the posting commit | The inactivation waits, then commits | The line keeps the value; the next posting with it gets `JRN_LINE_DIMENSION_INACTIVE` | api |
| TC-JRN-001-41 | The database locks the values a direct insert carries | Active values of the four kinds | As the owner role, insert a manual entry's lines carrying them and keep the transaction open; from another session, lock each value for an update without waiting | Each lock is refused while the insert is open | The guard locks every value it reads, not only an inactive one | api |
| TC-JRN-001-42 | The accountant posts with dimensions | The accountant (`journal.post`, `dimension.read`, no write on dimensions or accounts) | On the entry screen, a line on `411010101` (requires a cost centre and a business line) and one on cash; post | Posted; the required values came from the account's defaults | The pickers list the values for a user who cannot change them | e2e |
| TC-JRN-001-43 | The entry's class (slice 12e) | Open period | No `type`; `AJ`; `AP`; `DI`; then `RV`, `IN`, `XX` | `201` four times: `DI-<year>-000001`, `AJ-<year>-000001`, `AP-<year>-000001`, `DI-<year>-000002`; `400 VALIDATION_FAILED` for the others | `NOT_ALLOWED_VALUE` on `type`; origin `MANUAL`; each class its own series | api |
| TC-JRN-001-44 | A partner is required (E20) | An account that requires a supplier, no partner directory deployed | A line on it, no partner | `422 JRN_PARTNER_REQUIRED` | `params.line`, `params.account`, `params.partnerKind`; nothing written, no number taken | api |
| TC-JRN-001-45 | The partner's shape (E2, E19) | Open period, no partner directory deployed | A well-formed partner; then `type` `ZZ` with a partner of kind `TERCERO` (not a kind), no `id` and an extra field; then `partner` `null` | `400 VALIDATION_FAILED` twice, then `201` | `REFERENCE_NOT_FOUND` on `partner.id`; errors on `type`, `partner.kind`, `partner.id` and `partner.extra` in one answer; the `null` partner is none; nothing written by the refusals | api |
| TC-JRN-001-46 | The database keeps the partner (BR-JRN-017) | An account that requires a supplier | As the owner role: a manual entry's line on it with no partner or a customer; a partner on a module's entry; a kind without an id; lines inserted with another partner than their entry's; a reversal with another partner | Each refused, except the lines, which carry their entry's partner; a reversal copies the original's partner after the account's kind changed | `journal_entry_line_account_guard`, `journal_entry_partner_ck`, `journal_entry_line_copy_entry`, `journal_entry_insert_guard` | api |
| TC-JRN-001-47 | The partner against the company's customers and suppliers (E19, E21) | `partners` deployed; the payables account requires a supplier; a supplier pending approval | A customer on the payables line; another company's customer; a customer's id as a supplier; the pending supplier; a customer on lines that require none | `422 JRN_PARTNER_KIND_MISMATCH`; `400` with `REFERENCE_NOT_FOUND` on `partner.id` twice; `201`; `201` | The lines carry the supplier; a poster without `supplier.read` gets its kind and id with `code` and `name` null | api |
| TC-JRN-001-48 | A month not reached (E22, slice 13a) | The next month's period `FUTURE` | `POST` dated in it | `409 JRN_PERIOD_FUTURE` | `params.year`, `params.month`; no number taken; the database refuses the same insert as the owner role (the period is not `OPEN`) | api |
| TC-JRN-001-49 | The month opens at its first posting (A-open, slice 13a) | The current month's period still `FUTURE` (the clock moved past its first day) | `POST` dated today | `201` | The period is `OPEN`, `version` one higher, `updatedBy` null; one `audit_event` `period.open` by the system, `CRITICAL` | api |
| TC-JRN-001-50 | Two first postings at once (A-open, slice 13a) | The current month `FUTURE` | Two postings sent together | Both `201` | One `period.open` event; no deadlock | api |
| TC-JRN-001-51 | A document of a closed month posts late (A-late, slice 13b, BR-JRN-018) | March closed, April open, today 15/04 | `Postings.post` of a bank movement dated 10/03; another dated 02/04; `postingDate(10/03)`; on 05/01/2027, December closed, one dated 20/12 | Dated 15/04 in April's period, `document_date` 10/03; the second on its own date; `postingDate` 15/04; the last dated 05/01/2027, numbered `IN-2027-` | The audit event carries `date` and `documentDate`; each case rolled back before its commit (the ledger has no document) | api |
| TC-JRN-001-52 | A late document still refuses (E4, E5, E22; slice 13b) | March closed | A document of April with April closed; one of March with April closed; one of a `FUTURE` June; one of 2025; one of March on 05/01/2027 with 2027 not opened | `JRN_PERIOD_CLOSED` for April twice; `JRN_PERIOD_FUTURE`; `JRN_PERIOD_MISSING`; `JRN_PERIOD_MISSING` for 2027 | Nothing written | api |
| TC-JRN-001-53 | The database dates a document's entry (BR-JRN-018, `V20261209000700`) | March closed, April open | As the application role: an entry dated 15/04 for a document of 02/04; one for a document of 10/03; one naming no document date; a document date after the entry's; a depreciation run's and an opening load's entry dated after their closed month; a document date on a manual entry | `BR-JRN-018` refusal; accepted; accepted with `document_date` = entry date; `BR-JRN-018` refusal; refused twice (ADR-0023 amendment 1, point 1); `journal_entry_document_date_ck` | `journal_entry_insert_guard` | api |
| TC-JRN-001-55 | Every module's document of a closed month (BR-JRN-018; ADR-0023 amendment 1, point 1) | Documents recorded on 26/11; then 03/12 with November closed (`integrations`, `ClosedMonthDocumentsApiTest`) | A bank movement of 20/11; a supplier invoice of 10/11 and its payment of 20/11; a credit sale of goods of 30/11 and its receipt of 30/11; then from lines of November's statement a bank movement, a card settlement, a cheque's return and a deposit's correction | The first five post their entries (the sale's `MAIN` and `COST`) on 03/12 with `document_date` their own date; the four from a line `409 JRN_PERIOD_CLOSED` with month 11 | No line claimed | api |
| TC-JRN-001-54 | The migration gives each document's entry its date (`V20261209000700`; db-reviewer 2026-12-08) | A scratch database migrated to `V20261209000100`; two companies, each with a posted and a voided bank movement's entry, the reversal and a manual entry | Migrate to `V20261209000700` | Each document's entry carries its own date as `document_date`, in both companies; the reversals and manual entries none | FORCE back on `journal_entry`; `journal_entry_void_only_tg` enabled again; `journal_entry_document_date_ck` validated | api |
| TC-JRN-001-56 | An employee as the partner (E19, E21; slice 14b stage 4, BR-JRN-017 and BR-COA-008 as revised) | `partners` deployed; an account that requires an employee; an employee `INACTIVO`; another company's employee | A manual entry on the account naming the inactive employee; one naming a supplier; one naming the other company's employee; the register filtered by the employee; the entry read with and without `employee.read`; its void | `201`; `422 JRN_PARTNER_KIND_MISMATCH`; `400 VALIDATION_FAILED`; `200` | The entry and its lines name `EMPLOYEE` and the employee's id; `params.partnerKind` `EMPLOYEE`; `REFERENCE_NOT_FOUND` on `partner.id`; the register holds that entry alone; the employee's `code` and `name` only for `employee.read`; the reversal names the employee | api |
| TC-JRN-001-57 | The banner's "Imprimir" (V338, A4) | A manual entry just posted | "Imprimir" on the banner | The entry's page opens and its print layout is the voucher | `?imprimir=1` is gone from the URL after printing | e2e |
