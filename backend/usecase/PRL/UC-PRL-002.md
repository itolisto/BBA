### UC-PRL-002: The legal parameters in force on a date

**Goal:** Who prepares or approves payroll sees which legal rate and amount each calculation uses, its rule, its citation and whether a reviewer signed it.

**Description:** Slice 20a. Answers every `legal_parameter` row in force on `date` (today in Guatemala by default): the row of each key whose `validFrom` ≤ `date` and whose `validTo` is null or ≥ `date`, by key. Each carries `review` `PENDIENTE` or `FIRMADO`; a pending row is still used (BR-PRL-038) and the screen marks it "Pendiente de revisión". A key with no row in force that date is listed in `missing` (the keys payroll needs, `tax.api.LegalParameters.PAYROLL_KEYS`), so the screen shows what a run of that date would refuse. The rows are shared by every company and maintained by platform staff through migrations (ADR-0012 as amended).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Reglas Guatemala"; changes the date |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-038

**Prototype:** "Reglas Guatemala" (`btRulesPanel` L12707), static text (parity table above).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/legal-parameters?date=2026-11-30` |
| 2 | System | Reads the rows in force through `tax.api.LegalParameters.inForce(date)`, ordered by key |
| 3 | System | `200` with the rows and the missing keys |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid date** (at Step 1) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` not an ISO date, or given twice: `400`, `params.param` `date` |

#### API Endpoint

`GET /api/v1/payroll/legal-parameters?date=YYYY-MM-DD`: synchronous; not paged (about twenty rows), sorted by `key`; filter `date` only.

```json
{ "date": "2026-11-30",
  "items": [ { "key": "IGSS_LABORAL_BP", "value": 483, "unit": "BP", "validFrom": "2026-01-01", "validTo": null,
               "ruleId": "BR-TAX-002", "citation": "Acuerdo 1520 art. 2, AG 239-2022; IGSS 2022-10-03",
               "review": "PENDIENTE", "reviewedBy": null, "reviewedOn": null } ],
  "missing": [] }
```

**Counts:** none (a bounded list).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-002-01 | The rows of 2026 | The load of `V20261211170000` | `date=2026-11-30` | `200` | Every payroll key, by key; `IGSS_LABORAL_BP` 483 `BP`; `SALARIO_MINIMO_CE1_NO_AGRICOLA` 400228 `CENTS`; every row `PENDIENTE`; `missing` empty | api |
| TC-PRL-002-02 | 2027 has no minimum wage yet | none | `date=2027-01-15` | `200` | The six `SALARIO_MINIMO_*` keys and `ISR_ASALARIADO_DEDUCCION_UNICA` in `missing`; the open-ended rates still listed | api |
| TC-PRL-002-03 | Invalid date, no permission | none | `date=2026-13-01`; a user without `payroll.read` | `400 QUERY_PARAM_INVALID`, `403` | `params.param` `date` | api |
| TC-PRL-002-04 | On screen | Human resources signed in | "Reglas Guatemala" | The rows with "Pendiente de revisión" | | e2e |

---
