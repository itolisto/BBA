# BR-DIM: Dimensions

### BR-DIM-001: Dimension masters in use cannot be deleted
| Field | Value |
|---|---|
| Statement | A dimension master (region, branch, cost centre, business line, project) that has movements cannot be deleted, only inactivated; a region with branches pointing at it cannot be deleted either. |
| Source | Prototype `del35` L10273, button state `canDelete` L10257 (overrides L10073); message "No puede eliminarse porque ya tiene movimientos. Inactívelo para conservar trazabilidad." |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-DIM-002: Default dimensions on a line
| Field | Value |
|---|---|
| Statement | A line's dimensions default from its branch (region and agency), the company default, business line LN-CORP and profit centre PC-EMPRESA, and its cost centre comes from the account rule, otherwise it is inferred from the account prefix. |
| Source | Prototype `ledgerNormalizeDims` L2846, `inferCC` L2609 (prefix 4 gives CC-VEN, 5 gives CC-OPS, 6101 and 6105 give CC-RRHH, other 6 gives CC-ADM); entries with no resolvable origin default to branch 1 (`dimsForPartida` L2857) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | The inference uses legacy prefixes; a V41 mapping is needed (BR-COA-001) |
| Last reviewed | 2026-11-09 |
