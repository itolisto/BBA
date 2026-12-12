### UC-TRE-022: Suggest matches

**Goal:** The treasurer gets the obvious pairs proposed and only confirms them.

**Description:** Proposes pairs of one pending line (of the statement, or carried) and one unmatched book item of the same signed amount, the item dated from 45 days before to 5 days after the line, scored by the reference (the line's and the item's `bankReference` or entry reference, both normalised as BR-TRE-010 does: equal is best, one ending with the other's digits is next) and then the closeness of the dates; a pair is proposed only when each is the other's best and no other candidate ties with it, so no line or item is proposed twice (BR-TRE-011). Nothing is written: each pair is confirmed through UC-TRE-011. Many-to-one pairs are not proposed. The prototype's fixed "98 %" and "94 %" are not ported: the answer carries the reason of each pair (`REFERENCE` for equal references, `REFERENCE_PARTIAL` for one ending with the other's digits, `DATE`) instead of a percentage. **Bounds** (the fix round of 10a, security review MEDIUM-1): the candidates are weighed in the database, never all loaded. An amount held by more than 20 of the account's pending lines or 20 of its unmatched items (a payroll paid by transfer, a fixed fee) is not proposed at all; each line's candidates and each item's are ranked by the entry's own reference and then the date, and only the pairs within the first five of both sides are weighed, the document's bank reference (`treasury.api.BookItemDetails`) ranking within those; at most 2 000 pairs are read. When any of that left something out the answer says `truncated: true`: every pair shown is still each side's best among those weighed, and the screen says that more may come once these are matched or the common amounts are matched by hand.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Sugerencias" on the statement's page |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`; the statement `ABIERTO` (an answer for a closed one is empty).

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** "Reglas de match", a button with no handler, and the scores "98%" and "94%", fixed text (`reconciliation` L5336, L5339, L5344): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Sugerencias" |
| 2 | Web | Sends `GET /api/v1/bank-statements/{id}/suggestions` |
| 3 | System | Reads the pending lines and the unmatched book items of the bank account (as UC-TRE-020 and UC-TRE-021), pairs them by amount within the window, scores and keeps the mutual best |
| 4 | System | Answers `200` with `{ items: [{ line, item, reason, days }], truncated }` (the line's and the book item's shapes; `days` the item's date less the line's; `truncated` as in "Bounds") |
| 5 | Web | Lists the pairs with "Confirmar" each and "Confirmar todas" (one UC-TRE-011 request per pair shown; truncated or not, it confirms only the pairs on screen), and, when `truncated`, a note that not every candidate was weighed |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Not found or parameters** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement unknown or another tenant's: `404`; any query parameter: `400` |

#### Alternative Flows

**A1: Nothing to propose** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No pair, or a statement not `ABIERTO`: `200` with `items` empty (`truncated` false for a closed one) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/suggestions`: synchronous. Not paginated (at most one pair per pending line, and at most 2 000 pairs weighed), no filter, a fixed order: the line's date, batch, position, id. The window, the scoring and the bounds are fixed in code (no tenant setting).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-022-01 | Suggestions on screen | A statement the spec imports whose deposit line has a bank movement of the same amount and reference | "Sugerencias", "Confirmar" | The pair proposed; after "Confirmar" it is under "Conciliadas" | In `finally` the match is removed | e2e |
| TC-TRE-022-02 | What is proposed | A line −849 600 ref `000123` on the 5th and a payment −849 600 with cheque `123` on the 2nd; two lines of 100 000 on the 10th and one receipt of 100 000; a line of 50 000 on the 20th and a deposit of 50 000 on the 1st (19 days before) and another on June 1 (outside); a line of 70 000 and a deposit of 70 000 dated 8 days after it | `GET` | The cheque pair with `REFERENCE`; no pair for the two 100 000 lines (a tie); the 50 000 pair with the deposit of the 1st and `DATE`; none for the 70 000 (outside the window) | Nothing written; a matched line or item is never proposed | api |
| TC-TRE-022-04 | Many equal amounts (fix round of 10a) | 300 lines and 300 book items of one amount on one day; a line and a movement of their own amount, the movement's reference the line's last digits | `GET` | `200` with the one pair, `reason` `REFERENCE_PARTIAL`, `days` −1, and `truncated` true | Answered within 5 s; the volume test measures 3 000 and 3 000 (`ReconciliationIndexPlanTest`) | api |
| TC-TRE-022-03 | Closed, isolation, permission | A closed statement; a statement of tenant A | `GET` on the closed one; as B; with `?x=1`; as the auditor | `200` with no items; `404`; `400`; `403` with `bank.reconcile` | | api |
