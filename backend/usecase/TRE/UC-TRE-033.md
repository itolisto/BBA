### UC-TRE-033: See a petty-cash fund

**Goal:** See one fund with its balance.

**Description:** Slice 14c-3. The same row as the list, with `ETag` for UC-TRE-035.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | A fund's page |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-TRE-019

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-funds/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the fund |
| 2 | System | Reads the fund and its ledger balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-033-01 | A fund's page | A fund | `GET` | `200` | status `ACTIVO`, balance 0, the account | api |
| TC-TRE-033-02 | On screen: the fund's page (slice W2) | A fund of Q2,000.00 with nothing in its box; the administrator and the treasurer | The fund's page | Its position and what it lacks; "Editar" and "Cerrar fondo" for the administrator, "Nuevo comprobante" for the treasurer, no "Reponer" without open vouchers | The position, the actions each person sees | e2e |
