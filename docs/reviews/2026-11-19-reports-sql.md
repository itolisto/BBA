# Review of the reports' SQL (2026-11-19)

**Why.** The books and statements of UC-FIN read the journal with plain SQL (`backend/CLAUDE.md`, "Persistence": `JdbcClient` for report and keyset queries). As with the journal's own SQL (`2026-11-18-plain-sql.md`), a reviewer that had not written the code read it: the `db-reviewer` agent, on `backend/modules/reporting/.../fin/` (`FinData.kt`, `Books.kt`, `Statements.kt`), `platform`'s `Cursor.kt`, and the migrations they read. This file is its findings and what was done with each.

Result in one line: **no cross-tenant read, no unsorted list, no error in the arithmetic of month edges or of the year reset inside one year**; two findings that changed the design (a ledger across a year end, an account with thousands of lines on one day) and five smaller ones.

## Confirmed clean

- **Boundaries.** The stored part (whole months) and the summed part (the days of a month cut by the range) of a range's totals never overlap and leave no gap: same month, edge to edge, two adjacent half months, 28 February of a leap year, a range across a year end. The opening in the middle of a month is the months before plus `[first of the month, from)`. A range of 366 days inclusive is accepted.
- **Keys.** (date, number) in the journal book and (date, number, line) in the general ledger are unique, so no row is skipped or repeated between pages.
- **Statements.** The prior-years row of the trial balance is the net of income, costs and expenses of earlier years, so the opening balances; the balance sheet balances by construction; the six families are all covered.
- **A line's period is its date's month.** The entry's date must lie inside its period (insert guard), neither can change (void-only trigger, column grants), and the copy trigger overwrites the line's columns from the entry whatever the caller sent. Only the owner with triggers off could break it.
- **Tenant isolation and sort stability.** Every query names `tenant_id`, every join carries it, every multi-row query ends in a unique key.

## Findings

| # | Severity | Finding | Done |
|---|---|---|---|
| R1 | MEDIUM | A general ledger across 31 December did not reset an income, cost or expense account (BR-FIN-007): the balance on 1 January carried the old year, and disagreed with the trial balance. | A general-ledger request is one fiscal year (`QUERY_PARAM_INVALID` on `to`); UC-FIN-003 E2, TC-FIN-003-07. The journal book has no balance and may cross a year end. |
| R2 | MEDIUM | The ledger's order needed the entry's number, which was only on the entry: every page joined and sorted all the lines of the account on its first day. With 10 000 lines on one day (a till, a bank account) paging that day was quadratic. | `V20261119110000__jrn_line_entry_number.sql`: the number is copied onto the line by the trigger that copies the date and period, and one index holds the whole order: `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, entry_number, line_no) INCLUDE (entry_id)`, replacing `journal_entry_line_account_date_idx`. A page is a range of it: 0.3 to 0.5 ms inside such a day. |
| R3 | LOW | The CSV size check read every entry (or line) of the range to learn it was over the limit. | Both counts stop at the limit (`LIMIT` inside the count), and the check runs before any other read. |
| R4 | LOW | A journal-book page of 200 entries could hold 100 000 lines. | A page ends before the entry that would take it past 5 000 lines (`bba.reports.page-max-lines`), always with at least one entry. |
| R5 | LOW | The ledger's cursor carries the running balance and is not signed; the opening, totals and page of one request could come from different snapshots. | Every report runs in one `REPEATABLE READ` snapshot. The cursor is bound to its endpoint, account and range (another answers `CURSOR_INVALID`), so the only forgery left changes the balance column the forger sees. Accepted and recorded: an entry posted between two page loads leaves the later pages one posting behind the totals until the first page is read again, as with any paged list. |
| R6 | INFO | The balances query reads every period of every earlier year: about 43 000 rows at 364 accounts and ten years. | Recorded, not built: a balance per account and year when a tenant reaches about five years (0.9 to 1.3 ms at three). |
| R7 | INFO | An entry's number used the database's locale collation: its order could change with an operating-system upgrade. | `COLLATE "C"` on `journal_entry.number` and on the line's copy, like `account.code`. Recorded: a series past 999 999 in one year would sort before the six-digit numbers of the same day (BR-NUM allows more digits; no tenant is near it). |

Found by the plan test after the review, not by the reviewer: a later page of the journal book walked the index from the start of the range to the cursor (the register index is descending and read backward, where a row comparison is checked per tuple but does not place the scan). An explicit date bound fixed it: 4.7 ms to 0.2 ms.

## Measured after the fixes

Three years of a busy tenant (360 000 entries, 720 000 lines, one account on every entry, another with 10 000 lines on one day), parallel workers off, as the application role (`ReportPlanTest` and `JournalIndexPlanTest`, `scripts/verify.sh --full`):

| Query | Time |
|---|---|
| Balances of a year (trial balance and the three statements) | 1.3 ms |
| Journal book: first page of a year; a page near its end | 0.2 ms; 0.2 ms |
| General ledger of the account on every entry: first page; a page in the middle | 1.1 ms; 1.0 ms |
| General ledger of an account with 10 000 lines on one day: first page; a page in the middle of that day | 0.3 ms; 0.5 ms |
| Opening of one account from the stored balances | 0.2 ms |
| Totals of whole months from the stored balances | 0.3 ms |
| Totals of the days of a month cut by the range: every entry; one account's lines | 6.2 ms; 7.8 ms |
| Register filtered by an account (UC-JRN-002) after the index was replaced: on every entry; 1 in 50; 1 in 1 000 | 0.9 ms; 15 to 23 ms; 3.7 ms |

The register filtered by a mid-frequency account (1 entry in 50) measured between 15 and 23 ms across runs, against 15 ms before. Its plan does not use the replaced index (it walks the register index and probes the lines of each entry), so the difference is the cache, not the index; the 1-in-1 000 case does use the new index, as an index-only scan. The budget of a list is 60 ms. The reviewer read the migration and the rewritten queries in a second pass and found nothing further.
