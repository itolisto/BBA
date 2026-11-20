# BR-COA: Chart of accounts

### BR-COA-001: Official V41 catalogue is the chart
| Field | Value |
|---|---|
| Statement | The chart of accounts is the official 9-digit nomenclature (about 364 accounts); level is derived from code length 1/2/3/5/7/9, with fields codigo, nombre, tipoFuente, rol S/M, centro, moneda, estatus A/B, padre. |
| Source | Prototype `astraNomenclaturaOficialV41` L11235, level logic L11375; system roles via `MAP41` |
| Status | Draft |
| Enforced by | UC-COA-002 (steps 3 and 4: codes, levels, parents), UC-COA-003. The fields tipoFuente, centro and pagina are stored but not exposed until their meaning is confirmed (UC-COA "Entities") |
| Related / Conflicts | BR-COA-002 (open conflict #1), BR-JRN-003, BR-COA-005 |
| Last reviewed | 2026-11-12 |

### BR-COA-002: Legacy 4-digit accounts
| Field | Value |
|---|---|
| Statement | Early prototype layers post to legacy 4-digit or 6-digit codes (for example 2106 for ISR withholding, with 2118 as a different fallback); their relationship to the V41 9-digit catalogue is not defined. |
| Source | Prototype: `ISR_HOLD` = 2106 at L5893, defaults L6226, L7611, L7995; fallback 2118 at L6060; also 6117, 1290, 1201-1216, 1108, 1107, 110101-110104, 110301, 210101, 710104 (legacy definitions about L579-588; the earlier cite L575 is a blank line) |
| Status | Draft |
| Enforced by | none (do not port without a decision) |
| Related / Conflicts | BR-COA-001 (open conflict #1, which now also covers the 2106 / 2118 withholding-account mismatch). Under V41 these codes make `crearPartida` answer "No existe la cuenta" (inferred), so depreciation, cash flow and the inventory check cannot work as written. The equity statement also reads families 7, 8 and 9, which V41 does not have (BR-FIN-006) |
| Last reviewed | 2026-11-09 |

### BR-COA-003: Account nature
| Field | Value |
|---|---|
| Statement | The balance of a DEUDORA account is debits minus credits; the balance of any other account is credits minus debits. |
| Source | Prototype `saldoNat` L701, `NAT` L570 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-001 |
| Last reviewed | 2026-11-09 |

### BR-COA-004: Control settings only on posting accounts
| Field | Value |
|---|---|
| Statement | The control settings of an account (the budgetable flag and the flags that require a cost centre, a business line or a project) can be set only on a posting account, never on a grouping account. |
| Source | Prototype `a44SaveAccount` L11622 (alert "Configure presupuesto y dimensiones en una cuenta de movimiento."), `renderDetail41` L11656 (save disabled for groups) |
| Status | Draft |
| Enforced by | UC-COA-004 (E1) |
| Related / Conflicts | BR-DIM-002 (the cost centre of a line "comes from the account rule": these flags are that rule's input), BR-JRN-003. The flags change nothing until the journal-entry use cases read them UC-JRN-001 (E12) reads the flags since 2026-11-17: an account that requires a dimension is refused until dimensions exist (BR-JRN-009). |
| Last reviewed | 2026-11-12 |

### BR-COA-005: Account family is the first digit
| Field | Value |
|---|---|
| Statement | An account belongs to the family given by the first digit of its code (1 ASSET, 2 LIABILITY, 3 EQUITY, 4 INCOME, 5 COST, 6 EXPENSE), so a sub-account is always in its parent's family. |
| Source | Prototype drawers and tree: `ROOT_PREFIX42` L11476, `inDrawer42` L11478, `TYPES41` L11374 |
| Status | Draft |
| Enforced by | UC-COA-001 (step 3), UC-COA-002 (step 3) |
| Related / Conflicts | BR-COA-001. The family is the drawer, not the statement classification: the prototype's `normalType41` L11386 treats seven accounts under `6130102` as income while they sit in family 6, and the catalogue's own `tipoFuente` gives a third split. The statements classify by code prefix (BR-FIN-004..006): `6130102` is financial income there, as in the prototype's `finance()` L12109 |
| Last reviewed | 2026-11-20 |
