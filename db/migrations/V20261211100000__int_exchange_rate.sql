-- The company's exchange rates. Owning module: ledger (the exchange-rate lookup, backend/CLAUDE.md "Modules"); the use cases are
-- INT's, which is why the slug carries their prefix. Implements: UC-INT-009, UC-INT-010 (slice 16a, gap G-27); BR-INT-003 (Banguat's
-- reference rate of a date, at most one per currency and date, written once; a MANUAL rate names its documented source).
--
-- One row per currency and date. The rate is quetzales per unit of the currency, numeric(18,6) as ADR-0005 and db/CLAUDE.md say
-- (the slice's list wrote integer millionths; the repository's type wins, with the same precision). numeric(18,6) rounds a value
-- of more places on its way in, so the application refuses one before it gets here (UC-INT-010 E2); the checks below bound what
-- the type cannot. Only USD for now (c-102 a: USD only for foreign purchases and imports).
--
-- Written once: the application role may SELECT and INSERT, never UPDATE or DELETE, so version stays 1 and updated_* equal
-- created_* (the standard columns are kept so the row reads as every resource does). Nothing references a rate yet; the documents
-- of slices 16b and 16c copy the rate they use (c-47 b), so no foreign key to this table is planned. The date is no later than
-- today in Guatemala: the application's check, from its clock (backend/CLAUDE.md, "Time").

CREATE TABLE exchange_rate (
  id           uuid          PRIMARY KEY,
  tenant_id    uuid          NOT NULL REFERENCES tenant (id),
  currency     text          NOT NULL CONSTRAINT exchange_rate_currency_ck CHECK (currency = 'USD'),
  rate_date    date          NOT NULL CONSTRAINT exchange_rate_date_ck CHECK (rate_date >= DATE '2000-01-01'),
  rate         numeric(18,6) NOT NULL CONSTRAINT exchange_rate_rate_ck CHECK (rate > 0 AND rate < 1000),
  source       text          NOT NULL CONSTRAINT exchange_rate_source_ck CHECK (source IN ('BANGUAT', 'MANUAL')),
  source_note  text          CONSTRAINT exchange_rate_source_note_ck
                               CHECK (source_note IS NULL
                                      OR (btrim(source_note) = source_note AND char_length(source_note) BETWEEN 1 AND 500
                                          AND source_note !~ '[\x01-\x1f\x7f-\x9f]')),
  created_at   timestamptz   NOT NULL DEFAULT now(),
  created_by   uuid,
  updated_at   timestamptz   NOT NULL DEFAULT now(),
  updated_by   uuid,
  version      bigint        NOT NULL DEFAULT 1,
  -- BR-INT-003: a manual rate names where it was taken from.
  CONSTRAINT exchange_rate_manual_note_ck CHECK (source <> 'MANUAL' OR source_note IS NOT NULL),
  -- BR-INT-003: one rate per currency and date. Also the index of every read: UC-INT-009's filters and its order (rate_date
  -- descending, a backward scan), and ledger.api.ExchangeRates.on (the last rate on or before a date: one backward step).
  CONSTRAINT exchange_rate_date_uq UNIQUE (tenant_id, currency, rate_date)
);

ALTER TABLE exchange_rate ENABLE ROW LEVEL SECURITY;
ALTER TABLE exchange_rate FORCE ROW LEVEL SECURITY;
CREATE POLICY exchange_rate_isolation ON exchange_rate
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INT-010 inserts; UC-INT-009 and the lookup read. No UPDATE, no DELETE: a rate is never changed (BR-INT-003).
GRANT SELECT ON exchange_rate TO bba_app;
GRANT INSERT (id, tenant_id, currency, rate_date, rate, source, source_note, created_at, created_by, updated_at, updated_by)
  ON exchange_rate TO bba_app;

-- Volume: about 260 to 365 rows a company a year. EXPLAIN (ANALYZE, BUFFERS) on PostgreSQL 18, 50 companies with ten years
-- of daily rates each (182 600 rows), 2026-12-11: UC-INT-009's default page (no filter, LIMIT 51) is a bitmap scan of the
-- unique index on the company (3 632 rows) and a top-N heapsort, 78 buffers, 0.7 ms: bounded by the company's rates, at most
-- 366 a year and currency; with the currency and a range of six months, an index scan backward with an incremental sort on
-- the id, 4 buffers, 0.17 ms; the lookup of `ledger.api.ExchangeRates.on` (a date and the 7 days before, LIMIT 1), Index
-- Scan Backward using exchange_rate_date_uq, 4 buffers, 0.02 ms. No other index.
