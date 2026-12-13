# Round 7: dashboards (R-16, R-17, R-18, N-16, and the figure sources)

Drafted 2026-12-08 for the chat round (plan §4).
- V231 lines were re-checked by grep: the boards' script `tableros-astra` L28790–28991 and its style L28583.
- The c-cards are quoted from `v136-parity/decisions-2026-12-07.txt`; the chosen letters are in `answers-2026-12-07.txt`.
- The frame of the boards (full screen, orange, their place in the menu) is round 1 (1a, 1d, 1e). This round covers what they show.

**Already agreed with V231, not asked:**
- Panel and Gerencia as pages of their own (c-117 a).
- The ratios 11 ÷ 21 and (11 − 113) ÷ 21 (BR-REP-006; V231 L28924).
- An unassigned row (BR-DIM-002; V231 L28825, L28916).
- A budget tile on the Junta (c-112 b; V231 L28904–28906, built with 18c).
- A five-year comparison (UC-REP-005).
- A reversal counted on its original's business line (V231 L28822–28823). Ours does this by construction: a reversal's lines mirror the
  dimensions (BR-JRN-013).

**Ours stands, not asked:**
- Each figure only for the holder of its permission (BR-REP-008). V231's boards check nothing.
- The ASTRA-only check (V231 L28947, L28963; ADR-0004).
- Integer basis points, not V231's floating `toFixed(2)+' veces'` (L28923).

---

## R-16. Customer profitability dropped, and a business-line matrix in its place

**V231**
- "Rentabilidad por Cliente" is gone (no match in the file). Its menu slot is now "Rentabilidad por línea de negocio" (L14400), which
  opens a matrix (`matrix()` L28869–28892).
- Reportería's "Resultado por Línea de Negocio" opens the same matrix (`VISTAS.resultBL=VISTAS.rentabilidadClientes`, L28991).

**Ours** (user's answers, Decisiones page, 2026-12-07)
- c-115 **b**: «Como el prototipo: un centro de costo por cliente — Los costos directos se cargan al centro de costo del cliente o de sus
  puestos; luego gastos administrativos asignados, utilidad operativa y margen con semáforo de 18 % y 10 %.»
- c-116 **b**: «Después de la nómina — Se construye con el incremento 20 o 21, cuando cada cliente tiene el costo de sus guardias.»
- V136 plan §5b, Q3: "deferred 2026-11-28, all back: … customer profitability".
- Rail slot `customer-profitability`, "Próximamente" (`rail.ts` L29, L127).

**Options**
- **a)** Keep both: build the business-line matrix now (N-16), and build customer profitability after payroll as c-115/c-116 say. This
  keeps work V231 no longer shows.
- **b)** Drop customer profitability, as V231 does. That reverses c-115 b, c-116 b and Q3, and the matrix replaces it.
- **c)** Build the matrix now, and leave customer profitability parked after payroll until the client confirms they still want it. No
  work is lost either way, because it could not be built before payroll anyway.

**Recommendation: c.** The client removed it in their newest design one day after the user's answers. Nothing is built before payroll,
so asking costs nothing.

**What it changes**
- `rail.ts`: the slot `customer-profitability` becomes the business-line board.
- `UseCase-REP.md`: "Not written yet" and the parity rows for "Rentabilidad por Cliente".
- The V136 plan's item for slices 20/21.

**Flag (client).** Do they still want profitability per customer, the guard-post costing of c-115 b?

---

## R-17. Gerencia: levels and the interpretation text

**V231: Gerencia** (`manager()` L28926–28931)
- Liquidez corriente and Prueba ácida as "1.20 veces" (L28923).
- Caja y bancos, and Resultado antes de impuestos.
- A table by business line.
- "Situación financiera": Activo, Pasivo, Patrimonio, CxC, CxP.
- "Resultados": Ventas netas, Utilidad bruta, Margen bruto, Resultado operativo, Antes de impuestos.
- Links to the statements.
- **No levels and no interpretation text.**

**Ours**
- c-117 **a**: «Como el prototipo: dos páginas propias — Panel de Control y Gerencia con sus tarjetas; cada cifra se lee de la misma fuente
  que Inicio.»
- The 18b list (`v136-parity/lists/18-split.md`): "for Gerencia, the interpretation of each indicator by its level (text in the web) and
  a print".
- BR-REP-007 (Draft): each margin and ratio carries a level: GOOD, WARNING or BAD. It is built on Inicio as the tags "Sano", "Atención"
  and "Riesgo".

**Options**
- **a)** As 18b planned: levels, plus an interpretation text for each level.
- **b)** As V231: no levels and no interpretation. This removes BR-REP-007 from Gerencia, and Inicio's tags would disagree with it.
- **c)** Keep the levels (already built, decided on the server) and drop the interpretation text, which V231 itself dropped.

**Recommendation: c.** It keeps one meaning for the tags across Inicio and Gerencia and skips text V231 no longer has. The margin shown
is F-4.

**What it changes**
- The 18b list: drop "interpretation".
- UC-REP-009 (planned, Gerencia).
- `UseCase-REP.md` parity "Gerencia" row "Interpretación".
- `rail.ts` comment "Panel de control and Gerencia are the page Inicio", which is stale.

**Flag (accountant).** The thresholds of BR-REP-007 wait for question 11a-2-A (`UseCase-REP.md` L362). It never reached the Decisiones
page.

---

## R-18. Panel "Control operativo": critical events, entry count, stock alerts on the total

**V231: Panel** (`panel()` L28932–28937). "Control operativo" lists four counts:
- "Partidas del período";
- "Facturas emitidas en el período";
- "Alertas de existencias actuales" (`alertasStock()`, which compares **the total across branches** with the minimum, L9252–9258);
- "Eventos críticos en el período" (bitácora `sev==='CRITICO'`).

**Ours**
- BR-INV-004 (**Confirmed**, c-09 a): "The flag is per branch, never on the total of all branches."
- `UseCase-REP.md` L259, the critical events: "deliberate: not in the approved list (user, 2026-11-30); the audit log filters by
  severity (UC-AUD-001), for `audit.read`".
- L240, the entries count: "deliberate: not in the approved list (user, 2026-11-30); the periods screen counts each month's entries
  (UC-PER-001)".
- The 18b list left the critical events open: "If it comes back, it needs `audit.read` and a revision of BR-REP-008."

**Options**
- **a)** Ours stands. There is no critical-events count and no entry or invoice count. Low stock stays per branch, as it already shows
  in "Por atender".
- **b)** As a, plus "Eventos críticos" for `audit.read` holders, with BR-REP-008 revised. Stock stays per branch.
- **c)** As V231, including the stock alert on the total. This needs the Confirmed BR-INV-004 reopened.

**Recommendation: a.** It keeps the user's list of 2026-11-30 and the Confirmed rule. Option b is cheap if the client wants the panel to
match V231.

**What it changes**
- a: nothing.
- b: BR-REP-008, UC-REP-008 (planned, Panel), and an audit read in `reporting`.

---

## N-16. The rewritten boards and the business-line matrix (scope card)

**V231** One full-screen frame with five tabs (L28966–28970), all read from the ledger (`build()` L28809–28834, `finance()` L20785–20797):
- **Inicio ejecutivo** (L28938–28944): tiles to the other boards; Ventas netas, Resultado operativo, Saldo de clientes, Saldo de
  proveedores; a table by line.
- **Panel** (L28932): Ventas netas with an invoice count, CxC, "Inventario contable" (113), Caja y bancos; by line; month by month;
  control (R-18).
- **Junta** (L28898–28910): Ventas netas, Resultado operativo, Margen operativo, Presupuesto with % executed; by line; five years;
  regions.
- **Gerencia**: see R-17.
- **Matrix** (L28869–28892):
  - one column per line plus "Total ASTRA", with a line filter;
  - 13 rows (L28835–28840): goods sales, services sales, returns, net sales, product cost, service cost, other cost, cost of sales,
    gross, operating expenses, operating result, operating margin, share;
  - "Ver cuentas contables" adds a row per account;
  - "Aporte al resultado operativo" as diverging bars;
  - "Sin línea asignada"; `LN-CORP` becomes "Corporativo".
- **Filter:** Ejercicio plus Período, meaning the whole year or one month (L28960–28961, `bounds` L28799–28803).

**Ours (built)**
- UC-REP-003 Inicio: at a date `asOf`.
- UC-REP-005 Junta: by `year`.
- UC-REP-002 result by dimension: rows per value with income, cost, expenses, financial and result, over a range of months.
- Panel and Gerencia are planned as 18b (UC-REP-008..009).

**Options**
- **a)** In: the five boards as V231 lays them out, in round 1's full-screen frame.
  - Every figure comes from our sources and rules (F-1..F-4).
  - The matrix is a new use case, or UC-REP-002 extended with the goods/services/discount and cost splits.
  - The filter is year plus optional month: a range of whole months, UC-REP-002's grammar. The subledger figures are taken at the
    month's last day, or today in the current month.
- **b)** In, but only the matrix and the per-line tables; the boards keep our current content.
- **c)** Later or out.

**Recommendation: a.** It is the client's newest design. The matrix's bottom line is UC-FIN-004's `OPERATING_RESULT`, so it agrees with
the income statement to the cent, as BR-REP-005 requires of the result by dimension.

**What it changes**
- Rules: the 18b list is rewritten as the boards' slice (T-DASH, after T-UI's frame). New BR-REP rules for the matrix's splits: 41101 and
  41102, 4110105 and 4110205, 51101 and 51102, as `finance()` L20786–20790 reads them.
- Backend: UC-REP-003 and UC-REP-005 revised; UC-REP-008..009 written; `backend/modules/reporting/.../rep/Dashboards.kt`, `Board.kt`
  and `ResultsByDimension.kt`.
- Web: `web/projects/areas/reporting/src/home`, `board`, `results-by-dimension` and `dashboards/`.
- `UseCase-REP.md` parity tables: re-cited from V136 to V231.

**Flags**
- **Accountant:** the matrix's splits of sales and cost.
- **Client or accountant:** add a "Corporativo" business line? `db/seeds/060_demo_dimensions.sql` seeds seven lines and none corporate,
  so corporate expenses fall under "Sin asignar".

---

## F-1. "Caja y bancos": all of group 111 vs the CASH role plus the bank accounts

**V231:** `cash=b('111')`, the whole group 111 from the ledger (L28922). It is shown on the Panel and on Gerencia.

**Ours**
- UC-REP-003: "Debit less credit of the account the role `CASH` names (BR-COA-007) and of the ledger account of every bank account,
  active or inactive, each account once" (user, 2026-11-30; parity row L230).
- Open question 11a-2-A(4): "Should "Caja y bancos" be the main cash account and the bank accounts, as now, or the whole group 111 "Caja
  y bancos", including the petty-cash funds (1110102)?" It never reached the Decisiones page.

**Options**
- **a)** Ours stands.
- **b)** All of group 111. Petty cash and any other cash account count, the figure matches the balance sheet's "Caja y bancos" line, and
  it answers 11a-2-A(4) provisionally.
- **c)** Show both, on Inicio ejecutivo and the Panel.

**Recommendation: b, provisional.** V231 is the client's answer to our own open question, and it is the simpler ledger figure. The gate
stays `bank.read` with `report.read` (BR-REP-008).

**What it changes**
- The UC-REP-003 tile row, and `accounts` there becomes the count of the group's accounts.
- `rep/Dashboards.kt`: the cash accounts read.
- The cash tile's api test.

**Flag (accountant):** 11a-2-A(4).

---

## F-2. CxC, CxP and stock from the ledger vs from the subledgers

**V231:** `ar=b('1120101')`, `ap=-b('21101')`, `stock=b('113')`, all ledger balances (L28922). The Panel labels the last one "Inventario
contable" (L28934).

**Ours**
- UC-REP-003 takes receivables from C-005 or the aging (`sales.api.ReceivablesTotal`), payables from C-004 or the aging, and the stock's
  value from C-003 or the kardex. Each is gated by its subledger's code (BR-REP-008).
- "The ledger's tiles and the subledgers' may differ: the inventory tile is the stock's own value and group 113 is the ledger's. Each is
  shown as its own figure."

**Options**
- **a)** Ours stands. Ledger 113 already shows as "Inventarios" under Liquidez.
- **b)** The ledger, as V231. The figures then no longer match the aging and stock lists they link to, and the gate becomes `report.read`.
- **c)** Show both, with the difference visible.

**Recommendation: a.** Each tile opens the list that explains it. If round 5 adopts the single receivables account (N-7, 112010107), the
ledger and the subledger converge for receivables anyway.

**What it changes:** nothing for a.

---

## F-3. Regions: net sales only vs net sales plus other income

**V231:** `regions()` (L28911–28919) sums **net sales only**. The share is of net sales. The region is the line's own `dim.region`, and
anything else falls in "Sin región asignada".

**Ours**
- BR-REP-005 (Draft): the result by dimension sums families 4, 5 and 6 "by the value of one kind (region through the line's branch, …)".
- UC-REP-005's `regions` is UC-REP-002's answer, whose `income` is net sales plus other income.
- 11a-2-A(1) notes the mismatch: "its "GRAN TOTAL" differs from the year card's "Ventas netas" by the other income."

**Options**
- **a)** Ours stands.
- **b)** The board's regions show net sales: a `netSales` field is added to UC-REP-002's row, and the board's "GRAN TOTAL" then equals
  "Ventas netas". The result by dimension keeps income. The region still follows the branch, because our lines carry no region
  (BR-ORG-001).
- **c)** Show both columns.

**Recommendation: b.** It removes the mismatch 11a-2-A(1) points out and matches V231's board.

**What it changes**
- UC-REP-002 row (`netSales`).
- UC-REP-005 `regions`.
- BR-REP-005 (a field, not its totals).
- `ResultsByDimension.kt`, the board's web table and chart.

**Flag (accountant):** 11a-2-A(1).

---

## F-4. Operating margin vs net margin

**V231**
- "Margen operativo" (operating result ÷ net sales) appears on the Junta (L28906), the matrix (L28839, L28886) and every by-line table
  (L28855).
- Gerencia shows "Margen bruto" (L28930).
- No board shows a net margin.

**Ours**
- BR-REP-006 (Draft): "the net margin is the result ÷ net sales", where the result is `RESULT_BEFORE_TAX`.
- BR-REP-007 gives the net margin thresholds of 10 % and 5 %.
- UC-FIN-004 already computes `OPERATING_RESULT` (`UseCase-FIN.md` L625; `fin/Statements.kt` L293).

**Options**
- **a)** Net margin only (ours).
- **b)** Operating margin replaces net margin.
- **c)** Show both. The operating margin is added (`OPERATING_RESULT` ÷ `NET_SALES`, basis points), with no level until the accountant
  gives thresholds; the net margin keeps its level.

**Recommendation: c.** It shows V231's figure where V231 shows it, keeps ours, and needs no new section.

**What it changes**
- BR-REP-006 (one more figure).
- BR-REP-007 (no level for the operating margin, for now).
- UC-REP-003 and UC-REP-005 answers (`operatingMarginBp`).
- `rep/Dashboards.kt`, `Board.kt`.

**Flag (accountant):** 11a-2-A(1)/(2), the operating margin's thresholds.

---

## F-5. The matrix's "Caja de prueba" source

**V231**
- The matrix has an "Origen" picker: "Libro contable · GTQ" or "Caja de prueba · GTQ" (L28887).
- "Caja de prueba" reads the **practice till's** sales, not the books: from the browser's IndexedDB, or from a server endpoint
  `/resultado-tienda-prueba` (`BBA38.resultadoPrueba` L19296–19306).
- It is marked "Resultado parcial" when lines lack a cost or an account (L28958–28959).

**Ours:** no practice mode. That is N-4, decided in round 4.

**Options**
- **a)** Out. The boards read the books only.
- **b)** In only if round 4 takes N-4. It would then be a source of its own, marked "Prueba" and never mixed into a book figure.

**Recommendation: a**, unless round 4 takes N-4. Then take b, as a report of the practice till rather than a board source.

**What it changes:** nothing now. It follows round 4.

---

**Answer template:** `R-16 _ · R-17 _ · R-18 _ · N-16 _ (Corporativo: yes/no) · F-1 _ · F-2 _ · F-3 _ · F-4 _ · F-5 _`
