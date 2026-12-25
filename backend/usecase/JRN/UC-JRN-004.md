### UC-JRN-004: Void a journal entry

**Goal:** The user cancels a posted entry without erasing it.

**Description:** Creates a reversal (debits and credits swapped, the partner copied, type `RV`; `AJ` until slice 12e) and marks the original voided with the reason. Both stay in the books and net to zero (BR-JRN-005, BR-FIN-001). The reversal is dated like the original and posted into its period, so a closed period refuses the void; since slice 12e (ADR-0021) the user may date it later instead, on or after the original's date in an open period, and the original's own period may then be closed.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks "Anular partida" on the detail of a posted entry, writes the reason and confirms |

**Preconditions:** Permission `journal.void`. The user did not post the entry (BR-APR-007). The entry is posted, is not a reversal and belongs to no document (BR-JRN-014). The period of the reversal's date (the original's, or the date the user chose) is open. (10a, built 2026-11-26) No line of it is matched in a closed bank reconciliation (BR-TRE-013).

**Postconditions (Success):** The original is `VOIDED` with `void_reason` and `reversed_by`, its `version` one higher; a reversal exists with status `POSTED`, type `RV`, origin `REVERSAL`, the chosen date or the original's, `reversal_of` and `reference` pointing at the original, the lines swapped, the original's partner, and the next `RV` number of its date's year; two audit events exist (`journal_entry.void`, `journal_entry.post`).

**Rules:** BR-JRN-004, BR-JRN-005, BR-JRN-006, BR-JRN-008, BR-JRN-013, BR-JRN-017, BR-NUM-001, BR-APR-005, BR-APR-007, BR-TRE-013

**Prototype:** `anularPartida` L758-774 (the reversal through `crearPartida` with the lines swapped, type taken from the origin map so `AJ`, original marked `ANULADA` with `motivo` and `reversaId`), reached only from the sale void `anularVenta` L1036. Deliberate differences: a manual action with a required reason and its own permission; a reversal cannot be voided; the void is atomic (the prototype can stop after the first of two reversals when the period is closed); both events are audited; the reversal has no generated concept text.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular partida"; a dialog shows the number, says that a reversal will be created and the original stays visible as annulled, and asks for the reason and, since slice 12e (the web with stage 2), the reversal's date, the original's by default. The user writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/journal-entries/{id}/void` with `{ "reason": "...", "reversalDate": "..." }` (the date only when it differs from the original's), `If-Match: "<version>"` and `X-XSRF-TOKEN` |
| 3 | System | Runs the checks of "Every authenticated request", validates the body (`reason` 1 to 500 characters after trimming; `reversalDate` absent, `null` or a valid date) and reads the entry under RLS |
| 4 | System | Checks that the entry is `POSTED`, not a reversal (BR-JRN-008), not a module's entry (BR-JRN-014), and that the user did not post it (E11, BR-APR-007; the entry's `created_by`, which never changes); then that a `reversalDate` is not before the entry's date (E13, BR-JRN-008) |
| 5 | System | In one transaction: takes a shared lock on the period of the reversal's date (the original's date when none was sent) and checks that it exists (E14) and is open (E3, BR-JRN-004); locks the original; asks the void holds (E12); takes the next `RV` number of the reversal date's year (BR-NUM-001); inserts the reversal on that date and its lines (the same accounts in the same order, each debit and credit swapped, descriptions, dimension values and the partner copied, whatever their state or the accounts' settings now: BR-JRN-013, BR-JRN-017); then updates the original where the id and the version match and the status is `POSTED`, setting `VOIDED`, the reason and `reversed_by` (the reversal comes first because `reversed_by` points at it, and the database checks that the pair mirrors each other), and raising the version |
| 6 | System | Inserts the `audit_event` `journal_entry.void` on the original (`after` holds the reason and the reversal's number, and since slice 12e its date) and `journal_entry.post` on the reversal (`after` holds its number and `origin` `REVERSAL`) |
| 7 | System | Answers `200` with the original (now `VOIDED`, `reversedBy` set, with its lines) and the new `ETag` |
| 8 | Web | Shows the original as annulled with a link to the reversal, and a saved notice |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `journal.void`, whether or not the id exists |

**E2: Entry not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant or is not a UUID. Answers `404`, the same in the three cases |

**E3: Period closed** (at Step 5) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the reversal's date (the original's when none was sent) is closed. Answers `409` with `params.year` and `params.month`; nothing changes and no number is taken. A document's void through `Postings.voidFor` is dated today when its entry's month is closed (A4) and answers this code only when the current month is closed too |
| 2 | Web | Says the period is closed and, for a user with `period.reopen`, points to the periods screen; for a manual entry it suggests a later date in an open period (stage 2) |

**E4: Already voided** (at Step 5) `JRN_ENTRY_NOT_POSTED` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry is `VOIDED`, including when two requests void it at the same moment: the second finds the status changed. Answers `409`; nothing changes |

**E5: A reversal** (at Step 4) `JRN_ENTRY_IS_REVERSAL` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry is a reversal. Answers `422`; nothing changes. The web does not offer the action on a reversal |

**E10: The entry belongs to a document** (at Step 4) `JRN_ENTRY_BELONGS_TO_DOCUMENT` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The entry was posted by a module for a document (a bank movement, a supplier invoice or payment; designed with 7b-1, a sale's entry or cost entry, `SALE`, voided by UC-SAL-004; designed with 7b-2, a receipt's entry, `RECEIPT`, voided by UC-SAL-010; designed with 7d, a cash deposit's or a session close's entry, `CASH_DEPOSIT`, voided by UC-POS-006, or `CASH_SESSION`, which nothing voids; built with 10a, a card settlement's, `CARD_SETTLEMENT`, voided by UC-TRE-018; built with 10a-2, a deposit correction's, `CASH_DEPOSIT_CORRECTION`, voided by UC-POS-011, and a cheque return's, `RECEIPT_RETURN`, voided by UC-SAL-012). Answers `409` with `params.documentType` and `params.documentId`; nothing changes |
| 2 | Web | The detail does not offer "Anular partida" on such an entry; it links to the document, which is voided there (UC-TRE-008) |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-JRN-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason` gives `REQUIRED`; one over 500 characters gives `TOO_LONG` with `max`; any other field gives `UNKNOWN_FIELD`. Answers `400`; nothing changes |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E7: Stale version** (at Step 5) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the entry is still `POSTED`. Answers `412` with `params.current` |
| 2 | Web | Reloads the entry |

**E8: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E9: Missing or wrong XSRF header** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and changes nothing |

**E11: Whoever posted it voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user posted the manual entry (`created_by`), administrator included. Answers `422` with `params.document` `JOURNAL_ENTRY`; nothing changes and no number is taken. The database refuses it too (`journal_entry_void_only: an entry of origin `MANUAL` whose void names `updated_by` equal to `created_by`; a module's entry is voided from its document, under its document's own author`) |
| 2 | Web | For whoever posted it, the entry's page shows "Anular partida" disabled with "Usted registró esta partida: debe anularla otra persona." (UC-JRN-003) |

**E12: Matched in a closed bank reconciliation** (at Step 5) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26; Claude's choice for the user: the manual void is bound too, since a manual entry on a bank's ledger account is a book item of the reconciliation)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the manual entry is on a bank account's ledger account and matched in a `CERRADO` bank reconciliation: after locking the original, the void asks `ledger.api.EntryVoidHolds` (implemented by `treasury`), which refuses. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no `RV` number is kept. The database refuses it too (treasury's guard on `journal_entry`). Tested under UC-TRE-013 (TC-TRE-013-09, TC-TRE-013-11). Since slice 12e stage 1b (BR-TRE-013 as revised, user decision 2026-12-07, conflict #13) the void holds receive the reversal date (A3): a closed month that ends before it does not hold the void, the entry staying matched in it and its reversal a book item of its own month; with no date, or a date in that month, refused as before (TC-TRE-013-17). Since slice 13b a document's void across its closed month (A4) is asked the same way, with its reversal dated today (BR-TRE-013 as revised by conflict #14, the user 2026-12-08; TC-TRE-013-18) |
| 2 | Web | Says the bank reconciliation of that month must be reopened first (UC-TRE-024) |

**E13: A reversal date before the entry** (at Step 4) `JRN_REVERSAL_DATE_BEFORE_ENTRY` (BR-JRN-008, ADR-0021), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reversalDate` is before the original's date. Answers `422` with `params.date` (the original's date); nothing changes and no number is taken |
| 2 | Web | The date field does not offer a date before the entry's (stage 2) |

**E14: No period for the reversal's date** (at Step 5) `JRN_PERIOD_MISSING` (BR-PER-004), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year of the chosen `reversalDate` has not been opened. Answers `409` with `params.year` and `params.month`; nothing changes and no number is taken |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar" in the dialog. Nothing is sent |

**A2: The period is closed while the void runs** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A close of the period (UC-PER-003) waits for the void to finish, as for a posting; a void that starts after the close is E3 |

**A3: A later reversal date** (at Step 2) (BR-JRN-005, BR-JRN-008, ADR-0021), since slice 12e

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses a later date in the dialog, such as the first day of the open month when the entry's month is closed |
| 2 | System | Posts the reversal on that date into that date's period; the original stays in its own period (open or closed) and only its status, reason and `reversed_by` change. The two sit in different periods' balances; both stay in the books (BR-FIN-001). A `null` date is the original's. A document's entry has no such choice: `Postings.voidFor` dates it by A4 |

**A4: A document's void across a closed month** (at Step 5) [api], since slice 13b (BR-JRN-019; ADR-0023, ADR-0016 amendment 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only `Postings.voidFor` and `Postings.checkVoid`, a module voiding its document. The period of the entry's date is read under its shared lock: open, the reversal keeps the entry's date, as before; closed, the reversal is dated today in the current month, taken under its shared lock (A-open of UC-JRN-001 first), and the original stays in its closed month. `checkVoid` answers the same refusal before the document changes; asked with `keepDate`, it keeps the entry's own month and a closed one refuses (`JRN_PERIOD_CLOSED`): a sale, undone after its closed month only by a credit note (BR-JRN-019, a-12; UC-SAL-004 E7; TC-JRN-004-38). The void holds (E12) are asked with the reversal's date whenever it is not the entry's own, as a manual void's chosen date is: a closed bank reconciliation of a month that ends before today keeps the entry as it matched it, and the reversal is an unmatched book item of its own month (BR-TRE-013 as revised by conflict #14, the user 2026-12-08; ADR-0023 amendment 1, point 5; TC-TRE-013-18) |
| 2 | System | The database allows a document's reversal on a later date only while the original's period is `CLOSED`, read `FOR SHARE` (`journal_entry_insert_guard` and `journal_entry_void_only`, `V20261209000700__jrn_posting_date`); the original's `document_date` stays frozen |

#### API Endpoint

`POST /api/v1/journal-entries/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless (the second attempt gets `409` or `412`).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Registrada contra la cuenta equivocada", "reversalDate": "2026-12-01" }
```

**Sample Response** `200`, `ETag: "2"`: the entry of UC-JRN-001 with `"status": "VOIDED"`, `"voidReason": "Registrada contra la cuenta equivocada"`, `"reversedBy": "<id of the reversal>"` and `"version": 2`. The reversal is read with UC-JRN-003: `"number": "RV-2026-000001"`, `"type": "RV"`, `"origin": "REVERSAL"`, `"date": "2026-12-01"`, the original's `partner`, `"reversalOf"` the original's id, `"reference": "DI-2026-000001"`, `"concept": null`, the same lines with debit and credit swapped.

**Error codes:** `JRN_PERIOD_CLOSED` (409), `JRN_PERIOD_MISSING` (409), `JRN_REVERSAL_DATE_BEFORE_ENTRY` (422), `JRN_ENTRY_NOT_POSTED` (409), `JRN_ENTRY_BELONGS_TO_DOCUMENT` (409), `TRE_ENTRY_RECONCILED` (409, 10a), `JRN_ENTRY_IS_REVERSAL` (422), `JRN_VOID_BY_AUTHOR` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-004-01 | Void from the screen | An entry the spec posts as the administrator; the finance manager (`journal.void`) | The administrator opens it; the finance manager clicks "Anular partida", writes a reason, confirms | The administrator sees "Anular partida" disabled with "Usted registró esta partida: debe anularla otra persona." (E11); the entry reads "Anulada" with a link to its reversal | The confirm button is disabled with an empty reason; the action is not offered on a reversal or on a voided entry | e2e |
| TC-JRN-004-02 | Void | Posted entry at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `status` `VOIDED`, `voidReason`, `reversedBy` set | api |
| TC-JRN-004-03 | The reversal | Same | Read the reversal with `GET` | `200` | Type `RV`, origin `REVERSAL`, `RV-<year>-000001`, `reversalOf`, `reference` the original's number, `concept` null; same date and period; the same accounts in the same order with debit and credit swapped | api |
| TC-JRN-004-04 | The pair nets to zero | A posted entry | Void it | `200` | For each account, the debits and credits of the pair are equal; `total` of both equal | api |
| TC-JRN-004-05 | Audit events | A posted entry | Void it | `200` | One `journal_entry.void` on the original with the reason and the reversal's number; one `journal_entry.post` on the reversal; the actor is the caller | api |
| TC-JRN-004-06 | Closed period refuses | Period of the date closed | `POST` | `409 JRN_PERIOD_CLOSED` | Nothing changes: the entry stays `POSTED`, no reversal, no `RV` number taken | api |
| TC-JRN-004-07 | Reopen, then void | Closed period reopened (UC-PER-004) | `POST` | `200` | The reversal is dated like the original | api |
| TC-JRN-004-08 | Already voided | A voided entry | `POST` with the current version | `409 JRN_ENTRY_NOT_POSTED` | No second reversal | api |
| TC-JRN-004-09 | Two voids at the same moment | A posted entry | Two `POST`s with the same version at the same instant | One `200`, the other `409 JRN_ENTRY_NOT_POSTED` or `412 VERSION_CONFLICT` | Exactly one reversal exists | api |
| TC-JRN-004-10 | A reversal cannot be voided | A reversal | `POST` | `422 JRN_ENTRY_IS_REVERSAL` | Nothing changes | api |
| TC-JRN-004-11 | Reason required | A posted entry | No reason; `null`; `"   "`; 501 characters; an extra field | `400 VALIDATION_FAILED` | `REQUIRED`, `REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`; the entry unchanged | api |
| TC-JRN-004-12 | Stale version | Entry at version 2 | `If-Match: "1"` on a posted entry | `412 VERSION_CONFLICT` | `params.current` is 2 | api |
| TC-JRN-004-13 | Missing `If-Match` | A posted entry | No header | `428 VERSION_REQUIRED` | Entry unchanged | api |
| TC-JRN-004-14 | A void and a close at the same moment | Open period, a posted entry | A void and a close of the period sent together | Either the void succeeded and the period closed after it, or the void was `409 JRN_PERIOD_CLOSED` | Never a reversal in a period closed before it was posted | api |
| TC-JRN-004-15 | Unknown id | none | Random UUID; `abc` | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-JRN-004-16 | No permission | User with `journal.post` but not `journal.void` | `POST` | `403 AUTH_FORBIDDEN` | `params.permission` is `journal.void`; entry unchanged | api |
| TC-JRN-004-17 | Missing XSRF header | User with `journal.void` | No header | `403 CSRF_TOKEN_INVALID` | Entry unchanged | api |
| TC-JRN-004-18 | Tenant isolation | Entry of tenant A | `POST` as a user of B with `journal.void` | `404 RESOURCE_NOT_FOUND` | A's entry unchanged | api |
| TC-JRN-004-19 | A reversal keeps the dimensions | An entry with all four values on its lines; then each value made inactive and the account's "exigir" flags turned on | Void it | `200` | The reversal's lines carry exactly the original's values; the void is not refused by the inactive values | api |
| TC-JRN-004-20 | The database mirrors the dimensions | A posted entry with a cost centre on line 1 | As the owner role, a reversal whose line 1 carries another cost centre, then the void's update | The database refuses the update | `journal_entry_void_only` compares the four columns | api |
| TC-JRN-004-21 | A module's entry is voided from its document | A bank deposit's entry (UC-TRE-007) | `POST` its void with `journal.void` | `409 JRN_ENTRY_BELONGS_TO_DOCUMENT` with `documentType` `BANK_MOVEMENT` and `documentId` | The entry stays `POSTED`, no reversal, no `RV` number taken | api |
| TC-JRN-004-22 | The database keeps one live entry per document | A bank deposit's entry | As the owner role: a second `POSTED` entry for the same document and purpose; a module's entry with a document type and no id; a module's entry with no document; a change of a posted entry's document | The database refuses each | `journal_entry_document_uq`, `journal_entry_document_ck` and the immutability guard name the failure | api |
| TC-JRN-004-23 | Whoever posted it cannot void it (E11, BR-APR-007) | A manual entry posted by a person holding `journal.post` and `journal.void` | That person voids it; then another person with `journal.void` | `422 JRN_VOID_BY_AUTHOR` with `document` `JOURNAL_ENTRY`; then `200` | After the refusal the entry `POSTED` at version 1, no `RV` number taken, no `journal_entry.void` | api |
| TC-JRN-004-24 | The database refuses the void of a manual entry by whoever posted it (BR-APR-007) | A posted manual entry | As the owner role, the void as the application writes it (the `RV` number, the mirrored reversal, the original `VOIDED`) with `updated_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second passes (rolled back) | `journal_entry_void_only` | api |
| TC-JRN-004-25 | A later reversal date (A3, slice 12e) | A manual entry of March, March closed, April open | Void with `reversalDate` in April; another entry voided with `reversalDate` `null` | `200` both | The first reversal dated in April in April's period, the original still in March; the second on its entry's date; the audit holds the date | api |
| TC-JRN-004-26 | Reversal dates refused (E13, E14, E3, E6) | Manual entries | `reversalDate` the day before the entry; in 2027 (not opened); in a closed month; `"30/06/2026"` | `422 JRN_REVERSAL_DATE_BEFORE_ENTRY` with `params.date`; `409 JRN_PERIOD_MISSING`; `409 JRN_PERIOD_CLOSED`; `400 VALIDATION_FAILED` on `reversalDate` | The entry stays `POSTED`, no `RV` number taken | api |
| TC-JRN-004-27 | A reversal in a later year (slice 12e) | A manual entry of 2026, 2027 opened | Void with a date in 2027 | `200` | The reversal is `RV-2027-000001` | api |
| TC-JRN-004-28 | The D1 migration (slice 12e) | Two companies with reversals posted as `AJ` in 2025 and 2026, their lines and their `AJ` counters, on a database migrated to the version before | Migrate to `V20261207150100` | Every reversal is `RV` with its number's year and sequence, its lines' copied number too; the `RV` counters hold the old values | Row security is forced again on the three tables and the three triggers it disabled are enabled | api |
| TC-JRN-004-29 | The database's date rule for reversals (slice 12e) | A manual entry of March, March closed | As the owner role: a reversal dated before the entry; with another partner; dated in April in April's period, then the void's update | The first two refused; the third passes (rolled back) | `journal_entry_insert_guard`, `journal_entry_void_only` | api |
| TC-JRN-004-30 | The reversal carries the partner (slice 12e) | `partners` deployed; an entry naming a supplier; then its account set to require a customer | Void with a later `reversalDate` | `200` | The reversal and each of its lines name the supplier, on the chosen date | api |
| TC-JRN-004-31 | A document's reversal keeps its date (slice 12e, ADR-0021) | A bank movement's entry | As the owner role, its reversal dated the next day | Refused naming the mirrored reversal | `journal_entry_insert_guard` (a document's entry is reversed on its own date) | api |
| TC-JRN-004-32 | The void's own check holds past the insert guard (slice 12e stage 1b; db-reviewer 2026-12-07) | A manual entry with a supplier partner | As the owner role, the reversal's insert guard disabled within the attempt: a reversal dated before it, one of another partner, one with none, each named by the void; then one dated after with its partner | The first three refused ("must be this entry's reversal"), the fourth passes; each attempt rolls back and the guard is enabled again | Nothing written; `journal_entry_void_only` refuses on its own | api |
| TC-JRN-004-33 | The counterpart date is the database's (slice 12e stage 1b, `V20261207150300`) | A manual entry of 10/03 | Reverse it dated 12/03; then, on another entry, the owner updates `counterpart_date` (void-only guard disabled within the attempt) and the application role tries to | The voided entry carries 12/03 and the reversal 10/03; an entry with no counterpart keeps none, the owner's update included; the application role is refused (no grant) | The column is set by `journal_entry_counterpart_date_tg` alone | api |
| TC-JRN-004-34 | The migration gives each pair its counterpart's date (slice 12e stage 1b, `V20261207150300`; db-reviewer 2026-12-07) | A scratch database migrated to `V20261207150200`; two companies, each with a voided manual entry and its reversal (two days later in one, the same date in the other) and a plain entry | Migrate to `V20261207150300` | Each voided entry carries its reversal's date and each reversal its original's, in both companies; the plain entries none | FORCE back on `journal_entry`; `journal_entry_void_only_tg` enabled again; `journal_entry_counterpart_date_tg` in place | api |
| TC-JRN-004-35 | A document's void across a closed month (A4, slice 13b, BR-JRN-019) | March open | `Postings.voidFor` of a document with no entry; post and void one of 10/03 while March is open; post another, close March, `checkVoid` and `voidFor` it | Nothing voided; the reversal dated 10/03 in March; then dated 15/04 in April | Rolled back before the commit | api |
| TC-JRN-004-36 | The void across a closed month needs the current month (E3, slice 13b) | March and April closed after the posting | `checkVoid`, then `voidFor` | `JRN_PERIOD_CLOSED` for April both times | Nothing written | api |
| TC-JRN-004-38 | Every module's void across a closed month (BR-JRN-019) | Recorded on 26/11: a supplier invoice, a credit sale of goods, a cheque's return without and one from a statement line, a deposit's correction without and one from a line, November's statement closed; then 03/12 with November closed (`integrations`, `ClosedMonthDocumentsApiTest`) | Void each as another person | Each `200`, every entry `VOIDED`, keeping its November date, with a reversal dated 03/12; the sale's void `409 JRN_PERIOD_CLOSED` with `month` 11 (its month is closed: only a credit note corrects it, UC-SAL-004 E7), the sale `CERTIFICADO` with its `MAIN` and `COST` entries `POSTED` | The two lines' claims `LIBERADA`, their matches kept by the closed statement; the reconciled documents: TC-TRE-013-18; a depreciation run TC-AST-009-02, an opening load TC-INV-022-07 | api |
| TC-JRN-004-37 | The database dates a document's reversal (BR-JRN-019, `V20261209000700`) | March open | As the application role: a reversal dated 15/04 of an entry of 10/03; then March closed in the same transaction, the reversal and the void naming it | `BR-JRN-019` refusal; then both accepted | `journal_entry_insert_guard`, `journal_entry_void_only` | api |

---
