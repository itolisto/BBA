#!/bin/sh
# Creates the two database roles and hands the database to the owner role (ADR-0004, ADR-0007).
#
#   bba_owner  owns the schema and runs the migrations. Never used by the application.
#   bba_app    the application's role: not the owner, no BYPASSRLS, so RLS always applies to it.
#
# One definition for every place that needs it: the local stack (docker-compose.yml mounts this file into
# /docker-entrypoint-initdb.d) and the backend tests (Testcontainers copies it to the same place). PostgreSQL runs
# it once, as the superuser, when it initialises an empty data directory; otherwise it is run by hand, once, as a
# managed service's master user (below), and never again against the same database. Passwords come from the container's environment (read by psql with \getenv, so
# they are not on a command line) and are never written in this repository's migrations.
#
# It also runs by hand, once, on a managed PostgreSQL (the AWS demo, infra/aws-demo, ADR-0022), as that service's
# master user, who is not a superuser. Two statements differ there and are guarded below by the connecting user's
# own rolsuper: the master is made a member of bba_owner (RDS does not do it when it creates the role), and the
# bba.allow_seeds setting is not stored (a managed service lets no one set it). That branch needs PostgreSQL 16 or later
# (GRANT ... WITH INHERIT, SET), and the master keeps its membership of bba_owner: it is not revoked, because an RDS
# master (rds_superuser) can grant itself that membership at any time anyway.
#
# BBA_ALLOW_SEEDS=on marks the database itself as one that may receive db/seeds (local and test only). Where the
# mark cannot be stored there is no mark, and db/seeds/000_guard.sql refuses seeds: the safe side.
set -eu

: "${BBA_OWNER_PASSWORD:?BBA_OWNER_PASSWORD is not set}"
: "${BBA_APP_PASSWORD:?BBA_APP_PASSWORD is not set}"
export BBA_ALLOW_SEEDS="${BBA_ALLOW_SEEDS:-off}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv owner_password BBA_OWNER_PASSWORD
\getenv app_password BBA_APP_PASSWORD
\getenv allow_seeds BBA_ALLOW_SEEDS

CREATE ROLE bba_owner LOGIN PASSWORD :'owner_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE bba_app LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

-- A superuser (the local stack, the tests) needs nothing more. A managed PostgreSQL has none: its master user must
-- be able to hand the database to bba_owner and to change bba_owner's default privileges, which it can only do as a
-- member of the role (RDS makes no such grant when the master creates the role).
SELECT NOT rolsuper AS needs_membership FROM pg_roles WHERE rolname = current_user \gset
\if :needs_membership
GRANT bba_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
\endif

ALTER DATABASE :"DBNAME" OWNER TO bba_owner;
ALTER SCHEMA public OWNER TO bba_owner;

REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO bba_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- A function the owner creates is not callable by everyone: each migration grants EXECUTE to whoever needs it.
-- This matters for the SECURITY DEFINER functions of sign-in (ADR-0004, amended 2026-11-12).
ALTER DEFAULT PRIVILEGES FOR ROLE bba_owner REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;

-- Limits for the application's connections (db/CLAUDE.md, "Queries"). Provisional values.
ALTER ROLE bba_app SET statement_timeout = '30s';
ALTER ROLE bba_app SET lock_timeout = '5s';
ALTER ROLE bba_app SET idle_in_transaction_session_timeout = '60s';

-- db/seeds refuse to run unless the database itself says it may be seeded (db/seeds/000_guard.sql). Setting a custom
-- parameter on a database takes a superuser: where there is none the setting is not stored, whatever its value.
\if :needs_membership
\echo 'not a superuser: bba.allow_seeds is not stored on this database, so db/seeds/000_guard.sql will refuse seeds'
\else
ALTER DATABASE :"DBNAME" SET bba.allow_seeds = :'allow_seeds';
\endif
SQL
