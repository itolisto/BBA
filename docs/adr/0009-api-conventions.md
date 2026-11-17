# ADR-0009: API conventions

- **Status:** Accepted (2026-11-11)
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores

## Context
The error envelope, the sort rule and `hasNext` were written in `backend/CLAUDE.md`, and `docs/architecture/arquitectura-tecnica.md` §3.4 promises OpenAPI 3, idempotency keys, mandatory pagination and rate limiting. Nothing fixed the rest of the wire contract: id format, JSON types, pagination shape, filters, write semantics, concurrency, idempotency, async jobs, files. Without it every use case would invent its own, and the Angular client could not be generic.

## Options considered
1. Leave each use case to define its own contract: fastest now, inconsistent endpoints, a hand-written client per screen.
2. One shared contract file plus a generated client: more up-front design, one place to change.
3. Contract-first OpenAPI YAML written by hand: a real artifact now, but every endpoint is written twice (use case and YAML) while the design is still moving.

## Decision
Option 2. The contract is `backend/API_CONVENTIONS.md`; error codes stay in `backend/ERROR_CODES.md`.

Decided by the user (2026-11-04):
- Resource ids are **UUIDv7**, also the primary key. They cannot be enumerated, the client may generate one, and they stay index-friendly.
- OpenAPI is **code-first**: springdoc generates the spec, a committed snapshot (`backend/openapi.json`) is the contract, and the web generates its typed client from it. The use case's `API Endpoint` section is the design contract until code exists.

Accepted by the user on 2026-11-11, as written in the same file: list shapes (offset and cursor), filter syntax, optimistic concurrency with `ETag` and `If-Match`, `Idempotency-Key`, async jobs, presigned file transfer, the validation vocabulary, tracing, rate limiting and versioning.

## Consequences
- `backend/CLAUDE.md` keeps only the coding rules and links to `API_CONVENTIONS.md`; the envelope and the sort wire details live there once.
- `backend/ERROR_CODES.md` gains the generic codes and the field error codes.
- `backend/usecase/README.md` and the `write-usecase` skill require each `API Endpoint` section to state the pagination mode, filters, `If-Match`, idempotency and sync or async, plus the matching test cases.
- `db/CLAUDE.md` gains UUIDv7 keys, the standard audit columns, `version` and an idempotency table. `web/CLAUDE.md` gains the generated client and the interceptors.
- `docs/architecture/arquitectura-tecnica.md` §3.4 (Spanish) is revised in the same change.
- The snapshot stays one file, `backend/openapi.json` (user, 2026-11-11). How it is regenerated and kept free of hand merges: ADR-0013, "Shared files".
- Contradiction to check once code exists: PostgreSQL has a native `uuidv7()` only from version 18; earlier versions generate the id in the application.
