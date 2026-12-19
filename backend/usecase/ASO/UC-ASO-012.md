### UC-ASO-012: Record a Board rate agreement

**Goal:** The Board changes a rate with its act and reason, never silently.

**Description:** `{band, rateBps (1 to 10 000), effectiveOn (not before today), actReference, reason}`. The rate must differ from the one in force and no later agreement of the band may exist; the same band, act and date cannot be recorded twice (BR-ASO-010). The previous rate is stored beside the new one. The rate is an agreement of the Board, not of a person: the holders of `association_policy.update` are the Junta (BR-ASO-033). `Idempotency-Key` required.

| Field | Value |
|---|---|
| Primary Actor | The Board (`association_policy.update`) |
| Trigger | "Registrar acuerdo" on the rates table |

**Preconditions:** Permission `association_policy.update`.

**Postconditions (Success):** A new agreement; `association_rate.create` in the log and the audit (INFO).

**Rules:** BR-ASO-010, BR-ASO-033

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`): ported with the deliberate changes of its "V338 parity notes".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `POST /api/v1/association/rates` with the body and `Idempotency-Key` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System locks the settings row and checks the band's agreements |
| 4 | System | System inserts the agreement with the previous rate, writes the log and the audit event |
| 5 | System | System answers `201` with the agreement |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_policy.update` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: A later agreement** (at Step 2) `ASO_RATE_LATER_AGREEMENT` (BR-ASO-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.effectiveOn` |

**E4: Repeated agreement** (at Step 2) `ASO_RATE_AGREEMENT_DUPLICATE` (BR-ASO-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E5: Unchanged rate** (at Step 2) `ASO_RATE_UNCHANGED` (BR-ASO-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.rateBps` |

**E6: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-ASO-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: an unknown band, a rate outside 1 to 10 000, a date before today |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/association/rates`: synchronous. Body: `{band, rateBps, effectiveOn, actReference, reason}`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `ASO_RATE_LATER_AGREEMENT` (409), `ASO_RATE_AGREEMENT_DUPLICATE` (409), `ASO_RATE_UNCHANGED` (422), `VALIDATION_FAILED` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-012-01 | An agreement becomes the rate in force | An association | `POST` 1450 for today; 1400 ten days on | `201` | `previousBps` null then 1450; the table shows 1450 today and 1400 at the later date; two audit events | api |
| TC-ASO-012-02 | Refusals | A band with agreements | The same rate; a date before a later agreement; the same act and date; yesterday; an unknown band; a rate of 0 | `422`; `409`; `409`; `400`; `400`; `400` | `ASO_RATE_UNCHANGED`, `ASO_RATE_LATER_AGREEMENT`, `ASO_RATE_AGREEMENT_DUPLICATE` | api |
| TC-ASO-012-03 | Only the Board; the database keeps the order | An association | `POST` as an operator; as the owner role an earlier agreement after a later one | `403`; refused | `association_rate_guard`'s message | api |
| TC-ASO-012-04 | The Board records an agreement on screen | The Board user on the table | A rate that is not a number; a rate with its act and reason; the same rate again | Screen | The format error; the band shows the rate and the history its act; `La tasa es la misma` (`aso.rates.spec.ts`) | e2e |

---
