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

---
