-- The chart of accounts of a tenant: the official 9-digit V41 nomenclature. Owning module: ledger (ledger.coa).
-- Implements: BR-COA-001 (codes, levels, parents), BR-COA-004 (control settings only on posting accounts),
-- BR-COA-005 (family is the first digit); UC-COA-001..004.
--
-- The catalogue itself (code, name, parent, role, status) is official: no use case edits it yet, so the
-- application role may read every column and update only the four control settings and the columns an update
-- touches. A tenant's chart comes from db/seeds until an onboarding use case exists.
--
-- level and family are computed from the code by the database, so they cannot drift from it.
-- code sorts in the "C" collation: plain byte order, where a code comes right before every code it prefixes,
-- which is the tree's pre-order (UC-COA-002, step 3).
-- The source_* columns keep the official record's own tipoFuente, centro, pagina and observacion. Their
-- meaning is not confirmed, so the API does not expose them (UseCase-COA.md, "Entities").

CREATE TABLE account (
  id                     uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  code                   text        COLLATE "C" NOT NULL,
  name                   text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 200),
  parent_id              uuid,
  level                  integer     NOT NULL GENERATED ALWAYS AS (
                           CASE length(code) WHEN 1 THEN 1 WHEN 2 THEN 2 WHEN 3 THEN 3 WHEN 5 THEN 4 WHEN 7 THEN 5 WHEN 9 THEN 6 END
                         ) STORED,
  family                 text        NOT NULL GENERATED ALWAYS AS (
                           CASE left(code, 1)
                             WHEN '1' THEN 'ASSET' WHEN '2' THEN 'LIABILITY' WHEN '3' THEN 'EQUITY'
                             WHEN '4' THEN 'INCOME' WHEN '5' THEN 'COST' WHEN '6' THEN 'EXPENSE'
                           END
                         ) STORED,
  role                   text        NOT NULL CHECK (role IN ('GROUP', 'POSTING')),
  status                 text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
  currency               text        NOT NULL DEFAULT 'GTQ' CHECK (currency = 'GTQ'),
  budgetable             boolean     NOT NULL DEFAULT false,
  require_cost_center    boolean     NOT NULL DEFAULT false,
  require_business_line  boolean     NOT NULL DEFAULT false,
  require_project        boolean     NOT NULL DEFAULT false,
  source_type            text,
  source_cost_center     text,
  source_page            integer,
  source_note            text,
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid,
  version                bigint      NOT NULL DEFAULT 1,
  -- BR-COA-001: digits only, six families, length 1, 2, 3, 5, 7 or 9.
  CONSTRAINT account_code_ck CHECK (code ~ '^[1-6][0-9]*$' AND length(code) IN (1, 2, 3, 5, 7, 9)),
  -- Serves the list: one tenant's accounts in code order, read as an index scan (UC-COA-002). The family
  -- filter and the family counts (UC-COA-001) are a filter and an aggregate over that one tenant's rows,
  -- about 364, not an index range. Plans: at the end of this file.
  CONSTRAINT account_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT account_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT account_parent_fk FOREIGN KEY (tenant_id, parent_id) REFERENCES account (tenant_id, id),
  -- Only the six one-digit roots have no parent.
  CONSTRAINT account_root_ck CHECK ((parent_id IS NULL) = (length(code) = 1)),
  -- BR-COA-004, as a last line behind the backend's own check (COA_ACCOUNT_NOT_POSTING).
  CONSTRAINT account_settings_ck CHECK (
    role = 'POSTING' OR NOT (budgetable OR require_cost_center OR require_business_line OR require_project)
  )
);

-- Foreign-key index.
CREATE INDEX account_parent_idx ON account (tenant_id, parent_id);

ALTER TABLE account ENABLE ROW LEVEL SECURITY;
ALTER TABLE account FORCE ROW LEVEL SECURITY;

CREATE POLICY account_isolation ON account
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON account TO bba_app;
GRANT UPDATE (budgetable, require_cost_center, require_business_line, require_project, updated_at, updated_by, version)
  ON account TO bba_app;

-- Plans (db/CLAUDE.md, "Indexes"), EXPLAIN (ANALYZE, BUFFERS) as bba_app with the tenant bound, 2026-11-13.
--
-- 1. Demo data: 2 tenants, 728 rows, 17 pages.
--    List, one page of 200 (`WHERE tenant_id = $1 ORDER BY code, id LIMIT 201`):
--      Limit -> Incremental Sort (Presorted Key: code) -> Index Scan using account_tenant_code_uq
--      Index Cond: (tenant_id = $1); 202 rows read for 201 returned.
--    Family filter (`AND family IN ('ASSET')`) and the family counts (`GROUP BY family`):
--      Seq Scan with a Filter (the whole table is 17 pages), then Sort or HashAggregate.
--
-- 2. Synthetic volume, by db-reviewer: 200 tenants, about 118,000 rows (more than the 100 tenants projected
--    for the first two years, ADR-0004).
--      List: the same plan as above, 52 rows read for a page of 50, about 0.05 ms.
--      Family filter: Index Scan on the tenant plus a Filter on family, about 0.1 ms.
--      Family counts: the tenant's rows through an index, HashAggregate, about 0.13 ms.
--
-- So the unique (tenant_id, code) index is what the list needs, and no index on family is justified: the
-- filter and the counts never read more than one tenant's rows, about 364. Decide again when a use case lets
-- a tenant grow its chart (UseCase-COA.md, "Counts").
