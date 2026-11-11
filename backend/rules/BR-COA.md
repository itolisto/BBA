# BR-COA: Chart of accounts

### BR-COA-001: Official V41 catalogue is the chart
| Field | Value |
|---|---|
| Statement | The chart of accounts is the official 9-digit nomenclature (about 364 accounts); level is derived from code length 1/2/3/5/7/9, with fields codigo, nombre, tipoFuente, rol S/M, centro, moneda, estatus A/B, padre. |
| Source | Prototype `astraNomenclaturaOficialV41` L11235, level logic L11375; system roles via `MAP41` |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-002 (open conflict #1), BR-JRN-003 |
| Last reviewed | 2026-11-09 |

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
