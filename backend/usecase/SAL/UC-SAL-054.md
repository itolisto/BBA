### UC-SAL-054: Download the batch's workbook

**Goal:** Whoever prepares the store credit gets the workbook RR.HH. receives: one row per associate with its Código SAP and what to deduct, and in which RR.HH. writes back what it deducted.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-048; V270's export, L28914-L28928, and its template, L28951-L28954). The server writes an `.xlsx` of its own template with the JDK's `java.util.zip` (no dependency added) from the batch's immutable lines and the associates' codes and names: the same bytes every time while those are unchanged, so the file RR.HH. holds is the one a later download gives (entries in a fixed order with a fixed timestamp, 2026-01-01, no clock, no random value). V270's embedded workbook (L28899) is not copied. The template, sheet `PLANILLA`:

- the title in `A1`, `B3` "Planilla" with `C3` "Condensado para RR. HH.", `B5` "Período" with `D5` the period as `YYYY-MM` and `K7` "Planilla" with `L7` the batch id, which the return's check reads back (UC-SAL-055, `reason` `PERIOD` and `BATCH`);
- row 9 the headings: `A9` "No.", `B9` "Código SAP", `C9` "Asociado", `D9` "Código de cliente", `E9` "Facturas", `F9` "Atrasos", `H9` "Abarrotes", `I9` "Souvenirs" and `J9` "Total"; from row 10 one row per associate in customer-code order: its number, the SAP code (the customer's code when it has none), name, customer code, the number of invoices in its lines, the arrears (what falls due before the month) and the amounts sent, in quetzales with two decimals as numbers; there is no total row;
- RR.HH. writes what it deducted in `H` and `I` of the same rows and sends the file back; the web reads `D5`, `L7` and, from row 10, `B`, `H` and `I` into the body of UC-SAL-055.

Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | "Descargar planilla emitida" on the batch (UC-SAL-052), or right after the emission |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes; no event is audited (a read).

**Rules:** BR-SAL-048, BR-APR-005

**Prototype:** V270's export workbook (L28914-L28928, headings L28951-L28954). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit-batches/{id}/file` |
| 2 | System | In one read-only transaction reads the batch and its lines |
| 3 | System | Groups the lines per associate (the Código SAP and legal name read from the customers) and writes the workbook in memory: `[Content_Types].xml`, the relationships, `workbook.xml`, `styles.xml`, `sheet1.xml` (`PLANILLA`) with inline strings, in that order, each entry stamped 2026-01-01 |
| 4 | System | Answers `200` with the bytes, `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` and `Content-Disposition: attachment; filename="planilla-descuentos-YYYY-MM.xlsx"` |
| 5 | Web | The browser saves it |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: The same bytes** (at Step 3): the file does not depend on the state of the batch (`EMITIDA` or `APLICADA`), on later changes of the plans or on the time of the request; two downloads are equal byte for byte (BR-SAL-048). A change of an associate's code or name between two downloads changes the rebuilt file: the lines keep no copy of them (the approved list's table; a call to settle, "T-AR A2 calls").

**A2: Text in cells** (at Step 3): every text cell is an inline string, never a formula (a name or a code starting with `=`, `+`, `-` or `@` stays text), and the XML special characters are escaped. An associate with no SAP code is listed with its customer code and cannot be matched by the return (UC-SAL-055 `UNKNOWN`).

#### API Endpoint

`GET /api/v1/store-credit-batches/{id}/file`: synchronous, read-only; a file (`API_CONVENTIONS.md`, section on files; a few tens of KB). No `If-Match`, no `Idempotency-Key`, no list.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-054-01 | The workbook's cells (A1, BR-SAL-048; with TC-SAL-054-03) | An emitted batch of the two associates and a third with no SAP code | `GET /api/v1/store-credit/batches/{id}/file` | `200`, `.xlsx` | `Content-Disposition` names `planilla-descuentos-<month>.xlsx`; the package holds exactly the six parts, the sheet is `PLANILLA`; the cells `B3` and `C3`, the period at `B5` and `D5`, the batch id at `K7` and `L7`, the headings of row 9 (No., Código SAP, Asociado, Código de cliente, Facturas, Atrasos, Abarrotes, Souvenirs, Total; `G9` empty); from row 10 one row per associate in customer-code order with the SAP code (the customer's code for the one with none), name, invoices, arrears and the amounts as numbers in quetzales with two decimals under the amount style (1000.00, 100.00, 1100.00); no total row and no formula | api |
| TC-SAL-054-02 | Byte-identical (A1) | An emitted batch of two invented associates | `GET` twice; `GET` as an applier; `GET` as a user with `sale.read` only | `200`, the content type of an `.xlsx`; `200`; `403 AUTH_FORBIDDEN` | The answer starts with the zip signature `PK`; the two downloads are equal byte for byte | api |
| TC-SAL-054-03 | Text is never a formula in the workbook (A4) | Two associates whose name or SAP code begins with `=`, `+`, `-` or `@` or holds markup | `GET` the file; `PUT` a return that uses those SAP codes | `200` | Each such text is an inline string stored as is (`=HYPERLINK(...)`, `@SUM(1+1)`, `+DEMO-T001`), the XML escapes `<`, `>` and `&`, the sheet has no formula; the return reads the same codes back | api |
| TC-SAL-054-04 | Not found, another company's batch and the permission (E1, E2, A1) | An emitted batch; a second company | `GET` the file as the second company; of an unknown id and of `not-a-uuid`; as `sale.read` only; as `store_credit.prepare` only; with no session; before and after the application | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED`; `200` | The `403` carries `params.permission` `store_credit.read`; the file is byte-identical before and after the batch is applied | api |

---
