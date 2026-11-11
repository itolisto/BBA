# BR-PER: Accounting periods

### BR-PER-001: Periods are the calendar months of the fiscal year
| Field | Value |
|---|---|
| Statement | Accounting periods are the twelve calendar months of the fiscal year, which is the calendar year (BR-TAX-014). |
| Source | Prototype `ledgerEnsurePeriod` L2838-2842 creates a monthly period on demand; `ledgerAddYear` L2914 makes 12 periods for a year typed with no range check; the year 2026 is hard-coded in several helpers (L567, L2618-2619, L2626, L2859) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-014, BR-JRN-004 |
| Last reviewed | 2026-11-09 |

### BR-PER-002: Closing a period
| Field | Value |
|---|---|
| Statement | Closing a period sets it CERRADO in one action with no confirmation and logs PERIODO_CERRADO as CRITICO. |
| Source | Prototype `cerrarPeriodo` L2337-2341 (log L2340), button `ledgerPeriods` L2913 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 (conflict #8): its PERIOD plan requires capture, review and approval before the close. BR-AUD-002 |
| Last reviewed | 2026-11-09 |

### BR-PER-003: Reopening a period
| Field | Value |
|---|---|
| Statement | Reopening a closed period requires a non-empty motive and logs PERIODO_REABIERTO as CRITICO together with the motive. |
| Source | Prototype `abrirPeriodo` L2343-2357 (log L2354) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 (PERIOD plan), BR-AUD-002 |
| Last reviewed | 2026-11-09 |
