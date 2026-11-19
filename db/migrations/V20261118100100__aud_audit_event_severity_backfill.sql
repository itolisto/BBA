-- Moves the interim `after.severity` of old audit events into the `severity` column. The migration before this one
-- (V20261118100000) meant to do it tenant by tenant, but its `SELECT id FROM tenant` runs as the owner under the forced
-- RLS of `tenant` with no tenant bound, so it saw no tenant and changed nothing (found 2026-11-18 on the local stack).
--
-- A migration that must reach every tenant's rows cannot list the tenants: every tenant table is under forced RLS.
-- So this one lifts FORCE on `audit_event` for its own statement and puts it back before it ends. Flyway runs the
-- migration in one transaction and ALTER TABLE is transactional: no other session ever sees the table without FORCE,
-- and a failure leaves it as it was. The application role is never affected: RLS still applies to it (ENABLE stays).

ALTER TABLE audit_event NO FORCE ROW LEVEL SECURITY;

UPDATE audit_event
   SET severity = after ->> 'severity',
       after = after - 'severity'
 WHERE after ? 'severity'
   AND after ->> 'severity' IN ('INFO', 'WARNING', 'CRITICAL');

ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;
