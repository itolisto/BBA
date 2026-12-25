-- What happened to the goods of a voided sale (V344 N-103b, T-NOTE stage N4, 2026-12-25; decisions V344:N-103a, N-103b, N-103c). Owning
-- module: sales (sales.sal). Implements: UC-SAL-004 E23, BR-SAL-039.
--
-- 1. sale gains goods_outcome (RECIBIDA, NO_SALIO) and goods_reference (the warehouse's receipt, 3 to 80 characters), as sale_note has
--    them (V20261225140000). Written only by the request of a void, CERTIFICADO to ANULACION_PENDIENTE; cleared when the certifier
--    refuses the cancellation, as void_reason is; kept when it accepts.
-- 2. The row's own rules are plain CHECKs: both empty outside ANULACION_PENDIENTE and ANULADO (so a refusal must clear them and a
--    rejected sale never carries them); a reference comes with an outcome; goods the warehouse received come with a reference, except on
--    a cash sale counted in a cash session. Every sale from before has both NULL, so each holds and is added validated, no backfill.
-- 3. "An outcome exactly when the void puts units back" reads the lines, written long before the void: the request branch of sale_guard,
--    an immediate BEFORE trigger, so nothing postpones it or runs it early. Restated from V20261225150000; nothing is dropped.

ALTER TABLE sale
  ADD COLUMN goods_outcome   text
    CONSTRAINT sale_goods_outcome_ck CHECK (goods_outcome IN ('RECIBIDA', 'NO_SALIO')),
  -- One line, trimmed: the application trims every white space, the database at least the spaces.
  ADD COLUMN goods_reference text
    CONSTRAINT sale_goods_reference_ck CHECK (btrim(goods_reference) = goods_reference
      AND char_length(goods_reference) BETWEEN 3 AND 80 AND goods_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD CONSTRAINT sale_goods_shape_ck CHECK (
    (goods_outcome IS NULL AND goods_reference IS NULL)
    OR (goods_outcome IS NOT NULL AND fel_status IN ('ANULACION_PENDIENTE', 'ANULADO')
        AND (goods_reference IS NOT NULL OR goods_outcome = 'NO_SALIO'
             OR (condition = 'CONTADO' AND cash_session_id IS NOT NULL AND received_in = 'CASH'))));

-- No INSERT grant: a sale is issued without them.
GRANT UPDATE (goods_outcome, goods_reference) ON sale TO bba_app;

-- sale_guard, from V20261225150000: the two columns are the request's and the refusal's own, and the request is checked for them.
CREATE OR REPLACE FUNCTION sale_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[];
  entry_on date;
  entry_period text;
  lines bigint;
  goods boolean;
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
    own := ARRAY['void_reason', 'void_requested_at', 'void_requested_by', 'goods_outcome', 'goods_reference'];
    -- BR-APR-007: whoever issued the sale cannot ask its void. Only a person asks one; the system's void of a rejected sale
    -- (RECHAZADO, ADR-0018) and the completion of an asked void (ANULADO) are not checked here.
    IF NEW.void_requested_by = OLD.created_by THEN
      RAISE EXCEPTION 'sale %: whoever issued a sale cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by', 'goods_outcome',
                 'goods_reference'];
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
  -- BR-SAL-009 (T-REF stage 6): a rejection finds no posted receipt at all; a void, asked or done, none that withheld the sale's IVA.
  -- What the other receipts applied moves to the payable, which sale_note_applications_check proves at commit.
  IF NEW.fel_status = 'RECHAZADO'
     AND EXISTS (SELECT 1 FROM public.receipt_application x
                   JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                  WHERE x.tenant_id = OLD.tenant_id AND x.sale_id = OLD.id AND r.status = 'CONTABILIZADO') THEN
    RAISE EXCEPTION 'sale %: a sale with a posted receipt is not voided; its receipts are voided first (BR-SAL-009)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.fel_status IN ('ANULACION_PENDIENTE', 'ANULADO') THEN
    -- A snapshot older than the sale's lock would not see a receipt committed meanwhile.
    IF current_setting('transaction_isolation') <> 'read committed' THEN
      RAISE EXCEPTION 'sale %: a sale is voided in a READ COMMITTED transaction only (BR-SAL-009)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.receipt_application x
                 JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                WHERE x.tenant_id = OLD.tenant_id AND x.sale_id = OLD.id AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0) THEN
      RAISE EXCEPTION 'sale %: a sale with a posted receipt that withheld its IVA is not voided; that receipt is voided first (BR-SAL-009)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- V344:N-103b (BR-SAL-039): the request says what happened to the goods exactly when the void puts units back, which is when the
  -- sale has a product line (each has its VENTA, BR-INV-013). Asked of the request only: a void already pending and a sale voided
  -- before keep both empty and still complete or are refused. sale_goods_shape_ck holds the rest of the rule.
  IF NEW.fel_status = 'ANULACION_PENDIENTE' THEN
    SELECT count(*), coalesce(bool_or(l.product_kind = 'PRODUCTO'), false) INTO lines, goods
      FROM public.sale_line l WHERE l.tenant_id = OLD.tenant_id AND l.sale_id = OLD.id;
    -- Fail closed: a line hidden or not yet written would read as no goods.
    IF lines <> OLD.line_count THEN
      RAISE EXCEPTION 'sale %: % of its % lines are visible to the check of its goods (BR-SAL-039)', OLD.number, lines, OLD.line_count
        USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.goods_outcome IS NOT NULL) <> goods THEN
      RAISE EXCEPTION 'sale %: a void says what happened to the goods exactly when it puts units back in stock (BR-SAL-039)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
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
