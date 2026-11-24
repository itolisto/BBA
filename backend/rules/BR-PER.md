# BR-PER: Accounting periods

### BR-PER-001: Periods are the calendar months of the fiscal year
| Field | Value |
|---|---|
| Statement | Accounting periods are the twelve calendar months of the fiscal year, which is the calendar year (BR-TAX-014). |
| Source | Prototype `ledgerEnsurePeriod` L2838-2842 creates a monthly period on demand; `ledgerAddYear` L2914 makes 12 periods for a year typed with no range check; the year 2026 is hard-coded in several helpers (L567, L2618-2619, L2626, L2859) |
| Status | Draft |
| Enforced by | UC-PER-001, UC-PER-002 |
| Related / Conflicts | BR-TAX-014, BR-JRN-004 |
| Last reviewed | 2026-11-17 |

### BR-PER-002: Closing a period
| Field | Value |
|---|---|
| Statement | Closing a period sets it CLOSED in one action, after the user confirms, and logs `period.close` as CRITICAL. A tenant may later require the PERIOD approval plan before the close (BR-APR-001, once UC-APR exists). |
| Source | Prototype `cerrarPeriodo` L2337-2341 (log L2340), button `ledgerPeriods` L2913 |
| Status | Confirmed (user, 2026-11-18) |
| Enforced by | UC-PER-003 |
| Related / Conflicts | BR-APR-001: conflict #8, decided 2026-11-18: one action now; when UC-APR exists a tenant can require the PERIOD approval plan, so BR-APR-001 wins where a tenant turns it on. BR-AUD-002 |
| Last reviewed | 2026-11-18 |
### BR-PER-003: Reopening a period
| Field | Value |
|---|---|
| Statement | Reopening a closed period requires a non-empty motive and logs PERIODO_REABIERTO as CRITICO together with the motive. |
| Source | Prototype `abrirPeriodo` L2343-2357 (log L2354) |
| Status | Draft |
| Enforced by | UC-PER-004 |
| Related / Conflicts | BR-APR-001 (PERIOD plan), BR-AUD-002 The permission is `period.reopen`, apart from `period.close` (proposal, to confirm). |
| Last reviewed | 2026-11-17 |

### BR-PER-004: A fiscal year is opened explicitly
| Field | Value |
|---|---|
| Statement | A fiscal year is opened by one action that creates its twelve monthly periods, all open; a year can be opened once, from 2000 to the year after the current one; and an entry can only be posted into a period that has been opened this way. |
| Source | Proposal (Claude, 2026-11-17), accepted by default when the user answered "continue" to the plan: BR-JRN-004's note asked whether periods must be created in advance. The prototype creates a month on demand when something is posted (`ledgerEnsurePeriod` L2838-2842), and `ledgerAddYear` L2914 takes any typed year with no range check (the year 2026 is hard-coded elsewhere, L567). The range is also a proposal |
| Status | Draft |
| Enforced by | UC-PER-002 (main flow, E2, E3), UC-JRN-001 (E4); UC-TRE-007; UC-PAY-003 (E12); UC-PAY-009 (E8, designed with increment 6c-2) |
| Related / Conflicts | BR-PER-001, BR-JRN-004, BR-TAX-014 |
| Last reviewed | 2026-11-23 |
