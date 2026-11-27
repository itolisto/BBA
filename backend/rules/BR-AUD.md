# BR-AUD: Audit log

The target design is ADR-0010 (`audit_event`). These rules record what the prototype's Bitácora decided.

### BR-AUD-001: Severities
| Field | Value |
|---|---|
| Statement | An audit event has severity INFO (default), WARNING or CRITICAL, and the log is listed newest first and can be filtered by severity. |
| Source | Prototype `log` L710, `VISTAS.bitacora` L2360, filter L2364-2366, whose values ALERTA and CRITICO are named WARNING and CRITICAL here (ADR-0010, amended 2026-11-18); the screen shows them as "Alerta" and "Crítico" |
| Status | Draft |
| Enforced by | UC-AUD-001 (main flow; A1) |
| Related / Conflicts | ADR-0010 |
| Last reviewed | 2026-11-20 |

### BR-AUD-002: Events that are CRITICO or ALERTA
| Field | Value |
|---|---|
| Statement | Closing a period, reopening it, a cash-session difference and annulling a sale are logged CRITICO; a requested or authorised credit note, an annulment request and an authorised stock transfer are logged ALERTA. |
| Source | Prototype PERIODO_CERRADO L2340, PERIODO_REABIERTO L2354, CAJA_CERRADA L1225, VENTA_ANULADA L1040; NOTA_SOLICITADA, NOTA_AUTORIZADA, SOLICITUD_ANULACION, TRASPASO_AUTORIZADO |
| Status | Draft |
| Enforced by | UC-PER-003 (E: event `period.close`), UC-PER-004 (event `period.reopen`); the other events of the rule have no use case yet; UC-SAL-004 (`sale.void` CRITICAL, increment 7b-1); UC-POS-005 (`cash_session.close` CRITICAL with a difference, INFO without), built with increment 7d (2026-11-26); UC-POS-007 (`cash_session.review` CRITICAL), UC-POS-005 A6 (`cash_session.close` CRITICAL with `status` `EN_REVISION`), fix round 2026-11-26; UC-POS-010 and UC-POS-011 (`cash_deposit_correction.record` and `cash_deposit_correction.void` CRITICAL for `FALTANTE` and `SOBRANTE`, a cash difference; INFO for `OTRA_CUENTA`), designed with increment 10a-2 (2026-11-27), backend and web built the same day (10a-2 stage 1, TC-POS-010-02, TC-POS-011-02) |
| Related / Conflicts | BR-PER-002, BR-PER-003, BR-POS-001, BR-SAL-009. Gaps against ADR-0010 ("every write is audited"): voiding a journal entry (L758-774), posting a partner memo (L2912) and automatic postings are not logged |
| Last reviewed | 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-24 |

### BR-AUD-003: Ledger audit checks
| Field | Value |
|---|---|
| Statement | The ledger audit reports duplicate entry numbers, entries with fewer than two lines, non-postable or unofficial accounts, non-integer or negative amounts, lines with both sides, and unbalanced entries. |
| Source | Prototype `audit` L12124 (single definition, used by `dashboardTests` L12352) |
| Status | Draft |
| Enforced by | none as a report: the database refuses each condition when the entry is written, so none can be found later. Unique number per tenant (`journal_entry_tenant_number_uq`); at least two lines and debits equal to credits, checked at commit (`journal_entry_complete`); posting accounts of the official chart only (`journal_entry_line_account_guard`); amounts that are non-negative integers on one side (`journal_entry_line_side_ck`, `journal_entry_line_debit_check`, `journal_entry_line_credit_check`). Review 2026-11-20, D9 |
| Related / Conflicts | BR-JRN-001, BR-JRN-002, BR-JRN-003, BR-JRN-007 |
| Last reviewed | 2026-11-20 |
