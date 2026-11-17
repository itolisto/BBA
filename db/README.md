# db

PostgreSQL schema, migrations and seeds for BBA CORE. Rules: `CLAUDE.md`.

| Path | What |
|---|---|
| `bootstrap/` | Creates the two roles, `bba_owner` (runs migrations) and `bba_app` (the application; RLS always applies to it). Run once by PostgreSQL when a new data directory is initialised |
| `migrations/` | Flyway SQL migrations, forward-only (ADR-0007) |
| `seeds/` | Demo data for local and test databases. Never production |
| `COUNTERS.md` | Register of stored counters |

## Local database

From the repository root (`docker-compose.yml`, PostgreSQL 18 on `127.0.0.1:54320`):

```sh
docker compose up -d                # PostgreSQL and Redis
docker compose run --rm migrate     # apply migrations as bba_owner
docker compose run --rm seed        # load seeds (idempotent): tenants, profiles, users, chart of accounts
docker compose down -v              # stop and delete the local data
```

The demo users and their password are in `seeds/README.md`.

A restore or bulk load that fires triggers must bind the tenant for each row's statement (`db/CLAUDE.md`, "Tenancy and data types"): the trigger that keeps the sign-in company list in step refuses an unbound write. The alternative is to load with triggers disabled and then rebuild `auth_membership` tenant by tenant.

Migrations are forward-only: once one has been applied anywhere, it is never edited. While a migration is still uncommitted and you change it, recreate the local database (`docker compose down -v`, then the three commands above).

The backend tests do not use this database: they start their own container from `bootstrap/` and `migrations/`, and load the chart from `seeds/data/`.
