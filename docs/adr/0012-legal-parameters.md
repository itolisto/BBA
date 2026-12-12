# ADR-0012: Legal parameters are dated data

- **Status:** Accepted (2026-12-02)
- **Date:** 2026-11-09
- **Deciders:** Mauricio Flores

## Context
Statutory rates, amounts and deadlines change by decreto or acuerdo, often on a known future date. The audit of 2026-11-09 found several in force or coming: the ISR deduction on employment income changes on 2027-01-01 and is then tied to the minimum wage (Decreto 13-2026), the minimum wage is reset every year (AG 256-2025 for 2026), the small-taxpayer limit changed with Decreto 31-2024, and a temporary fuel exemption is reported for 2026-10-01 to 2026-12-31 (Decreto 22-2026, text unread). The prototype hard-codes such values (`ANIO = 2026` L567, the Q30,000 limit in `calcISR` L5912, a tenant-editable `consumerFinalLimit` L3660). A document dated in one year must still be reproducible after the law changes, and a calculation must be explainable to an auditor.

## Options considered
1. Constants in code: simplest, but every change is a release, old documents recalculate with new values, and nothing links a number to its law.
2. A configuration file per release: versioned with the code, but the same drift, and no per-date lookup.
3. A table of effective-dated parameters with a citation per row, read by the document's date: handles future changes and history, costs a lookup and a data-entry process owned by someone who reads the law.

## Decision
Option 3. A `legal_parameter` table holds `key`, `valid_from`, `valid_to`, `value`, the business rule id it implements (for example `BR-TAX-023`), and the citation (instrument, article, host, copy date). It is shared by all tenants and read-only for the application role, and it is maintained by platform staff after the reviewer in `docs/domain/guatemala.md` has signed the change. Every calculation reads the value valid on the document's date and stores the parameter version it used. Tenants cannot override a legal parameter; only policy settings that the law does not set (for example how many days after an invoice a note may be issued, BR-TAX-003) are tenant settings.

## Consequences
- `backend/rules/BR-TAX.md` stays the home of the amounts; the table is loaded from it, never the other way round. Parameters now affected: IGSS, IRTRA and INTECAP rates, minimum wages, the ISR employment deduction and bands, depreciation maxima, the final-consumer limit, the ISR withholding rate and threshold.
- ADR-0004 says every tenant-owned row carries `tenant_id`; this table is not tenant-owned, so it is an explicit exception with no RLS, and `db/CLAUDE.md` needs a line for it.
- Posting and payroll code must take the document date, not "today", when it asks for a parameter.
- `consumerFinalLimit`, `isrSimplifiedThreshold` and similar prototype settings stop being tenant settings.
- A reviewer step is added to the process: no parameter row without a signed citation. This is a cost the accountant and the labour lawyer carry.
- Documents to update if accepted: `db/CLAUDE.md`, `backend/rules/README.md` (law-sourced rules), `docs/harness.md` (a check that every `BR-TAX` amount has a parameter row).

## Acceptance (2026-12-02)

Accepted by the user on the question page (c-14, option a). Until the `legal_parameter` table is built, the dated values the built slices needed live as dated lists in the `tax` module's code (`tax.api.TaxRates`, `tax.api.SalesParameters`, increments 6c-1 and 7b-1), each read by the document's date as this ADR requires; the table replaces them when the first parameter that changes by decree without a release is needed (payroll at the latest), with its migration, the `db/CLAUDE.md` line for a table outside RLS, and the load from `backend/rules/BR-TAX.md`.

## Amendment 1 (2026-12-11): rows load pending the reviewer's signature (Provisional)

- **Status:** Accepted (the user, 2026-12-12, as built), provisional (slice 20a, the 20-21 list taken under the user's standing decision of 2026-12-11; c-55 a): the rows stay `PENDIENTE` until the reviewer signs.
- **Context.** Payroll (slice 20) is the first reader that needs the table, and the labour reviewer and the accountant have signed no row yet (c-15 and c-55 unanswered beyond their recommendation). "No parameter row without a signed citation" would leave payroll without its rates.
- **Decision.**
  1. The table is built now (`V20261211170000__tax_legal_parameter`, owner `tax`): `key`, `valid_from`, `valid_to` (null: open-ended), `value` (bigint: cents, basis points or thousandths, named by `unit`: `CENTS`, `BP`, `THOUSANDTHS`), `rule_id`, `citation`, and the review: `review` (`PENDIENTE` or `FIRMADO`), with `reviewed_by` (a person's name, text) and `reviewed_on` once signed. No `tenant_id` and no RLS (ADR-0004's exception named here); the application role only reads it. Two rows of one key never overlap in time: a constraint trigger refuses it at commit (an exclusion constraint would need the `btree_gist` extension, which no migration creates).
  2. A row may load `PENDIENTE`: the application uses it and flags it ("Parámetro pendiente de revisión", BR-PRL-038). The reviewer's signature turns it `FIRMADO` by a later migration, which writes who signed and when; a value changes only by a new dated row.
  3. A key with no row in force on a document's date refuses (`PRL_LEGAL_PARAMETER_MISSING`); nothing is guessed. Platform staff load the missing row by a migration (the 2027 minimum wages and the 2027 ISR deduction are the first known gaps).
  4. The rows are loaded from `backend/rules/BR-TAX.md` (and BR-PRL for the payroll recargos and the 12-hour day), never the other way. `tax.api.LegalParameters` reads them by key and date (`find`) and lists the rows in force on a date (`inForce`, "Reglas Guatemala", UC-PRL-002).
  5. Payroll reads them now. `TaxRates`, `SalesParameters`, `WithholdingParameters` and `LegalCalendar` stay dated lists in code; moving them onto the table is backlog (the 20-21 list's decision 4).
- **Consequences.** The reviewer step moves after the load instead of before it, which is visible on every screen that uses a pending row. `db/CLAUDE.md` needs its line for a table outside RLS (reported for the orchestrator). `docs/harness.md`'s check that every `BR-TAX` amount has a row is not built yet.
