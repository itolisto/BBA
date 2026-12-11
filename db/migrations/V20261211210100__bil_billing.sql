-- Batch billing's pre-invoicing (slice 21a). Owning module: sales (package sales.bil). Implements: UC-BIL-001..009, UC-BIL-011..013
-- (no posting: emission, UC-BIL-010, is 21b); BR-BIL-001, BR-BIL-003, BR-BIL-004, BR-BIL-005, BR-BIL-007, BR-BIL-008, BR-BIL-009,
-- BR-BIL-013, BR-SAL-005, BR-NUM-002 (series FM).
--
-- Four tables, all tenant-owned under forced RLS:
--   - `billing_extra_service`: an extra service the customer asked for at a post on a day (BR-BIL-007). Guarded: inserted
--     `PENDIENTE` at version 1 on a `PUESTO` line; only its status moves (`PENDIENTE` <-> `FACTURADO` with its pre-invoice,
--     `PENDIENTE` -> `CANCELADO` with a reason, final), the version one up on every update; never deleted.
--   - `billing_batch`: a generation, numbered `FM-YYYY-NNNNNN` by the year of the generation's business date (BR-NUM-002, Confirmed; BR-BIL-013), its period a quincena or a whole month by its frequency. Append-only: the
--     application role has SELECT and INSERT only (`created_by`, `created_at`, no update columns; it is never edited).
--   - `billing_bill`: a contract's pre-invoice of a period (BR-BIL-008). One live (`BORRADOR`, `REVISADA`, `EMITIDA`) per contract
--     and period start (`billing_bill_live_uq`). Its guard keeps BR-BIL-004's transitions, freezes what identifies it, lets the
--     content change only in `BORRADOR` (a reviewed one changes only by going back to `BORRADOR`), lets `changed_by` only grow and
--     requires its writer in it when the content changes; its checks keep the reviewer out of `generated_by` and `changed_by`
--     (BR-BIL-009), `sale_id` set exactly when `EMITIDA` or `ANULADA`, a discard's reason exactly when `DESCARTADA`.
--   - `billing_bill_line`: the pre-invoice's lines (`PUESTO`, `RENTA`, `ADICIONAL`). Their checks keep the amount the billable
--     hours times the rate (round half up), base plus IVA the amount, a post's billable hours within min(verified, contracted) (BR-BIL-009 as decided 2026-12-11), an extras
--     line's within min(extras, verified - contracted); they are written, corrected or replaced only while their pre-invoice is
--     `BORRADOR` (`billing_bill_line_guard`), and a deferred check proves at commit that a pre-invoice's total is its lines' sum.
-- A deferred check on the pre-invoice proves that a discarded or voided one bills no extra service (UC-BIL-011, BR-BIL-011).
--
-- Reads of other modules' tables (sales is above partners): the extra's guard reads `customer_contract_line` (its kind and
-- contract) and the pre-invoice's contract. No trigger on another module's table; no new definer function.
--
-- Lock order (UC-BIL-004, UC-BIL-008): the company's billing advisory lock (generation only), the pre-invoice FOR UPDATE (rebuild),
-- payroll's periods FOR SHARE through `payroll.api.VerifiedHours`, then the customers FOR SHARE in id order through
-- `partners.api.CustomerContracts`, then the FM counter, then these writes. `VerifiedHours` is never read after a customer lock.
-- A pre-invoice's contract frequency is its batch's at the insert only: a later change of the contract's frequency leaves its
-- pre-invoices as they are. The one-live-per-day check relies on the application's company-wide advisory lock: `billing_bill_live_uq`
-- alone closes a same-start race, and a cross-start overlap (a month against its second fortnight) by two direct SQL writers outside
-- the lock, with the contract's frequency changed between them, is not closed by the database (db-reviewer 2026-12-11).
--
-- Standard columns: `billing_extra_service` and `billing_bill` carry the full set; `billing_batch` is written once (`created_*`
-- only); `billing_bill_line` is written with its pre-invoice, which carries the version and who changed it (as
-- `purchase_order_line`), so it has `created_at` only.
--
-- Indexes, each for a named query: the extras' list by work date (UC-BIL-002) and by line and date (UC-BIL-004's pending extras of
-- a period, UC-BIL-002's contract filter), by pre-invoice (UC-BIL-006, UC-BIL-011's give-back, the foreign key); the batches by
-- number (unique) and by period end (UC-BIL-005); the pre-invoices by period end (UC-BIL-013, `AttendanceHolds`' overlap), by
-- batch (UC-BIL-013's filter, the foreign key), by contract and period (the foreign key, UC-BIL-004's live check,
-- `ContractReferences.namedContracts`), by customer and sale (foreign keys); the lines by pre-invoice and number (unique) and by
-- contract line (the foreign key, `ContractReferences.namedLines` and `billedThrough`).

CREATE TABLE billing_batch (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  number        text        NOT NULL,
  frequency     text        NOT NULL,
  period_start  date        NOT NULL,
  period_end    date        NOT NULL,
  created_at    timestamptz NOT NULL DEFAULT now(),
  created_by    uuid        NOT NULL,
  CONSTRAINT billing_batch_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT billing_batch_number_uq UNIQUE (tenant_id, number),
  -- BR-NUM-002 (Confirmed): the year is the generation's business date, which the application takes from its clock.
  CONSTRAINT billing_batch_number_ck CHECK (number ~ '^FM-[0-9]{4}-[0-9]{6,7}$'),
  CONSTRAINT billing_batch_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL')),
  CONSTRAINT billing_batch_period_ck CHECK (
    period_start <= period_end AND date_trunc('month', period_start) = date_trunc('month', period_end)
    AND period_start >= DATE '2026-01-01'
    -- BR-BIL-008: a quincena is the 1st to the 15th or the 16th to the month's end; a month is the whole month.
    AND CASE frequency
          WHEN 'MENSUAL' THEN extract(day FROM period_start) = 1
                              AND period_end = (date_trunc('month', period_start) + interval '1 month - 1 day')::date
          ELSE (extract(day FROM period_start) = 1 AND extract(day FROM period_end) = 15)
               OR (extract(day FROM period_start) = 16
                   AND period_end = (date_trunc('month', period_start) + interval '1 month - 1 day')::date)
        END)
);

CREATE INDEX billing_batch_period_idx ON billing_batch (tenant_id, period_end, number);

CREATE TABLE billing_bill (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  batch_id        uuid        NOT NULL,
  contract_id     uuid        NOT NULL,
  customer_id     uuid        NOT NULL,
  period_start    date        NOT NULL,
  period_end      date        NOT NULL,
  invoice_date    date        NOT NULL,
  description     text        NOT NULL,
  status          text        NOT NULL DEFAULT 'BORRADOR',
  total           bigint      NOT NULL,
  generated_by    uuid        NOT NULL,
  changed_by      uuid[]      NOT NULL DEFAULT '{}',
  reviewed_by     uuid,
  reviewed_at     timestamptz,
  sale_id         uuid,
  discard_reason  text,
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid        NOT NULL,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid        NOT NULL,
  version         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT billing_bill_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT billing_bill_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES billing_batch (tenant_id, id),
  CONSTRAINT billing_bill_contract_fk FOREIGN KEY (tenant_id, contract_id) REFERENCES customer_contract (tenant_id, id),
  CONSTRAINT billing_bill_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT billing_bill_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT billing_bill_status_ck CHECK (status IN ('BORRADOR', 'REVISADA', 'EMITIDA', 'DESCARTADA', 'ANULADA')),
  CONSTRAINT billing_bill_period_ck CHECK (
    period_start <= period_end AND date_trunc('month', period_start) = date_trunc('month', period_end)),
  -- BR-BIL-003: the invoice date within the period's month.
  CONSTRAINT billing_bill_invoice_date_ck CHECK (date_trunc('month', invoice_date) = date_trunc('month', period_end)),
  CONSTRAINT billing_bill_description_ck CHECK (
    char_length(description) BETWEEN 1 AND 200 AND description !~ '[[:cntrl:]]'),
  CONSTRAINT billing_bill_total_ck CHECK (total >= 0),
  CONSTRAINT billing_bill_version_ck CHECK (version >= 1),
  CONSTRAINT billing_bill_changed_by_ck CHECK (array_position(changed_by, NULL) IS NULL),
  -- BR-BIL-009: the reviewer neither generated nor changed it; a draft carries no review.
  CONSTRAINT billing_bill_review_ck CHECK (
    (reviewed_by IS NULL) = (reviewed_at IS NULL)
    AND (status <> 'BORRADOR' OR reviewed_by IS NULL)
    AND (status NOT IN ('REVISADA', 'EMITIDA') OR reviewed_by IS NOT NULL)
    AND (reviewed_by IS NULL OR (reviewed_by <> generated_by AND NOT reviewed_by = ANY (changed_by)))),
  CONSTRAINT billing_bill_sale_ck CHECK ((sale_id IS NOT NULL) = (status IN ('EMITIDA', 'ANULADA'))),
  CONSTRAINT billing_bill_discard_ck CHECK (
    (discard_reason IS NOT NULL) = (status = 'DESCARTADA')
    AND (discard_reason IS NULL OR (char_length(discard_reason) BETWEEN 5 AND 200 AND discard_reason !~ '[[:cntrl:]]')))
);

CREATE UNIQUE INDEX billing_bill_live_uq ON billing_bill (tenant_id, contract_id, period_start)
  WHERE status IN ('BORRADOR', 'REVISADA', 'EMITIDA');
CREATE INDEX billing_bill_contract_idx ON billing_bill (tenant_id, contract_id, period_start);
CREATE INDEX billing_bill_period_idx ON billing_bill (tenant_id, period_end, id);
CREATE INDEX billing_bill_batch_idx ON billing_bill (tenant_id, batch_id);
CREATE INDEX billing_bill_customer_idx ON billing_bill (tenant_id, customer_id);
CREATE UNIQUE INDEX billing_bill_sale_uq ON billing_bill (tenant_id, sale_id) WHERE sale_id IS NOT NULL;
-- UC-REP-004's line BILLING_TO_REVIEW (`sales.api.BillsToReview`): the drafts of a company, a few against every pre-invoice kept.
CREATE INDEX billing_bill_draft_idx ON billing_bill (tenant_id) WHERE status = 'BORRADOR';

CREATE TABLE billing_bill_line (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  bill_id            uuid        NOT NULL,
  line_no            integer     NOT NULL,
  contract_line_id   uuid        NOT NULL,
  kind               text        NOT NULL,
  contracted_hours   bigint,
  verified_hours     bigint,
  relief_hours       bigint,
  extra_hours        bigint,
  billable_hours     bigint      NOT NULL,
  rate               bigint      NOT NULL,
  amount             bigint      NOT NULL,
  base               bigint      NOT NULL,
  vat                bigint      NOT NULL,
  correction_reason  text,
  created_at         timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT billing_bill_line_no_uq UNIQUE (tenant_id, bill_id, line_no),
  CONSTRAINT billing_bill_line_bill_fk FOREIGN KEY (tenant_id, bill_id) REFERENCES billing_bill (tenant_id, id),
  CONSTRAINT billing_bill_line_contract_line_fk FOREIGN KEY (tenant_id, contract_line_id)
    REFERENCES customer_contract_line (tenant_id, id),
  CONSTRAINT billing_bill_line_no_ck CHECK (line_no >= 1),
  CONSTRAINT billing_bill_line_kind_ck CHECK (kind IN ('PUESTO', 'RENTA', 'ADICIONAL')),
  -- A post's and an extras line's hours; a rental's are absent (its quantity is `billable_hours`).
  CONSTRAINT billing_bill_line_hours_ck CHECK (coalesce(
    CASE kind
      WHEN 'RENTA' THEN contracted_hours IS NULL AND verified_hours IS NULL AND relief_hours IS NULL AND extra_hours IS NULL
                        AND billable_hours > 0
      WHEN 'PUESTO' THEN contracted_hours IS NOT NULL AND verified_hours IS NOT NULL AND relief_hours IS NOT NULL
                        AND extra_hours IS NULL AND contracted_hours >= 0 AND verified_hours >= 0
                        AND relief_hours BETWEEN 0 AND verified_hours
                        -- BR-BIL-009 as decided 2026-12-11: above the contract only the extras line bills, never twice.
                        AND billable_hours BETWEEN 0 AND LEAST(verified_hours, contracted_hours)
      ELSE contracted_hours IS NOT NULL AND verified_hours IS NOT NULL AND relief_hours IS NOT NULL AND extra_hours IS NOT NULL
           AND contracted_hours >= 0 AND verified_hours >= 0 AND relief_hours BETWEEN 0 AND verified_hours AND extra_hours > 0
           AND billable_hours BETWEEN 0 AND LEAST(extra_hours, GREATEST(verified_hours - contracted_hours, 0))
    END, false)),
  -- BR-BIL-008 and BR-SAL-005: the amount is the billable hours (thousandths) times the rate (cents), round half up.
  CONSTRAINT billing_bill_line_amount_ck CHECK (
    rate >= 0 AND amount = round(billable_hours::numeric * rate / 1000) AND base >= 0 AND vat >= 0 AND base + vat = amount),
  CONSTRAINT billing_bill_line_reason_ck CHECK (
    correction_reason IS NULL OR (char_length(correction_reason) BETWEEN 5 AND 200 AND correction_reason !~ '[[:cntrl:]]'))
);

CREATE INDEX billing_bill_line_contract_line_idx ON billing_bill_line (tenant_id, contract_line_id);
-- One line per contract line and kind in a pre-invoice: a post billed twice would pass the sum check.
CREATE UNIQUE INDEX billing_bill_line_kind_uq ON billing_bill_line (tenant_id, bill_id, contract_line_id, kind);

CREATE TABLE billing_extra_service (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  contract_line_id  uuid        NOT NULL,
  work_date         date        NOT NULL,
  hours             bigint      NOT NULL,
  reference         text        NOT NULL,
  status            text        NOT NULL DEFAULT 'PENDIENTE',
  bill_id           uuid,
  cancel_reason     text,
  recorded_by       uuid        NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid        NOT NULL,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT billing_extra_service_line_fk FOREIGN KEY (tenant_id, contract_line_id)
    REFERENCES customer_contract_line (tenant_id, id),
  CONSTRAINT billing_extra_service_bill_fk FOREIGN KEY (tenant_id, bill_id) REFERENCES billing_bill (tenant_id, id),
  CONSTRAINT billing_extra_service_hours_ck CHECK (hours BETWEEN 1 AND 24000),
  CONSTRAINT billing_extra_service_date_ck CHECK (work_date >= DATE '2026-01-01'),
  CONSTRAINT billing_extra_service_reference_ck CHECK (
    char_length(reference) BETWEEN 1 AND 60 AND reference !~ '[[:cntrl:]]'),
  CONSTRAINT billing_extra_service_status_ck CHECK (status IN ('PENDIENTE', 'FACTURADO', 'CANCELADO')),
  CONSTRAINT billing_extra_service_bill_ck CHECK ((bill_id IS NOT NULL) = (status = 'FACTURADO')),
  CONSTRAINT billing_extra_service_cancel_ck CHECK (
    (cancel_reason IS NOT NULL) = (status = 'CANCELADO')
    AND (cancel_reason IS NULL OR (char_length(cancel_reason) BETWEEN 5 AND 200 AND cancel_reason !~ '[[:cntrl:]]'))),
  CONSTRAINT billing_extra_service_version_ck CHECK (version >= 1)
);

CREATE INDEX billing_extra_service_date_idx ON billing_extra_service (tenant_id, work_date, id);
CREATE INDEX billing_extra_service_line_idx ON billing_extra_service (tenant_id, contract_line_id, work_date, id);
CREATE INDEX billing_extra_service_bill_idx ON billing_extra_service (tenant_id, bill_id) WHERE bill_id IS NOT NULL;

-- ---- guards ---------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION billing_extra_service_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  line_kind     text;
  line_contract uuid;
  bill_row      record;
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'billing_extra_service: an extra service is cancelled, never deleted' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'billing_extra_service: a new extra service is PENDIENTE at version 1' USING ERRCODE = 'check_violation';
    END IF;
    SELECT l.kind INTO line_kind FROM public.customer_contract_line l
     WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
    IF line_kind IS DISTINCT FROM 'PUESTO' THEN
      RAISE EXCEPTION 'billing_extra_service: an extra service is of a post (BR-BIL-007)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.contract_line_id <> OLD.contract_line_id
     OR NEW.work_date <> OLD.work_date OR NEW.hours <> OLD.hours OR NEW.reference <> OLD.reference
     OR NEW.recorded_by <> OLD.recorded_by OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'billing_extra_service: only the status of an extra service moves' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'billing_extra_service: the version goes one up on every update' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT ((OLD.status = 'PENDIENTE' AND NEW.status IN ('FACTURADO', 'CANCELADO'))
          OR (OLD.status = 'FACTURADO' AND NEW.status = 'PENDIENTE')) THEN
    RAISE EXCEPTION 'billing_extra_service: % cannot become % (BR-BIL-007)', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'FACTURADO' THEN
    -- Billed only by a pre-invoice of its post's contract whose period holds the day, while it can still change.
    SELECT l.contract_id INTO line_contract FROM public.customer_contract_line l
     WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
    SELECT b.contract_id, b.period_start, b.period_end, b.status INTO bill_row FROM public.billing_bill b
     WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bill_id;
    IF bill_row.contract_id IS DISTINCT FROM line_contract OR NEW.work_date NOT BETWEEN bill_row.period_start AND bill_row.period_end
       OR bill_row.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'billing_extra_service: billed by a draft pre-invoice of its contract and period (BR-BIL-007)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER billing_extra_service_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON billing_extra_service
  FOR EACH ROW EXECUTE FUNCTION billing_extra_service_guard();

CREATE FUNCTION billing_bill_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  content_changed boolean;
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'billing_bill: a pre-invoice is discarded, never deleted (BR-BIL-004)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status <> 'BORRADOR' OR cardinality(NEW.changed_by) <> 0 OR NEW.reviewed_by IS NOT NULL
       OR NEW.sale_id IS NOT NULL OR NEW.generated_by <> NEW.created_by THEN
      RAISE EXCEPTION 'billing_bill: a new pre-invoice is a BORRADOR at version 1, by its generator (BR-BIL-004)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.billing_batch bt
                    WHERE bt.tenant_id = NEW.tenant_id AND bt.id = NEW.batch_id
                      AND bt.period_start = NEW.period_start AND bt.period_end = NEW.period_end)
       OR NOT EXISTS (SELECT 1 FROM public.customer_contract c JOIN public.billing_batch bt
                         -- A contract with no frequency (not batch-billed) never matches: refused on purpose.
                         ON bt.tenant_id = c.tenant_id AND bt.id = NEW.batch_id AND bt.frequency = c.frequency
                       WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.contract_id AND c.customer_id = NEW.customer_id) THEN
      RAISE EXCEPTION 'billing_bill: a pre-invoice has its batch''s period and its contract''s customer and frequency (BR-BIL-008)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- One live pre-invoice per day of a contract: a monthly and a fortnightly one never overlap (BR-BIL-004, BR-BIL-008). Generations
    -- of a company are serialised by the application's advisory lock; `billing_bill_live_uq` backs the same start (the header says
    -- what a direct writer outside the lock can still race).
    IF EXISTS (SELECT 1 FROM public.billing_bill o
                WHERE o.tenant_id = NEW.tenant_id AND o.contract_id = NEW.contract_id AND o.id <> NEW.id
                  AND o.status IN ('BORRADOR', 'REVISADA', 'EMITIDA')
                  AND o.period_start <= NEW.period_end AND o.period_end >= NEW.period_start) THEN
      RAISE EXCEPTION 'billing_bill: a contract has one live pre-invoice per day (BR-BIL-004)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.batch_id <> OLD.batch_id OR NEW.contract_id <> OLD.contract_id
     OR NEW.customer_id <> OLD.customer_id OR NEW.period_start <> OLD.period_start OR NEW.period_end <> OLD.period_end
     OR NEW.generated_by <> OLD.generated_by OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'billing_bill: a pre-invoice''s contract, period and generator are fixed' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'billing_bill: the version goes one up on every update' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.changed_by <@ NEW.changed_by) THEN
    RAISE EXCEPTION 'billing_bill: changed_by only grows (BR-BIL-009)' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-BIL-004's transitions.
  IF NOT ((OLD.status = 'BORRADOR' AND NEW.status IN ('BORRADOR', 'REVISADA', 'DESCARTADA'))
          OR (OLD.status = 'REVISADA' AND NEW.status IN ('BORRADOR', 'EMITIDA', 'DESCARTADA'))
          OR (OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA')) THEN
    RAISE EXCEPTION 'billing_bill: % cannot become % (BR-BIL-004)', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  content_changed := NEW.total <> OLD.total OR NEW.invoice_date <> OLD.invoice_date OR NEW.description <> OLD.description;
  -- The content changes only into a draft, and whoever changes it (or rebuilds it: back to BORRADOR) joins changed_by.
  IF (content_changed OR (OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR') OR (OLD.status = 'REVISADA' AND NEW.status = 'BORRADOR'))
     AND (NEW.status <> 'BORRADOR' OR NOT NEW.updated_by = ANY (NEW.changed_by)) THEN
    RAISE EXCEPTION 'billing_bill: a pre-invoice changes only as a draft, its corrector in changed_by (BR-BIL-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'REVISADA' AND (NEW.reviewed_by IS DISTINCT FROM NEW.updated_by OR NEW.changed_by <> OLD.changed_by) THEN
    RAISE EXCEPTION 'billing_bill: a review is its reviewer''s own update (BR-BIL-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('REVISADA', 'EMITIDA', 'DESCARTADA', 'ANULADA') AND NEW.status IN ('EMITIDA', 'DESCARTADA', 'ANULADA')
     AND (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at) THEN
    RAISE EXCEPTION 'billing_bill: a pre-invoice''s review is kept once it leaves review' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'BORRADOR' AND NEW.status <> 'REVISADA' AND NEW.reviewed_by IS NOT NULL THEN
    RAISE EXCEPTION 'billing_bill: only a review gives a draft its reviewer (BR-BIL-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'BORRADOR' AND NEW.changed_by <> OLD.changed_by THEN
    RAISE EXCEPTION 'billing_bill: changed_by grows only with a correction or a rebuild (BR-BIL-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.sale_id IS NOT NULL AND NEW.sale_id IS DISTINCT FROM OLD.sale_id THEN
    RAISE EXCEPTION 'billing_bill: an emitted pre-invoice keeps its sale (BR-BIL-012)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER billing_bill_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON billing_bill
  FOR EACH ROW EXECUTE FUNCTION billing_bill_guard();

-- The lines change only while their pre-invoice is a draft: inserted, deleted (a rebuild replaces them) or corrected in their
-- billable hours, figures and reason only. The application holds the pre-invoice FOR UPDATE; the guard reads it under that lock.
CREATE FUNCTION billing_bill_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  row_tenant  uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  row_bill    uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.bill_id ELSE NEW.bill_id END;
  bill_status text;
BEGIN
  SELECT b.status INTO bill_status FROM public.billing_bill b WHERE b.tenant_id = row_tenant AND b.id = row_bill;
  IF bill_status IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'billing_bill_line: a pre-invoice''s lines change only while it is a draft (BR-BIL-004, BR-BIL-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- Its pre-invoice was written by this very transaction (generated, corrected or rebuilt: its writer in changed_by), so no line
  -- changes without the pre-invoice's own update (the bank statement's and the attendance import's xmin pattern). The pre-invoice is
  -- written in the top-level transaction: a savepoint or REQUIRES_NEW write would carry a subtransaction's xid and be refused.
  IF NOT EXISTS (SELECT 1 FROM public.billing_bill b
                  WHERE b.tenant_id = row_tenant AND b.id = row_bill AND b.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'billing_bill_line: a line changes only with its pre-invoice''s own update (BR-BIL-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' AND NOT EXISTS (
       SELECT 1 FROM public.customer_contract_line cl JOIN public.billing_bill b ON b.tenant_id = cl.tenant_id AND b.id = NEW.bill_id
        WHERE cl.tenant_id = NEW.tenant_id AND cl.id = NEW.contract_line_id AND cl.contract_id = b.contract_id
          AND cl.kind = CASE NEW.kind WHEN 'RENTA' THEN 'RENTA' ELSE 'PUESTO' END) THEN
    RAISE EXCEPTION 'billing_bill_line: a line bills a post or rental of its pre-invoice''s contract (BR-BIL-005, BR-BIL-008)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' AND (
       NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.bill_id <> OLD.bill_id OR NEW.line_no <> OLD.line_no
       OR NEW.contract_line_id <> OLD.contract_line_id OR NEW.kind <> OLD.kind OR NEW.rate <> OLD.rate
       OR NEW.contracted_hours IS DISTINCT FROM OLD.contracted_hours OR NEW.verified_hours IS DISTINCT FROM OLD.verified_hours
       OR NEW.relief_hours IS DISTINCT FROM OLD.relief_hours OR NEW.extra_hours IS DISTINCT FROM OLD.extra_hours
       OR NEW.created_at <> OLD.created_at
       OR (NEW.kind = 'RENTA' AND NEW.billable_hours <> OLD.billable_hours)
       OR (NEW.billable_hours <> OLD.billable_hours AND NEW.correction_reason IS NULL)) THEN
    RAISE EXCEPTION 'billing_bill_line: a correction changes only a line''s billable hours, with a reason (BR-BIL-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER billing_bill_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON billing_bill_line
  FOR EACH ROW EXECUTE FUNCTION billing_bill_line_guard();

-- At commit: a live pre-invoice has lines and its total is their sum; a discarded or voided one bills no extra service.
CREATE FUNCTION billing_bill_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  row_tenant uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  row_bill   uuid;
  bill_row   record;
  line_sum   bigint;
  line_count integer;
BEGIN
  -- One statement per table: PL/pgSQL resolves every field an expression names, so `NEW.id` and `OLD.bill_id` never share one.
  IF TG_TABLE_NAME = 'billing_bill' THEN
    row_bill := NEW.id;
  ELSIF TG_OP = 'DELETE' THEN
    row_bill := OLD.bill_id;
  ELSE
    row_bill := NEW.bill_id;
  END IF;
  SELECT b.total, b.status INTO bill_row FROM public.billing_bill b WHERE b.tenant_id = row_tenant AND b.id = row_bill;
  SELECT coalesce(sum(l.amount), 0), count(*) INTO line_sum, line_count
    FROM public.billing_bill_line l WHERE l.tenant_id = row_tenant AND l.bill_id = row_bill;
  IF line_count = 0 OR line_sum <> bill_row.total THEN
    RAISE EXCEPTION 'billing_bill %: its total is its lines'' sum (BR-BIL-008)', row_bill USING ERRCODE = 'check_violation';
  END IF;
  IF bill_row.status IN ('DESCARTADA', 'ANULADA') AND EXISTS (
       SELECT 1 FROM public.billing_extra_service e
        WHERE e.tenant_id = row_tenant AND e.bill_id = row_bill AND e.status = 'FACTURADO') THEN
    RAISE EXCEPTION 'billing_bill %: a discarded or voided pre-invoice bills no extra service (BR-BIL-007)', row_bill
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER billing_bill_check_tg AFTER INSERT OR UPDATE ON billing_bill
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION billing_bill_check();
CREATE CONSTRAINT TRIGGER billing_bill_line_check_tg AFTER INSERT OR UPDATE OR DELETE ON billing_bill_line
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION billing_bill_check();

-- ---- RLS and grants -------------------------------------------------------------------------------------------------------------

ALTER TABLE billing_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE billing_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY billing_batch_isolation ON billing_batch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE billing_bill ENABLE ROW LEVEL SECURITY;
ALTER TABLE billing_bill FORCE ROW LEVEL SECURITY;
CREATE POLICY billing_bill_isolation ON billing_bill
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE billing_bill_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE billing_bill_line FORCE ROW LEVEL SECURITY;
CREATE POLICY billing_bill_line_isolation ON billing_bill_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE billing_extra_service ENABLE ROW LEVEL SECURITY;
ALTER TABLE billing_extra_service FORCE ROW LEVEL SECURITY;
CREATE POLICY billing_extra_service_isolation ON billing_extra_service
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON billing_batch TO bba_app;
GRANT INSERT (id, tenant_id, number, frequency, period_start, period_end, created_by) ON billing_batch TO bba_app;
GRANT SELECT ON billing_bill TO bba_app;
GRANT INSERT (id, tenant_id, batch_id, contract_id, customer_id, period_start, period_end, invoice_date, description, total,
              generated_by, created_by, updated_by) ON billing_bill TO bba_app;
GRANT UPDATE (invoice_date, description, status, total, changed_by, reviewed_by, reviewed_at, sale_id, discard_reason, updated_at,
              updated_by, version) ON billing_bill TO bba_app;
GRANT SELECT, DELETE ON billing_bill_line TO bba_app;
GRANT INSERT (id, tenant_id, bill_id, line_no, contract_line_id, kind, contracted_hours, verified_hours, relief_hours, extra_hours,
              billable_hours, rate, amount, base, vat, correction_reason) ON billing_bill_line TO bba_app;
GRANT UPDATE (billable_hours, amount, base, vat, correction_reason) ON billing_bill_line TO bba_app;
GRANT SELECT ON billing_extra_service TO bba_app;
GRANT INSERT (id, tenant_id, contract_line_id, work_date, hours, reference, recorded_by, created_by, updated_by)
  ON billing_extra_service TO bba_app;
GRANT UPDATE (status, bill_id, cancel_reason, updated_at, updated_by, version) ON billing_extra_service TO bba_app;
