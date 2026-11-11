# BR-NUM: Document numbering

An internal number is not the legal number of a tax document: the legal identity of a DTE comes from the certifier (BR-INT-001).

### BR-NUM-001: Journal entry numbers
| Field | Value |
|---|---|
| Statement | Entries are numbered `TIPO-YYYY-NNNNNN` (type, year of the entry date, six-digit sequence per type and year), and the type is taken from the origin of the entry. |
| Source | Prototype `crearPartida` L2853 (overrides L718); origin map L2850: VENTAS and COSTO_VENTAS give VE, COMPRAS CO, COBROS IN, GASTOS EG, ANULACION AJ, NOMINA NO, ACTIVOS AF; document types `LEDGER_DOCS` L2773 (the earlier cite L8399 is a different list) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-NUM-002; sequence scope is per tenant, type and year (ADR-0004, one company per tenant). `LEDGER_DOCS` also lists SAI, TRI, NO and AF beyond the types named before; the code uses RETISR and FC, which are not in the list. The prototype counts existing entries plus one, so a number can repeat after a deletion: the new system needs a counter row, not a count |
| Last reviewed | 2026-11-09 |

### BR-NUM-002: Other document sequences
| Field | Value |
|---|---|
| Statement | Non-journal documents take sequential numbers from a per-type counter with prefixes VTA, REC, CMP, GAS, PAG, CAJ, OC, TRA, NCV, NDV and AF; supplier codes are `PRV` plus five digits, or `SAT` plus four digits when created by SAT import. |
| Source | Prototype `correlativo()` L705-707; OC L7309; TRA L2700; NCV and NDV L3775; AF L6063 and L3650 (the manual-asset placeholder shows a different width); suppliers L7622, L7994 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-NUM-001. Digit widths differ across prefixes (4, 5, 6): decision for the user whether to standardise |
| Last reviewed | 2026-11-09 |
