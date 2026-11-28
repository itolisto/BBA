# Use cases

One file per module (`UseCase-<module>.md`). Ids (`UC-XXX-NNN`) are stable and never reused: a removed use case keeps its number. **A use case and its endpoint are one unit: no endpoint without a use case, no use case without an endpoint.** In the design phase the `API Endpoint` section is the proposed contract.

Format adapted from residentialview-backend, plus business-rule links (`backend/rules/`).

## File template

```markdown
# UseCase-<module>

## Module Overview
## Entities            (table of the tables the module owns, optional relationships)
## Actors
## Prototype parity  (one table per screen group of the prototype, see Rules)
---
## Use Cases by Actor  (one `### <Actor> Use Cases` table per actor: | UC ID | Use Case | Endpoint | Permission | Rules |)
---
## Use Cases

### UC-XXX-NNN: Title
**Goal:** …   **Description:** …
| Field | Value |  (Primary Actor, Trigger)
**Preconditions:** …   **Postconditions (Success):** …
**Rules:** BR-XXX-NNN, BR-YYY-NNN      (every rule this use case enforces)
**Prototype:** VISTAS.x (L1234)        (where the prototype does it, if it does)
#### Main Success Scenario (Basic Flow)    (| Step | Actor/System | Action |)
#### Error Flows          (**E1: name** (at Step N) [api] `ERROR_CODE` (BR-XXX-NNN), each with a step table)
#### Alternative Flows     (**A1: name** …; only when there are some)
#### API Endpoint          (+ Headers Required, Path/Query Parameters, Sample Request / Response)
#### Test Cases           (| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |)

---
## Implementation Status
## Error Codes Used
## Permissions Summary
```

## Rules

- A use case section starts at its `### UC-XXX-NNN: Title` heading. One heading may document several ids (`### UC-SUP-003..004: …`).
- Put a use case under the section of the actor that calls it, matching the "Use Cases by Actor" tables at the top of the file.
- Heading names are fixed: `Error Flows` (not "Error Cases"), `Main Success Scenario (Basic Flow)`, `Error Codes Used`, `Permissions Summary`.
- Flows are written `**E1: name** (at Step N)` / `**A1: name**` on their own line; the scope marker ` [api]` goes at the end of that line, then the rule the flow protects in parentheses.
- Every error flow that exists because of a business rule cites it. A rule that no use case enforces is a gap; a use case citing a missing rule is an error.
- Error flows name the **error code** the API returns (registry: `backend/ERROR_CODES.md`), never message text; sample responses use `code`, `params`, `fieldErrors` as in `backend/CLAUDE.md`, "Errors are codes, not text". `Error Codes Used` lists the codes with their HTTP status.
- A use case that returns a list documents its **default sort and the sortable-field whitelist** in `API Endpoint`, and has test cases for the default order and an invalid sort field (`backend/CLAUDE.md`, "Lists always have a sort").
- A use case that returns a list or a count adds a `**Counts:**` line to `API Endpoint`: `counter <table.column>`, `COUNT (justified: reads/writes/size)`, or `none (hasNext)` (`backend/CLAUDE.md`, "Counts: stored counters over COUNT(*)"). A use case that writes counted rows has a test case "counter matches after create, void and bulk operations".
- `API Endpoint` states only what differs from `backend/API_CONVENTIONS.md`, and always says: the list **pagination mode** (offset or cursor) and **filter whitelist**; whether it needs **`If-Match`** (every PATCH, DELETE and action does); whether **`Idempotency-Key`** is required; and whether it is **synchronous or an async job**. A use case that writes adds test cases "stale `If-Match` gives 412 `VERSION_CONFLICT`" and, where the key is required, "replayed `Idempotency-Key` returns the same response".
- The `Permission` column cites a code from `backend/PERMISSIONS.md`; a new permission is added there in the same change.
- A write that changes business data says that it writes an `audit_event` (ADR-0010) and has a test case that the event exists with the actor and the changed fields.
- Before writing or changing a use case, search `backend/rules/`. New or conflicting rules go through the `add-business-rule` skill.
- **Prototype parity.** A module file written or extended from 2026-11-20 has a `## Prototype parity` section: for each prototype screen the module ports, a table `| Prototype (element and line) | Here | Status |` with every field, column, filter, button, validation, status and logged event of the winning definition. Status is `same`, `deliberate: <reason or rule>` or `deferred: <prefix>`. A later change that delivers a deferred row updates it; a deferral to a prefix that is already implemented is a warning of `scripts/contract-check.py`. Files written before that date get the section when they are next extended.

## Scope markers

| Marker | Meaning |
|---|---|
| `Layer` last column of Test Cases: `e2e` / none | the web e2e suite covers it through the UI |
| `Layer = api` | an API contract only a backend test can send (no token, foreign tenant id, out-of-range value, request shape the screens never send) |
| ` [api]` at the end of an `**E#:**` / `**A#:**` line | same as `api`, for a flow |
| `**Clients:** api` line in a use case | the whole use case is API-owned (system or cross-cutting rule no screen reaches) |

Tenant isolation (ADR-0004): every module needs an `api` test case "id of another tenant gives 404".

## Module index

`Not started` unless the row says otherwise; `first slice` means only the use cases of the first slice are written. Prototype pointers come from the V52 inventory (line numbers approximate; verify with `prototype-scout`).

| Prefix | Module | Prototype | Status |
|---|---|---|---|
| UC-AUTH | Auth, users, RBAC | login L518, `installLogin28` L6900, `PROFILES27` L6768, `VISTAS.seguridadUsuarios` L6817 | UC-AUTH-001..004 implemented (backend and web): sign-in and session; UC-AUTH-005..014 implemented (backend and web, 2026-11-20): users, invitations, password reset and change, profiles |
| UC-ORG | Company profile | `ENT` L2558 | Not started: the company profile waits for increment 7 (FEL). Regions and branches are UC-DIM |
| UC-COA | Chart of accounts (V41 9-digit, drawers) | `astraNomenclaturaOficialV41` L11235, `renderSide41` L11520 | Implemented (first slice, backend and web): UC-COA-001..004, read and control settings. UC-COA-005, a company's own sub-accounts (2026-11-20); UC-COA-006..007, the system accounts (2026-11-20) |
| UC-PER | Accounting periods | `ledgerPeriods` L2913, `cerrarPeriodo` L2337, `abrirPeriodo` L2343 | Implemented (first ledger slice, backend and web): UC-PER-001..004, list, open a year, close, reopen |
| UC-JRN | Journal entries and books | `crearPartida` L2848 (the override; L718 is dead), `partidaManual` L8448, `ledgerSaveJournal` L7430 | Implemented (first ledger slice, backend and web): UC-JRN-001..004, post, list, get, void; the books are UC-FIN-002 and UC-FIN-003; since increment 6a (built 2026-11-22) other modules post through `ledger.api.Postings` and an entry with a document is voided from it (UC-JRN-004 E10) |
| UC-NUM | Number series (TIPO-YYYY-NNNNNN per type and year) | `correlativo()` L705 | Implemented (backend and web): UC-NUM-001, the read-only list of the series |
| UC-FIN | Books and financial statements | `renderBC` L12219, `renderDI` L12239, `renderMA` L12267, `renderER` L12181, `renderBG` L12190, `equityRender` L3825 | Implemented (backend and web): UC-FIN-001..006, trial balance, journal book, general ledger, income statement, balance sheet, changes in equity |
| UC-SUP | Suppliers and their approval | `VISTAS.proveedores` L7648, `bba37SupplierForm` L7629, `bba21Validate` L6828 | UC-SUP-001..009 implemented (backend and web, 2026-11-21); UC-SUP-008 E5 (`SUP_HAS_BALANCE`) backend and web with increment 6c-1 (2026-11-23); UC-SUP-001/002 revised with the payables balance, "Saldo CxP" and the supplier's invoices (2026-11-23) |
| UC-CLI | Customers and their approval | `VISTAS.clientes` L6982, `bba29ClientForm` L6989, `bba29ReviewClient` L6997, `VISTAS.aprobacionClientes` L6996 | UC-CLI-001..009 designed (2026-11-24, increment 7a, module `partners`, package `partners.cli`, web area `partners`), implemented, backend and web (2026-11-24): the customer master, its approval (ADR-0017, amendment 4), stop and reactivation, and the consumer final; the receivables balance on the list and the page, "Facturar", and the refusal to stop with a balance (UC-CLI-008 E5) designed with UC-SAL (7b-1, 2026-11-24), built with it (backend and web, 2026-11-25) |
| UC-APR | Approval plans | `PLANS27` L6788, L6239 | Not started |
| UC-PUR | Purchasing (POs, supplier invoices) | `orders()` L7313, `bba34NewPO` L7315, `bba34POReview` L7317, `bba34POApprove` L7318, `bba34POReject` L7319, `approvalRule` L7285; invoices L7709 | UC-PUR-001..009 implemented, backend and web (2026-11-23, increment 6b): purchase orders, their approval by level (ADR-0017, amendment 2) and cancellation. UC-PUR-010 implemented, backend and web (2026-11-23, increment 6c-1): a supplier's orders open for invoicing; with it, the invoiced statuses in UC-PUR-001, the order's invoices and invoiced quantities in UC-PUR-002, the refusal of UC-PUR-009 and two checks of the order's status guard. Supplier invoices are UC-PAY |
| UC-PAY | Supplier invoices, payables, payments, ISR withholding | `invoicesView` L7731, `invoiceWorkspace20` L6049, `postInvoice20` L6053, `apView` L3792, `dueInfo` L3791; Retenciones ISR L5934 | UC-PAY-001..005 implemented, backend and web (2026-11-23, increment 6c-1, module `purchasing`, package `purchasing.pay`, web area `purchasing`): supplier invoices (list, page, record, void) and the payables aged by supplier; UC-PAY-006..011 implemented, backend and web (2026-11-23, increment 6c-2): supplier payments (list, page, prepare, approve, void, reject), with changes to UC-PAY-001/002/004/005, UC-SUP-002, UC-TRE-002/004 and UC-JRN (built); ISR withholding later |
| UC-SAL | Sales, FEL invoicing, notes | `VISTAS.ventas` L11081 (L3120, `tablaVentas` L3377), `verVenta` L3115, `VISTAS.pos` L1421, `registrarVenta29` L7006, `anularVenta` L1018, `salesBook` L5289 | UC-SAL-001..005 designed (2026-11-24, increment 7b-1, module `sales`, package `sales.sal`, web area `sales`), implemented, backend and web (2026-11-25; the FEL api tests in `integrations`, beside the simulated certifier): sale invoices (list, page, issue with FEL certification per ADR-0018 and its amendment 1, void, the sales book at `/api/v1/reports/sales-book`, its screen in the area `reporting` at `/reportes/libro-de-ventas`), with changes to UC-CLI-001/002/008 (the customer screens' balances and "Facturar" built too), UC-PER-003, UC-INV-003/007, UC-JRN-001/003, UC-PAY-004 (BR-INV-012 widened); UC-SAL-006..010 designed (2026-11-25, increment 7b-2, package `sales.rec`, web area `sales`), implemented, backend and web (2026-11-25): the receivables aged by customer (`/api/v1/receivables`, screen `/ventas/cuentas-por-cobrar`) and the customers' receipts (list, page, record, void; screens under `/ventas/cobros`), with changes to UC-SAL-001/002/004, UC-CLI-002/008, UC-JRN-001/003/004 and UC-TRE-002/004; UC-SAL-011..012 designed (2026-11-27, increment 10a-2): a returned cheque (the receipt `DEVUELTO`, the sales reopened) and the void of its record, with changes to UC-SAL-006/007/008/010; backend implemented (2026-11-27, 10a-2 stage 2: `receipt_return`, `POST /api/v1/receipts/{id}/return` and `/return/void`, `receipt.return`), web implemented (2026-11-27: the receipt's page and its dialog, "Cheque devuelto" on a statement's debit line; departures in `UseCase-SAL.md`, "Web of 10a-2"); notes with 7c |
| UC-BIL | Batch billing | L8510/L8748 | Not started |
| UC-POS | Point of sale and cash sessions | `VISTAS.caja` L1976, `abrirCaja` L1191, `cerrarCaja` L1218; `pos38` L10757-11020 (`cashOpen38` L10990, `deposit38` L10993, `closeCash38` L10994), effective `VISTAS.pos38` L11060 | UC-POS-001..006 designed (2026-11-26, increment 7d, module `sales`, package `sales.pos`, web area `sales`), implemented (backend and web, 2026-11-26): cash sessions (list, page, open, deposit, close with its difference posted, void of a deposit), with the counter "Punto de venta" over UC-SAL-003 and changes to UC-SAL-001..004, UC-SAL-007..010, UC-COA-006/007 (two system roles), UC-JRN-001/003/004, UC-TRE-004 and UC-TRE-007 (the cash account refused as a bank movement's other side); fix round of 2026-11-26: UC-POS-007 (review of a close above the company's limit), UC-POS-008 and UC-POS-009 (the limit), implemented (backend and web), with changes to UC-POS-001..006, UC-COA-007 (one role per account), UC-SAL-003/009 (`cash.operate` rechecked), UC-JRN-003, UC-PER-003; UC-POS-010..011 designed (2026-11-27, increment 10a-2): the correction of a closed session's deposit (another bank account, less or nothing, more) and its void, with changes to UC-POS-002/004/006 and UC-TRE-011/012/014/015/021; backend implemented (2026-11-27, 10a-2 stage 1), web implemented (2026-11-27: the session's page with "Corregir depósito" and "Anular corrección", "Corregir depósito de caja" on a statement's line; departures in `UseCase-POS.md`, "Web of 10a-2") |
| UC-TRE | Treasury, bank accounts, bank reconciliation, cash flow | Caja y Bancos, no bank-account master (`bankOptions` L5833) | UC-TRE-001..004 implemented (backend and web, 2026-11-21, increment 5): the bank-account master, list, page, create, change; UC-TRE-005..008 implemented (backend and web, 2026-11-22, increment 6a): the bank's own movements (deposit, bank notes, transfer between own accounts), each posted at once through `ledger.api.Postings` and voided from itself; UC-TRE-009..025 designed and built (2026-11-26, increment 10a, packages `treasury.rec` and `treasury.card`, web area `treasury`): bank statements (import from CSV or typed, list, page, lines, book items, discard), their reconciliation (match, suggestions, unmatch, a movement recorded from a line, close, reopen, the report `/api/v1/reports/bank-reconciliation`) and card settlements (record, list, page, void), with changes to UC-TRE-002/008, UC-PAY-010, UC-SAL-004/010, UC-POS-006, UC-JRN-004 (a void refused while its entry is matched in a closed reconciliation, BR-TRE-013) and UC-COA-006/007 (the role `CARD_FEES`); UC-TRE-009..013 and UC-TRE-019..025 backend implemented (2026-11-26, increment 10a stage 1, package `treasury.rec`: statements, matches, close and reopen, the void hold `ledger.api.EntryVoidHolds`); UC-TRE-014..018 backend implemented (2026-11-26, increment 10a stage 2, packages `treasury.card` and `treasury.rec`: the card settlements and the reconciliation report; with the stage-1 follow-ups: an inactive account without movements takes no statement, the first statements of an account serialised, a cash deposit's reconciliation state on UC-POS-002); web implemented 2026-11-27 (the screens "Conciliación bancaria", "Importar estado de cuenta", the statement's page, "Estado de conciliación bancaria", "Liquidaciones de tarjetas"; UC-TRE-009..025 implemented, backend and web); increment 10a-2 (designed 2026-11-27): BR-TRE-016 widened to `sales`' deposit corrections and cheque returns recorded from a line, `treasury.api.StatementPostings` (the line's claim recommended), UC-TRE-011 A5 (book items alone whose total is zero, the user's decision 2026-11-27), with changes to UC-TRE-011/012/014/015/021 tested under UC-POS-010 and UC-SAL-011; stage 1 backend implemented (2026-11-27): the claim per line (`bank_statement_line_claim`, replacing the pairwise guards of the fix round of 10a), `StatementPostings`, UC-TRE-011 A5 (TC-TRE-011-11..13); stage 2 (2026-11-27): the claim admits `RECEIPT_RETURN`, a cheque's return recorded from its line and matched at once (UC-SAL-011); web (2026-11-27): "Conciliar sin línea del banco" (A5) and the two documents recorded from a line |
| UC-INV | Inventory | `VISTAS.productos` L1787, `VISTAS.inventario` L1854, `ledgerInventoryBook` L2897, `VISTAS.traspasos` L2699, `moverInventario` L846 | UC-INV-001..011 implemented (backend and web, 2026-11-21, increment 5): products and prices, stock per branch, kardex, inventory book, transfers between branches; the purchases' kinds `COMPRA` and `ANULACION_COMPRA` in the kardex and the book with increment 6c-1 (backend and web, 2026-11-23); opening stock, adjustments and counts not written yet (increment 6) |
| UC-AST | Fixed assets | Activos Fijos | Not started |
| UC-PRL | Payroll | L4579 | Not started |
| UC-INT | Integrations (SAT/FEL, Banguat FX) | `VISTAS.partidasMasivasSAT` L7919 (`analyze` L7832-7845, v44 L8091-8149, v47 L8318-8346; SAT25 L6622 is dead), Banguat L7192 | UC-INT-001..006 implemented (backend and web) (designed 2026-11-27, increment 10b; UC-INT-001, 002, 003 and 006 backend 2026-11-27, stage 1; UC-INT-004 and 005 backend 2026-11-28, stage 2; the web 2026-11-28, with the invoice form of UC-PAY-003 moved to `@bba/widgets`; its fix round, backend and web, 2026-11-28; module `integrations`, package `integrations.dte`, web area `integrations`, routes `/integraciones/dte-recibidos`): the DTEs received, imported from SAT's "DTE recibidos" CSV read in the browser by header name (batches, rows analysed on each read), each recorded as a regular supplier invoice through the new `purchasing.api` (UC-PAY-003 unchanged), one at a time prefilled or the ready ones in bulk as one-line expense invoices, or discarded; the simulated FEL certifier lives here since 7b-1 (ADR-0018); Banguat not started |
| UC-REP | Reporting | Centro de Reportería `reportCenter` L5307 (a static index, not ported: the menu), `purchaseBook` L5272, `bbafRegion` L4081, `bbafBusinessLine` L4092 | UC-REP-001..002 designed (2026-11-28, slice 11a-1, module `reporting`, package `reporting.rep`, web area `reporting`): the purchases book of a month (`/api/v1/reports/purchase-book`; with it, the user's decisions of 2026-11-28: `supplier_invoice` gains a required DTE type (inferred and marked for the invoices recorded before) and copies of the supplier's NIT and name, UC-PAY-003 and UC-INT-004/005 changed, designed, tested as TC-REP-001-07..14) and the result by dimension for a range of months (`/api/v1/reports/results-by-dimension`; read from the journal lines, the index and the plan measured at build). Slice 11a-2 (the home dashboard, the board view, the control centre) waits for the KPIs' written definitions |
| UC-AUD | Audit log | `VISTAS.bitacora` L2360 | UC-AUD-001..002 implemented (backend and web, 2026-11-20): the log and one event |
| UC-DIM | Dimensions: regions, branches, cost centres, business lines, projects | `open35` L10261, `corrOrganization` L4490 | UC-DIM-001..004 implemented (backend and web, 2026-11-20) |
