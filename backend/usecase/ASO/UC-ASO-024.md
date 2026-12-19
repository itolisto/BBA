### UC-ASO-024: The contributions file for HR: the month's enabled instructions (CSV)

**Goal:** Give HR the month's list of what to deduct from each associate's pay and what the employer contributes.

**Description:** Query: `month` (`YYYY-MM`, required). The file lists every `ACTIVO` member whose payroll instruction in force for the month is `HABILITADA` (the instruction with the greatest effective month not after the month, the highest `seq` among equals: the same reading as UC-ASO-020; a suspended or pending instruction leaves the member out). One row per member, ordered by employer code then id; Spanish headers: Código patronal, Número de asociado, Nombre, Mes, Salario base, Ahorro ordinario, Ahorro extraordinario, Otro descuento, Detalle del otro descuento, Total a descontar, Aporte patronal. Amounts are decimal text from the integer cents; the file is UTF-8 with a byte order mark, every text cell quoted (`platform.api.export.Csv`). **Flagged:** built on the server and in Spanish, the one answer of this API made for a person's spreadsheet (`backend/CLAUDE.md`, "Errors are codes, not text": documents the server produces for people). It is personal salary data: each download is logged and audited (`association_instruction.export`). Needs `association_saving.create`.

| Field | Value |
|---|---|
| Primary Actor | Association operator (`association_saving.create`) |
| Trigger | "Descargar" on the month's payroll screen |

**Preconditions:** Permission `association_saving.create`.

**Postconditions (Success):** Nothing but the log and the audit event of the download (`association_instruction.export`, INFO, with the month and the number of members).

**Rules:** BR-ASO-005, BR-ASO-006

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none (no total is shown; one row per enabled member).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET .../payroll-instructions/export?month=2026-03` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the instruction in force of every member for the month and keeps the enabled ones of `ACTIVO` members |
| 4 | System | System builds the file and writes the log and the audit event |
| 5 | System | System answers `200` with `text/csv` as an attachment `instrucciones-planilla-<month>.csv` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_saving.create` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid month** (at Step 2) `QUERY_PARAM_INVALID` (BR-ASO-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` `month` (missing, repeated, not `YYYY-MM`, or another parameter) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/payroll-instructions/export?month=`: synchronous, a bounded file answered in the request (`API_CONVENTIONS.md`); one member per row, so it is not paged. No `Idempotency-Key`, no `If-Match`. The answer is `text/csv`, not JSON.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-024-01 | The month's file | Members: one `ACTIVO` and enabled (base Q10,000.00, 500 bps, extra 1 000 bps, other Q25.00 `Seguro`); one enabled from a later month; one suspended; one `INACTIVO`; one `POR_CONFIRMAR` | `GET` for 2026-03 | `200` | `text/csv` with a byte order mark and the Spanish header row; one data row: salary 10000.00, ordinary 500.00, extraordinary 1000.00, other 25.00, total 1525.00, employer 300.00; the others are absent; one `association_instruction.export` event | api |
| TC-ASO-024-02 | The instruction in force for the month | A member enabled from 2026-01 whose instruction changes from 2026-07 and is suspended from 2026-10 | The file of 2026-06, 2026-08 and 2026-11 | `200` | The first instruction's amounts, the second's, and no row | api |
| TC-ASO-024-03 | A month, a parameter, a permission | An association | No month; `2026-13`; a second parameter; a holder of `association_member.read` only | `400`; `400`; `400`; `403` | `QUERY_PARAM_INVALID` with `params.param`; `AUTH_FORBIDDEN` | api |
| TC-ASO-024-04 | A cell that could run as a formula | A member whose "other" label starts with `=` | `GET` | `200` | The cell is neutralised (an apostrophe in front) | api |
| TC-ASO-024-05 | The download on screen | An association with enabled instructions | "Descargar" for a month | Screen | A file named `instrucciones-planilla-<month>.csv` downloads (`aso.savings.spec.ts`) | e2e |

---
