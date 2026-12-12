### UC-TRE-014: Bank reconciliation report

**Goal:** The user prints or downloads the month's reconciliation of a bank account (estado de conciliación bancaria), for the accountant and the auditor.

**Description:** For one bank account and month: the bank's final balance, plus the deposits in transit (book debits not on the statement), less the cheques and payments not yet cleared (book credits), less the bank's credits not in the books, plus the bank's debits not in the books, equals the book balance at the month end; each group with its items (date, document or line, reference, description, amount). A `CERRADO` month answers its frozen close (the latest after a reopening); an `ABIERTO` month answers the live figures marked as a draft (`final` false). JSON for the screen, CSV with `Accept: text/csv` (the rules of `UseCase-FIN.md`, "Common to every report": UTF-8 with BOM, Spanish headers, amounts as decimal text, formula cells escaped, `report.export` audited), and print by the web. Its layout follows the groups below until the accountant answers a-35 (a format required by the auditors). **10a-2** (designed and built 2026-11-27; tested under UC-POS-010, TC-POS-010-16, and UC-SAL-011, TC-SAL-011-08): a deposit correction and a cheque's return are book items of the bank's ledger account like any other, dated the day they are recorded and never voiding the deposit's or the receipt's entry, so a month already closed keeps its figures; until matched, a credit of the bank (a `FALTANTE`, an `OTRA_CUENTA` on the deposit's account, a return) is listed under `CHEQUES_EN_CIRCULACION` and a debit (a `SOBRANTE`, an `OTRA_CUENTA` on the other account) under `DEPOSITOS_EN_TRANSITO`. A deposit the bank never credited and its `FALTANTE` (or a deposit moved whole to another account and its `OTRA_CUENTA`) are matched together without a line (UC-TRE-011 A5, the user's decision of 2026-11-27), after which both are listed apart under "Partidas compensadas sin línea del banco" (`offsetMatches`, below) and in no group; until then both stay listed, cancelling out. **Partidas compensadas sin línea del banco** (the user's decision of 2026-11-27 on the security review's M1): the answer's `offsetMatches` lists the statement's live matches of book items alone (`line_count` 0), oldest first, each `{ matchId, createdAt, items: [{ date, number, reference, description, amount (signed cents, debit less credit), entryId, lineNo, entryStatus }] }`, its items in the books' order; outside the four groups and the difference (its items are matched and add up to zero). It is derived from the statement's matches for an open and a closed month alike, not from the close's frozen rows: a match is removed only while its statement is `ABIERTO` (UC-TRE-023), so a `CERRADO` statement's are those of its last close, and no stored snapshot changes. The CSV adds their rows after the groups, Grupo "Partidas compensadas sin línea del banco", amounts signed; the web shows and prints the group. Tested by TC-TRE-011-11 (a draft and a closed month, JSON and CSV) and TC-TRE-011-15. **Permission** (Claude's choice, approved with the use cases 2026-11-26): `bank.read`, not `report.read`: it lists the bank's lines and the bank account's book items, which the reconciliation's readers see; `CONTADOR` does not hold `bank.read` today.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | "Estado de conciliación" on a statement's page; "Imprimir" or "Descargar CSV" |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read. A CSV download writes the `audit_event` `report.export` with `bank-reconciliation` and its parameters.

**Rules:** BR-TRE-012, BR-APR-005

**Prototype:** none: the sketch has no report.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Estado de conciliación" |
| 2 | Web | Sends `GET /api/v1/reports/bank-reconciliation?bankAccountId=…&year=…&month=…` |
| 3 | System | Validates the parameters; reads the statement under RLS: its frozen figures and items when `CERRADO`, the live ones otherwise |
| 4 | System | Answers `200` with `{ bankAccount, year, month, status, final, closingBalance, bookBalance, groups: [{ code, total, items: [...] }], offsetMatches: [...], difference, closedAt, closedByName }`; groups `DEPOSITOS_EN_TRANSITO`, `CHEQUES_EN_CIRCULACION`, `CREDITOS_BANCO_NO_REGISTRADOS`, `DEBITOS_BANCO_NO_REGISTRADOS` |
| 5 | Web | Shows the report with its print layout (company, bank account, month, "Borrador" while open) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing or malformed `bankAccountId`, `year` or `month`, or an unknown parameter: `400` with `params.param` |

**E3: No statement for the month** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account has no live statement for the month, or is another tenant's: `404` |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same request with `Accept: text/csv` |
| 2 | System | Answers the file `conciliacion-<cuenta>-<año>-<mes>.csv`: one header block (Cuenta bancaria, Mes, Saldo según banco, Saldo según libros, Estado) and one row per item with Grupo, Fecha, Número, Referencia, Descripción, Monto; writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/bank-reconciliation`: synchronous, served by `treasury` (as the sales book by `sales`). Query: `bankAccountId`, `year`, `month`, all required. Not paginated: a month's outstanding items are bounded (the account's unmatched lines and unmatched book items, a few dozen in a reconciled account) and listed whole. Items in each group by date, then number or position, then id. `Accept: application/json` or `text/csv`.

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-014-01 | Report on screen | The statement the spec closes in TC-TRE-013-01 | "Estado de conciliación" | The four groups and both balances | "Imprimir" opens the print layout | e2e |
| TC-TRE-014-02 | A closed month is frozen | The close of TC-TRE-013-02; afterwards an outstanding deposit voided (it was unmatched) | `GET` | `200` | `final` true; the groups as at the close: the voided deposit still listed under `DEPOSITOS_EN_TRANSITO`; the totals add up: bank + deposits − cheques − bank credits + bank debits = book balance | api |
| TC-TRE-014-03 | An open month is a draft, CSV | An open statement | `GET`; `Accept: text/csv` | `200` with `final` false and live figures; the CSV | The CSV's BOM, Spanish headers, amounts as `1234.56`, a description beginning with `=` prefixed by an apostrophe; one `report.export` | api |
| TC-TRE-014-04 | Parameters, isolation, permission | none | No `month`; `month=13`; `foo=1`; a month with no statement; A's bank account as B; as a user without `bank.read` | `400 QUERY_PARAM_INVALID` three times; `404` twice; `403` with `bank.read` | | api |
