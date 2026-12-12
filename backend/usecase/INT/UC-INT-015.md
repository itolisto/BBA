### UC-INT-015: The state of each connection

**Goal:** Whoever looks after the company's integrations sees, on one page, how each connection stands and where to act on it.

**Description:** Slice 23c (designed and built 2026-12-11; the approved list `ledger-platform-v231.md`, gap G-50, c-135 b; BR-INT-011). A read-only page, "Centro de integraciones" (`/integraciones/centro`, the rail's `integrations-centre`), with four cards, each linking to its own screen. It takes no action: the FEL worker retries on its own (ADR-0018). Each card is in the answer only for a holder of the code that reads its screen; a card the session may not read is `null`, never zero (BR-REP-008). The endpoint is `@AuthenticatedOnly` and is served by `reporting` (`reporting.rep.IntegrationsCentre`), which already reads every owner's `api`: **Claude's choice**, so that the module table gains no edge `integrations -> treasury` (the list's proposal) and `backend/CLAUDE.md` needs no change; each figure is still its owner's read (`sales.api.FelQueue`, `treasury.api.StatementStatus`, `integrations.api.ReceivedDteBatches` and `ReceivedDteAlerts`, `ledger.api.ExchangeRates`).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Centro de integraciones" |

**Preconditions:** A session; no permission for the Banguat card.

**Postconditions (Success):** none; a read, in one `REPEATABLE READ` snapshot.

**Rules:** BR-INT-011, BR-REP-008

**Prototype:** V231 `integrations()` L13310, an architecture view of the connections, with no figures. Deliberate difference: ours shows the real state.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page |
| 2 | Web | Sends `GET /api/v1/integrations/status` |
| 3 | System | Reads each card the session's codes allow |
| 4 | System | Answers `200` |
| 5 | Web | Shows the cards. **FEL** (`sale.read`): the connection ("Simulado", "Conectado" or "No conectado"), sales pending certification, cancellation pending, and rejected in the last 30 days, linking to the queue (UC-INT-016). **DTE recibidos** (`dte_import.read`): the latest five batches and the batches with alerts in the last 90 days, linking to the batches. **Extractos bancarios** (`bank.read`): per active bank account, its latest statement's month and state, or "Sin extractos". **Banguat** (any session): the latest rate with its date and source, and "No conectado" for the automatic fetch (slice 16e) |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter: `400 QUERY_PARAM_INVALID` with `params.param` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

#### Alternative Flows

**A1: A card the session may not read.** Its field is `null` and the web leaves the card out. A session with no permission sees only the Banguat card.

**A2: No certifier.** `fel.connection` is `NONE` (BR-INT-006: production fails closed until a real certifier is configured): the web shows "No conectado". With the simulated certifier it is `SIMULATED`; with a real one `CONNECTED`.

#### API Endpoint

`GET /api/v1/integrations/status`: synchronous, tag `INT`. No parameters.

**Counts:** the FEL figures are `count(*)` over `sale` by `fel_status`, through `sale_fel_open_idx` (the two pending states) and `sale_date_idx` (the rejections of the window: the sale's date on or after today less 30 days, as "Por atender" counts them, BR-SAL-013, the state checked on the row); the other figures are bounded reads (five batches, one probe per active bank account, one rate).

**Sample Response** `200`

```json
{ "fel": { "connection": "SIMULATED", "pending": 1, "cancellationPending": 0, "rejected": 2, "rejectedDays": 30 },
  "dte": { "latestBatches": [ { "batchId": "0193d0a1-0000-7000-8000-0000000000a1", "importedAt": "2026-12-10T15:02:11Z", "source": "XLSX",
      "fileName": "dte-recibidos.xlsx", "rowCount": 120, "dateFrom": "2026-11-01", "dateTo": "2026-11-30" } ],
    "alertBatches": [], "alertBatchCount": 0, "alertWindowDays": 90 },
  "statements": { "accounts": [ { "bankAccountId": "0193d0a1-0000-7000-8000-0000000000b1", "name": "Cuenta operativa", "bankName": "Banco",
      "year": 2026, "month": 11, "status": "CERRADO", "importedAt": "2026-12-02T14:00:00Z" } ] },
  "banguat": { "latest": { "rateDate": "2026-12-10", "rate": "7.626350", "source": "BANGUAT" }, "lastFetch": null } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-015-01 | Each card for the codes that read it, tenants apart | A company with one waiting, one rejected and one cancelling sale; a second company | `GET` as a reader of sales; of statements and DTEs; of another company; with no permission; with no session | The FEL card with counts 1, 1, 1 and `SIMULATED` and no other card; the other two cards and no FEL; zeros for the other company; only Banguat; `401` | Nothing of one company in another's answer | api |
| TC-INT-015-02 | The Banguat card | A rate dated two days ago; later, twelve days after it | `GET` | The rate with six places; then no rate | The lookup's 7 days (BR-INT-003) | api |
| TC-INT-015-03 | The page on screen | The administrator | Open "Centro de integraciones" from the rail | The cards with their links | Not run (written for the orchestrator's e2e gate) | e2e |
| TC-INT-015-04 | The statements and DTE cards | Three bank accounts (one inactive), statements of two months, one discarded, two batches | `GET` as a reader of statements and DTEs; another company | The newest live statement of each active account by name and the batches newest first; nothing for the other company | BR-INT-011 | api |
