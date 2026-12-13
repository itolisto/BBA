# 18e design decisions (orchestrator, 2026-12-08) — supersede the list where they differ

Ids: UC-TRE-026 (rubros), UC-TRE-027 (account → rubro map), BR-TRE-017 (the chain). UC-FIN-011 (statement), UC-FIN-012 (lines
behind a figure). BR-FIN-012 (statement), BR-FIN-013 (classification), BR-FIN-014 (unclassified). All verified free on main and every
track/* branch (2026-12-08). UC-FIN-013/014 stay spare.

## F-1 sweep: cash = every POSTING account under group 111, any status (user, round 7 F-1 b, via coordinator)
- `treasury.api.CashAccounts`: the ids of the tenant's posting accounts whose code is under group 111 (descendants of the account
  coded `111`), any status. No longer asks SystemAccounts or bank_account. Must use the same account predicate as the trial balance
  (FinData.balances includes every account with a stored balance: posting only, any status) so the agreement holds to the cent.
- Inicio's "Caja y bancos" (`Dashboards.cashAndBanks`, `CASH_ACCOUNTS_SQL`) moves onto it; grep every other consumer (board,
  control centre, monthly) and move them too. The tile's value CHANGES (petty-cash funds and "Depósitos en tránsito" 111020115 now
  inside): the test needs a 111 account that is neither the CASH role's nor a bank's ledger account. UC-REP-003 text (UseCase-REP.md
  ~:70, :75 entities rows, :286/:297 parity rows, :764 tile row) updated; open question 11a-2-A(4) at UseCase-REP.md:447 marked
  answered (round 7 F-1 b, 2026-12-08). No Confirmed rule states the old set (it lives in UC-REP-003), so no rule revision beyond docs.
- BR-TRE-001 revised (Draft, provisional on a-67 a): direct method, counterpart → rubro → activity. Its BR-COA-002 legacy-cash note is
  closed by F-1 (cash = group 111), not by "Inicio's set".
- UC-FIN-011's Rules line does NOT cite BR-COA-007 (no longer defines cash).
- Petty cash is INSIDE cash: a bank → petty-cash entry nets to zero on cash and is left out (BR-FIN-013). That is the transfer test.
- The map guard refuses mapping the account `111` or any descendant (group nodes included). Check whether an account's code or parent
  can change after mapping (ledger's account guard); if it can, the guard must also refuse a mapped account moving under 111 — or note
  why it cannot happen.
- 18e adds NO system role (the role constraint was rewritten on main by T-SUP; do not touch it).

## Gaps decided here (report as additions to the approved list)
- A voided AP entry: its reversal (class RV) follows its original's bucket: "Saldos de apertura". Generally, a reversal is classified
  as its original is (for non-AP entries counterpart classification mirrors naturally). Write it in BR-FIN-013 and test it.
- UC-FIN-012's filter: `bucket` ∈ OPERACION, INVERSION, FINANCIAMIENTO, SIN_CLASIFICAR, SALDOS_APERTURA, optional `rubroId`
  (only with the three activities). Replaces the list's `activity`.
- Entries whose cash lines net to zero are left out entirely (as the list says), including mixed ones.

## The default map (provisional, for the accountant with a-67), codes verified in db/seeds/data/chart_of_accounts_v41.csv
| Account (V41) | Rubro | Activity |
|---|---|---|
| 11201 Clientes | Cobros de clientes | operating |
| 21101 Proveedores | Proveedores | operating |
| 2110202 Impuestos por pagar | Impuestos | operating |
| 12, 13 non-current assets | Inversión | investing |
| 221 Pasivo no corriente (loans) | Capital de préstamo | financing |
| 613010101 Intereses sobre Préstamos | Intereses | financing (V231 L27005) |
| 3 Patrimonio | Financiamiento | financing |
| 4, 5, 6 (otherwise) | Otros cobros y pagos de operación | operating |
Unmapped on purpose, so they show in "Sin clasificar" for the accountant: 113 Inventarios, 11202 Impuestos por cobrar, 11203
Empresas relacionadas, 11204 Otras cuentas por cobrar, 21102's other groups (2110201 Cuentas por pagar incl. IGSS, 2110203 Empresas
relacionadas), 21103 Pasivos laborales, 23 Pasivo diferido. Group 111 is cash, never mapped.
Rubro catalogue: V231's thirteen with their activity (`categories113` ~L27005, via prototype-scout) plus "Otros cobros y pagos de
operación"; names above must match V231's where V231 has them.
Seeds: check how the demo companies get per-tenant defaults (db/seeds/*.sql, e.g. 070_demo_system_accounts.sql); seed the rubros and
the map for each demo company the same way. Say what a new company gets (probably nothing until the accountant maps; everything then
falls to "Sin clasificar" — state it in UC-TRE-027).

## The payables weakness (state under a-67)
A payment through payables reads as operating even when the invoice bought a fixed asset (counterpart = supplier's account).
Remedies for the accountant later: a separate payables account for asset suppliers, or looking through to the invoice's lines.

## Stage gates
Each migration: db-reviewer, then advisor before its commit. Each stage: `bash backend/build/gate.sh` (`--e2e` for the web stage).
Migrations: next free slot after the branch's latest (V20261209010100) — use V20261209010200.. (renamed at merge prep anyway).
