### UC-COA-006: List the system accounts

**Goal:** The user sees which account each system role posts to.

**Description:** Returns the system roles of BR-COA-007 (thirteen since 7d, fourteen with 10a, fifteen with slice T-SUP, sixteen with slice 19b stage 2, seventeen with slice 17-adj, nineteen with slice 19c, twenty with slice 17-rest stage 5, twenty-two with slice 15b stage 4, twenty-seven with slice 14h, twenty-eight with slice 14c-1) in a fixed order, each with the account the company names for it, or none. A module that posts by role (ADR-0016) uses these accounts. **7d** (built 2026-11-26, `UseCase-POS.md`; tested under UC-POS-003, TC-POS-003-12): two roles added, `CASH_DIFFERENCE` ("Diferencias de caja", a cash session's shortage or overage, BR-POS-006) and `CARD_RECEIVABLES` ("Clientes tarjetas de crédito", a card sale at the counter, BR-POS-003) after `COST_OF_SALES` and before `ISR_WITHHELD`; UC-COA-007 sets them as any other (BR-TRE-007 applies to them: no bank account's ledger account). The V41 chart has no cash-difference account: the company creates one of its own (UC-COA-005) and names it; which one is the accountant's question (`UseCase-POS.md`, "Module Overview"). **10a** (built 2026-11-26, `UseCase-TRE.md`; tested under UC-TRE-015, TC-TRE-015-04): a fourteenth role, `CARD_FEES` ("Comisiones por tarjetas", a card settlement's commission, BR-TRE-014), after `CARD_RECEIVABLES` and before `ISR_WITHHELD`; UC-COA-007 sets it as any other (one role per account, BR-TRE-007). Its account must not be the bank fees' account (`613010102` Comisiones Bancarias), which bank debit notes post to and which BR-TRE-005 refuses once a role names it: the company names V41's own `613010104` "Comisiones Tarjeta de credito" (the demo's since the fix round of 10a, 2026-11-27, for the accountant to confirm, a-33; stage 2 had seeded a provisional sub-account `613010109`), which BR-TRE-005 then closes to bank movements in turn. **19b stage 2** (built 2026-12-08, `UseCase-AST.md`; tested under UC-AST-013, TC-AST-013-11): a fifteenth role, `ASSET_WRITE_OFF` ("Pérdida por baja de activos", an asset's write-off's book value, BR-AST-015), after `ISR_WITHHELD`; UC-COA-007 sets it as any other. Provisional until the accountant answers a-70 a: the demo names V41's `613010106` "Perdida en venta de Activos fijos". **17-adj stage 2** (built 2026-12-08, `UseCase-INV.md`; tested under UC-INV-033, TC-INV-033-02, TC-INV-033-06): a seventeenth role, `INVENTORY_ADJUSTMENT` ("Ajuste de inventario", the counterpart of an approved stock adjustment, BR-INV-031), last; UC-COA-007 sets it as any other. Provisional until the accountant confirms R-11 a: the demo names `612010160` "Ajuste de inventario de mermas y regalías (provisional)", a company sub-account under `6120101`.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Cuentas del sistema" from the chart of accounts |

**Preconditions:** Permission `account.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-COA-007, BR-APR-005

**Revision UX-16 (designed 2026-12-21; the user's decision UX-16, "warn only"; web only, no endpoint, rule or error changes; provisional on the definition of "provisional", Claude's recommendation, user pre-authorised 2026-12-21):** a role whose mapping is still a suggestion shows a chip "Por confirmar" with an ⓘ ("La contadora confirma esta cuenta; mientras tanto la contabilización funciona") instead of the suffix "(provisional)" in its name. A role is **por confirmar** while its mapping has never been saved by a person (`updatedBy` is `null`, as the seeds write it); saving it through UC-COA-007 confirms it. Nothing blocks a posting. The screen also gets its own menu entry under Configuración (a menu decision of UX-16).

**Prototype:** `MAP41` L11377, applied at L11452; no screen shows it. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/system-accounts` |
| 2 | System | Reads the company's rows under RLS and joins them to the catalogue of roles |
| 3 | System | Answers `200` with one item per role in the catalogue's order; a role the company never set has `account` `null` and `version` 0 |
| 4 | Web | Shows each role's name, what it is used for, and its account (code, name, "Inactiva" when it is), or "Sin cuenta"; "Cambiar" for a user with `account.update` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `account.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Any query parameter answers `400`: the list is the fixed catalogue |

#### API Endpoint

`GET /api/v1/system-accounts`: synchronous. List shape with a fixed set (the catalogue, thirteen roles since 7d, fourteen with 10a, fifteen with slice T-SUP, sixteen with slice 19b stage 2, seventeen with slice 17-adj, nineteen with slice 19c stage 1, twenty with slice 17-rest stage 5, twenty-two with slice 15b stage 4, twenty-seven with slice 14h, twenty-eight with slice 14c-1): **not paginated**, no filter, sort fixed (the catalogue's order).

**Counts:** none.

**Sample Response** `200`, shortened to two items

```json
{
  "items": [
    { "role": "CASH", "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda", "status": "ACTIVE" },
      "version": 1, "updatedAt": "2026-11-20T16:00:00Z", "updatedBy": null },
    { "role": "ISR_WITHHELD", "account": null, "version": 0, "updatedAt": null, "updatedBy": null }
  ],
  "page": { "size": 11, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

**T-PRL P2** (built 2026-12-14, backend; web built 2026-12-15: the screen lists fifty-one roles, with the name and use of `PAYROLL_ADVANCES` and its audit label; TC-COA-006-01 counts them; the enum `SystemRole` holds `PAYROLL_ADVANCES` only, the three roles of P3 stay out of the list until it is built: the query `rows()` leaves out what the enum does not know; BR-COA-007, the user's decision T-PRL D-1): the list holds fifty-one roles, `PAYROLL_ADVANCES` ("Anticipos de nómina", what a payroll advance's payment debits and a settlement's PL credits back, BR-PRL-021, BR-PRL-031) last; the demo names a new 112040113 "Anticipos de nómina (provisional)" under 1120401, provisional on a-71 (V41's 112040105 already holds `ADVANCES`, and an account has one role; seed `070_demo_system_accounts.sql`); the check `system_account_role_ck` already admits it (`V20261214000000__reg_v270_codes`). The other three registered roles join the list with slice P3. Counted by `SystemAccountApiTest` and the e2e of "Cuentas del sistema" (`coa.chart.spec.ts`).

**Slice 14f stage 1** (2026-12-11): the list holds thirty-one roles, `CUSTOMER_ADVANCES` ("Anticipos de clientes", the liability a customer's advance invoice credits until a sale applies it, slice 14f stage 3) and `VAT_WITHHELD_RECEIVED` ("IVA retenido por clientes", the IVA an agent customer or a card processor withholds, BR-SAL-035, BR-TRE-014) last, in that order; the demo names a new 211020111 "Anticipos de clientes (provisional)" under 2110201 (a-63 a) and V41's 112020106 "IVA Retenciones" (a-39 a), both provisional (`V20261212035000__coa_customer_side_roles`); counted by `SystemAccountApiTest` and the e2e of "Cuentas del sistema". Slice 14e made it twenty-nine (`CASH_IN_TRANSIT`).

**Slice 14h** (2026-12-11): the list holds twenty-seven roles, the five tax roles last in this order: `ISR_PAYABLE` ("ISR por pagar"), `ISR_ANNUAL_PAYABLE` ("ISR por pagar anual"), `ISR_PREPAYMENT` ("ISR pagos trimestrales", an asset), `ISO_PAYABLE` ("ISO por pagar") and `VAT_SPECIAL_WITHHELD` ("IVA facturas especiales"), the accounts a payment to SAT of another tax debits (BR-TAX-026, BR-PAY-030); the demo names V41's 211020202, 211020205, 112020103, 211020209 and 211020206, provisional on N-9. No account is added, so the chart's counts stay.

**Slice 14c-1** (2026-12-11): the list holds twenty-eight roles, `ADVANCES` ("Anticipos") last: the account a supplier payment debits when it pays an advance (BR-PAY-045); the demo names V41's 112040105 "Cuentas por Liquidar", provisional on a-52. No account is added.

**Slice 16c** (2026-12-11): the list holds thirty roles with `DUCA_PAYABLE` ("DUCA por pagar") last: the payable to SAT a DUCA credits for its DAI and IVA until they are paid (BR-PUR-017, UC-PUR-024); the demo names V41's 211020208 "Impuestos arancelarios", provisional until the accountant answers a-53 (the count of 29 before it includes `CASH_IN_TRANSIT`, slice 14e).

**T-REF stage 4** (2026-12-24): the list holds fifty-six roles, `CUSTOMER_REFUNDS_PAYABLE` ("Reembolsos a clientes por pagar", what is owed back on a paid credit sale) last (BR-SAL-050, BR-COA-007); the demo names 211020114, provisional.

**Slice 15b stage 4** (2026-12-11): the list holds twenty-two roles, `CASH_SHORTAGE_RECEIVABLE` ("Faltantes de caja por cobrar a cajeros", a cash shortage the reviewer puts on the cashier) and `CASH_OVERAGE` ("Sobrantes de caja", a cash overage), last, in that order (BR-POS-013); `CASH_DIFFERENCE` keeps a shortage the company bears and the deposit corrections; the demo names 112040111 and 421010105, company sub-accounts provisional until the accountant answers a-32 (`V20261211110300__coa_cash_difference_roles`); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **Slice 17-rest stage 5** (2026-12-10): the list holds twenty roles, `FUEL_IDP` ("IDP sobre combustibles", the account a supplier invoice's IDP debits, BR-TAX-030) last; the demo names 612010161 "IDP sobre combustibles (provisional)", a company sub-account under `6120101` (the user, 2026-12-10), provisional until the accountant answers a-66 (`V20261210130000__coa_fuel_idp_role`); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **Slice 19c** (stage 1, 2026-12-09): the list holds nineteen roles, `ASSET_SALE_REVENUE` ("Venta de activos fijos", the price of an asset sold on a sale invoice, IVA aside) and `ASSET_SALE_COST` ("Costo en venta de activos", the book value in the disposal's entry), last, in that order (BR-AST-017); the demo names V41's 421010101 and 511020801, provisional for the accountant (a-70 a); counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema", and UC-COA-007 sets them as any other (`V20261209004000__coa_asset_sale_roles`). **Slice 17-adj** (stage 2, 2026-12-08; merged after 19b): the list holds seventeen roles, `INVENTORY_ADJUSTMENT` last, counted by `SystemAccountApiTest`, TC-POS-003-12 and the e2e of "Cuentas del sistema". **19b stage 2** (built 2026-12-08): the list holds sixteen roles (`ASSET_WRITE_OFF`, after `ISR_WITHHELD`), counted by `SystemAccountApiTest` and the e2e of "Cuentas del sistema". **Slice T-SUP** (designed 2026-12-08): the list holds fifteen roles, `SUPPLIERS_FOREIGN` ("Proveedores del exterior", the payables of an EXTERIOR supplier, BR-SUP-022, BR-SUP-010) after `SUPPLIERS`; the demo names 211010105, provisional for the accountant; the counts of TC-COA-006-01 and TC-COA-006-02 change with stage 2, and UC-COA-007's case is TC-COA-007-16. **10a** (built 2026-11-26): the list holds fourteen roles (`CARD_FEES`), and TC-COA-006-01 and TC-COA-006-02 count fourteen; the new case is UC-TRE-015's (TC-TRE-015-04). **7d** (built 2026-11-26): from the build of 7d the list holds thirteen roles, so TC-COA-006-01 and TC-COA-006-02 count thirteen (the two new roles of BR-COA-007); the new cases are UC-POS-003's (TC-POS-003-12).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-COA-006-01 | System accounts on screen | Seeded demo tenant | Open "Cuentas del sistema" from the chart | The thirty-one roles (thirty-one since slice 14f, Anticipos de clientes on 211020111 and IVA retenido por clientes on 112020106; twenty-nine since slice 14e; twenty-eight since slice 14c-1, `ADVANCES` on V41's 112040105; sixteen since slice 19b stage 2, seventeen since slice 17-adj, nineteen since slice 19c, twenty since slice 17-rest stage 5, IDP sobre combustibles on 612010161, twenty-two since slice 15b stage 4, the cashiers' shortages on 112040111 and the overages on 421010105, twenty-seven since slice 14h, the five tax roles on V41's 211020202, 211020205, 112020103, 211020209 and 211020206); Caja shows `111010101` Caja Tienda; ISR retenido shows 211020204 (seeded since slice 14a; "Sin cuenta" before) | | e2e |
| TC-COA-006-02 | Body and order | Cash set to `111010101` | `GET` | `200`, thirty-one items in the catalogue's order (thirty-one since slice 14f, twenty-nine since slice 14e, twenty-eight since slice 14c-1; sixteen since slice 19b stage 2, seventeen since slice 17-adj, nineteen since slice 19c, twenty since slice 17-rest stage 5, twenty-two since slice 15b stage 4, twenty-seven since slice 14h) | Cash with its account and `version` 1; the others `account` `null`, `version` 0; `page.hasNext` false | api |
| TC-COA-006-03 | Invalid parameters, no permission | none | `?sort=role`; a user without `account.read` | `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | `params.param` is `sort`; `params.permission` is `account.read` | api |
| TC-COA-006-04 | Tenant isolation | Cash set in tenant A | `GET` as a user of B | Every role of B without an account | A's account does not show | api |
| TC-COA-006-05 | Read only for a reader | The auditor (`account.read` only) | Open "Cuentas del sistema" | The roles and their accounts | No "Cambiar" | e2e |
| TC-COA-006-06 | The role of the payroll advance (T-PRL P2) | The seeded demo tenant | `GET`; open "Cuentas del sistema" | `200`; the fifty-one roles | `PAYROLL_ADVANCES` last with 112040113 and `version` 0 on a fresh company; the list counts fifty-one (TC-COA-006-01 and -02 read fifty-one from T-PRL P2); since T-REF stage 4 the list counts fifty-six and `CUSTOMER_REFUNDS_PAYABLE` is last | api |
