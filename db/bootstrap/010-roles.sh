#!/bin/sh
# Creates the two database roles and hands the database to the owner role (ADR-0004, ADR-0007).
#
#   bba_owner  owns the schema and runs the migrations. Never used by the application.
#   bba_app    the application's role: not the owner, no BYPASSRLS, so RLS always applies to it.
#
# One definition for every place that needs it: the local stack (docker-compose.yml mounts this file into
# /docker-entrypoint-initdb.d) and the backend tests (Testcontainers copies it to the same place). PostgreSQL runs
# it once, as the superuser, when it initialises an empty data directory; it is not meant to be run again or
# against an existing cluster. Passwords come from the container's environment (read by psql with \getenv, so
# they are not on a command line) and are never written in this repository's migrations.
#
# BBA_ALLOW_SEEDS=on marks the database itself as one that may receive db/seeds (local and test only).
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

-- db/seeds refuse to run unless the database itself says it may be seeded (db/seeds/000_guard.sql).
ALTER DATABASE :"DBNAME" SET bba.allow_seeds = :'allow_seeds';
SQL
