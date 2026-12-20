# BR-PRL: Payroll

Reviewer: a labour lawyer (see `docs/domain/guatemala.md`). Statutory rates and amounts live in `BR-TAX` (IGSS, IRTRA, INTECAP, aguinaldo, Bono 14, incentive bonus, minimum wage, ISR withholding). The prototype payroll is a demo: overtime and double-time hours are hard-coded per employee, relief hours are not paid, and "Procesar planilla" posts nothing (`btProcessPayroll` L4715), so most rules below come from the law with "prototype: not implemented".

Slice 20 (2026-12-11, the 20-21 list taken under the user's standing decision of 2026-12-11) designs payroll: BR-PRL-019..038 below are Draft, each with **the labour reviewer: pendiente** (c-15, c-55 a), and every rate and amount they use is a row of `legal_parameter` (ADR-0012 as amended, BR-PRL-038), loaded `PENDIENTE` until the reviewer signs it.

T-PRL P1 (2026-12-14, the list `docs/decisions/lists/v270/T-PRL.md`; R-39, R-40, R-48, N-42; built 2026-12-14) revises BR-PRL-030..033, 035 and 037 for V270's flow (review, approval, close, payment) and adds BR-PRL-040; all stay Draft. BR-PRL-034 was not revised there (its deduction was applied at the close); T-AR's slice A3 (2026-12-15) removed it and BR-PRL-034 is Superseded.

T-PRL P2 (2026-12-14, the same list; R-44, R-45, R-46, N-36, N-45, and the user's decision T-PRL D-1; built 2026-12-14) revises BR-PRL-003, 019, 021, 026, 029, 031, 033 and 037 for the fortnight advance, provisions at exact fractions and the PL's per-dimension balance, and adds BR-PRL-041; all stay Draft. BR-PRL-002, 011 and 013 (Confirmed) are not revised.

T-PRL P3 (2026-12-14, the same list; N-37, N-38, N-40, R-37, R-38, R-43; built 2026-12-15) adds BR-PRL-042..047 (pay changes and their approval, the pay concepts, the IGSS base of commissions and the extra bonus, the incentive opt-in, loans and association fees, staff documents) and revises BR-PRL-020, 026, 028, 031 and 032 and the Related links of BR-PRL-014, 023 and 027; all stay Draft. BR-PRL-002 (Confirmed) keeps its text: BR-PRL-044 and BR-PRL-045 widen the base it lists, recorded in open conflict #39 (`README.md`). BR-PRL-005 (Confirmed) stands: BR-PRL-047 values a document's days by it.

T-PRL P4 (2026-12-15, the same list; N-41, N-42, N-43, N-44, R-47 and the user's decision T-PRL D-2; built 2026-12-15) adds BR-PRL-048 (the benefit accounts, their cycles and openings), BR-PRL-049 (vacation accrual, provisional) and BR-PRL-050 (cash applications of aguinaldo, Bono 14 and severance) and revises BR-PRL-019 (the file's extra fields) and BR-PRL-036 (a 20h run nets the cycle's paid applications); all stay Draft. BR-PRL-011 and BR-PRL-013 (Confirmed) keep their text: BR-PRL-049 and BR-PRL-050 are built provisional on the open conflicts #40 and #41 (`README.md`), and no new conflict is opened.

V338 PRL-0 (2026-12-19, `docs/decisions/lists/v338/T-PRL-HR.md`; V338:Q6): adds BR-PRL-070 (the file's contract permissions, ISR method, names and licence status) and revises BR-PRL-019; Draft, provisional under V338:Q7.

V338 HR-1 (2026-12-19, the same list; V338:Q6, V338:Q7, V338:Q10, V338:Q11): adds BR-PRL-071 (personnel movements authorised with the run), BR-PRL-072 (the Alta), BR-PRL-073 (the IGSS suspension, provisional on Open conflict #48) and BR-PRL-074 (a Baja pays the days worked), and revises BR-PRL-019, 020, 043 and 047; Draft, provisional under V338:Q7.

V338 HR-2 (2026-12-20, the same list; V338:Q7, V338:Q10, V338:Q11): adds BR-PRL-075 (the roster of a fortnight's control) and BR-PRL-076 (the declarations and the gate: stage 1 is the control's own endpoints, UC-PRL-109..111; the gate in the run's steps is stage 2, which revises BR-PRL-030); Draft, provisional under V338:Q7.

Open legal questions (guard overtime under art. 124(c), the hourly divisor, Bono 14 under IGSS and others) are listed in `docs/domain/guatemala.md`; no rule is written for them until the lawyer answers.

### BR-PRL-001: IGSS contribution base (law)
| Field | Value |
|---|---|
| Statement | The IGSS contribution base is the worker's total salary, including ordinary hours, overtime and bonuses, excluding payments on termination (severance and vacation paid in cash), aguinaldo, and bonuses whose own law excludes them. |
| Source | Prototype: see BR-PRL-002. Law: Acuerdo 1421 art. 4 as reformed by Acuerdo 1520 (igssgt.org, OCR, re-read 2026-11-09) |
| Status | Draft |
| Enforced by | UC-PRL-017 (the IGSS base of BR-PRL-027; designed, slice 20d) |
| Related / Conflicts | BR-PRL-002 (conflict #9, decided by the user 2026-12-02, b-02 b: the incentive bonus is outside the base, as BR-PRL-002 computes; this rule stays as the law's general base), BR-TAX-002, BR-TAX-017. A minimum base applies (art. 5 as reformed, the daytime minimum wage); which circumscription applies in 2026 is pending. IGSS's 2018 note says a bonus not expressly excluded counts as salary |
| Last reviewed | 2026-11-09 |

### BR-PRL-002: IGSS base in the prototype
| Field | Value |
|---|---|
| Statement | The employee IGSS deduction is computed on base pay minus the absence deduction plus overtime and double-time pay, excluding the incentive bonus. |
| Source | Prototype `btPayroll` L4653 (winner); a second sample payroll at L4220-4226 uses the full salary instead. Answered on the Decisiones page: b-02 b; conflict #9 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-02 b; conflict #9 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-027 computes it; relief and vacation pay in the base, conflict 2b of the 20-21 list) |
| Related / Conflicts | BR-PRL-001 (conflict #9): whether the incentive bonus belongs in the base depends on Decreto 78-89, whose text was not found. Conflict 2b of the 20-21 list (decided under the user's standing decision of 2026-12-11, `README.md`): relief pay at the ordinary rate (c-122 b) is salary under BR-PRL-001 and joins the base for IGSS, INTECAP and IRTRA (BR-PRL-027); this statement is not edited (labour reviewer flag) **Open conflict #39** (`README.md`; V270 round 4, 2026-12-13): the user chose V270's behaviour, built provisional, this text unchanged until the labour reviewer answers. |
| Last reviewed | 2026-12-11 (slice 20 text); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-003: Incentive bonus per pay period
| Field | Value |
|---|---|
| Statement | The incentive bonus of BR-TAX-022 is paid every pay period in proportion to the period, half in each quincena. For a `MENSUAL_ANTICIPO` file the advance (`Q1`) carries no bonus and the bonus is paid whole in the month's settlement (`MES`), as BR-TAX-022 reads (BR-PRL-021). |
| Source | Prototype `btPayroll` L4653 (`bonus = round(25000 × factor)`), text L4702; revised by T-PRL P2 (2026-12-14): R-44, review `docs/reviews/2026-12-13-prototype-v270.md` §3B (V270 pays the Q250 whole in the settlement) |
| Status | Draft |
| Enforced by | UC-PRL-010, UC-PRL-017 (designed, slices 20c and 20d; the `MENSUAL_ANTICIPO` settlement, T-PRL P2, built 2026-12-14) |
| Related / Conflicts | BR-TAX-022. Proportional payment for partial months or part-time work is pending (Decreto 78-89). BR-TAX-022 and this rule are two Draft rules that disagree (half in each quincena, or whole with the salary; review §3B): T-PRL P2 settles them for the new frequency only, the `QUINCENAL` half per quincena and the `MENSUAL` whole as built |
| Last reviewed | 2026-12-14 (T-PRL P2); 2026-11-09 |

### BR-PRL-004: Pay periods
| Field | Value |
|---|---|
| Statement | Payroll runs per quincena (days 1-15 and 16 to month end, each at half of the monthly base and bonus) or for the whole month at the full amounts. |
| Source | Prototype `btHalfDay` L4634, `btInHalf` L4635, `btPayroll` L4653. Law: Código de Trabajo art. 92, pay period at most a fortnight for manual workers and a month for intellectual and domestic workers (Mintrab edition Oct 2024, per researcher) |
| Status | Draft |
| Enforced by | UC-PRL-010 (the periods of a frequency), UC-PRL-017 (designed, slices 20c and 20d) |
| Related / Conflicts | Whether security guards are manual workers for this purpose is a question for the labour lawyer |
| Last reviewed | 2026-11-09 |

### BR-PRL-005: Absence deduction
| Field | Value |
|---|---|
| Statement | The absence deduction is the monthly salary divided by 30 times the days of absence in the period. |
| Source | Prototype `btPayroll` L4653 (`absDed`), absences from a hard-coded list (`BT_ABSENCES` L4608). No statutory divisor was found in the law. Answered on the Decisiones page: b-18 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-18 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-024, BR-PRL-025); UC-PRL-056, UC-PRL-058 (the days of an approved document are valued by it, BR-PRL-047; T-PRL P3, built 2026-12-15) |
| Related / Conflicts | Divisor 30 is a prototype constant, not law. BR-PRL-014. BR-PRL-047 (R-37: the staff documents' days, valued at salary ÷ 30 × days) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-006: Overtime premium
| Field | Value |
|---|---|
| Statement | Overtime is paid at least 50 % more than the ordinary wage (1.5 times), with the minimum wage as floor, and is shown separately in the salary book. |
| Source | Prototype `btPayroll` L4653 (`hour × 1.5 × overtime hours`, where hour = salary / 30 / 8 and the hours are hard-coded). Law: Código de Trabajo arts. 121 (re-read 2026-11-09) and 123 (Mintrab edition Oct 2024, VERIFIED) |
| Status | Draft |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-024, BR-PRL-025; the rate from `legal_parameter` `RECARGO_EXTRA_BP`) |
| Related / Conflicts | BR-PRL-010 (conflict #10, decided by the user 2026-12-02, b-01 b: ASTRA's guards fall under art. 124(c), so this premium applies to a guard only for the time past 12 hours a day). Art. 124(c) exempts "puestos de vigilancia" from the shift limits, capped at 12 hours |
| Last reviewed | 2026-11-09 |

### BR-PRL-007: Double-time hours in the prototype
| Field | Value |
|---|---|
| Statement | Hours recorded as double are paid at twice the hourly rate. |
| Source | Prototype `btPayroll` L4653 (`hour × 2 × double hours`), labelled "especial configurable" L4716; hours hard-coded per employee. Answered on the Decisiones page: b-03 b; conflict #11 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-03 b; conflict #11 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-024; the rate from `legal_parameter` `RECARGO_DOBLE_BP`) |
| Related / Conflicts | BR-PRL-008 (conflict #11) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-008: Rest days and holidays (law)
| Field | Value |
|---|---|
| Statement | A worker has a paid weekly rest day and the paid holidays of art. 127; when they work on a holiday or rest day they are paid that day and, in addition, the time worked as overtime, and monthly or fortnightly salaries already include the unworked rest days and holidays. |
| Source | Prototype: not implemented (text only L4702). Law: Código de Trabajo arts. 126-129 (Mintrab edition Oct 2024, VERIFIED per researcher; art. 128 heading re-read) |
| Status | Draft |
| Enforced by | UC-PRL-011 (a row's holiday from `tax.api.LegalCalendar`, slice 20c), UC-PRL-017 (designed, slice 20d) |
| Related / Conflicts | BR-PRL-007 (conflict #11, decided by the user 2026-12-02, b-03 b: hours worked on a holiday or rest day are paid at twice the hourly rate, BR-PRL-007). Work of continuous nature may need Inspección General de Trabajo authorisation: pending |
| Last reviewed | 2026-11-09 |

### BR-PRL-009: Working-day limits (law)
| Field | Value |
|---|---|
| Statement | The ordinary day is 8 hours (48 a week) for day work, 6 hours (36) for night work and 7 hours (42) for mixed work, and ordinary plus extraordinary hours may not exceed 12 in a day. |
| Source | Prototype: text only (L4702); the daily caps are not applied. Law: Código de Trabajo arts. 116-117 and 122 (Mintrab edition Oct 2024, VERIFIED per researcher) |
| Status | Draft |
| Enforced by | UC-PRL-017 (designed, slice 20d: the 12 hours a day of `JORNADA_MAX_DIA_MILESIMAS`) |
| Related / Conflicts | Sources disagree on the weekly day-work limit (44 hours in the Constitution art. 102 g, 45 in the Código art. 116, both paid as 48). A mixed day with four or more night hours counts as night work. BR-PRL-010 |
| Last reviewed | 2026-11-09 |

### BR-PRL-010: Guard shifts in the prototype
| Field | Value |
|---|---|
| Statement | Each scheduled guard shift counts as 12 hours and is paid from the monthly salary; extra pay arises only from hours recorded as overtime or double time. |
| Source | Prototype `btEvents` L4646 (12 hours per shift, shifts 06:00-18:00 and 18:00-06:00), `btPayroll` L4653; night shifts are only detected by the name starting with "18" and carry no differential. Answered on the Decisiones page: b-01 b; conflict #10 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-01 b; conflict #10 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-024) |
| Related / Conflicts | BR-PRL-006 and BR-PRL-009 (conflict #10, decided by the user 2026-12-02, b-01 b: art. 124(c) applies to ASTRA's guards, so a 12-hour shift is paid from the monthly salary and only the time past 12 hours a day is overtime; this rule wins). BR-PRL-012 (relief hours: c-12 b pays them as overtime; whether every relief hour or only the excess past 12 hours is asked when payroll is designed, review 4i). Conflict 2 of the 20-21 list (decided under the user's standing decision of 2026-12-11, `README.md`): this rule stands for scheduled shifts; relief hours follow c-122 b (user, 2026-12-07) through BR-PRL-012 as revised and BR-PRL-024; this statement is not edited |
| Last reviewed | 2026-12-11 (slice 20 text); 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-011: Vacations
| Field | Value |
|---|---|
| Statement | A worker has 15 working days of paid vacation after each year of continuous service with at least 150 days worked, set by the employer within 60 days of the anniversary, and not payable in cash except on termination. |
| Source | Prototype: text only (L4702), no accrual. Law: Código de Trabajo arts. 130-134 (Mintrab edition Oct 2024, VERIFIED per researcher). Answered on the Decisiones page: b-22 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-22 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-005 (the vacation balance, slice 20a), UC-PRL-014 (vacation days as novedades, slice 20c), UC-PRL-017 (designed, slice 20d), UC-PRL-036 (the finiquito's pending vacation, V338 HR-5, 2026-12-19) |
| Related / Conflicts | BR-PRL-013. **Open conflict #40** (`README.md`; V270 round 4, 2026-12-13): the user chose V270's behaviour, built provisional, this text unchanged until the labour reviewer answers. The finiquito (BR-PRL-082, V338 HR-5, 2026-12-19) values the pending vacation by the day: days carried + annual days x the fraction of the current anniversary year - days used, at the vacation base / 30 per day. |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-012: Relief hours
| Field | Value |
|---|---|
| Statement | The hours covered by a relief guard (RELEVO) are recognised and paid to the guard who covered the post, at the ordinary hourly rate while the guard's day stays within 12 hours and at 1.5 times past them (c-122 b, BR-PRL-024). |
| Source | Prototype UI text L4712 says they are recognised, but `btEmpStats` L4652 records 12 hours per relief and `btPayroll` L4653 never pays them. Answered by the user on 2026-12-07: c-122 b |
| Status | Draft |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-024, c-122 b) |
| Related / Conflicts | The text and the code disagree; ASTRA decides. BR-PRL-006, BR-PRL-010. Revised with slice 20 (2026-12-11): relief hours are paid per c-122 b, BR-PRL-024 |
| Last reviewed | 2026-12-11 (slice 20 text); 2026-11-09 |

### BR-PRL-013: Severance
| Field | Value |
|---|---|
| Statement | On dismissal without just cause the worker receives one month of salary per year of service, proportional for fractions, computed on the average salary of the last six months, with the proportional aguinaldo and Bono 14 included in the base. |
| Source | Prototype: only the V41 account 231010203 exists. Law: Código de Trabajo art. 82 (Mintrab edition Oct 2024, VERIFIED per researcher); Decreto 76-78 art. 9; Decreto 42-92 art. 4 (Mintrab, VERIFIED). Answered on the Decisiones page: b-23 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-23 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (the severance provision of BR-PRL-029, 9.72 % = (1 + 1/6) / 12; designed, slice 20d). The settlement at termination is UC-PRL-036 (V338 HR-5, 2026-12-19, the 20-21 list's decision 9 fulfilled, provisional on open conflict #41; BR-PRL-082) |
| Related / Conflicts | BR-TAX-020, BR-TAX-021, BR-PRL-011. **Open conflict #41** (`README.md`; the T-PRL list's D-2, 2026-12-14): the user chose V270's severance paid from the benefit account at any time, built provisional, this text unchanged until the labour reviewer answers. The finiquito (BR-PRL-082, V338 HR-5, 2026-12-19) computes this formula as stated and nets the severance already paid in cash (the `PAGADA` applications of BR-PRL-050) and outside the system; the net may be negative and is flagged for the labour reviewer. |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-014: Wage deductions
| Field | Value |
|---|---|
| Statement | Payroll never deducts fines from wages, and employer-worker debts are recovered in at least five pay periods unless the worker pays faster. |
| Source | Prototype: an unexplained "other" deduction per employee and period (L4653). Law: Código de Trabajo arts. 60 (e) and 99 (Mintrab edition Oct 2024, VERIFIED per researcher) |
| Status | Draft |
| Enforced by | UC-PRL-017 (no deduction but those of BR-PRL-026); UC-SAL-048, which enforced it through BR-PRL-034, was Retired by V270 slice A3 (2026-12-15) |
| Related / Conflicts | Decreto 52-2010 gives no authority to deduct uniforms or equipment; the security-agency regulation (AG 417-2013) could not be read. BR-PRL-005. Slice 20f enforced it through BR-PRL-034 (R-19 a: at least five periods; V231's instalments not taken), Superseded and removed by V270 slice A3; the statement is unchanged. V270 (R-33, 2026-12-13, reversing R-19 a; the user's decision, provisional): the store-credit matrix (BR-CLI-019: 1 to 120 monthly instalments, Abarrotes whole the next month) is the V270 build's way to recover an associate's store credit, so it does not follow this Statement's "at least five pay periods" until the labour reviewer answers (`docs/decisions/pending.md`, item "BR-PRL rules marked pendiente", which stays open). This rule's Statement stays as it is; both rules are Draft and the user decided, so there is no Open-conflicts row. BR-PRL-046 (T-PRL P3: a loan's instalment lies between a 24th and a fifth of the principal, so a loan is recovered in at least five months) |
| Last reviewed | 2026-12-15 (V270 slice A3: Enforced by, Related); 2026-12-14 (V270 slice A1 designed: Related); 2026-12-11 (slice 20 text); 2026-11-09 |

### BR-PRL-015: Salary book and reports
| Field | Value |
|---|---|
| Statement | An employer with ten or more permanent workers keeps a salary book authorised by the Ministry of Labour, and one with three to nine workers keeps IGSS-model payrolls; wages and benefits of the prior year are reported to the Ministry within the first two months of each year. |
| Source | Prototype: text only (L4702). Law: Código de Trabajo arts. 102 and 61 (a) (Mintrab edition Oct 2024, VERIFIED per researcher); Acuerdo Ministerial 124-2019 arts. 1-4, electronic authorisation with one folio per worker (Mintrab, OCR). Answered on the Decisiones page: b-24 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-PRL-033 (designed, slice 20g); UC-PRL-066 (T-PRL P4, built 2026-12-15) |
| Related / Conflicts | BR-REP-001. Folio numbering and the contract-registration deadline are pending. T-PRL P4 (N-44, built 2026-12-15): the book is also printed as one yearly page per employee (UC-PRL-033), and payroll's own audit events are read as the event log (UC-PRL-066); the Statement is unchanged |
| Last reviewed | 2026-12-15 (T-PRL P4: the yearly page and the event log); 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-09 |

### BR-PRL-016: ISR and exemptions in payroll
| Field | Value |
|---|---|
| Statement | Payroll applies the ISR withholding of BR-TAX-012, treats aguinaldo and Bono 14 as exempt up to 100 % of the monthly ordinary salary, and gives the worker the withholding certificate. |
| Source | Prototype: not implemented (no salary ISR). Law: LAT arts. 70 and 78 (SAT, VERIFIED). Answered on the Decisiones page: b-25 a (2026-12-02) |
| Status | Draft |
| Enforced by | UC-PRL-035, UC-PRL-044 (designed, slice 20g; BR-PRL-028); UC-PRL-017 (built, slice 20h: the benefit runs' excess feeds BR-PRL-028, none is withheld in the run itself) |
| Related / Conflicts | BR-TAX-012 (the mechanism, for the accountant), BR-TAX-020, BR-TAX-021 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-09 |

### BR-PRL-017: Minimum wage check
| Field | Value |
|---|---|
| Statement | Payroll rejects a salary below the minimum wage of BR-TAX-023 for the worker's activity and work centre. |
| Source | Prototype: no check exists. Law: Acuerdo Gubernativo 256-2025 art. 8 (Mintrab, OCR) |
| Status | Draft |
| Enforced by | UC-PRL-003 (E6), UC-PRL-006 (E6), UC-PRL-007 (E4) (slice 20a; through BR-PRL-020); UC-PRL-051 (E6), UC-PRL-053 (E7) (T-PRL P3, through BR-PRL-020, built 2026-12-15); UC-PRL-100 (E6), UC-PRL-104 (E6) (V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-TAX-023 |
| Last reviewed | 2026-11-09 |

### BR-PRL-018: Employer shares are never charged to the worker
| Field | Value |
|---|---|
| Statement | The employer's share of IGSS, and the IRTRA and INTECAP contributions, are never deducted from the worker, and an agreement to the contrary is void. |
| Source | Prototype: not implemented. Law: Acuerdo 1421 art. 6 (igssgt.org, OCR); Decreto 1528 art. 12 as reformed (IRTRA via web.archive.org, VERIFIED); INTECAP regulation art. 5 (PARTIAL). Answered on the Decisiones page: b-11 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-11 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | UC-PRL-017 (designed, slice 20d: BR-PRL-027, the employer's shares never on the worker) |
| Related / Conflicts | BR-TAX-017, BR-TAX-018, BR-TAX-019 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-019: The labour file
| Field | Value |
|---|---|
| Statement | Each employee partner has at most one labour file, with a scheme (`TURNOS` for a guard, `SALARIO_FIJO`), a frequency (`QUINCENAL`, `MENSUAL` or, for the scheme `SALARIO_FIJO` only, `MENSUAL_ANTICIPO`: BR-PRL-021), a work centre and activity, and an `employeeCode` unique in the company; a file is never deleted, turns `BAJA` with its termination date and reason, and no run of a period starting after that date takes the employee; files and salaries are read only with `payroll.read`. T-PRL P4 (N-44; built 2026-12-15): the file also holds, all optional, an address (up to 200 characters), a phone (up to 30), a department and a section (texts of up to 80, not dimensions), a licence number (up to 30), a birth date (an ISO date from 1900-01-01 and before the hire date), a gender (a text of up to 20) and a nationality (a text of up to 60); they are read with `payroll.read` like the rest of the file, changed with `payroll.employee`, and the partners' `employee` is untouched. V338 (PRL-0 of T-PRL-HR, 2026-12-19; V338:Q6): the file also holds the contract permissions, the ISR method, the given names and surnames and the licence status of BR-PRL-070, read with `payroll.read` and changed with `payroll.employee` until HR-3 retires the direct change. |
| Source | 20-21 list (2026-12-11), c-121 b, §5f (employees are partners, 14b stage 4); V231 "Expedientes" (`btPeoplePanel` L12685, a demo that saves nothing) |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-003 (E3, E4), UC-PRL-004, UC-PRL-005, UC-PRL-006 (E3), UC-PRL-009 (E3, E4) (slice 20a; UC-PRL-009 is retired by V338 HR-1 stage 3: a `BAJA` file is reached only through an authorised Baja, UC-PRL-101 and UC-PRL-022, and the database's `payroll_employee_guard` (`V20261219060500__prl_baja_by_movement`) refuses any other way); UC-PRL-019 (T-PRL P1, built 2026-12-14); UC-PRL-051 (E3), UC-PRL-053 (E6), UC-PRL-056 (E3) (T-PRL P3, built 2026-12-15); UC-PRL-003, UC-PRL-005, UC-PRL-006 (the extra fields, T-PRL P4, built 2026-12-15); UC-PRL-003, UC-PRL-004, UC-PRL-005, UC-PRL-006 (the V338 fields, PRL-0, 2026-12-19); UC-PRL-112 (E3), UC-PRL-117 (E6) (HR-3 stage A, 2026-12-19); UC-PRL-100 (E3, E4), UC-PRL-101 (E3), UC-PRL-104, UC-PRL-105 (V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-PRL-070 (the V338 fields), BR-SUP-023 (the employee record), BR-PRL-004, BR-PRL-020, BR-PRL-034 (the code a `SOCIO`'s `employeeCode` matched for slice 20f's deduction; Superseded, removed by V270 slice A3: no payroll matching of the code remains). A guard (`TURNOS`) is `QUINCENAL` by default (b-20 a), not forced. A re-hire after a `BAJA` is not designed (a file is reopened by no use case yet). Revised 2026-12-19 (V338 HR-3 stage A; BR-PRL-077): a file changes through a request in one of five scopes (UC-PRL-112, UC-PRL-117); `employeeCode` no longer changes once the web stage moves the screens; until then UC-PRL-006's direct change stays. Revised 2026-12-19 (V338 HR-1; BR-PRL-071, BR-PRL-072): the file takes the statuses `ALTA_REGISTRADA` (an Alta registered and not yet authorised) and `ALTA_RETIRADA` (a withdrawn Alta, which frees its CUI and IGSS number); it enters by an authorised Alta (created `ALTA_REGISTRADA` with the movement, `ACTIVO` with the run's approval) or by the initial load (UC-PRL-003) and ends by an authorised Baja (UC-PRL-009 is retired in stage 3); a re-hire after a withdrawn Alta is accepted, one after a `BAJA` is refused (`PRL_HIRE_IDENTITY_TAKEN`; a backlog item) |
| Last reviewed | 2026-12-19 (V338 HR-1: the statuses `ALTA_REGISTRADA` and `ALTA_RETIRADA`); 2026-12-19 (V338 PRL-0: the contract and identity fields; see BR-PRL-070); 2026-12-15 (T-PRL P4: the extra fields; V270 slice A3: Related); 2026-12-14 (T-PRL P2: the frequency `MENSUAL_ANTICIPO`); 2026-12-11 |

### BR-PRL-020: Salaries are dated and never below the minimum wage
| Field | Value |
|---|---|
| Statement | A labour file's monthly salary is a dated row (`validFrom`, the amount, a reason), never changed in place, written when the file opens (UC-PRL-003) and afterwards only by an approved `SUELDO` pay change (BR-PRL-042; no direct request writes one); the salary in force on a date is the row with the latest `validFrom` on or before it; a salary below the minimum wage of the file's work centre and activity in force on its `validFrom` is refused, and so is a change of work centre or activity that leaves the salary in force below the new minimum; a run flags each employee whose salary or file changed since the last approved run. From T-PRL-RUN RUN-1 (2026-12-19) a salary row is also written by a released held case with the outcome `SUELDO_ANTERIOR` (BR-PRL-052), kind `CASO`, dated the change's effective date; its authority is the case's `PAYROLL_HELD_CASE` round (BR-APR-001). |
| Source | 20-21 list (2026-12-11); BR-PRL-017; BR-TAX-023 |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-003 (E6), UC-PRL-006 (E6), UC-PRL-007 (E4) (slice 20a; UC-PRL-007 is retired by T-PRL P3, its endpoint removed with the code stage); UC-PRL-019 (the flag, designed, slice 20d); UC-PRL-051 (E6), UC-PRL-053 (E7) (T-PRL P3: the proposal and the approval check the minimum; built 2026-12-15); UC-PRL-112, UC-PRL-117 (a work centre or activity change, HR-3 stage A, 2026-12-19); UC-PRL-112 (E8), UC-PRL-113 (E5), UC-PRL-117 (E9) (V338 HR-3 stage A: a request to change the work centre or activity checks the minimum when sent and when authorised); UC-PRL-100 (E6), UC-PRL-104 (E6) (V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-PRL-017 (enforced through this rule), BR-PRL-038 (the minimum read from `legal_parameter`; a missing row refuses), BR-PRL-042 (the change that writes a salary row). The minimum for a guard posted at a client's site follows the file's own work centre (labour point, pendiente). Revised 2026-12-19 (V338 HR-1; BR-PRL-072): the first salary row is also written by an Alta (the `INGRESO` row of an `ALTA_REGISTRADA` file, UC-PRL-100), and corrected with the movement while the file is `ALTA_REGISTRADA` (UC-PRL-104) |
| Last reviewed | 2026-12-19 (V338 HR-1: an Alta writes the first row); 2026-12-14 (T-PRL P3: the row is written by its approved change); 2026-12-11 |

### BR-PRL-021: Pay periods
| Field | Value |
|---|---|
| Statement | A `QUINCENAL` file is paid in the periods `Q1` (days 1 to 15) and `Q2` (16 to the month's end), each at half of the monthly salary and bonus, and a `MENSUAL` file in the period `MES`; a period is one per company, kind and month, opened by human resources when first needed (UC-PRL-047; opening one that exists answers it), and its dates never change. A `MENSUAL_ANTICIPO` file (`SALARIO_FIJO` only; a guard keeps `QUINCENAL` or `MENSUAL`) is advanced in `Q1`, by a run of kind `ANTICIPO` with one line for each file active on the 15th (a file hired after the 15th gets none), of ⌊the monthly salary in force on the 15th ÷ 2⌋ cents with no deduction, bonus, provision or contribution; the month's settlement, an `ORDINARIA` run on `MES`, pays the whole month (salary, bonus, IGSS, ISR and provisions on the whole month) less the advance actually paid, which is a deduction of the settlement (`ANTICIPO_APLICADO`, BR-PRL-026). The settlement is prepared only once the month's advance is `PAGADA` (`PRL_ADVANCE_UNPAID`); a month with no live advance (none prepared, or every one voided or discarded) settles whole; an advance's payment is not voided while a live settlement nets it (`PRL_ADVANCE_SETTLED`). An `ANTICIPO` run needs no `VALIDADO` period, since it reads no novelty. **Revised by T-PRL-RUN RUN-2 (2026-12-19; V338:Q13, provisional): the `ANTICIPO` line of a file is not always half the salary: it comes from the cut's rule for the file, the cut's general rate by default (BR-PRL-054), rounded half up to the cent, never above what the file has earned to the month's end; the file with no advance has no line, and an advance may come to no line at all (a zero cut, BR-PRL-054).** |
| Source | 20-21 list (2026-12-11); BR-PRL-003, BR-PRL-004; V231 `btHalfDay`, `btInHalf`; revised by T-PRL P2 (2026-12-14): R-44 and N-36 (user, 2026-12-13: V270's "Mensual con anticipo quincenal" as a frequency for `SALARIO_FIJO` files only, guards as built), `docs/decisions/lists/v270/T-PRL.md`, P2 |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-010, UC-PRL-047, the check `payroll_period_dates_ck` and the guard of `payroll_period` (V20261211170500) (slice 20c); UC-PRL-017 (the `ANTICIPO` and the settlement), UC-PRL-047 (`Q1` and `MES` for the frequency), UC-PRL-003 and UC-PRL-006 (the frequency), UC-PRL-026, UC-PRL-029 and UC-PRL-050 (the advance's payment, its void and the batches), UC-PRL-019 (the preview), UC-PRL-049 (the close) (T-PRL P2, built 2026-12-14); UC-PRL-081 (the cut's advance, T-PRL-RUN RUN-2); UC-PRL-084 (the ledger, T-PRL-RUN RUN-2) |
| Related / Conflicts | BR-PRL-003, BR-PRL-004, BR-PRL-026, BR-PRL-037, BR-PRL-041, BR-TAX-022 (the bonus of the new frequency, BR-PRL-003) |
| Last reviewed | 2026-12-14 (T-PRL P2: the advance and the settlement); 2026-12-11 (slice 20c built: "opened when first needed"); 2026-12-11 |

### BR-PRL-022: Attendance
| Field | Value |
|---|---|
| Statement | A period's attendance comes from the attendance app's file, read in the browser and sent as rows (at most 2 500 a request, slice 20c: under the platform's 1 MB body limit; a larger file is imported in parts, each attaching its rows), each naming a known employee with a `TURNOS` labour file in force on its date (hired on or before it and not terminated before it) and a contract `PUESTO` line in force on its date; a `TURNO` row's post is the guard's assigned post that day and a `RELEVO` may be any post; there is one row per employee, day, post and kind, and an import attaches rows, never replaces them; a row's holiday flag comes from `tax.api.LegalCalendar`, never typed, and its rest-day flag from the file; a correction carries a reason. A guard's posts follow one another without overlap, none before the hire; while one is open the file stays `TURNOS`, and the termination ends it first (slice 20b). A row is of a period of the file's frequency, and a terminated file still takes rows dated up to its termination (slice 20c). |
| Source | 20-21 list (2026-12-11), d-06 a (provisional: the app exports a file each quincena; its real layout is unknown); V231 "Asistencia integrada" (`btAttendancePanel` L12671, three simulated apps, not ported) |
| Status | Draft (provisional on d-06; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-008 (E4, slice 20b), UC-PRL-006 (E2: the hire date and the scheme, slice 20b), UC-PRL-009 (the open post ended), the guards of `payroll_post_assignment` and `payroll_employee` (V20261211170400), UC-PRL-011 (E4), UC-PRL-012, UC-PRL-013 (E4), the guards of `attendance_import` and `attendance_row` (V20261211170500) (slice 20c) |
| Related / Conflicts | BR-PRL-008 (the holidays), BR-PRL-023, BR-BIL-001 (the verified hours billing reads) |
| Last reviewed | 2026-12-11 (slice 20c built: the frequency and the terminated file, Statement, Enforced by); 2026-12-11 (slice 20b built: the posts' bars on the file, Statement, Enforced by); 2026-12-11 |

### BR-PRL-023: Novedades and their validation
| Field | Value |
|---|---|
| Statement | A period's attendance and novedades are validated by a holder of `payroll.validate` who imported, corrected and recorded none of them; a `VALIDADO` period is frozen and its attendance is the verified hours payroll pays and billing bills; a validated period reopens only with a reason, and not while a live run of the period is past `BORRADOR` or a live pre-invoice uses its hours. A day's hours are verified when a `VALIDADO` period covers it and no period that is not validated and holds attendance rows covers it too (`payroll.api.VerifiedHours`, slice 20c). |
| Source | 20-21 list (2026-12-11), c-123 a (user, 2026-12-07: one attendance record; three people per run); V231 plan "Nómina" (`PLANS27` L14828: "Jefatura valida") |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-010, UC-PRL-012, UC-PRL-013 (E3), UC-PRL-014 (E3), UC-PRL-015 (E3, E4), UC-PRL-016 (E3, E4), UC-PRL-058 (E5: no staff document is approved for a validated period, T-PRL P3, built 2026-12-15), UC-PRL-015 (the documents' days shown, T-PRL P3), the guards of `payroll_period`, `attendance_row` and `payroll_novelty` with `payroll_period_writable` (V20261211170500), `payroll.api.VerifiedHours` (slice 20c); UC-BIL-004 (designed, slice 21a); UC-BIL-008, UC-BIL-010, UC-BIL-012 (designed, slice 21) |
| Related / Conflicts | BR-APR-002 (Confirmed: the validator bar adds to it, not a conflict), BR-PRL-030, BR-BIL-001, BR-BIL-008, BR-PRL-047 (the approved staff documents' days are shown to the period's validator, UC-PRL-015) |
| Last reviewed | 2026-12-11 (slice 20c built: the verified day, Statement, Enforced by); 2026-12-11 |

### BR-PRL-024: A guard's pay
| Field | Value |
|---|---|
| Statement | A `TURNOS` file's monthly salary pays every scheduled `TURNO` of up to 12 hours a day; the hours of a day past 12 are paid at 1.5 times; a `RELEVO` is paid at the ordinary hourly rate while the day stays within 12 hours and at 1.5 times past them; any hour worked on a holiday or rest day is paid at 2 times; an `AUSENCIA` deducts salary / 30 per day. |
| Source | 20-21 list (2026-12-11); BR-PRL-010 (b-01 b), BR-PRL-006, BR-PRL-007 (b-03 b), BR-PRL-005 (b-18 a), c-122 b |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-017 (designed, slice 20d) |
| Related / Conflicts | Conflict 2 of the 20-21 list (BR-PRL-010), decided under the user's standing decision of 2026-12-11 |
| Last reviewed | 2026-12-11 |

### BR-PRL-025: A fixed salary, the hourly rate and rounding
| Field | Value |
|---|---|
| Statement | A `SALARIO_FIJO` file is paid the period's share of its salary less absences (BR-PRL-005), plus overtime at 1.5 times and double hours at 2 times from its novedades; the hourly rate is the monthly salary / the company's `hourDivisor` (240 by default); each concept of each employee is rounded half up to the cent once, and hours are thousandths. |
| Source | 20-21 list (2026-12-11); V231 `btPayroll` L12658 (hour = salary / 30 / 8) |
| Status | Draft (the labour reviewer: pendiente; the divisor 240 for 12-hour guards is a labour point) |
| Enforced by | UC-PRL-001, UC-PRL-041 (the divisor, slice 20a); UC-PRL-017 (designed, slice 20d) |
| Related / Conflicts | BR-PRL-005, BR-PRL-006, BR-PRL-007 |
| Last reviewed | 2026-12-11 |

### BR-PRL-026: The run's net
| Field | Value |
|---|---|
| Statement | An employee's net is the earnings less IGSS laboral, ISR, the advance netted, the loan's instalment and the association fee (BR-PRL-046, T-PRL P3: both join the deductions of the run that closes the month); the advance netted (`ANTICIPO_APLICADO`, BR-PRL-021) is a deduction of the month's settlement, so the net equals gross less deductions, and neither the gross, the IGSS and ISR bases nor the salary book change by it; a net that would be negative (the loan's instalment and the fee included) is refused, naming the employees (`PRL_NET_NEGATIVE`), and nothing is written; no other deduction exists (slice 20f's store deductions were removed by V270 slice A3); the incentive bonus is paid whole with the salary (with the settlement, for a `MENSUAL_ANTICIPO` file), in proportion to the days employed in a partial period. **Revised by T-PRL-RUN RUN-2 (2026-12-19; V338:Q13, provisional): the advance a settlement nets from a `MENSUAL_ANTICIPO` file is the least of what is owed (the month's paid advance and the balance carried from the earlier months, BR-PRL-056), what the file has earned in the month (BR-PRL-054's earned amount to the month's end) and the pay available (the earnings less the IGSS, the ISR, the loan's instalment and the fee); what is not netted stays carried, and no longer refuses the settlement. Only what the file owes besides the advance can leave its net below 0 (`PRL_NET_NEGATIVE`). With a loan or fee override the pay available must still cover the advance (V338 L35258): not built (the overrides are RUN-4).** |
| Source | 20-21 list (2026-12-11); BR-PRL-014 (no fines; V231's "other" deduction dropped); BR-TAX-022; revised by T-PRL P2 (2026-12-14): R-44 (the advance netted), the negative net refused (`docs/decisions/lists/v270/T-PRL.md`, P2); revised by T-PRL P3 (2026-12-14): R-43 (the loan's instalment and the association fee, both provisional), `docs/decisions/lists/v270/T-PRL.md`, P3 |
| Status | Draft (the labour reviewer: pendiente; the bonus for a partial period and the net never below 0 are labour points) |
| Enforced by | UC-PRL-017 (E10), UC-PRL-019 (designed, slice 20d; the advance netted and the negative net, T-PRL P2, built 2026-12-14); UC-PRL-017 (the loan and the fee, T-PRL P3, built 2026-12-15); UC-PRL-084 (the carried balance, T-PRL-RUN RUN-2); UC-PRL-020 (the settlement's netting, T-PRL-RUN RUN-2) |
| Related / Conflicts | BR-PRL-014, BR-TAX-022, BR-PRL-021, BR-PRL-041, BR-PRL-046 |
| Last reviewed | 2026-12-15 (V270 slice A3: the store deductions removed from the Statement); 2026-12-14 (T-PRL P3: the loan and the fee); 2026-12-14 (T-PRL P2); 2026-12-11 |

### BR-PRL-027: Contributions
| Field | Value |
|---|---|
| Statement | IGSS laboral is the `IGSS_LABORAL_BP` rate of the base of BR-PRL-002 (salary less absences plus overtime and double pay, the bonus excluded), which also holds the relief pay at the ordinary rate and the vacation pay; one base serves the worker's share, the employer's IGSS (`IGSS_PATRONAL_BP`), INTECAP (`INTECAP_BP`) and IRTRA (`IRTRA_BP`), the last three never charged to the worker; aguinaldo and Bono 14 are outside it; each rate is the `legal_parameter` row in force on the period's end date. |
| Source | 20-21 list (2026-12-11); BR-PRL-001, BR-PRL-002 (b-02 b), BR-TAX-002, BR-TAX-017, BR-TAX-018, BR-TAX-019 |
| Status | Draft (the labour reviewer: pendiente; Bono 14 outside the base is provisional per BR-TAX-021, the IGSS minimum base is not applied, INTECAP's 1 % unrevised) |
| Enforced by | UC-PRL-017 (designed, slice 20d) |
| Related / Conflicts | Conflict 2b of the 20-21 list (BR-PRL-002), decided under the user's standing decision of 2026-12-11; BR-PRL-018; BR-PRL-044 (T-PRL P3: commissions and the extra bonus are always in the base), BR-PRL-045 (the opt-in adds the incentive bonus and the productivity incentive); the statement is not edited (conflict #39) |
| Last reviewed | 2026-12-11 |

### BR-PRL-028: ISR on salaries
| Field | Value |
|---|---|
| Statement | The run that closes a month (`Q2` or `MES`) withholds ISR: the year's projected taxable income (the taxable pay so far this year, plus the monthly ordinary salary times the months left with this one, plus the aguinaldo and Bono 14 above their exemption) less the single deduction and the worker's IGSS paid and projected, taxed by BR-TAX-012's bands, and the tax less what was withheld so far spread over the months left, never below 0; the incentive bonus is outside the income; from T-PRL P3 the commission and the extra bonus are taxable income (provisional on a-72) and the productivity incentive is outside it, like the incentive bonus. |
| Source | 20-21 list (2026-12-11), a-72 a (provisional: BBA computes the ISR on salaries); BR-TAX-012, BR-PRL-016; revised by T-PRL P3 (2026-12-14): the concepts' ISR, taken provisionally in `docs/decisions/lists/v270/T-PRL.md`, P3 ("Taken provisionally") |
| Status | Draft (provisional on a-72; the accountant's flag) |
| Enforced by | UC-PRL-017, UC-PRL-035 (designed, slices 20d and 20g); UC-PRL-017 (the concepts, T-PRL P3, built 2026-12-15) |
| Related / Conflicts | BR-TAX-012, BR-PRL-016, BR-PRL-036, BR-PRL-043 |
| Last reviewed | 2026-12-14 (T-PRL P3: the concepts); 2026-12-11 |

### BR-PRL-029: Provisions
| Field | Value |
|---|---|
| Statement | Each run provisions, for each employee and rounded half up to the cent from the exact value, aguinaldo and Bono 14 at the ordinary pay ÷ 12 each, vacation at the wage ÷ 24 and severance at the wage ÷ 12 plus the ordinary pay ÷ 72 (V270's exact fractions on two bases: a salary of Q5,000.00 provisions 416.67, 416.67, 486.11 and 208.33 for aguinaldo, Bono 14, severance and vacation), where the ordinary pay is `SALARIO` + `AUSENCIA` + `RELEVO_ORDINARIO` + `VACACION` (and, from slice P3, `COMISION` and `BONO_EXTRA`) and the wage is the ordinary pay + `HORAS_EXTRA` + `HORAS_DOBLES`; the vacation days taken are paid as salary but charged to the vacation provision. The four rates in basis points of `payroll_settings` are no longer read (their columns stay, unread); an `ANTICIPO` run provisions nothing, the settlement provisions the whole month. |
| Source | 20-21 list (2026-12-11), a-71 a (provisional: every benefit provisioned each run); BR-PRL-011, BR-PRL-013; revised by T-PRL P2 (2026-12-14): R-45 (user, 2026-12-13: V270's fractions on two bases, provisional), `docs/decisions/lists/v270/T-PRL.md`, P2 |
| Status | Draft (provisional on a-71; the accountant's flag) |
| Enforced by | UC-PRL-001, UC-PRL-041 (the rates, slice 20a; they leave the settings with T-PRL P2, built 2026-12-14); UC-PRL-017 (designed, slice 20d; the fractions, T-PRL P2, built 2026-12-14); UC-PRL-064 (the month's provisions report, T-PRL P4, built 2026-12-15) |
| Related / Conflicts | BR-PRL-011, BR-PRL-013, BR-PRL-031, BR-PRL-036, BR-PRL-048 (the accruals this rule posts are the account's, T-PRL P4) |
| Last reviewed | 2026-12-15 (T-PRL P4: the provisions report, UC-PRL-064); 2026-12-14 (T-PRL P2: the fractions); 2026-12-11 |

### BR-PRL-030: The run and its approval
| Field | Value |
|---|---|
| Statement | There is one live `ORDINARIA` run per period and frequency, and any number of `COMPLEMENTARIA` runs carrying adjustment lines with a reason; a run is prepared only on a `VALIDADO` period by a holder of `payroll.prepare` who is not its validator, and goes through a `PAYROLL` round of two steps (BR-APR-001): the preparer submits it (`EN_REVISION`), another holder of `payroll.review` validates it (`VALIDADA`), a third holding `payroll.approve` approves it (`APROBADA`); **there is no month-end close** (V338:Q5, R-39 and R-48 reversed): an approved run is paid by its payment lots (BR-PRL-051, BR-PRL-033) and ends `PAGADA` once no lot and no held case (BR-PRL-052) of it is pending, and a run whose total net is 0 ends `CERRADA` at its approval (BR-PRL-031); the period's validator is barred from both steps of the round (the novedades' validation of BR-PRL-023 stays for guards, c-123 a); a return carries a reason and sends the run to `BORRADOR`, by the reviewer from `EN_REVISION`, by the approver from `VALIDADA`, and by a holder of `payroll.approve` who is none of the run's makers (BR-PRL-053) from `APROBADA` while its first lot is unpaid, no held case is open or released and no earlier lot exists: the lot is dropped and nothing is posted; a returned run is recomputed and submitted again, or discarded. Only the run's preparer recomputes its draft, so no one rewrites what he will review or approve (built in 20d; the validator is barred as before). Every run kind takes the flow (`ORDINARIA`, `COMPLEMENTARIA`, `AGUINALDO`, `BONO14`, `ANTICIPO`). `EN_APROBACION` no longer exists. |
| Source | 20-21 list (2026-12-11), c-123 a, §5d; V231 plan "Nómina" (`PLANS27` L14828: RRHH prepara, Jefatura valida, Gerencia autoriza); revised by T-PRL P1 (2026-12-14): R-39 and R-48 (user, 2026-12-13, V270's flow: RRHH sends, CONTADOR reviews, FIN_GER approves, CONTADOR or ADMIN closes, V270 L33729), which reverse c-123 a for the run (the period's novedades validation stays for guards); `docs/decisions/lists/v270/T-PRL.md`, P1; revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5 (no month-end close; the close, R-39 and R-48's closer, and `payroll.close` retired), V338 `PayrollGT` L35859, L35911-35913, L35921, L35963-35967, L36009 (a return from an approved cut) |
| Status | Draft |
| Enforced by | UC-PRL-017 (the gate and the roster, V338 HR-2 stage 2a), UC-PRL-018, UC-PRL-020, UC-PRL-021, UC-PRL-022, UC-PRL-023, UC-PRL-024 (designed, slice 20d); UC-PRL-048 (T-PRL P1, the review), UC-PRL-049 (T-PRL P1, the close); UC-PRL-021, UC-PRL-022, UC-PRL-023 revised for the two-step round (T-PRL P1, built 2026-12-14); UC-PRL-019 (the four people and the return reason) (T-PRL P1, built 2026-12-14); UC-PRL-049 retired, UC-PRL-021, UC-PRL-022 and UC-PRL-023 revised, UC-PRL-074..080 (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-083 (the recall, T-PRL-RUN RUN-2) |
| Related / Conflicts | BR-APR-001 (`PAYROLL` {1, 2}: a round keeps the count it opened with, so a run approved in slice 20d's one-step round keeps its one), BR-APR-002 (Confirmed: the validator bar adds to it), BR-PRL-023, BR-PRL-040 (the closer and the payer). The register reverses c-123 a for the run in part: no conflict with a Confirmed rule (BR-APR-002 holds) BR-PRL-051 (the lots), BR-PRL-052 (held cases), BR-PRL-053 (the makers). V338 HR-2 (2026-12-20): BR-PRL-076 adds the "Control de personal" gate to the run's steps (stage 2; the control's own endpoints are built in stage 1). |
| Last reviewed | 2026-12-20 (V338 HR-2 stage 2a: an `ORDINARIA` or `ANTICIPO` run is prepared, recomputed, submitted, reviewed and approved only on a confirmed "Control de personal" whose roster is the one the run was computed on, BR-PRL-076); 2026-12-14 (T-PRL P1: the two-step flow); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1: no close) |

### BR-PRL-031: The run's entry
| Field | Value |
|---|---|
| Statement | Each payment lot (BR-PRL-051) posts, when Treasury pays it (UC-PRL-026), two entries of type `PL`, origin `PAYROLL`, both dated on the period's end (BR-JRN-018 moves them to the recording day when that month is closed), their lines grouped by account and dimensions with no partner and covering only the lot's employees: **NOM** (document `PAYROLL_PAYMENT`, the lot's payment): debits to `PAYROLL_SALARIES`, `PAYROLL_INCENTIVE_BONUS`, `PAYROLL_COMMISSIONS` and `PAYROLL_EMPLOYER_CONTRIBUTIONS`, credits to `IGSS_EMPLOYEE_PAYABLE`, `IGSS_EMPLOYER_PAYABLE` (employer IGSS with INTECAP), `IRTRA_PAYABLE`, `ISR_SALARIES_WITHHELD`, `EMPLOYEE_LOANS`, `ASSOCIATION_FEES_PAYABLE`, `PAYROLL_ADVANCES` for what a settlement nets, and **the net credited to the bank** instead of `SALARIES_PAYABLE` (V338:Q5; one bank line per movement, the transfer total and each cheque, V338:Q16 RUN-D1 a, so each bank movement is one book item, BR-TRE-011); **PROV** (document `PAYROLL_LOT`, the lot itself): the four provisions only, the expense roles debited and the four `PROVISION_*` roles credited (the employer's contributions stay in NOM). A guard's salary lines carry each contract's project in proportion to the verified hours there (largest remainder to the cent), an administrator's the file's dimensions; a role that names no account refuses the payment (`SALARIES_PAYABLE` is no longer resolved by a lot). A run whose total net is 0 (no lot payable) posts one `PL` at its approval, document `PAYROLL_RUN`, holding NOM's and PROV's lines together, and is `CERRADA`; a lot whose total is 0 (every remaining net 0 while a held case is open) is `PAGADO` at its creation and posts one `PL` of NOM's and PROV's lines on document `PAYROLL_LOT`, with no bank line and no payment, by whoever made the lot (taken provisionally: NOM's own document is a payment, which needs a bank and an amount above 0). A void of the payment reverses NOM and PROV (BR-PRL-033). A legacy `CERRADA` run (closed before RUN-1) keeps its one `PL` and is paid as built. A journal entry holds at most 500 lines (BR-JRN-001): a lot whose NOM or PROV would hold more is refused with `PRL_ENTRY_TOO_LARGE` (V338:Q16 RUN-D3 a: kept, the line count measured on the client's projects before RUN-5 stage 3), at the run's submission and at the lot's payment. T-PRL P2 (R-46): a settlement's NOM credits `PAYROLL_ADVANCES` with the advance netted (the sum of the run's `ANTICIPO_APLICADO` lines, on each employee's own dimensions); from slice P3 NOM also debits `PAYROLL_COMMISSIONS` and `PAYROLL_INCENTIVE_BONUS` (also for the extra bonus and the productivity incentive, BR-PRL-043) and credits `EMPLOYEE_LOANS` and `ASSOCIATION_FEES_PAYABLE`, each line on the file's own dimensions (BR-PRL-046); IRTRA stays on `IRTRA_PAYABLE` and INTECAP with the employer IGSS (BR-TAX-019 intact). An `ANTICIPO` run has no PL: its entry is its payment's EG (BR-PRL-033). Each pair of business line and cost centre nets to 0 in NOM before the net moves to the bank (BR-PRL-041). |
| Source | 20-21 list (2026-12-11), a-71 a (provisional), c-125 b; moved from the approval to the close by T-PRL P1 (R-39, 2026-12-14; same `Postings.post`, document and type); revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5 (NOM and PROV posted by the lot's payment, V338 L35338-35368, L35968, L36009), V338:Q16 RUN-D1 a and RUN-D3 a |
| Status | Draft (provisional on a-71) |
| Enforced by | UC-PRL-019 (the entry's preview), UC-PRL-049 (T-PRL P1: the close posts it; UC-PRL-022 posted it in slice 20d); UC-PRL-021 (E4: the cap at the submission) (T-PRL P1, built 2026-12-14); UC-PRL-049 (the advance credit and the per-dimension check), UC-PRL-017 and UC-PRL-019 (the preview by business line × cost centre) (T-PRL P2, built 2026-12-14); UC-PRL-049 and UC-PRL-019 (the P3 lines, built 2026-12-15); UC-PRL-026 (a lot's payment posts NOM and PROV), UC-PRL-022 (the zero-net run's one PL), UC-PRL-078 (a zero lot) (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-049 (retired: the close no longer posts) |
| Related / Conflicts | BR-COA-007 (the sixteen roles), BR-JRN-016 (its exemption of slice 20f's receivable lines was removed by V270 slice A3), ADR-0016 (amendment to be numbered at 20d's merge), BR-PRL-041, BR-PRL-021, BR-COA-007 (the roles `PAYROLL_ADVANCES`, `PAYROLL_COMMISSIONS`, `EMPLOYEE_LOANS`, `ASSOCIATION_FEES_PAYABLE`) BR-PRL-051 (the lots), BR-NUM-002 (conflict #44: the lot's number). |
| Last reviewed | 2026-12-15 (V270 slice A3: the deducted sales' receivable credits removed); 2026-12-14 (T-PRL P2: the advance role); 2026-12-14 (T-PRL P1: posted at the close); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1: NOM and PROV per lot) |

### BR-PRL-032: A run's void
| Field | Value |
|---|---|
| Statement | A run is voided by a holder of `payroll.void` who is neither its preparer nor the approver of a zero-net run (the recorder of its entry, BR-APR-007), an administrator included, while it is `APROBADA` with no paid lot and no released held case (it has no entry: its lots are dropped, `ANULADO`) or `CERRADA` (its one entry reversed, BR-JRN-019, and each loan the run lowered restored, BR-PRL-046; T-PRL P3); a run with a paid lot is `PAGADA` or has a paid lot, and its lot's payment is voided first (UC-PRL-029); a correction after payment is a `COMPLEMENTARIA` run. **A paid zero lot's `PL` (BR-PRL-031) is permanent like any paid lot's** (T-PRL-RUN RUN-2, provisional, coordinator 2026-12-19): a zero lot exists only beside a held case, which is permanent once sent (BR-PRL-052), so the run is neither returned nor voided (`PRL_LOT_STATUS_INVALID`, `PRL_RUN_PAID`) and the entry is corrected by a `COMPLEMENTARIA` run. |
| Source | 20-21 list (2026-12-11), §5d; revised by T-PRL P1 (2026-12-14, R-39: the entry now exists from the close); revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5 (no close: an `APROBADA` run holds no entry, its lots are dropped; the zero-net run is the one `CERRADA` case) |
| Status | Draft |
| Enforced by | UC-PRL-025 (designed, slice 20d); revised for `APROBADA` and `CERRADA` and the closer's bar (T-PRL P1, built 2026-12-14); UC-PRL-025 (the loans' balances restored, T-PRL P3, built 2026-12-15); UC-PRL-025 (revised for lots, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-APR-007, BR-JRN-019 |
| Last reviewed | 2026-12-15 (V270 slice A3: the release of the deductions removed); 2026-12-14 (T-PRL P3: the loans); 2026-12-14 (T-PRL P1); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-033: The run's payment
| Field | Value |
|---|---|
| Statement | An approved run is paid in one or more payment lots (BR-PRL-051); each lot is paid once, for its whole amount, from the run's bank, an active GTQ account (BR-TRE-008): one transfer for the employees of the lot whose payment method is `TRANSFERENCIA` (only they need verified bank details, BR-SUP-023, checked at the submission) and one cheque for each employee paid by `CHEQUE` (the cheque numbers typed, no cheque book), to the method and bank details of the recipients' snapshot taken at the submission, never re-read at the payment (V338 L35468-35480); the first lot's payment fixes the run's bank and every later lot is paid from it (`PRL_LOT_BANK_MISMATCH`). The payment posts the lot's NOM (document `PAYROLL_PAYMENT`) and PROV (document `PAYROLL_LOT`) of BR-PRL-031, NOM crediting the bank's account with one line for the transfer total and one per cheque, so each bank movement is one book item (BR-TRE-011); `date` is the bank movement's date, kept on the payment and its references, while the entries are dated at the period's end (BR-TRE-011 matches book items dated on or before a statement's month end); the transfer's reference and each cheque's number claim a bank reference of the account (BR-TRE-018), and a transfer reference is not reused by another lot of the run; it lowers the lot's employees' loans and nets their applications (BR-PRL-036, BR-PRL-046, BR-PRL-050) and applies their salary advances (T-TRE `SalaryAdvances.settle`); it gives the bank file of the lot and the payslips of the employees whose lot is paid; the payer is none of the run's makers, reviewer, approver and case deciders (BR-PRL-040); it is voided by a holder of `payroll.void` other than its recorder, never while matched in a closed reconciliation (BR-TRE-013) and never while a later lot of the run exists (`PRL_LOT_LATER_EXISTS`), and the lot returns to `POR_PAGAR` and the run to `APROBADA`. The run is `PAGADA` once every lot is paid and no held case is open. A run of kind `ANTICIPO` is paid from `APROBADA` in the same way, whole by transfer, its EG (document `PAYROLL_PAYMENT`) debiting `PAYROLL_ADVANCES` per branch, cost centre and business line of its lines instead of `SALARIES_PAYABLE`; its payment is not voided while a live settlement nets it (`PRL_ADVANCE_SETTLED`, T-PRL P2, BR-PRL-021). A legacy `CERRADA` run is paid as built: one EG debiting `SALARIES_PAYABLE`, with no lot. |
| Source | 20-21 list (2026-12-11), c-124 b (one bank movement with a bank file), reversed in part by R-40 (user, 2026-12-13: V270's method per employee, Transferencia or Cheque, V270 L33575; a cheque per employee is added and those employees leave the bank file); revised by T-PRL P1 (2026-12-14); revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5, V338:Q6 (c-124 b and R-40 reversed: a run is paid in lots, the snapshot of the bank details at the submission), V338:Q16 RUN-D1 a; V338 L35417, L35442-35480, L35917-35941 |
| Status | Draft |
| Enforced by | UC-PRL-026, UC-PRL-027, UC-PRL-028, UC-PRL-029 (built, slice 20e, 2026-12-12); the database: `payroll_payment_guard`, `payroll_run_guard`, `payroll_payment_agrees` and `payroll_run_payment_agrees` (`V20261212076000`; TC-PRL-026-03); revised by T-PRL P1 (built 2026-12-14): UC-PRL-026 (cheques, E6, E7), UC-PRL-027 (transfer employees only), UC-PRL-028 (the method), UC-PRL-029 (back to `CERRADA`), UC-PRL-050 (Lotes de nómina), UC-PRL-003 and UC-PRL-006 (the method); UC-PRL-026, UC-PRL-029 and UC-PRL-050 revised for the `ANTICIPO` run (T-PRL P2, built 2026-12-14); UC-PRL-026, UC-PRL-027, UC-PRL-028, UC-PRL-029, UC-PRL-050, UC-PRL-074 revised for lots (T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-SUP-023 (the verified bank details), BR-PAY-015's test, BR-TRE-008, BR-TRE-013, BR-PRL-040 (the payer), BR-TRE-011 (a bank movement is one book item), BR-TRE-018 (one live claim per reference) |
| Last reviewed | 2026-12-14 (T-PRL P2: the advance's payment); 2026-12-14 (T-PRL P1); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1: lots) |

### BR-PRL-034: Store credit recovered by payroll deduction
| Field | Value |
|---|---|
| Statement | A `SOCIO` customer's credit sale whose `employeeCode` matches an `ACTIVO` labour file is recovered by payroll deduction in at least five of that employee's pay periods, starting with the first period that ends after the sale; each period deducts the balance / the instalments left, the last the remainder; the worker's own receipt lowers the balance and the instalments are recomputed; a plan is lengthened (up to 24 periods) or started later by `customer.approve`, never shortened below 5; an unmatched `SOCIO` is listed and not deducted; a deduction is applied when its run is approved and released when the run is voided. |
| Source | 20-21 list (2026-12-11), G-49, N-6 b, R-19 a (BR-PRL-014 as written: V231's Abarrotes in full the next month is not taken); V231 "Cuotas de nómina" (L28409-28505, posts nothing) |
| Status | Superseded by BR-CLI-019 and BR-SAL-046..049 (V270 slice A3, 2026-12-15: slice 20f is removed; the associate's credit is collected by the monthly batch to RR.HH., not by a payroll deduction; R-32, the user's "20f drop" pre-authorisation). Kept for history; its Statement below is what slice 20f did |
| Enforced by | none: Superseded. Slice 20f's use cases (UC-SAL-047 and UC-SAL-048, both Retired) and its revisions of UC-PRL-017, UC-PRL-022, UC-PRL-049, UC-CLI-001, UC-CLI-002, UC-SAL-003, UC-SAL-004, UC-SAL-006 and UC-SAL-025 were removed by slice A3; the replacement is enforced by the use cases of BR-CLI-019 and BR-SAL-046..049 |
| Related / Conflicts | BR-CLI-019, BR-SAL-046, BR-SAL-047, BR-SAL-048, BR-SAL-049 (the replacement), BR-PRL-014 (was enforced through this rule; V270's matrix recovers the credit in 1 to 120 months, R-33), BR-CLI-005 (the balance is no longer less deductions), BR-SAL-004, BR-JRN-016 (the receivable lines of a PL are gone). T-PRL P1 (2026-12-14) had moved the deduction from the run's approval to its close; slice A3 removed it from the close |
| Last reviewed | 2026-12-15 (V270 slice A3: Superseded); 2026-12-11 |

### BR-PRL-035: Contribution payments
| Field | Value |
|---|---|
| Statement | A month's `IGSS` payment (the worker's and the employer's shares with INTECAP) and its `IRTRA` payment are each recorded by a holder of `payroll.pay` for exactly what the month's posted payroll lines (`payroll_posted_line`: the lines of every `PAGADO` lot, and of a `CERRADA` run) owe of the kind, never typed, one live per kind and month; it has no approval round: recording it posts one EG entry (each share debiting its liability account on the dimensions of the run lines that raised it, the bank credited with no dimension); it is voided by a holder of `payroll.void` other than its recorder (BR-APR-007), its entry reversed, never while matched in a closed reconciliation (BR-TRE-013); while a payment is live, a lot of a run of its month that holds the kind's concepts is not paid (`PRL_RUN_CONTRIBUTIONS_PAID`) and the run is neither returned nor voided, so the figures it paid stay the runs' (the correction is to void the payment, fix the run and pay again); its due date, the 20th of the next month, is shown and blocks nothing; the ISR on salaries is paid through slice 14h's SAT payment of type `ISR_ASALARIADOS`. From T-PRL-RUN RUN-1 (2026-12-19) a month's payment is refused while a run of the month has an unpaid lot or an open held case (`PRL_CONTRIBUTION_RUNS_PENDING`), because what it owes is not yet posted. |
| Source | 20-21 list (2026-12-11), decision 8 (no approval round, kept as built and confirmed by the user on 2026-12-12), BR-TAX-017, BR-TAX-019; the approval round that an earlier draft of this rule asked for (the coordinator's override at the list's review) was dropped when slice 20g was built, as the lane brief and the list say, and is reported to the coordinator (2026-12-12); "approved" reads "closed" since T-PRL P1 (2026-12-14, R-39: the entry posts at the close) |
| Status | Draft |
| Enforced by | UC-PRL-030, UC-PRL-031, UC-PRL-032, UC-PRL-042, UC-PRL-043 (built, slice 20g); UC-PRL-049 (E4: a live payment holds the close) (T-PRL P1, built 2026-12-14); UC-PRL-030, UC-PRL-043, UC-PRL-026 and UC-PRL-029 revised for lots (T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-APR-007, BR-TAX-017, BR-TAX-019, BR-TAX-026, BR-TRE-013, BR-NUM-002 (series `PCS`, conflict #29) |
| Last reviewed | 2026-12-14 (T-PRL P1: closed runs); 2026-12-12; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-036: Aguinaldo and Bono 14 runs
| Field | Value |
|---|---|
| Statement | An `AGUINALDO` run in December pays 100 % of the monthly ordinary salary in proportion to the year's service (BR-TAX-020), and a `BONO14` run in July the average ordinary salary of the year ending in June (BR-TAX-021); each debits its provision and a shortfall goes to its expense role; neither is in the IGSS base; their part above the exemption feeds BR-PRL-028; the 50 % December and 50 % January split is a run for the employees chosen. Built in slice 20h (provisional, every point to the accountant): the run hangs on the period that closes the benefit's year (ending 30 November for the aguinaldo, 30 June for Bono 14), the window is the 365 days ending there (366 across 29 February), terminated staff are prorated to their termination date, a shortfall of an employee's provision is a `PROVISION_*` line of the run, an employee is paid once a year per kind (the two halves aside), and the excess over the exemption is taxed through the month's closing ordinary run, never in the benefit run. T-PRL P4 (N-41; built 2026-12-15; every point provisional): the amount paid by the run is the statutory amount less the cycle's `PAGADA` applications that no run has yet netted (BR-PRL-050); the excess over the exemption is still computed on the whole statutory amount; the application is netted by the `FULL` run or the `SECOND_HALF` run, never by a `FIRST_HALF`, and a run whose net for an employee would be below 0 is refused (`PRL_NET_NEGATIVE`); an employee's provision held includes his approved openings (BR-PRL-048), so the shortfall that goes to the expense role is the statutory amount less the openings, the provision lines and the earlier payments of the kind, when positive. A `FIRST_HALF` run still nets nothing, but is refused (`PRL_NET_NEGATIVE`, nothing written) for an employee whose unnetted `PAGADA` applications of the cycle exceed what the second half could still net (the statutory amount less this first half), because the employee would be overpaid and the second half refused for ever (provisional, 2026-12-18). T-PRL-RUN RUN-1 (2026-12-19, V338:Q5): where this rule says the run's close nets the applications, the lot's payment does, for the lot's employees only; the payment's void releases them. |
| Source | 20-21 list (2026-12-11), decision 10; slice 20h (2026-12-12), the period and the shortfall line |
| Status | Draft (the labour reviewer: pendiente) |
| Enforced by | UC-PRL-017 (slice 20h: `PayrollRunComputation.benefit`, `PayrollBenefits`; V20261213030000's `payroll_run_benefit_ck`, `payroll_run_benefit_agrees` and the totals proof; T-PRL P4: the netting, TC-PRL-017-26 to -28, built 2026-12-15); UC-PRL-049 (the close nets and re-reads), UC-PRL-025 (the void frees) (T-PRL P4, built 2026-12-15); UC-PRL-020 (a recompute re-reads the applications, T-PRL P4, built 2026-12-15); UC-PRL-026 (the lot's payment nets the applications, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-TAX-020, BR-TAX-021, BR-PRL-029, BR-PRL-048, BR-PRL-050 |
| Last reviewed | 2026-12-15 (T-PRL P4: the netting of the cycle's paid applications and the opening); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-037: Payroll's close check
| Field | Value |
|---|---|
| Statement | A month does not close while a period of it is not `VALIDADO` or its `ORDINARIA` run, for each frequency with active labour files, is neither `CERRADA` nor has its first payment lot `PAGADO` (BLOCKING, the check `PRL_PERIODS_UNPAID`); a held case still open, or a complementary lot (`-Cnn`) unpaid, at the month's end is a WARNING (the check `PRL_RUNS_UNPAID`). For a `MENSUAL_ANTICIPO` file the month's settlement (its `ORDINARIA` run on `MES`) is the run that must be `CERRADA` or have its first lot `PAGADO` (BLOCKING), and an approved `ANTICIPO` run not yet `PAGADA` at the month's end is a WARNING. A `Q1` period with no `QUINCENAL` file active is exempt from the validation check, since an advance reads no novelty. |
| Source | 20-21 list (2026-12-11), decision 20; c-118 b's depreciation check as the model; "approved" reads "closed" since T-PRL P1 (2026-12-14, R-39); revised by T-PRL P2 (2026-12-14): R-44; the `Q1` exemption taken provisionally in the list; revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5 (no close: the first lot's payment is the ordinary run's posting) |
| Status | Draft |
| Enforced by | UC-PER-003, UC-PER-006, UC-REP-004 (revised, designed with slice 20d); UC-PER-003, UC-PER-006 and UC-PRL-047 revised for `MENSUAL_ANTICIPO` (T-PRL P2, built 2026-12-14) |
| Related / Conflicts | BR-PER-008 |
| Last reviewed | 2026-12-14 (T-PRL P2: `MENSUAL_ANTICIPO`); 2026-12-14 (T-PRL P1: closed); 2026-12-11; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-038: Legal parameters in payroll
| Field | Value |
|---|---|
| Statement | Every legal rate and amount payroll uses is read from `legal_parameter` at the document's date (a salary's `validFrom`, a period's end); a key with no row in force refuses with `PRL_LEGAL_PARAMETER_MISSING` and nothing is guessed; a row still `PENDIENTE` of the reviewer's signature is used and flagged ("Parámetro pendiente de revisión"). |
| Source | 20-21 list (2026-12-11), decision 5; ADR-0012 as amended (2026-12-11, provisional: rows load `PENDIENTE`, c-55 a) |
| Status | Draft |
| Enforced by | UC-PRL-002, UC-PRL-003 (E5), UC-PRL-006 (E5), UC-PRL-007 (E5) (slice 20a); UC-PRL-017 (designed, slice 20d); UC-PRL-051 (E7), UC-PRL-053 (E7) (T-PRL P3, built 2026-12-15) |
| Related / Conflicts | BR-TAX-002, BR-TAX-012, BR-TAX-017..023 (the amounts' home: the table is loaded from them) |
| Last reviewed | 2026-12-11 |

### BR-PRL-040: The closer and the payer of a run
| Field | Value |
|---|---|
| Statement | The payer of a lot's payment is none of the run's makers (BR-PRL-053: its preparer and everyone who recorded an input of the period), its reviewer, its approver, and anyone who answered or released a held case of it (V338 L35860, L35875), an administrator included. It is payroll's own check (the service refuses, `PRL_PAYER_NOT_INDEPENDENT`, and the database guard `payroll_payment_guard` proves it), not a step of the approval engine. The closer's clause is gone with the close: `PRL_CLOSER_NOT_INDEPENDENT` is retired. The makers are also barred, by payroll, from returning an `APROBADA` run (BR-PRL-030) and from answering or releasing a held case (BR-PRL-052). |
| Source | R-39 and R-48 (user, 2026-12-13: V270's flow, in which the closer is CONTADOR or ADMIN and TESORERIA pays as a fourth person, V270 L33729; the bars as recommended); `docs/decisions/lists/v270/T-PRL.md`, P1; revised by T-PRL-RUN RUN-1 (2026-12-19): V338:Q5, C-L7, P2-11 |
| Status | Draft (provisional: the payer is also none of the run's makers and case deciders, V338 L35860-35875, V338:Q6; the closer's clause left with the close, V338:Q5) |
| Enforced by | UC-PRL-049 (E3: the closer, TC-PRL-049-02), UC-PRL-026 (E7: the payer, TC-PRL-026-06); database: `payroll_run_guard` (`closed_by`), `payroll_payment_guard` (`created_by`) (T-PRL P1, built 2026-12-14); UC-PRL-026 (E7, the wider payer bar), UC-PRL-023, UC-PRL-077, UC-PRL-078 (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-049 (retired) |
| Related / Conflicts | BR-PRL-030, BR-PRL-033, BR-APR-002 (Confirmed: the engine's bars on the round; this rule adds none to it), BR-APR-007 (the void bars the closer, BR-PRL-032) |
| Last reviewed | 2026-12-14; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-041: A payroll entry balances per business line and cost centre
| Field | Value |
|---|---|
| Statement | The entry PL of a run nets to 0 for each business line × cost centre pair: for every pair the debits of its lines equal their credits, and a labour file missing either dimension refuses the run (`PRL_EMPLOYEE_DIMENSION_MISSING`, `params.employees`, at the preparation and at the close). The check is payroll's own, made on the entry's lines before `Postings.post`; BR-JRN-001 (the entry balances in total) is unchanged, and the ledger takes no such rule for other entries. It applies to the PL only: the run's payment EG keeps one bank line per movement (BR-PRL-033). A pair that does not net with both dimensions present is a defect of the computation, never a user error: it stops the close as an internal error and a unit test proves it. |
| Source | N-45 (user, 2026-12-13: payroll entries only, the ledger's general rule unchanged), `docs/reviews/2026-12-13-prototype-v270.md` §3C; `docs/decisions/lists/v270/T-PRL.md`, P2 |
| Status | Draft (provisional; the accountant's flag, a-71) |
| Enforced by | UC-PRL-017 (E11: the file's dimensions), UC-PRL-049 (the check before `Postings.post`), UC-PRL-019 (the preview by pair) (T-PRL P2, built 2026-12-14); UC-PRL-071 (E9: the debit line of a benefit payment, T-PRL P4, built 2026-12-15) |
| Related / Conflicts | BR-JRN-001 (unchanged), BR-PRL-031, BR-PRL-021. Conflict #42 (the store-deduction receivable credits) is moot since T-AR's A3 removed those lines (2026-12-15) |
| Last reviewed | 2026-12-15 (T-PRL P4: the payment of an application); 2026-12-14 |

### BR-PRL-042: Pay changes
| Field | Value |
|---|---|
| Statement | A pay change is the only way a salary (after the file's first) or a pay concept enters a labour file: its kind is `SUELDO`, `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `COTIZACION_INCENTIVO`, `PRESTAMO` or `CUOTA_ASOCIACION`. A holder of `payroll.employee` proposes it; another holder of `payroll_change.approve` approves or rejects it in a `PAYROLL_CHANGE` round of one step (BR-APR-001, BR-APR-002; the proposer never decides it), and approving a `SUELDO` change requires typing the salary back. It takes effect on the 1st or the 16th of a month: the date asked for when every live run of the file's frequency whose period lies in that month is still `BORRADOR` (or there is none), otherwise the 1st of the next month. At most one change is pending per employee; until it is approved the previous value is paid; a change is never withdrawn; an amount of 0 ends a concept. **Revision 2026-12-19 (V338 HR-3 stage B; BR-PRL-078, BR-PRL-079):** a change may be saved as a draft (`BORRADOR`: no round, no effect); a holder of `payroll_change.approve` other than the proposer may return it with a note (`DEVUELTA`, its round `REJECTED`) or close it "No autorizada" (`RECHAZADO`, final, nothing applied); the proposer corrects a returned change or completes a draft and sends it (the same id, one revision more, a new round); at most one change is open per employee, counting drafts and returned ones; the change records the value in force when it was proposed and the approval is refused when that value has moved since (`PRL_REQUEST_STALE`); the approver may add a comment. An approved change writes its salary row, concept row or loan row and nothing else does (BR-PRL-020), and a run is not submitted while a change that takes effect on or before its period's end is pending (`PRL_CHANGES_PENDING`, naming the employees). From T-PRL-RUN RUN-1 (2026-12-19) the one exception is a released held case with the outcome `SUELDO_ANTERIOR` (BR-PRL-052), which writes the previous salary under its own round. |
| Source | N-37 (user, 2026-12-13: approval of pay changes only, effective on the 1st, the 16th or the next month; register), V270 L33672 (one pending change per employee); `docs/decisions/lists/v270/T-PRL.md`, P3; ADR-0017 amendment 20 |
| Status | Draft (the date's handling when a run has moved past `BORRADOR` is provisional, to confirm with the user) |
| Enforced by | UC-PRL-051 (E4, E5), UC-PRL-052, UC-PRL-053 (E3, E5, E8), UC-PRL-054 (E3), UC-PRL-021 (E5), UC-PRL-017, UC-PRL-005 (T-PRL P3, built 2026-12-15); database: the guard tying a change's `PENDIENTE` to an `OPEN` round and its `APROBADO` to an `APPROVED` one, and the unique pending change per employee; since 2026-12-19: UC-PRL-120, UC-PRL-121, UC-PRL-122 (HR-3 stage B), `payroll_pay_change_guard` (restated: drafts, returns, revisions) and `payroll_pay_change_open_uq` (`prl_request_corrections`) |
| Related / Conflicts | BR-APR-001 (`PAYROLL_CHANGE` {1}), BR-APR-002 (Confirmed: the proposer's bar), BR-PRL-020, BR-PRL-043, BR-PRL-046, BR-PRL-047. Revised 2026-12-19 (V338 HR-3; BR-PRL-078): drafts, return for correction, close "No autorizada", one open change counting drafts and returned ones, and the stale check; "never withdrawn" no longer holds; built in HR-3 stage B (2026-12-19) |
| Last reviewed | 2026-12-14 |

### BR-PRL-043: Pay concepts
| Field | Value |
|---|---|
| Statement | A commission (`COMISION`), an extra salary bonus (`BONO_EXTRA`) and a productivity incentive (`INCENTIVO_PRODUCTIVIDAD`) are monthly amounts in force from their effective date until another approved change replaces them (0 ends them), and each is paid whole, with no proration for a partial month, in the run that closes the month (`Q2` or `MES`; the settlement of a `MENSUAL_ANTICIPO` file; never an `ANTICIPO`, an `AGUINALDO` or a `BONO14` run). The run reads the value in force on the period's end; for a monthly file whose change took effect on the 16th, the month is split in two halves on the ÷ 30 basis (15 days at the old value and 15 at the new, rounded half up to the cent). A productivity incentive needs a written agreement and the indicator it pays on (each 3 to 160 characters). Accounts: the commission to `PAYROLL_COMMISSIONS`; the extra bonus and the productivity incentive to `PAYROLL_INCENTIVE_BONUS` (V270 L33636). The commission and the extra bonus are ordinary pay for the provisions (BR-PRL-029). |
| Source | N-38 (user, 2026-12-13: pay concepts, in the scope of T-PRL); V270 L33636; `docs/decisions/lists/v270/T-PRL.md`, P3, "Taken provisionally" (monthly recurrence, paid in the closing run, the split of the 16th) |
| Status | Draft (provisional: the recurrence, the closing run, the split and the missing proration are taken in the list; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-051 (E2), UC-PRL-053, UC-PRL-017, UC-PRL-019, UC-PRL-005 (T-PRL P3, built 2026-12-15); UC-PRL-100, UC-PRL-104 (the Alta's bonus, V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-PRL-042, BR-PRL-044, BR-PRL-045, BR-PRL-028 (the concepts' ISR), BR-PRL-029, BR-PRL-031, BR-COA-007. Revised 2026-12-19 (V338 HR-1; BR-PRL-072): a concept row is also written by an Alta's extra bonus (`BONO_EXTRA`, from the hire date, linked to the movement with no approved change; its amount corrected with the movement while it is `REGISTRADA`, UC-PRL-104) |
| Last reviewed | 2026-12-19 (V338 HR-1: the Alta's bonus); 2026-12-14 |

### BR-PRL-044: Commissions and the extra bonus are in the IGSS, IRTRA and INTECAP base
| Field | Value |
|---|---|
| Statement | The commission and the extra salary bonus paid in a run are always part of the base on which the worker's IGSS and the employer's IGSS, INTECAP and IRTRA are computed (BR-PRL-027), for every employee and with no opt-in. |
| Source | R-38 (user, 2026-12-13: commissions and the extra bonus always in the base; register); V270 L33591-33594; `docs/decisions/lists/v270/T-PRL.md`, P3 |
| Status | Draft (the labour reviewer: pendiente; it widens the base BR-PRL-002 lists, open conflict #39) |
| Enforced by | UC-PRL-017 (T-PRL P3, built 2026-12-15) |
| Related / Conflicts | **Open conflict #39** (`README.md`): BR-PRL-002 (Confirmed) enumerates what the base contains and its text is not edited; this rule is recorded in that conflict's row, not as a new one. BR-PRL-027 (the base; its statement is not edited either), BR-PRL-001, BR-PRL-043 |
| Last reviewed | 2026-12-14 |

### BR-PRL-045: The incentive opt-in
| Field | Value |
|---|---|
| Statement | An employee may opt in, by an approved `COTIZACION_INCENTIVO` pay change (off by default, effective on a date like any change), to add the incentive bonus (BR-PRL-003) and the productivity incentive paid in a run to the base of the worker's IGSS and the employer's IGSS, INTECAP and IRTRA; the run reads the opt-in in force on the period's end. Without the opt-in the bonus stays outside the base, as BR-PRL-002 says. |
| Source | R-38 (user, 2026-12-13: the opt-in too, provisional, against the recommendation; register); V270 L33591-33594; `docs/decisions/lists/v270/T-PRL.md`, P3; open conflict #39 |
| Status | Draft (provisional on conflict #39: built as the user chose, BR-PRL-002's text unchanged until the labour reviewer answers) |
| Enforced by | UC-PRL-051 (E2), UC-PRL-053, UC-PRL-017 (T-PRL P3, built 2026-12-15) |
| Related / Conflicts | **Open conflict #39** (`README.md`): BR-PRL-002 (Confirmed) keeps the bonus out of the base. BR-PRL-027 only gains Related links. BR-PRL-003, BR-PRL-043, BR-PRL-044, BR-TAX-022 |
| Last reviewed | 2026-12-14 |

### BR-PRL-046: Loan instalments and association fees
| Field | Value |
|---|---|
| Statement | On a written authorisation (its reference is the change's `support`), payroll makes two deductions in the run that closes the month: the instalment of the employee's loan, capped at the loan's balance, and the association fee. A loan (`PRESTAMO`) has a principal and an instalment between the principal ÷ 24 and the principal ÷ 5, each rounded up to the cent (BR-PRL-014: recovered in at least five months); the closing run lowers its balance and a void of the run restores it; the loan is `SALDADO` at a balance of 0; an employee has at most one `ACTIVO` loan. The loan's disbursement is outside payroll (an employee payment, or a manual entry on `EMPLOYEE_LOANS`): payroll keeps the balance only. The fee (`CUOTA_ASOCIACION`) is a monthly amount like a concept (0 ends it). Both are deductions of BR-PRL-026: an employee whose net is negative with them refuses the run. The PL credits `EMPLOYEE_LOANS` and `ASSOCIATION_FEES_PAYABLE` (BR-PRL-031). T-PRL-RUN RUN-1 (2026-12-19, V338:Q5): the lowering of the balances moves from the close to the payment of each lot, for the lot's employees; a void of the payment restores them, and a void of a legacy `CERRADA` run as before. |
| Source | R-43 and N-39 (user, 2026-12-13: both, provisional, each on a written authorisation, a negative net refused; register); V270 L33683 (the instalment's range); `docs/decisions/lists/v270/T-PRL.md`, P3 |
| Status | Draft (provisional; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-051 (E2, E8), UC-PRL-053, UC-PRL-055, UC-PRL-017 (E10), UC-PRL-049 (E7), UC-PRL-025, UC-PRL-019, UC-PRL-005 (T-PRL P3, built 2026-12-15); database: the check on the instalment's range and the balance never below 0; UC-PRL-026 (the lot's payment lowers the loans, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-PRL-014 (no deduction but the rule's own), BR-PRL-026, BR-PRL-031, BR-PRL-032, BR-PRL-042 |
| Last reviewed | 2026-12-14; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-047: Staff documents
| Field | Value |
|---|---|
| Statement | A staff document (`CONTRATO`, `PERMISO_CON_GOCE`, `AUSENCIA_SIN_GOCE` or `SUSPENSION`) is recorded by a holder of `payroll.employee` and approved or rejected by another holder of `payroll_change.approve` (payroll's own check, proved by the database: the recorder is not the resolver; there is no approval round). **Revision 2026-12-19 (V338 HR-3 stage B; BR-PRL-078, BR-PRL-079):** the resolver returns a pending document for correction with a note (`DEVUELTA`) instead of rejecting it; its recorder corrects it (the dates, the reference and, for `AUSENCIA_SIN_GOCE`, the backed salary adjustment of HR-1's rule) and sends it again on the same id, one revision more, the previous one kept; a returned document counts as live for the overlap check of an absence kind; the run reads and blocks on `PENDIENTE` documents only; `SUSPENSION` is no longer recorded as a document (it is registered with the run, HR-1's rule; the documents already of that kind stay readable and decidable). `RECHAZADO` stays for the documents that have it. `CONTRATO` and `PERMISO_CON_GOCE` are records only. The days of an approved `AUSENCIA_SIN_GOCE` or `SUSPENSION` that fall inside a period are added to the period's `AUSENCIA_DIAS` novelty when the run is computed (the novelty row itself is never written) and valued at the monthly salary ÷ 30 × days (BR-PRL-005 stands; no typed amount). No document is approved while a period it overlaps is `VALIDADO`, and a run is not submitted while a document that overlaps its period is pending (`PRL_CHANGES_PENDING`). The period's validator sees the approved documents' days again when validating (BR-PRL-023). |
| Source | N-40 (user, 2026-12-13: staff documents, in the scope of T-PRL); R-37 (user, 2026-12-13: days ÷ 30, BR-PRL-005 stands; V270's typed salary cut left out; register); `docs/decisions/lists/v270/T-PRL.md`, P3 |
| Status | Draft |
| Enforced by | UC-PRL-056, UC-PRL-057, UC-PRL-058 (E3, E4, E5), UC-PRL-059 (E3, E4), UC-PRL-021 (E5), UC-PRL-017, UC-PRL-015, UC-PRL-005 (T-PRL P3, built 2026-12-15); database: the check that the recorder differs from the resolver; since 2026-12-19: UC-PRL-123 (HR-3 stage B), `payroll_staff_document_guard` (restated: return, correction, no `SUSPENSION` insert) |
| Related / Conflicts | BR-PRL-005 (Confirmed: unchanged), BR-PRL-023, BR-PRL-042, BR-PRL-024. Revised 2026-12-19 (V338 HR-3; BR-PRL-078): a document is returned for correction instead of rejected; built in HR-3 stage B (2026-12-19). Revised 2026-12-19 (V338 HR-1; BR-PRL-073): `SUSPENSION` leaves the document route (ASTRA338 L38583-38586: it is "Registrada" with the run, UC-PRL-103 from stage 2); `CONTRATO` and both permits keep it, and an `AUSENCIA_SIN_GOCE` may carry the backed adjustment (provisional, Open conflict #48) |
| Last reviewed | 2026-12-19 (V338 HR-1: `SUSPENSION` leaves the route); 2026-12-14 |

### BR-PRL-048: The benefit accounts
| Field | Value |
|---|---|
| Statement | An employee has one benefit account for each benefit (`AGUINALDO`, `BONO14`, `VACACION`, `INDEMNIZACION`) and cycle; it is a read of payroll's records, with no movement table. The cycle starts on 1 December (aguinaldo), 1 July (Bono 14), the hire anniversary (vacation) or the hire date (severance: one cycle that never closes). The balance at a date is the approved openings of the cycle, plus its accruals (the employee's `PROVISION_*` lines of `CERRADA` and `PAGADA` runs, a run belonging to the cycle that holds its period's end), minus what was paid out of it (a benefit run's `AGUINALDO_PAGO` or `BONO14_PAGO` line, the `VACACION` lines in cents and days, and the `PAGADA` applications that no run has netted: BR-PRL-050); voided runs and applications, and applications still waiting, are left out. A vacation payment is charged to the oldest cycle that holds a balance. An opening is the balance an account starts with when payroll takes over: recorded by a holder of `payroll.employee` and approved or rejected by another holder of `payroll_change.approve` (payroll's own check, proved by the database; no approval round), one live opening for each employee, benefit and cycle, whose `cycle_start` is a cycle start of the benefit; it posts nothing (the ledger already holds the provision) and, once approved, is not changed. T-PRL-RUN RUN-1 (2026-12-19): a run's lines count as accruals and payments once posted: those of `CERRADA` and `PAGADA` runs reached from `CERRADA`, and of the employees of each `PAGADO` lot (`payroll_posted_line`, BR-PRL-051). |
| Source | N-41 (user, 2026-12-13: a benefit account per employee, 20h's runs stay and draw on it; register); V270 L33780-33786 (the cycles), L33843 (the opening); `docs/decisions/lists/v270/T-PRL.md`, P4 |
| Status | Draft (provisional) |
| Enforced by | UC-PRL-060, UC-PRL-061, UC-PRL-062, UC-PRL-063, UC-PRL-065, UC-PRL-073, UC-PRL-017, UC-PRL-049 (T-PRL P4); database: the check that the resolver differs from the recorder and the unique live opening; UC-PRL-005, UC-PRL-067 (T-PRL P4, built 2026-12-15) |
| Related / Conflicts | BR-PRL-029, BR-PRL-036, BR-PRL-047 (the same check without a round), BR-PRL-049, BR-PRL-050. The cycle of a payment made mid-month is the run's, so a hire anniversary inside a period is approximated by the period's end (provisional) |
| Last reviewed | 2026-12-15; 2026-12-19 (T-PRL-RUN RUN-1) |

### BR-PRL-049: Vacation accrues as it is earned
| Field | Value |
|---|---|
| Statement | In the vacation cycle that starts on the hire anniversary, an employee accrues 1.25 days for each full month elapsed (up to 15 days, 12 months), and the days accrued, with the days of an approved opening, may be taken as they accrue: a `VACACION_DIAS` novelty is refused when the days taken (those of the closed runs and the novedades recorded and not yet closed) would exceed the days accrued at the period's end. The day count is in thousandths. **A cycle with an approved vacation opening accrues only the full months elapsed after the opening's date** (the day it was recorded, in `America/Guatemala`; user, 2026-12-18): the opening already holds the days earned before it, so the months the cycle had run by then are not counted again, and the cycle's opening plus accrual stays within 15 days; a cycle without an opening accrues from its start as before. BR-PRL-011's text, 15 days after each year of service, is unchanged: it stays the figure a cycle reaches at its end. |
| Source | R-47 (user, 2026-12-13, against the recommendation: V270 accrues 1.25 days a month and lets accrued days be taken; register); V270 L33780-33860; `docs/decisions/lists/v270/T-PRL.md`, P4 |
| Status | Draft (provisional on open conflict #40; the labour reviewer: pendiente, c-15) |
| Enforced by | UC-PRL-014 (E2), UC-PRL-005, UC-PRL-060 (T-PRL P4, built 2026-12-15) |
| Related / Conflicts | BR-PRL-011 (Confirmed, text unchanged; **open conflict #40**, `README.md`), BR-PRL-048, BR-PRL-029. Vacation has no cash application: the days taken are paid as salary and charged to the vacation provision (BR-PRL-029) |
| Last reviewed | 2026-12-18 |

### BR-PRL-050: Cash applications of aguinaldo, Bono 14 and severance
| Field | Value |
|---|---|
| Statement | A cash application of aguinaldo, Bono 14 or severance against an employee's account (BR-PRL-048) is requested by a holder of `payroll.employee`, approved or rejected by another holder of `payroll_change.approve`, and paid by a holder of `payroll.pay` who is neither of them, from an active GTQ bank account (payroll's own check, proved by the database; no approval round); a payment by transfer goes only to an employee whose bank details are verified (BR-SUP-023, BR-PAY-015: `PRL_BANK_NOT_VERIFIED`, proved by the database), a cheque needs none. Its amount, above 0, is at most the cycle's balance at the application's date less the cycle's other `AUTORIZADA` applications, checked at the request, the approval and the payment (`PRL_BENEFIT_BALANCE_EXCEEDED`). The payment posts one entry EG, document `PAYROLL_BENEFIT_PAYMENT`, debiting the benefit's `PROVISION_*` role on the employee's branch, business line and cost centre and crediting the bank account; its bank reference (`TRANSFERENCIA` or `CHEQUE`) is claimed as BR-TRE-018 says. A holder of `payroll.void` other than the payer voids a paid application, which reverses the entry; the void is refused while a 20h run nets the application (`PRL_APPLICATION_NETTED`, BR-PRL-036). Vacation has no cash application (BR-PRL-049). **D-2 (user, 2026-12-14, provisional; open conflict #41 on BR-PRL-013, whose text is unchanged):** a severance application may be requested at any time, not only for a `BAJA` file, and three things stand: (i) it is capped at the account's accrued balance; (ii) the future finiquito (UC-PRL-036..040, reserved) nets the earlier payments against BR-PRL-013's amount; (iii) the IGSS and ISR treatment of a payment made while the employee works is provisional: the payment posts no contribution and no ISR withholding, and the labour reviewer and the tax reviewer confirm it. The ISR of an aguinaldo or Bono 14 application is that of its run (BR-PRL-036). T-PRL-RUN RUN-1 (2026-12-19, V338:Q5): a 20h run's applications are netted by the payment of the lot that holds the employee, not by a close. |
| Source | N-41 (user, 2026-12-13: a benefit account per employee; register); T-PRL D-2 (user, 2026-12-14: severance at any time, V270 L33869, against the recommendation; register); V270 L33840-33893 (the flow of three people, L33873); `docs/decisions/lists/v270/T-PRL.md`, P4 |
| Status | Draft (provisional on open conflict #41; the labour reviewer and the tax reviewer: pendiente, c-15) |
| Enforced by | UC-PRL-067, UC-PRL-068, UC-PRL-069, UC-PRL-070, UC-PRL-071, UC-PRL-072, UC-PRL-017, UC-PRL-049 (T-PRL P4, built 2026-12-15); database: the checks that the approver is not the proposer, the payer neither, the voider not the payer; UC-PRL-020, UC-PRL-025 (T-PRL P4, built 2026-12-15); UC-PRL-026 (the lot's payment nets the applications, T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-036 (the finiquito nets the `PAGADA` severance applications, V338 HR-5, 2026-12-19) |
| Related / Conflicts | BR-PRL-013 (Confirmed, text unchanged; **open conflict #41**, `README.md`), BR-PRL-036, BR-PRL-048, BR-PRL-049, BR-PRL-047 (the same check without a round), BR-APR-007, BR-TRE-008, BR-TRE-011, BR-TRE-013, BR-TRE-018 |
| Last reviewed | 2026-12-15; 2026-12-19 (T-PRL-RUN RUN-1) |


### BR-PRL-051: Payment lots and the recipients' snapshot
| Field | Value |
|---|---|
| Statement | The approval of a run whose total net is above 0 makes its first payment lot (`LOT-YYYY-MM-<Q1, Q2 or MES>`; a complementary lot of the same run adds `-Cnn`, V338 L35442) from the recipients' snapshot taken at its submission, leaving out the employees held by a case (BR-PRL-052); every other employee of the run, a zero net included, is a line of the lot (V338 L35448). The snapshot holds, for each employee, the payment method and, for a transfer, the bank details (bank, account type, account number) and the net; a recipient whose method or bank details changed since the submission refuses the approval (`PRL_RECIPIENT_CHANGED`, naming them), and a transfer recipient without verified details refuses the submission (`PRL_BANK_NOT_VERIFIED`, BR-SUP-023). A lot has one status, `POR_PAGAR`, `PAGADO` or `ANULADO` (dropped by a return or a void); its amount is the sum of its lines; a run has at most one `POR_PAGAR` lot, an employee is in at most one live lot of a run, and a released case adds its employee to a complementary lot, or to the open one while the run has no paid lot (V338 L35445-35466). The lot's lines are what Treasury pays (BR-PRL-033). |
| Source | V338:Q5, V338:Q6 (V338 wins outside the invariants), V338:Q16 RUN-D1 a; V338 L35417, L35431, L35442-35480; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-1; the lot number widens BR-NUM-002 (open conflict #44) |
| Status | Draft (provisional: V338's lot, taken in full) |
| Enforced by | UC-PRL-021 (the snapshot), UC-PRL-022 (the first lot, E8, E9), UC-PRL-023, UC-PRL-025, UC-PRL-026, UC-PRL-027, UC-PRL-028, UC-PRL-029, UC-PRL-050, UC-PRL-074, UC-PRL-078 (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-018, UC-PRL-019 (the lots on the run's response and page, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-PRL-033, BR-PRL-031, BR-PRL-052, BR-NUM-002 (conflict #44), BR-SUP-023 |
| Last reviewed | 2026-12-19 |

### BR-PRL-052: Held cases
| Field | Value |
|---|---|
| Statement | While a run is `VALIDADA`, a holder of `payroll.approve` who may approve it marks an employee of it with a note of 3 to 400 characters (V338 L35707-35857); the approval sends every mark to the accountant (stage `CONTABILIDAD`) and leaves those employees out of the lot (BR-PRL-051). An accountant (`payroll.review`, neither the approver who sent it nor one of the run's makers, BR-PRL-053) answers with an outcome among those that apply: `CONFIRMAR`; `RETIRAR_ALTA` (the hire recorded for the fortnight is withdrawn); `RETIRAR_BAJA` (a termination or suspension of the fortnight is withdrawn); `SUELDO_ANTERIOR` (the salary change effective in the period is not applied); the lines of the outcome are computed and stored on the case, and the answer submits the case's `PAYROLL_HELD_CASE` round of one step (ADR-0017 amendment 23). A holder of `payroll.approve` who is none of the run's reviewer, the answering accountant, a maker or the one who marked the case (stricter than V338 L35762, which lets the marker release; user's segregation-of-duties line, coordinator's review 2026-12-19) releases the case (the lines are compared again, and a difference refuses with `PRL_CASE_CHANGED`) or sends it back to the accountant with a note (the round's rejection; the next answer opens a new round). The release applies the outcome (`RETIRAR_*` withdraws the HR movement, `SUELDO_ANTERIOR` writes the previous salary, BR-PRL-020) and puts the employee, if their lines are not empty, in a complementary lot (BR-PRL-051); the employee is paid once. A run stays `APROBADA` while a case of it is open. A `RETIRAR_*` outcome applies only to a movement of the fortnight: until T-PRL-HR HR-1 exists none does and it is refused (`PRL_CASE_OUTCOME_INVALID`). |
| Source | V338:Q5, V338:Q6; V338 `PayrollGT` L35707-35857 (the held case), P2-10, C-L2; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-1 |
| Status | Draft (provisional: V338's flow, the answer and the release as the round's two steps) |
| Enforced by | UC-PRL-075, UC-PRL-076, UC-PRL-077, UC-PRL-078, UC-PRL-079, UC-PRL-080, UC-PRL-022 (the approval sends the marks), UC-PRL-025, UC-PRL-026 (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-018, UC-PRL-019 (the cases on the run's response and page, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-PRL-030, BR-PRL-051, BR-PRL-053, BR-PRL-020, BR-APR-001 (`PAYROLL_HELD_CASE` {1}), BR-APR-002 (Confirmed: holds through the round's shape: the accountant who answers submits the round, never releases it, and the manager who marked is not the round's submitter) |
| Last reviewed | 2026-12-19 (T-PRL-RUN RUN-1 review: the marker may not release; the database refuses it too) |

### BR-PRL-053: The makers of a run
| Field | Value |
|---|---|
| Statement | The makers of a run are its preparer and everyone who recorded an input of it in its period: the monthly entries, the deductions, the ISR typed by the operator, the cards, the operator's report, the pay changes taking effect in the period, the personnel movements and the declarations of the fortnight (V338 L35872). They are recorded at the submission, never changed, and noted as editors of the round, so the approval engine bars them from reviewing and approving; payroll bars them from returning an `APROBADA` run, from answering or releasing a held case and from paying a lot (BR-PRL-040). The sources not yet built (the declarations of T-PRL-HR HR-2, the entries, deductions and cards of the later slices of T-PRL-RUN) contribute no maker until their slice exists. **The personnel movements are built (V338 HR-1 review, 2026-12-20): the recorder of every movement of the run's period and frequency that takes effect (`REGISTRADA` or `AUTORIZADA`) is a maker, source `MOVEMENT`; a withdrawn (`RETIRADA`) or discarded one takes no effect and names no maker.** |
| Source | V338:Q6; V338 L35860-35875; P2-11, C-L7; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-1 |
| Status | Draft (provisional) |
| Enforced by | UC-PRL-021 (the makers recorded), UC-PRL-048, UC-PRL-022 (the engine's bars), UC-PRL-023, UC-PRL-026, UC-PRL-077, UC-PRL-078 (T-PRL-RUN RUN-1, designed 2026-12-19); UC-PRL-075, UC-PRL-079 (the marker's and the asker's bars, T-PRL-RUN RUN-1, designed 2026-12-19) |
| Related / Conflicts | BR-PRL-040, BR-PRL-052, BR-APR-002 (Confirmed: the engine's bar on the editors), BR-APR-007 |
| Last reviewed | 2026-12-19 |

### BR-PRL-054: A cut's advance, its confirmations, its load and its recall
| Field | Value |
|---|---|
| Statement | The advance of an `ANTICIPO` run is the cut's (T-PRL-RUN RUN-2; V338:Q13, V3-C1, V3-C2). **Rule per file:** the cut has a general rate (0 to 10 000 basis points of the monthly salary, 5 000 by default) and each `MENSUAL_ANTICIPO` file takes one of four modes: `GENERAL` (the cut's rate), `PORCENTAJE` (its own rate, 0 to 10 000), `MONTO` (a fixed amount above 0) or `OMITIR` (no advance, with a note of 3 to 160 characters). A rate gives salary x rate / 10 000 **rounded half up to the cent** (a file with no rule is `GENERAL`). **The earned amount** of a file to a day is the salary x the days in service in the month up to that day / 30 (the labour month of 30 days), floored to the cent, less the approved absence documents' days at salary / 30 each, never below 0; a file hired later earns from its hire and one ended earns up to its termination. **The ceiling:** an amount above what the file has earned to the month's end is refused (`PRL_ADVANCE_OVER_CEILING`, 422, `params.employees` the codes). **The excess:** an amount above what is earned to the 15th is allowed only with `excess_confirmed` (`PRL_ADVANCE_EXCESS_UNCONFIRMED`, 422). **The month:** every cut needs `month_confirmed` (the periodicity and the earned salary, V338 L35950; `PRL_ADVANCE_MONTH_UNCONFIRMED`, 422). **A cut that pays nothing** (net 0: every file omitted, or a rate of 0) needs `zero_confirmed` (`PRL_ADVANCE_ZERO_UNCONFIRMED`, 422); it has no line, no lot and no payment, and ends `PAGADA` at its approval (BR-PRL-021). **The hold:** a file with a Baja dated on or before the 15th is not in the cut (the filter `PayrollRunComputation.files` already applies); a file held for a suspension (V338:Q10, V338:Q11) waits for HR-2's roster (backlog), so today only the Baja holds. **The load:** the operator confirms the load (UC-PRL-082) and the confirmation stores a stamp, a SHA-256 of the general rate and, for each file, its rule, salary, amount, ceilings and dimensions; the submission needs the load confirmed **by the submitter**, with a stamp that is still current, and the approval checks it again (`PRL_ADVANCE_LOAD_UNCONFIRMED`, 409); any change of the cut, a recomputation or a return to the draft clears the confirmation. **The recall:** the preparer, and only the preparer, takes a submitted advance back while it is `EN_REVISION` or `VALIDADA` (`PRL_RECALL_NOT_PREPARER`, 422): the engine withdraws its round, the run returns to `BORRADOR` with the review and the confirmation cleared, and a revision (the cut, the rules and the lines as they stood, the reviewer, the recaller) is kept, append-only; an approved advance is not recalled. The cut is written only while the run is `BORRADOR`, by its preparer; the database enforces each of these (`payroll_run_guard`, `payroll_advance_rule_guard`, `payroll_run_revision_guard`). |
| Source | V338:Q13, V3-C1, V3-C2; V338 `PayrollGT` L34975-35092, L35700-35706, L35950; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-2 |
| Status | Draft (provisional: V338's cut; the earned amount takes the approved documents' absences only, not the guard's attendance absences, and the suspension hold waits for HR-2) |
| Enforced by | UC-PRL-081, UC-PRL-082, UC-PRL-083, UC-PRL-017, UC-PRL-019, UC-PRL-021, UC-PRL-022 (T-PRL-RUN RUN-2, built 2026-12-19); UC-PRL-020 (a recomputed advance reads its rules, T-PRL-RUN RUN-2) |
| Related / Conflicts | BR-PRL-021, BR-PRL-030 (the recaller is the preparer: the round's own bar), BR-PRL-055, BR-APR-007, ADR-0017 (amendment: a `PAYROLL` round is withdrawable by its submitter, for an advance) |
| Last reviewed | 2026-12-19 |

### BR-PRL-055: The cut's asset account and bank
| Field | Value |
|---|---|
| Statement | An `ANTICIPO` run carries its own asset account and bank (T-PRL-RUN RUN-2; V338 L35933-35934, L37647-37661; reverses T-PRL D-1's single account). **The account** is an active posting asset account under 11204 "Otras cuentas por cobrar" that holds no system role or only `PAYROLL_ADVANCES` or `ADVANCES`; the default of a new cut is the account of `PAYROLL_ADVANCES`. **The bank** is an active GTQ bank account of the company whose ledger account is not the cut's asset account (`PRL_ADVANCE_ACCOUNT_INVALID`, 422, `params.field`). Both are chosen at the preparation and checked when chosen and at the submission (a cut that pays something needs both) and at the approval; the cut's account and bank are fixed once the run leaves the draft. **The payment** of the advance's lot is from the cut's bank only (`PRL_LOT_BANK_MISMATCH`, BR-PRL-033) and its `EG` debits the cut's account (the role's, for an advance approved before RUN-2). |
| Source | V338 `PayrollGT` L35933-35934, L37647-37661; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-2 |
| Status | Draft (provisional) |
| Enforced by | UC-PRL-081, UC-PRL-017, UC-PRL-019, UC-PRL-021, UC-PRL-022, UC-PRL-026, UC-PRL-029 (T-PRL-RUN RUN-2, built 2026-12-19); UC-PRL-085 (the lookup of the accounts and banks, T-PRL-RUN RUN-2) |
| Related / Conflicts | BR-PRL-054, BR-PRL-033, BR-PRL-051, BR-COA-007 (the roles `PAYROLL_ADVANCES` and `ADVANCES`) |
| Last reviewed | 2026-12-19 |

### BR-PRL-056: The advance carried from month to month and its reconciliation
| Field | Value |
|---|---|
| Statement | An advance that its settlement could not net in full stays on the asset account as the employee's **carried balance** (T-PRL-RUN RUN-2; V338:Q13 and RUN-D2, provisional). It has no table: it is the paid advances (`PAGADA` `ANTICIPO` runs) of the earlier months less the `ANTICIPO_APLICADO` of their live settlements, for the employee's labour file (`payroll_advance_carried`, the one home of the figure). **The next settlement nets the carried balance first,** with the month's own advance, under the same cap (BR-PRL-026); the database holds each `ANTICIPO_APLICADO` line to the advance it names plus the balance carried, and the sum of an employee's live settlements to the paid advances. A settlement of the month that names no advance may still net a carried balance. The payment of an advance is not voided (`PRL_ADVANCE_SETTLED`, BR-PRL-021) while a live settlement of its month, or of a later month that nets part of it, exists. **The reconciliation (UC-PRL-084):** for each asset account the advances use, payroll's figures (the posted lines of `ANTICIPO` and `ANTICIPO_APLICADO`, the view `payroll_posted_line`; a settlement is credited to the account its advance's cut chose, BR-PRL-055) must equal what the entries of those payments hold on the account (`Postings.lines`, debit less credit); before a settlement's lot posts, the account of its advance is checked without that run's own lines, and a difference refuses the payment (`PRL_ADVANCE_UNRECONCILED`, 409, `params.account`). Only the documents of the runs are read: T-TRE's extraordinary salary advances debit the same account (`ADVANCES`) through their own payment and are never part of this check; the carried balance of an advance that sits on another account than the settlement's current one is credited to the current one (provisional), so the figures per account are the posted lines, not a per-employee tracing. |
| Source | V338:Q13; V338 L34987-35000, L35257-35259, L35985-35988; `docs/decisions/lists/v338/T-PRL-RUN.md`, RUN-2 (RUN-D2 a) |
| Status | Draft (provisional: V338:Q13 pending on conflict #43; the memo concept `ANTICIPO_ARRASTRE` of the list's design is not built, the balance being a read) |
| Enforced by | UC-PRL-084, UC-PRL-017, UC-PRL-020, UC-PRL-026, UC-PRL-029 (T-PRL-RUN RUN-2, built 2026-12-19) |
| Related / Conflicts | BR-PRL-021, BR-PRL-026, BR-PRL-054, BR-PRL-055, BR-PAY-015 (the extraordinary advances, T-TRE) |
| Last reviewed | 2026-12-19 |

### BR-PRL-070: The file's contract permissions, ISR method, names and licence status
| Field | Value |
|---|---|
| Statement | A labour file holds two contract permissions, overtime and the productivity bonus (`overtimeAllowed`, `productivityAllowed`: "No" for a file opened from V338 on unless chosen, "Si" for every file that existed before so that no pay already flowing stops), the ISR method (`AUTOMATICO`, the default: projected by the system, BR-PRL-028; `OPERADOR`: typed monthly with a reference), the given names and surnames (both or neither, each a trimmed one-line text of 1 to 120 characters) and the driving-licence status (`SI` or `NO`; `NO` admits no licence number). A pay entry of overtime or productivity for a file without its permission is refused (enforced by the run's slices of T-PRL-RUN, not by this rule's slice); the `OPERADOR` method is read by the run's month-end slice. Until HR-3 retires the direct change they are set when the file opens (UC-PRL-003) and by its patch (UC-PRL-006); afterwards only an authorised `CONTRATO` or `IDENTIDAD` file change changes them. Read with `payroll.read`. |
| Source | V338:Q6 (V338 wins outside the invariants; register "V338"); `docs/decisions/lists/v338/T-PRL-HR.md`, PRL-0; ASTRA338 L37226-37232, L37393, L37396, L38307-38308, L38607-38608, L38646-38647 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-003 (E2), UC-PRL-006 (E2), UC-PRL-004, UC-PRL-005 (PRL-0, 2026-12-19); database: `payroll_employee_isr_method_ck`, `payroll_employee_names_ck`, `payroll_employee_licence_status_number_ck` (`V20261219000100__prl_v338_file_columns`); UC-PRL-112, UC-PRL-113, UC-PRL-117 (the five scopes, HR-3 stage A, 2026-12-19); UC-PRL-100, UC-PRL-104 (the Alta's contract permissions and ISR method, V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-PRL-019 (the file), BR-PRL-028 (the automatic ISR), BR-PRL-021. No Open conflict |
| Last reviewed | 2026-12-19 |

### BR-PRL-071: Personnel movements: an Alta, a Baja or an IGSS suspension is recorded in the open fortnight and authorised with the run
| Field | Value |
|---|---|
| Statement | A holder of `payroll.employee` records an Alta, a Baja or an IGSS suspension in the open fortnight of the employee's frequency (HR-2's windows; a period of that frequency whose live ordinary or advance run is absent or `BORRADOR`, L37377-37381); otherwise `PRL_MOVEMENT_PERIOD_CLOSED`. One live movement per employee (`PRL_MOVEMENT_PENDING`, L37405). A registered movement takes effect in the fortnight's run at once (the roster projects it, L36424-36437) and is authorised when Gerencia approves that run (UC-PRL-022): each `REGISTRADA` movement of the run's control turns `AUTORIZADA`, stamped with the run (L36450-36457); an Alta's file turns `ACTIVO`, a Baja's `BAJA`. A held person's movement waits for the case (T-PRL-RUN), which authorises it or withdraws it. Until the run leaves `BORRADOR` the recorder may correct it (a new revision, BR-PRL-078) or withdraw it with a reason of 3 or more characters (`RETIRADA`, L39751-39762); a withdrawn Alta's file turns `ALTA_RETIRADA`. An authorisation is not undone by the run's later return or void: a mistaken hire is ended by a Baja. A draft (`BORRADOR`) holds typed values only, takes no effect and is completed or discarded (L37257-37267). |
| Source | V338:Q6 (V338 wins outside the invariants; register "V338"; lane P2's one-by-one recommendation reversed, P2-1); `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1; ASTRA338 L37257-37267, L37377-37381, L37405, L36424-36459, L39751-39762 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-100, UC-PRL-101, UC-PRL-104, UC-PRL-105, UC-PRL-106, UC-PRL-107 (V338 HR-1 stage 1, built 2026-12-19); UC-PRL-103 (stage 2, designed 2026-12-19); UC-PRL-022 (the authorisation with the run's approval and the held case's release, stage 3, built 2026-12-19: `MovementAuthorisation`, TC-PRL-022-55..59); UC-PRL-021 E9, UC-PRL-048 E6 and UC-PRL-022 E13 (V338 HR-2 stage 2a, 2026-12-20: a run whose fortnight's movements changed since its roster was computed is refused at its submission, review and approval by the "Control de personal" gate, `PRL_PERSONNEL_NOT_CONFIRMED`, `payroll_run.roster_fingerprint`, TC-PRL-021-11..15, 17..19, 048-09, 022-64, 022-66; HR-1's stopgap `PRL_RUN_MOVEMENTS_CHANGED` is retired; `payroll_run.computed_at` is still written, no HR-2 check reads it); the guard `payroll_employee_guard` and the deferred trigger `payroll_personnel_movement_agree` (an authorised Baja and its file move together, `V20261219060500__prl_baja_by_movement`); database: `payroll_personnel_movement_guard` (the status moves, the authorising run's approved round) and the unique index of one live movement per employee (`V20261219060300__prl_personnel_movements`) |
| Related / Conflicts | BR-PRL-072, BR-PRL-073, BR-PRL-074 (the movements' contents), BR-PRL-078 (drafts and revisions), BR-PRL-079 (the withdrawal's reason), BR-PRL-019 (the file's statuses), BR-PRL-030 (the run's approval authorises), BR-APR-001 (no round of the movement's own: it rides `PAYROLL`), BR-NUM-002 (the series `MOV`: Open conflict #50). No Open conflict of its own |
| Last reviewed | 2026-12-19 |

### BR-PRL-072: An Alta carries the person, the contract, the organisation, the pay and the payment, and registers the employee
| Field | Value |
|---|---|
| Statement | An Alta carries: the person (given names, surnames, CUI, birth date, address, phone, IGSS affiliation, driving licence), the contract (position, scheme, frequency, hire date inside the open fortnight, work centre, activity, rest day for `SALARIO_FIJO`), the organisation (branch, business line, cost centre, project, department, section), the pay (monthly salary > 0 and not below the minimum, BR-PRL-020; an optional monthly extra bonus written as a `BONO_EXTRA` concept from the hire date; the two permissions and the ISR method, BR-PRL-070) and the payment (method; bank, account type and number for a transfer, L37153-37160). Recording it registers the person as an employee partner through `partners.api.Employees` (a known `ACTIVO` CUI with no file, or only a withdrawn Alta's, is reused, its name and bank details updated by the partner's own rules; BR-SUP-023), opens the file `ALTA_REGISTRADA` with the code `EM-NNNNNN` (one more than the company's highest `EM-` six-digit code among files, L35677-35681) and writes the `INGRESO` salary row. The CUI and the IGSS affiliation are unique among the company's files, terminated ones and pending hires included, a withdrawn Alta's excepted (`PRL_HIRE_IDENTITY_TAKEN`, `params.field`; V338 also checks every file, terminated included, ASTRA338 L38610-38612, L37409-37414). While the settings hold no employer IGSS number, every pending Alta carries the same proposed one (`PRL_EMPLOYER_IGSS_MISMATCH`), and the first authorised Alta writes it to the settings (L37238-37243, L37423-37426). On authorisation, the hire's bank details are verified by the approver when the approver holds `employee.verify` and is neither their setter nor the employee's linked user (BR-SUP-023's bars); otherwise they stay unverified and the payment's check applies (UC-PRL-026). |
| Source | V338:Q6; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1 (P2-9); ASTRA338 L37153-37160, L35677-35681, L38610-38612, L37409-37414, L37238-37243, L37423-37426 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-100 (E1 to E7), UC-PRL-104 (V338 HR-1 stage 1, built 2026-12-19); UC-PRL-022 (the Alta's file made `ACTIVO`, its bank details verified when the approver may, the employer's number set once, stage 3, built 2026-12-19); database: `payroll_employee_employee_uq` (partial: not `ALTA_RETIRADA`), `payroll_employee_igss_uq` (`V20261219060300__prl_personnel_movements`) |
| Related / Conflicts | BR-PRL-019 (the file), BR-PRL-020 and BR-PRL-017 (the minimum wage), BR-PRL-043 (the extra bonus's concept), BR-PRL-070 (the permissions and the ISR method), BR-SUP-023 (the employee record's bank details and their verification), BR-NUM-002 (`EM-` has no year and `EMP-` is the partner's: Open conflict #50), BR-PRL-071. A terminated person is not hired again, as in V338 (a backlog item). No Open conflict of its own |
| Last reviewed | 2026-12-19 |

### BR-PRL-073: An IGSS suspension: dates, reference, proof and a backed salary adjustment
| Field | Value |
|---|---|
| Statement | An IGSS suspension carries its dates (it may start before the fortnight and span months, its last day on or after the fortnight's start), its document reference and a proof: a PDF, JPEG or PNG of at most 1 MB, its type read from the stored bytes (`FILE_TOO_LARGE`, `FILE_TYPE_NOT_ALLOWED`). A `SALARIO_FIJO` person whose suspension is in force on the fortnight's cut-off date is out of that fortnight (the roster of HR-2, whose rule is written with that slice); a guard (`TURNOS`) stays in it and is paid his validated attendance up to the suspension's start (V338:Q11). A typed, backed salary adjustment (0 to the salary in force) is deducted prorated by the suspension's days that fall inside the period over its total days, rounded half up to the cent (L34866-34871); the same holds for an approved `AUSENCIA_SIN_GOCE` document that carries one (L38582, UC-PRL-056). The salary ÷ 30 × days of BR-PRL-005 no longer applies to these two (conflict #48). |
| Source | V338:Q7 (labour items provisional; Open conflict #48), V338:Q11 (guards); `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1 (P2-8); ASTRA338 L37360, L37365-37373, L35604-35605, L34866-34871, L38582 |
| Status | Draft (provisional: V338:Q7, Open conflict #48; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-102, UC-PRL-103, UC-PRL-104 (a suspension's correction), UC-PRL-108 (built in V338 HR-1 stage 2, 2026-12-19: the dates, reference, proof and its limits, and the adjustment's bound by the salary in force are enforced by `SuspensionService`, the table's checks and guard); the person's drop from the fortnight (`PersonnelRosterReader`, `SUSPENSION_VIGENTE`) and the prorated adjustment (`mulDiv(adjustment, insideDays, totalDays)` per suspension and per approved `AUSENCIA_SIN_GOCE`, one rounding each) are the run's, built in V338 HR-2 stage 2a, 2026-12-20 (UC-PRL-017, TC-PRL-017-35..40); UC-PRL-056 (the adjustment of an `AUSENCIA_SIN_GOCE`: recorded and bounded in HR-1 stage 2, corrected in HR-3 stage B) |
| Related / Conflicts | **Open conflict #48** (`README.md`): BR-PRL-005 (Confirmed) is not applied to these two; its text is unchanged until the labour reviewer answers. BR-PRL-047 (the document route no longer takes `SUSPENSION`), BR-PRL-071, BR-PRL-023 |
| Last reviewed | 2026-12-19 |

### BR-PRL-074: A Baja pays the days worked
| Field | Value |
|---|---|
| Statement | A Baja carries its date inside the open fortnight, on or after the hire, and a document reference (3 to 100 characters); a reason is optional (the file's `termination_reason` takes the reason, else "Documento <reference>"). A Baja does **not** take the person out of that fortnight's run: the run pays the days worked up to the termination date, as built (UC-PRL-017 A2, BR-PRL-019: a `SALARIO_FIJO` file prorated to the date, a guard his validated attendance up to it); no run of a later period takes the person. The finiquito (HR-5) covers the benefits only. V338 drops such a person (ASTRA338 L35603); the user kept ours for pay (V338:Q10), so no conflict row is opened. |
| Source | V338:Q10, V338:Q11; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1; ASTRA338 L35603 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-101 (E5), UC-PRL-104 (V338 HR-1 stage 1, built 2026-12-19); the run's days worked: UC-PRL-017 (A2; since the HR-1 review the run's preparation already cuts a person with a registered Baja of the fortnight at its date, TC-PRL-017-30, TC-PRL-017-31) |
| Related / Conflicts | BR-PRL-019 (a file turns `BAJA` with the run's approval), BR-PRL-071, BR-PRL-082 (the finiquito covers the benefits only), BR-PRL-001. No Open conflict (#49 is not opened: V338:Q10) |
| Last reviewed | 2026-12-19 |

### BR-PRL-075: The roster of a fortnight's control: who a run pays and who it leaves out
| Field | Value |
|---|---|
| Statement | The control of a period and frequency (a `Q1` period, a `Q2` period, a `MES` period of `MENSUAL`, and the `Q1` and `MES` periods of `MENSUAL_ANTICIPO`) has a **roster**: every labour file of the frequency that is not `ALTA_RETIRADA`, whose projected termination is not before the period's start, less the excluded, each with its reason: `ALTA_POSTERIOR` (hired after the cut-off date, the period's end) and `SUSPENSION_VIGENTE` (a `SALARIO_FIJO` file with a suspension, `REGISTRADA` or `AUTORIZADA`, in force on the cut-off date: BR-PRL-073; a guard, `TURNOS`, is never excluded, V338:Q11). A file with a Baja in the period (registered or authorised) is **included** with its projected termination, the earlier of the file's own date and the Baja's, and is paid up to it (BR-PRL-074, V338:Q10); V338's `BAJA_EN_QUINCENA` exclusion is not built. A file `ALTA_REGISTRADA` hired on or before the cut-off is included. The roster carries each included file's absence adjustment (BR-PRL-073's arithmetic; 0 until the run reads the roster, stage 2). The **roster fingerprint** is the SHA-256 of a canonical text that covers each file (id, hire date, projected termination, salary in force on the cut-off, included or excluded, reason), the staff documents and the suspensions overlapping the control's window, and the live (`REGISTRADA` or `AUTORIZADA`) movements of the control; it never holds a movement's status or any timestamp, so an authorisation with the run does not change it. The control's window (V338 L35553-35555) is days 1 to 15 for a `Q1` period, 16 to the end for `Q2` and for the `MES` period of `MENSUAL_ANTICIPO`, the whole month for `MENSUAL`. |
| Source | V338:Q7 (provisional), V338:Q10, V338:Q11; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-2 (P2-2); ASTRA338 L35553-35555, L35600-35609, L35613-35618 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-109, UC-PRL-111 (V338 HR-2 stage 1, built 2026-12-20: `PersonnelControlGate`, `PersonnelRosterReader`); the run's use of the roster is stage 2 (UC-PRL-017, 020); the roster as the run's staff in UC-PRL-017 (E14, TC-PRL-017-35), UC-PRL-020, UC-PRL-021, UC-PRL-048 and UC-PRL-022 (V338 HR-2 stage 2a, built 2026-12-20: `PayrollRunComputation.files()`) |
| Related / Conflicts | BR-PRL-073 (**Open conflict #48**: the exclusion of a `SALARIO_FIJO` person with a suspension in force), BR-PRL-074, BR-PRL-071, BR-PRL-019. The build reads a file's period start (not the window's start) as the floor of "not ended before", so a leaver of the first half of a `MENSUAL_ANTICIPO` month stays in the month-end roster (V338:Q10). No Open conflict |
| Last reviewed | 2026-12-20 |

### BR-PRL-076: Three declarations and a confirmation open the fortnight's run
| Field | Value |
|---|---|
| Statement | For each kind (`ALTA`, `BAJA`, `SUSPENSION`) a holder of `payroll.employee` declares whether the control's period and frequency have movements: "Sí" needs at least one `REGISTRADA` or `AUTORIZADA` movement of the kind in the control (its list), "No" needs none and no movement draft of the kind of the control's frequency (`PRL_DECLARATION_INVALID`, `params.reason`: `NONE_TO_DECLARE`, `MOVEMENTS_EXIST`, `DRAFTS_EXIST`). Each declaration is kept (append-only) with the fingerprint of the kind's list it saw; the latest per kind is the answer, and it holds only while that fingerprint equals the list's current one: a movement recorded, corrected into or out of, or withdrawn makes it stale and it is declared again, the old answer kept (nothing re-declares on the user's behalf). The client sends the fingerprint it saw (`seen`); a mismatch is `PRL_CONTROL_CHANGED`. With the three answers current, no movement draft of the control's frequency and no `PENDIENTE` file change of an included file, a holder of `payroll.employee` (the same person or another) confirms the roster ("Confirmar personal e iniciar grabación") on the roster fingerprint seen; the confirmation stores that fingerprint. The gate (`requireConfirmed`, called by the run's steps from stage 2) refuses with `PRL_PERSONNEL_NOT_CONFIRMED`, `params.reason` in this order: `DECLARATION_MISSING` (a kind never declared), `DECLARATION_STALE`, `HR_PENDING` (a draft or a pending file change), `NOT_CONFIRMED`, `ROSTER_CHANGED` (the current roster fingerprint is not the confirmed one), with `params.kinds`. Staleness is always computed, never stored. Declaring and confirming need the fortnight's run still in `BORRADOR` (`PRL_MOVEMENT_PERIOD_CLOSED`, `RUN_PAST_DRAFT`, as BR-PRL-071). The people who declared (the latest answer of each kind) and who confirmed are makers of the run (BR-PRL-053, source `DECLARATION`). `COMPLEMENTARIA`, `AGUINALDO` and `BONO14` runs are outside the gate. V338's fourth declaration "Cambio" is not built. |
| Source | V338:Q7 (provisional), V338:Q10, V338:Q11; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-2 (P2-2); ASTRA338 L35619-35697, L39076-39099, L39760 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-110, UC-PRL-111, UC-PRL-109 (V338 HR-2 stage 1, built 2026-12-20: `PersonnelControlService`, the tables' guards); the gate in UC-PRL-017 (E14), UC-PRL-020 (E4), UC-PRL-021 (E9), UC-PRL-048 (E6) and UC-PRL-022 (E13) and UC-PRL-081 (E6, the cut's save), stage 2a, built 2026-12-20: `PayrollRunService.requireRoster`, `PersonnelControl.requireConfirmed`, `payroll_run.roster_fingerprint` and its guard, TC-PRL-017-34, 020-05, 021-11..15, 17..19, 048-09, 022-64, 022-66 |
| Related / Conflicts | BR-PRL-075, BR-PRL-071, BR-PRL-053 (the makers), BR-PRL-030 (the gate on the run's steps, revised by stage 2), BR-PRL-077 (the pending file changes). No Open conflict |
| Last reviewed | 2026-12-20 |

### BR-PRL-077: A change to a labour file is a request in one of five scopes
| Field | Value |
|---|---|
| Statement | Every change to a labour file is a request in one of five scopes: `IDENTIDAD` (given names, surnames, CUI, birth date, address, phone, IGSS affiliation, licence status and number, and the company's employer IGSS number), `CONTRATO` (position, the overtime and productivity permissions, the ISR method, scheme, frequency, hire date, work centre, activity, rest weekday), `PAGO` (payment method, bank, account type and account number), `ORGANIZACION` (department, section, branch, business line, cost centre, project) and `LIBRO` (nationality, gender). It is proposed by a holder of `payroll.employee` with a reason (3 to 160 characters; optional for `LIBRO`) and authorised by another holder of `payroll_change.approve`, an administrator included, through a one-step `PAYROLL_FILE_CHANGE` round. The request records the values in force it saw, only the fields that change: a proposal that changes nothing is refused (`PRL_FILE_CHANGE_NO_CHANGE`), and so is one whose seen values are no longer in force (`PRL_REQUEST_STALE`); the authorisation checks them again and applies the change at once. `CONTRATO`'s permissions and ISR method, `ORGANIZACION` and `LIBRO` are refused, at the proposal and at the authorisation, while a live ordinary or advance run of the file's frequency whose period contains today is past `BORRADOR` (`PRL_FILE_CHANGE_RUN_LOCKED`). A `PAGO` change's bank details are set by the proposer and verified by the approver when BR-SUP-023's bars allow it, else they stay unverified. A change of the employer's IGSS number and of a person's name and CUI are written to the company's settings and to the employee record by the authorisation. Only an `ACTIVO` file takes a request; one open request (`BORRADOR`, `PENDIENTE` or `DEVUELTA`) per employee and scope, and one `PENDIENTE` change of the employer's IGSS number per company. A request has its own number `FI-YYYY-NNNNNN`. |
| Source | V338:Q6 (V338 wins outside the invariants; reverses N-37, "pay changes only"); V338:Q7 (labour items provisional); `docs/decisions/lists/v338/T-PRL-HR.md`, HR-3; ASTRA338 L38599-38709 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-112, UC-PRL-113, UC-PRL-115, UC-PRL-116, UC-PRL-117 (HR-3 stage A, 2026-12-19); database: `payroll_file_change_guard` (the status tied to its round, the proposer never the decider), `payroll_file_change_open_uq`, `payroll_file_change_employer_igss_uq` (`prl_file_changes`) |
| Related / Conflicts | BR-PRL-019 (the file; its direct change, UC-PRL-006, stays until the web stage moves the screens), BR-PRL-020 (the minimum wage on a work centre or activity), BR-PRL-070, BR-SUP-023 (the bank details), BR-APR-001, BR-APR-002 (Confirmed: the proposer never decides), BR-NUM-002 (the series `FI`: Open conflict #50), BR-PRL-078, BR-PRL-079 |
| Last reviewed | 2026-12-19 |

### BR-PRL-078: Drafts, return for correction and "No autorizada" of payroll requests
| Field | Value |
|---|---|
| Statement | A file change, a pay change, a staff document and a personnel movement may be saved as a draft (`BORRADOR`: no effect, no round; discarded or completed only by its proposer). A holder of `payroll_change.approve` other than the proposer may return a pending request for correction with a note (`DEVUELTA`, its round `REJECTED`), and a file change or a pay change may be closed unauthorised with a note (`NO_AUTORIZADA`, or `RECHAZADO` shown "No autorizada", final, nothing applied). The proposer corrects a returned request or completes a draft and sends it: the same id, one revision more, the previous revision kept in `payroll_request_revision` with the note that returned it, a new round. One open request per employee (pay changes) or per employee and scope (file changes) counts drafts and returned requests. HR-3 stage A builds the file changes; the pay changes, the documents and the movements follow in their stages and slices. |
| Source | V338:Q6; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-3 (P2-5, P2-7); ASTRA338 L34862-34865, L37036-37038, L38589 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-112, UC-PRL-113, UC-PRL-114, UC-PRL-116, UC-PRL-118, UC-PRL-119 (HR-3 stage A, 2026-12-19); UC-PRL-051, UC-PRL-052, UC-PRL-053, UC-PRL-054, UC-PRL-057, UC-PRL-059, UC-PRL-120, UC-PRL-121, UC-PRL-122, UC-PRL-123 (HR-3 stage B, 2026-12-19); database: `payroll_file_change_guard`, `payroll_pay_change_guard`, `payroll_staff_document_guard`, `payroll_request_revision` (append-only; the kinds FILE_CHANGE, PAY_CHANGE and STAFF_DOCUMENT); UC-PRL-100, UC-PRL-101, UC-PRL-104, UC-PRL-105, UC-PRL-107 (the movements' drafts, corrections and discards, V338 HR-1 stage 1, 2026-12-19); UC-PRL-103 (stage 2, designed) |
| Related / Conflicts | BR-PRL-042 (pay changes: revised in HR-3 stage B), BR-PRL-047 (documents: revised in HR-3 stage B), BR-PRL-077, BR-PRL-079, BR-APR-002 (Confirmed) |
| Last reviewed | 2026-12-19 |

### BR-PRL-079: The note that returns or closes a request says why
| Field | Value |
|---|---|
| Statement | The note that returns a request for correction or closes it "No autorizada" is required (up to 300 characters) and is refused when, trimmed, it is shorter than 3 characters or says only "no", "no procede", "no autorizado", "no autorizada", "rechazado", "rechazada", "devuelto", "devuelta", "denegado", "denegada", "se negó", "sin motivo", "no aplica", "ninguno", "ninguna", "n/a", "pendiente" or "sin observación" (case, accents and final punctuation ignored): `PRL_DECISION_NOTE_INVALID` (422). |
| Source | V338:Q6; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-3; ASTRA338 L34862-34865, L37036-37038, L38858 |
| Status | Draft (provisional: labour items under V338:Q7) |
| Enforced by | UC-PRL-118 (E3), UC-PRL-119 (E3) (HR-3 stage A, 2026-12-19); UC-PRL-120 (E3), UC-PRL-054 (E3), UC-PRL-059 (E3) (HR-3 stage B, 2026-12-19); UC-PRL-105 (E3: the reason of a withdrawal, V338 HR-1 stage 1, 2026-12-19) |
| Related / Conflicts | BR-PRL-078. No Open conflict. Revised 2026-12-19 (V338 HR-1; BR-PRL-071): the same stock phrases are refused in the reason that withdraws a registered movement (UC-PRL-105) |
| Last reviewed | 2026-12-19 |

### BR-PRL-082: The finiquito is a computed draft of the benefits owed at termination
| Field | Value |
|---|---|
| Statement | A finiquito is a draft that posts nothing and pays nothing: one per labour file (`ACTIVO` or `BAJA`), overwritten by each save, whose typed figures are stored and whose computation is never stored. It covers **benefits only**: wages, the incentive bonus and productivity of the last days are paid by the fortnight's run up to the termination date (V338:Q10). From the typed figures it computes in integer cents, with exact arithmetic (a fraction is kept as numerator and denominator until its one rounding, half up, to the cent): **aguinaldo and Bono 14** earned in their cycle (1 December and 1 July; from the later of the cycle's start and the hire) = base x the days to the day after the last day / the cycle's days, less what was paid (refused when the paid amount exceeds the earned one: `PRL_SETTLEMENT_INVALID` `APPLIED_EXCEEDS_EARNED`); **pending vacation days** (thousandths) = days carried + annual days x the fraction of the current anniversary year - days used (refused below 0: `VACATION_NEGATIVE`), valued at the vacation base / 30 per day; **severance**, only with the decision `SI`: (severance base x months + aguinaldo and Bono 14 in the average) / months, times the years of service with the current year's fraction, the months being 6 or, when the person worked less, the time worked (`MONTHS_INVALID`; `BASE_MISSING` when the severance base is 0). **Severance already paid is netted:** every `PAGADA` `INDEMNIZACION` application of the file (BR-PRL-050, read by the server) plus the severance paid outside the system is shown on its own and subtracted from the severance; the net may be negative, and is then flagged for the labour reviewer, never refused. With the decision `NO` the severance line is 0 and the paid severance still shows (so its net is negative and flagged); with `PENDIENTE` the severance is not determined, nothing is netted, the paid severance shows and the total is a subtotal. The total is the sum of the lines' pending amounts. Day counts (the build's choices, provisional): the cycle of aguinaldo and Bono 14 and the anniversary year of vacation are those that hold the last day, with the days counted from the cycle's start (or the hire) through the last day; the years of service are counted to the day after the last day, whole years plus the days since the last anniversary over that anniversary year's days (a 29 February anniversary falls back to 28 February in a common year); with `SI` the months must be 6 once six months from the hire (the same day, or the month's last) have run, and otherwise at most 12 times the years of service plus a tenth of a month. When several refusals apply they come in the order `APPLIED_EXCEEDS_EARNED` (aguinaldo, then Bono 14), `VACATION_NEGATIVE`, `MONTHS_INVALID`, `BASE_MISSING`. |
| Source | V338:Q7 (labour items provisional; the finiquito nets severance already paid, the safety fix of the T-PRL list's D-2); V338:Q10 (benefits only); ASTRA338 L38951-39028 (V338 computes in floating point with `Math.round`: ours is exact); `docs/decisions/lists/v338/T-PRL-HR.md`, HR-5 |
| Status | Draft (provisional: labour items under V338:Q7; the labour reviewer: pendiente) |
| Enforced by | UC-PRL-036, UC-PRL-037, UC-PRL-038 (HR-5 stage 1, 2026-12-19); database: the checks of the figures and `payroll_settlement_draft_guard` (`prl_settlement_draft`) |
| Related / Conflicts | BR-PRL-013 (Confirmed, text unchanged; its formula as stated here; **open conflict #41**: the finiquito's netting of severance paid), BR-PRL-011 and BR-PRL-049 (Confirmed text unchanged, provisional; **open conflict #40**: vacation by the day), BR-PRL-050 (the applications netted), BR-PRL-001 (IGSS and ISR on payments at termination: not computed here), BR-PRL-019. A terminated employee's open salary advance is not netted (the backlog) |
| Last reviewed | 2026-12-19 |
