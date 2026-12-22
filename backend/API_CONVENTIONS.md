# API conventions

The wire contract shared by every endpoint, read by the backend and by the web. Decision record: ADR-0009. Error codes: `ERROR_CODES.md`. Coding rules behind it (exception handler, SQL mapping, sort rule): `CLAUDE.md`. A use case's `API Endpoint` section states only what differs from this file.

Status: accepted with ADR-0009 (ids and the OpenAPI approach on 2026-11-04, everything else on 2026-11-11).

## 1. Basics

- Base path `/api/v1`, JSON (`application/json`, UTF-8), field names `camelCase`.
- A single resource is returned bare, with no envelope. A collection uses the list shape in section 5.
- Every field is always present: `null` when empty, never omitted.
- Clients ignore unknown fields. An unknown enum value is shown as its raw code and never crashes the screen.
- The tenant comes from the session cookie only (ADR-0004, ADR-0006). No endpoint takes a tenant id, with two exceptions: sign-in, where a person with several companies names the one to enter (UC-AUTH-001, BR-AUTH-014), and the switch of company (UC-AUTH-020), which accepts only one of the signed-in person's own active companies and asks for the password again.

## 2. Types

| Kind | Wire format |
|---|---|
| Id | UUIDv7 string, also the primary key. A business number (`BR-NUM`) is a separate field, never the id. |
| Money | Integer cents (ADR-0005) plus an ISO 4217 `currency` on documents. |
| Quantity | Integer thousandths. |
| Exchange rate | Decimal **string** (`"7.812345"`, `numeric(18,6)`), never a JSON number. |
| Date | `YYYY-MM-DD`. |
| Timestamp | RFC 3339 UTC (`2026-11-04T15:30:00Z`). |
| Enum / state | `UPPER_SNAKE` code, never a label. |
| Reference | Flat id (`supplierId`). A read model may embed a summary `{ id, code, name }`. |

## 3. Standard resource fields

Every persisted resource carries `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy`. `version` is the optimistic-concurrency counter (section 7).

## 4. Methods

| Operation | Request | Success |
|---|---|---|
| Create | `POST /{resources}` | `201`, `Location`, body |
| Read | `GET /{resources}/{id}` | `200`, body, `ETag` |
| Edit | `PATCH /{resources}/{id}` (JSON merge patch), only while the state allows editing (for example a draft) | `200`, body |
| State change | `POST /{resources}/{id}/{action}` (`submit`, `review`, `approve`, `post`, `void`, ...) | `200`, body |
| Delete | `DELETE /{resources}/{id}`, drafts only | `204` |

- A state change is an action, never a `PATCH` of `status`. Each action maps to one permission (`PERMISSIONS.md`).
- A write body that carries a field the endpoint does not accept (unknown, or not editable there) is refused with `VALIDATION_FAILED` and the field code `UNKNOWN_FIELD`; it is never ignored silently.
- Posted or approved documents are voided, never deleted.

## 5. Lists

```json
{ "items": [ ... ], "page": { "size": 50, "hasNext": true, "nextCursor": "...", "total": 1234 } }
```

- Each list use case declares its mode:
  - **offset:** `page` (1-based) and `size`, for bounded, human-paged screens.
  - **cursor:** opaque `cursor` and `size`, for unbounded tables (journal lines, kardex, audit log). The cursor is bound to the sort and filters it was issued for; a mismatch answers `CURSOR_INVALID`.
- `size` defaults to 50 and is at most 200 (`PAGE_SIZE_INVALID` above that).
- `hasNext` is always present (fetch `size + 1`). `nextCursor` only in cursor mode. `total` only where the use case's `**Counts:**` line allows it (`CLAUDE.md`, "Counts: stored counters over COUNT(*)").
- `sort=field,-field`: a leading `-` is descending. The endpoint whitelist and default sort are in its use case; an unknown field answers `SORT_FIELD_INVALID`. The last key is always the unique id (`CLAUDE.md`, "Lists always have a sort").

## 6. Filters

- Query parameters named after the field. Each list whitelists its filters; an unknown parameter answers `QUERY_PARAM_INVALID`.
- Repeating a parameter means OR (`status=DRAFT&status=POSTED`). Different parameters combine with AND.
- Ranges are `fieldFrom` and `fieldTo`, both inclusive (`dateFrom=2026-01-01&dateTo=2026-01-31`).
- Free text is `q`. What it searches is stated in the use case.

## 7. Optimistic concurrency

- `GET` returns `ETag: "<version>"`.
- Every `PATCH`, `DELETE` and action requires `If-Match: "<version>"`. A stale version answers `412 VERSION_CONFLICT`; a missing header answers `428 VERSION_REQUIRED`.
- The version changes in the same transaction as the row, with an atomic conditional `UPDATE ... WHERE id = :id AND version = :version` (`db/CLAUDE.md`, "Queries").
- A sub-record saved under its parent's `If-Match` without moving the parent's version (one employee's deductions or ISR entry of a payroll run, UC-PRL-088, UC-PRL-089) carries its own expected version in the body (`expectedRowVersion`, required, 0 when it does not exist yet; answers give `rowVersion`); any other stored version answers `412 VERSION_CONFLICT`.

## 8. Idempotency

- Header `Idempotency-Key: <uuid>`.
- **Required** on creates and on actions with external or irreversible effects (FEL certification, payments, batch billing, bank posting). Accepted on any other `POST`. Missing where required answers `400 VALIDATION_FAILED` with the header named in `fieldErrors`.
- Stored per tenant, user and key for 24 h with a hash of the request, then purged by a nightly job. A retry more than 24 h later is a new request: it runs again (accepted 2026-11-18; the web keeps a key only while its form is open).
- Same key and same request: the original response is replayed, with the same status and body. Same key and a different request: `422 IDEMPOTENCY_KEY_REUSED`. The first request still running: `409 IDEMPOTENCY_IN_PROGRESS`.
- The web sends one key per user intention and reuses it on a retry.
- A request that carries a password never uses the store, even when it creates something: the stored hash would derive from the password. The header is ignored there and a repeat is a new request (`POST /me/password`, UC-AUTH-013; `POST /auth/co-signatures`, UC-AUTH-015).

## 9. Async jobs

A use case that can exceed a request (batch billing, large exports, reports) answers `202` with `Location: /api/v1/jobs/{id}`. A bounded import whose file the web reads and sends as rows, with a row cap and a request byte cap, answers in the request: a bank statement (UC-TRE-009) and a file of received DTEs (UC-INT-002).

```json
{ "id": "...", "type": "BATCH_BILLING", "status": "RUNNING",
  "progress": { "done": 40, "total": 200 }, "result": null, "error": null }
```

- `status` is `QUEUED`, `RUNNING`, `SUCCEEDED` or `FAILED`. `error` is `{ "code", "params" }` and follows the error rules of section 11.
- The client polls `GET /api/v1/jobs/{id}`. A job belongs to its tenant and creator; any other id is `404`.
- The use case says whether it is synchronous or asynchronous.

## 10. Files

- **Upload:** the client asks the API for a presigned `PUT` (type and size declared up front), uploads to S3, then confirms. The confirm call validates type and size and attaches the file. One ask may carry several parts (a photo and its thumbnail) under one `uploadId`, each with its own `url` and the `headers` the `PUT` must send; the confirm names the `uploadId` and attaches every part or none. The server reads each object's size and first bytes back from the store; the declared type is never trusted. Mechanism: ADR-0019.
- **Download:** a short-lived presigned `GET`, issued after the permission check, answered as `{ url, expiresAt }` (or a field per rendition beside one `expiresAt`); read the owner again for a fresh one.
- **Exports:** an async job whose `result` carries the download reference. A bounded export may instead answer in the request: the report's own `GET` with `Accept: text/csv` (format, size limit and audit event in `usecase/UseCase-FIN.md`, "Common to every report").
- Object keys carry the tenant (ADR-0004) and are made by the server; a client never sends one. Errors: `FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED`, `FILE_UPLOAD_NOT_FOUND`, `FILE_NOT_UPLOADED`.

## 11. Errors

```json
{ "code": "JRN_ENTRY_UNBALANCED", "params": { "debit": 1000, "credit": 900 },
  "fieldErrors": [ { "field": "lines[2].accountId", "code": "REFERENCE_NOT_FOUND", "params": {} } ],
  "traceId": "..." }
```

- No `message` field. `params` carries machine values only (numbers, ids, enum codes, ISO dates), never formatted text or currency strings. Business-rule codes name their rule in `ERROR_CODES.md`.
- HTTP status carries the class, the code carries the reason.
- `fieldErrors[].field` is a path (`lines[2].accountId`). Generic field codes (registry: `ERROR_CODES.md`, "Field error codes"): `REQUIRED`, `INVALID_FORMAT`, `TOO_SHORT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`. Their `params` are `min`, `max`, `allowed`.
- A `500` is `INTERNAL_ERROR` with a `traceId` and nothing else.

## 12. Cross-cutting

- **Tracing:** a W3C `traceparent` request header is accepted. Every response carries `X-Trace-Id`, equal to the body's `traceId` on errors.
- **Rate limiting:** by identity and by IP. Over the limit answers `429 RATE_LIMITED` with `Retry-After`.
- **Versioning:** changes within `v1` are additive (new optional fields, new endpoints). A breaking change is `v2`, with `Deprecation` and `Sunset` headers on `v1`.
- **Methods and media:** `405 METHOD_NOT_ALLOWED`, `413 PAYLOAD_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE`, `400 MALFORMED_REQUEST` for unparseable JSON. A JSON body over 1 MB is `413` before it is read (file uploads get their own limit). A text field or text query parameter holding a control character other than tab, line feed and carriage return is `INVALID_FORMAT` (`QUERY_PARAM_INVALID` for a parameter).
- **Busy:** `503 SERVICE_UNAVAILABLE` when a request gave up waiting. After a lock wait or a deadlock it carries `Retry-After: 1` (the work was rolled back whole, try again); after a statement ran out of time it carries none (the same request would run out again: narrow it).
- **Caching:** authenticated responses are `Cache-Control: no-store`.

## 13. OpenAPI

- Code-first: springdoc generates the spec from the Kotlin controllers.
- A committed snapshot, `backend/openapi.json`, is the contract. The web generates its typed Angular client from it; nobody hand-writes a client for an endpoint.
- CI fails when the snapshot differs from the build, and when the endpoints differ from the use cases (to be hosted in `scripts/contract-check.py`, `docs/harness.md`).
- Until code exists, the use case's `API Endpoint` section is the design contract.
