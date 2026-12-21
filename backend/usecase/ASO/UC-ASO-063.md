### UC-ASO-063: Download the lot's XLSX

**Goal:** Give the operator a short-lived link to the file HR receives.

**Description:** `GET /api/v1/association/deduction-lots/{id}/file`. The permission is `association_lot.read`. The answer is a presigned `GET` for the lot's own file (the server-built XLSX of UC-ASO-061, part `lote`), valid 15 minutes, as `{url, expiresAt, fileName}` (ADR-0019; `API_CONVENTIONS.md`, section 10): `fileName` is the lot's number with `.xlsx`. Any status of the lot has its file, a cancelled one included. Nothing is audited.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_lot.read` |
| Trigger | "Descargar XLSX" on a lot |

**Preconditions:** Permission `association_lot.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-024

**Prototype:** V338's association layer (`ASOC338` L41620-41700, the month's lot and its file; the list `docs/decisions/lists/v338/T-ASOC.md`, "S5: Collections (HR lots, payments, exceptions)"): ported with the deliberate changes of the list's notes (the lot's rows are frozen, the file is the company's file store).

**Counts:** none.

**Implementation Status:** Backend built (S5 stage B, 2026-12-20): controller, service, api tests `TC-ASO-063-*` (the db and e2e rows are `AssociationCollectionsDatabaseTest` and the web stage). Web screen built (T-ASOC S5, 2026-12-20); its e2e cases are written and not yet run (web pending until the gate).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/deduction-lots/{id}/file` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | Finds the lot and its file |
| 4 | System | Signs a `GET` for the file's key (`t/<tenant>/association-lot-file/<lot id>/<file id>`) with `Content-Disposition` carrying the file name |
| 5 | System | Answers `200` with the link |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_lot.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Lot not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (no such lot, another company's, not a UUID) |

**E4: The store does not answer** (at Step 4) `SERVICE_UNAVAILABLE` (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 5`; nothing is written |

#### Alternative Flows

**A1: Again** (after Step 5) (BR-ASO-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each request signs a fresh link; an old one expires by itself |


#### API Endpoint

`GET /api/v1/association/deduction-lots/{id}/file`: synchronous. No body, no `If-Match`, no `Idempotency-Key`. Answers `200` with `{url, expiresAt, fileName}`.

**Sample Response** `200`

```json
{ "url": "https://…/t/…/association-lot-file/…?X-Amz-…", "expiresAt": "2026-12-20T15:15:00Z", "fileName": "RH-2026-000001.xlsx" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `RESOURCE_NOT_FOUND` (404), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-063-01 | The link | A lot `EMITIDO` | `GET` | `200` | `url` downloads the XLSX stored at the issue (sheet `Descuentos`, headers on row 5); `fileName` `RH-<yyyy>-<nnnnnn>.xlsx`; `expiresAt` 15 minutes after the clock; no audit event, no log row | api |
| TC-ASO-063-02 | Every state | Lots `ENVIADO`, `APLICADO`, `ANULADO` | `GET` each | `200` | A link each, to the same file the lot was issued with | api |
| TC-ASO-063-03 | Permission, gate and tenant | Another company's lot; a user without `association_lot.read`; a company without settings | `GET` as each | `404`; `403`; `409` | `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN` with `params.permission` `association_lot.read`; `ASO_NOT_ENABLED` | api |

---
