### UC-INT-016: The FEL queue

**Goal:** The person who watches the sales sees which sales wait for the certifier, or were rejected by it, and how the worker is doing with each.

**Description:** Slice 23c (BR-INT-011, BR-SAL-010). A list of the sales in one of three states: `PENDIENTE` (issued, the certifier has not answered), `ANULACION_PENDIENTE` (a void asked, not answered) and `RECHAZADO` (the certifier rejected it and the system voided it) whose sale date is within the last 30 days, the window of "Por atender". Each row shows the sale, its receiver, its total, when it entered the state and, from its outbox row of the action, the attempts, the last error and the next attempt. Read only: the worker retries on its own.

| Field | Value |
|---|---|
| Primary Actor | Reader of sales |
| Trigger | Opens "Cola FEL" |

**Preconditions:** A session holding `sale.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-INT-011, BR-SAL-010

**Prototype:** none (V231 has no FEL queue view).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cola FEL"; may pick a state, a sort and a page |
| 2 | Web | Sends `GET /api/v1/integrations/fel-queue` with the parameters of the URL |
| 3 | System | Validates the parameters (E1); reads one page plus one row |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows Venta (linking to the sale), Fecha, Estado, Receptor, Total, Intentos, Último error, Próximo intento and Desde; empty: "No hay ventas esperando al certificador." |

#### Error Flows

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown or repeated parameter, or a `state` outside the three: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside `date` and `attempts`: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

**E2: No session** (at Step 3) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `401` |

**E3: No permission** (at Step 3) [api] `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A session without `sale.read`: `403` |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/integrations/fel-queue`: synchronous, tag `INT`, served by `reporting`. **Offset pagination** (`page`, `size` up to 200, default 50). Filter: `state` (`PENDIENTE`, `ANULACION_PENDIENTE`, `RECHAZADO`; none: the three). Sortable fields: `date` (the sale's date, then its number) and `attempts` (a sale with no outbox row last); default `date` ascending, oldest first, then the number and the id in the same direction. Item: `{ saleId, number, saleDate, state, receiverName, total, attempts, lastError, nextAttemptAt, rejectCode, since }`; `attempts`, `lastError` and `nextAttemptAt` come from the newest outbox row of the sale's action (`CERTIFY`, or `CANCEL` for `ANULACION_PENDIENTE`), `nextAttemptAt` only while that row is open, `lastError` one of `UNREACHABLE`, `TIMEOUT`, `CERTIFIER_ERROR`, `RECORD_FAILED`. Indexes: `sale_fel_open_idx` (the two pending states), `sale_fel_rejected_idx` (the rejections), `sale_fel_outbox_sale_idx` (the outbox lookup); the queue is small by nature, and each state is read in its own branch.

**Counts:** none (hasNext).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-016-01 | The three states with attempts and errors, the filter, sort and pages, invalid parameters | A sale waiting, one in cancellation, one rejected a day ago, one certified | `GET`; `state=RECHAZADO`; `sort=-attempts&size=1`; `state=OTRO`; `sort=total`; `size=201`; `foo=1` | The three sales and not the certified one; the waiting sale with one attempt and `UNREACHABLE`; the rejected with its code and no next attempt; `400` each with its code | The certified sale never listed | api |
| TC-INT-016-02 | The window, tenants and the code | A rejection; another company; a reader without `sale.read` | `GET` now, 31 days later; as another company; as `bank.read` only; no session | Listed, then gone (and not counted); empty; `403`; `401` | The count agrees with the list | api |
| TC-INT-016-03 | The page on screen | The accountant | Open "Cola FEL" from the rail | The table | Not run (written for the orchestrator's e2e gate) | e2e |
