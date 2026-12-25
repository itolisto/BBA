-- A store-credit batch whose return deducts nothing is closed at zero (V344:zero-return). Owning module: sales.
-- Implements: BR-SAL-048 (the zero close), UC-SAL-056 (A6).
--
-- A batch closed at zero is APLICADA with received 0, who closed it and when, and no reference, pay date or bank account: nothing
-- was deposited. The checks and functions restated here start from V20261214540000__sal_store_credit_batch, the only migration that
-- defines them.
--
-- What keeps a zero close honest:
--   store_credit_batch_check (deferred)   the applications total `received` (0: there is none) and each associate's applications equal
--                                         RR.HH.'s return, so a batch whose stored return deducts anything cannot be closed at zero,
--                                         and a receipt of the batch that applies to a sale is refused. New here: it refuses when
--                                         it cannot see the batch, and outside READ COMMITTED, where a return committed after the
--                                         snapshot stays unseen. An amount above 0 already failed then; a 0 would have agreed.
--   store_credit_return_row_guard         new here: it holds the batch FOR SHARE, so a return being written and a close wait for
--                                         each other, as the application's own lock already has them do.
--   store_credit_batch_segregation_ck     whoever emitted the batch cannot close it either.
--   store_credit_batch_guard              a closed batch never changes.

ALTER TABLE store_credit_batch DROP CONSTRAINT store_credit_batch_received_ck;
ALTER TABLE store_credit_batch ADD CONSTRAINT store_credit_batch_received_ck
  CHECK (received BETWEEN 0 AND 50000000000000) NOT VALID;
ALTER TABLE store_credit_batch VALIDATE CONSTRAINT store_credit_batch_received_ck;

-- Three shapes and no other: waiting (nothing of the application), applied with money (the whole deposit), closed at zero (no deposit).
ALTER TABLE store_credit_batch DROP CONSTRAINT store_credit_batch_applied_ck;
ALTER TABLE store_credit_batch ADD CONSTRAINT store_credit_batch_applied_ck CHECK (
     (status = 'EMITIDA' AND reference IS NULL AND pay_date IS NULL AND bank_account_id IS NULL AND received IS NULL
                         AND applied_by IS NULL AND applied_at IS NULL)
  OR (status = 'APLICADA' AND received IS NOT NULL AND applied_by IS NOT NULL AND applied_at IS NOT NULL
      AND ((received > 0 AND reference IS NOT NULL AND pay_date IS NOT NULL AND bank_account_id IS NOT NULL)
        OR (received = 0 AND reference IS NULL AND pay_date IS NULL AND bank_account_id IS NULL)))
) NOT VALID;
ALTER TABLE store_credit_batch VALIDATE CONSTRAINT store_credit_batch_applied_ck;

-- ---- the return waits for a close, and a close for the return ------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION store_credit_return_row_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  sent_ab bigint;
  sent_so bigint;
BEGIN
  IF TG_OP = 'DELETE' THEN
    SELECT x.status INTO r FROM public.store_credit_batch x WHERE x.tenant_id = OLD.tenant_id AND x.id = OLD.batch_id FOR SHARE;
    IF r.status IS DISTINCT FROM 'EMITIDA' THEN
      RAISE EXCEPTION 'store_credit_return_row: the return changes only while its batch is EMITIDA (BR-SAL-048)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  SELECT x.status INTO r FROM public.store_credit_batch x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.batch_id FOR SHARE;
  IF r.status IS DISTINCT FROM 'EMITIDA' THEN
    RAISE EXCEPTION 'store_credit_return_row: the return changes only while its batch is EMITIDA (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'store_credit_return_row: a return is replaced whole, never updated (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- Each associate once (the key) and each group at most what was sent.
  SELECT coalesce(sum(l.amount) FILTER (WHERE l.grp = 'AB'), 0), coalesce(sum(l.amount) FILTER (WHERE l.grp = 'SO'), 0)
    INTO sent_ab, sent_so
    FROM public.store_credit_batch_line l
    WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.batch_id AND l.customer_id = NEW.customer_id;
  IF NEW.groceries > sent_ab OR NEW.souvenirs > sent_so THEN
    RAISE EXCEPTION 'store_credit_return_row: a group is returned at most what was sent (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

-- ---- the deferred check never agrees blind -------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION store_credit_batch_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.store_credit_batch_line l WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id
         HAVING sum(l.amount) = NEW.total AND count(*) = NEW.line_count AND count(DISTINCT l.customer_id) = NEW.associate_count) THEN
      RAISE EXCEPTION 'store_credit_batch %: the totals sent equal the lines, and a batch is never empty (BR-SAL-048)', NEW.month
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- A snapshot older than the batch's lock would not see a return committed meanwhile.
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'store_credit_batch %: applied and closed in a READ COMMITTED transaction only (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  -- Row security hides the batch, its return and its applications from another company's session: seeing nothing is never agreeing.
  IF NOT EXISTS (SELECT 1 FROM public.store_credit_batch b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.id) THEN
    RAISE EXCEPTION 'store_credit_batch %: checked by its own company only (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
  END IF;
  -- The application (status turned APLICADA): the applications total what was received, and RR.HH.'s return.
  SELECT coalesce(sum(a.amount), 0) INTO n FROM public.store_credit_application a WHERE a.tenant_id = NEW.tenant_id AND a.batch_id = NEW.id;
  IF n <> NEW.received THEN
    RAISE EXCEPTION 'store_credit_batch %: the applications total the amount received (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
  END IF;
  -- Each line paid at most what was sent.
  IF EXISTS (SELECT 1 FROM public.store_credit_application a JOIN public.store_credit_batch_line l
               ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id AND l.line_no = a.line_no
              WHERE a.tenant_id = NEW.tenant_id AND a.batch_id = NEW.id
              GROUP BY a.line_no, l.amount HAVING sum(a.amount) > l.amount) THEN
    RAISE EXCEPTION 'store_credit_batch %: a line is paid at most what was sent (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
  END IF;
  -- An instalment is paid at most what was scheduled, across every batch that listed it: the live receipts only, so a voided receipt's
  -- instalment can be sent again.
  IF EXISTS (SELECT 1
               FROM public.store_credit_batch_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id
                AND l.scheduled < (SELECT coalesce(sum(a.amount), 0)
                                     FROM public.store_credit_batch_line k
                                     JOIN public.store_credit_application a
                                       ON a.tenant_id = k.tenant_id AND a.batch_id = k.batch_id AND a.line_no = k.line_no
                                     JOIN public.receipt r ON r.tenant_id = a.tenant_id AND r.id = a.receipt_id AND r.status = 'CONTABILIZADO'
                                    WHERE k.tenant_id = l.tenant_id AND k.sale_id = l.sale_id AND k.grp = l.grp
                                      AND k.instalment = l.instalment)) THEN
    RAISE EXCEPTION 'store_credit_batch %: an instalment is paid at most what was scheduled (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  -- Each associate's applications per group equal the return row (a missing row is 0).
  IF EXISTS (
       SELECT 1
         FROM (SELECT l.customer_id, coalesce(sum(a.amount) FILTER (WHERE l.grp = 'AB'), 0) AS ab,
                      coalesce(sum(a.amount) FILTER (WHERE l.grp = 'SO'), 0) AS so
                 FROM public.store_credit_batch_line l
                 LEFT JOIN public.store_credit_application a ON a.tenant_id = l.tenant_id AND a.batch_id = l.batch_id AND a.line_no = l.line_no
                WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id GROUP BY l.customer_id) x
         LEFT JOIN public.store_credit_return_row r ON r.tenant_id = NEW.tenant_id AND r.batch_id = NEW.id AND r.customer_id = x.customer_id
        WHERE x.ab <> coalesce(r.groceries, 0) OR x.so <> coalesce(r.souvenirs, 0)) THEN
    RAISE EXCEPTION 'store_credit_batch %: the applications of each associate equal RR.HH.''s return (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  -- Each receipt of the batch, per sale, equals its applications; each receipt of the batch is applied by its lines.
  IF EXISTS (
       SELECT 1
         FROM (SELECT x.receipt_id, l.sale_id, sum(x.amount) AS amount
                 FROM public.store_credit_application x
                 JOIN public.store_credit_batch_line l ON l.tenant_id = x.tenant_id AND l.batch_id = x.batch_id AND l.line_no = x.line_no
                WHERE x.tenant_id = NEW.tenant_id AND x.batch_id = NEW.id GROUP BY x.receipt_id, l.sale_id) a
         FULL JOIN (SELECT ra.receipt_id, ra.sale_id, ra.amount
                      FROM public.receipt_application ra JOIN public.receipt r ON r.tenant_id = ra.tenant_id AND r.id = ra.receipt_id
                     WHERE ra.tenant_id = NEW.tenant_id AND r.store_credit_batch_id = NEW.id) c
           ON c.receipt_id = a.receipt_id AND c.sale_id = a.sale_id
        WHERE a.amount IS DISTINCT FROM c.amount) THEN
    RAISE EXCEPTION 'store_credit_batch %: each receipt of the batch applies to each sale what its lines were paid (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END;
$$;
