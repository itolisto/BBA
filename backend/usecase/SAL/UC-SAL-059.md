### UC-SAL-059: The ledger per associate as an Excel workbook

**Goal:** Whoever prepares or audits the store credit takes one associate's ledger (UC-SAL-058) as a workbook, to file it or to send it.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-049; V270's "Descargar cédula en Excel", L29165-L29179). The same figures as UC-SAL-058 for the same `month` and `customerId`, written server-side with the JDK's `java.util.zip` as UC-SAL-054 writes the batch's (a fixed order and timestamp: the same request gives the same bytes). The sheet `CEDULA`: `A1` the title "Cédula analítica de descuentos por planilla"; `A2` "Asociado" with its name in `B2`, `A3` "Código SAP" with the code in `B3` (the customer's code when it has none) and `A4` "Hasta el mes" with `YYYY-MM` in `B4`; from row 6 one block per group, "Abarrotes" then "Souvenirs": its title, the headings Factura, Fecha de compra, Compra (Souvenirs only: Primera, Segunda, "{n}ª" or Plazo anterior), Cuota (`k de n`), Vencimiento, Cuota programada, Pagado and Pendiente, and one row per schedule line in the order of the ledger; then "Pagos aplicados" with the headings Planilla (batch month), Recibo, Fecha, Factura, Rubro, Importe and Estado and one row per payment. Amounts in quetzales with two decimals as numbers; text, dates included, as inline strings, never formulas (UC-SAL-054 A2). There is no total row. The A4-landscape print is the web's, not an endpoint. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | "Descargar cédula en Excel" on the tab "Cédula analítica" |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes; no event is audited (a read).

**Rules:** BR-SAL-049, BR-APR-005

**Prototype:** V270 `PlanillaBBA`: "Descargar cédula en Excel" (L29165-L29179) with the purchase's label (L28998). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit/ledger.xlsx?month=&customerId=` |
| 2 | System | Validates the parameters as UC-SAL-058 (E2, E3) and reads the ledger in one read-only transaction |
| 3 | System | Writes the workbook in memory as UC-SAL-054 does |
| 4 | System | Answers `200` with the bytes, `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` and `Content-Disposition: attachment; filename="cedula-{código SAP, or the customer's code}-YYYY-MM.xlsx"` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`: as UC-SAL-058 E2.

**E3: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`: `404` as UC-SAL-058 E3.

#### API Endpoint

`GET /api/v1/store-credit/ledger.xlsx`: synchronous, read-only; a file (a few tens of KB). Parameters as UC-SAL-058; no `If-Match`, no `Idempotency-Key`, no list.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-059-01 | The workbook (BR-SAL-049) | The associate of TC-SAL-058-01 | `GET /api/v1/store-credit/ledger.xlsx?month=&customerId=` | `200`, the `.xlsx` content type | The answer starts with the zip signature `PK` and is larger than 100 bytes | api |
| TC-SAL-059-02 | Text is never a formula in the ledger's workbook, and its blocks (A3, BR-SAL-049) | An associate whose name and SAP code begin with `=` and hold markup; a first purchase with Souvenirs in 4 instalments | `GET /api/v1/store-credit/ledger.xlsx?month=&customerId=` | `200`, `.xlsx` | The sheet is `CEDULA`; the name at `B2`, the code at `B3` and the month at `B4` are inline strings stored as is and the XML escapes them; no formula; the blocks are `Abarrotes` at `A6` (headings in row 7, its line `1 de 1`, scheduled and left 1000.00 with paid 0.00 and no due month in C), `Souvenirs` at `A10` (rows 12 to 15, `Primera`, `1 de 4` to `4 de 4`, 100.00 each) and `Pagos aplicados` at `A17` with its headings in row 18 and no payment yet | api |
| TC-SAL-059-03 | The workbook's parameters, customer, company and permission (E1 to E4, A2) | An associate; a second company; a customer that is not a `SOCIO`; an associate with no SAP code | `GET .xlsx` with the same bad parameters as TC-SAL-058-05; another parameter; an unknown customer; a customer that is not a SOCIO; another company's; as `sale.read` only; with no session; for the associate with no SAP code | `400 QUERY_PARAM_INVALID`; `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED`; `200` | The file is named `cedula-<SAP code>-<month>.xlsx` (the customer's code when there is no SAP code, which is also the code in the sheet); the `403` carries `params.permission` `store_credit.read` | api |

---
