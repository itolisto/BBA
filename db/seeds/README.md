# Seeds

Demo data for local and test databases (ADR-0011). **Never run in production**: `000_guard.sql` stops the run unless the database itself carries `bba.allow_seeds = on`, which `db/bootstrap` sets only when the database is created with `BBA_ALLOW_SEEDS=on` (the local stack). Every seed file includes the guard first, so running one file by hand is guarded too.

Files run in name order and are idempotent. They only add (or fill a column that is still empty, as `120_demo_item_catalogue.sql` sets a demo product's class only while it has none): a row removed from a seed file (for example a permission a profile no longer has) stays in a database that was already seeded, so recreate the local database after such a change. RLS is forced on every tenant table, so each block binds its tenant with `SET LOCAL app.tenant_id` before it inserts, even as the owner.

| File | Loads |
|---|---|
| `000_guard.sql` | Nothing; refuses to continue outside a local or test database |
| `010_demo_tenants.sql` | Four demo tenants: the second one for a person with users in two companies (BR-AUTH-005), since slice 23a the Asociación Solidarista, and since T-PRICE the practice company (both below) |
| `020_demo_profiles.sql` | The eight confirmed profiles of `backend/PERMISSIONS.md` and, since increment 7a, the three sales profiles, and since increment 7d `CAJERO`, with their permissions, in the four tenants. Kept in step with that file by hand |
| `030_demo_users.sql` | The demo people and their users (below) |
| `040_demo_chart.sql` | The V41 chart of accounts in the four tenants, from `data/chart_of_accounts_v41.csv`. Run from this directory: it reads the file by a relative path |
| `050_demo_periods.sql` | The fiscal year 2026 opened (twelve open periods) in the four tenants |
| `060_demo_dimensions.sql` | The prototype's regions, branches, cost centres and business lines, and the default dimensions of six accounts (below), in the first two tenants and the practice company |
| `070_demo_system_accounts.sql` | The prototype's system accounts (`MAP41`) in the four tenants (below) |
| `080_demo_suppliers.sql` | Five suppliers of the first company, in the statuses the screens show: two active, one under review, one awaiting approval, one blocked; each through real approval rounds by the three purchasing users |
| `090_demo_inventory.sql` | Eight products of the first company (seven goods, one service) with opening stock at three branches and one pending transfer; three products of the second company with the stock its browser tests move |
| `100_demo_bank_accounts.sql` | Two bank accounts of the first company, on the V41 accounts 111020101 and 111020102 |
| `110_demo_customers.sql` | The consumer final of each company, and eight customers of the first company in the statuses and segments the screens show (below) |
| `120_demo_item_catalogue.sql` | The item catalogue in the first two companies and the practice company (slice 12a): the prototype's five classes and their families (V136 `groups`, L13371; codes ours), one family inactive (SO/PRO), each demo product on a family, and since stage 5 the classes' accounts and business lines of V136 (AB, SO, RE, IN; SV none), **provisional** until the accountant answers a-42 (review 4i); they close 113010101, 113020101, 113020401 and their groups to bank movements and expense lines (BR-INV-015). It sets the class of a demo product only while it has none; since T-PRICE stage 4 the Souvenirs class's sales account per branch (V231 `ventasSouvenirPorSede`, L21486: nine branch codes to 411010201 and 411010203..210; 411010202 to none; R-21 b, provisional) |
| `130_demo_account_partner_kinds.sql` | The partner kind of the partner-control accounts in the first two companies and the practice company (slice 12e, BR-COA-008): SUPPLIER on 211010101..211010105, CUSTOMER on 112010101, 112010102, 112010104, 112010105, 112010106 and, since T-AR, the provisional 112010107 (not the card receivables 112010103 nor the provision 112010199). It sets a kind only while the account has none |
| `130_demo_company_profiles.sql` | The company profile of each demo company (slice 23a, UC-ORG): synthetic legal names, NITs (`10000011`, `20000022`, `30000033`, in BR-SUP-007's normal form; made up, though their last digit is what the usual modulo-11 check digit would give (no check digit is validated yet, `docs/domain/guatemala.md`)) and addresses; the first company's legal name is "Empresa Demo, S.A.", which the printed books show and the browser tests read. FEL establishments 1 and 2 in the first company (branches 0101 and 0201 point to them) and 1 in the second (branch 0101); every other branch points to none, as a branch may (BR-ORG-003). A profile or an establishment already there is kept, and a branch is pointed only while it points to none |
| `130_demo_fixed_asset_classes.sql` | The fixed-asset classes in both companies (slice 19a, UC-AST-001, BR-AST-001): the nine own-property classes of the V41 chart with their asset (121010101-109), accumulated (121010185-193) and expense (612010144-152) accounts at the ISR law's maximum rates (BR-TAX-013), **provisional** until the accountant answers a-69 (answer a assumed), codes ours; and three opening assets of the first company (UC-AST-006's shape: depreciated through December 2025, first month January 2026), numbered from the AF counter of 2026. An asset whose previous code exists is not loaded again |
| `140_demo_astra_items.sql` | The client's item master in the first company only (slice 12g; the user's decision of 2026-12-08, V231 round 6, N-2): the 2,574 goods of `data/astra_items.csv` on the families and subfamilies of `data/astra_item_nodes.csv` (below), for purchase, not for sale, with no price, cost or stock. Run from this directory: it reads the file by a relative path |
| `data/chart_of_accounts_v41.csv` | The official V41 chart of accounts, as data. Also read by the backend's `ledger` tests |

## Demo users

Synthetic people with addresses under `example.test` (ADR-0011). Nothing here comes from the prototype's demo users or passwords.

One password for all of them, generated at random on 2026-11-13: `lente-ribera-hebra-enlace-58`

It is written here on purpose, like the local-only database passwords in `docker-compose.yml`: it opens only a database the seeds were loaded into, and the guard keeps the seeds out of any database that is not marked as local. The seed stores its Argon2id hash, made with the backend's encoder.

| Email | Company | Profile | Shows |
|---|---|---|---|
| `admin@example.test` | Empresa Demo, S.A. | `ADMIN` | Everything built so far: the chart, the journal and the periods |
| `contador@example.test` | Empresa Demo, S.A. | `CONTADOR` | Posts journal entries, reads the chart and the periods; cannot void, open, close or reopen (2026-11-18) |
| `auditor@example.test` | Empresa Demo, S.A. | `AUDITOR` | Reads the chart, the journal and the periods and changes nothing: the demo's read-only user |
| `sinperfil@example.test` | Empresa Demo, S.A. | none | No profile, so no permissions (BR-APR-006) |
| `inactivo@example.test` | Empresa Demo, S.A. | `CONTADOR`, inactive | Sign-in refuses it like a wrong password (BR-AUTH-004) |
| `admin2@example.test` | Otra Empresa Demo, S.A. | `ADMIN` | The second company, for tenant isolation by hand |
| `externo@example.test` | both | `AUDITOR` in the first, `ADMIN` in the second | One person in two companies: sign-in asks which one (BR-AUTH-005) |
| `compras@example.test`, `compras2@example.test` | the first, the second | `COMPRAS_AUX` | Requests and changes suppliers (UC-SUP-003, UC-SUP-004); prepares, submits and cancels purchase orders (UC-PUR-003..005, UC-PUR-009) |
| `revisor@example.test`, `revisor2@example.test` | the first, the second | `COMPRAS_REV` | Validates or rejects a supplier under review (UC-SUP-005, UC-SUP-007); reviews, rejects and cancels purchase orders (UC-PUR-006, UC-PUR-008, UC-PUR-009) |
| `logistica@example.test`, `logistica2@example.test` | the first, the second | `LOG_GER` | Approves, rejects, stops and reactivates suppliers (UC-SUP-006..009); authorises purchase orders up to Q25,000.00, rejects and cancels them (UC-PUR-007..009) |
| `tesoreria@example.test` | Empresa Demo, S.A. | `TESORERIA` | Records bank movements (UC-TRE-007); cannot void them |
| `finanzas@example.test` | Empresa Demo, S.A. | `FIN_GER` | Manages the bank accounts and voids bank movements (UC-TRE-003, UC-TRE-004, UC-TRE-008) |
| `ventas@example.test`, `ventas2@example.test` | the first, the second | `VENTAS_AUX` | Requests and changes customers (UC-CLI-003, UC-CLI-004), with their own accounts and dimensions |
| `revisorventas@example.test`, `revisorventas2@example.test` | the first, the second | `VENTAS_REV` | Validates or rejects a customer under review (UC-CLI-005, UC-CLI-007) |
| `comercial@example.test`, `comercial2@example.test` | the first, the second | `COM_GER` | Approves, rejects, stops and reactivates customers (UC-CLI-006..009) |
| `admin3@example.test`, `contador3@example.test`, `auditor3@example.test` | Asociación Solidarista Demo | `ADMIN`, `CONTADOR`, `AUDITOR` (slice 23a) | The third company's own people, so no user of the first two is asked to choose a company |
| `cajero4@example.test`, `supervisor4@example.test`, `precios4@example.test` | Empresa de práctica | `CAJERO`, `COM_GER`, `FIN_GER` (T-PRICE, N-4 b) | The practice company's cashier, the supervisor who co-signs a price off the list, and its price manager |
| `cajero@example.test`, `cajero2@example.test` | the first, the second | `CAJERO` (increment 7d) | Opens, deposits from and closes their own cash sessions; sells for cash or by card and records cash receipts through them (UC-POS-001..005, UC-SAL-003, UC-SAL-009) |

Five wrong passwords from one address, for any emails, lock sign-in from that address for 15 minutes (BR-AUTH-003); a success does not reset the count, so a few mistyped passwords while trying the users above are remembered for 15 minutes.

## The Asociación Solidarista

The third demo company, "Asociación Solidarista Demo" (tenant `…0003`), seeded since slice 23a at the user's answer c-58 b (2026-12-07): the client's solidarity association keeps books of its own (the V41 chart names it as a related company: 112030101, 211020301, 221010201). It has the V41 chart, its system accounts, the profiles, the 2026 periods, its company profile and three users of its own; no dimensions, item catalogue, products, partners or bank accounts, so it can post manual entries (no account of it requires a dimension: the requirements are `060`'s, which skips it; not tried on screen) and read the books and statements but not sell or buy until those are entered on screen.

**A demo seed, not a feature.** The repository creates a company only from these seeds; creating one (with its chart, profiles and first users) is the onboarding plan's, before go-live. The association's own business, its members' savings and loans, is not designed or built: it waits for its own use cases.

## `data/chart_of_accounts_v41.csv`

Source: the prototype's element `astraNomenclaturaOficialV41` (V52), extracted by script on 2026-11-13. Only that element was read. Checked against the prototype's own figures before writing: 364 accounts, 113 grouping and 251 posting; 124, 56, 20, 57, 27 and 80 accounts for first digits 1 to 6; code lengths 1, 2, 3, 5, 7 and 9 only; codes unique and numeric.

Columns: `code`, `name`, `role` (`GROUP` / `POSTING`, from `rol` S / M), `status` (`ACTIVE` / `INACTIVE`, from `estatus` A / B), `parent_code`, and the source's own `tipoFuente`, `centro`, `pagina` and `observacion` as `source_type`, `source_cost_center`, `source_page`, `source_note`. Level and family are derived from the code when the file is loaded (BR-COA-001, BR-COA-005). The currency is GTQ for every account.

Changes made to the source, each one listed:

| Code | Field | Source | Here | Why |
|---|---|---|---|---|
| `61`, `612`, `61201`, `6120101` | name | `GASTOS DE OPERACIËN` | `GASTOS DE OPERACIÓN` | Encoding error in the source |
| `411020501` | parent | `41102` | `4110205` | `4110205` exists and the source's own note calls `411020501` its child ("hija"); the parent is the longest existing prefix of the code |

Left as in the source, for the accountant to confirm:

- `113020201` hangs from `11302`: the intermediate account `1130202` is not in the nomenclature (the source says so).
- `612010108` is named `Cuota IGSS* IRTRA e INTECAP`; the `*` may stand for a comma.
- `4110103` is the only inactive account, and it is a grouping account.
- `4110205` has page 4 and a type the source marks as inferred.
- What `tipoFuente`, `centro` and `pagina` mean. The statements classify by code prefix (BR-FIN-004..006), not by `tipoFuente`.

Not carried over from the prototype, on purpose:

- **The map of system accounts `MAP41`** (L11377: cash, bank, receivables, IVA, inventory, suppliers, sales, returns, cost of sales). Nothing posts automatically yet; it comes with the first module that does.

## Dimensions

`060_demo_dimensions.sql` loads, in the first two tenants and the practice company, the values the prototype's dimensions screen seeds on its first run (UC-DIM; prototype `ensure35` L10197):

- Regions 01 to 04 (`REGION_BASE35` L10177-10182) and their nine branches (`BRANCH_BASE35` L10183-10193). The prototype gives a branch no department; the seed gives each the department its name points to: `0101` ASTRA Zona 12 Guatemala, `0201` Escuintla, `0202` Retalhuleu, `0301` Quetzaltenango, `0302` Huehuetenango, `0401` Teculután Zacapa, `0402` Izabal, `0403` Cobán Alta Verapaz, `0404` Petén.
- Cost centres 01 to 06 with their owners (`ccBase` L10210-10217) and business lines 01 to 07 with their legacy codes (`blBase` L10218-10226). No project, as in the prototype.
- The default account rules of `META41` (L11378-11382), since journal lines carry dimensions (ADR-0015; review 2026-11-20, P5): a default cost centre and business line for `111010101`, `112010102`, `112010103`, `113010201`, `411010101` and `511010101`, and "exigir centro de costo" and "exigir línea de negocio" for `411010101` (sales) and `511010101` (cost of sales). A line on those two accounts must carry both (BR-JRN-013); the entry screen fills them from the defaults (BR-DIM-002), and so does the sale's issue page (UC-SAL-003 step 1, since 2026-11-25): `411010101` is the `SALES` role's account and `511010101` the `COST_OF_SALES` role's (`070_demo_system_accounts.sql`), so a sale to a customer without dimensions of its own is proposed cost centre 02 Ventas and business line 05 Abarrotes from the sales account. No seed changed for it: these defaults were already there. The backend's tests load the chart without these rules.

## System accounts

`070_demo_system_accounts.sql` gives each role of BR-COA-007 the account the prototype's `MAP41` (L11377) names: cash `111010101`, bank `111020101`, receivables `112010102` (since T-AR `112010107`, below), IVA credit `112020101`, inventory `113010201`, suppliers `211010101`, IVA debit `211020201`, sales `411010101`, sales returns `411010501`, cost of sales `511010101`. `CXC_GENTRAC` is not ported (the prototype never reads it). ISR withheld has no account until the accountant answers a-01. Since increment 7d (UC-POS, 2026-11-26): `CARD_RECEIVABLES` names `112010103` ("Clientes tarjetas de credito" in the V41 chart; the prototype's POS labels it "Tarjetas por liquidar - POS"), the prototype's `CXC_CARD` (`MAP41` L11377, the account its POS38 card sales debit, L10972-10975; BR-POS-003); `CASH_DIFFERENCE` ("Diferencias de caja", BR-POS-006): the V41 chart has no cash-difference account, and which account a company names for it, under which group, is the accountant's question a-32 (**pending**). Since the fix round of 7d (2026-11-26, the user's decision) the seed adds, in both demo companies, a **provisional** company sub-account `613010108` "Diferencias de caja (provisional)" (origin `COMPANY`, as UC-COA-005 would create it) and names `CASH_DIFFERENCE` on it, so the demo closes a session with a shortage or an overage. **Why under `6130101` "OTROS GASTOS FINACIEROS"** (group `613` "OTROS GASTOS Y PRODUCTOS"): the one account takes both a shortage (a debit, a loss) and an overage (a credit), and `613` is the only V41 group that holds other expenses and other products together; a shortage, the usual case, is a loss outside operations, which `6130101` holds (beside "Diferencial cambiario", another account whose amounts go both ways); the e2e of 7d used the same code. If a-32 answers otherwise (an employee receivable for a shortage, another group), the company names that account instead (UC-COA-007) and this one is left unused. The seed only adds: an account that already has the code, or a `CASH_DIFFERENCE` row that already exists, is left as it is, so a role a company set to no account stays without one (name it again on "Cuentas del sistema"). Since the fix round of 10a (2026-11-27, parity-10a P4; the user was told): `CARD_FEES` ("Comisiones por tarjetas", BR-TRE-014: the processor's commission a card settlement debits) names V41's own `613010104` "Comisiones Tarjeta de credito" (group `6130101`), which the accountant is asked to confirm in a-33 (**pending**). It is the chart's account for exactly this commission; V41's `613010102` "Comisiones Bancarias" stays the bank debit notes' account (an account a system role names cannot be a bank movement's other side, BR-TRE-005, so `613010104` is now closed to them: no seed, spec or test posts a debit note there). Stage 2 (2026-11-26) had seeded a provisional company sub-account `613010109` "Comisiones por tarjetas (provisional)" instead; the seed no longer adds it, but it only adds, so a database seeded before this change (the local development database) keeps `613010109` and its `CARD_FEES` row until someone names `613010104` on "Cuentas del sistema" (UC-COA-007); a freshly seeded one (the e2e stack) has only `613010104`. If a-33 answers otherwise, the company names that account (UC-COA-007). Since slice T-SUP (2026-12-08, BR-SUP-010 as widened, BR-SUP-022): `SUPPLIERS_FOREIGN`, an EXTERIOR supplier's payables, names V41's `211010105` "Proveedores Importaciones" (V231 L27127 pre-fills it for a supplier from abroad), **provisional** until the accountant confirms it; a database seeded before gets it on the next run, since the seed only adds. Since track T-AR (2026-12-08, the user's answer N-7 b; V231 posts every customer's receivables to it): `RECEIVABLES` names a **provisional** company sub-account `112010107` "Clientes locales (provisional)" under `1120101` CLIENTES, added by the seed in the three demo companies (origin `COMPANY`, as `613010108`; not in the official V41 file `data/chart_of_accounts_v41.csv`, whose loader marks every row `OFFICIAL`), for the accountant to confirm (N-7: does it join the chart, and do `112010101` and `112010102` stay in use). It gets the defaults `060_demo_dimensions.sql` gives `112010102` (cost centre 02, business line 05, neither required), set in `070` since `060` runs before the account exists. No entry is moved: what posted to `112010102` stays there. The seed only adds, so a database seeded before keeps `RECEIVABLES` on `112010102` until someone names `112010107` on "Cuentas del sistema" (UC-COA-007); the demo is reloaded (ADR-0022).

## Suppliers

`080_demo_suppliers.sql` gives the first company five synthetic suppliers (made-up names and NITs, not the prototype's), so the list, the tray and the supplier's page have something in each status. Each is requested by `compras@`, validated by `revisor@` and approved by `logistica@`, as segregation of duties needs (BR-APR-002); the codes come from the company's `PRV` series. The second company has none: its browser tests create their own suppliers there, since a supplier is never deleted.

## The practice company

The fourth demo company, "Empresa de práctica" (tenant `…0004`), seeded since T-PRICE at the user's answer N-4 b (2026-12-08): a
company to practise the counter and the prices in, apart from the real books. The seeds give it what the first company has for
selling: the profiles, the V41 chart and its system accounts, the 2026 periods, the dimensions (`060`), the consumer final and the
partner kinds (`110`, `130`), the first company's eight demo products with their stock and branch prices (`090`, read from the
first company's rows: `which` 4), the item catalogue with each product on its family (`120`), the two bank accounts (`100`: a cash
session's deposit names one), its company profile with one FEL establishment (`130`) and three users of its own (above). Nothing of
V231's real item catalogue (round 6, N-2: that is slice 12g's seed, and it joins only without costs or stock). No suppliers, no
customers besides the consumer final, no documents: `scripts/demo-data.py` adds one cash sale at its counter.

**A demo seed, not a feature.** Seeds never run in production (`000_guard.sql`, ADR-0022): a production practice company is a
tenant created at go-live, with its own users, never this file.

## Customers

`110_demo_customers.sql` first gives each company its consumer final ("Consumidor Final", NIT `CF`, BR-CLI-007) through the migration's own function `customer_final_consumer_create`, as the company's creation will (UC-ORG, later); it takes number 1 of the company's `CLI` series. Then the first company gets six synthetic customers (made-up names and NITs, not the prototype's): three active (one on credit, one on cash, one exempt from IVA with a constancia valid to the end of next year), one under review, one awaiting approval and one blocked. Each is requested by `ventas@`, validated by `revisorventas@` and approved by `comercial@`, as segregation of duties needs (BR-APR-002). The second company has only its consumer final: its browser tests create their own customers there, since a customer is never deleted. Since slice 12d (2026-12-07) two of the first company's customers are associates (BR-SAL-024: the associate discount at the till). Since track T-AR (2026-12-08, BR-CLI-013) every customer has a segment and the two associates are the segment `SOCIO`: two invented persons (type `PERSONA`) with invented employee codes, *Lucía Morales Ejemplo* (`DEMO-0001`, active, since T-AR stage 2 on credit, Q5,000 at 30 days, so the counter offers her "Crédito"; before, cash; the counter's e2e TC-SAL-003-41 sells to her; until T-AR "Distribuidora El Quetzal, S.A." on the same NIT) and *Carlos Ruiz Ejemplo* (`DEMO-0002`, awaiting approval; until T-AR "Farmacia La Salud"). The hotel, the foundation and the builder are `INSTITUCIONAL`; Comercial San Andrés (blocked) and a seventh customer, *Panadería La Espiga* (active, cash), are `ANTERIOR`, as the migration leaves the customers from before the segments (only the owner role may write it); an eighth, *Jorge Castillo Ejemplo* (active, cash), is `EMPLEADO`, identified by an invented CUI (`0123456789999`: its department code 99 is no real CUI's), so a sale's DTE receiver can be a CUI (T-AR stage 2); the consumer final is `PUBLICO`. **The client's real associates are never seeded**: their roster comes only through the client's own load (T-AR stage 3); no name or SAP code of `docs/prototype3/ASTRA_V231.html` is copied here. A database seeded before T-AR keeps its customers (the seed skips a NIT that exists) with the segments the migration gave them.

## Inventory

`090_demo_inventory.sql` follows the prototype's POS demo (`DEMO_PRODUCTS38`, L10766-10779: the codes AB-..., price and cost in cents) for the first company, with synthetic names, plus one service (SV-001). Each product's stock enters as an `APERTURA` movement dated 2026-01-02 through the real movement trigger, so balances and average cost are the database's (BR-INV-001); three branches are below their minimum, so the low flag shows (BR-INV-004). One transfer of 24 units of AB-001 from 0101 to 0201 waits for authorisation, requested by `compras@` through a one-step round, so `logistica@` can authorise it (BR-APR-002). The second company's E2E-001 and E2E-002 hold the stock its browser tests move, and each test moves it back with a reverse transfer, since transfers are never deleted. `APERTURA` is the seeds' only kind until the opening-stock use case of increment 6: the application role cannot write one. Each company is seeded in its own transaction, because the check of a product's tiers runs at commit under the company bound then. Since slice 12d (2026-12-07) the first company has three branch prices (BR-INV-024), each inserted with its history row by `finanzas@` (BR-INV-025; the history guard checks both at commit): AB-010 at 0101, Q38.00 (base Q39.50; the e2e TC-SAL-003-40, TC-SAL-003-41 and TC-SAL-013-02 sell it there), and AB-005 (Q23.00) and AB-003 (Q9.50) at Escuintla (0201). No other spec sells those products at those branches, and the demo script sends no price, so it sells at the list price and needs no supervisor.

## `data/astra_items.csv` and `data/astra_item_nodes.csv`

**Real data, by the user's decision** (2026-12-08, V231 round 6, N-2, "the demo seed: rows too"): the client's item master may seed the demo, without costs or stock; its associates' names and codes never. Both files are written by `scripts/catalogue-seed.py` from the frozen prototype `docs/prototype3/ASTRA_V231.html`, line 6 only (the embedded catalogue, plain JSON); the script reads no other line and prints counts only. Run it again (`python3 -I scripts/catalogue-seed.py docs/prototype3/ASTRA_V231.html`) to rewrite them; it refuses to write when the counts differ from the T-INV list's.

- **Read per row:** code (upper-cased), barcode, name, unit, kind, class, family and subfamily names, load status, review note. **Never read:** the source price, the synthetic reference cost, the stock, the per-row accounts, the short name.
- **Kept:** the rows whose load status is neither "REVISAR ANTES DE CARGAR" nor "NO ACTIVAR" and whose kind is `PRODUCTO`: 2,574 (AB 1,060, SO 1,471, RE 43). The 67 blocked rows, among them the 17 services and the 15 kindless rows (the gift certificates and vouchers of N-20, held for the user), are not written.
- **The code table** (`astra_item_nodes.csv`): 26 class-family pairs and 124 subfamilies. A family whose name in its class is one of `120_demo_item_catalogue.sql`'s keeps that seed's code (13); the other 13 families and every subfamily take a code Claude proposes (the first three letters of the name's first meaningful word, else two and the second word's initial, else two and a digit), **for the client to confirm** (BR-INV-014: codes never change, so a changed table means a fresh demo database). Its column `origen_familia` says which (`120` or `propuesto`).
- **`astra_items.csv`** is in the import's own format (UC-INV-035, "Importar artículos"): an import of the file gives the same catalogue.

`140_demo_astra_items.sql` creates the missing families and subfamilies under 120's active classes, then each good (`ON CONFLICT DO NOTHING` on its code or barcode) with its tier from 0 at 0 ("Sin precio", BR-INV-024), as UC-INV-036 creates it: for purchase, not for sale, not for consumption, minimum 0, presentation `UNIDAD` of 1, its review note; a blank unit becomes `unidad` (19 rows). It stops when a node of the table exists under another name, and leaves out the rows under an inactive node: the 7 goods of SO "Promocionales" and its 2 subfamilies, which 120 seeds inactive (a notice counts them). On a fresh database it creates 13 families, 122 subfamilies and 2,567 goods with as many tiers (its notice, 2026-12-08). The second and third companies get nothing, so the e2e specs that change data keep their small lists.

Exposure: the AWS demo (ADR-0022, plain HTTP) loads every seed, so it shows these item names to whoever reaches it. N-2 decided the seed, not its hosting; since 2026-12-08 the user is asked before every redeploy of the demo (flagged with slice 12g).

## Bank accounts

`100_demo_bank_accounts.sql` gives the first company two bank accounts, one on each of the V41 bank accounts the prototype's system map and chart name (`MAP41` BANCO 111020101, Banco Industrial; 111020102, BAC in quetzales), with made-up numbers. The second company has none: its browser tests create their own on other accounts of the chart.

