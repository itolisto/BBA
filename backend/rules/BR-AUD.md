# BR-AUD: Audit log

The target design is ADR-0010 (`audit_event`). These rules record what the prototype's Bitácora decided.

### BR-AUD-001: Severities
| Field | Value |
|---|---|
| Statement | An audit event has severity INFO (default), WARNING or CRITICAL, and the log is listed newest first and can be filtered by severity. |
| Source | Prototype `log` L710, `VISTAS.bitacora` L2360, filter L2364-2366, whose values ALERTA and CRITICO are named WARNING and CRITICAL here (ADR-0010, amended 2026-11-18); the screen shows them as "Alerta" and "Crítico" |
| Status | Draft |
| Enforced by | UC-AUD-001 (main flow; A1); UC-AUD-003 (the same severity filter, and the severity in the file; 2026-12-07) |
| Related / Conflicts | ADR-0010 |
| Last reviewed | 2026-12-07 |

### BR-AUD-002: Events that are CRITICO or ALERTA
| Field | Value |
|---|---|
| Statement | Closing a period, reopening it, a cash-session difference and annulling a sale are logged CRITICO; a requested or authorised credit note, an annulment request and an authorised stock transfer are logged ALERTA. |
| Source | Prototype PERIODO_CERRADO L2340, PERIODO_REABIERTO L2354, CAJA_CERRADA L1225, VENTA_ANULADA L1040; NOTA_SOLICITADA, NOTA_AUTORIZADA, SOLICITUD_ANULACION, TRASPASO_AUTORIZADO |
| Status | Draft |
| Enforced by | UC-PER-003 (E: event `period.close`), UC-PER-004 (event `period.reopen`); the other events of the rule have no use case yet; UC-SAL-004 (`sale.void` CRITICAL, increment 7b-1); UC-POS-005 (`cash_session.close` CRITICAL with a difference, INFO without), built with increment 7d (2026-11-26); UC-POS-007 (`cash_session.review` CRITICAL), UC-POS-005 A6 (`cash_session.close` CRITICAL with `status` `EN_REVISION`), fix round 2026-11-26; UC-POS-010 and UC-POS-011 (`cash_deposit_correction.record` and `cash_deposit_correction.void` CRITICAL for `FALTANTE` and `SOBRANTE`, a cash difference; INFO for `OTRA_CUENTA`), designed with increment 10a-2 (2026-11-27), backend and web built the same day (10a-2 stage 1, TC-POS-010-02, TC-POS-011-02); UC-PER-005 (`period.reopen`, by the approver), UC-PER-009 (`period.reopen_reject`, WARNING), slice 13a; UC-POS-017 and UC-POS-019 (`cash_shortage_repayment.record` and `.void` CRITICAL, slice 15b stage 5); UC-POS-021 (`cash_deposit.confirm`, CRITICAL when not credited or with a difference), UC-POS-022 (`cash_deposit.confirm_void`; slice 14e); UC-JRN-006, UC-PER-010, UC-PER-011, UC-PER-012 (slice 22) |
| Related / Conflicts | BR-PER-002, BR-PER-003, BR-POS-001, BR-SAL-009. Gaps against ADR-0010 ("every write is audited"): voiding a journal entry (L758-774), posting a partner memo (L2912) and automatic postings are not logged |
| Last reviewed | 2026-12-11 (slice 14e: Enforced by, UC-POS-021..023); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26; 2026-11-24 |
### BR-AUD-003: Ledger audit checks
| Field | Value |
|---|---|
| Statement | The ledger audit reports duplicate entry numbers, entries with fewer than two lines, non-postable or unofficial accounts, non-integer or negative amounts, lines with both sides, and unbalanced entries. |
| Source | Prototype `audit` L12124 (single definition, used by `dashboardTests` L12352) |
| Status | Draft |
| Enforced by | none as a report: the database refuses each condition when the entry is written, so none can be found later. Unique number per tenant (`journal_entry_tenant_number_uq`); at least two lines and debits equal to credits, checked at commit (`journal_entry_complete`); posting accounts of the official chart only (`journal_entry_line_account_guard`); amounts that are non-negative integers on one side (`journal_entry_line_side_ck`, `journal_entry_line_debit_check`, `journal_entry_line_credit_check`). Review 2026-11-20, D9 |
| Related / Conflicts | BR-JRN-001, BR-JRN-002, BR-JRN-003, BR-JRN-007 |
| Last reviewed | 2026-11-20 |

### BR-AUD-004: Exporting the audit log
| Field | Value |
|---|---|
| Statement | The audit log is exported as a CSV file only by a holder of `audit.export`, for a range of dates of at most 366 days (both dates given) and the same filters as the list, with what each event changed and where it came from; one file holds at most 50 000 events (`bba.audit.csv-max-events`), and more is refused, never cut. Nothing in the file is redacted: it holds what the event's detail shows to `audit.read`, and secrets never enter an event (ADR-0010). Every export is itself an event, `audit.export`, of severity WARNING (bank and personal data leave the system), holding the filters and the number of events, written in the transaction that read them. |
| Source | The user's answers c-136 (2026-12-01, the export of the log, its permission and no redaction) and the approved list of slice 23a (2026-12-07): decision 2 (`audit.export` for ADMIN only until slice 23b lets a company build its own profiles) and decision 5 (the event WARNING, where the books' `report.export` is INFO) |
| Status | Draft |
| Enforced by | UC-AUD-003 (main flow; E1, E2, E3), designed and built 2026-12-07 (slice 23a stage 3; TC-AUD-003-02 to TC-AUD-003-07); the web's "Exportar CSV" on "Bitácora" only for `audit.export` (UC-AUD-001, TC-AUD-003-01) |
| Related / Conflicts | ADR-0010, BR-AUD-001, BR-APR-005. Until slice 23b only ADMIN can hold `audit.export` (the seeded-profile policy, `PERMISSIONS.md`, "Seeded profiles") |
| Last reviewed | 2026-12-07 |

### BR-AUD-005: A person or a subject in a response is named
| Field | Value |
|---|---|
| Statement | Wherever a response shows who did something (a step of a round, an event of a history or a log, a closing, a proposal) it gives the person as `{ id, name }`, the name as the company's user directory holds it, so no screen has to look a person up (a profile without `user.read` could not) and none shows an id or a fragment of one; where a log row names a subject it also gives the subject's number or code when it has one (`subjectNumber`, null otherwise). A response that carried only the person's id changes in place when it is built: the web is the only client. |
| Source | The user, 2026-12-21, UX audit decision UX-6 ("Spanish names only; histories show formatted values and people's names"). The shape `{ id, name }` (the one inventory's `requestedBy` has) and the list of responses it reaches (UC-ASO-043, 061, 064..068, 075, 076, 085, 087; UC-PRL-116, 124; UC-PER-001) come from the audit's classification of the id-only fields: provisional (Claude's recommendation, user pre-authorised 2026-12-21). |
| Status | Draft |
| Enforced by | UC-ASO-043, UC-ASO-061, UC-ASO-064, UC-ASO-066, UC-ASO-067, UC-ASO-068, UC-ASO-075, UC-ASO-076, UC-ASO-085, UC-ASO-087, UC-PRL-116, UC-PRL-124, UC-PER-001 (each by its revision UX-6, designed 2026-12-21, not built); UC-SUP-001 (revision PARTNERS-09); UC-CLI-001 (revision PARTNERS-09) |
| Related / Conflicts | BR-AUD-001 (ADR-0010: an `audit_event` stores the actor's id and the directory gives the name at read time), BR-ASO-032 (the association's log), BR-PRL-077. The responses that already name their people (the audit log's `ActorView`, rounds' `RoundActor`, payroll events) are not changed. No conflict found (registry searched 2026-12-21). |
| Last reviewed | 2026-12-21 |

