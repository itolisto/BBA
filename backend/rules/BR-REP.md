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
| Enforced by | UC-REP-002 (main flow; TC-REP-002-02, TC-REP-002-03), designed 2026-11-28 (slice 11a-1), backend built 2026-11-30 (slice 11a-1 stage 2); web 2026-11-30 (TC-REP-002-01) |
| Related / Conflicts | Refines BR-FIN-004 (the same sections, by dimension) and BR-DIM-002 (the unassigned row it calls for). BR-FIN-001, BR-FIN-007 (one fiscal year), BR-ORG-001 (the region follows from the branch). ADR-0015 P8: answered from the lines, measured at build |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 |
