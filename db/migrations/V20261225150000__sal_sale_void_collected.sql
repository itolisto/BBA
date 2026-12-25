-- The void of a collected credit sale, T-REF stage 6 (2026-12-25; docs/decisions/lists/v344/T-REF.md "REF-C"; docs/decisions/pending.md
-- "V344: the void of a collected credit sale", built with option (a) in the four; V344:R-79b and R-79c decided the first two). Owning module: sales (sales.sal). Implements: BR-SAL-009,
-- BR-SAL-011, BR-SAL-012, BR-SAL-017, BR-SAL-050, BR-SAL-052; UC-SAL-004, UC-SAL-009, UC-SAL-010, UC-SAL-011.
--
-- A sale with money receipts is voided: at the certifier's acceptance each posted receipt applied to it moves what it applied from the
-- receivable to what is owed to the customer, one TRASLADO per receipt, and the receipts stay posted and applied. The guard is relaxed
-- here and, in the same file, the void's commit proves the money reached the payable: neither is safe without the other. A voided sale
-- that owes again (its money refunded, then the cheque returned) takes a receipt up to what was refunded on it.
--
-- No backfill: until this file no sale could be voided with a posted receipt. customer_balance_write and customer_balance_drift already
-- give a voided sale's figures and are not restated.
--
-- 1 ---------------------------------------------------------------------------------------------------------------------------------
-- A receipt's transfer to the payable, once per sale and receipt (customer_refund_movement_check, sale_note_applications_check).
CREATE UNIQUE INDEX customer_refund_movement_receipt_uq ON customer_refund_movement (tenant_id, sale_id, document_id)
  WHERE kind = 'TRASLADO' AND document_type = 'RECEIPT' AND amount > 0;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
-- May a receipt apply to the sale: a live certified one, or, for a new application only, a voided one up to what was refunded on it (its
-- money was paid back and a cheque bounced). The bound is the refunds and not the movements, so a forged receipt with a transfer of its
-- own creates no new debt to the customer.
CREATE FUNCTION sale_takes_receipt(p_tenant uuid, p_sale uuid, p_returning boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s         record;
  applied   numeric;
  refunded  numeric;
BEGIN
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'a sale''s receipts are checked in a READ COMMITTED transaction only (BR-SAL-017)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, status, fel_status INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale: the sale is not visible to the check of its receipt (BR-SAL-017)' USING ERRCODE = 'check_violation';
  END IF;
  IF s.status = 'EMITIDA' AND s.fel_status = 'CERTIFICADO' THEN
    RETURN;
  END IF;
  IF s.status = 'ANULADA' AND s.fel_status = 'ANULADO' AND NOT p_returning THEN
    SELECT coalesce(sum(x.amount), 0) INTO applied FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO';
    SELECT -coalesce(sum(m.amount), 0) INTO refunded FROM public.customer_refund_movement m
     WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale AND m.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO');
    IF applied > refunded THEN
      RAISE EXCEPTION 'sale %: a voided sale takes a receipt only up to what was refunded on it, % of % (BR-SAL-050)', s.number, applied,
        refunded USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt it does not take (BR-SAL-011, BR-SAL-017)', s.number, s.status, s.fel_status
    USING ERRCODE = 'check_violation';
END
$$;
GRANT EXECUTE ON FUNCTION sale_takes_receipt(uuid, uuid, boolean) TO bba_app;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- Restatements, each from its newest text (CREATE OR REPLACE keeps owner, grants and security attributes).

-- sale_guard, from V20261209001100: the posted-receipt clause splits (rejection; void).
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

-- sale_note_applications_check, from V20261213010100: the proof of a sale's void (trigger sale_note_applications_tg unchanged).
CREATE OR REPLACE FUNCTION sale_note_applications_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s         record;
  reversed  date;
  voided    date;
BEGIN
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'sale %: a sale''s void is proved in a READ COMMITTED transaction only (BR-SAL-009)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, fel_status, condition, entry_id, voided_at INTO s FROM public.sale
   WHERE tenant_id = NEW.tenant_id AND id = NEW.id FOR NO KEY UPDATE;
  -- Fail closed: hidden by RLS (another tenant bound since the change), or not as the change left it.
  IF NOT FOUND OR (NEW.status = 'ANULADA' AND s.status <> 'ANULADA') THEN
    RAISE EXCEPTION 'sale %: the sale is not visible to the proof of its void (BR-SAL-009)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- The certifier refused the cancellation in the same transaction: there is no void to prove.
  IF s.status <> 'ANULADA' AND s.fel_status <> 'ANULACION_PENDIENTE' THEN
    RETURN NULL;
  END IF;
  -- Asked or done: what a void does not move is not there, and no refund is live.
  IF EXISTS (SELECT 1 FROM public.receipt_application x
               JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
              WHERE x.tenant_id = NEW.tenant_id AND x.sale_id = NEW.id AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0)
     OR EXISTS (SELECT 1 FROM public.customer_note_application a
                  JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
                 WHERE a.tenant_id = NEW.tenant_id AND a.sale_id = NEW.id AND n.status = 'CONTABILIZADA')
     OR EXISTS (SELECT 1 FROM public.sale_note t
                 WHERE t.tenant_id = NEW.tenant_id AND t.sale_id = NEW.id AND t.type = 'NCV' AND t.refund_form = 'SALDO'
                   AND t.status = 'AUTORIZADA')
     OR EXISTS (SELECT 1 FROM public.customer_refund f
                 WHERE f.tenant_id = NEW.tenant_id AND f.sale_id = NEW.id AND f.status IN ('PENDIENTE', 'CONTABILIZADO')) THEN
    RAISE EXCEPTION 'sale %: it has a posted receipt or abono its void does not move (IVA withheld, an abono or a credit note to its balance), or a live refund (BR-SAL-009, BR-SAL-052)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.status <> 'ANULADA' THEN
    RETURN NULL;
  END IF;
  IF s.condition <> 'CREDITO' THEN
    IF EXISTS (SELECT 1 FROM public.receipt_application x
                 JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                WHERE x.tenant_id = NEW.tenant_id AND x.sale_id = NEW.id AND r.status = 'CONTABILIZADO') THEN
      RAISE EXCEPTION 'sale %: a voided cash sale has no receipt applied (BR-SAL-009)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Done, on credit: each posted receipt applied has exactly one transfer to the payable of what it applied, and there is no other.
  IF EXISTS (SELECT 1 FROM public.receipt_application x
               JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
              WHERE x.tenant_id = NEW.tenant_id AND x.sale_id = NEW.id AND r.status = 'CONTABILIZADO'
                AND (SELECT count(*) FROM public.customer_refund_movement m
                      WHERE m.tenant_id = x.tenant_id AND m.sale_id = x.sale_id AND m.document_id = x.receipt_id
                        AND m.kind = 'TRASLADO' AND m.document_type = 'RECEIPT' AND m.amount = x.amount) <> 1)
     OR EXISTS (SELECT 1 FROM public.customer_refund_movement m
                 WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.id AND m.kind = 'TRASLADO' AND m.document_type = 'RECEIPT'
                   AND m.amount > 0
                   AND NOT EXISTS (SELECT 1 FROM public.receipt_application x
                                     JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                                    WHERE x.tenant_id = m.tenant_id AND x.sale_id = m.sale_id AND x.receipt_id = m.document_id
                                      AND x.amount = m.amount AND r.status = 'CONTABILIZADO')) THEN
    RAISE EXCEPTION 'sale %: its void moves each posted receipt applied to it to what is owed to its customer, once and for what it applied (BR-SAL-009, BR-SAL-050)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each dated the later of the sale's reversal and the receipt's entry, so the payable never precedes the money, and shown on the day
  -- of the void.
  SELECT e.entry_date INTO reversed FROM public.journal_entry e WHERE e.tenant_id = NEW.tenant_id AND e.reversal_of = s.entry_id;
  voided := (s.voided_at AT TIME ZONE 'America/Guatemala')::date;
  IF EXISTS (SELECT 1 FROM public.customer_refund_movement m
               JOIN public.journal_entry t ON t.tenant_id = m.tenant_id AND t.id = m.entry_id
               JOIN public.receipt r ON r.tenant_id = m.tenant_id AND r.id = m.document_id
               JOIN public.journal_entry c ON c.tenant_id = r.tenant_id AND c.id = r.entry_id
              WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.id AND m.kind = 'TRASLADO' AND m.document_type = 'RECEIPT'
                AND m.amount > 0
                AND (reversed IS NULL OR m.event_date IS DISTINCT FROM voided
                     OR t.document_date IS DISTINCT FROM greatest(reversed, c.entry_date))) THEN
    RAISE EXCEPTION 'sale %: its void''s transfers are dated the later of its reversal and the receipt''s entry, and shown on the day of the void (BR-SAL-050)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

-- sale_receipts_hold, from V20261224120000: a voided sale holds what was moved; a pending void, money receipts only; a hidden sale fails.
CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  notes numeric;
  bonos numeric;
  moved numeric;
  w     record;
  cap   bigint;
BEGIN
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'a sale''s receipts are checked in a READ COMMITTED transaction only (BR-SAL-017)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale: the sale is not visible to what holds it (BR-SAL-017)' USING ERRCODE = 'check_violation';
  END IF;
  -- 15c: what the posted receipts and the posted abonos apply.
  SELECT coalesce(sum(y.amount), 0), coalesce(sum(y.amount) FILTER (WHERE y.source = 'N'), 0),
         coalesce(sum(y.amount) FILTER (WHERE y.source = 'A'), 0) INTO held, notes, bonos FROM (
    SELECT x.amount, 'R' AS source FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount, 'A' FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    -- 15d (BR-SAL-040): a credit note refunded to the sale's balance (SALDO) lowers it while it is authorised.
    SELECT t.total, 'N' FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  -- T-REF stage 4 (BR-SAL-050): what was moved to the payable no longer counts against the total.
  SELECT coalesce(sum(m.amount), 0) INTO moved FROM public.customer_refund_movement m
   WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO');
  -- T-REF stage 6: what was received, IVA withheld included, and what is withheld, for the states below.
  SELECT count(*) AS n, coalesce(sum(x.vat_withheld), 0) AS withheld INTO w
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0;
  -- A voided sale's total counts 0: its money is all moved to the payable, and nothing else holds it.
  IF s.status = 'ANULADA' AND s.fel_status = 'ANULADO' THEN
    IF notes <> 0 OR bonos <> 0 OR w.withheld <> 0 THEN
      RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono it does not keep: no credit note, abono or IVA withheld (BR-SAL-009)',
        s.number, s.status, s.fel_status USING ERRCODE = 'check_violation';
    END IF;
    IF held > moved THEN
      RAISE EXCEPTION 'sale %: its posted receipts apply % to a voided sale, above the % moved to what is owed to its customer (BR-SAL-009, BR-SAL-050)',
        s.number, held, moved USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- A live certified sale, and one whose void is pending for its money receipts only; any other state holds nothing.
  IF held > 0 AND (s.status <> 'EMITIDA' OR s.fel_status NOT IN ('CERTIFICADO', 'ANULACION_PENDIENTE')
                   OR (s.fel_status = 'ANULACION_PENDIENTE' AND (notes <> 0 OR bonos <> 0 OR w.withheld <> 0))) THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017, BR-SAL-040)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held - moved > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040)', s.number, held - moved, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  -- The money received, the IVA withheld and the abonos never pass the total: a receipt or an abono applies to an open balance only.
  IF held - notes > s.total THEN
    RAISE EXCEPTION 'sale %: what was received, withheld and credited by abonos is % of a total of % (BR-SAL-050)', s.number, held - notes, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  IF w.n > 1 THEN
    RAISE EXCEPTION 'sale %: % posted receipts withhold its IVA; at most one does (BR-SAL-035)', s.number, w.n
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): at most one live receipt withholds the sale's IVA, and never more than 15 % of it, half up (the security review
  -- of 2026-12-11; before it, the whole IVA).
  -- T-REF stage 4 (BR-SAL-050): the credit notes, the IVA withheld and the abonos never pass the total, so what is owed back to the
  -- customer is never above the money received and the IVA withheld is never owed.
  IF notes + bonos + w.withheld > s.total THEN
    RAISE EXCEPTION 'sale %: its credit notes, its IVA withheld and its abonos add up to % of a total of % (BR-SAL-050)',
      s.number, notes + bonos + w.withheld, s.total USING ERRCODE = 'check_violation';
  END IF;
  cap := (s.vat_total * 1500 + 5000) / 10000;
  IF w.withheld > cap THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above 15 %% of its IVA %, % (BR-SAL-035)', s.number, w.withheld, s.vat_total, cap
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- receipt_check, from V20261213960000: may it apply, then the caps.
CREATE OR REPLACE FUNCTION receipt_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_TABLE_NAME = 'receipt_application' THEN
    PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.receipt_id);
    -- 15c: a sale's hold or a cargo's.
    IF NEW.sale_id IS NOT NULL THEN
      -- T-REF stage 6: may it apply, then the caps.
      PERFORM public.sale_takes_receipt(NEW.tenant_id, NEW.sale_id, false);
      PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
    ELSIF NEW.sale_note_id IS NOT NULL THEN
      PERFORM public.sale_note_holds(NEW.tenant_id, NEW.sale_note_id);
    ELSE
      PERFORM public.customer_note_holds(NEW.tenant_id, NEW.customer_note_id);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.id);
  PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-022 (10a-2): DEVUELTO exactly while a REGISTRADA return names it.
  PERFORM public.receipt_return_state_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-017, BR-SAL-022 (UC-SAL-012 E7, E8): back to CONTABILIZADO, its applications count again, so each target holds them (sales
  -- first, then cargos, each in id order, as the application locks them). 15d: the debit notes come before the sales, as the
  -- application locks them (a receipt takes its debit notes first, UC-SAL-037, lock order).
  IF TG_OP = 'UPDATE' AND OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
    FOR a IN SELECT x.sale_note_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.sale_note_id IS NOT NULL
              ORDER BY x.sale_note_id LOOP
      PERFORM public.sale_note_holds(NEW.tenant_id, a.sale_note_id);
    END LOOP;
    FOR a IN SELECT x.sale_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.sale_id IS NOT NULL ORDER BY x.sale_id LOOP
      PERFORM public.sale_takes_receipt(NEW.tenant_id, a.sale_id, true);
      PERFORM public.sale_receipts_hold(NEW.tenant_id, a.sale_id);
    END LOOP;
    FOR a IN SELECT x.customer_note_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.customer_note_id IS NOT NULL
              ORDER BY x.customer_note_id LOOP
      PERFORM public.customer_note_holds(NEW.tenant_id, a.customer_note_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

-- sale_refund_movements_agree, from V20261224120000: fails closed on a hidden sale and a stale snapshot.
CREATE OR REPLACE FUNCTION sale_refund_movements_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s         record;
  paid      numeric;
  moved     numeric;
  refunded  numeric;
BEGIN
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'what is owed on a sale is proved in a READ COMMITTED transaction only (BR-SAL-050)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  -- Fail closed: greatest() below would ignore a hidden sale's NULL and pass.
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale: the sale is not visible to the proof of what is owed on it (BR-SAL-050)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(y.amount), 0) INTO paid FROM (
    SELECT x.amount FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    SELECT t.total FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  SELECT coalesce(sum(m.amount) FILTER (WHERE m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')), 0),
         -coalesce(sum(m.amount) FILTER (WHERE m.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO')), 0)
    INTO moved, refunded FROM public.customer_refund_movement m WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale;
  IF moved <> greatest(paid - CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END, refunded, 0) THEN
    RAISE EXCEPTION 'sale %: % is moved to what is owed to the customer, where its receipts, abonos and credit notes (%) over its total call for % (BR-SAL-050)',
      s.number, moved, paid, greatest(paid - CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END, refunded, 0)
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- sale_refund_events_check, from V20261224120000: fails closed on a hidden row.
CREATE OR REPLACE FUNCTION sale_refund_events_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- Fail closed: a changed row hidden by RLS (another tenant bound since the change) would empty the loops below and pass.
  IF NOT (CASE TG_TABLE_NAME
            WHEN 'receipt' THEN EXISTS (SELECT 1 FROM public.receipt t WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.id)
            WHEN 'customer_note' THEN EXISTS (SELECT 1 FROM public.customer_note t WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.id)
            ELSE EXISTS (SELECT 1 FROM public.sale_note t WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.id)
          END) THEN
    RAISE EXCEPTION '%: the changed row is not visible to the proof of what is owed on its sales (BR-SAL-050)', TG_TABLE_NAME
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_TABLE_NAME = 'receipt' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, x.sale_id)
       FROM (SELECT DISTINCT a.sale_id FROM public.receipt_application a
              WHERE a.tenant_id = NEW.tenant_id AND a.receipt_id = NEW.id AND a.sale_id IS NOT NULL ORDER BY a.sale_id) x;
  ELSIF TG_TABLE_NAME = 'customer_note' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, x.sale_id)
       FROM (SELECT DISTINCT a.sale_id FROM public.customer_note_application a
              WHERE a.tenant_id = NEW.tenant_id AND a.note_id = NEW.id AND a.sale_id IS NOT NULL ORDER BY a.sale_id) x;
  ELSIF NEW.type = 'NCV' AND NEW.refund_form = 'SALDO' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.sale_id);
  END IF;
  RETURN NULL;
END
$$;

-- customer_refund_movement_check, from V20261225130000: a receipt's positive transfer is its sale's void's only.
CREATE OR REPLACE FUNCTION customer_refund_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n   record;
  on_ date;
BEGIN
  IF NEW.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO') THEN
    -- T-REF stage 5b (BR-SAL-051): a refund's movement is what its entry, or its reversal, took from the payable.
    SELECT sale_id, amount, payable_account_id, entry_id INTO n FROM public.customer_refund
     WHERE tenant_id = NEW.tenant_id AND id = NEW.document_id;
    IF NOT FOUND OR n.sale_id <> NEW.sale_id OR abs(NEW.amount) <> n.amount OR NEW.account_id <> n.payable_account_id
       OR (NEW.kind = 'REEMBOLSO' AND NEW.entry_id IS DISTINCT FROM n.entry_id)
       OR (NEW.kind = 'REEMBOLSO_ANULADO' AND NOT EXISTS (SELECT 1 FROM public.journal_entry e
                                                          WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id
                                                            AND e.reversal_of = n.entry_id AND e.entry_date = NEW.event_date)) THEN
      RAISE EXCEPTION 'customer_refund_movement: a refund''s movement is what its entry, or its reversal, moved out of the payable (BR-SAL-051)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.customer_refund_agrees(NEW.tenant_id, NEW.document_id);
    -- A refund is never dated before the payable: from its date on, by entry date and by event date, the payable holds it.
    IF NEW.kind = 'REEMBOLSO' THEN
      SELECT entry_date INTO on_ FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
      IF EXISTS (
           SELECT 1 FROM (
             SELECT e.entry_date AS day, sum(sum(m.amount)) OVER (ORDER BY e.entry_date) AS held
               FROM public.customer_refund_movement m
               JOIN public.journal_entry e ON e.tenant_id = m.tenant_id AND e.id = m.entry_id
              WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id GROUP BY e.entry_date) d
            WHERE d.day >= on_ AND d.held < 0)
         OR EXISTS (
           SELECT 1 FROM (
             SELECT m.event_date AS day, sum(sum(m.amount)) OVER (ORDER BY m.event_date) AS held
               FROM public.customer_refund_movement m
              WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id GROUP BY m.event_date) d
            WHERE d.day >= NEW.event_date AND d.held < 0) THEN
        RAISE EXCEPTION 'customer_refund_movement: a refund is dated no earlier than the payable it pays (BR-SAL-051)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF NEW.kind IN ('NOTA', 'NOTA_ANULADA') THEN
    SELECT sale_id, entry_id, refund_payable_amount INTO n FROM public.sale_note WHERE tenant_id = NEW.tenant_id AND id = NEW.document_id;
    IF NOT FOUND OR n.sale_id <> NEW.sale_id OR abs(NEW.amount) <> n.refund_payable_amount
       OR (NEW.kind = 'NOTA' AND NEW.entry_id IS DISTINCT FROM n.entry_id)
       OR (NEW.kind = 'NOTA_ANULADA' AND NOT EXISTS (SELECT 1 FROM public.journal_entry e
                                                      WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id AND e.reversal_of = n.entry_id)) THEN
      RAISE EXCEPTION 'customer_refund_movement: a note''s movement is what its entry, or its reversal, moved to the payable (BR-SAL-050)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.document_id);
  ELSE
    -- The document that caused a transfer is of the sale.
    IF NOT (CASE NEW.document_type
              WHEN 'RECEIPT' THEN EXISTS (SELECT 1 FROM public.receipt_application x
                                           WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'RECEIPT_RETURN' THEN EXISTS (SELECT 1 FROM public.receipt_return t
                                                   JOIN public.receipt_application x
                                                     ON x.tenant_id = t.tenant_id AND x.receipt_id = t.receipt_id
                                                  WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'CUSTOMER_NOTE' THEN EXISTS (SELECT 1 FROM public.customer_note_application a
                                                 WHERE a.tenant_id = NEW.tenant_id AND a.note_id = NEW.document_id AND a.sale_id = NEW.sale_id)
              WHEN 'SALE_NOTE' THEN EXISTS (SELECT 1 FROM public.sale_note t
                                             WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.sale_id = NEW.sale_id)
              -- A voided refund's payable that is no longer owed moves back.
              WHEN 'CUSTOMER_REFUND' THEN EXISTS (SELECT 1 FROM public.customer_refund f
                                                   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.document_id AND f.sale_id = NEW.sale_id
                                                     AND f.status = 'ANULADO')
              ELSE false END) THEN
      RAISE EXCEPTION 'customer_refund_movement: a transfer is caused by a document of its sale (BR-SAL-050)' USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.customer_refund_transfer_agrees(NEW.tenant_id, NEW.id);
    -- T-REF stage 6 (BR-SAL-009, BR-SAL-050): a receipt raises the payable only when its sale's void moves what it applied to it there.
    IF NEW.kind = 'TRASLADO' AND NEW.document_type = 'RECEIPT' AND NEW.amount > 0 AND NOT EXISTS (
         SELECT 1 FROM public.sale s
           JOIN public.receipt_application x ON x.tenant_id = s.tenant_id AND x.sale_id = s.id
          WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.sale_id AND s.status = 'ANULADA' AND s.fel_status = 'ANULADO'
            AND x.receipt_id = NEW.document_id AND x.amount = NEW.amount) THEN
      RAISE EXCEPTION 'customer_refund_movement: a receipt moves money to the payable only when its sale is voided, what it applied to it (BR-SAL-009, BR-SAL-050)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.sale_id);
  RETURN NULL;
END
$$;
