-- The AWS demo's seed guard (ADR-0022). deploy.sh puts this file in the deploy bundle IN PLACE OF db/seeds/000_guard.sql;
-- the repository's own guard is untouched and still the one every local database and every test uses.
--
-- The repository's guard reads `bba.allow_seeds = on` stored in the database's own settings. A managed PostgreSQL (RDS) lets no
-- one store that setting, so the demo database carries a different mark: the comment 'bba-demo: seeds allowed' on the database,
-- which box-install.sh sets as the last step of the bootstrap (db/bootstrap/010-roles.sh) and only after it succeeded.
-- Unlike the repository's mark, the owner role that runs the seeds could set this one itself: that is accepted for this one
-- demo database, which never holds real data (ADR-0022).
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_database d
    WHERE d.datname = current_database()
      AND shobj_description(d.oid, 'pg_database') = 'bba-demo: seeds allowed'
  ) THEN
    RAISE EXCEPTION 'seeds are for the demo and local databases only: database % is not marked ''bba-demo: seeds allowed''', current_database();
  END IF;
END
$$;
