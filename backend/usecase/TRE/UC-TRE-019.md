### UC-TRE-019: See a bank statement

**Goal:** The user reads a month's statement and how far its reconciliation has gone.

**Description:** Returns the statement's shape: its figures live while `ABIERTO` (the book balance read now through `ledger.api.AccountLines.balance`, the outstanding totals over its lines and the account's book items), frozen once `CERRADO`. The page "Conciliación {cuenta} {mes}" shows the header (cuenta, mes, estado, saldo inicial, líneas, saldo final calculado, último saldo del banco and its difference when the lines carry balances, saldo según libros, partidas pendientes), and three tabs: "Pendientes" (the pending lines, UC-TRE-020, beside the pending book items, UC-TRE-021, with "Conciliar", "Sugerencias" (UC-TRE-022), "Registrar movimiento" and "Registrar liquidación de tarjetas" on a line, for who may), "Conciliadas" (the live matches with "Desconciliar", UC-TRE-023), "Descartadas"; and the actions "Importar más líneas" (UC-TRE-009), "Cerrar conciliación" (UC-TRE-013), "Reabrir conciliación" (UC-TRE-024, for a holder of `bank.approve` on the last closed month, disabled for its closer), "Estado de conciliación" (UC-TRE-014).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a statement from the list or from a bank account's page |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-TRE-012, BR-APR-005

**Prototype:** the sketch's header "Conciliación Bancaria", "Diseño de revisión: movimiento bancario ↔ documento / registro contable, sin duplicar contabilización" (`reconciliation` L5334): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a statement |
| 2 | Web | Sends `GET /api/v1/bank-statements/{id}` |
| 3 | System | Reads the statement under RLS with its bank account, its previous, its counts and its figures |
| 4 | System | Answers `200` with its shape and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-statements/{id}`: synchronous. Answers the statement's shape; `ETag` is the version.

**Counts:** COUNT bounded by the statement (justified: a statement holds at most a few thousand lines, read when a person opens it, through `bank_statement_line_statement_idx (tenant_id, statement_id, status)`; a stored counter would make every match write the line's own statement, a closed one included for a carried line). The outstanding book totals are one aggregate over the bank account's unmatched book items (`account_book_lines` anti-joined with `bank_match_item`, "Entities").

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-019-01 | Page on screen | A statement the spec imports with three lines, one matched | Open it | The header's figures; "Pendientes" with two lines; "Conciliadas" with one | The auditor sees no "Conciliar", "Importar" or "Cerrar" | e2e |
| TC-TRE-019-02 | Live and frozen figures | An open statement; then a book item posted on the account; then the month closed; then a payment dated in the month posted afterwards | `GET` after each | `200` each | The open statement's `bookBalance` and `outstanding.bookCredits` move with the new item; once closed they stay as frozen while the later payment is outstanding in the next month's statement; `difference` the last running balance less the opening and the lines (100 when a line of 100 is left out of the import), 0 once closed; `previous` and `canMatch` as BR-TRE-011 | api |
| TC-TRE-019-03 | Not found, isolation, permission | A statement of tenant A | As B; a random id; `abc`; as a user without `bank.read` | `404` three times; `403` with `bank.read` | | api |
