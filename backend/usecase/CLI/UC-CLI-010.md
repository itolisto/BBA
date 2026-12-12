### UC-CLI-010: Load a roster batch

**Goal:** The sales assistant loads the company's associates from the client's own roster file in one action, each as a customer waiting for review.

**Description:** The browser reads the client's CSV and sends its rows, with a label such as the payroll month (the file is never sent or stored). Each row becomes a customer of segment `SOCIO` and type `PERSONA` with its employee code, name, NIT or CUI and "perfil fiscal verificado", in PENDIENTE_VALIDACION with its own first round submitted by the loader, naming the batch (BR-CLI-014, BR-CLI-001). Credit is on only for a row with both a limit and credit days (BR-CLI-003). All or none: any refused row refuses the batch, each refusal naming its row.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Cargar padrón" on the tab "Lotes" of "Aprobación de clientes" |

**Preconditions:** Permissions `customer.read` and `customer.create`.

**Postconditions (Success):** A `customer_batch` with the label and the row count; one customer per row, each with its `CLI` code, its round 1 `OPEN` with the `SUBMIT` step by the loader, and `batchId`; an `audit_event` `customer.create` per member (with `batchId`) and one `customer_batch.create` with the count.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-013, BR-NUM-002, BR-APR-005

**Prototype:** V231 `ClientesAR`, the roster load (the payroll's associates). Deliberate differences: the server never receives the file, only its rows; a refused row refuses the whole batch; each member still goes through review and approval (decided in bulk, UC-CLI-012).

**Counts:** none. The `CLI` number series of the year is taken once per member and held from the first to the commit (numbering without gaps, BR-NUM): another customer's creation in the company waits for a load, up to the lock timeout's `503` on a slow one of 500 rows (db-reviewer, 2026-12-08).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cargar padrón", types the label, chooses the CSV (columns `codigo_empleado`, `nombre`, `tipo_documento` `NIT` or `CUI`, `documento`, `verificado` `SI` or `NO`, `limite_credito` in quetzales, `dias_credito`; a header row); the page shows the rows read |
| 2 | Web | Sends `POST /api/v1/customer-batches` with an `Idempotency-Key` and `{ sourceLabel, rows: [...] }` |
| 3 | System | Reads the body (each row as UC-CLI-003's body restricted to the row's fields, with `segment` `SOCIO` and `customerType` `PERSONA`); checks every row (BR-CLI-002, BR-CLI-003, BR-CLI-013) and that no employee code, and no NIT or CUI of its kind, repeats an earlier row or is a customer's already |
| 4 | System | In one transaction: inserts the batch; for each row in order, `Approvals.submit`, the next `CLI` number, the customer with `batch_id`, its `audit_event`; then the batch's `audit_event` |
| 5 | System | Answers `201` with the batch (UC-CLI-011's shape without its members), `Location: /api/v1/customer-batches/{id}` |
| 6 | Web | Opens the batch's page: "Se cargó el padrón: N clientes pendientes de validación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.create` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-CLI-013, BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with every field error: `sourceLabel` (`REQUIRED`, `TOO_LONG` over 120, `INVALID_FORMAT` a control character); `rows` (`REQUIRED`, `TOO_SHORT` with none, `TOO_LONG` over 500); a row's own as `rows[n].field`: a field outside the row's (`UNKNOWN_FIELD`; `segment`, `customerType` and `creditEnabled` among them), `employeeCode` and `legalName` `REQUIRED`, `nit` `INVALID_FORMAT` with `params.format` `nit` or `cui` (a CUI is always allowed: every member is a `PERSONA`), `creditLimit` or `creditDays` `OUT_OF_RANGE` with `params.min` 1 when the other is above 0 |
| 2 | Web | Lists the refused rows with their messages, the file's row numbers beside them; nothing was loaded |

**E3: A row repeats another or a customer** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-013, BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rows[n].employeeCode` or `rows[n].nit` `NOT_UNIQUE`: the later of two rows of the file with one code, or with one NIT or CUI of one kind (as normalised); a row whose code, or NIT or CUI of its kind, is a customer's of the company already. Answers `400` with the others' errors too |
| 2 | Web | As E2 |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E5: a replay answers the stored `201`; only the request's hash and the answer (the batch without its members) are stored |

**E5: Waited too long for a number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E6; nothing was loaded |

#### Alternative Flows

**A1: A row with credit** (at Step 3) (BR-CLI-003, BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row with a limit above 0 and 1 to 365 credit days is stored with credit enabled; a sale may use it once the customer's round approves it (a limit still to be approved gives no credit, 5-L a). A row with neither is on cash |

#### API Endpoint

`POST /api/v1/customer-batches`: synchronous. **`Idempotency-Key` required.** A row's fields: `employeeCode`, `legalName`, `idKind` (`NIT` default, or `CUI`), `nit`, `fiscalVerified` (default `false`), `creditLimit` (cents), `creditDays`, `email`, `phone`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "sourceLabel": "Planilla noviembre 2026",
  "rows": [ { "employeeCode": "E-0001", "legalName": "Ana Ejemplo Prueba", "idKind": "CUI", "nit": "0123456780101",
              "fiscalVerified": true, "creditLimit": 300000, "creditDays": 30 } ] }
```

**Sample Response** `201`, `Location: /api/v1/customer-batches/{id}`: `{ "id": "…", "sourceLabel": "Planilla noviembre 2026", "rowCount": 1, "createdAt": "…", "createdBy": "…", "createdByName": "…", "counts": { "pendingValidation": 1, "pendingApproval": 0, "active": 0, "rejected": 0, "other": 0 }, "atValidation": 1, "atApproval": 0 }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

Every name and code in these tests is invented (BR-CLI-014): never an associate's from the prototype.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-010-01 | Load an invented roster of 5 rows on screen | The second demo company | The assistant "Cargar padrón", a label and a CSV of 5 invented rows (one with credit, one by NIT), "Cargar" | The batch's page with 5 members "Pendiente de validación" | The batch heads the tab "Lotes" | e2e |
| TC-CLI-010-02 | Loaded | 3 rows: one CUI with credit, one NIT on cash, one not verified | Load as A | `201`; 3 customers `SOCIO`, `PERSONA`, PENDIENTE_VALIDACION, `batchId` the batch, each round 1 `OPEN` submitted by A; credit on the first only | `rowCount` 3, `atValidation` 3; `audit_event` 3 `customer.create` and 1 `customer_batch.create` | api |
| TC-CLI-010-03 | Invalid rows refuse the batch | Rows with no name, a CUI of 12 digits, `segment` sent; then a well-formed file whose second row has a limit without days | Load each | `400` with `rows[0].legalName` `REQUIRED`, `rows[1].nit` `INVALID_FORMAT`, `rows[2].segment` `UNKNOWN_FIELD`; then `400` with errors on `rows[1].` only (BR-CLI-003, checked once the body is well formed, as UC-CLI-003's) | No customer and no batch written | api |
| TC-CLI-010-04 | Repeats refuse the batch | A customer with employee code E-9 | Rows: E-1, E-1 again, one with the existing E-9, two with one CUI written with and without hyphens | `400`: `rows[1].employeeCode`, `rows[2].employeeCode`, `rows[4].nit` `NOT_UNIQUE` | Nothing written | api |
| TC-CLI-010-05 | Limits, key and permission | | No rows; 501 rows; a replay of a loaded batch's key; as the reviewer | `400` `rows` `TOO_SHORT`; `400` `rows` `TOO_LONG`; the same `201` and no second batch; `403` with `customer.create` | | api |
| TC-CLI-010-06 | The database keeps the batch | As the owner and as the application role | Update or delete a batch; a member into a batch of another transaction; an `EMPLEADO` member; a batch with fewer members than `row_count`; change a member's `batch_id` | Each refused | The application role has no update grant on `customer_batch` nor on `customer.batch_id` | api |
| TC-CLI-010-07 | 500 rows | | Load 500 invented rows | `201`, 500 members | Under the request limit of the test stack | api |
