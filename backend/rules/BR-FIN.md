# BR-FIN: Financial statements

The statements are the formal ones installed by `install()` at L12351, which overrides every earlier definition. Account families follow the V41 chart (BR-COA-001).

### BR-FIN-001: Voided entries stay in the books
| Field | Value |
|---|---|
| Statement | Statements and books include both CONTABILIZADA and ANULADA entries, so an original and its reversal both appear and net to zero. |
| Source | Prototype `postings` L12093-12096 (same rule in `enLibros` L777 and `ledgerLines` L2858); journal book `journalRecords` L12238 |
| Status | Draft |
| Enforced by | UC-JRN-002 (a voided entry and its reversal are both listed); the statements and books themselves have no use case yet |
| Related / Conflicts | BR-JRN-005. Gross debits and credits therefore show the voided amounts in the trial balance and the journal book: confirm this is wanted |
| Last reviewed | 2026-11-09 |

### BR-FIN-002: Only official postable accounts reach the statements
| Field | Value |
|---|---|
| Statement | Statements include only lines whose account is postable and belongs to the official catalogue. |
| Source | Prototype `isOfficial` L12081, `amounts` L12105, skip at L12099 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-001, BR-JRN-003 |
| Last reviewed | 2026-11-09 |

### BR-FIN-003: Trial balance
| Field | Value |
|---|---|
| Statement | The trial balance shows opening, period and closing debtor and creditor balances up to a chosen level (default 4) and warns of a mismatch unless the opening, the period (debits equal credits) and the closing all balance. |
| Source | Prototype `renderBC` L12219; level default `GL.depth` L12087; opening balance is everything before the start date, from 1900-01-01 (`FIRST` L12080) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-FIN-001, BR-REP-001 |
| Last reviewed | 2026-11-09 |

### BR-FIN-004: Income statement
| Field | Value |
|---|---|
| Statement | Net sales are the credits of family 41 less the discount accounts 4110105 and 4110205; gross profit is net sales less family 5; the result before ISR is the operating result plus family 42 and 6130102 minus 6130101; no ISR is computed. |
| Source | Prototype `renderER` L12181, `resultRows` L12162, `finance` L12109-12119, note L12184. Two other views estimate ISR (L3339, L4481) but are overridden |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-FIN-006, BR-TAX-005 |
| Last reviewed | 2026-11-09 |

### BR-FIN-005: Balance sheet
| Field | Value |
|---|---|
| Statement | The balance sheet groups accounts into current assets (11), non-current assets (12-13), current liabilities (21), non-current liabilities (22-23) and equity (3), adds the year-to-date result as "resultado del ejercicio no trasladado", and flags any difference between assets and liabilities plus equity plus result. |
| Source | Prototype `renderBG` L12190, result L12192-12195, check L12212-12216. Statements are marked "PRELIMINAR — no habilitado" (L12154, L12161) and cite NIC 1 and NIIF 18 from 2027 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-REP-001. Which accounting framework applies in Guatemala (NIIF for SMEs or full NIIF) is not researched: pending |
| Last reviewed | 2026-11-09 |

### BR-FIN-006: Statement of changes in equity
| Field | Value |
|---|---|
| Statement | Closing equity is opening equity plus direct movements in family 3 plus the period result, which is family 4 minus families 5 and 6. |
| Source | Prototype `equityView` L3822, `equityRender` L3825, `VISTAS.patrimonio` L3900; the code reads the result as families 4 and 9 minus 5, 6, 7 and 8, but the V41 catalogue has no accounts in families 7, 8 or 9 (checked 2026-11-09), so on V41 it equals the income statement's result |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-FIN-004, BR-COA-002 (legacy families, open conflict #1) |
| Last reviewed | 2026-11-09 |
