-- Slice 13b stage 4: the day a sale's DTE is booked in the sales book, written once at its certification (UC-SAL-003 step 14,
-- UC-SAL-005; BR-JRN-018, BR-JRN-019, BR-PER-005; ADR-0023 amendment 3, accepted 2026-12-08; provisional until the accountant answers card
-- a-73). Owning module: sales.
--
-- A closed month's sales book never changes. A DTE is booked on its entry's date while the entry's month is open when it is
-- certified, else (a sale pending at a forced close, UC-PER-003 A3) on the day it is certified, in the current month: the rule of
-- `Postings.postingDate`, which the application applies with the periods locked shared, so a close waits for the certification and
-- a certification after a close sees it. Stored, not derived: derived from the period's state, a later reopening of the entry's
-- month would move the DTE out of a later month that is itself closed (db-reviewer 2026-12-08, B1).
--
-- 1. `sale.book_date`, set exactly when the sale has a DTE (`sale_book_date_ck`, the same terms as `fel_certified_at`).
-- 2. `sale_guard` replaced (`CREATE OR REPLACE` from its live text, `V20261125140300__sal_void_by_author`; its trigger kept): the
--    certification also writes `book_date`, checked against the entry and its period read `FOR SHARE`: the entry's date while
--    that period is `OPEN`, else a day after the period's month. Every other change keeps it, as every column not its own.
-- 3. Backfill: every sale with a DTE is booked on its entry's date (no month could be closed by force before 13b, and a person's
--    close waits for every pending certification, BR-PER-005). `FORCE` lifted on `sale` and `journal_entry` for the statement, and
--    `sale_guard_tg` and the deferred `sale_check_tg` disabled for it (db/CLAUDE.md, "Tenancy").
-- 4. `sale_book_date_idx`: the sales book's rows of a month (UC-SAL-005 step 3, `SalesBookService.BOOK`, branch 1), in the book's
--    order. It replaces `sale_book_idx` for the book; `sale_book_idx` stays until its other readers are checked (none known).
--
-- No new definer function. Measured by ReportPlanTest (the dashboards' volume, UseCase-SAL.md, "Volume plan").

ALTER TABLE sale ADD COLUMN book_date date;

ALTER TABLE sale NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sale DISABLE TRIGGER sale_guard_tg;
ALTER TABLE sale DISABLE TRIGGER sale_check_tg;
UPDATE sale s
   SET book_date = e.entry_date
  FROM journal_entry e
 WHERE e.tenant_id = s.tenant_id AND e.id = s.entry_id AND s.fel_certified_at IS NOT NULL;
ALTER TABLE sale ENABLE TRIGGER sale_check_tg;
ALTER TABLE sale ENABLE TRIGGER sale_guard_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
ALTER TABLE sale FORCE ROW LEVEL SECURITY;

ALTER TABLE sale ADD CONSTRAINT sale_book_date_ck CHECK ((book_date IS NOT NULL) = (fel_certified_at IS NOT NULL));

CREATE INDEX sale_book_date_idx ON sale (tenant_id, book_date, fel_series, fel_number, id) WHERE book_date IS NOT NULL;

CREATE OR REPLACE FUNCTION sale_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[];
  entry_on date;
  entry_period text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'EMITIDA' OR NEW.fel_status <> 'PENDIENTE' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'sale %: a sale is inserted EMITIDA and PENDIENTE at version 1 (BR-SAL-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_uuid', 'fel_series', 'fel_number', 'fel_certified_at', 'book_date'];
    -- Slice 13b (ADR-0023 amendment 3): the day the DTE is booked, by the entry's period as it stands now, held shared.
    SELECT e.entry_date, p.status INTO entry_on, entry_period
      FROM public.journal_entry e
      JOIN public.accounting_period p ON p.tenant_id = e.tenant_id AND p.id = e.period_id
     WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id
       FOR SHARE OF p;
    -- Fail closed: an entry not found leaves both NULL and refuses.
    IF NEW.book_date IS NULL OR entry_on IS NULL OR entry_period IS NULL
       OR (entry_period = 'OPEN' AND NEW.book_date <> entry_on)
       OR (entry_period <> 'OPEN' AND NEW.book_date < (date_trunc('month', entry_on::timestamp) + interval '1 month')::date) THEN
      RAISE EXCEPTION 'sale %: a DTE is booked on its entry''s date while that month is open, else in a later month (ADR-0023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'RECHAZADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_reject_code', 'voided_at', 'voided_by'];
  ELSIF OLD.fel_status = 'CERTIFICADO' AND NEW.fel_status = 'ANULACION_PENDIENTE' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['void_reason', 'void_requested_at', 'void_requested_by'];
    -- BR-APR-007: whoever issued the sale cannot ask its void. Only a person asks one; the system's void of a rejected sale
    -- (RECHAZADO, ADR-0018) and the completion of an asked void (ANULADO) are not checked here.
    IF NEW.void_requested_by = OLD.created_by THEN
      RAISE EXCEPTION 'sale %: whoever issued a sale cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by'];
    IF NEW.fel_cancel_refusal_code IS NULL THEN
      RAISE EXCEPTION 'sale %: a refused cancellation keeps the certifier''s code (BR-SAL-012)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'ANULADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_cancelled_at', 'voided_at', 'voided_by'];
  ELSE
    RAISE EXCEPTION 'sale %: % / % to % / % is not a change of BR-SAL-010', OLD.number, OLD.status, OLD.fel_status, NEW.status,
      NEW.fel_status USING ERRCODE = 'check_violation';
  END IF;
  -- BR-SAL-009 (7b-2): no void, asked or done, while a posted receipt applies to the sale.
  IF (NEW.fel_status = 'ANULACION_PENDIENTE' OR NEW.status = 'ANULADA')
     AND EXISTS (SELECT 1 FROM public.receipt_application x
                   JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                  WHERE x.tenant_id = OLD.tenant_id AND x.sale_id = OLD.id AND r.status = 'CONTABILIZADO') THEN
    RAISE EXCEPTION 'sale %: a sale with a posted receipt is not voided; its receipts are voided first (BR-SAL-009)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  own := own || ARRAY['status', 'fel_status', 'updated_at', 'updated_by', 'version'];
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'sale %: % to % changes only its own columns (BR-SAL-010)', OLD.number, OLD.fel_status, NEW.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

GRANT UPDATE (book_date) ON sale TO bba_app;
