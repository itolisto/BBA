# BR-TAX: Guatemalan taxes and contributions

The home of statutory rates, amounts and deadlines. Module rules (`BR-SAL`, `BR-PAY`, `BR-PRL`, ...) point here instead of repeating a number. Every rule stays **Draft** until the reviewer named in `docs/domain/guatemala.md` signs it off: the accountant for tax and books, a labour lawyer for IGSS, wages and benefits.

A law citation reads `instrument art. N (host, copy date, status)`; what the status tags mean, the source URLs and the facts still unverified are in `docs/domain/guatemala.md`.

Amounts and percentages here change by decreto or acuerdo, so they should be read as dated parameters, not constants (ADR-0012, accepted 2026-12-02).

### BR-TAX-001: IVA rate
| Field | Value |
|---|---|
| Statement | IVA is 12 % of the taxable base. |
| Source | Prototype `IVA = 0.12` L566; `tax:12` setting L3660. Law: SAT page "Principales impuestos" states 12 % (SAT, VERIFIED, read 2026-11-09); Decreto 27-92 art. 10 wording only in the 2017 TSE copy (off-list, PARTIAL). Increment 6c-1 (user, 2026-11-23, approved the 6c list): the rate is read through `tax.api.TaxRates.vatRateBp(date)`, a dated list in the module `tax` whose first row is 1 200 basis points from 2026-01-01, the first date the SAT page can be cited for; a date before the first row has no rate. How the dated values are kept (c-14, ADR-0012) is still pending; either answer keeps this interface |
| Status | Draft |
| Enforced by | UC-PAY-003 (step 5: the IVA split of a supplier invoice, BR-PAY-008; E2: an invoice date before 2026-01-01 has no rate, `OUT_OF_RANGE`); UC-SAL-003 (step 5: a sale's lines at the rate of the sale date, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-022, UC-SAL-023 (slice 15a, quotes, backend built 2026-12-07) |
| Related / Conflicts | BR-SAL-005 (conflict #4 decided 2026-12-02: prices include IVA, rounded per line; BR-BIL-002 superseded), BR-PAY-008, BR-PAY-009 (the invoice date floor) |
| Last reviewed | 2026-11-24 |

### BR-TAX-002: IGSS employee contribution
| Field | Value |
|---|---|
| Statement | The worker's IGSS share is 4.83 % of the contribution base (EMA 2.00 %, accidents 1.00 %, IVS 1.83 %), whose definition is BR-PRL-002 (conflict #9, decided 2026-12-02, b-02 b: the incentive bonus is outside the base). |
| Source | Prototype `btPayroll` L4653 (winning; `.0483`), second formula L4225. Law: IGSS news 2022-10-03 states 4.83 % (igssgt.org, VERIFIED); split from Acuerdo 1520 art. 2 table, approved by AG 239-2022 (igssgt.org, OCR; percentages derived by arithmetic); IVS slice Acuerdo 1124 art. 40 (igssgt.org, VERIFIED). Answered on the Decisiones page: b-04 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-04 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: the `IGSS_LABORAL_BP` row of `legal_parameter`, BR-PRL-027) |
| Related / Conflicts | BR-TAX-017 (employer share), BR-PRL-001, BR-PRL-002 (conflict #9, decided 2026-12-02). The earlier cite "payroll L4579" was a `<script>` tag; the formulas are L4653 and L4225. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-003: Credit/debit note window (prototype)
| Field | Value |
|---|---|
| Statement | A credit or debit note may be issued only within a configurable number of days after the original document, default 60. |
| Source | Prototype default `creditDebitNoteDays` L2807, L3660; enforced L3082 (fiscal flow) and L3764 `noteEligible` (partner-notes flow). No law sets 60 days (see BR-TAX-007). Answered on the Decisiones page: a-02 a; conflict #3 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: a-02 a; conflict #3 decided, on the Decisiones page; the accountant's review) |
| Enforced by | UC-SAL-036 (slice 15d stage 2, the gap closed: a note's date at most 60 days after its sale's, `SaleNoteService`, `SAL_SALE_NOTE_WINDOW_CLOSED`, TC-SAL-036-04) |
| Related / Conflicts | BR-TAX-007 (conflict #3, decided by the user 2026-12-02, a-02 a: the system refuses a note after the window, so this rule wins; BR-TAX-007 stays as the law's IVA effect), BR-SAL-002 (BR-SAL-003 superseded by it) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-004: Final-consumer invoice limit
| Field | Value |
|---|---|
| Statement | A DTE that names "CF" instead of a NIT, CUI or foreign id may be issued only for a total below Q2,500.00; from Q2,500.00 up the receiver must be identified. |
| Source | Prototype `validateConsumerFinal` L3865 blocks at `>=` the setting `consumerFinalLimit` 250000 cents (L3660), but the live sale path drops it (L7007 assigns `registrarVenta29`, no check). Law: Reglamento IVA (AG 5-2013) art. 30 num. 9, "inferiores a dos mil quinientos quetzales" (SAT copy 2024-05-27, re-read 2026-11-09, VERIFIED); FEL Reglas y Validaciones v2.1 validation 11 rejects CF at or above Q2,500.00 (SAT document, VERIFIED). Answered on the Decisiones page: a-06 b (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: a-06 b, on the Decisiones page; the accountant's review) |
| Enforced by | UC-SAL-003 (E9 `SAL_FINAL_CONSUMER_LIMIT`, on every sale to the consumer final, the limit read from `tax.api.SalesParameters.finalConsumerLimit` as a dated parameter; TC-SAL-003-12), designed with increment 7b-1, backend built 2026-11-25 |
| Related / Conflicts | Law and prototype agree at the boundary (the old wording "capped at" was imprecise). The new system must enforce it on every sale path. A reported Q500 limit for basic services is not in the text (pending). BR-CLI-007 (the company's consumer final customer, NIT "CF", increment 7a) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-24 |

### BR-TAX-005: ISR, Utilidades regime
| Field | Value |
|---|---|
| Statement | A taxpayer in the Utilidades regime pays ISR at 25 % of taxable profit, with quarterly payments during the year. |
| Source | Prototype `isrUtilitiesRate:25` L3660, estimates L3337 and L4481. Law: LAT (Decreto 10-2012) art. 36, 25 % (SAT consolidated, VERIFIED); quarterly payments art. 38 (SAT consolidated, VERIFIED, not re-read) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Narrowed on 2026-11-09: the simplified regime moved to BR-TAX-008 and supplier withholding to BR-TAX-009. The prototype's income statement computes no ISR (L12184) while two other views estimate it |
| Last reviewed | 2026-11-09 |

### BR-TAX-006: IVA small taxpayer
| Field | Value |
|---|---|
| Statement | A small taxpayer (pequeño contribuyente) pays 5 % on gross monthly income, and invoices it issues give the buyer no IVA credit. |
| Source | Prototype supplier IVA regime option `PEQUENO` L5917, L7636. Law: LIVA art. 47 as reformed by Decreto 4-2012 art. 15 (SAT, VERIFIED); Reglamento IVA art. 22 num. 5 (SAT copy 2024-05-27, PARTIAL: predates Decreto 31-2024) |
| Status | Draft |
| Enforced by | UC-REP-001 (a supplier invoice of type FPEQ claims no IVA credit, by hand too, UC-PAY-003 E6 as widened, TC-REP-001-08; the purchases book's small taxpayer column), designed 2026-11-28 (slice 11a-1); the invoice's refusal and the database check `supplier_invoice_fpeq_vat_ck` built 2026-11-28 (stage 1 of slice 11a-1, migration `pay_invoice_dte_type_supplier`); the book's column backend built 2026-11-30 (slice 11a-1 stage 2) (TC-REP-001-02); the form's "Factura pequeño contribuyente" turns the credit off, web 2026-11-28 (stage 1, TC-REP-001-14); the book's columns on screen 2026-11-30 (TC-REP-001-01) |
| Related / Conflicts | Qualification limit is 125 monthly non-agricultural minimum wages without the incentive bonus per calendar year (Decreto 31-2024 art. 15, SAT, VERIFIED; its effective date is not verified); the old Q150,000 figure is superseded. The electronic small-taxpayer regimes were repealed (Decreto 31-2024 art. 25). BR-TAX-016, BR-PAY-008 |
| Last reviewed | 2026-11-30 (fix round of slice 11a-1, parity D7: Enforced by, the web of stages 1 and 3); 2026-11-30 (slice 11a-1 stage 2 built: Enforced by); 2026-11-28 (slice 11a-1 stage 1 built: Enforced by); 2026-11-28 (slice 11a-1: Enforced by); 2026-11-23 |

### BR-TAX-007: Credit/debit note registration term
| Field | Value |
|---|---|
| Statement | A credit or debit note must be recorded in the accounting within two months of the original invoice date to keep its IVA effect; after that SAT allows issuing it but it restores no IVA credit. |
| Source | Law: Decreto 20-2006 art. 40, reforming LIVA art. 17, debit-note text "si no se registran dentro de los dos meses" (SAT copy 2022-08-23, re-read 2026-11-09, VERIFIED); Reglamento IVA art. 20 (SAT copy 2024-05-27, VERIFIED); SAT FEL Reglas y Validaciones v2.1, aclaración 2 reads it for both note types (SAT document). The statute names only debit notes; the credit-note reading is SAT's |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-003 (conflict #3, decided 2026-12-02, a-02 a: the system refuses a note after BR-TAX-003's window; this rule stays as the law's IVA effect). Prototype has no such rule. A later reform (Decreto 17-2025) is unread |
| Last reviewed | 2026-11-09 |

### BR-TAX-008: ISR, Opcional Simplificado regime
| Field | Value |
|---|---|
| Statement | A taxpayer in the Opcional Simplificado regime settles ISR monthly: 5 % of monthly taxable income up to Q30,000.00, and Q1,500.00 plus 7 % of the excess. |
| Source | Prototype `suiteTaxEstimate` L3337 applies it to monthly gross revenue (accounts 4*), thresholds from settings L3660. Law: LAT arts. 44-45, "Rango de renta imponible mensual" and "el período de liquidación es mensual" (SAT consolidated, re-read 2026-11-09, VERIFIED) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-005, BR-TAX-009. The law taxes the "renta imponible" (art. 43, not read), the prototype taxes gross revenue: question for the accountant |
| Last reviewed | 2026-11-09 |

### BR-TAX-009: ISR withholding on Opcional Simplificado suppliers
| Field | Value |
|---|---|
| Statement | A withholding agent withholds ISR from an invoice of a supplier in the Opcional Simplificado regime, per invoice, on the invoiced amount excluding IVA (the base): nothing below a base of Q2,500.00 (a base of exactly Q2,500.00 is withheld), and otherwise 5 % of the base up to Q30,000.00 plus 7 % of the part above Q30,000.00, rounded half up to the cent. The values are dated parameters (ADR-0012), from 2026-01-01: `tax.api.WithholdingParameters.isrSuggested(base, date)`. |
| Source | Prototype `calcISR` L5912 and `calcISR20` L6006 apply it to each invoice base; the Q30,000 limit is hard-coded (the setting is never read). Law: LAT art. 48 (SAT consolidated, re-read 2026-11-09, VERIFIED). Revised with slice 14a: the user's answer c-48 a (2026-12-07), which approves the rates as provisional values per invoice; the accountant has not signed them. The Q2,500.00 threshold is the researcher's reading of SAT-1331 (not re-read) |
| Status | Draft (provisional, c-48 a) |
| Enforced by | UC-PAY-008 (the suggestion of each line), UC-PAY-001, UC-PAY-002 (`isr.suggested`); unit tests of `WithholdingParameters` (`WithholdingParametersTest`, no TC id: a pure unit test of a parameter, slice 14a stage 1) |
| Related / Conflicts | The text does not say whether the Q30,000 applies per invoice or per month: open question for the accountant (not decided here). Also per researcher (SAT, not re-read): no withholding below Q2,500.00 before IVA, certificate by day 5 and filing within the first ten business days of the next month (SAT-1331). BR-PAY-004, BR-PAY-005, BR-TAX-008, BR-PAY-010 (until withholding is built, the invoices of a supplier subject to it are refused) Per invoice, not per month: decided with c-48 a, provisional. BR-PAY-025 (which invoices), BR-PAY-026 (the amount withheld), BR-TAX-025 (the due date) |
| Last reviewed | 2026-12-10 (slice 14a stage 1: the c-48 a scale, per invoice, dated); 2026-11-23 |

### BR-TAX-010: Special invoice withholding
| Field | Value |
|---|---|
| Statement | The issuer of a special invoice (FESP) withholds ISR of 5 % on the invoice value excluding IVA as a definitive payment. |
| Source | Prototype: not implemented. Law: LAT art. 16 (SAT consolidated, VERIFIED, not re-read); IVA retention on special invoices LIVA art. 52 (2017 TSE copy, off-list, PARTIAL). Answered on the Decisiones page: a-08 a (2026-12-02) |
| Status | Draft |
| Enforced by | none yet (gap: the special invoice (FESP) is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-TAX-016. Return filed within ten business days of the next month (per researcher) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-09 |

### BR-TAX-011: IVA withholding agents
| Field | Value |
|---|---|
| Statement | A taxpayer designated as IVA withholding agent withholds the percentage the law sets for its category from each purchase, gives the supplier a pre-numbered certificate, and files within the first fifteen business days of the following month. Since slice 14f the company records the IVA its customers withhold from it (BR-SAL-035): the screen suggests 15 % of a sale's IVA when the sale's total is at least Q2,500.00, dated parameters from 2026-01-01 in `tax.api.WithholdingParameters` (`vatWithholdingSuggested`, `vatWithholdingRateBp`), provisional; the company's own withholding as an agent is not built. |
| Source | Prototype: not implemented (text note L5932). Law: Decreto 20-2006 arts. 5-10 (SAT copy 2022-08-23, PARTIAL: Decreto 17-2025 may amend it); Reglamento IVA arts. 44, 49 (SAT copy 2024-05-27). V231 `vatCandidates122` L26696 (the 15 % and the Q2,500 threshold on the customer's side). The 14f list (a-39 a, provisional), the 14f list taken under the user's standing decision of 2026-12-11, decision 4 |
| Status | Draft |
| Enforced by | The suggestion's parameters: `tax.api.WithholdingParameters` (slice 14f stage 1, 2026-12-11; `WithholdingParametersTest`), shown by UC-SAL-009's form (slice 14f stage 4) |
| Related / Conflicts | Whether the launch tenant is a contribuyente especial (agent at 15 %) is unknown: question for the accountant. Purchases below Q2,500.00 are not retained except for the agents of arts. 2-4. BR-SAL-035 (the customer's side), a-39 (the rate by agent category, to the accountant) |
| Last reviewed | 2026-12-11 (slice 14f stage 1: the customer side's suggestion); 2026-11-09 |

### BR-TAX-012: ISR withholding on employment income
| Field | Value |
|---|---|
| Statement | The employer projects the worker's annual taxable salary, subtracts the single deduction in force and the estimated IGSS contributions, applies 5 % up to Q300,000 and Q15,000 plus 7 % above, and withholds one twelfth each month. |
| Source | Prototype: not implemented (the only ISR in the prototype is on supplier invoices). Law: LAT arts. 72-81 (SAT consolidated, VERIFIED); Decreto 13-2026 (Diario de Centro América 2026-05-15, SAT scan, OCR, VERIFIED) |
| Status | Draft |
| Enforced by | UC-PRL-017, UC-PRL-035 (designed, slices 20d and 20g: BR-PRL-028, the bands and the single deduction as `legal_parameter` rows) |
| Related / Conflicts | The single deduction is a dated parameter: before 2026 Q48,000 plus up to Q12,000 as IVA credit on a planilla of invoices; 2026 adds a transitional Q3,024 (Q51,024 in total per the SAT FAQ); from 2027-01-01 it equals 12 monthly non-agricultural minimum wages including the incentive bonus, updated every 1 January (Decreto 13-2026 arts. 1-4). Constancia within ten days of each payment, annual settlement in the first two months. BR-PRL-016 is the payroll side. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-11-09 |

### BR-TAX-013: Depreciation maximum rates
| Field | Value |
|---|---|
| Statement | Fixed assets are depreciated straight-line with these maximum annual rates: buildings 5 %; trees and productive plants 15 %; furniture, office equipment and installations 20 %; machinery, vehicles and similar 20 %; computer equipment 33.33 %; tools and similar 25 %; breeding stock 25 %; any other movable asset 10 %; land is not depreciated. |
| Source | Prototype classes in BR-AST-001 (`controlInit` L2988). Law: LAT art. 28 (SAT consolidated, 33.33 % line re-read 2026-11-09, VERIFIED); chosen rate cannot be varied afterwards and a missed quota is lost, Reglamento LAT arts. 24-25 (SAT, per researcher) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-AST-001, BR-AST-002. Every prototype class matches a law class and rate (PLANT is the law's trees and productive plantations at 15 %); the law's breeding-stock class (25 %) has no prototype class |
| Last reviewed | 2026-11-09 |

### BR-TAX-014: Tax and fiscal year
| Field | Value |
|---|---|
| Statement | The tax period and the accounting fiscal year of every tenant run from 1 January to 31 December. |
| Source | Prototype `ANIO = 2026` hard-coded L567. Law: LAT art. 37, "debe coincidir con el ejercicio contable" (SAT consolidated, re-read 2026-11-09, VERIFIED) |
| Status | Draft |
| Enforced by | UC-PER-002 (the periods of a year are its twelve calendar months) |
| Related / Conflicts | Replaces the earlier note "fiscal year to confirm per tenant". SAT may authorise a special period only for the start or end of activity. BR-PER-001 |
| Last reviewed | 2026-11-09 |

### BR-TAX-015: Dividend withholding
| Field | Value |
|---|---|
| Statement | ISR of 5 % is withheld from dividends and paid to SAT within the first ten business days of the following month. |
| Source | Prototype: not implemented. Law: LAT arts. 93-94 (SAT consolidated, VERIFIED, not re-read) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-TAX-016: IVA credit conditions
| Field | Value |
|---|---|
| Statement | IVA credit is taken only on acquisitions linked to the economic activity that are backed by an invoice in the taxpayer's name and NIT with a detailed concept and recorded in the purchases book; there is none for personal use, assets outside the business, or purchases from simplified regimes. |
| Source | Prototype supplier-invoice option "IVA crédito" SI/NO L5812, `splitTax20` L6005. Law: LIVA art. 16 as reformed by Decreto 10-2012 art. 152 and art. 18 as reformed by Decreto 4-2012 art. 8 (SAT, VERIFIED); Reglamento IVA art. 22 (SAT copy 2024-05-27, VERIFIED). Answered on the Decisiones page: a-10 b (2026-12-02) |
| Status | Draft |
| Enforced by | UC-PAY-003 (E6: a supplier invoice claims IVA credit only from a supplier in the GENERAL_12 regime, BR-PAY-008); UC-INT-004 (step 5 and E4: `vatCredit` false on an `FPEQ` whatever the regime; TC-INT-004-04), UC-INT-003 and UC-INT-005 (an `FPEQ` without IVA credit; TC-INT-003-05, TC-INT-005-02), increment 10b, built 2026-11-28; UC-PAY-003 E6 as widened by slice 11a-1 (an `FPEQ` recorded by hand claims no credit whatever the regime; the database check `supplier_invoice_fpeq_vat_ck`; TC-REP-001-08), built 2026-11-28 |
| Related / Conflicts | BR-TAX-006, BR-AST-003, BR-PAY-008. Mixed taxpayers must apportion credit between taxable and exempt sales |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-30 (fix round of slice 11a-1, parity D8: Enforced by); 2026-11-28 (10b built: Enforced by) |

### BR-TAX-017: IGSS employer contribution
| Field | Value |
|---|---|
| Statement | The employer pays 10.67 % of the contribution base to IGSS (EMA 4.00 %, accidents 3.00 %, IVS 3.67 %) and files the electronic payroll and pays, together with the worker's share, no later than the 20th of the month after the salaries. |
| Source | Prototype: not computed (text "puede parametrizarse" L4702; V41 has account 211020104). Law: IGSS news 2022-10-03 states 10.67 % (igssgt.org, VERIFIED); split from Acuerdo 1520 art. 2 (igssgt.org, OCR, derived); filing and payment Acuerdo 1421 arts. 9-13 (igssgt.org, OCR). Answered on the Decisiones page: b-05 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-05 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: `IGSS_PATRONAL_BP`), UC-PRL-030, UC-PRL-034 (designed, slice 20g: the payment and the IGSS payroll) |
| Related / Conflicts | BR-TAX-002, BR-PRL-001. Who is "no obligado" to the IVS programme (7 % / 3 % totals) is pending. A minimum contribution base applies (Acuerdo 1421 art. 5 as reformed); which circumscription applies in 2026 is pending. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-018: IRTRA contribution
| Field | Value |
|---|---|
| Statement | Private employers registered with IGSS pay IRTRA 1 % of each worker's ordinary and extraordinary monthly salary, as a cost that is never deducted from the worker. |
| Source | Prototype: not implemented (V41 account 612010108). Law: Decreto 1528 art. 12 as reformed by Decreto 43-92 art. 2 (IRTRA PDF through web.archive.org, 2024 copy, VERIFIED; the IRTRA site blocks direct access) |
| Status | Draft |
| Enforced by | UC-PRL-017 (designed, slice 20d: `IRTRA_BP`) |
| Related / Conflicts | The IRTRA board decides which activities are subject: pending. BR-TAX-017, BR-TAX-019. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-11-09 |

### BR-TAX-019: INTECAP contribution
| Field | Value |
|---|---|
| Statement | Employers pay INTECAP 1 % of the salaries on the IGSS payroll together with the IGSS payment, and never deduct it from the worker. |
| Source | Prototype: not implemented. Law: Decreto 17-72 art. 28, 1 % as ceiling (intecap.edu.gt, VERIFIED); collection regulation arts. 5, 7-9 (intecap.edu.gt, undated copy, PARTIAL). Answered on the Decisiones page: b-09 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-09 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: `INTECAP_BP`), UC-PRL-030 (designed, slice 20g: paid with the IGSS) |
| Related / Conflicts | Whether 1 % was revised after the regulation is not verified. BR-TAX-017, BR-TAX-018. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-020: Aguinaldo
| Field | Value |
|---|---|
| Statement | Aguinaldo equals 100 % of the ordinary monthly salary for a year of continuous service (proportional for less), paid 50 % in the first half of December and 50 % in the second half of January, or 100 % in December. |
| Source | Prototype: not computed (V41 account 231010201 only). Law: Decreto 76-78 arts. 1-2, 15 (Mintrab, VERIFIED); ISR exempt up to 100 % of the monthly ordinary salary, LAT art. 70 (SAT, VERIFIED); art. 15: no IGSS, IRTRA or INTECAP. Answered on the Decisiones page: b-14 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-14 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (built, slice 20h: the `AGUINALDO` run, BR-PRL-036) |
| Related / Conflicts | BR-PRL-016, BR-PRL-013. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-12 (slice 20h: Enforced by, built); 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-021: Bono 14
| Field | Value |
|---|---|
| Statement | Bono 14 equals 100 % of one month's pay computed on the average ordinary salary of the year ending in June, paid in the first half of July, and proportional for less than a year. |
| Source | Prototype: not computed (V41 account 231010202 only). Law: Decreto 42-92 arts. 2-3 (Mintrab, VERIFIED); ISR exempt up to 100 % of monthly salary, LAT art. 70 (SAT, VERIFIED). Answered on the Decisiones page: b-15 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-15 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (built, slice 20h: the `BONO14` run, BR-PRL-036) |
| Related / Conflicts | Whether Bono 14 is subject to IGSS is pending (no explicit text found). BR-PRL-016, BR-PRL-013. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-12 (slice 20h: Enforced by, built); 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-TAX-022: Incentive bonus
| Field | Value |
|---|---|
| Statement | Every private-sector worker receives an incentive bonus of Q250.00 per month on top of the salary, paid together with it and not split. |
| Source | Prototype: flat 25000 cents per month, halved per quincena (`btPayroll` L4653), so the amount agrees. Law: Decreto 37-2001 art. 1 (archived Congress PDF through web.archive.org, OCR, VERIFIED); AG 256-2025 art. 8(e) (Mintrab, OCR) |
| Status | Draft |
| Enforced by | UC-PRL-017 (designed, slice 20d: `BONIFICACION_INCENTIVO_MES`, BR-PRL-026); UC-PRL-017 (the `MENSUAL_ANTICIPO` settlement pays it whole, T-PRL P2, designed 2026-12-14, not built) |
| Related / Conflicts | The cited decree differs between sources (Decreto 78-89 in AG 256-2025, Decreto 37-2001 in Decreto 13-2026); the text of Decreto 78-89 was not found, so its requirements and whether it counts for IGSS and severance are pending. BR-PRL-003. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home. T-PRL P2 (2026-12-14, review §3B): BR-TAX-022 (whole with the salary) and BR-PRL-003 (half in each quincena) are two Draft rules that disagree; they are settled for the `MENSUAL_ANTICIPO` frequency only, where the advance carries no bonus and the settlement pays the Q250 whole (BR-PRL-021); the other frequencies are as built |
| Last reviewed | 2026-12-14 (T-PRL P2); 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-11-09 |

### BR-TAX-023: Minimum wage 2026
| Field | Value |
|---|---|
| Statement | The monthly minimum wage from 2026-01-01 is, in the Guatemala department (CE1): agricultural Q3,791.20, non-agricultural Q4,002.28, export and maquila Q3,409.73; in the rest of the country (CE2): Q3,625.89, Q3,816.90 and Q3,221.10, each plus the Q250.00 incentive bonus, and the rate that applies follows the work centre. |
| Source | Prototype: no check against a minimum. Law: Acuerdo Gubernativo 256-2025 of 2025-12-19, art. 8 and annex (Mintrab, OCR; figures match the Mintrab minimum-wage page, VERIFIED) |
| Status | Draft |
| Enforced by | UC-PRL-003 (E6), UC-PRL-006 (E6), UC-PRL-007 (E4) (slice 20a: the six `SALARIO_MINIMO_*` rows of `legal_parameter`, BR-PRL-020) |
| Related / Conflicts | Dated parameter: the 2027 acuerdo is not yet issued and also moves the ISR deduction (BR-TAX-012). For guards posted at client sites the work centre may be the client's site: pending. BR-PRL-017. Its amounts are rows of `legal_parameter` since slice 20a (ADR-0012 as amended 2026-12-11), loaded `PENDIENTE` until the reviewer signs them (c-55 a, BR-PRL-038); this file stays their home |
| Last reviewed | 2026-12-11 (slice 20a: Enforced by, the `legal_parameter` rows); 2026-11-09 |

### BR-TAX-024: IDP outside the IVA base
| Field | Value |
|---|---|
| Statement | IDP is not part of the IVA taxable base and is itemised separately on fuel purchases and in the purchases book. |
| Source | Prototype: SAT import posts IDP to account 6115 but displays 6109 (L8149 vs L7862). Law: Decreto 38-92 art. 15 (SAT, VERIFIED, not re-read); Reglamento IVA art. 42 (SAT copy 2024-05-27). Answered on the Decisiones page: a-13 a, a-14 b (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: a-13 a, a-14 b, on the Decisiones page; the accountant's review) |
| Enforced by | UC-INT-003 (`IDP_PRESENT`: a received DTE with IDP is an exception, never recorded from the import, until a-13; TC-INT-003-02), increment 10b, built 2026-11-28, lifted by slice 17-rest stage 5 (2026-12-10); since then UC-PAY-003 (the invoice's `idp`, outside the lines and the IVA base; TC-PAY-003-51..53), UC-INT-003/004/005 (a row's IDP carried to the invoice; TC-INT-003-02, TC-INT-004-21, TC-INT-005-18) and UC-REP-001 (the book's IDP column; TC-REP-001-16), through BR-TAX-030 |
| Related / Conflicts | A temporary IDP and IVA exemption on fuel from 2026-10-01 to 2026-12-31 (Decreto 22-2026) is reported but the text was not read: pending. IDP rates are not recorded until verified for the posting date. BR-INT-004 (increment 10b, built 2026-11-28): a received DTE with IDP above zero was an exception until slice 17-rest stage 5 lifted it (2026-12-10). BR-TAX-030 (provisional): the IDP's posting to the role `FUEL_IDP` and its column in the purchases book |
| Last reviewed | 2026-12-10 (slice 17-rest stage 5: Enforced by, Related); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-28 (10b built: Enforced by) |

### BR-TAX-025: The ISR withheld is due on the tenth business day of the next month
| Field | Value |
|---|---|
| Statement | The ISR withheld from a supplier is due on the tenth business day of the month after the month of the withholding (BR-PAY-005). Business days run from Monday to Friday, less a dated list of non-business days kept in `tax` (`tax.api.LegalCalendar.businessDay(n, month)`). The due date is stored with the withholding, warns and feeds the cash projection (slice 14g); it blocks nothing. |
| Source | Provisional: the accountant's card a-62 is unanswered; the list recommends its option b (the first ten business days of the next month). SAT-1331 per the researcher, not re-read; **not cited as law** (`backend/rules/README.md`, "Law-sourced rules"). The calendar is unverified data typed in `tax`: the holidays of Código de Trabajo art. 127 as the list names them (1 January, Holy Thursday and Good Friday of each year, 1 May, 30 June, 15 August, 15 September, 20 October, 1 November, 25 December, **15 August being provisional: the user kept it on 2026-12-10, to be confirmed by the accountant with the other legal dates**; the afternoons of 24 and 31 December count as business days) for 2026, 2027 and 2028; for a year not typed only weekends are non-business days, so a due date there may be a day early or late (it blocks nothing) |
| Status | Draft (provisional, a-62) |
| Enforced by | UC-PAY-009 (the withholding's `dueDate`), UC-PAY-016 (`overdue`, `dueDate`); unit tests of `LegalCalendar` (`WithholdingParametersTest`), slice 14a stage 1 |
| Related / Conflicts | BR-PAY-005, BR-TAX-009, BR-PRL-008 (payroll's holidays will read the same calendar, slice 20) |
| Last reviewed | 2026-12-10 |

### BR-TAX-026: The tax payment types
| Field | Value |
|---|---|
| Statement | The taxes a company pays to SAT besides the ISR it withholds from its suppliers are a dated list kept in `tax` (`tax.api.TaxPaymentTypes`), each type naming the system role (BR-COA-007) whose account its payment debits: `IVA` (`VAT_DEBIT`), `ISR_PAGAR` (`ISR_PAYABLE`), `ISR_ANUAL` (`ISR_ANNUAL_PAYABLE`), `ISR_TRIMESTRAL` (`ISR_PREPAYMENT`, an asset), `ISO` (`ISO_PAYABLE`) `IVA_FACTURAS_ESPECIALES` (`VAT_SPECIAL_WITHHELD`) and, since slice 20g (2026-12-12), `ISR_ASALARIADOS` (`ISR_SALARIES_WITHHELD`, the ISR withheld from salaries, UC-PRL-035), each in force from 2026-01-01. A type not in force on a payment's date cannot be paid (BR-PAY-030). Nothing computes a type's amount: the person types it (a-15, a-16 hold). Not in the list: DAI is slice 16's DUCA, a kind of payment of its own; the ISR withheld from suppliers is the kind `ISR_RETENCIONES`, paid with its withholdings (BR-PAY-027). |
| Source | The user, 2026-12-08 (N-9 b: the other taxes as kinds of 14a's payment to SAT; b1: their accounts closed to bank movements); list 14-v231 (2026-12-08) and the 14-rest list's build stage 3 (2026-12-11), taken under the user's standing decision of 2026-12-11. The types and their accounts are V231's `taxOptions152` L26461 (211020201, 211020202, 211020205, 112020103, 211020209, 211020206). **Provisional**, all of it: the accountant's N-9 (the account of each type, whether the quarterly ISR prepayment debits 112020103, whether IVA's payment needs the month's declaration figure) is unanswered; **not cited as law** (`backend/rules/README.md`, "Law-sourced rules"). |
| Status | Draft (provisional, N-9) |
| Enforced by | UC-PAY-026 (the list with each role's account on a date), UC-PAY-020 (E10 `PAY_SAT_TAX_TYPE_UNKNOWN`, E11 `PAY_SYSTEM_ACCOUNT_MISSING` with the type's role); unit tests `TaxPaymentTypesTest`; the database's `sat_payment_tax_type_ck` (the seven codes) and `sat_payment_tax_line_agrees` (the seven roles), slice 14h, built 2026-12-11, widened by slice 20g (`V20261213040100`) |
| Related / Conflicts | BR-PAY-030 (the payment), BR-PAY-027 (the payment to SAT it widens), BR-COA-007 (the five roles), BR-TRE-005 (Confirmed; the roles' accounts closed to bank movements, widened by the user's N-9 b1). |
| Last reviewed | 2026-12-11 |

### BR-TAX-030: IDP on a purchase
| Field | Value |
|---|---|
| Statement | A supplier invoice may carry the IDP its DTE states (cents, 0 or more, no rate table: the amount is the DTE's); the IDP is outside the invoice's lines and its IVA base (BR-TAX-024), the invoice's total is its lines' amounts plus the IDP, and its entry debits the IDP to the account the system role `FUEL_IDP` names, which must name one when the IDP is above 0. |
| Source | BR-TAX-024 (a-13 a, a-14 b, Confirmed 2026-12-02); V231 L22098 (the DTE's per-line taxes); the user's decision 4 of 2026-12-10 (build IDP now on a provisional account, against the recommendation to wait for a-66). The account is **provisional**: a-66 (the accountant's IDP account; recommended b, a new sub-account "IDP sobre combustibles" under 6120101) is unanswered; until then seed 070 adds and names 612010161 "IDP sobre combustibles (provisional)" under 6120101 (the user, 2026-12-10, a-66's option b ahead of the answer); the tests, whose V41 chart lacks it, name V41's 612010128 instead. |
| Status | Draft (provisional, a-66) |
| Enforced by | UC-PAY-003 (body `idp`, E2; the entry's IDP debit line; E11 `PAY_SYSTEM_ACCOUNT_MISSING` with `role` `FUEL_IDP`; TC-PAY-003-51, TC-PAY-003-52; a waiting invoice posts it when authorised, TC-PAY-012-12), the database (`supplier_invoice_totals_ck`: total = base + IVA + IDP; `supplier_invoice_lines_agree`: the lines' amounts are the total less the IDP; `supplier_invoice_posting_agrees`: at the posting, the entry debits exactly the IDP to the role's account; TC-PAY-003-53), UC-INT-003 (the expense check and the order match on the total less the IDP; E11 as a finding; TC-INT-003-17), UC-INT-011 (a line priced on its total less its IDP; TC-INT-011-04), UC-INT-004 (the row's IDP must be the body's, `INT_ROW_MISMATCH` field `idp`; TC-INT-004-05, TC-INT-004-21), UC-INT-005 (a ready row recorded with its IDP; TC-INT-005-18), UC-REP-001 (the IDP column, out of the other columns; TC-REP-001-16); slice 17-rest stage 5, built 2026-12-10 |
| Related / Conflicts | BR-TAX-024 (enforced here). BR-COA-007 (the role `FUEL_IDP`, the twentieth). BR-PAY-009 (a role's account is closed to an invoice's expense lines: why 612010129 "Combustibles y lubricantes" was not chosen). BR-PAY-012 (the invoice's entry). BR-REP-004 (the book's columns). BR-INT-004, BR-INT-005 (the exception lifted, the bulk's one line). The ISR base of a withholding (BR-PAY-025) stays the lines' base, without the IDP. The temporary exemption of Decreto 22-2026 (BR-TAX-024, unread) is not modelled: the amount is the DTE's. |
| Last reviewed | 2026-12-10 |
