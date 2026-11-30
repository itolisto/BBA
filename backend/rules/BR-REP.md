# BR-REP: Books and reporting

### BR-REP-001: Commercial books
| Field | Value |
|---|---|
| Statement | The tenant keeps four commercial books (inventories, journal, general ledger and financial statements) in Spanish and in quetzales, authorised by the Registro Mercantil, with entries in chronological order and without blanks or erasures. |
| Source | Prototype: the formal journal book and ledger carry "PRELIMINAR — no habilitado" (L12154) and 28 units per page. Law: Código de Comercio arts. 368, 369, 372 and 373 (ICNL copy, off-list, PARTIAL; Decreto 18-2017 may have amended it) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-INV-008, BR-JRN-005, BR-FIN-003. Electronic books, folio rules and the authorisation procedure were not found in a primary text: pending |
| Last reviewed | 2026-11-09 |

### BR-REP-002: Purchases and sales books
| Field | Value |
|---|---|
| Statement | The purchases book and the sales book are separate, chronological and authorised by SAT, and each document carries at least its serie, número and date, the counterparty's NIT and name, the net price and the IVA; the sales book also shows exports and exempt sales, and a monthly summary closes each book. |
| Source | Prototype: books mentioned in `docs/domain/guatemala.md`, with IDP columns. Law: Reglamento IVA arts. 37-39 (SAT copy 2024-05-27, VERIFIED); habilitación by SAT form SAT-7121 (SAT page) |
| Status | Draft |
| Enforced by | UC-SAL-005 (the sales book, increment 7b-1; backend built 2026-11-25); UC-REP-001 (the purchases book, designed 2026-11-28 with slice 11a-1: its content refined by BR-REP-004; marked preliminary until the accountant answers a-24, the book's format; backend built 2026-11-30 (slice 11a-1 stage 2): TC-REP-001-02, TC-REP-001-04); web 2026-11-30 (stage 3: the book on screen, the print with "PRELIMINAR", the CSV; TC-REP-001-01) |
| Related / Conflicts | BR-TAX-016, BR-TAX-024. Folio count and tariff are pending (two sources disagree). BR-REP-004 (refines it for the purchases book). The columns IDP (a-13), T.M. and I.TUR of the prototype's purchases book are not among the contents recorded here: IDP waits for a-13, the other two are dropped unless a-24 asks for them (UseCase-REP.md, parity) |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 designed: Enforced by, Related) |

### BR-REP-003: Books kept up to date
| Field | Value |
|---|---|
| Statement | Books are considered up to date when operations are recorded within the two calendar months that follow. |
| Source | Prototype: none. Law: Código Tributario art. 94 num. 4 (SAT copy 2022-09-27, PARTIAL: Decreto 17-2025 reportedly amends the Código) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PER-002: a period should not close with unrecorded operations older than this term |
| Last reviewed | 2026-11-09 |

### BR-REP-004: What the purchases book lists
| Field | Value |
|---|---|
| Statement | The purchases book of a month lists every live (not voided) supplier invoice whose invoice date, the DTE's date, falls in the month, one row per invoice; it shows the DTE type the invoice stores and the supplier's NIT and name as copied at recording; with IVA credit, the bases of its INVENTARIO lines are its goods, those of its GASTO lines its services and those of its ACTIVO_FIJO lines its fixed assets, with its IVA; without IVA credit, its whole total is shown under "Pequeño contribuyente" when its type is FPEQ and under "No genera crédito" otherwise, with no base and no IVA, so each row's columns add up to its total; the month's summary totals every column. |
| Source | User, 2026-11-28 (slice 11a-1: live supplier invoices only; goods are the stock lines, services the expense lines; the month of the invoice date; the book preliminary until a-24). Prototype `purchaseBookRender` L5277-5287 (every purchase of the range, every base under "Compras", "Servicios" always empty, the base from total/1.12 when none is stored), not ported. User, 2026-11-28 (the 11a-1 decisions, Claude's recommendations accepted): D1, the invoice stores its DTE type (FACT, FCAM, FPEQ), the type of an invoice recorded before inferred and marked; D3, the supplier's NIT and name copied at recording, as a sale keeps its receiver; D4, an invoice without credit in "No genera crédito" or "Pequeño contribuyente" with no base, as the sales book's exempt sale. D2 (the coordinator's call, 2026-11-28): fixed assets keep their own field in the API and the CSV and are shown under "Compras" on screen until a-24 |
| Status | Draft |
| Enforced by | UC-REP-001 (main flow; TC-REP-001-02, TC-REP-001-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-001-01) |
| Related / Conflicts | Refines BR-REP-002. BR-PAY-008 (the bases and IVA as stored per line), BR-PAY-011 (a void, which needs the invoice's period open, so a month's book does not change while the month is closed), BR-INV-011 (the stock date is not the book's date), BR-TAX-016 (IVA credit rests on an invoice recorded in this book: a voided one is not), BR-REP-003 (books up to date within two months: an invoice dated in a past month is recorded while its period is open). No conflict found (registry searched 2026-11-28). The sales book lists a cancelled DTE as an "Anulada" row (UC-SAL-005); this book leaves a voided invoice out, confirmed by the user 2026-11-28: a voided supplier invoice is the company's own correction, an annulled sale DTE is a fact at SAT. BR-PAY-008 (an FPEQ gives no credit), BR-TAX-006 |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (the user's decisions D1..D4) |

### BR-REP-005: Result by dimension
| Field | Value |
|---|---|
| Statement | The result by dimension for a range of months of one fiscal year sums the journal lines of families 4, 5 and 6, posted and voided alike, by the value of one kind (region through the line's branch, branch, cost centre, business line, project) into the sections of the income statement, with one row "Sin asignar" for the lines that carry no value of that kind and no value guessed; its totals equal the income statement's for the same range to the cent. |
| Source | User, 2026-11-28 (slice 11a-1: one row per value of the chosen kind plus "Sin asignar", income, cost, expenses, result and share, a period range, totals equal to UC-FIN-004's to the cent, classification by BR-FIN-004 never by the prototype's prefixes; CSV and print). User, increment 2 (2026-11-20, ADR-0015, BR-DIM-002): no guessed value, an "unassigned" row. Prototype `bbafRegion` L4081-4090, `bbafBusinessLine` L4092-4100 (prefixes 4, 5, 6-8, 9; the business line guessed by `dimsForPartida` L3953), not ported. Claude's choices (Draft): the columns as sums of BR-FIN-004's sections with the financial items a column of their own, the share in basis points of the total income, the rows of every active value and of an inactive one with lines |
| Status | Draft |
| Enforced by | UC-REP-002 (main flow; TC-REP-002-02, TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01); UC-REP-005 (`regions`: UC-REP-002's figures for the year's range; TC-REP-005-03), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | Refines BR-FIN-004 (the same sections, by dimension) and BR-DIM-002 (the unassigned row it calls for). BR-FIN-001, BR-FIN-007 (one fiscal year), BR-ORG-001 (the region follows from the branch). ADR-0015 P8: answered from the lines, measured at build |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 |

### BR-REP-006: The dashboards' key figures
| Field | Value |
|---|---|
| Statement | At a date `asOf` of fiscal year Y: net sales are the income statement's `NET_SALES` (BR-FIN-004) of the entries dated from January 1 of Y to `asOf`, and the result its `RESULT_BEFORE_TAX` over the same days; the gross margin is (net sales − cost of sales) ÷ net sales and the net margin is the result ÷ net sales; the current ratio is the balance at `asOf` of group 11 (Activo corriente, debit less credit) ÷ that of group 21 (Pasivo corriente, credit less debit), and the quick ratio is (group 11 − group 113 Inventarios) ÷ group 21, the balances carrying every year before (BR-FIN-007); each margin and ratio is an integer in basis points (× 10 000), rounded half away from zero, with no floating point, and is empty (shown "—") when its denominator is 0 or below. |
| Source | User, 2026-11-30 (slice 11a-2: net sales from the income statement, the margins and the two ratios on V41 groups 11, 113 and 21, integers in basis points, "—" when the denominator is 0). Prototype `VISTAS.gerencia` L5585-5620 (liquidez corriente = (cash + cxc + inv) / max(total pasivo, 1); prueba ácida = (cash + cxc) / total pasivo; margen bruto, margen neto), not ported: it divides by total liabilities and its cash reads legacy accounts V41 does not have. Claude's choices (Draft, for the accountant with question 11a-2-A of `UseCase-REP.md`): a denominator below 0 (net returns above sales, liabilities with a debit balance) is empty like 0; the rounding of BR-REP-005 |
| Status | Draft |
| Enforced by | UC-REP-003 (main flow, "The tiles"; TC-REP-003-02, TC-REP-003-03, TC-REP-003-04), UC-REP-005 (the years and the year's figures; TC-REP-005-02), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | Uses BR-FIN-004 (the sections) and BR-FIN-005 (groups 11 and 21), BR-FIN-007 (each year's result starts at zero, the balance-sheet groups carry everything before), BR-FIN-001 (posted and voided entries both count). BR-REP-007 (their levels). No conflict found (registry searched 2026-11-30 for kpi, ratio, margin, liquidez, dashboard) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 |

### BR-REP-007: The levels of the key figures
| Field | Value |
|---|---|
| Statement | Each margin and ratio of BR-REP-006 carries a level: GOOD when it is at or above its first threshold, WARNING when at or above its second, BAD below it, and none when the figure is empty; the thresholds are the current ratio 1.20 and 0.90, the quick ratio 0.85 and 0.65, the gross margin 20 % and 12 %, the net margin 10 % and 5 %, the same for every company until a company setting replaces them. |
| Source | User, 2026-11-30 (slice 11a-2: the prototype's thresholds, fixed for now, company settings later). Prototype `metricClass` L5598-5607 (`VISTAS.gerencia`), whose ratios divide by total liabilities (BR-REP-006): thresholds tuned for that ratio, asked of the accountant (question 11a-2-A) |
| Status | Draft |
| Enforced by | UC-REP-003 (`level` on each figure; TC-REP-003-04), UC-REP-005 (the year's figures), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | Refines BR-REP-006. No conflict found (registry searched 2026-11-30) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 |

### BR-REP-008: Each part of a dashboard only for whoever may read its data
| Field | Value |
|---|---|
| Statement | The home page, the work waiting for a person and the control centre show each tile, line or section only to a holder of the permission that already shows the data behind it elsewhere (the books' figures `report.read`; cash and banks `bank.read`; receivables `sale.read`; payables `supplier_invoice.read`; the stock's value `stock.read` with `stock_cost.read`; the periods `period.read`; the sales' states `sale.read`; cash sessions `cash.read`; the received DTEs' alerts `dte_import.read` with `supplier_invoice.read`; an approval subject's rounds its own read permission); a part the person may not read is answered empty (`null`), never as zero, and no count or figure is shown to someone who cannot open the list or report it comes from (the payables at an earlier date, the payables aging's total, need `payment.read` besides `supplier_invoice.read`). |
| Source | User, 2026-11-30 (slice 11a-2: the home page for every signed-in user, each tile only for the holder of the permission that shows its data; the control centre with `report.read`). Claude's choices, accepted as the coordinator's calls (2026-11-30): the inventory value needs `stock_cost.read` besides `stock.read`, as every stock value does (UC-INV-001..003, UC-INV-006); the control centre's sections are cut by their source permissions under `report.read`. The coordinator, 2026-11-30: nothing is widened, so the payables before today need `payment.read` too. Prototype: no permission check on any of the five screens (only three cards of the Panel behind `puede('reportes')`, L3047-3050), not ported |
| Status | Draft |
| Enforced by | UC-REP-003 (main flow, A1; TC-REP-003-05), UC-REP-004 (step 3; TC-REP-004-07), UC-REP-006 (step 3; TC-REP-006-04), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2: one gate, `reporting.rep.mayRead`, for every tile, line and section, and its matrix of each code alone and of each pair, `rep.DashboardGatesApiTest`) |
| Related / Conflicts | BR-APR-005 (fine-grained permissions), BR-APR-006 (no profile, nothing). `PERMISSIONS.md`, "REP". No conflict found (registry searched 2026-11-30) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 |

### BR-REP-009: What waits for a person
| Field | Value |
|---|---|
| Statement | The work waiting for a person counts only what that person may do now: the next step of an open approval round of a supplier, a customer, a purchase order, a supplier payment or a stock transfer, when the person holds the step's permission and segregation of duties does not bar them (BR-APR-002); a cash close waiting for review that the person neither opened nor counted, for a holder of `cash.read` and `cash.operate` (BR-POS-007); for an issuer (`sale.create`), the sales pending certification and those the certifier rejected in the last 30 days; for a holder of `sale.void`, the sales whose cancellation is pending; for a holder of `dte_import.create`, the received DTE rows with an alert in the batches imported in the last 90 days, the older batches reached through the import list; for a holder of `stock.read` who may buy or move stock, the products low at one branch or more (BR-INV-004); each line also needs the code that reads the list it opens, and each count comes with that list. |
| Source | User, 2026-11-30 (slice 11a-2: "Por atender", a card of the home page; approval steps respecting segregation of duties, sales pending or rejected at FEL, sale voids pending, cash closes waiting for review, DTE rows with alerts, products under minimum). User, 2026-11-30, at build of stage 1: the DTE alerts only of the batches imported in the last 90 days, with a link to the import list for the older ones (the read over every batch measured at about 0.5 s for a company that never records nor discards its rows). Claude's choices, accepted as the coordinator's calls (2026-11-30): stock transfers counted with the other approvals (an approval subject of the engine, ADR-0017); the 30-day window of the rejected sales (a rejection is final, BR-SAL-013, so an unbounded count would never clear); who may act on each line. Prototype: none (no pending-work item on any screen; `alertasStock` L1296-1303 counts products whose total across branches is at or below the minimum, not ported: BR-INV-004) |
| Status | Draft |
| Enforced by | UC-REP-004 (main flow, "The lines"; TC-REP-004-02..06), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | BR-APR-002 (who may take a step), BR-PUR-002 (the reviewer of a purchase order does not authorise it), BR-POS-007 (the review of a close), BR-SAL-010, BR-SAL-013, BR-INT-004 (the analysis that raises a DTE's alert), BR-INV-004 (the low flag, per branch). No conflict found (registry searched 2026-11-30) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 |

### BR-REP-010: The control centre
| Field | Value |
|---|---|
| Statement | The control centre shows the periods of the current year with their state and the documents that hold each one's close (BR-PER-005); the last run of the weekly check of the stored balances against the journal lines, with when it ran, the balance rows it checked, how many differ and its result, flagged stale when it is older than eight days and absent when it never ran; and the documents waiting for an outside party or a second person: sales pending certification, rejected in the last 30 days or with their cancellation pending, cash closes in review, bank statements still open, batches of received DTEs with alerts imported in the last 90 days (user, 2026-11-30), and open approval rounds by subject. |
| Source | User, 2026-11-30 (slice 11a-2: periods and their state, the last weekly balance check and its result, the documents waiting on an outside party or a second person; the check's result stored). User, 2026-11-30, at build of stage 1: the DTE batches with alerts only among those imported in the last 90 days (as BR-REP-009). Prototype `controlCenter` L5350-5365 ("Integridad del diario" from every partida balanced, a static "Septiembre 2026 · Abierto", CxC and CxP, four static principles; no pending approvals, FEL, cash reviews, reconciliation or weekly check), not ported as it is. Claude's choices (Draft): the eight days, a week plus one day of slack |
| Status | Draft |
| Enforced by | UC-REP-006 (main flow; TC-REP-006-02, TC-REP-006-03), designed 2026-11-30 (slice 11a-2), backend built 2026-11-30 (slice 11a-2 stage 2) |
| Related / Conflicts | BR-PER-005 (what holds a close), BR-AUD-003 (the prototype's ledger audit, which the database makes unnecessary; the weekly check verifies the stored balances, `db/COUNTERS.md` C-001), BR-TRE-012 (a statement's close), BR-SAL-010, BR-POS-007, BR-INT-004, BR-APR-001. BR-REP-008 (each section by its permission). No conflict found (registry searched 2026-11-30) |
| Last reviewed | 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 |
