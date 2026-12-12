### UC-TRE-037: Create a commitment

**Goal:** The treasurer records an expected entry or exit of cash no document holds yet.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Nuevo compromiso" |

**Preconditions:** Permission `cash_flow_plan.update`; an active rubro.

**Postconditions (Success):** a `PLANIFICADO` commitment at version 1; an audit event `cash_flow_commitment.create`.

**Rules:** BR-TRE-021, BR-TRE-017

**Prototype:** V231 `savePlan113` L27008.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the direction and the rubro, types the description, the counterparty, the amount and the date |
| 2 | Web | Sends `POST /api/v1/cash-flow/commitments` with an `Idempotency-Key` |
| 3 | System | Validates the body, locks the rubro `FOR SHARE` and checks it active (E3) |
| 4 | System | Inserts the commitment `PLANIFICADO`, writes the audit event |
| 5 | System | Answers `201` with the commitment and its `ETag` |

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `direction` missing or not `ENTRADA`/`SALIDA` (`REQUIRED`, `NOT_ALLOWED_VALUE`); `description` missing or above 200 (`REQUIRED`, `TOO_LONG`); `counterparty` above 120; `amount` missing, not a whole number of cents or outside 1 to 10^12 (`OUT_OF_RANGE`); `expectedDate` missing, not `YYYY-MM-DD` or before 2026-01-01; an unknown field (`UNKNOWN_FIELD`).

**E2: Unknown rubro** `VALIDATION_FAILED` (400) with `rubroId` `REFERENCE_NOT_FOUND` (another company's included).

**E3: Inactive rubro** `TRE_RUBRO_INACTIVE` (422) with `rubroId` (BR-TRE-021: an inactive rubro takes no new commitment).

**E4: Replayed key** the stored answer; another body with the same key `IDEMPOTENCY_KEY_REUSED` (422); one in flight `IDEMPOTENCY_IN_PROGRESS` (409).

#### API Endpoint

`POST /api/v1/cash-flow/commitments`: synchronous. **`Idempotency-Key` required.** Answers `201` with `ETag`.

**Sample Request**

```json
{ "direction": "SALIDA", "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0007", "description": "Aguinaldo diciembre",
  "counterparty": null, "amount": 4000000, "expectedDate": "2026-12-15" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `TRE_RUBRO_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-037-01 | Create | An active rubro | The sample | `201`, `PLANIFICADO`, version 1 | The `audit_event` `cash_flow_commitment.create`; the replay of the key answers the same | api |
| TC-TRE-037-02 | Invalid body, unknown and inactive rubro | An inactive rubro; tenant B's rubro | Each field of E1; B's rubro; the inactive one | `400` with each field's code; `400 REFERENCE_NOT_FOUND`; `422 TRE_RUBRO_INACTIVE` | | api |
| TC-TRE-037-03 | Permission, tenant, the database | | No `cash_flow_plan.update`; as the owner role a commitment inserted `CUMPLIDO`, or on an inactive rubro; a planned one updated `CUMPLIDO` with no document | `403`; each insert refused by the guard; the update by `cash_flow_commitment_close_ck` | | api |
| TC-TRE-037-04 | Commitments on screen | The treasurer | "Nuevo compromiso", then change its amount with a reason, then cancel it | The row in "Compromisos" with its change; "Cancelado" | | e2e |
