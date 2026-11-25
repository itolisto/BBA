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
| Enforced by | UC-SAL-005 (the sales book, increment 7b-1); the purchases book: UC-REP (later); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-TAX-016, BR-TAX-024. Folio count and tariff are pending (two sources disagree) |
| Last reviewed | 2026-11-24 |

### BR-REP-003: Books kept up to date
| Field | Value |
|---|---|
| Statement | Books are considered up to date when operations are recorded within the two calendar months that follow. |
| Source | Prototype: none. Law: Código Tributario art. 94 num. 4 (SAT copy 2022-09-27, PARTIAL: Decreto 17-2025 reportedly amends the Código) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PER-002: a period should not close with unrecorded operations older than this term |
| Last reviewed | 2026-11-09 |
