# T-AR use-case lists (draft for approval, 2026-12-14)

T-AR (`track/store-credit-v270`) replaces slice 20f's in-run deduction of an associate's store credit with V270's monthly path:
- **A1:** the instalment matrix, versioned and approved by another person, and each `SOCIO` credit sale's plan: Abarrotes (AB) whole the next month, Souvenirs (SO) in instalments.
- **A2:** the batch to RR.HH. and its return, one receipt per associate, the holds and the ledger per associate.
- **A3 (one merge):** 20f removed from payroll and sales, its tables and screens dropped, the batch switched on.

> **Note (2026-12-14, after approval):** the V270 registration migration `V20261214000000__reg_v270_codes` (merged in 5ec0bd38; ADR-0017 amendments 19-22) widened every shared closed list this list's lines say a slice restates: the approval subjects, `system_account_role_ck`, `journal_entry_document_ck` and `bank_reference_document_kind_ck`. Those lines are superseded: no slice restates those objects, except T-PRL's P1, which restates `approval_round_step_count_ck` and `approval_subject_steps()` to take `PAYROLL` to two steps (amendment 22).

**Driving answers** (register "V270", `docs/decisions/register.md:525-533,561`):
- R-32: V270 only. R-32 (20f): remove 20f, with no real data to migrate.
- R-33: the matrix as is, provisional. It reverses R-19 a (`:411`). The labour item stays open (`docs/decisions/pending.md:354`).
- R-34 (`:528`): "Follows R-32: the batch is monthly". The calendar month replaces the pay period.
- R-35: an outside payment holds the invoice.
- R-36: the emitter cannot apply the return, and another person approves a matrix version. R-36 (undo): no undo; receipts are voided one by one (BR-APR-007).
- N-31..N-35: in.
- "20f drop": pre-authorised.

**Assumption:** each applied return matches a real bank deposit of RR.HH.'s money, with the reference and total the person types. The system checks only that the reference is unused and the total matches the file. The bank reconciliation (BR-TRE-011, one-to-many) is the later proof.

**Provisional:** R-33 (the labour reviewer), B1, A2 decision 2, and the "Taken provisionally" lines of each slice. No person's name or SAP code appears here: V270's 10 sample people and the seed associate are counts and `DEMO-0001`.

**Modules** (`backend/CLAUDE.md:15-35`):
- **CLI = `partners`**, below `sales`. It owns only the matrix, which reads no sale.
- **SAL = `sales`.** It owns the plans, batches, holds and receipts, and reads the matrix through a new `partners.api.StoreCreditMatrices`.

---

## Slice A1: the versioned matrix and a sale's plan (N-31, N-32, R-33, R-36)

### Entities
Every table: RLS forced, `tenant_id` on every row, foreign keys led by `tenant_id`, no delete or truncate.

- **`partners.cli` `store_credit_matrix`:**
  - `number`, unique per tenant;
  - `status`: `BORRADOR`, `EN_APROBACION`, `APROBADA`, `REEMPLAZADA`, `DESCARTADA`;
  - `based_on_id`, `current_round_id`, `created_by/at`, `discarded_by/at`, `approved_at`, `superseded_at`, `version` (`If-Match`);
  - two partial unique indexes: one draft or submitted (`_open_uq`), one in force (`_in_force_uq`).
- **`store_credit_matrix_range`:** `(tenant_id, matrix_id, row_no)`, `ceiling` (cents, 1..10^12), `first_purchase` and `second_purchase` (each 1..120, V270 L28759). A deferred check keeps the ceilings strictly increasing (L28758).
- **`store_credit_matrix_guard`** (18c's budget shape, `docs/decisions/sources/v231-parity/lists/18c.md:21-29`):
  - `BORRADOR→EN_APROBACION` names an `OPEN` round submitted by the creator;
  - `→APROBADA` needs that round `APPROVED`; `→BORRADOR` needs it `REJECTED`;
  - `BORRADOR→DESCARTADA`;
  - `APROBADA→REEMPLAZADA` only when a newer version is approved in the same transaction;
  - ranges change only while the matrix is `BORRADOR`.
- **`sales.sal` `sale_store_credit`:** one row per `CREDITO` sale of a `SOCIO`, inserted with the sale (UC-SAL-003).
  - Columns: `(tenant_id, sale_id)`, `customer_id`; `matrix_id` (null when no version was in force); `groceries`, `souvenirs`, `other` (cents, summing to `sale.total`); `turn` (1, 2 or null); `instalments` (1..120, null while SO is pending); `first_month` (the 1st of the month after the sale); `carried` (A3); `version`.
  - Guard: the split and `first_month` never change; `matrix_id`, `turn` and `instalments` are set once, while SO is pending (B3). The one exception is A3's carry-over: `carried` may go `false→true` once, together with `instalments`, on a row whose SO is still pending and that has no batch line.
- **Approval subject `STORE_CREDIT_MATRIX`, one step**, an ADR-0017 amendment drafted here and numbered at merge (R-36):
  - The creator submits. Another holder of `store_credit_matrix.approve` approves or rejects (BR-APR-002), ADMIN included.
  - It is not in `approval_round_withdrawn_ck`. A rejected matrix returns to `BORRADOR`; resubmitting opens a new round.
  - The guard ties the matrix's status to its round.
  - The orchestrator's registration migration adds it to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`. `approval.api.SubjectType` mirrors it, and `partners` declares its plan for UC-APR-001.
- **Lock order:** the matrix `FOR NO KEY UPDATE`, then its round; at approval, then the matrix in force. A sale keeps its own lock order and reads the matrix in force without a lock.
- **Audit:** `store_credit_matrix.create`, `.update`, `.discard`, `.submit`, `.approve`, `.reject`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-026 | The matrix versions; one with its ranges and rounds | `GET /api/v1/store-credit-matrices`, `…/{id}` | `store_credit.read` | BR-CLI-019, BR-CLI-020 |
| UC-CLI-027 | Create a draft: a copy of the version in force, or V270's example (L28740) if none | `POST /api/v1/store-credit-matrices` (`Idempotency-Key`) | `store_credit_matrix.prepare` | BR-CLI-019, BR-CLI-020 |
| UC-CLI-028 | Change a draft's ranges (the whole set), or discard it (the creator, or a holder of `.approve`, so that an absent creator cannot block the matrix, as in 18c) | `PUT …/{id}/ranges`, `POST …/{id}/discard` (`If-Match`) | `store_credit_matrix.prepare` (the creator); to discard, also `store_credit_matrix.approve` | BR-CLI-019, BR-CLI-020 |
| UC-CLI-029 | Submit a draft | `POST …/{id}/submit` (`If-Match`) | `store_credit_matrix.prepare` | BR-CLI-020, BR-APR-001, BR-APR-002 |
| UC-CLI-030 | Approve, or reject with a reason | `POST …/{id}/approve`, `…/reject` (`If-Match`) | `store_credit_matrix.approve` | BR-CLI-020, BR-APR-002 |
| UC-SAL-003 (rev.) | New A18 stamps the plan; 20f's A17 stays until A3 | existing | existing | BR-SAL-046 |
| UC-SAL-047 (rev.) | The plans per invoice (V270 L29201-29204); 20f's list stays until A3 | `GET /api/v1/store-credit/plans?month=&customerId=` | `store_credit.read` | BR-SAL-046, BR-SAL-047 |
| UC-APR-001 (rev.) | The matrix's plan | existing | existing | BR-APR-001 |

UC-CLI-031..039 are spare.

### Rules
- **BR-CLI-019 (new, Draft, provisional on R-33 and `pending.md:354`).** Ranges of an amount ceiling, each giving the SO instalments for a first and a second open purchase, 1 to 120 months. The ceilings strictly increase. The matrix applies to SO only; AB is due whole the month after the sale.
- **BR-CLI-020 (new, Draft, R-36).** Versions have the states above: one in the works, one in force. Another person approves. A sale keeps the version stamped on it (L29194, L29237).
- **BR-SAL-046 (new, Draft, N-31, N-32, R-33).**
  - The split is frozen at issue. Each line's amount net of its discount, IVA included, is AB or SO by its product's top-level class (B1); the rest is `other`.
  - AB is due in `first_month`.
  - SO is paid in n monthly instalments from `first_month`. Each is SO ÷ n rounded down, and the remainder adds one cent to each of the first instalments (L28768).
  - The turn is 1 plus the associate's SO plans open at the sale's date (L28785). n comes from the stamped version's first range whose ceiling ≥ SO.
  - With no version in force, the sale takes the version in force at its first emission (L28794).
  - Above the last ceiling, or a third purchase, SO waits for UC-SAL-054 (L28796-28797).
- **BR-APR-001 (Draft):** adds `STORE_CREDIT_MATRIX` with one step. BR-APR-002 (Confirmed): only "Enforced by".
- **Glossary:**
  - "Descuentos por planilla": `storeCredit`
  - "Matriz general de cuotas": `storeCreditMatrix`
  - "Abarrotes": `groceries`
  - "Souvenirs": `souvenirs`
  - "Primera / segunda compra": `turn`

### Design
- **Permissions:**
  - CLI: `store_credit_matrix.prepare` (`COM_GER`, `ADMIN`) and `store_credit_matrix.approve` (`FIN_GER`, `ADMIN`).
  - SAL: `store_credit.read` (`COM_GER`, `FIN_GER`, `TESORERIA`, `CONTADOR`, `AUDITOR`, `RRHH`, `ADMIN`).
  - Seeded for the three demo companies.
- **Errors:**
  - `CLI_MATRIX_OPEN` 409 (`matrixId`);
  - `CLI_MATRIX_STATUS_INVALID` 409;
  - `CLI_MATRIX_NOT_DRAFT_CREATOR` 403;
  - `CLI_MATRIX_RANGES_INVALID` 422 (`row`, `reason`: `EMPTY`, `CEILING`, `INSTALMENTS`);
  - the engine's `APR_SEGREGATION_OF_DUTIES`.
- **Backfill (migration):** every live `SOCIO` credit sale gets its row, split from its lines, with no version.
- **Web (area `sales`, `src/store-credit/`):** one page, "Descuentos por planilla", at `/ventas/descuentos-por-planilla`.
  - **Menu id `payroll-deductions`, permission `store_credit.read`, `MenuEntry.group: 'receivables'`.** T-UI's list (`T-UI.md:37`) places it third in `receivables`. A listed id ignores the group, so the id must be exactly this one. T-UI's `customer.read` is a placeholder.
  - The page has V270's three tabs (L29184): "Condensado para RR. HH." (A2), "Cédula analítica" (A2) and "Matriz general de cuotas" (A1).
  - The matrix tab:
    - columns "Desde / Hasta inclusive / Cuotas · primera compra / Cuotas · segunda compra" (L29195);
    - "Agregar rango", "Quitar último rango", "Guardar", "Enviar a aprobación";
    - "Aprobar" and "Rechazar", disabled with the reason for the creator;
    - "Propuesta pendiente de confirmar" while no version is approved (L29194);
    - the rounds as a `bba-stepper`.

### Stages
1. **Docs:** the ADR-0017 amendment (advisor first), the rules, the use cases, `PERMISSIONS.md`, `ERROR_CODES.md`, the glossary.
2. **Migrations** `cli_store_credit_matrix` and `sal_sale_store_credit` (db-reviewer). **Backend:** UC-CLI-026..030, `partners.api.StoreCreditMatrices`, UC-SAL-003 A18 and UC-SAL-047's plans; guard breaks as the owner role. The contract is fixed here.
3. **Web:** the matrix tab. e2e `sales.payroll-deductions.spec.ts`: TC-CLI-029-01 (prepare and submit) and TC-CLI-030-01 (another user approves). No seed count moves.

### Touches the serial core and other tracks
- The approval engine gets a new subject in the shared registration migration; its whole constraints are regenerated at rebase.
- No posting, period close or sign-in.
- T-UI owns `rail.ts`, which already lists `payroll-deductions`.

### Conflicts
BR-PRL-014 (Draft), "at least five pay periods", against BR-CLI-019's 1-120 months with AB whole the next month.
- Decided provisionally by the user (R-33, reversing R-19 a).
- BR-PRL-014's Statement stays. Its Related cites R-33 and `pending.md:354`, which stays open.
- No Open-conflicts row: both rules are Draft, and the user decided.

### Taken provisionally
- **B1.** AB or SO comes from the top-level class code `AB` or `SO` (`db/seeds/120_demo_item_catalogue.sql:32-33`; V270's category, L28504).
- **B2.** AB is never in instalments, and `first_month` is always the month after the sale (L28766, L28789).
- **B3.** A pending SO is resolved once, at an emission or by UC-SAL-054; the plan never changes after that (L29237).
- **B4.** The backfill stamps no version.
- **B5.** The matrix has codes of its own, not V270's one `client.approve` (L29035), so R-36 holds.
- **B6.** No "Por atender" line for a matrix, since `reporting` belongs to other tracks. It goes to the backlog, like B-015.

### What the user decides
Nothing.

### V270 parity notes
- "Plazo anterior" (L28792, L29082-29088) is carried in A3.
- The portfolios `prueba`, `ejemplo` and `muestra10` (L29185) exist only in the prototype.
- V270 saves a matrix without approval (L28868-28871).

---

## Slice A2: the monthly batch, the return, the holds and the ledger (N-33..N-35, R-34..R-36)

### Entities (`sales.sal`, RLS, no delete)
- **`store_credit_batch`:**
  - `month` (a 1st, unique per tenant);
  - `status` `EMITIDA`, then `APLICADA`;
  - `emitted_by/at`, `file_id` (`stored_file`, the .xlsx sent);
  - `reference`, `reference_key`, `pay_date`, `bank_account_id`, `received`, `applied_by/at`, `version`;
  - `_open_uq` (partial on `EMITIDA`: one unapplied batch, L28875);
  - a trigger keeping each month after every earlier one (L28876);
  - the check `applied_by <> emitted_by` (R-36, in the database).
- **`store_credit_batch_line`:** the snapshot sent, inserted only with its batch. `(batch_id, line_no)`, `sale_id`, `customer_id`, `grp` (`AB`/`SO`), `instalment`, `of_instalments`, `due_month`, `scheduled`, `amount` > 0.
- **`store_credit_return_row`:** `(batch_id, customer_id)`, `groceries`, `souvenirs`. Replaced whole while the batch is `EMITIDA`.
- **`store_credit_application`:** `(batch_id, line_no, receipt_id)`, `amount`. Written only at `→APLICADA`. A deferred agreement holds two sums: each receipt's applications per sale equal its `receipt_application`, and their total equals `received`.
- **`receipt.store_credit_batch_id`:** a new nullable column.
- **`sale_store_credit_reconciliation`** (UC-SAL-054): `sale_id`, `kind` (`OUTSIDE_PAYMENT`, `CHANGED`, `OUT_OF_RANGE`, `THIRD_PURCHASE`), `groceries_outside`, `souvenirs_outside`, `instalments`, `fingerprint`, `reason`, `by/at`.
- **No double recovery until A3** (both removed in A3): a batch line refuses a sale with a live `sale_payroll_deduction`, and `JdbcStoreCreditDeductions.due` skips a sale that has a batch line.
- **Lock order:**
  - emission: the open-batch insert, then the sales `FOR SHARE` in id order;
  - apply: the batch `FOR NO KEY UPDATE`, the bank account, then per associate in customer-code order the receipt's own order (`backend/CLAUDE.md:69`).
- **Audit:** `store_credit_batch.emit`, `.return`, `.apply`; `sale_store_credit.reconcile`.

### Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-050 | The month (preview or batch): summary per associate, arrears, holds; the batches | `GET /api/v1/store-credit-batches`, `…/preview?month=`, `…/{id}` | `store_credit.read` | BR-SAL-047, BR-SAL-048 |
| UC-SAL-051 | Emit the month's batch; download its .xlsx | `POST /api/v1/store-credit-batches` (`Idempotency-Key`), `GET …/{id}/file` | `store_credit.prepare`; the file: `store_credit.read` | BR-SAL-048 |
| UC-SAL-052 | Load RR.HH.'s return: rows read in the browser, checked and allocated by the server | `PUT …/{id}/return` (`If-Match`) | `store_credit.prepare` | BR-SAL-048 |
| UC-SAL-053 | Apply the return: one receipt per associate | `POST …/{id}/apply` (`If-Match`, `Idempotency-Key`) | `store_credit.post` | BR-SAL-048, BR-SAL-017..019, BR-JRN-016, BR-TRE-018, BR-APR-007 |
| UC-SAL-054 | Reconcile a held invoice (decision 2) | `POST /api/v1/sales/{id}/store-credit/reconcile` (`If-Match`) | `store_credit.prepare` | BR-SAL-047 |
| UC-SAL-047 (rev.) | A2: the ledger per associate ("Cédula analítica", L29136-29179), .xlsx and A4 landscape (N-34) | `GET /api/v1/store-credit/ledger?month=&customerId=`, `…/ledger.xlsx` | `store_credit.read` | BR-SAL-049 |
| UC-SAL-009 (rev.) | A batch receipt: same posting, claims no reference | none | — | BR-TRE-018 |
| UC-SAL-010 (rev.) | Voiding a batch receipt (by another person) puts its lines back as arrears; the batch stays `APLICADA` | existing | existing | BR-SAL-048 |

### Rules
- **BR-SAL-047 (new, Draft, R-35, N-35): holds.**
  - The whole invoice is held when:
    - `other` ≠ 0 (L28783);
    - a live application not from a batch receipt exists (a receipt, an advance, a customer note's abono; L28807);
    - a live sale note is dated after the plan (L28787);
    - the sale is voided (L28809).
  - Only the SO part waits when there is no version, the amount is out of range, or it is a third purchase.
  - A hold lasts until UC-SAL-054. A later outside movement holds the invoice again.
  - A duplicate (L28782) cannot happen: one plan per sale by key.
- **BR-SAL-048 (new, Draft, N-33, R-34, R-36): the batch.**
  - **Emission:** monthly; one unapplied batch at a time; each month after the last; never empty (L28875-28878).
  - **What is due:** lines due on or before the month, less live applications, held invoices out (L28812-28821).
  - **The file:** one workbook, one row per associate (L28914-28928).
  - **The return:** each associate once; AB and SO each at most what was sent; allocated oldest first; a line held since sending refuses it (L28845-28863).
  - **Apply** (L28882-28888):
    - by another person than the emitter;
    - with an unused reference;
    - with a pay date on or after the month's 1st, not after today, not before the latest sale date, and in an open period (UC-SAL-009 steps 3-4);
    - with the amount received equal to the file's total.
  - **The receipts:** one per associate, `TRANSFERENCIA` into the chosen bank account, dated the pay date and naming its invoices. Each debits the bank and credits each sale's receivable line (UC-SAL-009's posting, BR-JRN-016; V270 `registrarCobro` L8999-9035).
  - Shortfalls stay due as arrears. No undo.
- **BR-SAL-049 (new, Draft, N-34):** the ledger and the RR.HH. summary, AB and SO apart, each purchase labelled "Primera / Segunda / Plazo anterior" (L28998).
- **BR-TRE-018 (Draft), revised (decision 1):** a batch claims its reference once, as `STORE_CREDIT_BATCH`/`TRANSFERENCIA` on its bank account; its receipts claim nothing.

### Design
- **Permissions (SAL):** `store_credit.prepare` (`COM_GER`, `ADMIN`), `store_credit.post` (`TESORERIA`, `FIN_GER`, `ADMIN`). An ADMIN who emitted is still refused at apply.
- **Errors (SAL):**
  - `SAL_STORE_CREDIT_BATCH_OFF` 409 (A2 only)
  - `SAL_STORE_CREDIT_BATCH_PENDING` 409 (`month`)
  - `SAL_STORE_CREDIT_MONTH_INVALID` 422 (`last`)
  - `SAL_STORE_CREDIT_NOTHING_DUE` 422
  - `SAL_STORE_CREDIT_RETURN_INVALID` 422 (`row`, `sap`, `group`, `reason`: `BATCH`, `PERIOD`, `UNKNOWN`, `REPEATED`, `ABOVE_SENT`, `NOT_CENTS`)
  - `SAL_STORE_CREDIT_INVOICE_CHANGED` 409 (`sale`)
  - `SAL_STORE_CREDIT_TOTAL_MISMATCH` 422 (`file`, `received`)
  - `SAL_STORE_CREDIT_PAY_DATE_INVALID` 422
  - `SAL_STORE_CREDIT_EMITTER_NOT_APPLY` 403
  - `SAL_STORE_CREDIT_STATUS_INVALID` 409
  - `SAL_STORE_CREDIT_HOLD_INVALID` 422
  - a used reference: `TRE_REFERENCE_DUPLICATE`.
- **Switched on:** emit and apply refuse with `SAL_STORE_CREDIT_BATCH_OFF` unless `bba.sales.store-credit-batch.enabled` is set. It is off in every deployed environment until A3, and on in the api tests and the e2e stack, so the new path's e2e passes before the drop.
- **Files:**
  - The server writes the .xlsx with the JDK's `java.util.zip`, adding no dependency.
  - Our own template, sheet `PLANILLA`: B9 "Código SAP", H9 "Abarrotes", I9 "Souvenirs", D5 the period, L7 the batch id, rows from 10 (L28951-28954). V270's embedded workbook (L28899) is not copied.
  - The browser reads the return with `@bba/ui` `readXlsx`, widened to pick a sheet by name; the server checks it again.
- **Web, "Condensado para RR. HH.":**
  - the month, the tiles and the arrears note (L29207-29209);
  - the holds in a `<details>` (L29210);
  - "Generar planilla para RR. HH. (.xlsx)", later "Descargar planilla emitida";
  - the return's upload and reconciliation;
  - "Aplicar pago": reference, pay date, bank account, received (L29214-29216);
  - "Conciliar" on a held invoice.
- **Web, "Cédula analítica":** the employee picker, "Descargar cédula en Excel", "Imprimir / PDF" (L29165-29179), the plans and the payments applied (L29204-29205).

### Stages
1. **Docs:** BR-SAL-047..049, BR-TRE-018, the use cases, the codes.
2. **Migrations:** `sal_store_credit_batch`, and `tre_bank_reference_store_credit_batch` regenerated from the live `bank_reference_document_kind_ck` (T-PRL P1 adds `PAYROLL_PAYMENT` to it, `T-PRL.md:126`). The db-reviewer, then the advisor (money). **Backend:** UC-SAL-050..054, UC-SAL-047 A2, the writer; api tests with R-36 broken as the owner role. The contract is fixed here.
3. **Web:** both tabs. e2e:
   - TC-SAL-051-01: emit, download;
   - TC-SAL-053-01: another user loads and applies; receipts and entries. A sale issued today first falls due next month, a pay date cannot be after today, and a sale may be back-dated only 5 days (BR-SAL-008). So this spec needs a `SOCIO` credit sale dated in an earlier open month, which a new seed provides: a new seed, 190_demo_store_credit_sale.sql under db/seeds (to be written), one invented associate sale with its entries. How the e2e stack loads it is unverified;
   - TC-SAL-053-02: the emitter refused;
   - TC-SAL-054-01: a hold reconciled.

   The receipt counts in other e2e specs are unverified.

### Touches the serial core and other tracks
- Receipts post through UC-SAL-009's existing path, with no journal change.
- `bank_reference_document_kind_ck` is a whole constraint, also restated by T-PRL P1, and regenerated at rebase.

### Conflicts
One reference against many receipts.
- BR-TRE-018 (Draft) gives a `TRANSFERENCIA` reference one live claim per bank account (`db/migrations/V20261211130000__tre_bank_reference.sql:5-24`). One receipt per associate means several receipts under the batch's single reference.
- `receipt_reference_ck` allows 40 characters against V270's 120.
- Both rules are Draft, so these are revisions, not Open conflicts. See decision 1.

### Taken provisionally
- **C1.** A batch is known by its month and id; no number series.
- **C2.** The reference follows `receipt_reference_ck` and BR-TRE-018's key, so it is unique regardless of case (L28886).
- **C3.** The bank account is chosen at apply (BR-SAL-018).
- **C4.** A return may be reloaded until applied; the last one counts.
- **C5.** "Per associate" means one row per associate (L28917); the per-associate document is the ledger.

### What the user decides
1. **A batch's bank reference** (money, BR-TRE-018):
   - (a) the batch claims it once and its receipts claim nothing (recommended);
   - (b) each receipt claims a suffixed reference;
   - (c) one receipt per batch, against "one receipt per associate".
2. **How a hold is lifted.** V270 shows only "Conciliar su distribución" (L28807) and "Requiere conciliación" (L28787).
   - Recommended: UC-SAL-054. A holder of `store_credit.prepare`, with a reason, either splits the outside money between AB and SO (each schedule continues on what is left), or sets the SO instalments (1-120) for an amount out of range or a third purchase.
   - Alternative: a hold lifts only when the outside movement is voided.
   - **The mixed invoice.** `other` ≠ 0 is common, because seed 120 also has the top-level classes `RE`, `IN` and `SV` (`:34-36`).
     - Recommended: the invoice stays out of the batch and is collected by ordinary receipts (UC-SAL-009). UC-SAL-054's kind `MIXED` may bring its AB and SO parts in, leaving `other` to ordinary receipts.
     - Alternative: such sales are refused for a `SOCIO` on credit.

### V270 parity notes
- V270's file messages (L28941-28955) are the browser's.
- Its `localStorage` concurrency (L29113-29116) becomes `If-Match` and locks.
- V270 lets a holder of `payment.prepare`, `invoice.post` or `journal.post` apply (L29107); ours requires `store_credit.post`.

---

## Slice A3, one merge: 20f removed, the batch on (R-32, R-32 (20f), "20f drop")

A3 waits for T-PRL's P1 and for A2 green. P1 moves 20f's deduction, untouched, from the run's approval to its close (`T-PRL.md:49,127`), so A3 removes it from the close. The advisor and the db-reviewer review the drop.

### Entities: what 20f added
Found with `grep store_credit|StoreCredit|sale_payroll|DESCUENTO_TIENDA|payroll-instal`.

- **Tables (`V20261213650000`):** `sale_payroll_plan` and `sale_payroll_deduction`, with their checks, the indexes `_live_uq`, `_sale_idx` and `_run_sale_uq`, and their policies and grants (`:197-207`).
- **Functions and triggers:**
  - `sale_payroll_plan_guard` and `sale_payroll_deduction_guard`, with `_guard_tg`, `_no_delete_tg` and `_no_truncate_tg`;
  - `payroll_receivable_copy`, `sale_payroll_deduction_agrees` and `sale_payroll_deduction_row_check`, with their `GRANT EXECUTE`;
  - `sale_payroll_deduction_balance_tg` and `_check_tg` (`V20261213650100:22-100,561-563`).
- **Restated from their live text at rebase, without 20f's branch:**
  - `sale_receipts_hold` and `journal_entry_line_account_guard` (newest: `650100`);
  - `customer_balance_write` and `customer_balance_drift` (`V20261213960000:921-1090`);
  - `payroll_run_entry_agrees` (`650100:489`, which P1 restates).
- **`DESCUENTO_TIENDA`:** A3 itself removes it from payroll's concept check (`V20261212040000:127`), from `payroll_run_totals_agree` (`V20261213030000:66`) and from `payroll_payment_agrees` (`V20261212076000:388`), each restated from its live text after P1, and after P2 and P3 if they merge first (`T-PRL.md:165,307`). T-PRL's later restatements must not add it back (D3).
- **Rows already posted: none.**
  - No seed writes one.
  - The demo story writes none: its one run is September's, for `A-0001`, and `DEMO-0001` has no labour file (seed 170's codes are `G-` and `A-`).
  - The story writes one `sale_payroll_plan` row (`scripts/demo-data.py:1140-1146`).
  - A deployed database is unverified, so the drop **fails closed**: it raises, with the count, if `sale_payroll_deduction` holds any row, live or released.
  - The precondition also requires no `payroll_run_line` with `DESCUENTO_TIENDA`.
  - **The carry-over, before the drop, SO only** (V270 L28790-28792): each `sale_payroll_plan` whose `sale_store_credit` row still has SO pending (no matrix stamped, no batch line) gets `carried` and the 20f plan's instalments as SO instalments.
    - AB stays whole, and `first_month` stays the month after the sale (L28800).
    - A row that A18 already stamped from a matrix keeps the matrix: the matrix wins.
- **Code removed:**
  - `sales`:
    - `PayrollInstalment{Controller,Service,Models,Math}.kt` and `JdbcStoreCreditDeductions.kt`;
    - `SaleCollections.kt:41,67,112`, `SaleReads.kt:260-358`, `SaleModels.kt:406` (`payrollPlan`, OpenAPI) and `SaleService.kt:107,1065`;
    - `rec/CustomerStatement{Models,Service}.kt` (`PAYROLL_DEDUCTION`, `_RELEASE`), `ReceivablesService.kt:280`, `SaleCashFlowItems.kt:91` and `export/SalesExportPart.kt:37-38`.
  - `payroll`: `api/StoreCreditDeductions.kt`, `prl/StoreDeductions.kt`, and the store branches of `PayrollRunService` (`:73,722-774,872` before P1), `PayrollRunComputation`, `PayrollRunEntry.kt:97-153` (`STORE_RECEIVABLE`) and `PayrollReportService.kt:465`.
  - `reporting`: `CashFlowProjection.kt:501`.
  - A2's flag and guards.
  - Tests: `PayrollDeductionRunApiTest`, `PayrollInstalmentApiTest`, `StoreDeductionsTest`, `StubStoreCreditDeductions` and `PayrollInstalmentMathTest`.
- **Web removed:**
  - `areas/sales/src/payroll/` (page, dialog, rules and their spec);
  - the route `sales.routes.ts:73-74`;
  - the entry `payroll-instalments` (`sales.menu.ts:88-95`). T-UI has already taken it off `rail.ts`, and it keeps `group: 'sales'`, so A3 never touches `rail.ts`;
  - i18n `sales.menu.payrollInstalments`, `sales.payroll.*` (`es.json:1591-1636`), the statement kinds (`:1187-1188`), `DESCUENTO_TIENDA` (`payroll/i18n/es.json:557`), and `core`'s `PRL_DEDUCTION_CHANGED`, `SAL_PAYROLL_PLAN_INVALID` and `SAL_SALE_HAS_PAYROLL_DEDUCTION`;
  - `statement-rules.ts:30-31` and `runs-rules.ts:53`, with their specs.
- **e2e:** `sales.payroll-instalments.spec.ts` is removed. In `auth.sign-in.spec.ts:120-121`, the menu ids lose `payroll-instalments` and gain `payroll-deductions`, in `receivables`.
- **Grants and seeds:** none beyond the tables' own.
  - 20f added no column to an existing table.
  - It registered nothing of its own in `V20261212000000__reg_v231_codes.sql` (grep).
- **Docs to revise:**
  - `db/SCHEMA_NOTES.md:49` and `db/COUNTERS.md:11` (C-005);
  - `docs/architecture/arquitectura-tecnica.md:238`, a client-facing document, with its revision noted in `docs/status.md`;
  - `glossary.md`, `ERROR_CODES.md`, `openapi.json`, `docs/status.md`.
- **Kept:** the audit i18n `payroll_plan` (`audit/i18n/es.json:211`), because past audit events still need their label.

### Use cases
- **UC-SAL-048: Retired, its id never reused.** Replaced by BR-CLI-019 and UC-SAL-054. No use case has been retired before, so it takes the rules' "Retired" status (`backend/rules/README.md:24`).
- **UC-SAL-047:** loses 20f's list.
- **UC-SAL-003:** loses A17.
- **UC-SAL-004:** loses E18.
- **UC-SAL-006, UC-SAL-025, UC-CLI-001, UC-CLI-002:** no deductions.
- **UC-PRL-003, UC-PRL-017, UC-PRL-019, UC-PRL-022, UC-PRL-025 and P1's close:** no store deduction; E6 and the release are removed.
- **UC-SAL-051, UC-SAL-053:** no flag.

### Rules
- **BR-PRL-034 (Draft):** Superseded by BR-CLI-019 and BR-SAL-046..049.
- **BR-PRL-031 (Draft):** loses "from slice 20f each deducted sale's receivable account".
- **BR-CLI-005 and BR-JRN-016 (Draft):** lose 20f's widening.
- **BR-PRL-014:** loses UC-SAL-048 from "Enforced by".
- **Codes retired, never reused** (form of `ERROR_CODES.md:222`): `PRL_DEDUCTION_CHANGED`, `SAL_PAYROLL_PLAN_INVALID`, `SAL_SALE_HAS_PAYROLL_DEDUCTION`, `SAL_STORE_CREDIT_BATCH_OFF`.
- **Glossary:** "Cuota de nómina" and "Descuento de tienda" (`glossary.md:306-307,583`) are marked retired.

### Design
- **Migration `sal_drop_payroll_instalments`,** in this order: the precondition, the carry-over, the restatements, the drops.
- **Demo story:**
  - `comercial@` prepares matrix 1 and `finanzas@` approves it.
  - `comercial@` emits the batch for the month after the associate's sale.
  - Its return goes to `docs/demo/out/`, for `tesoreria@` to apply live. The pay date's open period is checked at A3.
  - Rewritten: `demo-data.py:49-52,1140-1146` and `docs/demo/manual-demo.md:83,1008-1009,1073`.

### Stages
1. **Docs:** the revisions and retirements, `MODULE_API.md`, `backend/CLAUDE.md:48`, `docs/status.md`.
2. **Backend:** the migration (db-reviewer, advisor), the removals, the tests, `openapi.json`.
3. **Web, demo and e2e:** the `sales.*`, `payroll.runs` and `auth.sign-in` specs, then the advisor, then the merge.

### Touches the serial core and other tracks
- **Ledger core:** the journal's line guard, the PL posting and its agreement, and the receivable balance functions. Serial with T-FIN F1 and T-PRL P2 if they restate the guard.
- **Shared constraint:** payroll's concept check (`payroll_run_line.concept`), which T-PRL also restates.
- **T-PRL:** P1 merges first. Whichever of A3 and P2/P3 merges later restates the concept check without `DESCUENTO_TIENDA`.
- **`reporting`:** one query, coordinated with T-BUD and T-FIN.
- **T-UI:** none.

### Conflicts
None: every rule touched is Draft and decided by R-32.

### Taken provisionally
- **D1.** If a deduction row exists, the drop fails rather than converting it.
- **D2.** 20f's pay periods are carried as months, for SO only.
- **D3.** T-PRL is told not to re-add `DESCUENTO_TIENDA`; A3 removes it itself.

### What the user decides
Nothing: the drop is pre-authorised (`register.md:561`).

### V270 parity notes
V270 never deducts in the run (review §2.3). After A3, neither do we.
