# BR-COA: Chart of accounts

### BR-COA-001: Official V41 catalogue is the chart
| Field | Value |
|---|---|
| Statement | The chart of accounts is the official 9-digit nomenclature (about 364 accounts); level is derived from code length 1/2/3/5/7/9, with fields codigo, nombre, tipoFuente, rol S/M, centro, moneda, estatus A/B, padre. |
| Source | Prototype `astraNomenclaturaOficialV41` L11235, level logic L11375; system roles via `MAP41` |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-002 (open conflict #1), BR-JRN-003 |
| Last reviewed | 2026-11-03 |

### BR-COA-002: Legacy 4-digit accounts
| Field | Value |
|---|---|
| Statement | Early prototype layers post to 4-digit legacy codes (for example 2106 for ISR withholding); their relationship to the V41 9-digit catalogue is not defined. |
| Source | Prototype L575 |
| Status | Draft |
| Enforced by | none (do not port without a decision) |
| Related / Conflicts | BR-COA-001 (open conflict #1) |
| Last reviewed | 2026-11-03 |
