### UC-PRL-047: Open a pay period

**Goal:** Human resources open the period whose attendance and novedades they will record.

**Description:** Slice 20c. `kind` (`Q1`, `Q2`, `MES`) and `month` (`YYYY-MM`) name one period of the company (BR-PRL-021): `Q1` from the 1st to the 15th, `Q2` from the 16th to the month's end, `MES` the whole month; its dates never change. From T-PRL P2 (R-44; designed 2026-12-14, not built) a company with `MENSUAL_ANTICIPO` files opens a month's `Q1` for the advance and its `MES` for the settlement: the periods are the same three kinds, only what hangs on them changes (`ANTICIPO` on a `Q1`, the settlement on a `MES`, UC-PRL-017); a `Q1` with no `QUINCENAL` file active is exempt from the month's validation check (BR-PRL-037). Opening one that exists answers it as it is (`200`), so two people opening it at once get the same period; a new one starts `ABIERTO`. The list's "created on demand" becomes this explicit act because every later endpoint names the period by its id.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.attendance`) |
| Trigger | "Abrir período" on "Asistencia y novedades" |

**Preconditions:** Permission `payroll.attendance`.

**Postconditions (Success):** A `payroll_period` `ABIERTO` at `version` 1 and an `audit_event` `payroll_period.create`; or nothing when it existed.

**Rules:** BR-PRL-021, BR-PRL-037

**Implementation Status (T-PRL P2):** Built 2026-12-14 (the endpoint and the body do not change): attendance rows of a `MENSUAL_ANTICIPO` file go to the `MES` period (`AttendanceService.paysIn`), the `Q1` opens with no `QUINCENAL` file and the month's close check leaves it out (UC-PER-003, `PayrollPeriodChecks`); TC-PRL-047-03. Web (2026-12-15, T-PRL P2 stage 3): the novelties dialog of a `MES` period offers the files of `MENSUAL` and of `MENSUAL_ANTICIPO`.

**Prototype:** V231's quincena selector (`btHalfDay`, `btInHalf`), a view of hard-coded days.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods` with `Idempotency-Key` and `{kind, month}` |
| 2 | System | Reads the body; inserts the period unless the company has it (`ON CONFLICT DO NOTHING`), then reads it |
| 3 | System | `201` with the period, `Location` and `ETag` (or `200` when it existed) |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.attendance` |

**E2: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-021)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `kind` outside its values (`NOT_ALLOWED_VALUE`); `month` not `YYYY-MM` (`INVALID_FORMAT`) or before 2000 or after next year (`OUT_OF_RANGE`); an unknown field. `400` |

#### Alternative Flows

**A1: The period exists** (at Step 2): `200` with it; no audit event.

#### API Endpoint

`POST /api/v1/payroll/periods`: synchronous. **`Idempotency-Key` required** (a create, `API_CONVENTIONS.md` section 8); a second key for the same kind and month answers the existing period, `200` (the OpenAPI document declares the `201` alone, whose body it shares, so the generated web client has one success type). The answer is UC-PRL-010's item.

```json
{ "kind": "Q1", "month": "2026-11" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-047-01 | Opened, replayed, then again | none | `Q2` of 2026-02; the same key again; a new key | `201`, `201`, `200` | 2026-02-16 to 2026-02-28, `ABIERTO`; the same id; one `audit_event` | api |
| TC-PRL-047-02 | Every field error, no permission | none | `kind` `Q3`, `month` `2026-13`; a user without `payroll.attendance` | `400`, `403` | | api |
| TC-PRL-047-03 | `Q1` and `MES` for the new frequency (T-PRL P2) | A company with a `MENSUAL_ANTICIPO` file and no `QUINCENAL` file | Open `Q1` and `MES` of a month | `201`, `201` | Their dates as built; the `Q1` left `ABIERTO` does not block the month's close, the `MES` does until `VALIDADO` (BR-PRL-037) | api |

---
