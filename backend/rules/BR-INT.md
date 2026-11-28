# BR-INT: Integrations (FEL, SAT import, Banguat)

### BR-INT-001: Legal identity of a DTE
| Field | Value |
|---|---|
| Statement | A sales document is valid as a DTE only once the certifier returns its authorisation number, serie and number and SAT accepts it; the internal document number is not the legal number. |
| Source | Prototype: FEL runs in DEMO mode, every POS receipt is stamped felEstado DEMO_SIN_CERTIFICACION with no UUID (L10980), provider label INFILE (L11455). Law: AD 13-2018 (reformed by AD 26-2019 and AD 15-2020) arts. 5-7 on the certifier's authorisation and SAT's acceptance (SAT, VERIFIED); Reglamento IVA art. 30 on serie and número (SAT copy 2024-05-27) |
| Status | Draft |
| Enforced by | UC-SAL-003 (a sale is `PENDIENTE` until the certifier authorises it, BR-SAL-010), UC-SAL-005 (only sales with a DTE are in the book), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | BR-NUM-002, BR-SAL-001, BR-TAX-004. The prototype has no certified states. BR-INT-006 (only a configured certifier, increment 7b-1), BR-SAL-010, BR-SAL-011 |
| Last reviewed | 2026-11-24 |

### BR-INT-002: Contingency
| Field | Value |
|---|---|
| Statement | If the certifier is unreachable, the issuer may issue a contingency document with an access number, report the contingency to SAT with its times and reason, and certify the documents once the service returns. |
| Source | Prototype: not implemented. Law: AD 13-2018 art. 5 and Reglas y Validaciones v2.1 §4.1 (SAT, VERIFIED per researcher) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-INT-001 |
| Last reviewed | 2026-11-09 |

### BR-INT-003: Exchange rates
| Field | Value |
|---|---|
| Statement | A foreign-currency document uses the Banguat reference exchange rate of its date, or the last published reference on a non-business date, and a manually entered rate needs a documented source. |
| Source | Proposal on top of the prototype: `rateFor` L7204 falls back to the latest rate for any missing date, `bba32ManualSave` L7212 saves a manual rate as MANUAL VALIDADO with no source check, and the "no rate" block on a USD sale can never trigger (L7221). Law: Banguat tipo de cambio de referencia, JM-126-2006 and JM-55-2010 (banguat.gob.gt, VERIFIED); LAT art. 21 num. 28 on remeasuring foreign-currency balances at the reference rate (SAT) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Banguat states its web service is not official; the official rate is the one on its home page. Which rate general accounting remeasurement uses is pending |
| Last reviewed | 2026-11-09 |

### BR-INT-004: Analysing a received DTE
| Field | Value |
|---|---|
| Statement | Each DTE of a batch imported from SAT's "DTE recibidos" is analysed against the company's data whenever its batch is read and again, under the row's lock, before it is recorded, and its state is the first that applies: DESCARTADA (discarded with a reason); REGISTRADA (linked to a live supplier invoice); ANULADA_SAT (annulled in SAT: never recorded, and flagged when a live supplier invoice records it); DUPLICADA (a live supplier invoice has its authorisation, or the supplier its NIT names has a live invoice with its series and number ignoring case); EXCEPCION (no supplier of the company has the NIT, the supplier being never created by the import; the type is not FACT, FCAM or FPEQ, notes NCRE and NDEB waiting for increment 7c; the currency is not GTQ; or the IDP is above zero); BLOQUEADA (the supplier is not ACTIVO, or its ISR must be withheld); CON_OC (one or more open purchase orders of the supplier have a pending amount equal to the DTE's total to the cent: suggested, recorded one at a time with the order); otherwise LISTA. Only LISTA and CON_OC rows are recorded. A REGISTRADA row whose invoice was voided since is analysed again as pending. |
| Source | User, 2026-11-27 (approved 10b list: the analysis, the states, the duplicate by authorisation else supplier, series and number against live invoices and other batches' rows, vigente/anulado, the accepted types, GTQ, the supplier by NIT never auto-created, not ACTIVO blocked, IDP an exception until a-13, the order whose remaining amount equals the total suggested, the re-analysis when the batch is opened or before recording). Revised from the prototype's reading (`duplicate` L7831, `analyze` L7832-7839, route L7843: a duplicate by NIT and document text, a single order within Q1.00 ready, payables or cash by credit days), which is not ported: every invoice is a payable, and the order must match to the cent. Claude's choices (Draft, for the user's review): the state names and their order, the analysis computed and never stored, the ISR withholding among BLOQUEADA (BR-PAY-010 refuses such an invoice anyway) |
| Status | Draft |
| Enforced by | UC-INT-003 (main flow, A2; TC-INT-003-02..06), UC-INT-002 (A3: an annulled DTE stored, never recorded), UC-INT-004 (E3; TC-INT-004-05, TC-INT-004-06), UC-INT-005 (E4; TC-INT-005-03), designed with increment 10b (2026-11-27); backend of UC-INT-002 and UC-INT-003 built 2026-11-27 (stage 1), of UC-INT-004 and UC-INT-005 2026-11-28 (stage 2: the analysis again under the batch's and the rows' locks, and the duplicate checked again after the record under the supplier's lock; TC-INT-004-11, TC-INT-005-03); database: the row's guard refuses a record while SAT shows the DTE annulled (TC-INT-002-09) |
| Related / Conflicts | Refines BR-PAY-002 (a received DTE is also a duplicate of a live invoice with its authorisation, whatever the series and number typed; since 2026-11-28 BR-PAY-002 itself refuses a second live invoice of an authorisation, UC-PAY-003 E17); BR-SUP-003 and BR-PAY-001 (only an ACTIVO supplier), BR-PAY-010, BR-PUR-004 and BR-PUR-005 (the order's pending amount and its billing), BR-SUP-007 (the NIT's normalisation), BR-TAX-024 (IDP), BR-INT-003 (currency), BR-INT-005 (recording), BR-INT-007 (imported once; an earlier row annulled by a later import) |
| Last reviewed | 2026-11-27 |

### BR-INT-005: Recording received DTEs as supplier invoices
| Field | Value |
|---|---|
| Statement | A received DTE becomes accounting only as a regular supplier invoice recorded through purchasing with every rule of a supplier invoice, never as a raw journal entry, and the row is linked to that invoice. One row is recorded at a time from the invoice form, whose supplier, series, number, authorisation, invoice date and total must be the row's, and which claims no IVA credit on an FPEQ nor when SAT's file gives the DTE's IVA as 0 (a file without the IVA is no reason); any other difference between the IVA the invoice computes and the file's is allowed and recorded, both figures, with the record. Rows are recorded in bulk, at most 50 per request and all or none, only when each is LISTA and ready: its supplier is ACTIVO with no ISR withholding, has a debit account an expense line may post to whose required dimensions the supplier's cost centre covers (no business line or project), and the accounts the posting uses resolve; no order is suggested; no IDP; GTQ; vigente; type FACT, FCAM or FPEQ; not a duplicate; and the IVA the record computes equals the DTE's IVA when the file gives it. A bulk invoice has one GASTO line of the DTE's total on the supplier's debit account, described "DTE {series}-{number} {issuer}" with control and Unicode format characters as spaces and cut at 200 characters, never inside one, IVA credit when the supplier is GENERAL_12 and the type is not FPEQ, the DTE's date, the branch the request names and the supplier's cost centre. A row in any state but DESCARTADA or REGISTRADA with a live invoice may be discarded with a reason of 1 to 500 characters; a discard is final. |
| Source | User, 2026-11-27 (approved 10b list: a row recorded as a REGULAR supplier invoice through a new `purchasing.api`, one at a time prefilled or the ready ones in bulk as one-line expense invoices; the "ready" conditions; a row discarded with a reason). Replaces the prototype's reading (L8121-8124, L8148-8149: an entry of type PM only from a reviewed pre-entry that balances, never from a duplicate), not ported: there is no pre-entry, the invoice's own entry posts (BR-PAY-012). Claude's choices (Draft, for the user's review): the body checked against the row, the bulk's cap of 50 and all or none, the IVA agreement and the dimensions among "ready", FPEQ without IVA credit, the bulk line's description and quantity (since 2026-11-28 its format characters as spaces and its cut by characters, L4 of the security review), a discard final. User, 2026-11-28 (fix round of 10b, M1): one row's record refuses IVA credit when the file gives the IVA as 0, and records any other difference in its audit event |
| Status | Draft |
| Enforced by | UC-INT-004 (E3, E4, E6; TC-INT-004-04, TC-INT-004-14; the IVA given as 0 and the IVA on record, TC-INT-004-16, 2026-11-28), UC-INT-005 (the line's description, TC-INT-005-14, 2026-11-28), UC-INT-005 (E2, E4, E5; TC-INT-005-02..05, TC-INT-005-10), UC-INT-006 (E2, E4), UC-INT-003 (`bulkReady`; TC-INT-003-05), designed with increment 10b (2026-11-27); backend of UC-INT-003 and UC-INT-006 built 2026-11-27 (stage 1), of UC-INT-004 and UC-INT-005 2026-11-28 (stage 2: the body checked against the row, and again after the record the supplier's NIT under its lock, so the agreement check never refuses at commit; TC-INT-004-11); database: the row's guard (a discard final, a recorded row discarded only once its invoice is voided, a relink only once the previous invoice is voided, TC-INT-004-12) and the row-invoice agreement check (TC-INT-002-09, TC-INT-004-13) |
| Related / Conflicts | BR-PAY-001..003, BR-PAY-008, BR-PAY-009, BR-PAY-010, BR-PAY-012 (the invoice's rules, applied unchanged by purchasing), BR-TAX-016 (no IVA credit from a small taxpayer's invoice), BR-SUP-010 (the supplier's own accounts), BR-JRN-001, BR-JRN-002 (the entry balances: the invoice's own), BR-TAX-024 (the prototype's pre-entry showed IDP account 6109 and posted 6115; no IDP line is posted here), BR-INT-004 |
| Last reviewed | 2026-11-28 |

### BR-INT-006: Sales are certified only by a configured certifier
| Field | Value |
|---|---|
| Statement | A sale is issued or voided only through the company's configured FEL certifier; with none configured the system refuses to issue or void and never falls back to the simulated certifier, which runs only in the development and test environments and stops the application from starting in production. |
| Source | ADR-0018, "Simulated certifier" and "Production fails closed" (accepted by the user 2026-11-24; the user decided on 2026-11-24 to build sales against a certifier interface with a simulated certifier outside production, while question a-11 waits). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (E4 `SAL_CERTIFIER_NOT_CONFIGURED`; TC-SAL-003-20), UC-SAL-004 (E13) |
| Related / Conflicts | BR-INT-001, BR-INT-002 (contingency, deferred until a certifier is chosen) |
| Last reviewed | 2026-11-24 |

### BR-INT-007: A received DTE is imported once
| Field | Value |
|---|---|
| Statement | A received DTE is stored once per company among its rows that are not discarded, identified by its issuer's NIT (normalised as BR-SUP-007), its series and its number, ignoring case, and by its authorisation when it has one; an import skips and names the DTEs already imported, in an earlier batch in any state but discarded or earlier in the same file, and brings in again, as a new pending row, a DTE whose stored rows are all discarded (a discard frees its DTE; the discarded row stays as it was); when SAT now shows annulled a DTE stored as vigente under the same issuer's NIT it marks the stored one annulled, recording when, so an invoice recorded from it is flagged, and a file row that has a stored row's authorisation under another NIT is skipped and annuls nothing. A batch is one file of at most 2 000 rows, kept with its name, its SHA-256 and its counts, the file itself not kept. |
| Source | User, 2026-11-27 (approved 10b list: the duplicate "against other batches' rows"; the CSV read by header name). Claude's choices (Draft, for the user's review): skipping at import instead of storing a duplicate row (as a bank statement line, BR-TRE-010, for overlapping exports), the update of an earlier row to annulled (how a DTE annulled by its supplier after it was recorded comes to light), the 2 000-row cap. User, 2026-11-28 (fix round of 10b, L1 of its security review): a discarded row frees its DTE, so a later import brings it in again (replacing Claude's choice of 2026-11-27, a discarded DTE not imported again). Claude's choice, 2026-11-28 (L1b): an annulment reaches a stored row only when the NIT agrees too |
| Status | Draft |
| Enforced by | UC-INT-002 (step 4, A1, A2; TC-INT-002-03, TC-INT-002-04, TC-INT-002-08; a discarded DTE imported again, TC-INT-002-10 and TC-INT-006-07 as revised 2026-11-28; an annulment under another NIT, TC-INT-002-11), designed with increment 10b (2026-11-27), backend built 2026-11-27 (stage 1); database: the unique indexes `dte_import_row_dte_uq` and `dte_import_row_authorization_uq`, partial on `status <> 'DESCARTADA'` since `V20261128120100__int_dte_row_discard_frees` (a discarded row is final, so it never comes back into them; TC-INT-002-10), the row's guard and the batch's commit-time check against its rows (TC-INT-002-09) |
| Related / Conflicts | BR-PAY-002 (the same identity of a DTE for a supplier invoice), BR-SUP-007, BR-INT-004 (ANULADA_SAT, the alert), BR-INT-005 (a discard final: the row, not its DTE) |
| Last reviewed | 2026-11-28 |
