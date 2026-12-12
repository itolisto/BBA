### UC-PRL-001: See the company's payroll settings

**Goal:** Who prepares payroll sees the company's own policy beside the law: the hour divisor and the provision rates.

**Description:** Slice 20a. Answers the company's `payroll_settings`; a company that never changed them gets the defaults with `version` 0 (as UC-POS-008): `hourDivisor` 240 (30 × 8, the prototype's, BR-PRL-025), the provision rates in basis points `aguinaldoBp` 833, `bono14Bp` 833, `severanceBp` 972, `vacationBp` 417 (BR-PRL-029) and `defaultFrequency` `QUINCENAL`. All of them are company policy, not law (ADR-0012): the law's values are UC-PRL-002's.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Reglas Guatemala" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-025, BR-PRL-029

**Prototype:** None: V231 hard-codes salary / 30 / 8 and computes no provision.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/settings` |
| 2 | System | Reads the company's row, or the defaults with `version` 0 |
| 3 | System | `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

#### API Endpoint

`GET /api/v1/payroll/settings`: synchronous.

```json
{ "hourDivisor": 240, "aguinaldoBp": 833, "bono14Bp": 833, "severanceBp": 972, "vacationBp": 417,
  "defaultFrequency": "QUINCENAL", "version": 0, "updatedAt": null, "updatedBy": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-001-01 | The defaults, then the company's own | A new company; then UC-PRL-041 changed them | GET twice | `200` | First the defaults at `version` 0; then the stored row at `version` 1; another company still sees its defaults | api |
| TC-PRL-001-02 | No permission | A user without `payroll.read` | GET | `403 AUTH_FORBIDDEN` | `params.permission` `payroll.read` | api |

---
