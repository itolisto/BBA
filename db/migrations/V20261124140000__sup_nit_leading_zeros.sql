-- Suppliers' NITs without leading zeros. Owning module: partners. Implements: BR-SUP-007 as revised by the user on 2026-11-24
-- ("NITs are compared and stored without leading zeros"); UC-SUP-003, UC-SUP-004 (the application strips them from a body since
-- the same change). Never an edit of sup_supplier (V20261121100100).
--
-- 1. A pre-check stops the migration, with a message naming the company and the supplier codes, when the stored NITs cannot be
--    normalised: two suppliers of one company whose NITs differ only by leading zeros (they would break supplier_nit_uq), or a NIT
--    that has a valid shape only with its zeros (`05`, `00K`). A person then decides which supplier keeps the NIT and fixes the
--    rows by hand before the migration runs again; it never picks one. One run names every such row (the HINT says how to
--    correct one under review).
-- 2. The stored NITs lose their leading zeros. supplier is under forced RLS, so the owner sees no row with no tenant bound: FORCE is
--    lifted for these statements and restored in this transaction (db/CLAUDE.md, "Tenancy"); the ALTER's lock keeps every other
--    session off the table until the commit. supplier_guard_tg is disabled for the one UPDATE (the jrn_* migrations do the same
--    for their guards): it reads approval_round, which stays under forced RLS, and it refuses a change of a supplier under review
--    by a person its round does not record, while this change is a data fix of the NIT's form, not a person's change. The version
--    goes up by one, so a screen that read the old NIT answers VERSION_CONFLICT rather than writing it back; updated_at and
--    updated_by stay as they are, and no audit event or EDIT step is written: a deliberate, non-audited data fix of the NIT's form
--    (leading zeros were never significant), so the audit trail keeps the zero-padded NIT of the last event and this migration is
--    the record of the change (db-reviewer 2026-11-24, MINOR-2).
-- 3. supplier_nit_ck refuses a leading zero from now on: 2 to 13 characters, digits with an optional final K, the first not 0.

ALTER TABLE supplier NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
  clashes text;
  malformed text;
BEGIN
  -- Both kinds are collected first, so one run reports every row to fix (db-reviewer 2026-11-24, MINOR-3).
  SELECT string_agg(format('company %s: %s (NIT %s)', tenant_id, code, nit), '; ' ORDER BY tenant_id, code)
    INTO malformed
    FROM public.supplier
   WHERE ltrim(nit, '0') !~ '^[1-9][0-9]{0,11}[0-9K]$';
  SELECT string_agg(format('company %s: %s share NIT %s', tenant_id, codes, nit), '; ' ORDER BY tenant_id, nit)
    INTO clashes
    FROM (SELECT tenant_id, ltrim(nit, '0') AS nit, string_agg(code || ' (' || nit || ')', ', ' ORDER BY code) AS codes
            FROM public.supplier
           WHERE ltrim(nit, '0') ~ '^[1-9][0-9]{0,11}[0-9K]$'
           GROUP BY tenant_id, ltrim(nit, '0')
          HAVING count(*) > 1) AS shared;
  IF clashes IS NOT NULL OR malformed IS NOT NULL THEN
    RAISE EXCEPTION 'sup_nit_leading_zeros: supplier NITs to correct by hand before this migration runs. Differ only by leading zeros: %. Not a NIT without its leading zeros: %',
      coalesce(clashes, 'none'), coalesce(malformed, 'none')
      USING HINT = 'As the owner, per company: SELECT set_config(''app.tenant_id'', ''<company>'', true); a supplier under review also '
                   'needs the change recorded in its round (an EDIT step by the person in updated_by, BR-APR-002), or its guard '
                   'disabled for that statement as this migration does. Decide which supplier keeps a shared NIT; never merge them here.';
  END IF;
END
$$;

ALTER TABLE supplier DISABLE TRIGGER supplier_guard_tg;
UPDATE supplier SET nit = ltrim(nit, '0'), version = version + 1 WHERE nit LIKE '0%';
ALTER TABLE supplier ENABLE TRIGGER supplier_guard_tg;

ALTER TABLE supplier DROP CONSTRAINT supplier_nit_ck;
ALTER TABLE supplier ADD CONSTRAINT supplier_nit_ck CHECK (nit ~ '^[1-9][0-9]{0,11}[0-9K]$');

ALTER TABLE supplier FORCE ROW LEVEL SECURITY;
