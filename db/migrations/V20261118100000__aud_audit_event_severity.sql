-- The severity of an audit event in its own column (ADR-0010, amended 2026-11-18; BR-AUD-002): INFO by default,
-- WARNING for the prototype's ALERTA events, CRITICAL for its CRITICO ones (closing and reopening a period so far).
-- It replaces the interim `after.severity` key that UC-PER-003 and UC-PER-004 wrote. No index yet: UC-AUD, the read
-- side, will name the query that needs one.

ALTER TABLE audit_event
  ADD COLUMN severity text NOT NULL DEFAULT 'INFO' CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL'));

-- Events written before this migration carried the severity inside `after`. RLS is forced on the table even for the
-- owner, so each tenant is bound in turn; the key is then removed from `after`, which held it only as a stand-in.
DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM tenant ORDER BY id LOOP
    PERFORM set_config('app.tenant_id', t::text, true);
    UPDATE audit_event
       SET severity = after ->> 'severity',
           after = after - 'severity'
     WHERE tenant_id = t
       AND after ? 'severity'
       AND after ->> 'severity' IN ('INFO', 'WARNING', 'CRITICAL');
  END LOOP;
  PERFORM set_config('app.tenant_id', '', true);
END
$$;
