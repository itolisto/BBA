### UC-CLI-003: Request a new customer

**Goal:** The sales assistant records a new customer and sends it for review.

**Description:** Creates the customer in PENDIENTE_VALIDACION with the next `CLI` code and opens its first approval round (subject type `CUSTOMER`, two steps), with the requester as submitter. Saving never makes a customer usable (BR-CLI-001).

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Nuevo cliente" on the list, fills the five sections, "Enviar a revisión" |

**Preconditions:** Permissions `customer.read` and `customer.create`.

**Postconditions (Success):** A customer in PENDIENTE_VALIDACION with its code; round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `customer.create` with the code, the legal name, the NIT and (T-AR) the id kind and the segment.

**Rules:** BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-012, BR-CLI-013, BR-CLI-017, BR-SAL-007, BR-NUM-002, BR-APR-005

**Prototype:** `bba29ClientForm` L6989, `bba29RenderClientForm29` L6990-6991, `bba29SaveClient` L6993, `newClient29` L6985. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo cliente": a dialog with the sections General, Crédito, Fiscal, Contabilidad, Sucursal y dimensiones, the defaults of BR-CLI-003 filled in; fills it and clicks "Enviar a revisión". T-AR: General holds "Segmento" (required, no default), "Código de empleado" for a `SOCIO` or an `EMPLEADO`, and for a "Persona individual" "Documento de identificación" (NIT or CUI) with the NIT field read as "CUI"; a cash-only segment holds "Modalidad" on "De contado" |
| 2 | Web | Sends `POST /api/v1/customers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused; the credit terms and the exemption on the record as it will be stored); normalises the NIT; checks that each account given is an active posting account of the company and each dimension an active value, reading them shared, and that each account is its role's account or (receivables, sales) stands beside it (BR-CLI-012, one test in `partners`, as `SupplierAccounts`) |
| 4 | System | In one transaction: takes the next `CLI` number for the year of today in Guatemala, inserts the customer with status PENDIENTE_VALIDACION, opens its round (`Approvals.submit`, subject `CUSTOMER`), and inserts the `audit_event` `customer.create` |
| 5 | System | Answers `201` with the customer, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se envió el cliente a revisión." and opens the customer's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.create` |
| 2 | Web | A user without it sees no "Nuevo cliente" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`legalName`, `nit`, `segment`; `exemptionDocument` and `exemptionValidUntil` of an exempt customer; `employeeCode` of a `SOCIO`, BR-CLI-013), `TOO_LONG`, `INVALID_FORMAT` (`nit` not shaped like a NIT, or with `idKind` `CUI` not 13 digits, `email`, a date, a UUID), `NOT_ALLOWED_VALUE` (a code outside its list, `nit` `CF`, `customerType` `CONSUMIDOR_FINAL`, `segment` `ANTERIOR`, `idKind` `CUI` for a type other than `PERSONA`, `creditEnabled` true for an `EMPLEADO` or `PUBLICO` with `params.segment`, an exemption document or date with the exemption off), `OUT_OF_RANGE` (`creditLimit`, `creditDays` outside their limits, or not above 0 with credit on, or above 0 with credit off), `UNKNOWN_FIELD` (`code`, `status`, `finalConsumer`, `associate` since T-AR, or an unknown field) |
| 2 | Web | Shows each error under its field and opens the first section with one |

**E3: NIT already used** (at Step 4) `VALIDATION_FAILED` (BR-CLI-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another customer of the company has the same normalised NIT (leading zeros ignored), in any status: field error `NOT_UNIQUE` on `nit`. Two requests at once with one NIT: the unique index refuses the second the same way. No number is taken. A supplier with the same NIT does not count (customers and suppliers are separate masters). T-AR: uniqueness is per kind (a CUI and a NIT with the same digits are two keys), and another customer with the same employee code gives `NOT_UNIQUE` on `employeeCode`, also from its unique index when two requests race |
| 2 | Web | Shows "Ya existe otro cliente con ese NIT." under the field (the area's translation of `NOT_UNIQUE` on `nit`, the prototype's text); "…ese CUI." or "…ese código de empleado." for the other two |

**E4: An account or a dimension cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-CLI-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account, branch, cost centre, business line or project of the company: `REFERENCE_NOT_FOUND`; a grouping account: `REFERENCE_NOT_ALLOWED`; an inactive account or value: `REFERENCE_INACTIVE`; a receivables account that is not the `RECEIVABLES` role's account or beside it (same parent), a sales account not the `SALES` role's or beside it, an IVA debit account that is not the `VAT_DEBIT` role's account itself (since 2026-11-24 one beside it is refused too), or any of them named by another system role or held by a bank account (active or not), or any of them while its role names no account: `REFERENCE_NOT_ALLOWED` on `receivablesAccountId`, `salesAccountId` or `vatDebitAccountId` (BR-CLI-012) |
| 2 | Web | The receivables and sales pickers offer only what BR-CLI-012 allows (the role's account and its active posting siblings, none named by another role, none a bank account's ledger account the user may list), plus the customer's current account so an edit keeps it; without the system accounts they offer every active posting account and the refusal is shown under the field (as the supplier's). The IVA debit account has no picker: the dialog shows "Cuenta del sistema: <code> <name>" (or that the company has none, or "No aplica" for an exempt customer) and sends nothing; a customer saved before 2026-11-24 with an own IVA debit account keeps a picker that offers only that account, so it can be cleared back to the system account |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E5: no key or not a UUID `400 VALIDATION_FAILED` on `Idempotency-Key`; the same key and body answer the stored `201` again, with no second customer and no number taken; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `CLI` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` (BR-NUM-002) |

#### Alternative Flows

**A1: Without accounts** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The Contabilidad section shows, under each empty account, the system account that will apply ("Si queda vacía: 112010107 Clientes locales (provisional)" in the demo since T-AR), read from UC-COA-006 when the user holds `account.read` |

**A2: An exempt customer** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Marks "Exento de IVA": "No. de constancia" and "Vigencia" become required, and the IVA debit account shows "No aplica" |

**A3: From a prospect's quote** (at Step 1) (slice 15a, web built 2026-12-07; UC-SAL-003 A13)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Solicitar cliente" on the issue page converting a prospect's quote opens `/socios/clientes?nuevo=si&nombre=&nit=`: the request's dialog opens with the prospect's name and NIT filled, editable, and the parameters leave the URL. Without `customer.create` nothing opens. The request follows the main flow (the customer is `PENDIENTE_VALIDACION` until approved, so the sale cannot name it yet) |

#### API Endpoint

`POST /api/v1/customers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the fields of the customer's shape with ids for the references; `segment` is required (T-AR); absent fields take the defaults of BR-CLI-003 (`customerType` `EMPRESA`, `idKind` `NIT`, `creditEnabled` false with `creditLimit` and `creditDays` 0, `vatExempt` false, `fiscalVerified` false, no accounts or dimensions).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "legalName": "Corporación Hotelera del Lago, S.A.", "tradeName": "Hotel del Lago", "nit": "5678123-4",
  "customerType": "EMPRESA", "segment": "INSTITUCIONAL", "contactName": "Luisa Mendoza", "email": "compras@hoteldellago.example",
  "creditEnabled": true, "creditLimit": 5000000, "creditDays": 30 }
```

**Sample Response** `201`, `Location: /api/v1/customers/{id}`, `ETag: "1"`: the customer with `code` `CLI-2026-000006`, `status` `PENDIENTE_VALIDACION`, `nit` `56781234`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-003-01 | Request on screen | The sales assistant of the second demo company | "Nuevo cliente", fill General (segment "Institucional" since T-AR) and Crédito, "Enviar a revisión" | The notice; the customer's page with its `CLI` code and "Pendiente de revisión" | The history shows the request by the assistant | e2e |
| TC-CLI-003-02 | Created with defaults | A new company (its consumer final holds CLI-…-000001) | `{ "legalName": "…", "nit": "5678123-4", "segment": "INSTITUCIONAL" }` | `201`, `Location`, `ETag: "1"` | Code `CLI-<year>-000002`; status PENDIENTE_VALIDACION; NIT normalised; `idKind` `NIT`, no employee code; the defaults of BR-CLI-003; round 1 `OPEN`, `step_count` 2, one `SUBMIT` by the caller | api |
| TC-CLI-003-03 | Audit event | none | Create a customer | `201` | One `audit_event` `customer.create` with `code`, `legalName`, `nit` in `after` | api |
| TC-CLI-003-04 | Invalid body | none | `{ "nit": "12-AB", "email": "x", "creditDays": 400, "customerType": "PARTICULAR", "status": "ACTIVO", "finalConsumer": true }` (`PERSONA` became a type with T-AR); then `nit` `CF`; then `customerType` `CONSUMIDOR_FINAL` | `400 VALIDATION_FAILED` each | `REQUIRED` on `legalName` and `segment`; `INVALID_FORMAT` on `nit` and `email`; `OUT_OF_RANGE`; `NOT_ALLOWED_VALUE` on the type; `UNKNOWN_FIELD` on `status` and `finalConsumer`; then `NOT_ALLOWED_VALUE` on `nit`, then on `customerType`; no number taken | api |
| TC-CLI-003-05 | NIT already used, leading zeros ignored | A customer with NIT `56781234`; a supplier with NIT `11112222` | `nit` `5678123-4`; `00-5678123-4`; `0004455667-k`; `000`, `0K`, `05`, `0CF`; `nit` `11112222`; then two requests at once with a new NIT | `400` with `NOT_UNIQUE` on `nit` twice; `201` with `nit` `4455667K`; `400 INVALID_FORMAT` each; `201`; of the two, one `201` and one `400` | The series' next number is not skipped; BR-CLI-002 as revised 2026-11-24 | api |
| TC-CLI-003-06 | Credit terms (BR-CLI-003) | none | `creditEnabled` true with `creditLimit` 0; true with `creditDays` 0; false with `creditLimit` 100; true with both above 0 | `400` with `OUT_OF_RANGE` on the field (`min` 1, then `max` 0); `201` | | api |
| TC-CLI-003-07 | Exemption needs its document (BR-SAL-007) | none | `vatExempt` true alone; true with the document only; false with `exemptionValidUntil`; true with both | `400` `REQUIRED` on both, then on the date; `400` `NOT_ALLOWED_VALUE`; `201` | | api |
| TC-CLI-003-08 | Accounts and dimensions | A grouping account, an inactive account, an inactive cost centre, an inactive branch; the `RECEIVABLES` role named | Each as the customer's | `400 VALIDATION_FAILED` | `REFERENCE_NOT_ALLOWED` on the grouping account; `REFERENCE_INACTIVE` three times; an unknown id `REFERENCE_NOT_FOUND` | api |
| TC-CLI-003-09 | The database keeps the shape | As the owner role | Insert a customer ACTIVO with no round; with code `CLI001`; with NIT `12-3` or `012345` (a leading zero, since 2026-11-24); a second row with `final_consumer` true; a row with NIT `CF` or type `CONSUMIDOR_FINAL` and `final_consumer` false; a consumer final with credit on or with an account of its own; set `final_consumer` on an existing customer; (T-AR, in place of slice 12d's associate) the consumer final made a `SOCIO` or given an employee code | The database refuses each | BR-CLI-001, BR-CLI-002 and BR-CLI-007 hold without the application | api |
| TC-CLI-003-10 | The receivables and sales accounts stand beside their role's, the IVA debit account is its role's (BR-CLI-012) | The V41 chart with no role named; then `RECEIVABLES` on 112010102, `SALES` on 411010101, `VAT_DEBIT` on 211020201, `ISR_WITHHELD` on 211020204 | Request with receivables 112010102 (no role yet); then receivables 112010101 (beside), 111010101 (outside); sales 411010201 (another group of sales); IVA debit 211020204 (another role's), 211020202 (beside: refused since 2026-11-24), 211020201 (the role's) with sales 411010101; change a receivables account to 111010101 and the IVA debit to 211020202 (UC-CLI-004) | `400` with `REFERENCE_NOT_ALLOWED` on the field alone; `201`; `400`; `400`; `400`; `400`; `201`; `400` twice | The refused change leaves the version; a bank account's ledger account, active or closed, beside the role's account is refused too: tested in `purchasing` (`CustomerBankLedgerApiTest`, the `SALES` role named on an asset account, since `treasury` is not reachable from `partners`' tests, as TC-PAY-003-31) | api |
| TC-CLI-003-11 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one customer; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-CLI-003-12 | No permission | A user with `customer.read` only | `POST /customers` | `403 AUTH_FORBIDDEN` | `params.permission` is `customer.create` | api |
| TC-CLI-003-13 | The segment, credit by segment and the employee code (T-AR, BR-CLI-013) | none | Each of the four segments; `ANTERIOR`; `OTRO`; `EMPLEADO` and `PUBLICO` on credit; `SOCIO` on credit with a code; `SOCIO` without a code; a code with spaces around it, then that code again; a code of 21 characters; the code in another company; two requests at once with one code | `201` four times; `400 NOT_ALLOWED_VALUE` on `segment` twice; `400 NOT_ALLOWED_VALUE` on `creditEnabled` with `params.segment`; `201` with `associate` true; `400 REQUIRED` on `employeeCode`; `201` with the code trimmed, then `400 NOT_UNIQUE` on `employeeCode`; `400 TOO_LONG`; `201`; one `201` and one `NOT_UNIQUE` on `employeeCode` | | api |
| TC-CLI-003-14 | A CUI in place of the NIT, for a person (T-AR, BR-CLI-002 as revised) | none | A `PERSONA` with `idKind` `CUI` and `0101 23456 7890`; the same CUI with hyphens; the same 13 digits as a NIT and as a CUI; 5, 14 digits, a letter; a CUI for an `EMPRESA`; `idKind` `DPI`; `q=0101 2345` | `201` with `nit` `0101234567890` and `idKind` `CUI`; `400 NOT_UNIQUE` on `nit`; `201` twice (unique per kind); `400 INVALID_FORMAT` on `nit` each; `400 NOT_ALLOWED_VALUE` on `idKind` twice; the CUI customer found | The leading zero kept | api |
| TC-CLI-003-15 | The database keeps the segments, the employee code and the CUI (T-AR) | As the owner and the application roles | A segment outside the five; an employee code with spaces, empty or over 20; an id kind outside the two; a CUI for a company, not of 13 digits, with a letter; a NIT with a leading zero; `EMPLEADO` or `PUBLICO` on credit; a CUI or an employee code used twice; the consumer final with a code; `ANTERIOR` set or inserted by the application role | `23514` (check) or `23505` (unique) each; the controls pass; the owner may write `ANTERIOR`, the application only leave it | `customer_segment_guard`'s message names `ANTERIOR` | api |
| TC-CLI-003-16 | The migration's backfill (T-AR) | A scratch database migrated to `20261209001400` with the consumer final, two associates (one awaiting approval) and two other customers (one under review, one on credit) | Run `V20261209001500__cli_customer_segment` | The consumer final `PUBLICO`, the associates `SOCIO`, the others `ANTERIOR`, all `NIT`; the version up by one on the rows it changed; `associate` gone; a new row without a segment refused (`23502`) | | api |
| TC-CLI-003-17 | Segment and employee code on screen (T-AR) | The sales assistant of the second demo company | "Nuevo cliente": "Empleado no asociado" (the credit select held on "De contado"), then "Empleado asociado" without a code, then with one, "Enviar a revisión" | The code asked for; the customer's page shows "Segmento: Empleado asociado" and its code | | e2e |
