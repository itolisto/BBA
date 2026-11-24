-- Customers' NITs without leading zeros. Owning module: partners. Implements: BR-CLI-002 as revised by the user on 2026-11-24
-- ("NITs are compared and stored without leading zeros"); UC-CLI-003, UC-CLI-004 (the application strips them from a body since
-- the same change). Never an edit of cli_customer (V20261124120100). The same steps as sup_nit_leading_zeros, for customers.
--
-- 1. A pre-check stops the migration, with a message naming the company and the customer codes, when the stored NITs cannot be
--    normalised: two customers of one company whose NITs differ only by leading zeros (they would break customer_nit_uq), or a NIT
--    that has a valid shape only with its zeros (`05`, `00K`). A person then decides which customer keeps the NIT and fixes the
--    rows by hand before the migration runs again; it never picks one. One run names every such row (the HINT says how to
--    correct one under review). The consumer final's `CF` is left alone.
-- 2. The stored NITs lose their leading zeros. customer is under forced RLS, so the owner sees no row with no tenant bound: FORCE is
--    lifted for these statements and restored in this transaction (db/CLAUDE.md, "Tenancy"); the ALTER's lock keeps every other
--    session off the table until the commit. customer_guard_tg is disabled for the one UPDATE: it reads approval_round, which
--    stays under forced RLS, and it refuses a change of a customer under review by a person its round does not record, while this
--    change is a data fix of the NIT's form, not a person's change. No row it touches is the consumer final (its NIT is `CF`).
--    The version goes up by one, so a screen that read the old NIT answers VERSION_CONFLICT rather than writing it back;
--    updated_at and updated_by stay as they are, and no audit event or EDIT step is written: a deliberate, non-audited data fix of the NIT's form (leading zeros were
--    never significant), so the audit trail keeps the zero-padded NIT of the last event and this migration is the record of the
--    change (db-reviewer 2026-11-24, MINOR-2).
-- 3. customer_nit_ck refuses a leading zero from now on: 2 to 13 characters, digits with an optional final K, the first not 0; or
--    `CF` (customer_final_consumer_nit_ck keeps it the consumer final's alone).

ALTER TABLE customer NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
  clashes text;
  malformed text;
BEGIN
  -- Both kinds are collected first, so one run reports every row to fix (db-reviewer 2026-11-24, MINOR-3).
  SELECT string_agg(format('company %s: %s (NIT %s)', tenant_id, code, nit), '; ' ORDER BY tenant_id, code)
    INTO malformed
    FROM public.customer
   WHERE nit <> 'CF' AND ltrim(nit, '0') !~ '^[1-9][0-9]{0,11}[0-9K]$';
  SELECT string_agg(format('company %s: %s share NIT %s', tenant_id, codes, nit), '; ' ORDER BY tenant_id, nit)
    INTO clashes
    FROM (SELECT tenant_id, ltrim(nit, '0') AS nit, string_agg(code || ' (' || nit || ')', ', ' ORDER BY code) AS codes
            FROM public.customer
           WHERE nit <> 'CF' AND ltrim(nit, '0') ~ '^[1-9][0-9]{0,11}[0-9K]$'
           GROUP BY tenant_id, ltrim(nit, '0')
          HAVING count(*) > 1) AS shared;
  IF clashes IS NOT NULL OR malformed IS NOT NULL THEN
    RAISE EXCEPTION 'cli_nit_leading_zeros: customer NITs to correct by hand before this migration runs. Differ only by leading zeros: %. Not a NIT without its leading zeros: %',
      coalesce(clashes, 'none'), coalesce(malformed, 'none')
      USING HINT = 'As the owner, per company: SELECT set_config(''app.tenant_id'', ''<company>'', true); a customer under review also '
                   'needs the change recorded in its round (an EDIT step by the person in updated_by, BR-APR-002), or its guard '
                   'disabled for that statement as this migration does. Decide which customer keeps a shared NIT; never merge them here.';
  END IF;
END
$$;

ALTER TABLE customer DISABLE TRIGGER customer_guard_tg;
UPDATE customer SET nit = ltrim(nit, '0'), version = version + 1 WHERE nit LIKE '0%';
ALTER TABLE customer ENABLE TRIGGER customer_guard_tg;

ALTER TABLE customer DROP CONSTRAINT customer_nit_ck;
ALTER TABLE customer ADD CONSTRAINT customer_nit_ck CHECK (nit ~ '^[1-9][0-9]{0,11}[0-9K]$' OR nit = 'CF');

ALTER TABLE customer FORCE ROW LEVEL SECURITY;
