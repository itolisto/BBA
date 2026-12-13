# T-AR use-case list (draft for approval, 2026-12-08)

Track T-AR reworks customers and receivables into V231's "Cuentas por cobrar" (`ClientesAR`, V231 L28040–28581). It delivers:
- **customer segments** in place of the associate flag;
- **the associate roster** loaded by the client and approved in bulk by two people;
- **the clean-up** of old customers, as a proposed list one person confirms;
- **institutional contracts** on the customer;
- **credit by segment**: ordinary associate credit now, collected by receipt;
- **a CUI instead of a NIT** for a person;
- **the account 112010107** as the receivables role's account;
- **six aging buckets**, for receivables and for payables.

**Driving answers.** User, 2026-12-08 (`v231-parity/answers-2026-12-08.md:81-93`; the analysis is in `rounds/round-5-customers-credit.md`):
- **N-5, all as V231.** The roster comes in through one bulk approval round, with credit off until a limit is approved. The clean-up is a
  proposed list that a `customer.block` holder confirms with one reason.
- **5-L a, N-6 b (step 1 only), N-22 b, N-7 b, N-19 b, 5-J a, 5-K a.**
- **R-2 a:** ours stands (BR-CLI-004, following R-1 a).
- **R-15 a:** stays with 15d.
- **R-19 a:** BR-PRL-014 as written.
- **5-N c:** slice 21's.
- **d-07** is recorded as answered (a) by V231 (round 5, N-6): ASTRA's own employees, members of the association.

**Shell answers (round 1).**
- **1g c:** the menu group "Cuentas por cobrar".
- **1i a and 1e a:** the navy-workspace components and orange `#F2A249` as the action colour.

**Provisional assumptions to confirm:**
- **N-22 b, the CUI on a FEL invoice:** accountant.
- **N-7 b, 112010107 "Clientes locales (provisional)":** accountant.
- **R-19 a, BR-PRL-014:** the accountant and the labour reviewer. Nothing is built on it here: it governs step 2 (payroll).
- **Decision 1 (a), unanswered:** the bulk round runs as one round per customer, decided in bulk. This list is drafted on it.
- **Decision 6 (a), unanswered:** credit for `SOCIO`, `INSTITUCIONAL` and migrated `ANTERIOR` customers.

**Ids.** The list takes **UC-CLI-010..015** and **BR-CLI-013..016**; BR-CLI-017 stays spare.
- UC-CLI-011/012 split into 011, 016 (see one batch), 012 (validate), 017 (approve), 018 (reject): one operation per use case, orchestrator 2026-12-08.
- UC-CLI-010..012 and BR-CLI-013..015 are T4's reserve, which `v136-parity/lists/15-split.md:48` kept for 15c's customer side, so **15c has
  none left**.
- UC-CLI-013..015 and BR-CLI-016..017 lie beyond T4's range. The orchestrator checked them unused on 2026-12-08.
- No new SAL, PAY or REP id: those are revisions only.

**Ownership split with T-PRICE.** Both lists state it identically.
- **T-AR owns:**
  - `customer.segment`: the column, its checks, and the migration from `associate`;
  - BR-CLI-004 and BR-CLI-007;
  - UC-CLI-001..004 and the customer dialog;
  - BR-SAL-004: the scope of credit, and no credit while the limit is pending;
  - UC-SAL-003's credit step.
- **T-PRICE owns:**
  - the discount per segment: R-14 b, inventory's `price_setting`, UC-INV-027/028;
  - BR-SAL-024's rewrite and BR-SAL-006's kind;
  - UC-SAL-003's discount step;
  - the "Descuentos por segmento" screen, placed in the Cuentas por cobrar group.
- **Order:**
  1. T-AR's stage 1 (segments) merges first.
  2. Then T-PRICE's segment discount and T-AR's stage 2 (credit), in either order. Whichever merges second rebases on UC-SAL-003 and
     `SaleService.kt`. If the user takes `T-PRICE.md` decision 5 (a) (a SOCIO credit sale bound to the author's open session), T-PRICE's
     stage 5 builds that binding and merges after T-AR's stage 2.

## Entities

### `customer` (partners; a migration after `V20261207140000__cli_customer_associate.sql`)
- **`segment`:**
  - one of `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL`, `ANTERIOR` (V231 `tipos`, L28044);
  - `customer_segment_ck`;
  - `final_consumer` implies `PUBLICO` (`customer_segment_cf_ck`; V231 L28045, L28094–28096);
  - a trigger refuses `ANTERIOR` on insert and on any change to it: only the migration sets it.
- **Migration of `associate`:**
  - the consumer final becomes `PUBLICO`;
  - `associate = true` becomes `SOCIO`;
  - every other customer becomes `ANTERIOR`;
  - then `associate` and `customer_associate_ck` are dropped.

  `partners.api.Customers` keeps a derived `associate` (`segment = SOCIO`) until T-PRICE's stage replaces the read. BR-SAL-024 therefore
  keeps working in between.
- **Credit by segment:**
  - `customer_segment_credit_ck`: `credit_enabled` only for `SOCIO`, `INSTITUCIONAL` or `ANTERIOR`;
  - `EMPLEADO` and `PUBLICO` are cash only, as V231's form forces (L28360–28361).
- **`employee_code`:**
  - text of 1 to 20 characters, the client's own employee (SAP) code;
  - unique per company where set (`customer_employee_code_uq`, `(tenant_id, employee_code) WHERE employee_code IS NOT NULL`);
  - required by the API for a new `SOCIO`, or a change to `SOCIO`. The two demo associates migrated to `SOCIO` keep no code until they
    are changed. The seeds give them one.
- **`id_kind`** (`NIT`, default, or `CUI`):
  - `CUI` only with the new `customer_type` `PERSONA` ("Persona individual"; `customer_type_ck`,
    `db/migrations/V20261124120100__cli_customer.sql:34`);
  - a CUI is 13 digits, stored in `nit` (the column keeps its name);
  - the unique key becomes `(tenant_id, id_kind, nit)` (it is `customer_nit_uq` today, `:83`);
  - the consumer final's shape is unchanged: `NIT`/`CF`, enforced by `customer_guard`, which compares the whole row except its contact
    columns, so it covers the new columns too.
- **`batch_id`:** nullable, a composite FK to `customer_batch`. It is set only on insert by UC-CLI-010.
- **Sensitive (BR-CLI-004):** `segment`, `employee_code` and `id_kind` join the list. Contracts are saved in place (BR-CLI-016).

### `customer_batch` (partners, new; tenant, RLS)
- **Columns:**
  - `source_label`: text of 1 to 120 characters, the client's name for the file, for example the payroll month; the file itself is never
    stored;
  - `row_count`;
  - `created_by`, `created_at`.
- **Indexes:** `(tenant_id, created_at DESC, id)` for the list.
- **Status:** derived from its members' rounds, never stored.
- **Grants:** an INSERT grant only. A batch is never changed.

### `customer_contract` (partners, new; tenant, RLS)
- **Columns:**
  - `customer_id`, a composite FK;
  - `reference`: 1 to 40 characters, unique per customer ignoring case (V231 L28385);
  - `business_line_id`: a composite FK to `business_line` (org), active when set;
  - `unit`: 1 to 60 characters, "Unidad / placa";
  - `valid_from` and `valid_to`: dates, with `valid_to` ≥ `valid_from` when both are set;
  - standard columns.
- **Guard:** only on an `INSTITUCIONAL` customer. A trigger checks the customer's segment.
- **On a segment change:** a customer that leaves `INSTITUCIONAL` keeps its contracts, read only, and can add none.
- **Never deleted:** the set is replaced through UC-CLI-015, and a removed row is ended (`valid_to`) rather than deleted once 21 bills
  it. Until 21 nothing references a contract, so a removal deletes the row and the audit event keeps it.

### `sale` (sales; T-AR's stage 2)
- **`receiver_id_kind`** (`NIT`, `CUI`, or `CF` for the consumer final), copied from the customer at issue.
- **`sale_receiver_nit_ck`** (`V20261125100300__sal_sale.sql:50`) is widened: a CUI is 13 digits. It may start with `0`; verify that
  with the accountant.

### Seeds (`db/seeds/`)
- **Chart:**
  - `data/chart_of_accounts_v41.csv` gains `112010107,Clientes locales (provisional)` under 1120101 (the rows are `:27-32`);
  - `070_demo_system_accounts.sql:38`: `RECEIVABLES` moves from 112010102 to 112010107;
  - `130_demo_account_partner_kinds.sql:31-32`: 112010107 gets `CUSTOMER`.
- **Customers** (`110_demo_customers.sql`):
  - the two associates become `SOCIO` fictional persons (type `PERSONA`, invented employee codes);
  - one `INSTITUCIONAL` customer with two contracts;
  - one `EMPLEADO`.
- **The demo** is reloaded (ADR-0022). Posted receivables stay where they are, and no entry is migrated.
- **Privacy:** no real associate, name or code ever enters a seed, test or demo file. The roster comes only through the client's own load.

## Use cases

| UC | Title / change | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-CLI-001 (rev.) | Filter `segment`; `q` also matches the CUI and `employee_code`; tiles by segment | GET /api/v1/customers | `customer.read` | BR-CLI-013 |
| UC-CLI-002 (rev.) | Shows the segment, employee code, id kind, contracts and batch | GET /api/v1/customers/{id} | `customer.read` | BR-CLI-013, 016 |
| UC-CLI-003 (rev.) | Body `segment` (required; never `ANTERIOR`), `employeeCode`, `idKind`; `associate` refused (`UNKNOWN_FIELD`) | POST /api/v1/customers | `customer.create` | BR-CLI-002, 003, 013 |
| UC-CLI-004 (rev.) | The same fields, all sensitive; `ANTERIOR` only away from it | PATCH /api/v1/customers/{id} | `customer.update` | BR-CLI-004, 007, 013 |
| UC-CLI-005, 006 (rev., text) | BR-CLI-010 for a CUI | (existing) | | BR-CLI-010 |
| **UC-CLI-010 (new)** | Load a roster batch: up to 500 rows read from the client's CSV in the browser, each a `SOCIO` `PERSONA` with employee code, name, CUI or NIT, `fiscalVerified`, and optionally a limit and days; all or none; one round per row, all submitted | POST /api/v1/customer-batches (`Idempotency-Key`) | `customer.create` | BR-CLI-014, 001, 002, 013 |
| **UC-CLI-011 (new)** | List batches and see one: its members with status and step, and the counts per step | GET /api/v1/customer-batches, GET …/{id} | `customer.read` | BR-CLI-014 |
| **UC-CLI-012 (new)** | Decide a batch in bulk: validate, approve, or reject with one reason. Each acts on the members still at that step of their first round | POST …/{id}/validate, …/approve, …/reject (`If-Match` the batch's read token) | `customer.review` / `customer.approve` (the reject takes the step's own) | BR-CLI-014, 001, 010, BR-APR-002 |
| **UC-CLI-013 (new)** | The clean-up proposal: `ACTIVO` `ANTERIOR` customers, not the consumer final, each with its balance (for `sale.read`) and whether it can be stopped | GET /api/v1/customers/cleanup-proposal | `customer.block` | BR-CLI-015, 009 |
| **UC-CLI-014 (new)** | Confirm a clean-up: chosen ids (1 to 500) and one reason; all or none; each becomes `INACTIVO` | POST /api/v1/customers/cleanup (`Idempotency-Key`) | `customer.block` | BR-CLI-015, 009, 001 |
| **UC-CLI-015 (new)** | Replace an `INSTITUCIONAL` customer's contracts (the whole set) | PUT /api/v1/customers/{id}/contracts (`If-Match` the customer) | `customer.update` | BR-CLI-016 |
| UC-SAL-003 (rev., credit step) | E6 gains `params.reason`: `NO_CREDIT` or `SEGMENT`. The counter offers "Crédito" for a credit-enabled `SOCIO` (a sale not counted in the session, as "Transferencia") | POST /api/v1/sales | `sale.create` | BR-SAL-004 (rev.), BR-CLI-013 |
| UC-SAL-003, 005 (rev., receiver) | The DTE receiver and the sales book's column take `receiver_id_kind` (CUI) | (existing) | | BR-CLI-002, BR-TAX-004 |
| UC-SAL-006 (rev.) | Six buckets: `dueOver90` becomes `due91To120` and `dueOver120` (the item, `totals` and the sort whitelist) | GET /api/v1/receivables | `sale.read` | BR-SAL-021 |
| UC-PAY-005 (rev.; T3's module) | The same six buckets | GET /api/v1/payables | `payment.read` | BR-PAY-007 |
| UC-COA-007 (data only) | `RECEIVABLES` on 112010107 in the demo | (seeds) | | BR-COA-007, BR-CLI-012 |

**Codes:**
- **New error** `CLI_CLEANUP_REFUSED` (409): `params.customers` `[{code, reason}]`, the reason `HAS_BALANCE`, `PENDING_ROUND` or `STATUS`.
  BR-CLI-015.
- **Generic field codes are reused** for:
  - `segment` and `creditEnabled`: `NOT_ALLOWED_VALUE`;
  - `employeeCode` and the CUI: `NOT_UNIQUE`, `INVALID_FORMAT`;
  - the batch rows (`rows[n].…`).
- **Reused:** `CLI_STATUS_INVALID` (a batch with no member at the step), `CLI_NOT_QUALIFIED` (named in the answer with its members) and
  `SAL_CREDIT_NOT_ALLOWED` (widened with `reason`).
- **Permissions:** none new. `customer.block` is COM_GER's (`backend/PERMISSIONS.md:75`, `:284`); `customer.create`, `review` and
  `approve` are as built (`:74-79`).

## Rules

- **BR-CLI-013 (new, Draft; N-5 a): customer segments.**
  - **The values:** `SOCIO`, `EMPLEADO`, `PUBLICO`, `INSTITUCIONAL` and `ANTERIOR` ("pendiente de clasificar").
  - **The consumer final** is `PUBLICO`.
  - **`ANTERIOR`** is only the migration's value for customers that existed before; it is never chosen, and leaving it is a sensitive
    change.
  - **Credit** only for `SOCIO` and `INSTITUCIONAL`, and for `ANTERIOR` as migrated. `EMPLEADO` and `PUBLICO` are cash only.
  - **A `SOCIO`** carries the company's employee code, unique per company.
  - **The segment and the code are sensitive** (BR-CLI-004).
  - **Not here:** the discount per segment is BR-SAL-024 (T-PRICE). The counter does not offer an `INSTITUCIONAL` customer (V231 `tienda`,
    L28050), which is a filter in the web, not a server rule.
- **BR-CLI-014 (new, Draft; N-5 b, 5-L a, 5-M): the roster batch.**
  - The client loads its own roster file in the browser, and the server receives the rows only.
  - Each row becomes a customer: `SOCIO`, type `PERSONA`, `PENDIENTE_VALIDACION`, its own round (BR-CLI-001), the batch named.
  - **Credit is off** unless the row carries a limit above 0 and credit days (BR-CLI-003). Then it is on once the round approves it.
  - **All or none:** a row whose employee code, NIT or CUI is already a customer's refuses the batch, and the refusal names the row.
  - **The bulk decision:** the batch's members are validated in one action by one person and approved in one action by another
    (BR-APR-002, per round). A member that was changed or decided alone has left the batch's step and goes on alone.
  - **Real people's data** enters only through the client's load. It is never in seeds, tests or the demo.
- **BR-CLI-015 (new, Draft; N-5 c, 5-K a): the clean-up.**
  - The proposal is the `ACTIVO` customers in `ANTERIOR`, never the consumer final.
  - A `customer.block` holder confirms a subset with one reason (5 to 200 characters). Each becomes `INACTIVO` as by UC-CLI-008 (never
    deleted, BR-CLI-001; reactivated by UC-CLI-009).
  - The confirmation is all or none. It is refused, naming each customer, for one with a receivables balance (BR-CLI-009), one with an open
    round, or one no longer `ACTIVO`.
  - Audit: one `customer.stop` per customer, and `customer.cleanup` with the count.
  - **Not V231's way:** V231 moves customers to a historical list by itself at sign-in, with no balance check and no reason (`depurar`,
    L28077–28086).
- **BR-CLI-016 (new, Draft; N-5 d): institutional contracts.**
  - Only an `INSTITUCIONAL` customer has contracts: a reference unique per customer, a business line, a unit or plate, and dates.
  - Changed in place by `customer.update`, audited, outside the approval round (decision 5).
  - Billing them, and a sale naming one, is slice 21's.
- **Revised (each quoted from `backend/rules/`, all Draft):**
  - **BR-CLI-001** (Draft): "A new customer is PENDIENTE_VALIDACION; … each is a step of the customer's approval round (subject type
    CUSTOMER, two steps)". It gains a clause: a batch's members are decided in bulk (BR-CLI-014), each still in its own round. Unchanged
    under decision 1 (a).
  - **BR-CLI-002** (Draft): "A customer's NIT is required and unique among the company's customers …". It becomes "a NIT, or for a
    `PERSONA` a CUI of 13 digits (N-22 b, provisional), unique per kind". Its note "a CUI … waits for UC-SAL" is answered.
  - **BR-CLI-004** (Draft): "Changing a customer's NIT, credit enabled, …, associate (BR-SAL-024; since slice 12d), …". "Associate" becomes
    "segment, employee code, id kind".
  - **BR-CLI-007** (Draft): "Each company has exactly one consumer final customer … NIT "CF", type CONSUMIDOR_FINAL …". It gains "segment
    PUBLICO".
  - **BR-CLI-010** (Draft): "A customer can be validated only when its fiscal profile is marked verified ("perfil fiscal verificado", the
    NIT and name checked against the RTU) …". For a CUI, the CUI and the name are checked against RENAP, through the certifier's lookup
    when there is one (provisional, accountant).
  - **BR-SAL-004** (Draft): "A credit sale is allowed only to an ACTIVO customer with credit enabled …". It gains "whose segment allows
    credit (BR-CLI-013); a limit still to be approved gives no credit (5-L a)". Due date and limit are unchanged (N-6 b).
  - **BR-SAL-021** (Draft): "… current (not yet due, 0 days or less), 1-30, 31-60, 61-90 or over 90 days." It becomes "…, 61-90, 91-120 or
    over 120" (N-19 b).
  - **BR-PAY-007** (Draft): "… current …, 1-30, 31-60, 61-90 or over 90 days." Revised the same way (N-19 b, "payables too").
  - **BR-APR-001** (Draft): unchanged under decision 1 (a). Under (b) it gains the subject `CUSTOMER_BATCH`.
- **Unchanged, checked:**
  - BR-CLI-003 (Draft): days 1 to 365 and a limit above 0 (5-J a).
  - BR-CLI-009 (Draft): the reason stays (5-K a).
  - BR-CLI-012 (Draft): 112010107 is its role's account (N-7 b). Its sales-account sentence is revised by `T-PRICE.md` (R-21 b, D3
    narrowed), not here.
  - BR-CLI-005.
  - BR-PRL-014 (Draft; R-19 a).
- **Glossary first:** segmento de cliente, padrón de asociados (lote), depuración de clientes, contrato institucional, CUI, código de
  empleado. `docs/domain/guatemala.md` gains the CUI as a DTE receiver; today it has no CUI entry.

## Design

**Lock order (as the supplier's and the customer's):** the batch, then its customers in id order `FOR NO KEY UPDATE`, then their rounds
and steps.
- **UC-CLI-012:** set-based, one statement per kind. It refuses when no member is at the step. The answer counts the members acted on and
  lists those left out.
- **UC-CLI-014:** locks the chosen customers in id order, then asks `CustomerHolds.balances` under the locks.

**Bulk validation and BR-CLI-010:** a member not marked verified refuses the action (`CLI_NOT_QUALIFIED`, with the members named). The
loader can mark each row `fiscalVerified`, as UC-CLI-003 does.

**The roster file:**
- CSV, read in the browser as the bank statements (10a) and the DTEs (10b) are. Excel waits, as N-3b's does.
- The web shows each row's refusals from the server before the batch is sent again.
- Up to 500 rows a request: V231's roster is 183.

**Credit scope** (verified in V231):
- the form forces `EMPLEADO` and `PUBLICO` to cash, and lets `SOCIO` and `INSTITUCIONAL` have credit (L28360–28361, L28374);
- the administrative invoice refuses credit only to `EMPLEADO` and `PUBLICO` (`registrarVenta29`, L15078);
- the till allows credit only to an `ACTIVO` `SOCIO` with credit (`credito` L28051, used by `isEmployeeCredit38` L19115 and L19560);
- an `INSTITUCIONAL` customer is never offered at the till (L28050).

So institutional credit on Ventas invoices stays. BR-CLI-013's credit-by-segment and the web's counter filter together give V231's "SOCIO
only at the till". No server test of "the till" is needed.

**Associate credit (N-6 b, step 1).**
- **The sale:** an ordinary credit sale, from "Nueva factura" or the counter's new "Crédito". It has a limit and a due date (BR-SAL-004),
  and is collected by receipt (UC-SAL-009) or at the till's cash receipt.
- **What V231 does that is not ported:** V231's SOCIO has no days, since payroll sets the timing (L28365–28366). Ours keeps 1 to 365 days
  (5-J a). The web offers 30 days for a `SOCIO`.

**Web.**
- **The group "Cuentas por cobrar"** (1g c). T-UI adds the group id `receivables` to `RAIL_GROUP_IDS`
  (`web/projects/core/src/lib/access/menu.ts:37` area). T-AR moves the entries that sit in `sales` today (`rail.ts:71-74`), in V231's
  order:
  1. Maestro de clientes (`customers`);
  2. Saldos y vencimientos (`receivables`);
  3. Solicitudes y autorizaciones (`customer-approvals`, which gains the tab "Lotes");
  4. Descuentos por segmento (T-PRICE's screen);
  5. our extra at the end: Cobros (`receipts`).
- **Style:** these are screens V231 restyled (`#ar207`, style L27983), so they take the navy-workspace components (1i a) with orange
  `#F2A249` as the main action (1e a), from T-UI's tokens.
- **Frame:** routed pages with the rail (1d a). Full screen is decision 4.
- **The customer dialog:**
  - "Segmento" replaces "Asociado";
  - "Código de empleado" for `SOCIO`;
  - "NIT / CUI" with the kind (CUI only for "Persona individual");
  - "Contratos" for `INSTITUCIONAL`, as V231's `ar-contracts`;
  - credit is disabled for `EMPLEADO` and `PUBLICO`.
- **New pages:**
  - "Cargar padrón" (UC-CLI-010), from the tray;
  - the batch's page with "Validar lote", "Aprobar lote" and "Rechazar lote" (UC-CLI-011/012);
  - "Depuración de clientes" (UC-CLI-013/014), behind `customer.block`.
- **The aging chart and tables** show six buckets (`receipt-rules.ts:274`, `invoice-rules.ts:149`).
- **The counter:** "Crédito" for a credit-enabled `SOCIO` (`web/projects/areas/sales/src/counter`), shared with T-PRICE.

**Docs:** UseCase-CLI's parity table (`backend/usecase/UseCase-CLI.md:53-92`) is re-cited from V52/V136 to V231 `ClientesAR`, and
UseCase-SAL's E6, A4 and UC-SAL-006 are revised to match.

## Stages (each green on `scripts/verify.sh`; `--e2e` once a screen changes)
1. **Segments.**
   - Glossary and rules: BR-CLI-013, BR-CLI-002/004/007/010 revised.
   - The `customer` migration: segment, employee code, id kind, `PERSONA`, `associate` dropped behind the derived api field.
   - UC-CLI-001..004.
   - Seeds, with 112010107.
   - db-reviewer.
   - **Merges before T-PRICE's segment discount.** Its web (dialog and list) follows the same stage.
2. **Credit, CUI and aging.**
   - BR-SAL-004 and UC-SAL-003's credit step, with the counter's "Crédito".
   - `receiver_id_kind` on the sale, the DTE receiver through `sales.api.FelCertifier` and the simulator in `integrations`, and the sales
     book.
   - The six buckets: BR-SAL-021 and UC-SAL-006, and BR-PAY-007 and UC-PAY-005 in T3's files.
   - Rebased on T-PRICE's UC-SAL-003 if that merged first.
   - Advisor first: posting is untouched, but the sale and FEL are.
3. **Roster batch.** BR-CLI-014, UC-CLI-010..012, `customer_batch`, the bulk steps through `approval.api.Approvals`; web and e2e with an
   invented roster of 5 rows. Advisor first (approvals); db-reviewer.
4. **Clean-up and contracts.**
   - BR-CLI-015/016, UC-CLI-013..015, `customer_contract`.
   - The group's menu move once T-UI's group id exists.
   - `scripts/demo-data.py` (segments, a batch, a contract), the demo manual's paths, and the parity rows.

## Touches the serial core / other tracks
- **Approval (serial core).**
  - Under decision 1 (a), the engine is unchanged: the bulk action writes one step per member's round through `approval.api.Approvals`,
    and `customer_guard`'s check that a round is the customer's own (`V20261124120100__cli_customer.sql:145`) stays true.
  - Under (b), it is an ADR-0017 amendment: a subject `CUSTOMER_BATCH` with two steps, and that guard rewritten so a member may name its
    batch's round. That is serial core, ordered against T1, and goes to the advisor first.
  - Either way, stage 3 goes to the advisor before the merge.
- **No posting, void or period change.** 112010107 is a seed and role change; the sale's entry shapes are unchanged.
- **FEL (ADR-0018):** the receiver's id kind changes `sales.api.FelCertifier` (`FelCertifier.kt:28`, `receiverNit`) and the simulator in
  `integrations`. The certifier's contract, `arquitectura-tecnica.md` §3.4.2, gains the CUI.
- **T-PRICE.**
  - The split and order are as above.
  - UC-SAL-003, `SaleService.kt` and the counter are shared: the second to merge rebases.
  - **For T-PRICE's list:** a credit sale at the counter is not counted in the cash session, so under today's "till" test (BR-SAL-024, a
    sale counted in a cash session) a `SOCIO` buying on credit gets no segment discount. V231 applies the rate on credit too. T-PRICE
    decides the test (`T-PRICE.md`, decision 5; recommended: count a counter credit sale in the cashier's open session).
- **T3.**
  - UC-PAY-005, BR-PAY-007 and `PayablesService.kt` are in `purchasing.pay`, which T3 owns. Proposed: T-AR changes them in stage 2 in one
    small commit, reviewed by T3's owner; alternatively T3 takes it.
  - Later, 14b's employee partner is what N-5b's matching of a `SOCIO` to an employee will read (with 20).
- **T-UI:** the group id, the navy-workspace components and the orange token. T-AR's web rebases on T-UI's shell.
- **T-DASH:** no board shows aging buckets (`backend/modules/reporting` does not read them; round 7). The receivables tile reads the
  subledger (F-2 a), so 112010107 does not move it.
- **15c / 15d (T4).** 15c's reserved customer ids are used here. 15d keeps R-15 (c-51 a).
- **Shared files:**
  - `ERROR_CODES.md`: `CLI_CLEANUP_REFUSED`, and `SAL_CREDIT_NOT_ALLOWED`'s params;
  - `PERMISSIONS.md`: text only;
  - `openapi.json`, regenerated;
  - `backend/CLAUDE.md`: `partners.api.Customers` gains the segment;
  - the glossary and `guatemala.md`;
  - `db/seeds/`.

## Conflicts, and the Confirmed rules the answers change
**No conflict between rules, and no Confirmed rule changes.** Every revised rule above is Draft. Checked:
- BR-TAX-004 (Confirmed) already names the CUI as a receiver id, so N-22 b fits it.
- BR-NUM-002 (Confirmed) stands: customers keep `CLI-YYYY-NNNNNN`. V231's `CL-SAP-…` and `CL-<uuid>` codes (L28099, L28372) are not
  ported, and the employee code is a field of its own.
- BR-APR-002 (Confirmed) is applied per round; BR-SUP-001 (R-1 a) keeps BR-CLI-004 by R-2 a.
- BR-CLI-001's "never deleted" holds: the clean-up inactivates.

**A consequence, not a conflict:** under R-2 a, a later change to a `SOCIO`'s limit takes that associate out of `ACTIVO` until it is
approved (BR-CLI-004), so the associate cannot buy meanwhile. Giving a limit in the roster's row avoids it at the start.

## Accountant flags (card numbers assigned by the orchestrator)
- **a-NN, N-22:**
  1. Does a FEL credit invoice to a person identified by CUI, with no NIT, meet SAT's rules?
  2. What does "verified" mean for a CUI (RENAP, or the certifier's lookup)?
  3. Must the NIT check digit come first?
- **a-NN, N-7:** Does 112010107 "Clientes locales" join the chart, and do 112010101/102 stay in use?
- **a-NN, R-19 and N-6** (with the labour reviewer):
  1. Is a store purchase deducted from wages an employer–worker debt (BR-PRL-014, Código de Trabajo art. 99)?
  2. Do five pay periods apply?
  3. Does a written authorisation allow fewer?
  4. Does the answer change if the creditor is the Asociación Solidarista (c-58 b)?

## What waits
- **For payroll (20):**
  - the instalment plan (Abarrotes next month, Souvenirs in instalments; V231 L28366, L28480–28495);
  - the payroll deduction that posts the collection (Dr salaries payable, Cr the associate's receivable, applied like a receipt);
  - "Cuotas de nómina" and "Conciliar abono" (L28458);
  - the `SOCIO`'s match to the employee master and association membership (N-5b's second half, with 14b);
  - BR-PRL-014 per R-19;
  - the payroll month on "Cuenta corriente".
- **For slice 21 (5-N c):**
  - contract billing: the rate on the contract's post with V231's emission re-check;
  - a Ventas invoice naming a contract (V231 `contratoVenta`, L28556–28559), unless decision 5 takes it now;
  - rentals as contract lines beside guard posts (round 5, N-5d);
  - BR-SAL-023's "except contract lines".

## What the user decides at this list
1. **How "one bulk approval round" is built.**
   - **(a), recommended:** one round per customer, as today, decided in bulk by two people (UC-CLI-012). The engine, `customer_guard` and
     the tray stay as they are, and a member can still be fixed alone.
   - **(b):** a batch subject type, one round for the whole batch. This needs an ADR-0017 amendment (serial core) and the guard rewritten.
2. **The clean-up's proposal.**
   - **(a), recommended:** the `ACTIVO` `ANTERIOR` customers, V231's "not on the roster and not entered anew".
   - **(b):** as (a), plus customers with no sale since a chosen date. That needs a new read from `sales` through
     `partners.api.CustomerHolds`.
3. **Who may carry a CUI.**
   - **(a), recommended:** only a customer of the new type `PERSONA`.
   - **(b):** any customer. Then a company could be named by a person's CUI.
4. **The frame of "Cuentas por cobrar"** (1d left it to round 5, which did not ask).
   - **(a), recommended:** routed pages with the rail, in navy-workspace style.
   - **(b):** a full-screen workspace like the boards (1d b), with in-page tabs in place of rail entries.
5. **A Ventas invoice naming an institutional contract now** (V231 L15078, L28556).
   - **(a), recommended:** no, it comes with slice 21's billing.
   - **(b):** now, an optional `contractId` on UC-SAL-003, checked in force at the sale's date.
6. **The scope of credit.** The answer reads "SOCIO only" (N-6 b); V231 also gives `INSTITUCIONAL` customers credit on Ventas invoices
   (L15078, L28360–28361), and today's credit customers become `ANTERIOR` at the migration.
   - **(a), recommended:** credit for `SOCIO` (the till and invoices), `INSTITUCIONAL` (invoices; never offered at the till) and
     `ANTERIOR` as migrated, until each is classified (BR-CLI-013 as drafted). No existing credit customer loses credit at the migration.
   - **(b):** `SOCIO` only, everywhere. Institutional credit ends, and every migrated credit customer loses credit until it is classified
     `SOCIO`.
   - **(c):** as (a), but `ANTERIOR` loses credit at the migration.

## V231 parity notes
| V231 | Here | Status |
|---|---|---|
| Five segments (L28044); the consumer final `PUBLICO` (L28045) | `customer.segment` | same (N-5 a) |
| The roster of 183 associates embedded, created `ACTIVO` with credit and a pending limit, no round (L28056, L28098–28103) | UC-CLI-010..012: the client's own load, bulk two-person approval, credit off until a limit | deliberate (N-5 b, 5-L a); never real data in our files |
| `depurar` at sign-in: silent, no balance check, no reason (L28077–28086, L20077) | UC-CLI-013/014 | deliberate (N-5 c): a proposal confirmed with a reason |
| Institutional contracts, line, unit, dates (L28269, L28384–28385) | UC-CLI-015 | same; their sale link and billing in 21 |
| Credit: `SOCIO` at the till, not `EMPLEADO`/`PUBLICO` on invoices (L19115, L19560, L15078) | BR-CLI-013, BR-SAL-004 | same |
| `SOCIO` with no credit days; days 1–3,650 for others (L28365, L28375) | 1–365 for all | deliberate (5-J a) |
| NIT optional for a `SOCIO` with a SAP code, shown "Pendiente" (L28378) | a CUI for a `PERSONA` | deliberate (N-22 b, provisional) |
| Receivables always 112010107 (L28210) | the `RECEIVABLES` role on 112010107; a customer's own sibling account kept | same account (N-7 b); BR-CLI-012 kept |
| Seven buckets with "Sin fecha" (L28263) | six; every credit sale has a due date | deliberate (N-19 b) |
| An active customer stays active while a change waits (L28401) | BR-CLI-004: out of `ACTIVO` until approved | deliberate (R-2 a) |
| Inactivation with no reason (L28522) | reason required | deliberate (5-K a) |
| Codes `CL-SAP-…`, `CL-<uuid>` (L28099, L28372) | `CLI-YYYY-NNNNNN` and an employee-code field | deliberate (BR-NUM-002, Confirmed) |
| Payroll instalments, "Cuotas de nómina" (L28366, L28409–28495) | — | waits for 20 (N-6 b) |
