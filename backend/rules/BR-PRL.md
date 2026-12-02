# BR-PRL: Payroll

Reviewer: a labour lawyer (see `docs/domain/guatemala.md`). Statutory rates and amounts live in `BR-TAX` (IGSS, IRTRA, INTECAP, aguinaldo, Bono 14, incentive bonus, minimum wage, ISR withholding). The prototype payroll is a demo: overtime and double-time hours are hard-coded per employee, relief hours are not paid, and "Procesar planilla" posts nothing (`btProcessPayroll` L4715), so most rules below come from the law with "prototype: not implemented".

Open legal questions (guard overtime under art. 124(c), the hourly divisor, Bono 14 under IGSS and others) are listed in `docs/domain/guatemala.md`; no rule is written for them until the lawyer answers.

### BR-PRL-001: IGSS contribution base (law)
| Field | Value |
|---|---|
| Statement | The IGSS contribution base is the worker's total salary, including ordinary hours, overtime and bonuses, excluding payments on termination (severance and vacation paid in cash), aguinaldo, and bonuses whose own law excludes them. |
| Source | Prototype: see BR-PRL-002. Law: Acuerdo 1421 art. 4 as reformed by Acuerdo 1520 (igssgt.org, OCR, re-read 2026-11-09) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PRL-002 (conflict #9, decided by the user 2026-12-02, b-02 b: the incentive bonus is outside the base, as BR-PRL-002 computes; this rule stays as the law's general base), BR-TAX-002, BR-TAX-017. A minimum base applies (art. 5 as reformed, the daytime minimum wage); which circumscription applies in 2026 is pending. IGSS's 2018 note says a bonus not expressly excluded counts as salary |
| Last reviewed | 2026-11-09 |

### BR-PRL-002: IGSS base in the prototype
| Field | Value |
|---|---|
| Statement | The employee IGSS deduction is computed on base pay minus the absence deduction plus overtime and double-time pay, excluding the incentive bonus. |
| Source | Prototype `btPayroll` L4653 (winner); a second sample payroll at L4220-4226 uses the full salary instead. Answered on the Decisiones page: b-02 b; conflict #9 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-02 b; conflict #9 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-PRL-001 (conflict #9): whether the incentive bonus belongs in the base depends on Decreto 78-89, whose text was not found |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-003: Incentive bonus per pay period
| Field | Value |
|---|---|
| Statement | The incentive bonus of BR-TAX-022 is paid every pay period in proportion to the period, half in each quincena. |
| Source | Prototype `btPayroll` L4653 (`bonus = round(25000 × factor)`), text L4702 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-022. Proportional payment for partial months or part-time work is pending (Decreto 78-89) |
| Last reviewed | 2026-11-09 |

### BR-PRL-004: Pay periods
| Field | Value |
|---|---|
| Statement | Payroll runs per quincena (days 1-15 and 16 to month end, each at half of the monthly base and bonus) or for the whole month at the full amounts. |
| Source | Prototype `btHalfDay` L4634, `btInHalf` L4635, `btPayroll` L4653. Law: Código de Trabajo art. 92, pay period at most a fortnight for manual workers and a month for intellectual and domestic workers (Mintrab edition Oct 2024, per researcher) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Whether security guards are manual workers for this purpose is a question for the labour lawyer |
| Last reviewed | 2026-11-09 |

### BR-PRL-005: Absence deduction
| Field | Value |
|---|---|
| Statement | The absence deduction is the monthly salary divided by 30 times the days of absence in the period. |
| Source | Prototype `btPayroll` L4653 (`absDed`), absences from a hard-coded list (`BT_ABSENCES` L4608). No statutory divisor was found in the law. Answered on the Decisiones page: b-18 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-18 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | Divisor 30 is a prototype constant, not law. BR-PRL-014 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-006: Overtime premium
| Field | Value |
|---|---|
| Statement | Overtime is paid at least 50 % more than the ordinary wage (1.5 times), with the minimum wage as floor, and is shown separately in the salary book. |
| Source | Prototype `btPayroll` L4653 (`hour × 1.5 × overtime hours`, where hour = salary / 30 / 8 and the hours are hard-coded). Law: Código de Trabajo arts. 121 (re-read 2026-11-09) and 123 (Mintrab edition Oct 2024, VERIFIED) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PRL-010 (conflict #10, decided by the user 2026-12-02, b-01 b: ASTRA's guards fall under art. 124(c), so this premium applies to a guard only for the time past 12 hours a day). Art. 124(c) exempts "puestos de vigilancia" from the shift limits, capped at 12 hours |
| Last reviewed | 2026-11-09 |

### BR-PRL-007: Double-time hours in the prototype
| Field | Value |
|---|---|
| Statement | Hours recorded as double are paid at twice the hourly rate. |
| Source | Prototype `btPayroll` L4653 (`hour × 2 × double hours`), labelled "especial configurable" L4716; hours hard-coded per employee. Answered on the Decisiones page: b-03 b; conflict #11 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-03 b; conflict #11 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-PRL-008 (conflict #11) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-008: Rest days and holidays (law)
| Field | Value |
|---|---|
| Statement | A worker has a paid weekly rest day and the paid holidays of art. 127; when they work on a holiday or rest day they are paid that day and, in addition, the time worked as overtime, and monthly or fortnightly salaries already include the unworked rest days and holidays. |
| Source | Prototype: not implemented (text only L4702). Law: Código de Trabajo arts. 126-129 (Mintrab edition Oct 2024, VERIFIED per researcher; art. 128 heading re-read) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PRL-007 (conflict #11, decided by the user 2026-12-02, b-03 b: hours worked on a holiday or rest day are paid at twice the hourly rate, BR-PRL-007). Work of continuous nature may need Inspección General de Trabajo authorisation: pending |
| Last reviewed | 2026-11-09 |

### BR-PRL-009: Working-day limits (law)
| Field | Value |
|---|---|
| Statement | The ordinary day is 8 hours (48 a week) for day work, 6 hours (36) for night work and 7 hours (42) for mixed work, and ordinary plus extraordinary hours may not exceed 12 in a day. |
| Source | Prototype: text only (L4702); the daily caps are not applied. Law: Código de Trabajo arts. 116-117 and 122 (Mintrab edition Oct 2024, VERIFIED per researcher) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Sources disagree on the weekly day-work limit (44 hours in the Constitution art. 102 g, 45 in the Código art. 116, both paid as 48). A mixed day with four or more night hours counts as night work. BR-PRL-010 |
| Last reviewed | 2026-11-09 |

### BR-PRL-010: Guard shifts in the prototype
| Field | Value |
|---|---|
| Statement | Each scheduled guard shift counts as 12 hours and is paid from the monthly salary; extra pay arises only from hours recorded as overtime or double time. |
| Source | Prototype `btEvents` L4646 (12 hours per shift, shifts 06:00-18:00 and 18:00-06:00), `btPayroll` L4653; night shifts are only detected by the name starting with "18" and carry no differential. Answered on the Decisiones page: b-01 b; conflict #10 decided (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-01 b; conflict #10 decided, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-PRL-006 and BR-PRL-009 (conflict #10, decided by the user 2026-12-02, b-01 b: art. 124(c) applies to ASTRA's guards, so a 12-hour shift is paid from the monthly salary and only the time past 12 hours a day is overtime; this rule wins). BR-PRL-012 (relief hours: c-12 b pays them as overtime; whether every relief hour or only the excess past 12 hours is asked when payroll is designed, review 4i) |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-011: Vacations
| Field | Value |
|---|---|
| Statement | A worker has 15 working days of paid vacation after each year of continuous service with at least 150 days worked, set by the employer within 60 days of the anniversary, and not payable in cash except on termination. |
| Source | Prototype: text only (L4702), no accrual. Law: Código de Trabajo arts. 130-134 (Mintrab edition Oct 2024, VERIFIED per researcher). Answered on the Decisiones page: b-22 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-22 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-PRL-013 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-012: Relief hours
| Field | Value |
|---|---|
| Statement | The hours covered by a relief guard (RELEVO) are recognised and paid to the guard who covered the post. |
| Source | Prototype UI text L4712 says they are recognised, but `btEmpStats` L4652 records 12 hours per relief and `btPayroll` L4653 never pays them |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | The text and the code disagree; ASTRA decides. BR-PRL-006, BR-PRL-010 |
| Last reviewed | 2026-11-09 |

### BR-PRL-013: Severance
| Field | Value |
|---|---|
| Statement | On dismissal without just cause the worker receives one month of salary per year of service, proportional for fractions, computed on the average salary of the last six months, with the proportional aguinaldo and Bono 14 included in the base. |
| Source | Prototype: only the V41 account 231010203 exists. Law: Código de Trabajo art. 82 (Mintrab edition Oct 2024, VERIFIED per researcher); Decreto 76-78 art. 9; Decreto 42-92 art. 4 (Mintrab, VERIFIED). Answered on the Decisiones page: b-23 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-23 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-TAX-020, BR-TAX-021, BR-PRL-011 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-PRL-014: Wage deductions
| Field | Value |
|---|---|
| Statement | Payroll never deducts fines from wages, and employer-worker debts are recovered in at least five pay periods unless the worker pays faster. |
| Source | Prototype: an unexplained "other" deduction per employee and period (L4653). Law: Código de Trabajo arts. 60 (e) and 99 (Mintrab edition Oct 2024, VERIFIED per researcher) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Decreto 52-2010 gives no authority to deduct uniforms or equipment; the security-agency regulation (AG 417-2013) could not be read. BR-PRL-005 |
| Last reviewed | 2026-11-09 |

### BR-PRL-015: Salary book and reports
| Field | Value |
|---|---|
| Statement | An employer with ten or more permanent workers keeps a salary book authorised by the Ministry of Labour, and one with three to nine workers keeps IGSS-model payrolls; wages and benefits of the prior year are reported to the Ministry within the first two months of each year. |
| Source | Prototype: text only (L4702). Law: Código de Trabajo arts. 102 and 61 (a) (Mintrab edition Oct 2024, VERIFIED per researcher); Acuerdo Ministerial 124-2019 arts. 1-4, electronic authorisation with one folio per worker (Mintrab, OCR). Answered on the Decisiones page: b-24 a (2026-12-02) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-REP-001. Folio numbering and the contract-registration deadline are pending |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-09 |

### BR-PRL-016: ISR and exemptions in payroll
| Field | Value |
|---|---|
| Statement | Payroll applies the ISR withholding of BR-TAX-012, treats aguinaldo and Bono 14 as exempt up to 100 % of the monthly ordinary salary, and gives the worker the withholding certificate. |
| Source | Prototype: not implemented (no salary ISR). Law: LAT arts. 70 and 78 (SAT, VERIFIED). Answered on the Decisiones page: b-25 a (2026-12-02) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-012 (the mechanism, for the accountant), BR-TAX-020, BR-TAX-021 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Source; the answer covers only part of the statement, so it stays Draft); 2026-11-09 |

### BR-PRL-017: Minimum wage check
| Field | Value |
|---|---|
| Statement | Payroll rejects a salary below the minimum wage of BR-TAX-023 for the worker's activity and work centre. |
| Source | Prototype: no check exists. Law: Acuerdo Gubernativo 256-2025 art. 8 (Mintrab, OCR) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-023 |
| Last reviewed | 2026-11-09 |

### BR-PRL-018: Employer shares are never charged to the worker
| Field | Value |
|---|---|
| Statement | The employer's share of IGSS, and the IRTRA and INTECAP contributions, are never deducted from the worker, and an agreement to the contrary is void. |
| Source | Prototype: not implemented. Law: Acuerdo 1421 art. 6 (igssgt.org, OCR); Decreto 1528 art. 12 as reformed (IRTRA via web.archive.org, VERIFIED); INTECAP regulation art. 5 (PARTIAL). Answered on the Decisiones page: b-11 a (2026-12-02) |
| Status | Confirmed (user, 2026-12-02: b-11 a, on the Decisiones page; the labour reviewer's review) |
| Enforced by | none yet (gap: payroll is not designed; the answer of 2026-12-02 is recorded for its design) |
| Related / Conflicts | BR-TAX-017, BR-TAX-018, BR-TAX-019 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |
