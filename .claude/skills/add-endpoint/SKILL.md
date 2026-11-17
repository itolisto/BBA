---
name: add-endpoint
description: Use when building the backend of a use case's endpoint in a Kotlin module: access annotation, permission and error codes, controller and service, list/If-Match/audit plumbing, OpenAPI snapshot, and api tests named by TC id. Also covers handing the endpoint to the web.
---

# Add an endpoint (backend)

The rules are in `backend/CLAUDE.md` ("Modules", "Writing an endpoint", "Lists always have a sort", "Errors are codes, not text") and the wire contract in `backend/API_CONVENTIONS.md`. This skill is the order of the steps. Worked examples: `ledger.coa` (`AccountController.kt`, `AccountService.kt`, `CoaCodes.kt`) for a resource, `auth` (`AuthController.kt`) for flows without a session.

## Before

1. The use case is written and approved, with its endpoint section and test cases (`write-usecase`). No endpoint without a use case.
2. The table exists (`add-entity`).

## Steps

1. **Codes.** Each new permission: a value in the module's `PermissionCode` enum (published by its `PermissionCatalog` bean) and a row in `backend/PERMISSIONS.md` under the module heading. Each new error code: a value in the module's `ErrorCode` enum and a row in `backend/ERROR_CODES.md` under the module heading, sorted. The registry tests in `app` fail on drift.
2. **Stub first when the web is waiting** (ADR-0013, "Hand-off between layers"): controller signature, request and response classes, access annotation, `@Tag(name = "<PREFIX>")`, `operationId`, summary starting with the `UC` id; regenerate `openapi.json`; this can land as its own small change.
3. **Controller** (`internal`): exactly one of `@RequiresPermission("<code>")`, `@AuthenticatedOnly`, `@PublicEndpoint`; the session as a `CurrentSession` parameter; the body as `JsonNode` read with `JsonBody` (unknown fields refused, absent vs `null` kept); lists through one `ListSpec` (whitelist, default sort ending in `id`, filters, `size + 1` rows, `ListResponse`); `IfMatch.parse` and an `ETag` on the answer for guarded writes.
4. **Service** (`internal`): a plain `@Transactional` method (read-only for a read): the request is already bound to its tenant; never set it. A flow without a session uses `TenantTransaction`. Queries still name the tenant. Failures throw `ApiException` with the module's code. Every write calls `AuditWriter.write` in the same transaction. Time comes from the injected `Clock`.
5. **Tests** in the module, extending `AbstractApiTest` with `TestClient`: one test per `api` test case, named `TC-XXX-NNN-NN <scenario>`, including tenant isolation, the default sort and an invalid sort field for a list, a stale `If-Match` for a guarded write, and the audit event for a write. Tests commit for real and create their own tenants.
6. **Snapshot:** `./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot`, then `./gradlew ktlintFormat`; commit `backend/openapi.json` with the code (never merge it by hand: regenerate).
7. **Use case status:** the module file's "Implementation Status" row becomes "Backend implemented" and the index row in `backend/usecase/README.md` follows; each rule the use case enforces names it in "Enforced by".
8. **Prove the tests can fail** for anything security-relevant (permission, tenant, version): break the code once, see the test fail, put it back.
9. **Gate:** `scripts/verify.sh` (it runs `./gradlew check` and `scripts/contract-check.py`, which fails when a `TC` id has no test or the endpoint differs from the use case).
10. **Web:** `npm run api:generate` in `web/` picks the endpoint up; the screen follows `add-screen`.

## Checklist

- [ ] Use case approved; endpoint matches it exactly (method, path, permission)
- [ ] Permission and error codes in the module enums and the registries, sorted, under the module heading
- [ ] One access annotation; `JsonBody`, `ListSpec`, `IfMatch` as the contract says
- [ ] `@Transactional`, tenant never set by hand, `AuditWriter` on every write, `Clock` for time
- [ ] An `api` test per `TC` id, named by it, including isolation, sort and stale version
- [ ] `openapi.json` regenerated; `ktlintFormat`
- [ ] Implementation Status and rule "Enforced by" updated
- [ ] `scripts/verify.sh` passes
