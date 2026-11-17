-- Seeds never run in production (db/CLAUDE.md, ADR-0011). The database itself must say it may be seeded:
-- db/bootstrap stores bba.allow_seeds = on in the database's own settings when it is created with
-- BBA_ALLOW_SEEDS=on, which only the local stack does. The check reads that stored setting, not the session's
-- value, so a caller cannot switch it on. Every seed file includes this one first (\ir), so running a single
-- file with psql -f is guarded too.
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_db_role_setting s
    JOIN pg_database d ON d.oid = s.setdatabase
    WHERE d.datname = current_database()
      AND s.setrole = 0
      AND 'bba.allow_seeds=on' = ANY (s.setconfig)
  ) THEN
    RAISE EXCEPTION 'seeds are for local databases only: database % is not marked bba.allow_seeds = on', current_database();
  END IF;
END
$$;
