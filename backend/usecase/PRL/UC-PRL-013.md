### UC-PRL-013: Correct an attendance row

**Goal:** Human resources correct a row the file got wrong, with the reason.

**Description:** Slice 20c. A merge patch of `hours`, `status`, `kind`, `start`, `end`, `restDay` with a required `reason` (1 to 200), at the row's version, only while the period is `ABIERTO` or `REABIERTO`. The row is checked again (BR-PRL-022: a `TURNO` only at the guard's assigned post, the hours in range, no duplicate); the corrector joins the period's `contributors` and is the row's `lastChangedBy`. The period's version rises too, so a validator who read it before sees a conflict.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Corregir" on a row |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** The row one version up with its reason; the period one version up; an `audit_event` `attendance_row.update` with before and after.

**Rules:** BR-PRL-022, BR-PRL-023

**Prototype:** `btShowMark` L12717 shows a mark; nothing is corrected.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}` with `If-Match` (the row's) |
| 2 | System | Locks the period, then the row; compares the version; checks the status |
| 3 | System | Checks the row again; updates it; adds the contributor; writes the audit event |
| 4 | System | `200` with the row and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing; a field malformed or unknown. `400` |

**E3: Period frozen** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Row refused** (at Step 3) `PRL_ATTENDANCE_ROW_INVALID` (BR-PRL-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.rows` with row 0 |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row of another period or company `404`; `412`; `428` |
| 2 | Web | The answer never overwrites by itself (GEN-9, GEN-11, case 1): the dialog reads the attendance row (UC-PRL-012) again and takes the version that read gave. Nothing the person edits moved: it says so and "Guardar" saves. Something moved: it lists those fields, "Guardado ahora" against "Lo que usted guardará", offers "Usar lo guardado", and only "Sobrescribir" writes over them. A read that fails keeps the old version. The patch is computed against that read, so an overwrite writes every value shown |

#### API Endpoint

`PATCH /api/v1/payroll/periods/{id}/attendance/{rowId}`: synchronous, a merge patch. **`If-Match` required.**

```json
{ "hours": 8000, "reason": "Salida anticipada autorizada" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_ATTENDANCE_ROW_INVALID` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-013-01 | Corrected | An imported row | New hours with a reason | `200` | The reason kept; the corrector a contributor; the period's version up; `audit_event` with before and after | api |
| TC-PRL-013-02 | Refused | A row; a `VALIDADO` period's row | A `TURNO` moved to `RELEVO` duplicating a row; any change on the frozen one; no reason | `422`, `409`, `400` | | api |
| TC-PRL-013-03 | Stale, another period | A row read before a change; a row id under another period | PATCH each | `412`, `404` | | api |

---
