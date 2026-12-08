# db

PostgreSQL schema, migrations and seeds for BBA CORE. Rules: `CLAUDE.md`.

| Path | What |
|---|---|
| `bootstrap/` | Creates the two roles, `bba_owner` (runs migrations) and `bba_app` (the application; RLS always applies to it). Run once by PostgreSQL when a new data directory is initialised, or by hand once as a managed service's non-superuser master (no seed mark is stored then; the AWS demo, ADR-0022) |
| `migrations/` | Flyway SQL migrations, forward-only (ADR-0007) |
| `seeds/` | Demo data for local and test databases. Never production |
| `COUNTERS.md` | Register of stored counters |
| `VERSION` | The database's release number, the same as the web's (`web/package.json`) and the backend's (`backend/build.gradle.kts`); raised with them. Raised with them by `scripts/version.py` after each merge into main (ADR-0025). The schema itself is identified by the latest applied migration in Flyway's history |

## Local database

From the repository root (`docker-compose.yml`, PostgreSQL 18 on `127.0.0.1:54320`):

```sh
docker compose up -d                  # PostgreSQL, Redis, Mailpit, the file store, then the migrations as bba_owner (no seeds)
docker compose --profile seed up -d   # the same, then the seeds (idempotent): tenants, profiles, users, chart of accounts...
docker compose down -v                # stop and delete the local data
```

The migrations run on every `up`: the one-shot `migrate` container (Flyway) starts again each time and applies what is pending, which is nothing when the database is current. The seeds run only with `--profile seed`, and only after `migrate` succeeded.

`up -d` returns while the migrations or the seeds are still running, and it answers 0 even when a migration fails. Before starting the API, or in a script, wait for the one-shot job and get its exit code:

```sh
docker compose up -d && docker compose wait migrate                 # without seeds
docker compose --profile seed up -d && docker compose wait seed     # with seeds (up answers 1 if migrate failed)
docker compose logs migrate                                         # what Flyway did, or why it failed
```

`--wait` does not help here: it counts a one-shot container as ready as soon as it starts.

The demo users and their password are in `seeds/README.md`.

### Up to a given migration

`BBA_MIGRATE_TARGET` stops the migrations at a version: the file's number without the `V`, for example `20261113100000`, the first one (the initial schema). The default is `latest`. Migrations are forward-only (ADR-0007: no undo, `clean` disabled), so a lower target on a database that is already further along does nothing, and going back needs a new volume. Test them on a throwaway copy of the stack, not on the development data:

```sh
export BBA_PG_PORT=54340 BBA_REDIS_PORT=63800 BBA_MAILPIT_SMTP_PORT=10270 BBA_MAILPIT_UI_PORT=18045 BBA_S3_PORT=19020
BBA_MIGRATE_TARGET=20261113100000 docker compose -p bba-migtest up -d && docker compose -p bba-migtest wait migrate  # initial schema
BBA_MIGRATE_TARGET=<version>      docker compose -p bba-migtest up -d && docker compose -p bba-migtest wait migrate  # forward to a version
docker compose -p bba-migtest up -d && docker compose -p bba-migtest wait migrate                                    # forward to the latest
docker compose -p bba-migtest down -v                                                                                 # delete the copy (its own volume only)
```

The copy listens on `127.0.0.1:54340`. A database stopped short of the latest migration cannot be seeded (the seeds fail on the first missing table) and the API refuses to start on it (Hibernate validates the schema). Seeds are never undone: `up` without `--profile seed` means an unseeded database only on a new volume. The automated tests of a migration do not use this route: they migrate a scratch database of their container up to a version (`db/CLAUDE.md`, "Migrations" and "Tenancy and data types").

A restore or bulk load that fires triggers must bind the tenant for each row's statement (`db/CLAUDE.md`, "Tenancy and data types"): the trigger that keeps the sign-in company list in step refuses an unbound write. The alternative is to load with triggers disabled and then rebuild `auth_membership` tenant by tenant.

Migrations are forward-only: once one has been applied anywhere, it is never edited. While a migration is still uncommitted and you change it, recreate the local database (`docker compose down -v`, then `docker compose --profile seed up -d`). Until you do, every `up` fails in `migrate`: Flyway finds the applied file's checksum changed (PostgreSQL itself stays up).

The backend tests do not use this database: they start their own container from `bootstrap/` and `migrations/`, and load the chart from `seeds/data/`.
