-- Slice 13b stage 4: a closed month's purchases and sales books never change (ADR-0023 amendment 3, accepted 2026-12-08;
-- provisional until the accountant answers card a-73). Owning module of the reads: reporting (UC-REP-001, UC-SAL-005); the index is on the ledger's
-- table, which reporting reads as the books always have (backend/CLAUDE.md, "Modules").
--
-- A supplier invoice is booked in its entry's month (a late one, dated in a closed month and posted in the current one, BR-JRN-018,
-- in the month it posts), and a void across the document's closed month is a reversal row in the month of the void (BR-JRN-019).
-- Every fact the books read is written once (an entry's dates, a reversal's date, a sale's `book_date`,
-- `V20261209001100__sal_sale_book_date`), never the period's live state, so a later reopening changes only the reopened month.
--
-- `journal_entry_late_document_idx`: the late documents' entries of a month (`PurchasesBookService.BOOK`, branch 2). A document's
-- entry is dated later than its document only when the document's month was closed at posting (journal_entry_insert_guard), so the
-- predicate holds a handful of rows; the month's other entries are never read for it. The query repeats the predicate.
--
-- The reversal rows (branch 3 of the purchases book, 2 of the sales book) use the existing `journal_entry_reversal_idx` (type RV, by
-- date). No column, constraint, trigger or function changes. Measured by ReportPlanTest (UseCase-REP.md, "Volume plan").

CREATE INDEX journal_entry_late_document_idx ON journal_entry (tenant_id, entry_date, id) WHERE document_date < entry_date;
