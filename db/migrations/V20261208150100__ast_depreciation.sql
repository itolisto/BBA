-- The monthly depreciation (slice 19a stage 4). Owning module: assets. Implements: UC-AST-007 (a month's depreciation generated: one
-- run, one entry DEP), UC-AST-008 (the runs listed, the months waiting), UC-AST-009 (a run voided), UC-AST-003 (an asset's months),
-- UC-AST-005 and UC-PAY-004 as revised (an asset with a live depreciation keeps its figures and is not voided); BR-AST-002 (the quota),
-- BR-AST-006 (the freeze), BR-AST-009, BR-AST-011, BR-AST-013, BR-APR-007 (the run's void refuses its generator), BR-JRN-014.
-- After V20261208150000__jrn_depreciation_type (the ledger admits origin ASSETS, type DEP and the document type DEPRECIATION_RUN).
--
-- 1. depreciation_run: one generation of a month (year, month), its entry (journal_entry by composite foreign key, one entry per run),
--    its asset count and total, status CONTABILIZADA or ANULADA with the void's reason, who and when. Several live runs per month (a
--    later generation posts the assets still waiting: a complement, BR-AST-009). Guard: inserted CONTABILIZADA; changes only to its
--    void, never by whoever generated it (BR-APR-007 as widened).
-- 2. depreciation_line: one asset's quota in a run, with the accounts and dimension values it posted to (copied from the asset and its
--    class when generated, so a later transfer of 19b does not rewrite what posted), `live` while its run is CONTABILIZADA. One live line
--    per asset and month (depreciation_line_live_uq). Guard on insert, the asset locked FOR NO KEY UPDATE first (so a concurrent change
--    of the asset waits, and the freeze below sees the line): the asset ACTIVO; the run inserted by this very transaction, CONTABILIZADA,
--    of the line's month; the accounts and dimensions the asset's and its class's; the month not before the asset's first month; the
--    amount exactly the quota, round half-up of cost × rate ÷ 12 capped at what remains (BR-AST-002), above zero; no live line of the
--    asset in a later month (the months go in order, BR-AST-011's mirror). On update, the asset locked the same way first: only live
--    true → false, once its run is ANULADA, and never while the asset has a live line of a later month (BR-AST-011). No delete (no
--    grant). A line is written once and only `live` turns false, with its run's void, which records who and when: so it carries no
--    version nor updated_at/updated_by of its own (db/CLAUDE.md's standard columns).
-- 3. The run ↔ entry agreement (ADR-0016, the document pattern of db/CLAUDE.md): deferred triggers on depreciation_run and on
--    journal_entry (WHEN document_type = 'DEPRECIATION_RUN') call depreciation_run_entry_agrees: the entry is the run's (origin ASSETS,
--    type DEP, purpose MAIN, dated the month's last day, POSTED while the run is CONTABILIZADA, VOIDED once ANULADA); the run's lines
--    number its count and sum its total, all of its month and live exactly while it is CONTABILIZADA; and the entry's lines are, as a
--    multiset, a debit on each class expense account and a credit on each accumulated account per branch, cost centre and business line,
--    each the sum of its lines' amounts (BR-AST-009). The lines need no deferred trigger of their own: one is inserted only with its run
--    in the same transaction, and changed only to follow its run's void, so the run's own check covers every state they reach.
-- 4. The freeze (BR-AST-006, UC-AST-005): fixed_asset_depreciated_tg (BEFORE UPDATE on fixed_asset) refuses, while the asset has a live
--    line, a change of its class, rate, start month, cost, acquisition date, asset account, business line, opening amount or month
--    depreciated through, and its void (BR-AST-013 for an invoice asset; an opening asset's void by UC-AST-005). Its branch and cost
--    centre are already frozen for an ACTIVO asset (V20261208140000).
--
-- The guard and the check read ledger's journal_entry and journal_entry_line and the asset's tables under RLS: a backfill that lifts
-- FORCE on one table binds the tenant. No definer function; one trigger on a lower module's table, journal_entry_depreciation_run_tg
-- (the document pattern's half on journal_entry). Nothing to back-fill.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
CREATE TABLE depreciation_run (
  id           uuid        PRIMARY KEY,
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  year         integer     NOT NULL CONSTRAINT depreciation_run_year_ck CHECK (year BETWEEN 2000 AND 2999),
  month        integer     NOT NULL CONSTRAINT depreciation_run_month_ck CHECK (month BETWEEN 1 AND 12),
  entry_id     uuid        NOT NULL,
  asset_count  integer     NOT NULL CONSTRAINT depreciation_run_asset_count_ck CHECK (asset_count > 0),
  total        bigint      NOT NULL CONSTRAINT depreciation_run_total_ck CHECK (total > 0),
  status       text        NOT NULL DEFAULT 'CONTABILIZADA' CONSTRAINT depreciation_run_status_ck
                             CHECK (status IN ('CONTABILIZADA', 'ANULADA')),
  void_reason  text        CONSTRAINT depreciation_run_void_reason_ck
                             CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                    AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at    timestamptz,
  voided_by    uuid,
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid        NOT NULL,
  updated_at   timestamptz NOT NULL DEFAULT now(),
  updated_by   uuid,
  version      bigint      NOT NULL DEFAULT 1,
  CONSTRAINT depreciation_run_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT depreciation_run_entry_uq UNIQUE (tenant_id, entry_id),
  CONSTRAINT depreciation_run_void_ck CHECK (
    (status = 'CONTABILIZADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT depreciation_run_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-AST-008's list: the newest month first, then the newest run (UUIDv7 ids follow creation); also its year and status filters.
CREATE INDEX depreciation_run_month_idx ON depreciation_run (tenant_id, year, month, id);

CREATE FUNCTION depreciation_run_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'depreciation_run %-%: a run is generated CONTABILIZADA (BR-AST-009)', NEW.year, NEW.month
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.year <> OLD.year OR NEW.month <> OLD.month
     OR NEW.entry_id <> OLD.entry_id OR NEW.asset_count <> OLD.asset_count OR NEW.total <> OLD.total
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'depreciation_run %-%: only its void changes a run', OLD.year, OLD.month USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'depreciation_run %-%: version goes up by one', OLD.year, OLD.month USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'depreciation_run %-%: a CONTABILIZADA run becomes ANULADA, once (BR-AST-011)', OLD.year, OLD.month
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'depreciation_run %-%: whoever generated a run does not void it (BR-APR-007, BR-AST-011)', OLD.year, OLD.month
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER depreciation_run_guard_tg
  BEFORE INSERT OR UPDATE ON depreciation_run FOR EACH ROW EXECUTE FUNCTION depreciation_run_guard();

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE TABLE depreciation_line (
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  run_id                  uuid        NOT NULL,
  asset_id                uuid        NOT NULL,
  year                    integer     NOT NULL,
  month                   integer     NOT NULL,
  amount                  bigint      NOT NULL CONSTRAINT depreciation_line_amount_ck CHECK (amount > 0),
  expense_account_id      uuid        NOT NULL,
  accumulated_account_id  uuid        NOT NULL,
  branch_id               uuid        NOT NULL,
  cost_center_id          uuid        NOT NULL,
  business_line_id        uuid,
  live                    boolean     NOT NULL DEFAULT true,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  CONSTRAINT depreciation_line_pk PRIMARY KEY (tenant_id, run_id, asset_id),
  CONSTRAINT depreciation_line_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES depreciation_run (tenant_id, id),
  CONSTRAINT depreciation_line_asset_fk FOREIGN KEY (tenant_id, asset_id) REFERENCES fixed_asset (tenant_id, id)
);

-- BR-AST-002: once per asset and month. Also the "waiting" query (an asset without a live line of the month) and an asset's
-- accumulated depreciation (its live lines), both by asset.
CREATE UNIQUE INDEX depreciation_line_live_uq ON depreciation_line (tenant_id, asset_id, year, month) INCLUDE (amount) WHERE live;
-- The asset foreign key's index; also UC-AST-003's months of an asset.
CREATE INDEX depreciation_line_asset_idx ON depreciation_line (tenant_id, asset_id, year, month);

CREATE FUNCTION depreciation_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f record;
  k record;
  r record;
  accumulated bigint;
  quota bigint;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    -- The asset first, as on insert: a line of a later month inserted concurrently is seen once it commits.
    PERFORM 1 FROM public.fixed_asset a WHERE a.tenant_id = OLD.tenant_id AND a.id = OLD.asset_id FOR NO KEY UPDATE;
    IF (to_jsonb(NEW) - 'live') IS DISTINCT FROM (to_jsonb(OLD) - 'live') OR NOT (OLD.live AND NOT NEW.live) THEN
      RAISE EXCEPTION 'depreciation_line %: only live turns false, once', OLD.asset_id USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.depreciation_run x
                    WHERE x.tenant_id = OLD.tenant_id AND x.id = OLD.run_id AND x.status = 'ANULADA') THEN
      RAISE EXCEPTION 'depreciation_line %: a line stops being live with its run''s void (BR-AST-011)', OLD.asset_id
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.depreciation_line l
                WHERE l.tenant_id = OLD.tenant_id AND l.asset_id = OLD.asset_id AND l.live
                  AND (l.year, l.month) > (OLD.year, OLD.month)) THEN
      RAISE EXCEPTION 'depreciation_line %: an asset''s depreciation is voided latest first (BR-AST-011)', OLD.asset_id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- The asset first, as a change of it does: a concurrent change waits for this transaction and then sees its line.
  SELECT a.status, a.class_id, a.cost, a.rate_bp, a.opening_accumulated, a.start_month, a.depreciated_through, a.branch_id,
         a.cost_center_id, a.business_line_id, a.code INTO f
    FROM public.fixed_asset a WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.asset_id FOR NO KEY UPDATE;
  IF NOT FOUND OR f.status <> 'ACTIVO' THEN
    RAISE EXCEPTION 'depreciation_line %: only an ACTIVO asset depreciates (BR-AST-002)', NEW.asset_id USING ERRCODE = 'check_violation';
  END IF;
  SELECT x.year, x.month, x.status, x.created_by, x.xmin INTO r
    FROM public.depreciation_run x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.run_id;
  IF NOT FOUND OR r.status <> 'CONTABILIZADA' OR r.year <> NEW.year OR r.month <> NEW.month OR r.created_by <> NEW.created_by
     OR r.xmin <> pg_current_xact_id()::xid THEN
    RAISE EXCEPTION 'fixed_asset %: a depreciation line enters only its own month''s run, generated in this transaction (BR-AST-009)',
      f.code USING ERRCODE = 'check_violation';
  END IF;
  SELECT c.expense_account_id, c.accumulated_account_id INTO k
    FROM public.fixed_asset_class c WHERE c.tenant_id = NEW.tenant_id AND c.id = f.class_id;
  IF NEW.expense_account_id <> k.expense_account_id OR NEW.accumulated_account_id <> k.accumulated_account_id
     OR NEW.branch_id <> f.branch_id OR NEW.cost_center_id <> f.cost_center_id
     OR NEW.business_line_id IS DISTINCT FROM f.business_line_id THEN
    RAISE EXCEPTION 'fixed_asset %: a depreciation line posts to its class''s accounts with the asset''s dimensions (BR-AST-009)', f.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF make_date(NEW.year, NEW.month, 1) < coalesce((f.depreciated_through + interval '1 month')::date, f.start_month) THEN
    RAISE EXCEPTION 'fixed_asset %: it depreciates from its first month (BR-AST-002, BR-AST-008)', f.code USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.depreciation_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.asset_id = NEW.asset_id AND l.live
                AND (l.year, l.month) > (NEW.year, NEW.month)) THEN
    RAISE EXCEPTION 'fixed_asset %: a later month is already depreciated (BR-AST-011)', f.code USING ERRCODE = 'check_violation';
  END IF;
  SELECT f.opening_accumulated + coalesce(sum(l.amount), 0) INTO accumulated
    FROM public.depreciation_line l WHERE l.tenant_id = NEW.tenant_id AND l.asset_id = NEW.asset_id AND l.live;
  quota := least((f.cost * f.rate_bp + 60000) / 120000, f.cost - accumulated);
  IF NEW.amount <> quota OR quota <= 0 THEN
    RAISE EXCEPTION 'fixed_asset %: a month''s depreciation is cost × rate ÷ 12 rounded half up, capped at what remains (BR-AST-002)',
      f.code USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.live THEN
    RAISE EXCEPTION 'fixed_asset %: a depreciation line is generated live', f.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER depreciation_line_guard_tg
  BEFORE INSERT OR UPDATE ON depreciation_line FOR EACH ROW EXECUTE FUNCTION depreciation_line_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION depreciation_run_entry_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  n integer;
  s bigint;
  wrong integer;
  expected integer;
BEGIN
  SELECT * INTO r FROM public.depreciation_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'depreciation_run %: an entry of a depreciation run needs its run (BR-JRN-014)', p_run
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'ASSETS' AND e.type = 'DEP'
          AND e.document_type = 'DEPRECIATION_RUN' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = (make_date(r.year, r.month, 1) + interval '1 month - 1 day')::date AND e.total = r.total
          AND ((r.status = 'CONTABILIZADA' AND e.status = 'POSTED') OR (r.status = 'ANULADA' AND e.status = 'VOIDED'))) THEN
    RAISE EXCEPTION 'depreciation_run %-%: its entry is its own, dated the month''s last day, of its total, posted while the run is and voided once it is annulled (BR-AST-009, BR-JRN-014)',
      r.year, r.month USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*), coalesce(sum(l.amount), 0), count(*) FILTER (WHERE l.year <> r.year OR l.month <> r.month
                                                                   OR l.live <> (r.status = 'CONTABILIZADA'))
    INTO n, s, wrong
    FROM public.depreciation_line l WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id;
  IF n <> r.asset_count OR s <> r.total OR wrong > 0 THEN
    RAISE EXCEPTION 'depreciation_run %-%: its lines number its assets and sum its total, of its month, live exactly while it is (BR-AST-009, BR-AST-011)',
      r.year, r.month USING ERRCODE = 'check_violation';
  END IF;
  -- The entry's lines, as a multiset, are the run's lines summed per account and dimension values: debits on the expense accounts,
  -- credits on the accumulated accounts (BR-AST-009).
  WITH expected_lines AS (
    SELECT l.expense_account_id AS account_id, l.branch_id, l.cost_center_id, l.business_line_id, sum(l.amount) AS debit,
           0::bigint AS credit
      FROM public.depreciation_line l WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id
     GROUP BY 1, 2, 3, 4
    UNION ALL
    SELECT l.accumulated_account_id, l.branch_id, l.cost_center_id, l.business_line_id, 0::bigint, sum(l.amount)
      FROM public.depreciation_line l WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id
     GROUP BY 1, 2, 3, 4
  ), entry_lines AS (
    SELECT j.account_id, j.branch_id, j.cost_center_id, j.business_line_id, j.debit, j.credit
      FROM public.journal_entry_line j WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id AND j.project_id IS NULL
  )
  SELECT (SELECT count(*) FROM (SELECT * FROM expected_lines EXCEPT ALL SELECT * FROM entry_lines) a)
         + (SELECT count(*) FROM (SELECT * FROM entry_lines EXCEPT ALL SELECT * FROM expected_lines) b),
         (SELECT count(*) FROM expected_lines)
    INTO wrong, expected;
  IF wrong > 0 OR expected <> (SELECT count(*) FROM public.journal_entry_line j
                                WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id) THEN
    RAISE EXCEPTION 'depreciation_run %-%: its entry debits each expense account and credits each accumulated account by its lines'' sums per branch, cost centre and business line (BR-AST-009)',
      r.year, r.month USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then.
CREATE FUNCTION depreciation_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.depreciation_run_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER depreciation_run_check_tg
  AFTER INSERT OR UPDATE ON depreciation_run DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION depreciation_run_check();

-- The journal's side: an entry naming a run is that run's entry, and agrees with it whenever it is inserted or changes state (a void
-- of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_depreciation_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.depreciation_run x
                  WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.document_id AND x.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a depreciation run is that run''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.depreciation_run_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_depreciation_run_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'DEPRECIATION_RUN') EXECUTE FUNCTION journal_entry_depreciation_run_check();

-- 4 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION fixed_asset_depreciated_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF (NEW.status = 'ANULADO' OR NEW.class_id <> OLD.class_id OR NEW.rate_bp <> OLD.rate_bp
      OR NEW.start_month IS DISTINCT FROM OLD.start_month OR NEW.cost <> OLD.cost OR NEW.acquisition_date <> OLD.acquisition_date
      OR NEW.asset_account_id <> OLD.asset_account_id OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id
      OR NEW.opening_accumulated <> OLD.opening_accumulated OR NEW.depreciated_through IS DISTINCT FROM OLD.depreciated_through)
     AND EXISTS (SELECT 1 FROM public.depreciation_line l WHERE l.tenant_id = OLD.tenant_id AND l.asset_id = OLD.id AND l.live) THEN
    RAISE EXCEPTION 'fixed_asset %: an asset with a live depreciation keeps its figures and is not voided (BR-AST-006, BR-AST-013)',
      OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER fixed_asset_depreciated_tg
  BEFORE UPDATE ON fixed_asset FOR EACH ROW EXECUTE FUNCTION fixed_asset_depreciated_guard();

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------
ALTER TABLE depreciation_run ENABLE ROW LEVEL SECURITY;
ALTER TABLE depreciation_run FORCE ROW LEVEL SECURITY;
CREATE POLICY depreciation_run_isolation ON depreciation_run
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE depreciation_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE depreciation_line FORCE ROW LEVEL SECURITY;
CREATE POLICY depreciation_line_isolation ON depreciation_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON depreciation_run, depreciation_line TO bba_app;
GRANT INSERT (id, tenant_id, year, month, entry_id, asset_count, total, created_at, created_by, updated_at, updated_by)
  ON depreciation_run TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON depreciation_run TO bba_app;
GRANT INSERT (tenant_id, run_id, asset_id, year, month, amount, expense_account_id, accumulated_account_id, branch_id, cost_center_id,
  business_line_id, created_at, created_by) ON depreciation_line TO bba_app;
GRANT UPDATE (live) ON depreciation_line TO bba_app;
GRANT EXECUTE ON FUNCTION depreciation_run_entry_agrees(uuid, uuid) TO bba_app;

-- Writers: no savepoint between a run's insert and its lines' (a row written in a subtransaction carries the subtransaction's xid, so
-- the line guard's xmin test would refuse it).
--
-- Volume (not measured by a plan test; db-reviewer 2026-12-08, finding 4): a company holds a few thousand assets at most
-- (UseCase-AST.md, "Volume") and two open months as a rule. The waiting query (assets.ast.DepreciationQueue) reads the tenant's
-- ACTIVO assets and, per asset, its live lines through depreciation_line_live_uq (an index-only probe by tenant and asset, `amount`
-- included); UC-AST-008 runs it once per open month. A company past about 5 000 assets, or with many open months, measures it and
-- computes the live sum once per asset (LEFT JOIN LATERAL).
