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

### BR-INT-004: Analysing an imported DTE
| Field | Value |
|---|---|
| Statement | An imported received DTE is blocked when it duplicates a posted one (same NIT and document), is not valid, or belongs to a supplier that is not ACTIVO; it is ready when the supplier exists and a single PO matches by NIT and an amount within Q1.00, and it goes to payables if the supplier has credit days, otherwise to cash. |
| Source | Prototype `duplicate` L7831, `analyze` L7832-7839, route L7843 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PAY-002, BR-PUR-005 |
| Last reviewed | 2026-11-09 |

### BR-INT-005: Posting from imported DTEs
| Field | Value |
|---|---|
| Statement | An entry is created from an imported DTE only from a reviewed pre-entry that balances and has at least two lines, and never from a duplicate. |
| Source | Prototype L8121-8124, L8148-8149 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-001, BR-JRN-002. The pre-entry shows IDP account 6109 but posts to 6115 (BR-TAX-024) |
| Last reviewed | 2026-11-09 |

### BR-INT-006: Sales are certified only by a configured certifier
| Field | Value |
|---|---|
| Statement | A sale is issued or voided only through the company's configured FEL certifier; with none configured the system refuses to issue or void and never falls back to the simulated certifier, which runs only in the development and test environments and stops the application from starting in production. |
| Source | ADR-0018, "Simulated certifier" and "Production fails closed" (accepted by the user 2026-11-24; the user decided on 2026-11-24 to build sales against a certifier interface with a simulated certifier outside production, while question a-11 waits). Designed with increment 7b-1 (2026-11-24) |
| Status | Draft |
| Enforced by | UC-SAL-003 (E4 `SAL_CERTIFIER_NOT_CONFIGURED`; TC-SAL-003-20), UC-SAL-004 (E13) |
| Related / Conflicts | BR-INT-001, BR-INT-002 (contingency, deferred until a certifier is chosen) |
| Last reviewed | 2026-11-24 |
