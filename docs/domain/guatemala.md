# Guatemala context

An index of the laws behind the business rules, who reviews each one, and what is still unverified. It holds no rate or amount: those live in `backend/rules/BR-TAX.md` and the module rules. **This is a cited compliance matrix for review, not a legal certification.** A rule leaves Draft only when its reviewer signs it off.

Orientation:

- Tax authority SAT; taxpayer id NIT; electronic invoices are DTE issued through a certifier (FEL).
- Currency GTQ, shown `Q1,234.56`, locale `es-GT`; reference exchange rate from Banguat.
- Fiscal year is the calendar year for every tenant (BR-TAX-014).
- Dates are ISO in storage and `DD/MM/YYYY` in the UI.

## Reviewers

- **Accountant** (ASTRA's accountant): tax, FEL, books, accounting rules.
- **Labour lawyer** (to be named by the user): IGSS and payroll contributions, wages, benefits, working time. Until named, every rule in this column stays Draft.

## Law index

Status tags (used in every law citation of the rules): *VERIFIED* read on a primary host by the research agent; *re-read* also re-checked by the main session on 2026-11-09; *per researcher* read by the research agent and not re-checked; *PARTIAL* stale copy, incomplete, or non-official host; *off-list* host is not an official source; *OCR* scanned source read by OCR (re-read the PDF before quoting). Verified on 2026-11-09 unless stated. Some SAT, Congress, IRTRA and Mingob pages block automated access, so a few sources are archive copies.

| Law | Topic | Rules | Reviewer | Source host, copy, status |
|---|---|---|---|---|
| Ley del IVA, Decreto 27-92, with Decreto 20-2006, 4-2012, 10-2012 Libro IV, 7-2019, 31-2024 | IVA rate, credit, notes, withholding agents, small taxpayer, special invoice | BR-TAX-001, 006, 007, 010, 011, 016 | Accountant | SAT reforming decrees VERIFIED; no SAT-hosted consolidated text (2017 TSE copy off-list, PARTIAL); D20-2006 copy 2022-08-23 |
| Reglamento IVA, AG 5-2013 | CF limit, invoice content, books, credit | BR-TAX-004, 016, 024; BR-REP-002 | Accountant | SAT copy 2024-05-27, VERIFIED (predates Decreto 31-2024) |
| Ley de Actualización Tributaria, Decreto 10-2012 Libro I, Reglamento AG 213-2013 | ISR regimes, withholding, depreciation, tax period, dividends, FX | BR-TAX-005, 008, 009, 012, 013, 014, 015; BR-INT-003 | Accountant | SAT consolidated (2024-05-27 and 2026-10-26 copies; the 2026 copy already shows the 2027 text of art. 72), VERIFIED |
| Decreto 13-2026 | Employment-income ISR deduction | BR-TAX-012 | Accountant | Diario de Centro América 2026-05-15, SAT scan, OCR |
| Decreto 38-92 | IDP | BR-TAX-024, BR-TAX-030 | Accountant | SAT, VERIFIED |
| FEL: AD 13-2018, 26-2019, 15-2020; Reglas y Validaciones v2.1 (Oct 2026) | DTE types, CF, cancellation, contingency, certifier | BR-INT-001, 002; BR-SAL-001; BR-TAX-004 | Accountant | SAT, VERIFIED (Reglas is a technical document, not a decree) |
| Código Tributario, Decreto 6-91 | Books current, records until prescription | BR-REP-003 | Accountant | SAT copy 2022-09-27, PARTIAL |
| Código de Comercio, Decreto 2-70 | Mandatory books, records | BR-REP-001; BR-INV-008; BR-JRN-005 | Accountant | ICNL copy, off-list, PARTIAL |
| Banguat reference rate (JM-126-2006, JM-55-2010) | Exchange rate | BR-INT-003 | Accountant | banguat.gob.gt, VERIFIED |
| IGSS: Acuerdos 1124, 1421, 1520; AG 239-2022 | Contributions, base, filing | BR-TAX-002, 017; BR-PRL-001, 018 | Labour lawyer | igssgt.org, text VERIFIED; 1421 and 1520 OCR |
| IRTRA, Decreto 1528 art. 12 (Decreto 43-92) | Employer 1 % | BR-TAX-018 | Labour lawyer | web.archive.org copy 2024, VERIFIED |
| INTECAP, Decreto 17-72 and collection regulation | Employer 1 % | BR-TAX-019 | Labour lawyer | intecap.edu.gt, regulation undated, PARTIAL |
| Aguinaldo, Decreto 76-78; Bono 14, Decreto 42-92 | Annual bonuses | BR-TAX-020, 021; BR-PRL-013 | Labour lawyer | Mintrab, VERIFIED |
| Bonificación incentivo, Decreto 37-2001 (and 78-89) | Monthly bonus | BR-TAX-022; BR-PRL-003 | Labour lawyer | Congress PDF via web.archive.org, OCR |
| Salario mínimo, AG 256-2025 | Minimum wage 2026 | BR-TAX-023; BR-PRL-017 | Labour lawyer | Mintrab, OCR |
| Código de Trabajo, Decreto 1441 (Mintrab edition Oct 2024) | Working time, overtime, rest, vacations, severance, deductions, salary book | BR-PRL-004, 006, 008, 009, 011, 013, 014, 015 | Labour lawyer | Mintrab, VERIFIED; arts. 121 and 124(c) re-read |
| AG 346-1960 | Posts not subject to day limits | BR-PRL-006 (open) | Labour lawyer | Mintrab, OCR |
| Ley de seguridad privada, Decreto 52-2010 | Security agencies | BR-PRL-014 | Labour lawyer | Mingob PDF, VERIFIED (no working-hours rule) |
| AM 124-2019 | Electronic salary book | BR-PRL-015 | Labour lawyer | Mintrab, OCR |
| ISR on employment income, LAT arts. 70, 72-81 | Withholding, exemptions | BR-TAX-012 (mechanism, accountant); BR-PRL-016 (payroll side, labour lawyer) | Both | SAT, VERIFIED |

## Source URLs

SAT files are addressed by the numeric id in the path; if a title segment changes, the id still finds the file. `SAT` below is `https://portal.sat.gob.gt/portal/descarga/`.

| Instrument | URL |
|---|---|
| LAT, Decreto 10-2012 (consolidated 2026-10-26) | `SAT`1899/legislacion-tributaria/97573/decreto-numero-10-2012-ley-de-actualizacion-tributaria-2 |
| LAT (copy 2024-05-27) | `SAT`1899/legislacion-tributaria/78389/decreto-no-10-2012-ley-de-actualizacion-tributaria-2 |
| Reglamento LAT, AG 213-2013 | `SAT`1899/legislacion-tributaria/18250/ |
| Decreto 13-2026 | `SAT`1899/legislacion-tributaria/95244/decreto-del-congreso-de-la-republica-de-guatemala-13-2026-reformas-al-decreto-numero-10-2012-del-congreso-de-la-republica-ley-de-actualizacion-tributaria |
| Reglamento IVA, AG 5-2013 (copy 2024-05-27) | `SAT`1899/legislacion-tributaria/78388/ag-numero-5-2013-ministerios-de-finanzas-publicas-reglamento-de-la-ley-del-impuesto-al-valor-agregado |
| Decreto 20-2006 | `SAT`1899/legislacion-tributaria/18266/decreto-numero-20-2006-disipaciones-legales-para-el-fortalecimiento-de-la-administracion-tributaria |
| Decreto 4-2012 | `SAT`1899/legislacion-tributaria/18259/decreto-numero-4-2012-disposiciones-para-el-fortalecimiento-del-sistema-tributario-y-el-combate-a-la-defraudacion-y-al-contrabando |
| Decreto 7-2019 | `SAT`1899/legislacion-tributaria/48556/decreto-7-2019-ley-de-simplificacion-actualizacion-e-incorporacion-tributaria-3 |
| Decreto 31-2024 | `SAT`1899/legislacion-tributaria/97468/decreto-numero-31-2024-ley-para-la-integracion-del-sector-productivo-primario-y-agropecuario |
| Decreto 27-92 (2017 consolidation, TSE, off-list) | https://www.tse.org.gt/images/UECFFPP/leyes/decreto_27-92-iva.pdf |
| Decreto 38-92, IDP | `SAT`1899/legislacion-tributaria/18273/decreto-numero-38-92-ley-de-impuesto-a-la-distribucion-de-petroleo-crudo-y-combustibles-derivados-del-petroleo |
| Decreto 37-92, stamp tariff | `SAT`1899/legislacion-tributaria/18272/decreto-numero-37-92-ley-del-impuesto-de-timbres-fiscales-y-de-papel-sellado-especial-para-protocolos |
| Código Tributario, Decreto 6-91 (copy 2022-09-27) | `SAT`1899/legislacion-tributaria/18255/codigo-tributario-decreto-numero-6-91 |
| FEL AD 13-2018 | `SAT`1897/normativa-sat/25094/acuerdo-de-directorio-13-2018.pdf |
| FEL AD 26-2019 | `SAT`1897/normativa-sat/45898/acuerdo-de-directorio-26-2019-reformas-al-regimen-de-factura-electronica-en-linea-fel.pdf |
| FEL AD 15-2020 | `SAT`1897/normativa-sat/49283/acuerdo-de-directorio-numero-15-2020.pdf |
| FEL Reglas y Validaciones v2.1 | `SAT`14852/reglas-y-validaciones/97423/fel_reglas_y_validaciones-3 |
| FEL cancellation manual | `SAT`15747/manuales/97344/manual-de-anulacion-de-documentos-tributarios-electronicos-dte-3 |
| SAT pages: taxes, books | https://portal.sat.gob.gt/portal/principales-impuestos-en-guatemala/ , https://portal.sat.gob.gt/portal/requisitos-tramites-agencias/habilitacion-de-libros/ , https://portal.sat.gob.gt/portal/preguntas-frecuentes/cumplimiento-tributario/ |
| Banguat reference rate | https://www.banguat.gob.gt/tipo_cambio/cambio/cambio.pdf , https://www.banguat.gob.gt/variables/ws/TipoCambio.asmx?WSDL |
| Código de Comercio (ICNL, off-list) | https://www.icnl.org/wp-content/uploads/codcomercio.pdf |
| IGSS Acuerdo 1124 | https://www.igssgt.org/wp-content/uploads/2026/09/Acuerdo-1124-Junta-Directiva-IGSS-Rev-2021.pdf |
| IGSS Acuerdo 1520 and AG 239-2022 (OCR) | https://www.igssgt.org/wp-content/uploads/2026/09/Acuerdo-Gubernativo-239-2022-y-Acuerdo-1520-de-Junta-Directiva-IGSS.pdf |
| IGSS Acuerdo 1421 (OCR) | https://www.igssgt.org/wp-content/uploads/2026/09/Acuerdo_No_1421_2018.pdf |
| IGSS news 2022-10-03 (rates) | https://www.igssgt.org/noticias/2022/10/03/el-igss-fija-cuota-minima-de-contribuciones-a-la-seguridad-social/ |
| IGSS news 2018-11-23 (collection regulation) | https://www.igssgt.org/noticias/2018/11/23/igss-este-es-el-nuevo-reglamento-sobre-recaudacion-de-contribuciones-al-regimen-de-seguridad-social/ |
| IRTRA, Decreto 1528 (archive copy) | https://web.archive.org/web/2024/https://irtra.org.gt/wp-content/uploads/2019/04/ley-de-creacion-del-instituto-de-decreto-del-congreso-1528-1554192065-490230464.pdf |
| INTECAP organic law and collection regulation | https://www.intecap.edu.gt/informacionpublica/pdf/Ley%20Organica%20INTECAP.pdf , https://intecap.edu.gt/legislacion/files/Reglam.recaudaci%C3%B3n%20tasa%20patronal%20(Tasas%20y%20licencias%20varias).pdf |
| Aguinaldo, Decreto 76-78 | https://mintrabajo.gob.gt/wp-content/uploads/2026/06/Ley-Reguladora-del-Aguinaldo-Decreto-76-78.pdf |
| Bono 14, Decreto 42-92 | https://mintrabajo.gob.gt/wp-content/uploads/2026/06/Ley-de-Bonificacion-Anual-para-Trabajadores-del-Sector-Privado-y-Publico-Decreto-42-92.pdf |
| Incentive bonus, Decreto 37-2001 (archive, OCR) | https://web.archive.org/web/20201122130931/https://www.congreso.gob.gt/assets/uploads/info_legislativo/decretos/2001/gtdcx37-2001.pdf |
| Minimum wage, AG 256-2025 (OCR) and Mintrab table | https://mintrabajo.gob.gt/wp-content/uploads/2026/06/Acuerdo-Gubernativo-Numero-256-2025-Salario-Minino.pdf , https://mintrabajo.gob.gt/salario-minimo/ |
| Código de Trabajo (Mintrab edition Oct 2024) | https://mintrabajo.gob.gt/wp-content/uploads/2026/06/Codigo-de-Trabajo.pdf |
| AG 346-1960 (OCR) | https://mintrabajo.gob.gt/wp-content/uploads/2026/10/Acuerdo-Gubernativo-346-1960-Reglamento-que-determina-los-trabajo-no-sujetos-a-ls-limitaciones-de-la-jornada-ordinaria.pdf |
| Decreto 52-2010, private security | https://mingob.gob.gt/wp-content/uploads/2020/10/DECRETO_NUMERO_52-2010.pdf |
| Acuerdo Ministerial 124-2019 (OCR) | https://mintrabajo.gob.gt/wp-content/uploads/2026/06/Acuerdo-Ministerial-No.-124-2019-Reglamento-para-la-Autorizacion-y-Sello-de-Libro-de-Salarios-Mediante-la-Utilizacion-de-Medios-de-Comunicacion-Electronica.pdf |

## Pending: not rules until verified

**Tax and books (accountant)**

- ISO (Decreto 73-2008): rate, base and late-payment treatment. Only the crediting against ISR was read, from a SAT criterion (OCR).
- Decreto 17-2025 (reported to amend the IVA law, Código Tributario and Decreto 20-2006): text not read.
- Decreto 22-2026 (reported temporary IDP and IVA exemption on fuel, 2026-10-01 to 2026-12-31): text not read. It overlaps today's date.
- Decreto 31-2024: publication and effective dates; whether the Reglamento IVA small-taxpayer articles were updated.
- Current full text of Decreto 27-92 from a SAT or Congress host.
- A reported Q500 limit for final-consumer invoices of basic services; the final-consumer branch of the FEL cancellation rule (§3.22.6).
- The FEL cancellation deadline as a date: the due date of the sale month's IVA return (BR-SAL-001). The rule in force (BR-SAL-001; V344:R-76, R-76b, the user 2026-12-24) is the end of the month following the sale's, and for a sale to the consumer final the end of its own month, `dteCancellationDeadline` in `tax.api.SalesParameters`: a provisional value pending the accountant, not verified (ADR-0018). From slice 15d to 2026-12-24 it was the sale's own month for every sale.
- How many days before its certification a DTE's emission date may be (BR-SAL-008). Increment 7b-1 uses a placeholder of 5 days, not verified; to read in the Reglas y Validaciones or ask the chosen certifier (a-11, ADR-0018).
- Código de Comercio current text, electronic accounting books, folio rules and the stamp tariff per folio (Q0.50 against a reported Q0.20).
- The CUI (the 13 digits of the DPI, RENAP) as the DTE receiver of a person instead of a NIT (T-AR, 2026-12-08: BR-CLI-002 as revised, `sale.receiver_id_kind`; provisional): whether a credit invoice may name a CUI, the CUI's own check digit, whether it may start with 0, its check against RENAP through the certifier, and how it appears in the sales book (N-22).
- NIT check-digit algorithm; the accounting framework in force (NIIF); tax-accepted inventory valuation methods; withholding on non-residents; the rate for general accounting remeasurement.
- Whether ASTRA is a contribuyente especial (an IVA withholding agent): a client fact.
- Whether the ISR Q30,000 withholding threshold applies per invoice or per month (LAT art. 48 is silent).

**Labour (labour lawyer)**

- Whether Código de Trabajo art. 124(c) ("puestos de vigilancia", 12-hour cap) and AG 346-1960 cover employees of private security agencies. This decides overtime for guards.
- Statutory hourly and daily divisors (none found); weekly day-work limit (44 hours in the Constitution art. 102 g, 45 in the Código art. 116).
- Bono 14 under IGSS; the text of Decreto 78-89 (incentive bonus requirements, effect on IGSS and severance); the security-agency regulation (AG 417-2013).
- IGSS: minimum contribution base circumscription for 2026; who is exempt from the IVS programme; Resolución 08-SGF/2026.
- IRTRA activity scope; whether INTECAP 1 % was revised; the work centre that sets the minimum wage for guards posted at client sites.
- SAT form numbers for the employment-income certificate and the monthly declaration deadline in business days; Mintrab contract-registration deadline.

## Record retention (ADR-0010 stays open)

Candidates only. None is adopted and ADR-0010 keeps its open item.

| Source | What it says | Status |
|---|---|---|
| Código Tributario art. 47 | SAT's right prescribes in 4 years (8 if the taxpayer never registered) | SAT copy 2022-09-27, PARTIAL (Decreto 17-2025 unread) |
| Código Tributario art. 112 "A" | Keep books, documents and systems until the prescription term has passed | same |
| Código de Comercio art. 382 | Documents kept for not less than 5 years | ICNL, off-list, PARTIAL |
| Código de Comercio art. 376 | Books kept for the life of the business until its liquidation | ICNL, off-list, PARTIAL |
| FEL AD 13-2018 art. 21 | Issuer and receiver keep the XML until the prescription period lapses | SAT, VERIFIED |

The accountant decides which period the audit log and the records follow.
