# BR-NUM: Document numbering

An internal number is not the legal number of a tax document: the legal identity of a DTE comes from the certifier (BR-INT-001).

### BR-NUM-001: Journal entry numbers
| Field | Value |
|---|---|
| Statement | Entries are numbered `TIPO-YYYY-NNNNNN` (type, year of the entry date, six-digit sequence per type and year); the type is the one the posting names from the catalogue of entry types: a manual entry is DI, a reversal AJ, and each module's types join the catalogue with the module that posts them. |
| Source | Prototype `crearPartida` L2853 (overrides L718); origin map L2850: VENTAS and COSTO_VENTAS give VE, COMPRAS CO, COBROS IN, GASTOS EG, ANULACION AJ, NOMINA NO, ACTIVOS AF; document types `LEDGER_DOCS` L2773 (the earlier cite L8399 is a different list) |
| Status | Draft |
| Enforced by | UC-JRN-001 (step 8), UC-JRN-004 (step 5), UC-TRE-007 (step 5: `IN`, `EG`, `TB`), UC-PAY-003 (step 9: `CO`, increment 6c-1), UC-PAY-009 (step 7: `EG`, shared with treasury, designed with increment 6c-2), UC-NUM-001 (the series list); database guard `journal_entry_number_guard` and the type check of `journal_entry` (which gains `CO` with the migration `V20261123140000__jrn_purchase_types` of increment 6c-1) |
| Related / Conflicts | BR-NUM-002; sequence scope is per tenant, type and year (ADR-0004, one company per tenant). `LEDGER_DOCS` also lists SAI, TRI, NO and AF beyond the types named before; the code uses RETISR and FC, which are not in the list. The prototype counts existing entries plus one, so a number can repeat after a deletion: the new system needs a counter row, not a count First slice (2026-11-17): two types, DI for a manual entry and AJ for a reversal; the others arrive with their modules. Increment 6a (2026-11-22): `IN` and `EG` from `LEDGER_DOCS` (L2778, L2779) and `TB` (a transfer between the company's own bank accounts, not in the prototype), posted by `treasury`; `EG` is shared with the payments of `purchasing` (increment 6c-2): one series per type and year, whichever module posts. Increment 6c-1 (designed 2026-11-23, user approved the 6c list): `CO` (the prototype's COMPRAS origin, L2850; class CO of the modal L5827) for a supplier invoice's entry, posted by `purchasing` with origin `PURCHASING`. The number is taken from a counter row in the same transaction as the posting, so a posting that fails leaves no gap and no number is reused; BR-PAY-012 (type CO) |
| Last reviewed | 2026-11-23 (type CO designed with increment 6c-1); 2026-11-22 (types IN, EG, TB added with increment 6a); 2026-11-20 (revised with ADR-0016, approved by the user: the type is the caller's, from the catalogue, no longer derived from the origin; the prototype's origin map overrode the type a caller passed, L2850) |

### BR-NUM-002: Other document sequences
| Field | Value |
|---|---|
| Statement | Every numbered document and code takes `TIPO-YYYY-NNNNNN` from its own counter per tenant, type and year, like the journal (BR-NUM-001): six digits, restarting at 1 each year. The types are VTA, REC, CMP, GAS, PAG, CAJ, OC, TRA, NCV, NDV and AF for documents, PRV for suppliers and SAT for suppliers created by a SAT import. The year is that of the document's date, or for a code the business date (Guatemala) on which it is created. A year past 999 999 numbers of one type keeps counting with seven digits. |
| Source | Prototype `correlativo()` L705-707; OC L7309; TRA L2700; NCV and NDV L3775; AF L6063 and L3650; suppliers L7622, L7994. User decision 2026-11-18: six digits for every type, every type by year, master-data codes included |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-NUM-001 (the series list); each document's use case when it is written takes its number from `numbering`; UC-SUP-003 (`PRV`); UC-INV-009 (`TRA`); UC-PUR-003 (`OC`, the year of the order date; a cancelled order keeps its number, UC-PUR-009); UC-PAY-003 (`CMP`, the year of the invoice date, increment 6c-1; a voided invoice keeps its number, UC-PAY-004); UC-PAY-008 (`PAG`, the year of the payment date, taken at preparation, designed with increment 6c-2; a rejected or voided payment keeps its number, UC-PAY-011, UC-PAY-010) |
| Related / Conflicts | BR-NUM-001. The prototype's widths (4, 5 and 6 digits) and its codes without a year (PRV00001, SAT0001) are not kept. BR-PAY-009 (a supplier invoice's CMP number, the year of its date) |
| Last reviewed | 2026-11-23 (series CMP used by UC-PAY-003); 2026-11-18 |
