# UseCase-TRE

## Module Overview

The company's bank accounts: the master list of the accounts the company holds at banks, each pointing to the ledger account its movements are posted to, and the bank's own movements on them (deposits, bank notes, transfers between the company's accounts), each posted to the journal when it is recorded. A bank account here is a record of its own (bank, type, number, a name people use) tied to one posting account of the chart; its balance is the balance of that account, and its whole ledger (the supplier payments of increment 6c-2 included) is the general ledger of that account, which the page links to (UC-FIN-003). Backend module `treasury`, package `com.bbacore.treasury.tre`. Web area `treasury` ("Tesorería y Bancos"), routes `/tesoreria/...`.

Written 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"); UC-TRE-005..008 written 2026-11-22 (increment 6a, approved by the user: "go with recommendation"), the first module that posts through `ledger.api.Postings` (ADR-0016). UC-TRE-009..025 designed 2026-11-26 (increment 10a, the list the user approved that day) and built 2026-11-26 (backend) and 2026-11-27 (web): bank statements imported per bank account and month, their lines matched with the book's items of the account, the month's reconciliation closed and reopened, its report, and the card processors' settlements of the card sales.

**Increment 10a in short.** A bank statement (estado de cuenta) holds the bank's lines of one month, imported from the bank's CSV through a column mapping kept per bank account, or typed in, each line once (BR-TRE-009, BR-TRE-010). Its lines are matched, one to one, one to many or many to one, with the book items: the journal lines on the bank account's ledger account, whatever posted them (BR-TRE-011). A line the books lack is recorded from the line as a bank movement or a card settlement, matched at once (BR-TRE-015). The month closes when the bank's final balance equals its opening plus its lines, and equals the book balance less the outstanding book items plus the outstanding bank lines (BR-TRE-012); from then on a matched item cannot be voided by any module until another person reopens the month (BR-TRE-013). A card settlement posts the processor's payout: the net to the bank, the commission to the new role `CARD_FEES`, the gross out of `CARD_RECEIVABLES` (BR-TRE-014). The approved list's endpoints were split one per use case (the contract check maps one endpoint to one use case id): UC-TRE-009..014 keep the approved meaning (UC-TRE-010 the list, UC-TRE-011 the match, UC-TRE-013 the close) and UC-TRE-019..025 carry the second endpoints and the screen's reads.

**Slice 18e in short** (designed 2026-12-08): the cash-flow statement of `reporting` (UC-FIN-011, UC-FIN-012) classifies each cash movement by its counterpart account through a chain **account, rubro, activity** whose home is here: a catalogue of rubros of cash flow and a map of the chart's accounts to them (UC-TRE-026..031, package `treasury.flow`, BR-TRE-017), plus `treasury.api.CashAccounts`, the one definition of the cash (the posting accounts under group 111). Treasury's planning (slice 14g) reads the same chain.

Not written yet, with where each belongs:

- Withdrawals and cheques other than supplier payments, and the ISR to SAT: UC-PAY (the ISR to SAT later). Supplier payments are UC-PAY-006..011 (increment 6c-2, built 2026-11-23, backend and web): they post to the bank account's ledger account and so show in its balance and its general ledger, not in this module's movement list (BR-TRE-004), and a posted one counts as a movement of the account for the freeze of its ledger account (BR-TRE-008). A cheque register and cheque printing come later.
- A bank fee's IVA: a debit note posts its whole amount to the account picked; whether the IVA on bank fees is credited is a question for the accountant, and such a fee can be recorded as a supplier expense with 6b.
- Bank reconciliation: built with increment 10a (UC-TRE-009..014, UC-TRE-019..025). Not in 10a: automatic matching without confirmation, a tolerance for amounts that differ, a bank's own file formats other than CSV (OFX, MT940), a bank connection, and statements in dollars (with the USD accounts, increment 10c). The cash-flow statement: designed with slice 18e (2026-12-08): UC-FIN-011, UC-FIN-012 and, here, the map of UC-TRE-026..031 (BR-TRE-001 revised, BR-TRE-017).
- Card settlements: built with increment 10a (UC-TRE-015..018). Not in 10a: the IVA of the commission split out (accountant's question a-31), the processor's withholdings (accountant's question a-34), and a link of each settlement to the card sales it clears.
- Foreign-currency accounts (USD): increment 10, with the exchange-rate lookup; until then a bank account is in quetzales only (BR-TRE-002).
- Choosing a bank account in a payment: the supplier payment picks one of this module's bank accounts (UC-PAY-008, increment 6c-2, through `treasury.api.BankAccounts`); the ISR to SAT later. The supplier's `paymentAccount` stays a ledger account, which the payment's page uses only to propose the bank account that names it.
- The point-of-sale till: built with increment 7d (2026-11-26, `UseCase-POS.md`): a cash session's deposit into a bank account, the only route for cash to a bank from 7d (UC-TRE-007 E4), posts at once, is not a bank movement (BR-TRE-004) and counts as a movement of the account for BR-TRE-002 (BR-TRE-008). Petty cash: not planned.

**Open questions for the accountant, a-33, a-34 and a-35** (increment 10a; on the answer page, published by the user; a-31, the IVA of bank and card fees, stays open):

- **a-33** (the account of `CARD_FEES`, UC-TRE-015, UC-COA-006): «¿Qué cuenta debe usar la empresa para las comisiones que cobran los procesadores de tarjetas (VisaNet, BAC Credomatic, etc.)? El sistema usa la cuenta de la nomenclatura V41 613010104 "Comisiones Tarjeta de credito" (613010102 "Comisiones Bancarias" queda para las notas de débito del banco, porque la cuenta de un rol del sistema no puede usarse en un movimiento bancario). ¿Confirma 613010104, o prefiere otra cuenta?» (reworded 2026-11-27 with the fix round of 10a, parity-10a P4: the question asked before whether to create a sub-account of its own, the provisional 613010109 the demo had seeded)
- **a-34** (the processor's withholdings, UC-TRE-015, BR-TRE-014): «Cuando el procesador de tarjetas liquida las ventas, ¿descuenta algo además de su comisión, por ejemplo una retención de IVA o de ISR? Si es así, ¿sobre qué base y con qué porcentaje, qué constancia entrega, y en qué cuenta debe registrarse lo retenido? Mientras no se responda, la liquidación registra solo el bruto, la comisión y el neto.»
- **a-35** (the report's format, UC-TRE-014): «¿El estado de conciliación bancaria que necesitan usted o los auditores debe tener un formato específico (firmas de quien elaboró y revisó, numeración, presentación de "saldo según banco" a "saldo según libros" o al revés)?»

## Entities

| Table | Scope | Holds |
|---|---|---|
| `bank_account` | tenant, RLS (owner `treasury`) | `bank_name` (1 to 80), `account_type` (`MONETARIA` or `AHORRO`), `account_number` (1 to 30; digits, spaces and dashes), `name` (1 to 80, how people call it, e.g. "BI Monetaria principal"), `currency` (`GTQ` only, by a check), `ledger_account_id` (a composite foreign key to `account`, unique per tenant), `active`, `has_movements` (set by the application with the row locked on its first movement, never unset, BR-TRE-002; since increment 6c-2, also on its first posted supplier payment, BR-TRE-008); standard columns |
| `bank_movement` | tenant, RLS (owner `treasury`) | `kind` (`DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA`, `TRANSFERENCIA`), `bank_account_id`, `destination_bank_account_id` (a transfer's only), `counterpart_account_id` (the other kinds' only; a composite foreign key to `account`), `movement_date`, `amount` (cents, 1 to 1 000 000 000 000), `bank_reference` (1 to 30), `statement_line_id` (since the fix round of 10a, 2026-11-27: the statement line a movement was recorded from by UC-TRE-012, a composite foreign key to `bank_statement_line`, null for UC-TRE-007; written at the insert and frozen; one live movement per line, `bank_movement_line_uq`, BR-TRE-016), `concept` (1 to 200), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (nullable, composite foreign keys to the tables of `org`), `status` (`REGISTRADO`, `ANULADO`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns |

Checks and indexes: `currency = 'GTQ'`; unique `(tenant_id, ledger_account_id) WHERE active OR has_movements` (BR-TRE-002: no two active bank accounts name one ledger account, and one with movements keeps its own) with a plain index for the foreign key; unique `(tenant_id, lower(bank_name), translate(account_number, ' -', '')) WHERE active` (BR-TRE-002: the number is unique per bank among the active accounts, whatever the case of the bank's name and the spaces and dashes of the number). A closed account frees both, so the e2e specs can deactivate what they create and run again; `(tenant_id, name, id)` serves the default sort and `(tenant_id, bank_name, name, id)` the other. No delete grant on `bank_account` for the application role (BR-TRE-003). A company has a handful of bank accounts. The posting-active-asset condition on the ledger account is checked by the application when the account is set (reading the account shared, as UC-SUP does for its accounts); a guard trigger checks again that it is a posting asset account, and keeps the currency and the id unchanged. EXPLAIN evidence: the migration `tre_bank_account`.

`bank_movement`: the kind decides which of the two references is set (a check); the amount and the reference by checks; a guard trigger lets only the void's columns change, and only from `REGISTRADO` to `ANULADO`; a deferred constraint trigger checks at commit that a `REGISTRADO` movement's entry is `POSTED` and names the movement as its document (`BANK_MOVEMENT`, `MAIN`), that an `ANULADO` one's entry is `VOIDED`, that line 1 of the entry is the bank account's ledger account on the movement's side, and that its bank accounts have `has_movements` (set by the application, with the row locked, in the transaction of the account's first movement); a second deferred constraint trigger, on `journal_entry`, runs the same check when an entry of a bank movement changes state, so the entry cannot be voided without its movement. No delete grant. Indexes: `(tenant_id, movement_date, id)` for the default sort and the date range, `(tenant_id, amount, id)` for the amount sort, `(tenant_id, bank_account_id, movement_date, id)` and `(tenant_id, destination_bank_account_id, movement_date, id) WHERE destination_bank_account_id IS NOT NULL` for the account filter (and the foreign keys), the unique `(tenant_id, entry_id)`, and partial indexes for the foreign keys of the other account and the dimension values. EXPLAIN evidence: the migration `tre_bank_movement`. Since the fix round of 10a (`V20261127100000__tre_movement_statement_line`): a movement recorded from a line locks that line at its insert and is refused unless the line is a movement line of its bank account with its signed amount and no registered card settlement names it; the card settlement's guard refuses a line a live movement names (BR-TRE-016); indexes `bank_movement_line_uq` (`WHERE status = 'REGISTRADO'`, UC-TRE-012 E9, UC-TRE-015 E8) and `bank_movement_line_idx` (the foreign key).

**Slice 14b stage 1** (2026-12-11; owner `treasury`, package `com.bbacore.treasury.tre`; migration `V20261211130000__tre_bank_reference`, BR-TRE-018): the bank reference registry.

| Table | Scope | Holds |
|---|---|---|
| `bank_reference` | tenant, RLS (owner `treasury`); rows never deleted | `bank_account_id` (a composite foreign key to `bank_account`), `voucher_kind` (`CHEQUE`, `ACH`, `ELECTRONICO`, `BANCASAT`, `DEPOSITO`, `NOTA_CREDITO`, `NOTA_DEBITO`, `TRANSFERENCIA`), `reference_key` (the SQL function `bank_reference_key`: a cheque's digits without leading zeros, any other reference upper-cased without spaces; 1 to 40), `document_type` and `document_id` (the claiming document: `SUPPLIER_PAYMENT`, `SAT_PAYMENT`, `BANK_MOVEMENT`, `RECEIPT`, `CASH_DEPOSIT`, each with the kinds it may claim, a check), `created_at`, `created_by` (null only on a backfilled claim whose document had none), `released_at`, `released_by` |

Unique `bank_reference_live_uq (tenant_id, bank_account_id, voucher_kind, reference_key) WHERE released_at IS NULL`; `bank_reference_document_idx` (a document's rows, for its release); a guard inserts every row live and lets it change only by one release, never back; no delete or truncate. The registry is an application contract the owners of the documents call through `treasury.api.BankReferences` (`holder`, `claim`, `release`, `replace`), in their own transaction, after their bank account and before their counter; there is no trigger tying it to the documents. The migration claimed the references of the documents live then, in document order; a later duplicate among them was left unclaimed (a NOTICE counts them).

**Slice 18e** (designed 2026-12-08; owner `treasury`, package `com.bbacore.treasury.flow`; migration `tre_cash_flow_map`):

| Table | Scope | Holds |
|---|---|---|
| `cash_flow_rubro` | tenant, RLS (owner `treasury`) | `code` (2 to 30, `A-Z`, digits, `_`, from a letter; unique per tenant), `name` (1 to 80; unique per tenant whatever the case), `activity` (`OPERACION`, `INVERSION`, `FINANCIAMIENTO`), `active`, and the standard columns with `version`. Never deleted; the application changes `name`, `activity`, `active` only |
| `account_cash_flow_rubro` | tenant, RLS (owner `treasury`) | `id`, `account_id` (a composite foreign key to `account`, unique with `tenant_id`: one rubro at most per account), `rubro_id` (a composite foreign key to `cash_flow_rubro`), the creation and update columns and `version`. A trigger refuses an account coded `111` or under it, and a row inserted or moved to an inactive rubro (BR-TRE-017, behind the service's checks). Rows are deleted by UC-TRE-031 (the audit event keeps what was there). The index `(tenant_id, rubro_id)` serves the foreign key and the rubro's count of accounts |

The statement reads these through `treasury.api.CashFlowMap` and the cash through `treasury.api.CashAccounts`; it stores nothing. The map has a few dozen rows per company (a rubro on a grouping account maps its whole subtree) and the chart a few hundred.

**Increment 10a** (designed 2026-11-26, built 2026-11-26 backend and 2026-11-27 web; owner `treasury`, package `com.bbacore.treasury.rec` for the statements and their reconciliation, `com.bbacore.treasury.card` for the card settlements; one migration each, `tre_bank_statement` and `tre_card_settlement`, after the ledger's `jrn_reconciliation` and `coa_card_fees_role`):

| Table | Scope | Holds |
|---|---|---|
| `bank_statement` | tenant, RLS (owner `treasury`) | `bank_account_id` (a composite foreign key to `bank_account`), `year`, `month`, `status` (`ABIERTO`, `CERRADO`, `DESCARTADO`), `opening_balance` (cents; set on the account's first statement from its import, else `null`: the previous statement's `closing_balance` is read), `is_first` (the account's first live statement), `closing_balance`, `book_balance`, `outstanding_book_debits`, `outstanding_book_credits`, `outstanding_bank_credits`, `outstanding_bank_debits` (cents, set exactly while `CERRADO`), `close_count` (the closes so far), `closed_at`, `closed_by`, `discarded_at`, `discarded_by`; standard columns |
| `bank_statement_reopening` | tenant, RLS (owner `treasury`); append-only | `statement_id`, `close_no` (the close it undid), `reopened_at`, `reopened_by` (not that close's `closed_by`, by the guard), `reason` (1 to 500) |
| `bank_statement_line` | tenant, RLS (owner `treasury`) | `statement_id`, `bank_account_id` (its statement's, by the guard: the dedupe index and the carried lines are per account), `kind` (`MOVIMIENTO`, `SALDO_INICIAL`), `batch_no`, `position`, `line_date` (within its statement's month), `description` (0 to 200), `reference` (0 to 40), `amount` (cents, not 0, within ±1 000 000 000 000), `balance` (nullable cents), `dedupe_key` (BR-TRE-010: `date|amount|normalised reference|occurrence`), `source` (`CSV`, `MANUAL`, `SYSTEM` for the opening line), `status` (`PENDIENTE`, `CONCILIADA`, `DESCARTADA`), `match_id` (set exactly while `CONCILIADA`), `discard_reason`, `discarded_at`, `discarded_by`; `created_at`, `created_by`; no `version` (the statement's guards it) |
| `bank_statement_format` | tenant, RLS (owner `treasury`) | `bank_account_id` (unique), `format` (`jsonb`, the mapping of UC-TRE-009, checked against its shape by the application and by a check on its keys), `version`, `updated_at`, `updated_by` |
| `bank_match` | tenant, RLS (owner `treasury`) | `statement_id` (where it was made), `status` (`ACTIVA`, `DESHECHA`), `total` (cents), `line_count`, `item_count`, `removed_at`, `removed_by`, `remove_reason`; standard columns (`version` 1, then 2 once removed) |
| `bank_match_item` | tenant, RLS (owner `treasury`) | `match_id`, `entry_id`, `line_no` (a composite foreign key to `journal_entry_line (tenant_id, entry_id, line_no)`), `amount` (cents, debit less credit, copied), `entry_date` (copied), `active` (the match's, kept in step by its trigger, for the partial unique index) |
| `bank_statement_outstanding` | tenant, RLS (owner `treasury`); append-only | `statement_id`, `close_no`, `kind` (`BOOK`, `BANK`), for a book item `entry_id`, `line_no`, `entry_number`, `entry_date`, `reference`, `concept`; for a line `statement_line_id`; `amount`: the frozen outstanding items of each close, which UC-TRE-014 reads |
| `bank_statement_line_claim` | tenant, RLS (owner `treasury`); built with 10a-2 stage 1 (2026-11-27, BR-TRE-016) | `statement_line_id`, `document_type` (`BANK_MOVEMENT`, `CARD_SETTLEMENT`, `CASH_DEPOSIT_CORRECTION`; `RECEIPT_RETURN` with stage 2), `document_id`, `entry_id` (the document's entry), `status` (`ACTIVA`, `LIBERADA`), `created_at`, `created_by`, `released_at`, `released_by`; no `version` or `updated_*` (written once, released once, each with its own who and when). Written only through `treasury.api.StatementPostings` (and treasury's own two postings, through the same class, `LineClaims`) |
| `card_settlement` | tenant, RLS (owner `treasury`) | `bank_account_id`, `settlement_date`, `processor` (1 to 80), `processor_reference` (1 to 30), `gross` (1 to 1 000 000 000 000), `fee` (0 or more, below `gross`), `net` (`gross - fee`, by a check), `concept` (1 to 200), `branch_id`, `cost_center_id`, `business_line_id`, `project_id` (nullable), `statement_line_id` (not null: the payout line it was recorded from, unique among the `REGISTRADA` ones; the user's decision 2026-11-26; built partial, stage 2: a voided settlement frees its line for a corrected one), `receivable_account_id` and `fee_account_id` (the accounts `CARD_RECEIVABLES` and `CARD_FEES` named at the record, the commission's only when it is above 0: built with stage 2, as a cash deposit stores its accounts, so a role pointed elsewhere later does not change what the settlement's void is checked against), `status` (`REGISTRADA`, `ANULADA`), `entry_id` (a composite foreign key to `journal_entry`, unique), `void_reason`, `voided_at`, `voided_by`; standard columns |

Checks, guards and indexes (reviewed by the db-reviewer with the build, 2026-11-26, and with the fix round, 2026-11-27):

- `bank_statement`: unique `(tenant_id, bank_account_id, year, month) WHERE status <> 'DESCARTADO'`; `bank_statement_period_idx (tenant_id, year, month, id)`; `bank_statement_account_idx (tenant_id, bank_account_id, year, month)`. A guard lets `ABIERTO` go to `CERRADO` (with every frozen figure, `closed_by` the updater, the previous statement `CERRADO` or none), `CERRADO` to `ABIERTO` (only with a new `bank_statement_reopening` whose `reopened_by` is not `closed_by`, and no later statement `CERRADO` or with a live match), and `ABIERTO` to `DESCARTADO` (no live line, no live match, no later statement); the frozen figures never change while `CERRADO`. A deferred check at the close proves `opening + Σ movement lines = closing_balance` and that every live match of the statement names `POSTED` entries. No delete grant.
- `bank_statement_line`: unique `(tenant_id, bank_account_id, dedupe_key) WHERE status <> 'DESCARTADA'` (BR-TRE-010); `bank_statement_line_order_idx (tenant_id, statement_id, line_date, batch_no, position, id)`; `bank_statement_line_statement_idx (tenant_id, statement_id, status)` for the counts; `bank_statement_line_pending_idx (tenant_id, bank_account_id, line_date, id) WHERE status = 'PENDIENTE'` for the carried lines. A guard lets only `status`, `match_id` and the discard's columns change: `PENDIENTE` to `CONCILIADA` and back only with a match of a statement `ABIERTO` (the line's own, or a later one of the same account: a carried line of a closed statement), `PENDIENTE` to `DESCARTADA` only while its own statement is `ABIERTO`. No delete grant.
- `bank_match` and `bank_match_item`: unique `bank_match_item_line_uq (tenant_id, entry_id, line_no) WHERE active` (one live match per book item); a deferred check at commit per match: Σ lines = Σ items, not many to many, each item on the ledger account of the statement's bank account, its entry `POSTED` when the match is made, not of origin `REVERSAL`, dated on or before the statement's month end, each line of the same bank account and of this or an earlier statement; a match is inserted or removed only while its statement is `ABIERTO` and its previous `CERRADO` or none. No delete grant on either.
- `card_settlement`: the checks above; a guard lets only the void's columns change, `REGISTRADA` to `ANULADA`, with `voided_by` not `created_by` (BR-APR-007); deferred agreement checks as the bank movement's (built with stage 2 against the stored `fee_account_id` and `receivable_account_id`, which the insert guard requires to be the roles' accounts then; on the insert, the payout line matched in the same transaction with line 1 of the entry, in an open statement, dated in its month and not before the line; once `ANULADA`, no live match of the entry: the void removes it, UC-TRE-018; its `net` equal to its payout line's amount, the line of its bank account; `REGISTRADA` with a `POSTED` entry naming it as `CARD_SETTLEMENT`/`MAIN`, `ANULADA` with a `VOIDED` one; line 1 the debit of `net` on the bank account's ledger account, the last line the credit of `gross` on the account `CARD_RECEIVABLES` names, the commission's line on `CARD_FEES`'s), and the same check on `journal_entry`'s side; its bank account has `has_movements`. Indexes `card_settlement_date_idx (tenant_id, settlement_date, id)`, `card_settlement_gross_idx (tenant_id, gross, id)`, `card_settlement_account_idx (tenant_id, bank_account_id, settlement_date, id)`, the unique `(tenant_id, entry_id)`, the unique `(tenant_id, statement_line_id) WHERE status = 'REGISTRADA'` (built partial, stage 2) with a plain index for the foreign key, and partial indexes for the dimension foreign keys. No delete grant.
- `bank_statement_line_claim` (10a-2 stage 1, `V20261127120100__tre_statement_line_claim`, db-reviewer PASS 2026-11-27): one live claim per line, the partial unique `bank_statement_line_claim_line_uq (tenant_id, statement_line_id) WHERE status = 'ACTIVA'`, and one claim per document ever, `bank_statement_line_claim_document_uq (tenant_id, document_type, document_id)`; plain indexes for the two foreign keys. A guard: inserted `ACTIVA` for a `MOVIMIENTO` line; the only change `ACTIVA` to `LIBERADA` with who and when; no delete. The agreement both ways, deferred: each document's agreement (`bank_movement_agrees`, `card_settlement_entry_agrees`, and sales' `cash_deposit_correction_agrees` and `receipt_return_agrees`) requires a document recorded from a line to hold that line's claim for its entry, `ACTIVA` while live and `LIBERADA` once voided, and one recorded without a line to hold none; a deferred trigger on the claim (`bank_statement_line_claim_check_tg` for treasury's two types, sales' `bank_statement_line_claim_correction_tg` for the correction and `bank_statement_line_claim_return_tg` for the return) requires the claim to name a document of its type that names its line and entry back, then runs that document's agreement. `document_type` admits only the types whose check is installed (`CASH_DEPOSIT_CORRECTION` widened by `V20261127120400__tre_claim_correction_type` and `RECEIPT_RETURN` by `V20261127140300__tre_claim_return_type`, each after its sales migration), so no claim nothing checks can block a line. The pairwise checks of the fix round of 10a (`bank_movement_guard` refusing a line a live settlement names, `card_settlement_guard` the reverse, each locking the line) are removed: the claim's unique index and the agreements hold the rule for every kind; `bank_movement_line_uq` and `card_settlement_line_uq` stay. The existing movements and settlements recorded from a line were given their claims by the migration (a line with two live documents would stop it, naming the line).
- **The reconciliation's guard on the journal** (BR-TRE-013; treasury's migration, as the bank movement's agreement trigger on `journal_entry`): a `BEFORE UPDATE OF status` trigger on `journal_entry` refuses `POSTED` to `VOIDED` while a line of the entry is in a live match of a `CERRADO` statement, naming the rule. Every void, of a document or a manual entry, by a person or by the system, passes through that update.

**What 10a asks of the ledger** (the ledger's migration `jrn_reconciliation`, its `api` package; designed here, built with 10a, 2026-11-26):

- `ledger.api.DocumentType.CARD_SETTLEMENT` (origin `TREASURY`), and `system_account_role_ck` widened with `CARD_FEES` (`coa_card_fees_role`; `SystemRole` gains it after `CARD_RECEIVABLES`, before `ISR_WITHHELD`).
- `ledger.api.AccountLines` (built 2026-11-26 with `find(lines)` besides, the named lines read without a lock: a page's matched items and a match's shape, which show a voided entry too): `balance(accountId, through: LocalDate?)` (debits less credits of every line of the account dated up to `through`, or all, as the trial balance counts them: a voided entry and its reversal cancel out); `lock(lines)`, the entries of the named lines `FOR SHARE` in id order, answering each line's account, date, debit, credit, the entry's number, state, origin, type, document, reference and concept; and the database function `account_book_lines(p_account uuid, p_through date)`, `LANGUAGE sql STABLE`, security invoker (RLS applies), returning the lines of the account whose entry is `POSTED` and not of origin `REVERSAL`, dated up to `p_through`, with those fields (since slice 12e stage 1b, user decision 2026-12-07, conflict #13: also a voided entry's lines and its reversal's when the reversal is dated after it, each with the entry's status and its counterpart, BR-TRE-011 as revised; `V20261207150300__jrn_later_reversal_book_lines`): the one way treasury's SQL reads the ledger's lines, so the ledger keeps owning its table's SQL while treasury anti-joins its own `bank_match_item` in one query (the planner inlines it onto `journal_entry_line_account_book_idx`). Claude's choice for the user: a published database function rather than streaming every line of the account to the application to filter there (an account accumulates tens of thousands of lines) or treasury reading the ledger's tables directly (the exception `reporting` alone has).
- `ledger.api.EntryVoidHolds`: declared by the ledger, implemented by `treasury` (`ReconciliationVoidHolds`), asked with the entries' ids after they are locked by `Postings.voidFor`, by `Postings.checkVoid` and by the manual void (UC-JRN-004); treasury's implementation throws `TRE_ENTRY_RECONCILED` (409) when a line of one is in a live match of a `CERRADO` statement. As `AccountHolds` and `PeriodHolds`, the lower module asks, the upper one answers. Accepted by the user 2026-11-26: ADR-0016, amendment 2.
- `Postings.checkVoid` now also locks the document's live entries `FOR NO KEY UPDATE` and asks `EntryVoidHolds` (UC-SAL-004 step 4, before the certifier): with the close's `FOR SHARE` on its matched entries, either the sale's void request or the close goes first, and the other sees it (UC-SAL-004 E16, UC-TRE-013 A1).

**What 10a publishes in `treasury.api`** (callers `purchasing` and `sales`, which depend on treasury):

- `treasury.api.ReconciliationHolds`: implemented by `sales` (sales pending certification or with their cancellation pending, among the entries a close names), asked by UC-TRE-013 after it holds the matched entries (E8).
- `treasury.api.BookItemDetails`: implemented by `purchasing` (a supplier payment's cheque number or bank reference, and the supplier's legal name) and `sales` (a receipt's reference and customer; a cash deposit's slip; a sale's customer; since 10a-2 (built 2026-11-27) a deposit correction's slip and a cheque return's cheque number and customer), asked for a page of book items by document (UC-TRE-021, UC-TRE-022); a document type nobody answers shows its entry's reference only.
- `treasury.api.BankReconciliations.matches(entryIds)`: the live match of each entry's bank line and its statement's state, read by `sales` for a cash deposit's state on the session's page (BR-POS-002 as revised; UC-POS-002 shows "Conciliado" beside "Pendiente de conciliación" when built, a change of the web only). Built 2026-11-26 (stage 1) with no caller yet; wired in stage 2 (2026-11-26, the user's decision): UC-POS-002's deposit shape carries `reconciliation` (`{ year, month, statementStatus }` or `null`), read through it (`UseCase-POS.md`, TC-POS-002-09).

**What 10a-2 asks of treasury** (designed 2026-11-27 with UC-POS-010, UC-POS-011, UC-SAL-011 and UC-SAL-012; built with 10a-2 stage 1 (the deposit corrections, committed 8f9ff40) and stage 2 (the cheque's return, committed 078ce6e), 2026-11-27): two documents of `sales`, a cash deposit's correction (`CASH_DEPOSIT_CORRECTION`) and a cheque's return (`RECEIPT_RETURN`), may be recorded from a statement line and matched with it in their own transaction, as UC-TRE-012 records a bank movement. `sales` cannot write treasury's tables (one owner per table, ADR-0013), so treasury publishes:

- `treasury.api.StatementPostings`:
  - `lockLine(lineId, holdItems)`: in treasury's order (steps 2 to 4 below) the line's statement's previous `FOR SHARE` (`CERRADO` or none, else `TRE_STATEMENT_PREVIOUS_OPEN`), the statement `FOR NO KEY UPDATE` (`ABIERTO`, else `TRE_STATEMENT_STATUS_INVALID`), the line `FOR UPDATE` (a `MOVIMIENTO` line `PENDIENTE` of this or an earlier statement, with no live claim: `TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED`, `OPENING`, `LATER_STATEMENT` or `POSTED` and the claiming document), then the entries of `holdItems` (book items already posted that the match will hold, a deposit's line 1) `FOR SHARE` in id order, each checked as UC-TRE-011 E5 does (`TRE_MATCH_ITEM_INVALID`); answers the line's bank account, statement, month, date, amount, reference and its date window (BR-TRE-015: its end the earlier of the month's last day and today, the business date of treasury's clock; empty for a line dated after today). The caller checks the bank account and the amount against its own document and answers `TRE_LINE_AMOUNT_MISMATCH` (declared by treasury) when they do not fit.
  - `claimAndMatch(lineId, document, items, actor)`: after the caller posted, the match of the line with `items` (the held ones and the new entry's line 1) under UC-TRE-011's checks (the shape, the sums, the bank's ledger account, the month end), the line `CONCILIADA`, the statement's version one higher, `bank_match.create`, and the line's claim for `document` (BR-TRE-016).
  - `release(document, actor)`: at the document's void, its live claim released (`LIBERADA`); the claim row is locked, never the line, and the match stays as a bank movement's void leaves it (UC-TRE-011 A2).
  - **As built** (stage 1, departures for the user): `lines(ids)` besides, the lines read without a lock (the caller learns the line's bank account to lock its bank accounts in id order first, the lock order); `lockLine(lineId, holdItems)` finds the statement the line is matched in itself (its own, or for a line carried from a closed month the account's next open one, as UC-TRE-015) and takes the line's bank account `FOR SHARE` before the statements (treasury's step 1); `claimAndMatch(lineId, document, entryId, items, actor)` takes the document's entry explicitly (the claim names it); the two codes the caller raises from a line, `TRE_LINE_AMOUNT_MISMATCH` and `TRE_LINE_STATUS_INVALID` with `OTHER_ACCOUNT`, come from two functions of `treasury.api` (`lineAmountMismatch`, `lineOtherAccount`), treasury's error codes being its own (`TreErrorCode` is internal); and UC-TRE-012 and UC-TRE-015 claim and release through the same class (`LineClaims`), not through the interface.
- **The claim per line** (BR-TRE-016 as widened; the recommendation, the user's default of 2026-11-27, built with stage 1 as Claude's choice with the db-reviewer, against widening the two pairwise guards to four kinds, six pairs, and to `sales`' tables; "Entities", `bank_statement_line_claim`): a treasury-owned `bank_statement_line_claim` (`statement_line_id`, `document_type`, `document_id`, `entry_id`, `status` `ACTIVA` or `LIBERADA`, who and when), a partial unique index on the line among the `ACTIVA` claims and another on the document, no delete grant; bank movements and card settlements claim through it as well (backfilled from `bank_movement.statement_line_id` and `card_settlement.statement_line_id`, which stay as the documents' own record), and each document's agreement check proves its claim (treasury's for its two, a sales-owned deferred trigger on the claim table for the other two, the document pattern of `db/CLAUDE.md`). UC-TRE-012 E9 and UC-TRE-015 E8 then answer `POSTED` with `documentType` `CASH_DEPOSIT_CORRECTION` or `RECEIPT_RETURN` too (tested under UC-POS-010, TC-POS-010-11, and UC-SAL-011, TC-SAL-011-07).
- `treasury.api.BookItemDetails`: `sales` answers for the two new documents (a correction: its deposit's slip reference, no party; a return: the cheque number and the customer), so their book items show them (UC-TRE-021, UC-TRE-022); `treasury.api.BankReconciliations.matches` is read for a correction's and a return's `reconciliation`.

**Lock order of 10a** (every writer takes what it needs in this order, so no cycle):

1. The bank account: `FOR NO KEY UPDATE` through `markUsed` on its first movement (an import, a card settlement), else `FOR SHARE`. UC-TRE-012 takes the statement's bank account (and a transfer's receiving one) `FOR NO KEY UPDATE` in id order, as UC-TRE-007 does, before the statements (read again from the code for 10a-2, below).
2. The statements of the bank account in ascending month order: the previous statement `FOR SHARE`, then the statement `FOR NO KEY UPDATE`; for a reopening the statement `FOR NO KEY UPDATE`, then its later ones `FOR SHARE`. (Built 2026-11-26 in this order, the db-reviewer's B3: "the statement, then its previous" let a close of a month and a reopening of the month before deadlock; the database's guards read the other months' rows they depend on `FOR SHARE` too.)
3. The statement lines named (of the statement or carried), `FOR UPDATE` in id order; a match being removed, `FOR UPDATE`.
4. The matched entries `FOR SHARE` in id order (`AccountLines.lock`): a match and a close.
5. A card settlement or its void: the company's settlement lock (`pg_advisory_xact_lock(hashtextextended('treasury.card-settlement:' || tenant, 0))`). A settlement's void (built with stage 2, the caller's decision of 2026-11-26: the void removes its match) takes, after the settlement `FOR NO KEY UPDATE` and before this lock, its match's bank account `FOR SHARE`, the match's statement (its previous `FOR SHARE`, then itself `FOR NO KEY UPDATE`), the match and its line `FOR UPDATE`; a match of a `CERRADO` statement is left as it is and the void is refused by the hold.
6. `Postings.post` (accounts, dimensions, period shared, counter) for a movement or a settlement recorded.

**The order as built, read from the code for 10a-2 (2026-11-27)** (each writer, in the order it locks; the design's orders of the correction and its void, `UseCase-POS.md`, "Deposit corrections", "Lock order", agree with it):

- A match (UC-TRE-011, `MatchService.match`): the bank account `FOR SHARE`, the previous statement `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the lines `FOR UPDATE` in id order, the items' entries `FOR SHARE` in id order (`AccountLines.lock`); the inserts.
- A match's removal (UC-TRE-023, `MatchService.remove`): the bank account `FOR SHARE`, the statement `FOR NO KEY UPDATE` (no previous), the match `FOR UPDATE`, its lines `FOR UPDATE`.
- The close and the reopening (UC-TRE-013, UC-TRE-024, `CloseService`): the bank account `FOR SHARE`, the previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, (a close) the lines `FOR UPDATE` and the matched entries `FOR SHARE`, (a reopening) the later statements `FOR SHARE`.
- A movement from a line (UC-TRE-012, `MatchService.recordFromLine`): the bank accounts `FOR NO KEY UPDATE` in id order, the previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR UPDATE` (its live claim read), then UC-TRE-007's record (the bank accounts again, held; the other account `FOR SHARE`, the dimensions, `Postings.post`: the accounts and the period shared, the counter), the match, the claim.
- A card settlement (UC-TRE-015, `CardSettlementService.record`): the bank account (`markUsed` or `FOR SHARE`), the statement the line is matched in (bank account `FOR SHARE`, previous `FOR SHARE`, itself `FOR NO KEY UPDATE`), the line `FOR UPDATE` (its live claim read), the company's settlement lock, `Postings.post`, the insert, the match, the claim.
- A movement's void (UC-TRE-008): the movement `FOR UPDATE`, `Postings.voidFor` (the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`), the claim's release (its row), the update.
- A settlement's void (UC-TRE-018): the settlement `FOR NO KEY UPDATE`, the removal of its match (bank account, previous, statement, match and its line), the settlement lock, `Postings.voidFor`, the claim's release, the update.
- A deposit correction (UC-POS-010, `sales`): the session `FOR SHARE`, the deposit `FOR NO KEY UPDATE`, the bank accounts in id order (the deposit's `FOR SHARE`, the other's `markUsed` or `FOR SHARE`), from a line `StatementPostings.lockLine` (the line's bank account `FOR SHARE`, previous, statement, line, the deposit's entry `FOR SHARE` for an amount), `Postings.post`, `claimAndMatch` (the match, the claim), the insert. Its void (UC-POS-011): the session `FOR SHARE`, the deposit and the correction `FOR NO KEY UPDATE`, `Postings.voidFor`, the claim's release, the update.
- A cheque's return (UC-SAL-011, `sales`, built with 10a-2 stage 2, `UseCase-SAL.md`, "The returned cheques", "The lock order as built"): the receipt `FOR NO KEY UPDATE`, its sales in id order, the customer, the receipt's bank account `FOR SHARE`, from a line `StatementPostings.lockLine` (the line's bank account `FOR SHARE`, previous, statement, line), `Postings.post`, `claimAndMatch` (the match, the claim), the insert. Its void (UC-SAL-012): the receipt, the live return `FOR NO KEY UPDATE`, the sales, the customer, `Postings.voidFor`, the claim's release, the updates.

Every writer of a statement takes the bank account before the statement and the statement before its lines and entries; the voids take their document first and a claim last; no writer holding a claim waits for a statement or a line. The races are tested: TC-TRE-012-08 (a void's release and a new posting of its line, and in the database a new claim waiting on the unique index for the release), TC-POS-010-14 and TC-POS-010-22 (a correction from a line against a match, a match's removal and the close of its statement; two corrections of one deposit; a correction and the deposit's void; a correction's void and a new posting of its line). Since stage 2, TC-SAL-011-13 (a return from a line against a match, a match's removal and the close of its statement) and TC-SAL-012-06 (a return's void and a new posting of its line).

A void, in any module, takes its document and its own rows first, then `Postings.voidFor`: the period shared, the `RV` counter, the entry `FOR NO KEY UPDATE`, then reads `EntryVoidHolds` without a lock. No reconciliation writer locks a document, a period or a counter after an entry, and no void but a card settlement's locks a statement, a line or a match, so a void and a close (or a match) meet only on the entry's row, where one waits for the other (UC-TRE-013 A1). **10a-2** (designed and built 2026-11-27): a deposit correction recorded from a line for an amount holds the deposit's entry `FOR SHARE` (after the line, as a match does) and then posts its own entry, taking a period and a counter after an entry; and the voids of a correction and of a cheque's return lock their line's claim row after their entry. There is still no cycle: the deposit's entry is never voided while the correction runs (a deposit made before its close is never voided, and one made after it waits on the session, which the correction holds `FOR SHARE`); the correction's counter (`TB`, `EG`, `IN`) is not the void's `RV`; and a void locks the claim without the line, so a posting recorded from the same line never waits for the void: the application reads the live claim under the line's lock and answers `POSTED` until the void commits (a writer that skips that read waits on the claim's unique index for the void), and never the other way round. A card settlement's void takes its statement before its entry, as the close does, so the two meet on the statement first: a close first makes the void find the month closed (`TRE_ENTRY_RECONCILED`); the void first moves the statement's version, so the close answers `412` (TC-TRE-018-03).

**Go-live** (guidance, not code): the first statement of a bank account opens with the bank's balance as a `SALDO_INICIAL` line, which is matched with the book's opening of the account. The opening entry of a bank's ledger account is best posted with the bank's balance on one line and each item still in transit (a cheque issued and not cleared, a deposit not yet credited) on a line of its own, so the opening line matches the first and each item matches its bank line when it clears. Every earlier book line of the account is a candidate in the first reconciliation: a company that used BBA months before its first statement matches those months there.

Read by other modules through `treasury.api`: since increment 6c-2, `treasury.api.BankAccounts` for the supplier payments (`find(ids, forShare)`, the accounts, shared-locked on request, with their ledger account, state, currency and name; `markUsed(id, ledgerAccountId, actor)`, the row locked `FOR NO KEY UPDATE` and `has_movements` set only when the account is active and still names that ledger account, at the payment's approval; `UseCase-PAY.md`, "Entities"); since 10a the reconciliation (`treasury.api.BookItemDetails`, `ReconciliationHolds`, `BankReconciliations`).

## Actors

| Actor | Description |
|---|---|
| Finance manager | Creates and changes bank accounts (`bank_account.create`, `bank_account.update`) and voids bank movements (`bank_movement.void`); profile `FIN_GER` (and `ADMIN`) |
| Treasurer | Records bank movements (`bank_movement.create`); profile `TESORERIA` (and `FIN_GER`, `ADMIN`) |
| Reader | Sees the bank accounts (`bank.read`): `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` |
| Treasurer, as reconciler | Imports statements, matches, discards, closes a month (`bank.reconcile`): `TESORERIA`, `ADMIN`; records movements and card settlements from lines (`bank_movement.create` too) |
| Finance manager, as approver | Reopens a closed month (`bank.approve`): `FIN_GER`, `ADMIN`; voids card settlements (`bank_movement.void`) |
| Accountant | Keeps the cash-flow rubros and the map of accounts to them (`cash_flow_map.update`, slice 18e): `CONTADOR`, `FIN_GER`, `ADMIN`; reads them with `report.read` |

## Prototype parity

From the prototype inventory of 2026-11-21 (`prototype-scout`, treasury section). **The prototype has no bank-account master**: no bank-account table, no screen to create or edit one, no bank movement register, no cheque book, no bank transfer, no fee, balance or reconciliation logic. A "bank account" in the prototype is a V41 ledger account picked by a name filter on `/banco/i` (`bankOptions` L5833, which wrongly offers the investments account `1310102` and misses G&T): `111020101` BI, `111020102` BAC Q, `111020103` BAC $ (its currency field says Q), `111020104` G&T, `111020105` and `111020106` Internacional Q and $, `111020115` deposits in transit. That filter is used only in the supplier payment (`s18PayBank` L5835) and the ISR payment to SAT (L5935); the rest use `CTA.BANCO`, `CTA.CAJA` or the supplier's `ctaBancoDefault`. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

| Prototype (element and line) | Here | Status |
|---|---|---|
| No bank-account master, no screen: a bank account is a ledger account whose name matches `/banco/i` (`bankOptions` L5833) | UC-TRE-001..004 | deliberate: a master of its own (bank, type, number, name, ledger account, active) so a payment picks a bank account, not a name filter; the filter's mistakes (an investments account offered, G&T missed) are not ported |
| The accounts the prototype's regex finds: `111020101` BI, `111020102` BAC Q, `111020103` BAC $, `111020104` G&T, `111020105` and `111020106` Internacional, `111020115` deposits in transit | UC-TRE-003 (the demo seeds) | deliberate: the demo seeds two bank accounts, Banco Industrial on `111020101` and BAC on `111020102`, both monetarias in quetzales; the company adds the others |
| `111020103` BAC $ and `111020106` Internacional $ with `moneda` Q | UC-TRE-003 (BR-TRE-002) | deliberate: quetzales only for now, `currency` is `GTQ`; dollar accounts come with increment 10 and the exchange-rate lookup |
| Supplier payment: PAG number, method, reference, "Cuenta bancaria" picked by name, posts D PROVEEDORES / H bank, no balance check (`s18PayBank` L5835, `S.pagosProveedores` L5837) | UC-PAY-008, UC-PAY-009 | deliberate: built with increment 6c-2: a bank account of this master, credited on its ledger account at the approval; no balance check, as the prototype (`UseCase-PAY.md`, "Prototype parity", "Payments") |
| ISR payment to SAT picks the bank by the same filter (L5935) | none | deferred: UC-PAY (ISR withholding, after 6c-2) |
| Bank reconciliation sketch (`reconciliation` L5332-5348, registered as `VISTAS.bbaConciliacion` L5375): see the table "Conciliación bancaria" below | UC-TRE-009..014, UC-TRE-019..025 | deliberate: sketch, designed (increment 10a) |
| Cash flow (`cashFlowRender` L3829, `cashBalance` L2628, legacy codes; V231 `cashFlowRender` L11837-11839 over the same legacy accounts, `categories113` L27005 the thirteen rubros with their activity) | UC-FIN-011, UC-FIN-012, UC-TRE-026..031 | deliberate: classified by the counterpart through a map of accounts to rubros, over the cash of group 111 (BR-TRE-001 revised, BR-TRE-017; slice 18e, provisional on a-67); the rubros are V231's thirteen plus "Otros cobros y pagos de operación"; Treasury's planning (V231 `astra-v109-treasury` L26117) stays slice 14g's, on the same map |
| Customer receipt `registrarCobro` L1049: orphaned in the winning UI | UC-SAL-009 | built 2026-11-25 (increment 7b-2): a receipt into a bank account is in its balance and sets `hasMovements` (UC-TRE-002, UC-TRE-004) |
| POS till `S.caja` L1976 and shifts L10990-10994 (deposits with no entry); petty cash: no module | UC-POS-001..006 | built with 7d (`UseCase-POS.md`); petty cash not planned |
| Currency: GTQ only; FX table and Banguat fetch L7195-7212 (sales only) | UC-TRE-003 | deliberate: quetzales only (BR-TRE-002); exchange rates are UC-INT and increment 10 |
| Permissions `PROFILES27` `bank.view`, `bank.approve`, `bank.reconcile`, `payment.*`; no screen checks them | `bank.read`, `bank_account.create`, `bank_account.update`, `bank_movement.create`, `bank_movement.void` | deliberate: BR-APR-005; `bank.read` renamed from `bank.view`; `bank.approve` and `bank.reconcile` enforced by the reconciliation since 10a (UC-TRE-009..025); a movement needs no approval (BR-TRE-004) |
| No deposit, bank note, interest, fee or transfer between own accounts anywhere (scout 2026-11-22); `LEDGER_DOCS` has `IN` Ingresos and `EG` Egresos (L2778, L2779); V41 has `613010102` Comisiones Bancarias and `613010201` Intereses Ganados, which `MAP41` does not name, and `613010104` Comisiones Tarjeta de credito, the account `CARD_FEES` names since the fix round of 10a (a-33) | UC-TRE-005..008 | deliberate: designed, not ported (plan, item 8): four kinds posted at once as `IN`, `EG` and a new `TB`; the other account picked by the user within BR-TRE-005, no new system role |
| The till's declared deposit, "sin asiento bancario automático" (`deposit38` L10993) | UC-POS-004 | built with 7d (BR-POS-002): it posts `IN` at once from the session, not as a bank movement; from 7d a bank movement may not post against the cash account (BR-TRE-005 as revised by the user, 2026-11-26): cash reaches a bank only through a session's deposit |
| Menu entries "Caja y Bancos" (a POS till session) and "Conciliación Bancaria" under "Tesorería y Bancos" | UC-TRE-001, UC-TRE-002, UC-TRE-010 | deliberate: the new screen "Cuentas bancarias" under "Tesorería y Bancos"; "Caja y Bancos" is the till (UC-POS); "Conciliación bancaria" built with increment 10a (UC-TRE-010, `/tesoreria/conciliacion`), with "Liquidaciones de tarjetas" beside it (UC-TRE-016, `/tesoreria/liquidaciones`) |

**Conciliación bancaria** (increment 10a). From the prototype-scout inventory of 2026-11-26: `function reconciliation()` L5332-5348, the only definition, registered as `VISTAS.bbaConciliacion` L5375; no later definition or wrapper changes it. It is a static sketch: two hard-coded pairs built from the first sale and the first purchase with a balance, two fixed scores, no handler anywhere, nothing written, nothing gated. The plan's rule "sketches are designed, not ported" applies: every row is `deliberate: sketch, designed`.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Header "Conciliación Bancaria", subtitle "Diseño de revisión: movimiento bancario ↔ documento / registro contable, sin duplicar contabilización" (L5334) | UC-TRE-019 | deliberate: sketch, designed: the statement's page "Conciliación {cuenta} {mes}"; "sin duplicar contabilización" kept as the principle that a match posts nothing (BR-TRE-011) and a line the books lack is recorded once, from the line (BR-TRE-015); since 10a-2 a line feeds one posting of any kind, the one claim per line (BR-TRE-016) |
| Select "Cuenta bancaria", one fixed option "Banco Industrial · Monetaria GTQ", no handler (L5336) | UC-TRE-010 (filter `bankAccountId`), UC-TRE-009 | deliberate: sketch, designed: the company's bank accounts (UC-TRE-001), a statement per account and month |
| Select "Período", one fixed option "Septiembre 2026", no handler (L5336) | UC-TRE-010 (filter `year`), UC-TRE-009 (`year`, `month`) | deliberate: sketch, designed: one statement per calendar month, closed in order (BR-TRE-009, BR-TRE-012) |
| Button "Cargar estado de cuenta", no handler; no statement import anywhere in the file (L5336) | UC-TRE-009 | deliberate: sketch, designed: the bank's CSV read in the browser through a mapping kept per bank account, or lines typed in; each line once (BR-TRE-009, BR-TRE-010) |
| Button "Reglas de match", no handler; no matching logic in the file (L5336) | UC-TRE-022 | deliberate: sketch, designed: fixed suggestions by amount, a date window and the reference, confirmed by the user (BR-TRE-011); no rules a user edits |
| Bank row "BANCO · 03/09/2026", "DEPÓSITO / TRANSFERENCIA · {monto}", "Referencia: CLIENTE / FACTURA", the amount from the first sale with a balance, fallback Q24,500.00 (L5333, L5338) | UC-TRE-020 | deliberate: sketch, designed: the statement's lines as the bank listed them (date, description, reference, signed amount, balance); no amount taken from a sale |
| Score "98%" (L5339) and "94%" (L5344), fixed text, hidden below 700 px (CSS L5061) | UC-TRE-022 | deliberate: sketch, designed: no percentage; a suggestion carries its reason (`REFERENCE`, `DATE`) and the days between |
| Ledger row "ERP · CUENTA POR COBRAR", "{numero} · {cliente}", "Acción sugerida: aplicar cobro y conciliar." (L5340) | UC-TRE-021, UC-TRE-011 | deliberate: sketch, designed: the book items are the journal lines on the bank's ledger account, a receipt's among them (BR-TRE-011); a receivable not yet collected is not a book item of the bank, and collecting it is UC-SAL-009, not an action of the reconciliation |
| Bank row "BANCO · 05/09/2026", "PAGO PROVEEDOR · {monto}", "Referencia de transferencia detectada." (L5343) | UC-TRE-020, UC-TRE-022 | deliberate: sketch, designed: the reference compared with the payment's cheque or transfer number, read through `treasury.api.BookItemDetails` |
| Every match pairs a bank row with an ERP row (L5338-5345) | UC-TRE-011 A5, UC-TRE-014 | deliberate: not in the sketch, built with 10a-2 (the user's decisions of 2026-11-27): two or more book items adding up to zero matched with no line, "Conciliar sin línea del banco", shown under "Conciliadas" as "Sin línea del banco: las partidas se compensan"; free for `bank.reconcile` only within one document chain (one entry's lines, a deposit and its corrections, a receipt and its returns), any other set with `bank.approve` too (BR-TRE-011); the report lists such matches apart, "Partidas compensadas sin línea del banco" (`offsetMatches`) |
| Ledger row "ERP · CUENTA POR PAGAR", "{documento} · {proveedor}", "Acción sugerida: relacionar pago existente; no duplicar partida." (L5345) | UC-TRE-021, UC-TRE-011 | deliberate: sketch, designed: a posted supplier payment is a book item matched as it is; an unpaid invoice is not a book item of the bank |
| No close, no state, no report, no reopen | UC-TRE-013, UC-TRE-014, UC-TRE-024 | deliberate: sketch, designed: the month closes when bank and books agree, matched items are then locked against voids (BR-TRE-012, BR-TRE-013), the report, the reopening by another person |
| No discard of a line, no record from a line | UC-TRE-025, UC-TRE-012, UC-TRE-015, UC-POS-010 A1, UC-SAL-011 A1 | deliberate: sketch, designed (BR-TRE-009, BR-TRE-015); since 10a-2 (built 2026-11-27) a pending line also offers "Corregir depósito de caja" above zero (UC-POS-010 A1) and "Cheque devuelto" below zero (UC-SAL-011 A1), each recorded and matched with the line at once (BR-TRE-016) |
| Entry points: menu "Conciliación Bancaria" (`MENU22` L6374, group "Tesorería y Bancos", built by `buildMenu22` L6383), home step "04 Bancos" (L5218), "Ver conciliación" (L5328), step "06 Control" (L5778), button "Conciliación bancaria" (L5916) | UC-TRE-010 | deliberate: sketch, designed: one menu entry "Conciliación bancaria" under "Tesorería y Bancos", shown with `bank.read`, and a link from each bank account's page; the home and control steps are not ported (no home flow screen) |
| Permissions: `bank.view` (TESORERIA, FIN_GER, AUDITOR), `bank.reconcile` (TESORERIA, "Conciliar"), `bank.approve` (FIN_GER) in `PROFILES27` (L6768-6776, `permShort27` L6804); nothing enforces them (L6383, L6713, L6801) | UC-TRE-009..025 | deliberate: sketch, designed: `bank.read` (renamed from `bank.view`), `bank.reconcile` and `bank.approve` with the same holders, enforced on the server (BR-APR-005); `bank.approve` reopens, it approves nothing else |
| `controlCenter()` principle "Conciliación bancaria: relaciona movimientos; no duplica asientos" (L5361); the supplier payment modal's note "La conciliación bancaria relacionará después este movimiento con el estado de cuenta" (`bba18PayInvoice`, L5835; the prototype has no bank movement form) | UC-TRE-011 | same: a match relates; it posts nothing |
| Card sales: the debit rewritten to `112010103` "Tarjetas por liquidar - POS", "Cobro tarjeta pendiente de liquidación" (`postSale38` L10972-10974; the catalogue names it "Clientes tarjetas de credito", L11235; `MAP41.CXC_CARD` L11377); nothing settles it | UC-TRE-015..018 | deliberate: sketch, designed: the card settlement (BR-TRE-014), crediting the `CARD_RECEIVABLES` role's account (the catalogue's name kept, as UC-POS) with the commission to the new role `CARD_FEES` |
| The till's deposit "requires bank conciliation and creates no bank entry" (`deposit38` L10992-10993) | UC-TRE-011, UC-POS-006, UC-POS-010 | deliberate: the deposit posts at once since 7d (BR-POS-002) and is a book item matched here; its state on the session's page read from treasury; since 10a-2 a closed session's deposit the bank credited otherwise is corrected (UC-POS-010, BR-POS-009), the correction a book item too |

---

## Use Cases by Actor

### Finance manager Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-003 | Create a bank account | `POST /api/v1/bank-accounts` | `bank_account.create` | BR-TRE-002, BR-TRE-007, BR-INV-015, BR-APR-005 |
| UC-TRE-004 | Change a bank account | `PATCH /api/v1/bank-accounts/{id}` | `bank_account.update` | BR-TRE-002, BR-TRE-003, BR-TRE-007, BR-TRE-008, BR-INV-015, BR-APR-005 |
| UC-TRE-008 | Void a bank movement | `POST /api/v1/bank-movements/{id}/void` | `bank_movement.void` | BR-TRE-006, BR-TRE-013, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007 |
| UC-TRE-018 | Void a card settlement | `POST /api/v1/card-settlements/{id}/void` | `bank_movement.void` | BR-TRE-014, BR-TRE-013, BR-JRN-014, BR-APR-005, BR-APR-007 |
| UC-TRE-024 | Reopen a reconciliation | `POST /api/v1/bank-statements/{id}/reopen` | `bank.approve` | BR-TRE-012, BR-APR-005 |

### Treasurer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-007 | Record a bank movement | `POST /api/v1/bank-movements` | `bank_movement.create` | BR-TRE-002, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-JRN-001, BR-JRN-003, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-INV-015, BR-APR-005 |
| UC-TRE-009 | Import a bank statement | `POST /api/v1/bank-accounts/{id}/statements` | `bank.reconcile` | BR-TRE-009, BR-TRE-010, BR-TRE-002, BR-TRE-008, BR-APR-005 |
| UC-TRE-011 | Match statement lines with book items | `POST /api/v1/bank-statements/{id}/matches` | `bank.reconcile` | BR-TRE-011, BR-APR-005 |
| UC-TRE-012 | Record a bank movement from a statement line | `POST /api/v1/bank-statements/{id}/lines/{lineId}/movement` | `bank_movement.create` | BR-TRE-015, BR-TRE-011, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-APR-005 |
| UC-TRE-013 | Close a month's reconciliation | `POST /api/v1/bank-statements/{id}/close` | `bank.reconcile` | BR-TRE-012, BR-TRE-011, BR-APR-005 |
| UC-TRE-015 | Record a card settlement | `POST /api/v1/card-settlements` | `bank_movement.create` | BR-TRE-014, BR-TRE-015, BR-TRE-008, BR-COA-007, BR-JRN-013, BR-APR-005 |
| UC-TRE-022 | Suggest matches | `GET /api/v1/bank-statements/{id}/suggestions` | `bank.reconcile` | BR-TRE-011, BR-APR-005 |
| UC-TRE-023 | Remove a match | `DELETE /api/v1/bank-statements/{id}/matches/{matchId}` | `bank.reconcile` | BR-TRE-011, BR-APR-005 |
| UC-TRE-025 | Discard statement lines | `POST /api/v1/bank-statements/{id}/discard` | `bank.reconcile` | BR-TRE-009, BR-APR-005 |

### Accountant Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-028 | Create a cash-flow rubro | `POST /api/v1/cash-flow-rubros` | `cash_flow_map.update` | BR-TRE-017, BR-APR-005 |
| UC-TRE-029 | Change a cash-flow rubro | `PATCH /api/v1/cash-flow-rubros/{id}` | `cash_flow_map.update` | BR-TRE-017, BR-APR-005 |
| UC-TRE-030 | Set an account's rubro | `PUT /api/v1/cash-flow-map/{accountId}` | `cash_flow_map.update` | BR-TRE-017, BR-APR-005 |
| UC-TRE-031 | Clear an account's rubro | `DELETE /api/v1/cash-flow-map/{accountId}` | `cash_flow_map.update` | BR-TRE-017, BR-APR-005 |
| UC-TRE-032 | List the petty-cash funds | `GET /api/v1/petty-cash-funds` | `petty_cash.read` | BR-TRE-019 |
| UC-TRE-033 | See a petty-cash fund | `GET /api/v1/petty-cash-funds/{id}` | `petty_cash.read` | BR-TRE-019 |
| UC-TRE-034 | Create a petty-cash fund | `POST /api/v1/petty-cash-funds` | `petty_cash.configure` | BR-TRE-019 |
| UC-TRE-035 | Change a petty-cash fund or close it | `PATCH /api/v1/petty-cash-funds/{id}` | `petty_cash.configure` | BR-TRE-019, BR-PAY-048, BR-APR-007 |

### Treasurer: cash-flow planning Use Cases (slice 14g)

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-036 | List commitments | `GET /api/v1/cash-flow/commitments` | `cash_flow_plan.read` | BR-TRE-021, BR-APR-005 |
| UC-TRE-037 | Create a commitment | `POST /api/v1/cash-flow/commitments` | `cash_flow_plan.update` | BR-TRE-021, BR-TRE-017 |
| UC-TRE-038 | Change a commitment | `PATCH /api/v1/cash-flow/commitments/{id}` | `cash_flow_plan.update` | BR-TRE-021, BR-TRE-017 |
| UC-TRE-039 | Close a commitment | `POST /api/v1/cash-flow/commitments/{id}/close` | `cash_flow_plan.update` | BR-TRE-021 |
| UC-TRE-040 | Move an open item's expected date | `PUT /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` | `cash_flow_plan.update` | BR-TRE-022 |
| UC-TRE-041 | Clear a moved date | `DELETE /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` | `cash_flow_plan.update` | BR-TRE-022 |
| UC-TRE-042 | See the planning settings | `GET /api/v1/cash-flow/settings` | `cash_flow_plan.read` | BR-TRE-023 |
| UC-TRE-043 | Change the minimum reserve | `PUT /api/v1/cash-flow/settings` | `cash_flow_plan.update` | BR-TRE-023 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-TRE-001 | List bank accounts | `GET /api/v1/bank-accounts` | `bank.read` | BR-TRE-003, BR-APR-005 |
| UC-TRE-002 | See a bank account | `GET /api/v1/bank-accounts/{id}` | `bank.read` | BR-APR-005 |
| UC-TRE-005 | List bank movements | `GET /api/v1/bank-movements` | `bank.read` | BR-TRE-004, BR-TRE-006, BR-APR-005 |
| UC-TRE-006 | See a bank movement | `GET /api/v1/bank-movements/{id}` | `bank.read` | BR-TRE-006, BR-APR-005 |
| UC-TRE-010 | List bank statements | `GET /api/v1/bank-statements` | `bank.read` | BR-TRE-009, BR-APR-005 |
| UC-TRE-014 | Bank reconciliation report | `GET /api/v1/reports/bank-reconciliation` | `bank.read` | BR-TRE-012, BR-APR-005 |
| UC-TRE-016 | List card settlements | `GET /api/v1/card-settlements` | `bank.read` | BR-TRE-014, BR-APR-005 |
| UC-TRE-017 | See a card settlement | `GET /api/v1/card-settlements/{id}` | `bank.read` | BR-TRE-014, BR-APR-005 |
| UC-TRE-019 | See a bank statement | `GET /api/v1/bank-statements/{id}` | `bank.read` | BR-TRE-009, BR-TRE-012, BR-APR-005 |
| UC-TRE-020 | List a statement's lines | `GET /api/v1/bank-statements/{id}/lines` | `bank.read` | BR-TRE-009, BR-APR-005 |
| UC-TRE-021 | List a statement's book items | `GET /api/v1/bank-statements/{id}/book-items` | `bank.read` | BR-TRE-011, BR-APR-005 |
| UC-TRE-026 | List the cash-flow rubros | `GET /api/v1/cash-flow-rubros` | `report.read` | BR-TRE-017, BR-APR-005 |
| UC-TRE-027 | The account map | `GET /api/v1/cash-flow-map` | `report.read` | BR-TRE-017, BR-FIN-014, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again.

**The bank account's shape** (`BankAccountResponse`), in every answer:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `name`, `bankName` | Texts |
| `accountType` | `MONETARIA` or `AHORRO` |
| `accountNumber` | Text: digits, spaces and dashes |
| `currency` | `GTQ` |
| `ledgerAccount` | `{ id, code, name, status }` of the account the movements are posted to |
| `active` | Boolean |
| `hasMovements` | Boolean: once true, the ledger account never changes (BR-TRE-002) |
| `statementFormat` | **10a** (built 2026-11-26): the CSV mapping of UC-TRE-009 last saved for the account, or `null` |

### UC-TRE-001: List bank accounts

**Goal:** The user finds a bank account of the company.

**Description:** Returns the company's bank accounts by name by default, with a search and a state filter. An inactive account is listed like any other, with its state (BR-TRE-003). The screen "Cuentas bancarias" shows the table; a row opens the account's page. For a user with `report.read` the table also shows each account's balance, read by the web from the trial balance at level 6 for the current year (UC-FIN-001), as the chart does (review P1); this endpoint carries no balance.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Cuentas bancarias; searches or filters |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-003, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cuentas bancarias" |
| 2 | Web | Sends `GET /api/v1/bank-accounts` |
| 3 | System | Validates the parameters; reads the tenant's bank accounts under RLS with the filters, ordered, one page plus one row, the count, and each one's ledger account |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table (Nombre, Banco, Tipo, Número, Cuenta contable, Estado) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `active` that is not `true` or `false`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search and state** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` and `active` |
| 2 | System | Keeps the accounts whose name, bank or number contain `q`, ignoring case and accents, and the active or inactive ones (BR-TRE-003: an inactive account is listed unless `active=true`) |

#### API Endpoint

`GET /api/v1/bank-accounts`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has a handful). Filter whitelist: `q` (at most 50 characters), `active` (`true` or `false`). Sortable fields: `name`, `bankName`; default `name` ascending, the id last. Both are served by the indexes of "Entities".

**Counts:** plain COUNT under the filters (justified: a handful of rows per company, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). `total` is always present.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193c1a0-2b00-7a10-8c01-000000000k01", "name": "BI Monetaria principal", "bankName": "Banco Industrial",
               "accountType": "MONETARIA", "accountNumber": "000-123456-7", "currency": "GTQ",
               "ledgerAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A.", "status": "ACTIVE" },
               "active": true, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 2 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-001-01 | List on screen | The two seeded bank accounts of the first company | Open "Cuentas bancarias", search "BAC" | The table lists both; the search leaves one | A row opens the account's page | e2e |
| TC-TRE-001-02 | Filters, default order and sort | Three accounts, one inactive, two with the same name at different banks | none; `q` by name, bank and number (with accents); `active=false`; `sort=bankName`; `sort=-name`; `sort=accountNumber`; `size=201`; `foo=1` | Name ascending by default with the id as tie break; the matching rows; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` | `total` counts the matches; the inactive account is listed by default; the ledger account's code and status present | api |
| TC-TRE-001-03 | Tenant isolation | Bank accounts in tenants A and B | `GET /bank-accounts` as a user of B | Only B's | A's names do not show; `total` counts B's | api |
| TC-TRE-001-04 | No permission | A user without `bank.read` | `GET /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |

### UC-TRE-002: See a bank account

**Goal:** The user reads a bank account's data and goes to its movements.

**Description:** Returns the bank account with its ledger account. The page shows the data, "Editar" for a user with `bank_account.update`, its balance and a link "Ver libro mayor" to the general ledger of its ledger account (UC-FIN-001, UC-FIN-003; for a user with `report.read`: the web decides to show them, the report checks the permission itself), the bank movements recorded on it (UC-TRE-005 filtered by the account) and "Registrar movimiento" for a user with `bank_movement.create` (UC-TRE-007). **6c-2 (built 2026-11-23):** the supplier payments posted from it lower its balance and show in its general ledger (they are not bank movements, BR-TRE-004); for a user with `payment.read` the page has "Ver pagos a proveedores" to the supplier payments filtered by the account (UC-PAY-006 with `bankAccountId`); `hasMovements` is also set by its first posted payment (BR-TRE-008). Tested under UC-PAY-009 (TC-PAY-009-02, TC-PAY-009-06). **10a** (built 2026-11-26): the shape gains `statementFormat`, the CSV column mapping saved by the account's last CSV import (UC-TRE-009; `null` until one), an additive field; `hasMovements` is also set by the account's first statement and first card settlement (BR-TRE-008); the page links to the account's statements (UC-TRE-010 filtered by it) for `bank.read`. Tested under UC-TRE-009 (TC-TRE-009-02).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a bank account from the list |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a bank account |
| 2 | Web | Sends `GET /api/v1/bank-accounts/{id}` |
| 3 | System | Reads the bank account under RLS and its ledger account |
| 4 | System | Answers `200` with the bank account's shape and `ETag` |
| 5 | Web | Shows the page and the link to the general ledger of the ledger account |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-accounts/{id}`: synchronous. Answers the bank account's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the shape of the sample of UC-TRE-001.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-002-01 | Page on screen | A seeded bank account; the administrator (the demo tenants have no finance manager user) | Open it from the list | Its data and the link "Ver libro mayor" to its ledger account; "Editar" shown | The link goes to the general ledger of `111020101` | e2e |
| TC-TRE-002-02 | Body, not found and tenant isolation | A bank account of tenant A | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `ledgerAccount` has `id`, `code`, `name`, `status`; no permission gives `403` with `bank.read` | api |

### UC-TRE-003: Create a bank account

**Goal:** The finance manager registers a bank account of the company and ties it to its ledger account.

**Description:** Creates the bank account with its bank, type, number, name and ledger account. The ledger account must be a posting, active asset account (family 1) of the company that no other bank account names (BR-TRE-002). The currency is quetzales.


**Revision 14b-5** (2026-12-11; BR-PAY-042): the body may carry `bankCode`, a code of the list of banks (`org.api.BankInstitutions`: `BI`, `BAC`, `GYT`, `INTERNACIONAL`, `BANRURAL`, `BANTRAB`, `PROMERICA`, `AGROMERCANTIL`, `VIVIBANCO`, `CITIBANK`, `INTERBANCO`, `AZTECA`; provisional, to the treasurer), kept beside the free-text `bankName`; an unknown code is `VALIDATION_FAILED` (`NOT_ALLOWED_VALUE`). Without a code the account cannot pay a supplier by `ACH` or `ELECTRONICO`.
| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Nueva cuenta bancaria" on the list, fills the dialog, "Crear" |

**Preconditions:** Permissions `bank.read` and `bank_account.create`; for the picker of the ledger account, `account.read`.

**Postconditions (Success):** A bank account; an `audit_event` `bank_account.create` with the name, the bank, the number and the ledger account's code.

**Rules:** BR-TRE-002, BR-TRE-007, BR-INV-015, BR-APR-005

**Prototype:** none: the prototype has no bank-account master (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nueva cuenta bancaria": name, bank, type (Monetaria by default), number, and the ledger account picked from the active posting asset accounts; fills it and clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/bank-accounts` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused); checks the ledger account (BR-TRE-002), reading it shared |
| 4 | System | In one transaction: inserts the bank account (the unique indexes refuse a number already used at the bank and a ledger account already named) and the `audit_event` `bank_account.create` |
| 5 | System | Answers `201` with the bank account, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se creó la cuenta bancaria." and opens its page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.create` |
| 2 | Web | A user without it sees no "Nueva cuenta bancaria" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`name`, `bankName`, `accountNumber`, `ledgerAccountId`), `TOO_LONG`, `INVALID_FORMAT` (`accountNumber` with a character other than digits, spaces and dashes; a UUID), `NOT_ALLOWED_VALUE` (`accountType` outside the two; `currency` other than `GTQ`), `UNKNOWN_FIELD` (`active`, `id` or an unknown field) |

**E3: Ledger account cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-TRE-002, BR-TRE-007, BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account of the company: `REFERENCE_NOT_FOUND`; a grouping account, one that is not an asset account (not family 1), one named by a system role other than `BANK`, or one in the group of the receivables, suppliers or inventory account (BR-TRE-007): `REFERENCE_NOT_ALLOWED`; an inactive account: `REFERENCE_INACTIVE`; an account another bank account already names: `NOT_UNIQUE` on `ledgerAccountId`. All on `ledgerAccountId`. **Since slice 12a stage 3 (built 2026-12-02)** the same `REFERENCE_NOT_ALLOWED` for an account a catalogue node or a product names as inventory, sales or cost, or one in the group of an inventory account one names, the node or product active or not (BR-INV-015; asked through `ledger.api.ControlledAccounts`; the database refuses it too, `bank_account_item_guard`) |

**E4: Number already used at the bank** (at Step 4) `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another bank account of the company has the same bank (ignoring case) and the same number: field error `NOT_UNIQUE` on `accountNumber`. Two requests at once: the unique index refuses the second the same way |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second bank account; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/bank-accounts`: synchronous. **`Idempotency-Key` required.** Body: `name`, `bankName`, `accountType` (default `MONETARIA`), `accountNumber`, `currency` (default `GTQ`, the only value), `ledgerAccountId`. Limits: `name` 1 to 80, `bankName` 1 to 80, `accountNumber` 1 to 30 (digits, spaces, dashes; trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "name": "BAC Monetaria", "bankName": "BAC Credomatic", "accountType": "MONETARIA", "accountNumber": "90-123-456-7",
  "ledgerAccountId": "0193c1a0-2b00-7a10-8c01-000000000a02" }
```

**Sample Response** `201`, `Location: /api/v1/bank-accounts/{id}`, `ETag: "1"`: the bank account with `currency` `GTQ` and `active` true.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-003-01 | Create on screen | The administrator of the second demo company | "Nueva cuenta bancaria", fill the data, pick an account, "Crear" | The notice; the account's page | The account shows in the list; in `finally` it is deactivated, which frees its ledger account and number for the next run (BR-TRE-002) | e2e |
| TC-TRE-003-02 | Created with audit | An active posting asset account | The sample request | `201`, `Location`, `ETag: "1"` | `currency` `GTQ`, `accountType` `MONETARIA`, active; one `audit_event` `bank_account.create` with name, bank, number and ledger account code in `after` | api |
| TC-TRE-003-03 | Validation | A bank account at the same bank with number `90-123-456-7` on account `111020102`; a grouping account, an inactive account, a liability account | Number `12 AB`; `accountType` `CORRIENTE`; `currency` `USD`; `"active": false`; the same number at the same bank in other case; a ledger account that is grouping, inactive, a liability, already named, unknown | `400 VALIDATION_FAILED` for each | `INVALID_FORMAT`, `NOT_ALLOWED_VALUE` twice, `UNKNOWN_FIELD`, `NOT_UNIQUE` on `accountNumber`, then on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED` twice, `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`; nothing saved | api |
| TC-TRE-003-04 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one bank account; then `422 IDEMPOTENCY_KEY_REUSED` | One bank account | api |
| TC-TRE-003-05 | No permission | A user with `bank.read` only | `POST /bank-accounts` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank_account.create` | api |
| TC-TRE-003-06 | A controlled ledger account | The chart with the system roles of the demo (cash `111010101`, bank `111020101`, receivables `112010102`, inventory `113010201`, IVA credit `112020101`) | Ledger account `111010101`; `112010102`; `112010103` (beside receivables); `112020101` (IVA credit); then `111020101` (the bank role) and, as the owner, an insert on `113010201` | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` for the first four; `201` for the bank role's account; the database refuses the insert | Nothing written by the refusals | api |
| TC-TRE-003-07 | An item's controlled account (E3, slice 12a stage 3) | A product naming 113020101 as inventory and another naming 112040104 as inventory | Create with 113020101; with 112040105 (beside the second); with 111020104; as the owner, insert one on 112040106 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` twice; `201`; the database refuses the insert (`bank_account_item_guard`) | Tested in `purchasing`, which sees inventory and treasury | api |
| TC-TRE-003-08 | A node's sales account for a branch (E3, T-PRICE stage 4, R-21 b) | As TC-TRE-003-07; as the owner, a node naming 111020105 for a branch (an asset account only the owner can name there: the application refuses one outside the income family, and a bank's ledger account is an asset one, BR-TRE-002) | Create with 111020105; as the owner, insert one on 111020105 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId`; the database refuses the insert (`bank_account_item_guard`, BR-INV-015) | Tested in `purchasing` | api |

### UC-TRE-004: Change a bank account

**Goal:** The finance manager corrects a bank account or takes it out of use.

**Description:** Changes any of the name, bank, type, number, ledger account and the active flag. The currency is not changeable (quetzales only, BR-TRE-002) and is refused as an unknown field. A bank account is never deleted: it is deactivated (BR-TRE-003) and stays in the list. The same rules as at creation apply to a ledger account that is changed. The movements already posted to the old ledger account stay there: the link is only the pointer to read them.


**Revision 14b-5** (2026-12-11; BR-PAY-042): `bankCode` is changeable as `bankName` is (null clears it); the response carries it.
| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" on the account's page, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `bank.read` and `bank_account.update`.

**Postconditions (Success):** The bank account changed, `version` one higher; an `audit_event` `bank_account.update` with the name and the changed fields before and after.

**Rules:** BR-TRE-002, BR-TRE-003, BR-TRE-007, BR-TRE-008, BR-INV-015, BR-APR-005

**Prototype:** none (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the account's data; changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/bank-accounts/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-TRE-003 step 3 (no field can be `null`) |
| 4 | System | In one transaction: locks the bank account where the id and the version match; updates it; inserts the `audit_event` |
| 5 | System | Answers `200` with the bank account and the new `ETag` |
| 6 | Web | Shows "Se guardó la cuenta bancaria." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_account.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the account, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, number used, ledger account cannot be used** (at Step 3) [api] `VALIDATION_FAILED` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E2 to E4 for the fields that can change (BR-INV-015 too, since slice 12a stage 3); `currency` gives `UNKNOWN_FIELD`; a field that is `null` gives `REQUIRED`; keeping the same ledger account is not a clash with itself; an inactive account's new ledger account may be shared with another inactive account without movements, never with one that has movements (`NOT_UNIQUE`) |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A bank account with movements keeps its ledger account** (at Step 4) [api] `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (BR-TRE-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `ledgerAccountId` other than the stored one on a bank account with `hasMovements`: answers `409`; nothing changes; the database guard refuses it too. **6c-2 (built):** a posted supplier payment sets `hasMovements` too (BR-TRE-008); a bank account with only pending payments can still change its ledger account or be deactivated, and those payments' approval is then refused (UC-PAY-009 E6, E7); tested under UC-PAY-009 (TC-PAY-009-06). **7b-1** (designed with UC-SAL, built with it): a cash sale received on the bank account sets `hasMovements` as well (BR-TRE-008 as revised; UC-SAL-003 A6, tested by TC-SAL-003-05). **7b-2** (designed with UC-SAL, 2026-11-25): so does a customer's receipt into it (UC-SAL-009 A3, tested by TC-SAL-009-03). **7d** (built with UC-POS, 2026-11-26): so does a cash session's deposit into it (UC-POS-004 step 5, tested by TC-POS-004-02); the web's E6 text names the deposits too |
| 2 | Web | The dialog shows the ledger account read-only on such an account |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the bank account as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate or reactivate** (at Step 1) (BR-TRE-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Desactivar" or "Activar" sends `{ "active": false }` or `{ "active": true }`; an inactive account stays in the list with its state; closing it frees its number for another account and, when it has no movements, its ledger account too (BR-TRE-002); reactivating it is refused with `NOT_UNIQUE` while another active account holds either |

#### API Endpoint

`PATCH /api/v1/bank-accounts/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version). Body: any of `name`, `bankName`, `accountType`, `accountNumber`, `ledgerAccountId`, `active`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "name": "BAC Monetaria operaciones", "active": true }
```

**Sample Response** `200`, `ETag: "2"`: the bank account with the new name.

**Error codes:** `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-004-01 | Change on screen | A bank account the spec creates in the second demo company as its administrator (deactivated in `finally`) | "Editar", change the name, "Guardar" | The notice; the page shows the new name | The list shows it | e2e |
| TC-TRE-004-02 | Change and audit | A bank account | `{ "name": "…", "accountNumber": "…" }` | `200`, `version` +1 | One `audit_event` `bank_account.update` with before and after of the changed fields; `{}` and the stored values again give `200` at the same `version` and no event | api |
| TC-TRE-004-03 | Stale and missing `If-Match` | A bank account at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Account unchanged; no audit event | api |
| TC-TRE-004-04 | Deactivate | An active bank account | `{ "active": false }` | `200`, inactive | Still listed and returned by id; a new account may take its ledger account, and then reactivating it is refused with `NOT_UNIQUE` on both fields; there is no endpoint that deletes it; not found for another tenant's id (`404`), no permission `403` with `bank_account.update` | api |
| TC-TRE-004-06 | A bank account with movements | A bank account with a recorded deposit, then deactivated | Change its `ledgerAccountId`; a new bank account on its ledger account; an inactive bank account without movements changed to its ledger account | `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS`; `400 VALIDATION_FAILED` with `NOT_UNIQUE` on `ledgerAccountId` (both) | Its other fields still change; as the owner role, the database refuses the change of ledger account | api |
| TC-TRE-004-07 | A new ledger account that an item controls (E3, slice 12a stage 3) | As TC-TRE-003-07; a bank account on 111020104 without movements | Change it to 113020101; to 112040105; to 111020105; as the owner, to 113020101 | `400` with `REFERENCE_NOT_ALLOWED` on `ledgerAccountId` twice; `200`; the database refuses the update | Tested in `purchasing` | api |
| TC-TRE-004-05 | Validation | Two bank accounts; a grouping account | `currency`; `"accountNumber": null`; the other account's number at the same bank; the other account's ledger account; the grouping account | `400 VALIDATION_FAILED` for each | `UNKNOWN_FIELD`, `REQUIRED`, `NOT_UNIQUE` on `accountNumber`, `NOT_UNIQUE` on `ledgerAccountId`, `REFERENCE_NOT_ALLOWED`; the account unchanged | api |

**The bank movement's shape** (`BankMovementResponse`), in every answer of UC-TRE-005 to UC-TRE-008:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `kind` | `DEPOSITO`, `NOTA_CREDITO_BANCARIA`, `NOTA_DEBITO_BANCARIA` or `TRANSFERENCIA` |
| `bankAccount` | `{ id, name, bankName, active }` of the bank account the movement is recorded on (for a transfer, the one the money leaves) |
| `destinationBankAccount` | The same for the account a transfer pays into; `null` for the other kinds |
| `counterpartAccount` | `{ id, code, name }` of the other side of a deposit or a bank note; `null` for a transfer |
| `date` | ISO date: the day of the movement at the bank and of its entry |
| `amount` | Cents, above zero |
| `bankReference` | The bank's slip, note or transfer number |
| `concept` | Text, the entry's concept |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }` of each dimension value the movement carries, or `null` |
| `status` | `REGISTRADO` or `ANULADO` |
| `entry` | `{ id, number, status }` of its journal entry |
| `reversal` | `{ id, number }` of the entry's reversal once voided, else `null` |
| `voidReason`, `voidedAt`, `voidedBy`, `voidedByName` | Set once voided, else `null`; the name read through the audit module's directory of people |

### UC-TRE-005: List bank movements

**Goal:** The user finds the movements recorded on the company's bank accounts.

**Description:** Returns the bank movements, newest first, in pages, with filters by bank account, dates, kind and state. A transfer is listed under both of its bank accounts when the list is filtered by one. A voided movement is listed with its state. The screen "Movimientos bancarios" (Tesorería y Bancos) shows the table; a bank account's page shows the same list filtered by it (UC-TRE-002).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Movimientos bancarios, or a bank account's page; changes a filter |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-004, BR-TRE-006, BR-APR-005

**Prototype:** none: the prototype has no bank movement (see "Prototype parity").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Movimientos bancarios" |
| 2 | Web | Sends `GET /api/v1/bank-movements` |
| 3 | System | Validates the parameters; reads the tenant's movements under RLS with the filters, ordered, one page plus one row, each with its bank accounts, its other account and its entry's number |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Cuenta bancaria, Tipo, Referencia, Concepto, Entrada, Salida, Estado, Partida); the amount goes under "Entrada" or "Salida" as the movement brings money into or takes it out of the account shown (a transfer is "Salida" on its sending account and "Entrada" on its receiving one); a row opens the movement's page (UC-TRE-006) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed `bankAccountId`, a date that does not parse, `from` after `to`, a `kind` or `status` outside its set: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID`. A `page` whose rows lie past the first 10 000: `400 QUERY_PARAM_INVALID` (a narrower range finds them) |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `from`, `to`, `kind`, `status`; they are kept in the URL |
| 2 | System | `bankAccountId` keeps the movements recorded on that account and the transfers paid into it; `from` and `to` bound the date, both ends included; `kind` and `status` are repeatable |

#### API Endpoint

`GET /api/v1/bank-movements`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `bankAccountId` (UUID), `from` and `to` (dates; no default: all dates), `kind` (repeatable), `status` (repeatable). Sortable fields: `date`, `amount`; default `-date` (date descending, then `id` descending, so the latest recorded comes first inside a day). `date` is served by `bank_movement_date_idx (tenant_id, movement_date, id)`, the account filter by `bank_movement_account_idx (tenant_id, bank_account_id, movement_date, id)` and `bank_movement_destination_idx (tenant_id, destination_bank_account_id, movement_date, id) WHERE destination_bank_account_id IS NOT NULL` (one `OR` of the two, a bitmap of both); `amount` by `bank_movement_amount_idx (tenant_id, amount, id)`.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d0b1-2c00-7a10-8c01-000000000m01", "kind": "DEPOSITO",
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "active": true },
               "destinationBankAccount": null,
               "counterpartAccount": { "id": "…", "code": "111010101", "name": "Caja General" },
               "date": "2026-11-12", "amount": 500000, "bankReference": "BOL-778812", "concept": "Depósito de efectivo",
               "branch": null, "costCenter": null, "businessLine": null, "project": null, "status": "REGISTRADO",
               "entry": { "id": "…", "number": "IN-2026-000001", "status": "POSTED" }, "reversal": null,
               "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-005-01 | List on screen | A deposit the spec records on the first demo bank account (voided in `finally`) | Open "Movimientos bancarios", filter by the bank account | The deposit's row under "Entrada" with its entry's number | The filter is in the URL; a row opens the movement's page | e2e |
| TC-TRE-005-02 | Default order, tie and pages | Five movements on two dates, two on one date | none; `size=2` and `page=2`, `page=3` | Date descending, then id descending | No movement repeated or skipped across pages; `hasNext` true, true, false | api |
| TC-TRE-005-03 | Filters | A deposit and a debit note on account A, a transfer from A to B, a voided deposit on B | `bankAccountId=B`; `kind=TRANSFERENCIA`; `status=ANULADO`; `from` and `to` around one date; `sort=amount` and `sort=-amount` | B's list holds the transfer and the voided deposit; the other filters keep their matches | Two filters narrow together; `amount` ascending and descending with the id as tie break | api |
| TC-TRE-005-04 | Invalid parameters | none | `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `kind=RETIRO`; `status=OTHER`; `sort=concept`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `params.param`; `SORT_FIELD_INVALID` with `allowed` `["date","amount"]`; `PAGE_SIZE_INVALID` | api |
| TC-TRE-005-05 | Tenant isolation | Movements in tenants A and B | `GET` as a user of B, also with `bankAccountId` of A's account | Only B's; nothing for A's account | No id of A appears | api |
| TC-TRE-005-06 | No permission | A user without `bank.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `bank.read` | api |

### UC-TRE-006: See a bank movement

**Goal:** The user reads a bank movement and goes to its entry.

**Description:** Returns the movement with its accounts, its entry and, once voided, its reversal and reason. The page shows the data, a link to the entry (for a user with `journal.read`), and "Anular movimiento" for a user with `bank_movement.void` while it is `REGISTRADO` (UC-TRE-008), disabled for its recorder with "Usted registró este movimiento: debe anularlo otra persona." (BR-APR-007, UC-TRE-008 E8).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a movement from a list, or follows the link of its entry (UC-JRN-003) |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-006, BR-APR-005

**Prototype:** none (see "Prototype parity").

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a movement |
| 2 | Web | Sends `GET /api/v1/bank-movements/{id}` |
| 3 | System | Reads the movement under RLS with its bank accounts, its other account, its dimension values and its entry |
| 4 | System | Answers `200` with the movement's shape and `ETag` |
| 5 | Web | Shows kind, date, bank account (and the receiving one for a transfer), amount, the bank's reference, concept, the other account, the dimensions it carries, the state, the entry's number as a link, and for a voided movement its reason, who voided it and when, and the reversal's number |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-movements/{id}`: synchronous. Answers the movement's shape. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`: the item of UC-TRE-005's sample.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-006-01 | Page on screen | A transfer the spec records as the finance manager between the two demo bank accounts (voided in `finally` by the administrator: its recorder cannot void it, BR-APR-007) | Open it from the list | Kind, both bank accounts, amount, reference, the entry's number `TB-…` as a link | The link opens the entry (UC-JRN-003) | e2e |
| TC-TRE-006-02 | Body, not found and tenant isolation | A deposit of tenant A carrying a branch | `GET` it (`200`, `ETag`); as a user of B; a random id; `abc` | `200` with the whole shape; `404 RESOURCE_NOT_FOUND` each time | `entry` has `id`, `number`, `status`; `branch` has code and name; `reversal` null; no permission gives `403` with `bank.read` | api |

### UC-TRE-007: Record a bank movement

**Goal:** The treasurer records what the bank did on an account of the company, and it is in the books at once.

**Description:** Records a deposit, a bank credit note, a bank debit note or a transfer between two of the company's bank accounts (BR-TRE-004), and posts its journal entry in the same transaction through `ledger.api.Postings` (BR-TRE-006, ADR-0016). A deposit or a credit note posts `IN` (debit the bank account's ledger account, credit the other account); a debit note posts `EG` (debit the other account, credit the bank account); a transfer posts `TB` (debit the receiving bank account, credit the sending one). Line 1 of the entry is always the bank account the movement is recorded on, line 2 the other side. The other account of a deposit or a note is any active posting account except a bank account's, those the system roles name (cash aside) and those beside a receivables, suppliers or inventory account (BR-TRE-005). The movement's dimension values go on both lines; each line must carry the values its account requires (BR-JRN-013). The movement has no number of its own: the entry's number and the bank's reference identify it. It needs no approval.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar movimiento" on the list or on a bank account's page, fills the dialog, "Registrar" |

**Preconditions:** Permissions `bank.read` and `bank_movement.create`; for the pickers, `account.read` (the other account) and `dimension.read` (the dimension values). An open accounting period for the date.

**Postconditions (Success):** A movement `REGISTRADO`; its journal entry `POSTED` with origin `TREASURY`, the document `BANK_MOVEMENT` and purpose `MAIN`, the next number of its type and year, `reference` the bank's reference; the bank account (both, for a transfer) marked as having movements (BR-TRE-002); an `audit_event` `bank_movement.create` and the ledger's `journal_entry.post`.

**Rules:** BR-TRE-002, BR-TRE-004, BR-TRE-018, BR-TRE-005, BR-TRE-006, BR-INV-015, BR-JRN-001, BR-JRN-003, BR-JRN-004, BR-JRN-011, BR-JRN-013, BR-JRN-014, BR-PER-004, BR-NUM-001, BR-APR-005

**Prototype:** none: no screen or function records a bank movement (see "Prototype parity"). The nearest are the supplier payment (`bba18PostPayment` L5837: date, amount, bank, method, reference required, "El período del pago no está abierto.", entry `EG`) and the customer receipt (L1049, entry `IN`), whose shape this follows.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the movement's reference is claimed in the bank reference registry (`treasury.api.BankReferences`, BR-TRE-018) on its bank account as its kind (`DEPOSITO`, `NOTA_CREDITO` for a credit note, `NOTA_DEBITO` for a debit note, `TRANSFERENCIA`), and a transfer's on its destination account too, after the validation and before the entry (E8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Registrar movimiento": bank account (the page's, when opened from a bank account), kind (Depósito by default), date (today), amount, the bank's reference, concept, and either the other account or, for a transfer, the receiving bank account; then sucursal, centro de costo, línea de negocio and proyecto, prefilled from the other account's defaults (BR-DIM-002); fills it and clicks "Registrar" |
| 2 | Web | Sends `POST /api/v1/bank-movements` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; the fields of the kind; unknown fields refused) |
| 4 | System | In one transaction: reads the bank account (and the receiving one), locked shared in id order, and checks each is the company's and active, and that a transfer's two differ (BR-TRE-004); reads the other account locked shared and checks it (BR-TRE-005); checks the dimension values are the company's |
| 5 | System | Posts the entry through `Postings.post` (UC-JRN-001's checks and SQL: the accounts posting and active, the dimensions each line requires and their state, the period of the date open under a shared lock, the next number of `IN`, `EG` or `TB` for the year); inserts the movement `REGISTRADO` with its entry (a trigger marks its bank accounts as having movements); inserts the `audit_event` `bank_movement.create` (kind, bank account, amount, the bank's reference, the entry's number) |
| 6 | System | Answers `201` with the movement, `Location` and `ETag` |
| 7 | Web | Closes the dialog, shows "Se registró el movimiento <número de partida>." and opens the movement's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.create` |
| 2 | Web | A user without it sees no "Registrar movimiento" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`kind`, `bankAccountId`, `date`, `amount`, `bankReference`, `concept`; `counterpartAccountId` for a deposit or a note; `destinationBankAccountId` for a transfer), `INVALID_FORMAT` (a date, a UUID, an amount that is not an integer), `OUT_OF_RANGE` (`amount` below 1 or above 1 000 000 000 000, with `min` and `max`), `TOO_LONG` (`bankReference` over 30, `concept` over 200), `NOT_ALLOWED_VALUE` (`kind` outside the four), `UNKNOWN_FIELD` (`counterpartAccountId` on a transfer, `destinationBankAccountId` on the other kinds, `status`, `id` or an unknown field) |

**E3: Bank account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId` or `destinationBankAccountId`: `REFERENCE_NOT_FOUND` for an id that is not a bank account of the company, `REFERENCE_INACTIVE` for an inactive one; a transfer to the same account: `NOT_ALLOWED_VALUE` on `destinationBankAccountId` |

**E4: The other account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-005, BR-INV-015). Since slice 14h (2026-12-11; the user's N-9 b1) the accounts of the tax roles a payment to SAT debits (BR-TAX-026: `VAT_DEBIT` and the five tax roles) are refused through the same clause, as any role's account; one beside them that no role names stays allowed (TC-TRE-007-14)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `counterpartAccountId`: `REFERENCE_NOT_FOUND` for an id that is not an account of the company; `REFERENCE_NOT_ALLOWED` for a grouping account, the ledger account of any bank account of the company (active or not), an account a system role other than `CASH` names (**7d**, built 2026-11-26, the user's decision: any system role, the cash account included, so cash reaches a bank only through a cash session's deposit, UC-POS-004; BR-TRE-005 as revised; tested under UC-POS-004, TC-POS-004-11), or an account in the group (same parent) of the account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names, and, since slice 12a stage 3 (built 2026-12-02), an account a catalogue node or a product names as inventory, sales or cost or in the group of one it names as inventory, the node or product active or not (BR-INV-015, BR-TRE-005 as widened; the application's alone, as the group clause); `REFERENCE_INACTIVE` for an inactive account. A dimension id that is not a value of its kind in the company: `REFERENCE_NOT_FOUND` on `branchId`, `costCenterId`, `businessLineId` or `projectId` |
| 2 | Web | The picker offers active posting accounts and leaves out the bank accounts' and the system roles' (cash aside); a refusal reads "Esta cuenta no se puede usar en un movimiento bancario" |

**E5: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-PER-004, BR-JRN-004, BR-JRN-011, BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged: no period for the date (`409`), the period closed (`409`, `year` and `month`), the bank account's ledger account inactive (`422`, its code), a line without a value its account requires or with an inactive value (`422`, `line` 1 for the bank account and 2 for the other side). Nothing is saved and no number is taken Since slice 13b: recorded from a bank statement line, the document stays in its month and a closed month refuses it (UC-JRN-001 A-late step 3); otherwise its entry posts today in the current month, the document keeping its date (BR-JRN-018). |
| 2 | Web | Shows the ledger's message for the code in the dialog and keeps the values |

**E6: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: the same key with the same body answers the stored `201` again, with no second movement and no second entry |

**E7: Waited too long for a lock** (at Step 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-JRN-001 E16 (a close of the period holds it): `503` with `Retry-After`; nothing is saved |

**E8: Bank reference already used** (at Step 5, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reference (compared upper-cased without spaces, a cheque's without its leading zeros) is held on the bank account, or a transfer's destination, as the same kind, by another live document of any module: `409` with `params.documentType` and `params.documentId`; nothing is saved |

#### Alternative Flows

**A1: A transfer between own accounts** (at Step 1) (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Transferencia entre cuentas propias": the other account gives way to "Cuenta destino", the other active bank accounts of the company |
| 2 | System | Posts `TB`: line 1 credits the sending bank account's ledger account, line 2 debits the receiving one's; both bank accounts are marked as having movements |

**A2: A debit note** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Nota de débito bancaria" (a fee, a charge) and picks the expense account |
| 2 | System | Posts `EG`: line 1 credits the bank account, line 2 debits the other account. A fee's IVA is not split: the whole amount goes to the account picked (the accountant's question on bank fees' IVA is open) |

#### API Endpoint

`POST /api/v1/bank-movements`: synchronous. **`Idempotency-Key` required** (it posts an entry: a retry must not post twice). Body: `kind`, `bankAccountId`, `date`, `amount` (cents), `bankReference` (1 to 30, trimmed), `concept` (1 to 200, trimmed), `counterpartAccountId` (deposit and notes) or `destinationBankAccountId` (transfer), and optionally `branchId`, `costCenterId`, `businessLineId`, `projectId`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "NOTA_DEBITO_BANCARIA", "bankAccountId": "0193c1a0-2b00-7a10-8c01-000000000k01", "date": "2026-11-30",
  "amount": 4500, "bankReference": "ND-30112026", "concept": "Comisión por manejo de cuenta",
  "counterpartAccountId": "0193a5c2-8a00-7b10-9c01-0000000006c2", "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c01" }
```

**Sample Response** `201`, `Location: /api/v1/bank-movements/{id}`, `ETag: "1"`: the movement's shape with `status` `REGISTRADO` and `entry` `{ "number": "EG-2026-000001", "status": "POSTED" }`.

**Error codes:** `VALIDATION_FAILED` (400), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

**7d** (built 2026-11-26): from the build of 7d the cash account is refused as the other side (E4), so TC-TRE-007-01 and TC-TRE-007-02 deposit against another account ("Depósitos en tránsito"), and TC-TRE-007-06 expects `REFERENCE_NOT_ALLOWED` for the cash account too; the new case is UC-POS-004's (TC-POS-004-11).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-007-01 | Record on screen | The treasurer of the first demo company; an open period | "Registrar movimiento", a deposit of Q5,000.00 against cash with a reference, "Registrar" | The notice with the entry's number; the movement's page | The movement shows on the bank account's page; in `finally` it is voided as the finance manager | e2e |
| TC-TRE-007-02 | A deposit posts its entry | An active bank account on `111020101`; the cash account | The sample, as a deposit of 500000 against cash | `201`, `Location`, `ETag: "1"` | `REGISTRADO`; the entry `IN-<year>-…` is `POSTED`, origin `TREASURY`, `reference` the bank's reference, `document` the movement; line 1 debits `111020101` 500000, line 2 credits cash; the bank account's `hasMovements` true; one `bank_movement.create` and one `journal_entry.post` | api |
| TC-TRE-007-03 | Each kind's sides and type | Two active bank accounts; an income and an expense account | A credit note; a debit note; a transfer | `201` each | `IN` debit bank / credit income; `EG` debit expense / credit bank; `TB` debit the receiving ledger account / credit the sending one, line 1 the sending; both accounts of the transfer marked | api |
| TC-TRE-007-04 | Validation | none | Each missing field; `amount` 0 and 1 000 000 000 001; `kind` `RETIRO`; a 31-character reference; `counterpartAccountId` on a transfer; `destinationBankAccountId` on a deposit; `"status": "ANULADO"` | `400 VALIDATION_FAILED` each | The field codes of E2 on their fields; every error in one answer; nothing saved | api |
| TC-TRE-007-05 | Bank accounts that cannot be used | An inactive bank account; another tenant's | Record on each; a transfer to the same account | `400 VALIDATION_FAILED` | `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` on `destinationBankAccountId`; nothing saved | api |
| TC-TRE-007-06 | The other account (BR-TRE-005) | The accounts the system roles name; a bank account's ledger account (an inactive bank account's too); a grouping account; another receivables and another suppliers account beside the role's; an inactive account; the cash account; deposits in transit | A deposit against each | `400 VALIDATION_FAILED` with `REFERENCE_NOT_ALLOWED` for the roles (receivables, suppliers, inventory, IVA, sales), the bank ledger accounts, the grouping account and the two siblings, `REFERENCE_INACTIVE` for the inactive one; `201` for cash and for deposits in transit | Nothing saved for the refusals; an unknown dimension id gives `REFERENCE_NOT_FOUND` on its field | api |
| TC-TRE-007-07 | The ledger refuses | A closed period, and since slice 13b the current month closed too (refused for the current month: a closed month alone posts late, BR-JRN-018); a month with no period; an expense account that requires a cost centre; an inactive cost centre | A movement on each | `409 JRN_PERIOD_CLOSED`, `409 JRN_PERIOD_MISSING`, `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2, `422 JRN_LINE_DIMENSION_INACTIVE` | No movement, no entry, no number taken (the next movement takes the number the refused one would have) | api |
| TC-TRE-007-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice; then `422 IDEMPOTENCY_KEY_REUSED` | One movement and one entry | api |
| TC-TRE-007-09 | Tenant isolation and no permission | Tenants A and B | As B, a movement on A's bank account and against A's account; as a user with `bank.read` only | `400` with `REFERENCE_NOT_FOUND` on both fields; `403 AUTH_FORBIDDEN` with `bank_movement.create` | Nothing saved in A | api |
| TC-TRE-007-10 | The database keeps the movement and its entry together | A recorded deposit | As the owner role: a movement whose entry does not exist or names another document; a movement `ANULADO` whose entry is `POSTED`; a change of the amount, the kind or the bank account; a delete; the movement's entry voided alone by SQL, with a proper reversal; an entry inserted with the document of a movement that does not exist, or of a voided movement whose entry it is not | The database refuses each at commit or at once | The deferred checks (the movement's and the journal's side) and the guard name the failure; the entry stays `POSTED`; no delete grant for the application role | api |
| TC-TRE-007-11 | The other side an item controls (E4, slice 12a stage 3) | A product naming 411010202 as sales, 511010101 as cost and another 112040104 as inventory | A bank debit note against 511010101; 411010202; 112040102 (beside the inventory account); 612010110 | `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` three times; `201` | Tested in `purchasing` | api |
| TC-TRE-007-12 | A reference once per bank account and kind (E8, BR-TRE-018) | A live deposit `B-100` on account A; a live receipt by `DEPOSITO` `B-101` into A | A deposit `b-1 00` on A (the same key); a deposit `B-101` on A; a credit note `B-100` on A; a deposit `B-100` on B; a transfer `TR-5` from B to A, then a transfer `TR-5` from A to B; void the first deposit, then a deposit `B-100` on A | `409 TRE_REFERENCE_DUPLICATE` twice; `201` (another kind); `201`; `201`, then `409` (the first one's claim on its destination A); `200`, `201` | Both accounts' `TRANSFERENCIA` claims of the first transfer live | api |
| TC-TRE-007-13 | The registry's backfill claims each live reference once (BR-TRE-018) | A scratch database before `V20261211130000` with, in one company, a deposit `DEP-1` and a later receipt by `DEPOSITO` `dep-1` on account A, a transfer `TR-1` A to B, a voided deposit, a voided cheque `00123`, a rejected `ACH`, a posted `ELECTRONICO` `E 1`, a legacy `TRANSFERENCIA` payment, a voided and a cheque receipt; another company's deposit `DEP-1` | Run the migrations | The deposit's, the voided cheque's (`123`), the electronic payment's (`E1`) and the transfer's two claims (A and B) only; the receipt's duplicate unclaimed; the other company's claim | FORCE back on the five documents' tables, the registry forced with its guard | api |
| TC-TRE-007-14 | The tax roles' accounts (E4, slice 14h; BR-TRE-005 as widened by the user's N-9 b1) | A debit note against 211020209 before any role names it; then `VAT_DEBIT`, `ISR_PAYABLE`, `ISR_ANNUAL_PAYABLE`, `ISR_PREPAYMENT`, `ISO_PAYABLE` and `VAT_SPECIAL_WITHHELD` named on 211020201, 211020202, 211020205, 112020103, 211020209 and 211020206 | A debit note against each; one against 211020203 "ISR empleados", which no role names | `201` before; `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId` six times; `201` | The role clause and `bank_movement_guard` refuse them with no change of their own | api |

### UC-TRE-008: Void a bank movement

**Goal:** A person other than the one who usually records movements cancels one recorded by mistake, without erasing it.

**Description:** Voids the movement and reverses its entry in the same transaction, through `ledger.api.Postings.voidFor` (BR-TRE-006, BR-JRN-014): the reversal is dated like the entry, so a closed period refuses the void (the period is reopened first, UC-PER-004). The movement stays listed as `ANULADO` with its reason; its bank accounts keep their mark of having movements.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular movimiento" on the movement's page, writes the reason and confirms |

**Preconditions:** Permissions `bank.read` and `bank_movement.void`. The user did not record the movement (BR-APR-007). The movement is `REGISTRADO`. The period of its date is open.

**Postconditions (Success):** The movement `ANULADO` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV` (UC-JRN-004's postconditions); an `audit_event` `bank_movement.void` and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-TRE-006, BR-SAL-037, BR-TRE-013, BR-JRN-004, BR-JRN-005, BR-JRN-014, BR-APR-005, BR-APR-007

**Prototype:** none (see "Prototype parity"). The sale's void (`anularVenta` L1018) is the prototype's one document that reverses its entries.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the void releases the movement's references in the bank reference registry (both accounts' for a transfer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular movimiento"; the dialog names the movement and its entry, says the entry will be reversed and the movement stays visible as annulled, and asks for the reason. The user writes it and confirms |
| 2 | Web | Sends `POST /api/v1/bank-movements/{id}/void` with `{ "reason": "..." }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 200 after trimming) |
| 4 | System | In one transaction, locking in this order: the movement (`FOR UPDATE`, where the id matches; the user is not its recorder (E8), then `REGISTRADO` and the version checked); then `Postings.voidFor(BANK_MOVEMENT, id, reason)`, which locks the entry's period shared and checks it is open, takes the next `RV` number, locks the entry and reverses it as UC-JRN-004 step 5; then updates the movement to `ANULADO` with the reason, who and when, raising its version; inserts the `audit_event` `bank_movement.void` (the reason and the reversal's number). A close of the period waits on the shared lock, as for a void from the journal |
| 5 | System | Answers `200` with the movement and the new `ETag` |
| 6 | Web | Shows "Se anuló el movimiento." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.void` |
| 2 | Web | A user without it sees no "Anular movimiento" |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E3: Already voided** (at Step 4) `TRE_MOVEMENT_STATUS_INVALID` (BR-TRE-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is `ANULADO`, also when two voids run at once and the other got there first. Answers `409` with `params.status`; nothing changes |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-004, BR-JRN-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The period of the movement's date is closed. Answers `409` with `year` and `month`; nothing changes and no number is taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |
| 2 | Web | Says the period is closed and, for a user with `period.reopen`, points to the periods screen |

**E5: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 200: `TOO_LONG`; any other field: `UNKNOWN_FIELD`. Answers `400` |
| 2 | Web | The dialog keeps the confirm button disabled until there is a reason |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version does not match and the movement is still `REGISTRADO`. Answers `412` with `params.current` |
| 2 | Web | Reloads the movement |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E8: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007), the user's decision 2026-11-25

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded the movement (`created_by`; `FIN_GER` holds both `bank_movement.create` and `bank_movement.void`), administrator included. Answers `422` with `params.document` `BANK_MOVEMENT`; nothing changes and no number is taken. The database refuses it too (`bank_movement_guard: `voided_by` equal to `created_by``) |
| 2 | Web | For its recorder, the movement's page shows "Anular movimiento" disabled with "Usted registró este movimiento: debe anularlo otra persona." (UC-TRE-006) |

**E9: Matched in a closed reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013), built with increment 10a (2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line of the movement's entry (its bank account's, or for a transfer either one's) is in a live match of a `CERRADO` statement: `Postings.voidFor` asks treasury's `EntryVoidHolds` after locking the entry and refuses. Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes and no number is taken. The database refuses it too (treasury's guard on `journal_entry`). Matched in an `ABIERTO` statement, the void goes on and that match then names a voided entry (UC-TRE-011 A2). Tested under UC-TRE-013 (TC-TRE-013-06). Since slice 13b (BR-TRE-013 as revised by conflict #14, the user 2026-12-08) it refuses only while the reversal would fall on or before that statement's month end: a void across the entry's closed month is dated today (BR-JRN-019), so a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month (TC-TRE-013-18) |
| 2 | Web | Says the month's reconciliation must be reopened first (UC-TRE-024), with a link to it |

**E10: A fee note names the movement** (at Step 4, since slice 15c) `SAL_CUSTOMER_NOTE_FEE_HELD` (BR-SAL-037)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live customer note (the returned cheque's fee, `PENDIENTE` or `CONTABILIZADA`) names the movement: the module that holds it (`treasury.api.BankMovementHolds`, implemented by `sales`) refuses once the movement is locked, before the entry is voided. `409` with `params.note` and `params.status`; nothing changes. The database refuses it too (`bank_movement_fee_hold_tg`). The choice is to refuse, not to withdraw the note's round: the person withdraws or voids the note first |
| 2 | Web | Names the note |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/bank-movements/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version makes a repeat harmless.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Se registró en la cuenta equivocada" }
```

**Sample Response** `200`, `ETag: "2"`: the movement with `"status": "ANULADO"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000004" }`.

**Error codes:** `TRE_MOVEMENT_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409, 10a), `SAL_CUSTOMER_NOTE_FEE_HELD` (409, 15c), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-008-01 | Void on screen | A deposit the spec records as the treasurer; the finance manager | "Anular movimiento", a reason, confirm | The notice; the page reads "Anulado" with the reason and the reversal's number | The list shows it "Anulado"; the treasurer sees no "Anular movimiento" | e2e |
| TC-TRE-008-02 | Void and its reversal | A deposit at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `ANULADO`, `voidReason`, `voidedBy`; the entry `VOIDED` with a reversal `RV` on its date whose lines mirror it; one `bank_movement.void`, one `journal_entry.void`, one `journal_entry.post`; the bank account keeps `hasMovements` | api |
| TC-TRE-008-03 | Closed period, already voided, two at once | A deposit in a closed period, and since slice 13b the current month closed too (refused for it), then the current month reopened (`200`, the reversal dated today, BR-JRN-019); a voided movement; a deposit voided by two requests at once | `POST` each | `409 JRN_PERIOD_CLOSED` (nothing changes, no number taken); `409 TRE_MOVEMENT_STATUS_INVALID` with `status` `ANULADO`; one `200` and one `409 TRE_MOVEMENT_STATUS_INVALID` or `412` | One reversal only | api |
| TC-TRE-008-04 | A void and a close at the same moment | A deposit in an open period; since slice 13a its bank account's statement of the month closed with the deposit outstanding, so BR-PER-008's check 2 passes | A void and a close of its period together | The close passes; the void succeeds either way: before the close, reversed on the movement's date; after it, since slice 13b, dated today (BR-JRN-019). Before 13b the void after the close got `409 JRN_PERIOD_CLOSED` | No half-done void: the movement `ANULADO` and its entry `VOIDED` | api |
| TC-TRE-008-05 | Body and versions | A deposit at version 1 | No reason; `"   "`; 201 characters; an extra field; `If-Match: "2"`; no header | `400` (`REQUIRED`, `REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`); `412` with `current` 1; `428` | Movement unchanged | api |
| TC-TRE-008-06 | Tenant isolation and no permission | A deposit of tenant A | `POST` as a user of B with `bank_movement.void`; as the treasurer (`bank_movement.create` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank_movement.void` | Nothing changes | api |
| TC-TRE-008-07 | The recorder cannot void it (E8, BR-APR-007) | A deposit recorded by the finance manager (`bank_movement.create` and `bank_movement.void`) | The finance manager voids it; then another person with `bank_movement.void` | `422 JRN_VOID_BY_AUTHOR` with `document` `BANK_MOVEMENT`; then `200` | After the refusal the movement `REGISTRADO` at version 1, its entry `POSTED`, no `bank_movement.void` | api |
| TC-TRE-008-09 | A fee note names the movement (E10; slice 15c) | A bank debit note a pending fee note names | The movement's void; the note posted, again; as the owner role, the void's `UPDATE` | `409 SAL_CUSTOMER_NOTE_FEE_HELD` twice; refused at commit with "a live customer note" | The movement `REGISTRADO`, its entry live | api |
| TC-TRE-008-08 | The database refuses the recorder's void (BR-APR-007) | A recorded deposit | As the owner role, the void's `UPDATE` (`ANULADO`, reason, time, version + 1) with `voided_by` = `created_by`; the same with another user id | The first refused naming BR-APR-007; the second gets past the guard (rolled back) | `bank_movement_guard` | api |

### Bank statements and their reconciliation (increment 10a)

Designed 2026-11-26 from the list the user approved that day, built 2026-11-26 (backend) and 2026-11-27 (web); the prototype's screen is a sketch, designed here, not ported ("Prototype parity", "Conciliación bancaria"). Shapes shared by UC-TRE-009 to UC-TRE-025:

**The statement's shape** (`BankStatementResponse`), the answer of UC-TRE-009, UC-TRE-013, UC-TRE-019, UC-TRE-024 and UC-TRE-025, and an item of UC-TRE-010:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3. `version` rises with every import, match, removal, discard, movement or settlement recorded from a line, close and reopen of the statement |
| `bankAccount` | `{ id, name, bankName, active }` |
| `year`, `month` | The calendar month the statement covers |
| `status` | `ABIERTO`, `CERRADO` or `DESCARTADO` (BR-TRE-009, BR-TRE-012) |
| `openingBalance` | Cents: the account's first statement's, as given at its first import; any other's, the previous statement's `closingBalance` once that one is `CERRADO`, else `null` |
| `linesTotal` | Cents: the sum of the live `MOVIMIENTO` lines (not the `SALDO_INICIAL` line) |
| `lineCount`, `unmatchedCount`, `discardedCount` | The live lines (the opening line included), those still `PENDIENTE`, and the discarded ones |
| `closingBalance` | Cents, the bank's final balance typed at the close; `null` while `ABIERTO` |
| `bookBalance` | Cents: the balance of the bank account's ledger account at the month end, read now while `ABIERTO`, frozen at the close |
| `outstanding` | `{ bookDebits, bookCredits, bankCredits, bankDebits }` in cents: the unmatched book items dated on or before the month end (debits, deposits in transit; credits, cheques and payments not yet cleared), and the unmatched statement lines of the account up to this statement (credits, money the bank took in that the books lack; debits, money it took out). Live while `ABIERTO`, frozen at the close |
| `lastBalance`, `difference` | Cents: the running balance of the month's last line (by date, batch, position) when the lines carry balances, and `lastBalance − (openingBalance + linesTotal)`: not zero when a line is missing or wrong; each `null` when the lines carry no balance or the opening is not known. Once `CERRADO`, `lastBalance` is the `closingBalance` typed and `difference` 0. (The book side needs no difference of its own: with every match balanced, the book balance less the outstanding book items plus the outstanding bank lines always equals the opening plus the lines, BR-TRE-012) |
| `previous` | `{ id, year, month, status }` of the previous month's statement, or `null` for the account's first |
| `canMatch` | Boolean: `ABIERTO` and the previous `CERRADO` or none (BR-TRE-011) |
| `closedAt`, `closedBy`, `closedByName` | The last close, else `null` |
| `reopenings` | `[{ at, by, byName, reason }]`, oldest first; empty when never reopened |

**The line's shape** (`StatementLineResponse`): `id`, `statementId`, `kind` (`MOVIMIENTO`, `SALDO_INICIAL`), `batch` (1 for the first import of the statement, then 2, 3, …) and `position` (from 1 in its batch), `date`, `description`, `reference` (each `null` when empty), `amount` (signed cents), `balance` (cents or `null`), `status` (`PENDIENTE`, `CONCILIADA`, `DESCARTADA`), `match` (`{ id, statementId, year, month }` of the live match it is in, the statement it was made in, else `null`), `discardReason`, `discardedAt`, `discardedBy` (`null` unless discarded).

**The book item's shape** (`BookItemResponse`): `entryId`, `lineNo`, `entryNumber`, `date`, `type` (`IN`, `EG`, `TB`, `CO`, `VE`, `DI`, …), `origin` (`MANUAL`, `TREASURY`, `PURCHASING`, `SALES`), `document` (`{ type, id }` or `null` for a manual entry), `chain` (since the 10a-2 fix round, 2026-11-27: `{ type, id }` of the head of the document chain the item belongs to, read through `treasury.api.BookItemChains`: a cash deposit for itself and its corrections, a receipt for itself and its returns; an advance's refund (`ADVANCE_REFUND`, BR-PAY-031, slice 14c-1 stage c; its `bankReference` its deposit reference and `party` its advance's supplier, TC-PAY-033-04) is in no chain, nor is the payment that paid its advance: a refund recorded by hand is backed by no bank credit, so matched alone with its payment it needs `bank.approve` (security review of stage c, TC-PAY-033-07); `null` when the item's chain is its own entry; the web tells from it whether a selection of book items alone is one chain, UC-TRE-011 A5), `reference` (the entry's), `bankReference` (the cheque, transfer or slip number the document holds, read through `treasury.api.BookItemDetails`, else `null`), `party` (the supplier's or customer's name the document names, read the same way, else `null`), `concept`, `description` (the line's), `amount` (signed cents: debit less credit), `entryStatus` (`POSTED` or `VOIDED`: a voided one appears inside a match made before its void and, since slice 12e stage 1b, as a pending item when its reversal is dated after it), `counterpartEntryId` (since slice 12e stage 1b, user decision 2026-12-07, conflict #13: a voided entry's reversal or a reversal's original, else `null`; the web tells from it that the entry and its own reversal alone are one chain, UC-TRE-011 A5), `match` (`{ id, statementId, year, month }` or `null`).

**The match's shape** (`BankMatchResponse`): `id`, `version` (1 while live, 2 once removed), `statementId`, `status` (`ACTIVA`, `DESHECHA`), `lines` (`[{ id, statementId, date, reference, amount }]`), `items` (`[{ entryId, lineNo, entryNumber, date, amount, entryStatus }]`), `total` (cents), `createdAt`, `createdBy`, `removedAt`, `removedBy`, `removeReason` (`null` while live).

### UC-TRE-009: Import a bank statement

**Goal:** The treasurer brings the bank's movements of a month for one bank account into the system, from the bank's CSV file or typed in, without importing any line twice.

**Description:** Creates the month's statement of the bank account, or appends to it while it is `ABIERTO` (BR-TRE-009). **How the file travels** (Claude's choice for the user): the browser reads the CSV file, applies the bank account's column mapping, shows a preview of every line with its errors, and sends the lines as JSON (dates ISO, amounts as integer cents built from the decimal text, never through a floating-point number). Reasons: the server never parses an untrusted spreadsheet format (encodings, separators, formula cells), every line is validated with a field error on its own path (`lines[12].date`), no file storage is needed (the presigned upload of `API_CONVENTIONS.md`, section 10, is not built, and the file would be kept for nobody: the lines are the record), and a request holds at most 3 000 lines under the 1 MB JSON limit, more than a month of the company's busiest account. A larger file is split by dates into separate files, each imported on its own, never one day split across two: the dedupe key counts a line's occurrence within one request (BR-TRE-010), so equal lines of one day sent in two requests would be taken as duplicates. For the same reason a genuine second line equal to one already imported (same date, amount and reference: a second Q45 fee of the day typed later) cannot be appended alone: it is refused as a duplicate (E5) or skipped (A3), and the month does not close until it is in (E5 of UC-TRE-013, `TRE_RECONCILIATION_LINES_INCOMPLETE`); the way out is to discard the first line and import the day's lines together, or to give the later line a distinct reference. The web refuses a file over 3 000 lines, or whose request would pass 960 000 bytes (3 000 lines at the field maximums with accented text do not fit 1 MB; a typical bank export is about 150 bytes a line), with the advice to split it by dates. The file is not kept: its name, its SHA-256 (computed by the browser, informational) and its line count go into the audit event. **The column mapping** is part of this use case, not its own (Claude's choice): the body of a CSV import carries the mapping it used (`format`), and a successful import saves it as the bank account's (one row per bank account, `bank_statement_format`), which UC-TRE-002 returns as `statementFormat` so the next import starts from it; no endpoint writes it alone. A line already imported for the bank account is a duplicate (BR-TRE-010): the request is refused naming them, or, when it asks to skip them, the others are imported and the skipped ones are named. The account's first statement takes the bank's opening balance (`openingBalance`), kept as a line `SALDO_INICIAL` to be matched with the book's opening (go-live note in "Entities"); a later month needs the previous month's statement and opens at its closing balance. The first statement of an account marks it as having movements (BR-TRE-008: its ledger account never changes afterwards).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Importar estado de cuenta" on the statements list or on a bank account's page; picks the month and a CSV file (or "Digitar líneas"), checks the preview, "Importar" |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement of that month is `ABIERTO` or does not exist.

**Postconditions (Success):** The statement `ABIERTO` (created, or `version` one higher), with the new lines `PENDIENTE` in a new batch; on a CSV import, the bank account's mapping saved; on the account's first statement, a `SALDO_INICIAL` line and the account's `has_movements`; an `audit_event` `bank_statement.import` (INFO) with the bank account, the month, the source (`CSV` or `MANUAL`), the file's name and SHA-256, the lines imported and skipped, and their total.

**Rules:** BR-TRE-009, BR-TRE-010, BR-TRE-002, BR-TRE-008, BR-APR-005

**Prototype:** "Cargar estado de cuenta" (`reconciliation` L5336), a button with no handler: the sketch, designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importar estado de cuenta": the bank account (the page's when opened from one), the month (the month after the account's latest statement by default), "Archivo CSV" or "Digitar líneas". For a file: picks it; the dialog applies the account's saved mapping (or asks for one: the columns of the date, description, reference, and either debit and credit or one signed amount, and optionally the balance; the date format `DD/MM/YYYY` by default; the decimal separator; the rows to skip at the top) and shows the preview: each line's date, description, reference, amount and balance, the lines outside the month and those that do not parse marked, the count and the total. For the account's first statement it asks for the opening balance. The user clicks "Importar" |
| 2 | Web | Sends `POST /api/v1/bank-accounts/{id}/statements` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, each line's date within the month, amounts not zero, the mapping's shape; unknown fields refused) |
| 4 | System | In one transaction: the bank account (E11: inactive and never with a movement, refused) read `FOR SHARE` (`FOR NO KEY UPDATE` when it has no movements yet, to set `has_movements`, and, since stage 2, when the import creates the month's statement, so two imports creating the account's first statements of different months serialise); finds the account's statements: none (the first: `openingBalance` required), or the month's (locked `FOR NO KEY UPDATE`; it must be `ABIERTO`, E4), or none for the month (the previous month's must exist, E7, and the month may not be before the first, E8). Computes each line's dedupe key (BR-TRE-010) and looks for duplicates among the account's live lines (E5, A3); checks each running balance when every line carries one (E6) |
| 5 | System | Creates the statement when new (with the `SALDO_INICIAL` line on the account's first, when the opening is not zero) or raises its version; inserts the lines in a new batch, numbered in the request's order; saves the mapping on a CSV import; inserts the `audit_event` |
| 6 | System | Answers `201` (statement created) or `200` (lines appended) with the statement's shape, `Location: /api/v1/bank-statements/{id}`, `ETag`, and `import: { batch, imported, skipped: [indexes] }` |
| 7 | Web | Shows "Se importaron {n} líneas al estado de cuenta de {mes}." and opens the statement (UC-TRE-019) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |
| 2 | Web | A user without it sees no "Importar estado de cuenta" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`year`, `month`, `source`, `lines`, `lines[n].date`, `lines[n].amount`; `fileName` and `format` for `CSV`), `INVALID_FORMAT` (a date; an amount that is not an integer; `fileSha256` not 64 hexadecimal characters), `OUT_OF_RANGE` (`month` outside 1 to 12; `year` before 2026 or a month after the current one; `lines` over 3 000, or empty for a `CSV` import (`params.min` 1; a `MANUAL` import may have none, A5); `lines[n].date` outside the month; `lines[n].amount` 0 or beyond ±1 000 000 000 000; `lines[n].balance` beyond ±100 000 000 000 000; `openingBalance` beyond the same), `TOO_LONG` (`lines[n].description` over 200, `lines[n].reference` over 40, `fileName` over 200), `NOT_ALLOWED_VALUE` (`source` outside `CSV`, `MANUAL`; a `format` member outside its set), `UNKNOWN_FIELD` (`format` or `fileName` on a `MANUAL` import, `status`, `kind`, or an unknown field). A text holding a control character other than a tab: `INVALID_FORMAT` |
| 2 | Web | The preview marks the same lines before anything is sent |

**E3: Bank account not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404`. An inactive bank account with movements takes statements (its last months still reconcile); one that never had a movement is refused (E11) |

**E4: The month is closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month's statement is `CERRADO`. Answers `409` with `params.status`; nothing is imported |
| 2 | Web | Says the month's reconciliation is closed and, for a holder of `bank.approve`, that it can be reopened (UC-TRE-024) |

**E5: Lines already imported** (at Step 4) `TRE_STATEMENT_LINE_DUPLICATE` (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Lines of the request have the key of a live line of the bank account and `skipDuplicates` is not true. Answers `409` with `params.indexes` (in `lines`, from 0) and `params.count`; nothing is imported |
| 2 | Web | Marks those lines in the preview "Ya importada" and offers "Omitir las ya importadas e importar las demás" (A3) |

**E6: The running balances do not follow** (at Step 4) `TRE_STATEMENT_BALANCE_CHAIN` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every line carries `balance` and one, from the second on, is not the line before's balance plus its own amount. Answers `422` with `params.index`, `params.expected` and `params.balance`. Lines with no balance, or some with and some without, are not checked |
| 2 | Web | Says the mapping is probably wrong (a debit read as a credit, a column swapped) and keeps the dialog |

**E7: The previous month is missing** (at Step 4) `TRE_STATEMENT_PREVIOUS_MISSING` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account has statements, none for the month asked nor for the month before it, and the month is after its first. Answers `409` with the missing `year` and `month` |

**E8: Before the account's first statement** (at Step 4) [api] `TRE_STATEMENT_BEFORE_FIRST` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month is before the bank account's first live statement. Answers `409` with that statement's `year` and `month` |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: the same key and body answer the stored `201` or `200` again, with no second batch |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another writer of the statement (a match, a close) holds it past the lock timeout: `503` with `Retry-After: 1`; nothing is imported |

**E11: An inactive bank account that never had a movement** (at Step 4) [api] `TRE_BANK_ACCOUNT_INACTIVE` (BR-TRE-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account is inactive and has no movements: it takes no statement, since its first statement would have to mark it as having movements (BR-TRE-008, which marks only an active account) and an unmarked account's ledger account could still change under its reconciliation. Answers `409`; nothing is imported. Added with stage 2 (2026-11-26, the user's decision on stage 1's follow-ups), replacing stage 1's "a live statement keeps the ledger account of an unmarked account" (UC-TRE-004 E6 means movements only again; the database refuses such a statement too, `bank_statement_guard`) |
| 2 | Web | Says to activate the account first |

#### Alternative Flows

**A1: Lines typed in** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Digitar líneas" and types each line: date, description, reference, "Crédito" or "Débito" and the amount |
| 2 | Web | Sends `source` `MANUAL`, no `format`, no `fileName` |

**A2: More lines for the same month** (at Step 4) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The month's statement exists and is `ABIERTO`: the lines go into a new batch of it; the answer is `200`. On the account's first statement an `openingBalance` sent again while its `SALDO_INICIAL` line is unmatched replaces it: the old line `DESCARTADA` (reason "Saldo inicial corregido"), a new one in the batch; once that line is matched, `openingBalance` is refused with `NOT_ALLOWED_VALUE`. On a later month `openingBalance` is `UNKNOWN_FIELD` |

**A3: Skip the duplicates** (at Step 4) (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same lines with `skipDuplicates: true` (and a new `Idempotency-Key`: another request) |
| 2 | System | Imports the lines that are not duplicates and answers their count, with `import.skipped` the indexes left out; a request whose every line is a duplicate answers `200` with `imported` 0 and writes no batch, only the `audit_event` |

**A4: An overlapping export** (at Step 4) (BR-TRE-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file from the 1st to the 20th was imported, then one from the 1st to the 31st: with `skipDuplicates` the lines up to the 20th are found again (same date, amount, reference and occurrence) and only the rest is imported. Two equal fees of one day are two lines in both files (occurrences 1 and 2) |

**A5: A month with no movement in the bank** (at Step 4) (BR-TRE-009 as revised, slice 13b stage 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the month in with no lines (`source` `MANUAL`, `lines` `[]`): the bank shows nothing, while the books may (a cheque not yet cashed). On screen (since stage 4): "Sin movimientos en el mes" under the typed lines, which sends none of them (TC-TRE-009-15) |
| 2 | System | Creates the month's statement with no line (`201`, `import.batch` null, `imported` 0; its audit event `bank_statement.import` with `lines` 0); on a month that has its statement it changes nothing (`200`, `imported` 0). The statement opens at the previous month's close, or at the account's opening for its first statement, whose opening line is written as in the main flow |
| 3 | User | Closes it at the same balance (UC-TRE-013), its book items outstanding: the month's check 2 passes (BR-PER-008). Closed at another balance it is refused (UC-TRE-013 E5: its lines do not reach the balance); a mistaken empty statement is discarded whole (UC-TRE-025) |

#### API Endpoint

`POST /api/v1/bank-accounts/{id}/statements`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match` (it creates or appends; the statement is locked, and the dedupe key makes a repeat harmless). Body: `year`, `month`, `source` (`CSV`, `MANUAL`), `fileName` and `fileSha256` (`CSV` only; the SHA-256 optional), `format` (`CSV` only: `{ "dateColumn", "descriptionColumn", "referenceColumn", "amountColumn" | ("debitColumn", "creditColumn"), "balanceColumn", "dateFormat" (`DD/MM/YYYY`, `D/M/YYYY`, `YYYY-MM-DD`, `DD-MM-YYYY`, `MM/DD/YYYY`), "decimalSeparator" (`.`, `,`), "skipRows" (0 to 50), "headerRow" (boolean), "debitPositive" (boolean: a signed amount whose debits come positive) }`, columns 1 to 100 by position), `openingBalance` (the account's first statement only), `skipDuplicates` (default `false`), `lines` (1 to 3 000, each `{ "date", "description", "reference", "amount", "balance" }`, `description`, `reference` and `balance` optional, texts trimmed).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "year": 2026, "month": 11, "source": "CSV", "fileName": "BI-noviembre.csv",
  "fileSha256": "9f2c1b0d4e8a7c6b5a4f3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b",
  "format": { "dateColumn": 1, "descriptionColumn": 2, "referenceColumn": 3, "debitColumn": 4, "creditColumn": 5,
              "balanceColumn": 6, "dateFormat": "DD/MM/YYYY", "decimalSeparator": ".", "skipRows": 0, "headerRow": true },
  "lines": [ { "date": "2026-11-03", "description": "DEPOSITO EFECTIVO", "reference": "778812", "amount": 500000, "balance": 2500000 },
             { "date": "2026-11-05", "description": "CHEQUE PAGADO", "reference": "000123", "amount": -849600, "balance": 1650400 } ] }
```

**Sample Response** `201`, `Location: /api/v1/bank-statements/{id}`, `ETag: "1"`

```json
{ "id": "0193e2a0-1c00-7a10-8c01-000000000s01", "version": 1, "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "active": true },
  "year": 2026, "month": 11, "status": "ABIERTO", "openingBalance": null, "linesTotal": -349600, "lineCount": 2, "unmatchedCount": 2,
  "discardedCount": 0, "closingBalance": null, "bookBalance": 1650400,
  "outstanding": { "bookDebits": 500000, "bookCredits": 849600, "bankCredits": 500000, "bankDebits": 849600 }, "lastBalance": 1650400, "difference": null,
  "previous": { "id": "…", "year": 2026, "month": 10, "status": "ABIERTO" }, "canMatch": false,
  "closedAt": null, "closedBy": null, "closedByName": null, "reopenings": [],
  "import": { "batch": 1, "imported": 2, "skipped": [] } }
```

**Error codes:** `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `TRE_BANK_ACCOUNT_INACTIVE` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_LINE_DUPLICATE` (409), `TRE_STATEMENT_BALANCE_CHAIN` (422), `TRE_STATEMENT_PREVIOUS_MISSING` (409), `TRE_STATEMENT_BEFORE_FIRST` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-009-01 | Import a CSV on screen | The treasurer; the seeded "BAC Monetaria quetzales" of the first demo company with no live statement; a CSV fixture of 5 lines with debit and credit columns | "Importar estado de cuenta", the file, map the columns, the opening balance, "Importar" | The preview shows 5 lines and the total; the notice; the statement's page with 6 lines (the opening one first) | A second import of the same file offers "Omitir las ya importadas" and then imports 0; the mapping is proposed on the next import; in `finally` the lines are discarded (UC-TRE-025), so the account has no live statement again | e2e |
| TC-TRE-009-02 | The first statement, its opening line and the freeze | A bank account without movements | The sample with `openingBalance` 2 000 000 | `201`, `Location`, `ETag: "1"` | `ABIERTO`; three lines: the `SALDO_INICIAL` of 2000000 dated the 1st, then the two in order with `batch` 1 and `position` 1 and 2; `linesTotal` −349600; `openingBalance` 2000000; the account's `hasMovements` true (UC-TRE-004 then refuses a new ledger account with `409 TRE_BANK_ACCOUNT_HAS_MOVEMENTS`); the mapping saved and returned by `GET /bank-accounts/{id}` as `statementFormat`; one `audit_event` `bank_statement.import` with source, file name, SHA-256, 2 imported, 0 skipped, the total | api |
| TC-TRE-009-03 | Append, then the next month | The statement of November with one batch | Another import of November; an import of December; an import of February 2027 (no January) | `200` with `batch` 2; `201` for December with `previous` November and `openingBalance` `null` (November open); `409 TRE_STATEMENT_PREVIOUS_MISSING` with `year` 2027 and `month` 1 | December has no `SALDO_INICIAL` line; `openingBalance` on December is `UNKNOWN_FIELD` | api |
| TC-TRE-009-04 | Duplicates (BR-TRE-010) | November imported with two equal fees of −4500 on the 30th, no reference | The same file again; with `skipDuplicates`; a file with three equal fees of that day; a file with the first fee's reference `"00 123"` and the stored `"123"` | `409 TRE_STATEMENT_LINE_DUPLICATE` with `indexes` and `count`; `200` with `imported` 0 and every index in `skipped`; `200` with one imported (the third occurrence); the reference variant is a duplicate | A discarded line no longer counts (its file imports again); another bank account's identical line is not a duplicate; as the owner role, a second live line with the same key is refused by the unique index | api |
| TC-TRE-009-05 | Validation | none | Each missing field; `month` 13; a month after today; a line dated in another month; amount 0; amount 12.5; 3 001 lines; a `CSV` import with no line (since 13b a `MANUAL` one may have none, TC-TRE-009-14); a 201-character description; `format` on a `MANUAL` import; `"status": "CERRADO"`; a description with a control character | `400 VALIDATION_FAILED` each | Each field error on its path (`lines[n].date` …), every error in one answer; nothing saved | api |
| TC-TRE-009-06 | Running balances | Lines with balances, the second off by 100 | Import | `422 TRE_STATEMENT_BALANCE_CHAIN` with `index` 1, `expected`, `balance` | Lines where only some carry a balance are not checked and import | api |
| TC-TRE-009-07 | A closed month, before the first, the opening corrected | November `CERRADO`; the account's first statement October | Import into November; into September; on October (open, its opening line unmatched) `openingBalance` again; then with the opening line matched | `409 TRE_STATEMENT_STATUS_INVALID` with `status` `CERRADO`; `409 TRE_STATEMENT_BEFORE_FIRST` with October; `200` with the old opening line `DESCARTADA` and a new one; `400` with `NOT_ALLOWED_VALUE` on `openingBalance` | Nothing imported by the refusals | api |
| TC-TRE-009-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored answer twice, one batch; `422 IDEMPOTENCY_KEY_REUSED` | One `audit_event` | api |
| TC-TRE-009-09 | Tenant isolation and no permission | Tenants A and B | As B, an import on A's bank account; as the auditor (`bank.read` only) | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank.reconcile` | Nothing saved in A | api |
| TC-TRE-009-10 | Two imports at once | November open | Two imports of the same new lines at once, both with `skipDuplicates` | Both `200`; one holds the lines, the other `imported` 0 | No line twice; batches 2 and (when it wrote one) 3 | api |
| TC-TRE-009-11 | An inactive bank account that never had a movement (E11; stage 2) | An inactive bank account without movements; an active one deactivated after a movement | Import into each | `409 TRE_BANK_ACCOUNT_INACTIVE`; `201` | Nothing written by the refusal, the account still unmarked and its ledger account changeable (UC-TRE-004); as the owner role a statement of an unmarked account, active or not, is refused naming BR-TRE-008 | api |
| TC-TRE-009-12 | Two first statements at once (stage 2) | An active bank account with a movement and no statement | Two imports at once, of November and of December, each with an opening balance, several times | One `201`, the other `409 TRE_STATEMENT_BEFORE_FIRST` (November after December) or `400` with `UNKNOWN_FIELD` on `openingBalance` (December after November) | Never a `500`; one first statement | api |
| TC-TRE-009-14 | A month with no movement in the bank (A5; slice 13b stage 3) | November reconciled and closed; a cheque of December the bank has not cashed | Import December `MANUAL` with `lines` `[]`, twice; close it at November's balance; reopen; close at another balance; discard it | `201` with `import.batch` null and `imported` 0; `200` with `imported` 0; `200` `CERRADO`; `422 TRE_RECONCILIATION_LINES_INCOMPLETE`; `200` `DESCARTADO` | No line; one import event; the statement's version unchanged by the second import; the close's `linesTotal` 0, `bookBalance` with the cheque, `outstanding.bookCredits` the cheque and `difference` 0; December's check `TRE_RECONCILIATIONS_OPEN` counts 1, then 0 once closed, then 1 again once discarded | api |
| TC-TRE-009-15 | A month with no movement on screen (A5; slice 13b stage 4) | No live statement on the account | "Importar estado de cuenta", "Digitar líneas", the opening balance, "Sin movimientos en el mes" (the blank typed row not sent) | "Estado de cuenta de {mes} registrado sin movimientos."; the statement `Abierto` with its opening line only | Discarded afterwards | e2e |
| TC-TRE-009-13 | A first import and the account's deactivation at once (E11; owed from stage 2) | An active bank account without movements or statement | Its first import and its deactivation at once, several times | The import `201` (the deactivation `200`, or `412` on the version the mark moved) or `409 TRE_BANK_ACCOUNT_INACTIVE` (the deactivation `200`) | Never a `500`; a statement exactly when the account is marked | api |

### UC-TRE-010: List bank statements

**Goal:** The user finds the statements of the company's bank accounts and sees which months are reconciled.

**Description:** Returns the statements, the latest month first, with filters by bank account, year and status. The screen "Conciliación bancaria" (Tesorería y Bancos) shows the table: Cuenta bancaria, Mes, Estado ("Abierto", "Conciliado"), Líneas, Pendientes, Saldo del banco (the closing one once closed, else the last line's running balance), Saldo según libros; a row opens the statement (UC-TRE-019). A discarded statement is listed only when asked for (`status=DESCARTADO`).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Conciliación bancaria; or a bank account's page |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** the sketch's "Cuenta bancaria" and "Período" selects (`reconciliation` L5336), one fixed option each: designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Conciliación bancaria" |
| 2 | Web | Sends `GET /api/v1/bank-statements` |
| 3 | System | Validates the parameters; reads the statements under RLS with the filters, ordered, one page plus one row, the count, and each one's figures (the live ones computed as UC-TRE-019 does, the closed ones frozen) |
| 4 | System | Answers `200` with the page and `total` |
| 5 | Web | Shows the table; "Importar estado de cuenta" for a holder of `bank.reconcile` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed `bankAccountId`, a `year` that is not a number, a `status` outside its set: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field outside the whitelist: `SORT_FIELD_INVALID`; `size` above 200: `PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `year`, `status` (repeatable); kept in the URL. With no `status`, `ABIERTO` and `CERRADO` |

#### API Endpoint

`GET /api/v1/bank-statements`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `bankAccountId` (UUID), `year` (number), `status` (repeatable: `ABIERTO`, `CERRADO`, `DESCARTADO`). Sortable fields: `period` (year and month), `bankAccount` (its name); default `-period` (the latest month first), then the bank account's name, then the id. `period` is served by `bank_statement_period_idx (tenant_id, year, month, id)`, the account filter by `bank_statement_account_idx (tenant_id, bank_account_id, year, month)`.

**Counts:** plain COUNT under the filters (justified: a company has a handful of bank accounts and twelve statements a year each, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The live figures of each row are read with one bounded aggregate per page over `bank_statement_line_statement_idx (tenant_id, statement_id, status)` and the ledger's balance; the page holds at most 200 statements, of which the open ones are a few.

**Sample Response** `200`: `{ "items": [ <the statement's shape, without `import`> ], "page": { "size": 50, "hasNext": false, "total": 3 } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-010-01 | List on screen | A statement the spec imports for the seeded "BAC Monetaria quetzales" | Open "Conciliación bancaria", filter by the account | The row with "Abierto", its line and pending counts | A row opens the statement; the filter is in the URL | e2e |
| TC-TRE-010-02 | Default order, tie and filters | Two bank accounts with statements for October and November each; one `CERRADO`, one `DESCARTADO` | none; `bankAccountId`; `year`; `status=CERRADO`; `status=DESCARTADO`; `sort=bankAccount`; `size=1&page=2` | Month descending, then the account's name, then the id; the matches of each filter | The discarded one only with its filter; `total` counts the matches; no row repeated across pages | api |
| TC-TRE-010-03 | Invalid parameters | none | `bankAccountId=abc`; `status=OTRO`; `sort=closingBalance`; `size=201`; `foo=1` | `400` each | `QUERY_PARAM_INVALID` with `param`; `SORT_FIELD_INVALID` with `allowed` `["period","bankAccount"]`; `PAGE_SIZE_INVALID` | api |
| TC-TRE-010-04 | Tenant isolation and no permission | Statements in tenants A and B | `GET` as a user of B, also with A's `bankAccountId`; as a user without `bank.read` | Only B's; nothing for A's account; `403 AUTH_FORBIDDEN` with `bank.read` | No id of A appears | api |

### UC-TRE-011: Match statement lines with book items

**Goal:** The treasurer ties what the bank shows to what the books hold, so the month's differences are only the items still in transit.

**Description:** Creates a match in an `ABIERTO` statement whose previous month is `CERRADO` (or that is the account's first): one or more statement lines, of this statement or left unmatched by an earlier one of the same bank account, with one or more book items, the journal lines on the bank account's ledger account whose entry is posted and not a reversal, dated on or before the statement's month end (BR-TRE-011). The amounts must add up to the same cents; one to one, one to many (a deposit slip the bank shows as one line for two receipts) or many to one (a supplier payment the bank shows in two charges), never many to many. **How treasury reads the books** (Claude's choice, approved with the use cases 2026-11-26): the book items are journal lines, the common ground of every module's posting, read through `ledger.api.AccountLines` (see "Entities"); treasury depends on no upper module, and a manual entry on the bank's account is matched like a document's. What each line belongs to is the entry's document (type and id), its number and reference; the cheque, transfer or slip number and the partner's name the document holds are asked of the module that owns it through `treasury.api.BookItemDetails`, which `purchasing` and `sales` implement (they depend on treasury, ADR-0013). A suggested pair (UC-TRE-022) is confirmed through this same use case.

**10a-2: book items alone** (designed 2026-11-27, backend built 2026-11-27 with 10a-2 stage 1; the user's decision of 2026-11-27, answer 2 to the 10a-2 design; BR-TRE-011 as revised; A5). Two or more book items of the statement's bank account whose amounts add up to zero are matched together with no statement line: a deposit of a closed cash session the bank never credited and its `FALTANTE` correction (UC-POS-010 A5), a deposit moved whole to another account and its `OTRA_CUENTA` correction, a cheque receipt the bank neither credited nor debited and its return (UC-SAL-011), or two lines of one entry that cancel out. Without it those pairs stay outstanding in both groups of the report for ever, cancelling out. The request is the same one with `lineIds` empty. The match belongs to the statement it is made in (`ABIERTO`, its previous `CERRADO` or none, as every match), its items are dated on or before that month's end and each is in no other live match, and it is removed (UC-TRE-023), frozen by the close (UC-TRE-013), reopened (UC-TRE-024) and protects its items from a void once closed (BR-TRE-013) exactly as a match with lines. It changes no figure of the close: its items are matched, so they are not outstanding, and they add up to zero, so the book side of the balance is the same; the report lists it apart, "Partidas compensadas sin línea del banco" (UC-TRE-014, `offsetMatches`). The suggestions (UC-TRE-022) do not propose it. **Who may make it** (the user's decision of 2026-11-27 on the security review's M1 and I6, all recommended): it is free, for a holder of `bank.reconcile`, only within one document chain: a cash deposit's entry and its corrections' entries (and corrections of one deposit among themselves, UC-POS-010), a receipt's entry and its returns' entries (UC-SAL-011), or lines of one single entry (I6: two cancelling lines of one entry are kept); all its items must belong to that one chain (a chain's pair with an unrelated pair is not free). Any other set needs `bank.approve` as well (`403 AUTH_FORBIDDEN` with `params.permission` `bank.approve`, E1), with no approval round; the check is the application's only, since the database cannot see permissions, and it runs after the items are locked, checked (E5) and balanced (E6, E7), so those refusals come first. The chain is answered by the module that owns the documents through `treasury.api.BookItemChains` (`sales`: a deposit heads itself and its corrections, a receipt itself and its returns), so treasury reads no upper module's table; treasury's own documents (bank movements, card settlements), a supplier payment, a sale and a manual entry have no chain beyond their own entry. **Narrowed** from the user's option, which also named "an entry and the manual entry that corrects it": a manual entry holds no durable link to the entry it corrects (the journal's only links are `reversal_of` and `reversed_by`, and a reversal is not a book item; the reference is free text), so no link is inferred and that case needs `bank.approve`. The audit event says which it was (`bookItemsAlone`: `CHAIN` or `APPROVER`). Its test cases are TC-TRE-011-11 to TC-TRE-011-17 (TC-TRE-011-11 to -13 filed as TC-POS-010-19 to TC-POS-010-21 by the design, moved here with the build so that they sit under this use case; with treasury's own items, a deposit and the debit note that undoes it, made by an approver since the fix round; TC-TRE-011-14 the lines of one entry; TC-TRE-011-15 to -17 the chains of `sales`, in `integrations`; the case of a deposit and its correction is also TC-POS-010-16). **As built:** the database allows a match of no line (`bank_match_line_count_ck` from `BETWEEN 1 AND 200` to `BETWEEN 0 AND 200`; `bank_match_shape_ck` from `line_count = 1 OR item_count = 1` to `(line_count >= 1 AND (line_count = 1 OR item_count = 1))` or `line_count = 0 AND item_count >= 2 AND total = 0`; and, a departure of the build, `bank_match_total_ck` from `total <> 0` to `total <> 0 OR line_count = 0`, since a match of no line totals zero; `V20261127120000__tre_match_book_items_alone`, db-reviewer 2026-11-27), the match's commit-time check accepts no line when the items add up to zero (it already compares the sums), and `MatchService` and the web's "Conciliar" accept an empty side of lines with two or more items of total zero; the db-reviewer reviewed the migration.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | On the statement's page, selects lines on the left ("Estado de cuenta") and book items on the right ("Libros"), the totals equal, "Conciliar"; or "Confirmar" on a suggestion |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`; for book items alone that are not one document chain, `bank.approve` too (A5). The statement `ABIERTO` and its previous month `CERRADO` or none.

**Postconditions (Success):** A match `ACTIVA` with its lines `CONCILIADA` and its items; the statement's `version` one higher; an `audit_event` `bank_match.create` (INFO) with the statement's bank account and month, the lines (date, reference, amount), the items (entry number, line, amount) and the total.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** the sketch's two fixed pairs, "BANCO · DEPÓSITO / TRANSFERENCIA" ↔ "ERP · CUENTA POR COBRAR" and "BANCO · PAGO PROVEEDOR" ↔ "ERP · CUENTA POR PAGAR", with "Acción sugerida" (`reconciliation` L5338-5345): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the statement's page (UC-TRE-019) the pending lines (UC-TRE-020, `status=PENDIENTE`, with the carried ones of earlier months) and the pending book items (UC-TRE-021) side by side; selects some of each; the bar shows both totals and the difference; "Conciliar" is enabled when it is zero |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/matches` with `{ "lineIds": [...], "items": [{ "entryId", "lineNo" }] }` and an `Idempotency-Key` |
| 3 | System | Validates the body (1 to 200 lines, 1 to 200 items, UUIDs, no repeats) |
| 4 | System | In one transaction, in the order of "Entities", "Lock order": the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3) and its previous `FOR SHARE` (`CERRADO`, E3); the lines `FOR UPDATE` in id order (each of the bank account, of this or an earlier statement, `PENDIENTE`: E4); the items' entries `FOR SHARE` in id order through `AccountLines.lock` (each on the bank account's ledger account, `POSTED`, not a reversal, dated on or before the month end, in no live match: E5); the shape (E6) and the sums (E7) |
| 5 | System | Inserts the match and its items, sets the lines `CONCILIADA` with the match, raises the statement's version, inserts the `audit_event`; the database checks the match at commit |
| 6 | System | Answers `201` with the match's shape, `Location: /api/v1/bank-statements/{id}/matches/{matchId}` |
| 7 | Web | Moves the pair to "Conciliadas" and refreshes the figures |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile`. Book items alone that are not one document chain (A5) from a session without `bank.approve`: `403` with `params.permission` = `bank.approve`, after Step 4's checks; nothing is written |
| 2 | Web | A user without `bank.reconcile` sees the statement read-only; without `bank.approve`, "Conciliar sin línea del banco" is disabled for a selection that is not one chain, saying why |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED` (`lineIds`, `items`, `items[n].entryId`, `items[n].lineNo`; since 10a-2, `lineIds` may be `[]`, A5), `INVALID_FORMAT` (a UUID, a `lineNo` that is not a positive integer), `OUT_OF_RANGE` (more than 200 of either), `NOT_UNIQUE` (a line or an item twice), `REFERENCE_NOT_FOUND` (a line id that is no statement line of the company, an item that is no journal line of the company), `UNKNOWN_FIELD`; `400`. The statement unknown or another tenant's: `404` |

**E3: The statement takes no match** (at Step 4) `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is not `ABIERTO`: `409 TRE_STATEMENT_STATUS_INVALID` with `params.status`. The previous month's statement is `ABIERTO`: `409 TRE_STATEMENT_PREVIOUS_OPEN` with its `statementId`, `year` and `month` |
| 2 | Web | The page offers no "Conciliar" and says the previous month is to be closed first, with a link to it |

**E4: A line cannot be matched** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line is already in a live match (`MATCHED`), discarded (`DISCARDED`), of another bank account (`OTHER_ACCOUNT`) or of a later statement (`LATER_STATEMENT`). Answers `409` with `params.lineId` and `params.reason`; nothing is written |

**E5: A book item cannot be matched** (at Step 4) `TRE_MATCH_ITEM_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The journal line is not on the bank account's ledger account (`NOT_BANK_ACCOUNT`), its entry is `VOIDED` (`VOIDED`) or a reversal (`REVERSAL`) (since slice 12e stage 1b, user decision 2026-12-07, conflict #13: except a voided entry whose reversal is dated after it, and that reversal, which are book items; such a voided entry is still `VOIDED` in a month its reversal also falls in, unless the same match holds the reversal), it is dated after the statement's month end (`AFTER_MONTH`: it waits for the next month's reconciliation), or it is in a live match (`MATCHED`). Answers `422` with `params.entryId`, `params.lineNo` and `params.reason` |

**E6: Many to many, or an empty side** (at Step 3) `TRE_MATCH_SHAPE_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | More than one line and more than one item, or no item; or no line and fewer than two items (since 10a-2, A5: a match of book items alone needs two or more). Answers `422` with `params.lines` and `params.items` (their counts) |
| 2 | Web | "Conciliar" stays disabled for such a selection, with the reason |

**E7: The totals differ** (at Step 4) `TRE_MATCH_UNBALANCED` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The lines' amounts and the items' amounts (debit less credit) do not add up to the same cents; since 10a-2 (A5), a match of book items alone whose items do not add up to zero. Answers `422` with `params.linesTotal` (0 for no line) and `params.itemsTotal` |

**E8: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: a replay answers the stored `201`, with no second match |

**E9: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of an item's document holds its entry, or another writer the statement, past the lock timeout: `503` with `Retry-After: 1`; nothing is written |

#### Alternative Flows

**A1: A line of an earlier month** (at Step 1) (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A cheque booked in October and cleared in November: October closed with it outstanding; in November's statement the October line (if the bank showed it then) or November's line is matched with the October book item. A November line the books record only in December stays outstanding in November and is matched in December's statement, where the line is carried |

**A2: A voided item in a live match** (after Step 6) (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A document whose entry is in a match of this open statement is voided by its module (a void is not stopped while the reconciliation is open): the match shows the item with `entryStatus` `VOIDED`, and the close is refused until the match is removed (UC-TRE-013 E7, UC-TRE-023) |

**A3: A deposit of a closed cash session with another amount** (at Step 1) (BR-POS-002, BR-POS-009; replaced by UC-POS-010 A1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The bank shows Q900.00 for a session's deposit of Q1,000.00 made before the session's close (it cannot be voided, UC-POS-006 E5). Since increment 10a-2 (built 2026-11-27) the treasurer records a deposit correction from the bank's line (UC-POS-010 A1, a `FALTANTE` of Q100.00), which matches the line with both book items at once (one line to two items: 1 000 − 100 = 900) |

**A4: The opening line** (at Step 1) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the account's first statement, matches the `SALDO_INICIAL` line with the book's opening of the bank account (the go-live entry's line, "Entities", "Go-live") |

**A5: Book items alone whose total is zero** (at Steps 1 to 5) (BR-TRE-011), designed with increment 10a-2 (2026-11-27), backend and web built the same day (TC-TRE-011-11 to TC-TRE-011-13; since the fix round, free only within one document chain, else `bank.approve`, TC-TRE-011-14 to TC-TRE-011-17)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Selects two or more pending book items and no line; the bar shows the items' total; "Conciliar sin línea del banco" is enabled when it is zero and, without `bank.approve`, when the items are one chain (each book item's `chain`, UC-TRE-021; disabled otherwise with the reason) |
| 2 | Web | Sends `{ "lineIds": [], "items": [...] }` |
| 3 | System | Step 4 without the lines: the bank account `FOR SHARE`, the statement and its previous, the items' entries `FOR SHARE` in id order (each on the bank account's ledger account, `POSTED`, not a reversal, dated on or before the month end, in no live match: E5, so an item of another bank account answers `NOT_BANK_ACCOUNT`); the shape (E6: two or more items) and the total zero (E7); then whether all the items are one document chain (all of one entry, or all of documents whose module names one head through `BookItemChains`, or, since slice 12e stage 1b, all of exactly one entry and its own reversal, user decision 2026-12-07, conflict #13), and if not, `bank.approve` (E1) |
| 4 | System | Inserts the match with `line_count` 0 and `total` 0 and its items; raises the statement's version; `bank_match.create` with `lines` empty and `bookItemsAlone` `CHAIN` or `APPROVER`. Answers `201` with the match's shape, `lines` `[]` |
| 5 | System | The close, its reopening, the match's removal and the void hold treat it as any match; the report (UC-TRE-014) lists none of its items among the outstanding ones and lists the match apart, "Partidas compensadas sin línea del banco" |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/matches`: synchronous. **`Idempotency-Key` required** (a create). No `If-Match`: the statement's lock and the lines' and items' uniqueness make a concurrent match safe, and two people may reconcile one statement. Body: `lineIds` (1 to 200; since 10a-2, `[]` with two or more items of total zero, A5), `items` (1 to 200 of `{ entryId, lineNo }`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "lineIds": ["0193e2a0-1c00-7a10-8c01-000000000l02"], "items": [ { "entryId": "0193d0b1-2c00-7a10-8c01-000000000e09", "lineNo": 2 } ] }
```

**Sample Response** `201`, `Location: /api/v1/bank-statements/{id}/matches/{matchId}`

```json
{ "id": "0193e2a0-1c00-7a10-8c01-000000000x01", "version": 1, "statementId": "…", "status": "ACTIVA",
  "lines": [ { "id": "…l02", "statementId": "…", "date": "2026-11-05", "reference": "000123", "amount": -849600 } ],
  "items": [ { "entryId": "…e09", "lineNo": 2, "entryNumber": "EG-2026-000014", "date": "2026-11-02", "amount": -849600, "entryStatus": "POSTED" } ],
  "total": -849600, "createdAt": "2026-12-03T15:00:00Z", "createdBy": "…", "removedAt": null, "removedBy": null, "removeReason": null }
```

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_LINE_STATUS_INVALID` (409), `TRE_MATCH_ITEM_INVALID` (422), `TRE_MATCH_SHAPE_INVALID` (422), `TRE_MATCH_UNBALANCED` (422), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-011-01 | Match on screen | A statement the spec imports with a deposit line of Q5,000.00 and a bank movement of that amount it records | Select both, "Conciliar" | The pair under "Conciliadas"; the pending counts fall by one each | "Conciliar" disabled while the totals differ; in `finally` the match is removed and the movement voided | e2e |
| TC-TRE-011-02 | Each kind of book item | One bank account; a bank movement, a supplier payment, a cash sale received on it, a receipt into it, a cash-session deposit, a card settlement and a manual entry on its ledger account; a statement line for each | A one-to-one match of each | `201` each | Each line `CONCILIADA`; each item's `match` set (UC-TRE-021); the `document` of each item names its type (`BANK_MOVEMENT`, `SUPPLIER_PAYMENT`, `SALE`, `RECEIPT`, `CASH_DEPOSIT`, `CARD_SETTLEMENT`, `null` for the manual one); `bankReference` of the payment is its cheque number, of the deposit its slip; one `audit_event` `bank_match.create` each with lines, items and total | api |
| TC-TRE-011-03 | One to many and many to one | A line of 300 000 and two receipts of 100 000 and 200 000; two lines of −50 000 and −30 000 and a payment of −80 000 | Both matches; then two lines with two items | `201` twice; `422 TRE_MATCH_SHAPE_INVALID` with `lines` 2 and `items` 2 | The match's `total` 300000 and −80000 | api |
| TC-TRE-011-04 | Lines and items that cannot be matched | A matched line; a discarded line; another account's line; December's line from November's statement; a voided payment's line and its reversal's; a line on another ledger account; a payment dated December 1 in November's statement; a matched item | A match with each | `409 TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED`, `OTHER_ACCOUNT`, `LATER_STATEMENT`; `422 TRE_MATCH_ITEM_INVALID` with `VOIDED`, `REVERSAL`, `NOT_BANK_ACCOUNT`, `AFTER_MONTH`, `MATCHED` | Nothing written by any | api |
| TC-TRE-011-05 | Totals, body, statement state | November open with October open; then October closed; November closed | A match in November while October is open; amounts differing by one cent; each body error; a match in closed November | `409 TRE_STATEMENT_PREVIOUS_OPEN` with October; `422 TRE_MATCH_UNBALANCED` with both totals; `400` with the field codes of E2; `409 TRE_STATEMENT_STATUS_INVALID` | The statement's version unchanged by the refusals | api |
| TC-TRE-011-06 | A carried line (A1) | October closed with a line of −20 000 unmatched; a payment of −20 000 dated November 2 | In November's statement, match October's line with the payment | `201` | The match belongs to November; October's frozen figures unchanged; October's line `CONCILIADA` with `match.statementId` November | api |
| TC-TRE-011-07 | A match and a void at once | A payment's line and its statement line | The match and the payment's void (UC-PAY-010) together, many times | Either the match `201` and then the void `200` (the match then names a voided entry, A2), or the void and then `422 TRE_MATCH_ITEM_INVALID` with `VOIDED` | No deadlock | api |
| TC-TRE-011-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one match; `422 IDEMPOTENCY_KEY_REUSED` | | api |
| TC-TRE-011-09 | Tenant isolation and no permission | A statement of tenant A | As B, a match on A's statement; on B's statement with A's line and A's entry; as the auditor | `404 RESOURCE_NOT_FOUND`; `400` with `REFERENCE_NOT_FOUND` on both; `403 AUTH_FORBIDDEN` with `bank.reconcile` | Nothing written in A | api |
| TC-TRE-011-11 | Book items alone whose total is zero, by an approver (A5, E1; 10a-2, moved from TC-POS-010-19; the fix round) | A deposit (a bank movement) of 100 000 and a debit note of 100 000 that undoes it on BI (no chain); November's statement `ABIERTO` with one fee line, the account's first; the treasurer (`bank.reconcile`); an approver (`bank.reconcile` and `bank.approve`, as `ADMIN`) | `POST /bank-statements/{id}/matches` with `lineIds` `[]` and the two items as the treasurer; as the approver; then the close; the report of the closed month as JSON and CSV; then the deposit's void | `403 AUTH_FORBIDDEN` with `bank.approve`, nothing written; `201`; `200`; `200` twice; `409 TRE_ENTRY_RECONCILED` | The match `ACTIVA` with `lines` `[]`, `total` 0, two items; the statement's version +1; one `bank_match.create` with `lines` empty and `bookItemsAlone` `APPROVER`; the items no longer pending (UC-TRE-021) nor in the draft report's groups, listed apart in its `offsetMatches` with signed amounts (UC-TRE-014); the close's book balance 0 and only the fee outstanding (the figures without the two items); the closed month's report lists the match in `offsetMatches` and its CSV under "Partidas compensadas sin línea del banco" | api |
| TC-TRE-011-12 | Book items alone: what is refused (A5, E5 to E7; moved from TC-POS-010-20) | As TC-TRE-011-11 (the refusals come before the chain's check, so the treasurer meets them; the match of the deposit and the note by the approver); an item of another bank account's ledger account; an item dated after the month end; a statement whose previous is `ABIERTO` | `lineIds` `[]` with one item; with two items adding to 1; with the other account's item; with one dated December 1; a matched item; on that statement | `422 TRE_MATCH_SHAPE_INVALID` with `lines` 0 and `items` 1; `422 TRE_MATCH_UNBALANCED` with `linesTotal` 0 and `itemsTotal` 1; `422 TRE_MATCH_ITEM_INVALID` with `NOT_BANK_ACCOUNT`, `AFTER_MONTH`, `MATCHED`; `409 TRE_STATEMENT_PREVIOUS_OPEN` | Nothing written by the refusals; UC-TRE-022 proposes no match without a line | api |
| TC-TRE-011-13 | Book items alone: removal, reopening and the database (A5; moved from TC-POS-010-21) | A match of book items alone in an open statement; then one in a statement closed, reopened and closed again (each made by the approver: treasury's own items are no chain) | Remove the first (UC-TRE-023); close and reopen the second (UC-TRE-013, UC-TRE-024) and close it again; as the owner role a match of no line and one item, of no line and a total other than zero, a second live match of one of its items, a match of no line whose items do not add up to zero | `200`; `200` each, the match kept `ACTIVA` across the reopening and its items never frozen as outstanding; the database refuses each of the four | `bank_match_shape_ck` twice, `bank_match_item_line_uq`, the match's commit-time check name the failure | api |
| TC-TRE-011-14 | One entry's cancelling lines are free; a manual entry is no chain (A5, I6; the fix round) | A manual entry of four lines, two of them on BI's ledger account cancelling out (Dr 30 000, Cr 30 000); a deposit (a bank movement) of 20 000 and a manual entry that undoes it; the treasurer and the approver of TC-TRE-011-11 | `GET` the book items; the treasurer matches the entry's two bank lines with no line; the treasurer, then the approver, match the deposit and the manual entry | `200`; `201`; `403 AUTH_FORBIDDEN` with `bank.approve`, then `201` | Every item's `chain` `null` (their chain is their entry); the first `bank_match.create` with `bookItemsAlone` `CHAIN`, the last `APPROVER` (`MatchBookItemsApiTest`) | api |
| TC-TRE-011-15 | A deposit and its corrections are one chain (A5; the fix round) | A closed session's deposit of 100 000 and its `FALTANTE` of all of it (UC-POS-010); a second deposit with a `SOBRANTE` and a `FALTANTE` of 3 000 each; November's statement; the treasurer (`bank.reconcile`, no `bank.approve`) | `GET` the book items; the treasurer matches the deposit and its shortage with no line; then the overage and the shortage of the second deposit, its deposit left out; the draft report | `200`; `201`; `201`; `200` | The deposit's and the shortage's `chain` `{ CASH_DEPOSIT, the deposit }`; `bookItemsAlone` `CHAIN` both times; the report's `offsetMatches` lists both matches, the first's items 100 000 and −100 000 (`integrations`, `MatchChainApiTest`) | api |
| TC-TRE-011-16 | A receipt and its return are one chain (A5; the fix round) | A cheque receipt of 50 000 and its return (UC-SAL-011); November's statement; the treasurer | `GET` the book items; the treasurer matches the receipt and its return with no line | `200`; `201` with `total` 0 | Both items' `chain` `{ RECEIPT, the receipt }`; `bookItemsAlone` `CHAIN` (`MatchChainApiTest`) | api |
| TC-TRE-011-17 | Two chains, or a chain and unrelated items, need `bank.approve` (A5, E1; the fix round) | A deposit and its shortage; a cheque receipt and its return; a deposit and a debit note (bank movements) of 7 000 each; the treasurer; the approver | The treasurer: the four items of both chains; the deposit's chain with the two movements; the approver: the latter; the treasurer: the receipt's chain alone | `403 AUTH_FORBIDDEN` with `bank.approve` twice; `201`; `201` | Nothing written by the refusals; `bookItemsAlone` `APPROVER`, then `CHAIN` (`MatchChainApiTest`) | api |
| TC-TRE-011-18 | An entry and its own reversal are one chain, nothing more (A5, E5; slice 12e stage 1b, user decision 2026-12-07, conflict #13) | A manual entry of 30 000 voided with its reversal ten days later, both in November; a manual entry voided on its own date; two entries voided with later reversals; a manual entry of two bank lines (20 000 and 10 000) voided later and a third manual entry of -10 000; the treasurer; the approver | `GET` the book items; the same-day pair as the approver; the pair as the treasurer; the two reversals; the two voided entries alone as the approver; the first line of the split entry, the second of its reversal and the third entry, as the treasurer and then the approver | Both of the later pair listed, the entry `VOIDED`, each naming the other in `counterpartEntryId`, the same-day pair absent; `422 TRE_MATCH_ITEM_INVALID` `VOIDED`; `201` (`CHAIN`); `403 AUTH_FORBIDDEN` `bank.approve`; `422` `VOIDED`; `403`, then `201` (`APPROVER`) | Nothing written by the refusals (`LaterReversalApiTest`) | api |
| TC-TRE-011-10 | The database keeps the match | A live match | As the owner role: a match whose sums differ; whose item is on another account, voided or dated after the month; a line set `CONCILIADA` with no match; a second live match of a line or an item; a match inserted in a closed statement; a delete of a match row | The database refuses each at commit or at once | The match's commit-time check, the line's guard and the unique indexes name the failure; no delete grant | api |

### UC-TRE-012: Record a bank movement from a statement line

**Goal:** The treasurer books what the bank did and the books lack (a fee, interest, a deposit nobody recorded) straight from the bank's line, and it is matched at once.

**Description:** Records a bank movement through UC-TRE-007 (its checks, its posting through `ledger.api.Postings`, its codes) from an unmatched statement line, and matches the two in the same transaction (BR-TRE-015). The bank account is the statement's; the amount is the line's without its sign; a line above zero gives a deposit (`DEPOSITO`) or a bank credit note (`NOTA_CREDITO_BANCARIA`, interest), a line below zero a bank debit note (`NOTA_DEBITO_BANCARIA`, a fee) or a transfer to another of the company's bank accounts (`TRANSFERENCIA`, the line on the sending account); the date lies in the statement's month, from the later of the line's date and the month's first day to the earlier of its end and today (a line carried from an earlier month is dated in this one, BR-TRE-015 as reworded 2026-11-27; never after today, as revised the same day: today is the business date of the application's clock, checked in the application only: the database has no check of a movement's date against today), and is that first allowed day when not sent; the bank's reference is the line's (or typed when the line has none). A line that already gave a live movement or card settlement takes no second one, also after its match was removed (BR-TRE-016); since 10a-2 (built 2026-11-27), nor one that gave a live deposit correction (UC-POS-010) or cheque's return (UC-SAL-011), and such a line refuses those two in turn. The other account follows BR-TRE-005 as in UC-TRE-007.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar movimiento" on a pending line of the statement's page; picks the kind and the other account; "Registrar" |

**Preconditions:** Permissions `bank.read`, `bank.reconcile` and `bank_movement.create`; for the pickers `account.read` and `dimension.read`. The statement `ABIERTO` and its previous `CERRADO` or none; the line pending; an open period for the date.

**Postconditions (Success):** As UC-TRE-007 (the movement `REGISTRADO`, its entry posted, `bank_movement.create` and `journal_entry.post`), plus a match `ACTIVA` of the line and the movement's line 1, the statement's version one higher, and the `audit_event` `bank_match.create`.

**Revision 14b (slice 14b stage 1, 2026-12-11; BR-TRE-018):** the movement claims its bank reference (the line's by default, or the one typed) in the registry as UC-TRE-007's does, on each bank account it touches; a reference another live document holds on the account as the same kind is E10. Tested by TC-TRE-012-09.

**Rules:** BR-TRE-015, BR-TRE-016, BR-TRE-011, BR-TRE-004, BR-TRE-005, BR-TRE-006, BR-APR-005, BR-TRE-018

**Prototype:** none: the sketch has no action (`reconciliation` L5338-5345).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Registrar movimiento" on a line: the dialog of UC-TRE-007 with the bank account, the amount and the reference fixed from the line, the date the window's first day (the line's, or the month's first day for a carried line; changeable up to the month end or today, whichever comes first), the kinds the line's sign allows (debit note by default for a line below zero, deposit above), the concept prefilled from the line's description; picks the other account (or the receiving bank account) and the dimensions; "Registrar" |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/lines/{lineId}/movement` with `{ kind, date, concept, counterpartAccountId | destinationBankAccountId, bankReference?, branchId?, costCenterId?, businessLineId?, projectId? }` and an `Idempotency-Key` |
| 3 | System | Checks `bank.reconcile` besides the endpoint's `bank_movement.create` (E1); validates the body as UC-TRE-007 step 3 without `bankAccountId` and `amount` |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` and its previous `FOR SHARE` (E4); the line `FOR UPDATE` (of the bank account, of this or an earlier statement, `PENDIENTE`: E4; no live movement or settlement recorded from it: E9); the kind against the line's sign (E3); the date within the window, from the later of the line's date and the month's first day to the earlier of the month end and today (E5) |
| 5 | System | Records the movement as UC-TRE-007 steps 4 and 5 (the bank accounts shared, the other account checked, `Postings.post`: the period shared and open, the next `IN`, `EG` or `TB` number) |
| 6 | System | Inserts the match of the line and the entry's line 1 (the bank account's), sets the line `CONCILIADA`, raises the statement's version; inserts the `audit_event` `bank_match.create` |
| 7 | System | Answers `201` with the movement's shape (UC-TRE-005), `Location: /api/v1/bank-movements/{id}`, and `match: { id }` |
| 8 | Web | Shows "Se registró el movimiento {número de partida} y se concilió con la línea." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank_movement.create`: `403` with `params.permission` = `bank_movement.create`; with it but without `bank.reconcile`: `403` with `bank.reconcile` |
| 2 | Web | "Registrar movimiento" is shown only to who holds both |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | UC-TRE-007 E2's field errors, and `UNKNOWN_FIELD` on `bankAccountId` and `amount`; `REQUIRED` on `bankReference` when the line has none. The statement or the line unknown, another tenant's, or not UUIDs: `404` |

**E3: The kind does not fit the line** (at Step 4) `TRE_LINE_AMOUNT_MISMATCH` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit or a credit note on a line below zero, or a debit note or a transfer on a line above zero. Answers `422` with `params.lineAmount`, `params.amount` and `params.kind` |

**E4: The line or the statement takes no match** (at Step 4) `TRE_LINE_STATUS_INVALID`, `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-011 E3 and E4. Nothing is recorded |

**E5: A date outside the line's window** (at Step 4) `VALIDATION_FAILED` (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` before the line's date, before the statement's month (a carried line), after its month end, or after today (the business date of the application's clock; the database has no check against today): `OUT_OF_RANGE` on `date` with `params.min` (the later of the line's date and the month's first day) and `params.max` (the earlier of the month end and today). A line dated after today has an empty window (`params.min` after `params.max`): its default date is refused too, until that day |

**E6: UC-TRE-007's refusals** (at Step 5) `VALIDATION_FAILED`, `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-TRE-004, BR-TRE-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E3 to E5: an inactive bank account (`REFERENCE_INACTIVE` on `bankAccountId`, the statement's), the other account refused by BR-TRE-005, the posting refused by the ledger. Nothing is recorded or matched and no number is taken Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |
| 2 | Web | A closed period says to leave the line outstanding and record it in the next month's reconciliation (A1) |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E6: a replay answers the stored `201`, with no second movement, entry or match |

**E8: Waited too long for a lock** (at Steps 4 and 5) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E7, or another writer of the statement: `503` with `Retry-After: 1`; nothing is written |

**E9: The line already gave a posting** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-016; the fix round of 10a, security review LOW-2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live bank movement or card settlement was recorded from the line (its match removed since, UC-TRE-023): `409` with `params.reason` `POSTED`, `params.documentType` (`BANK_MOVEMENT`, `CARD_SETTLEMENT`; since 10a-2 stage 1 also `CASH_DEPOSIT_CORRECTION`, tested under TC-POS-010-11; `RECEIPT_RETURN` with stage 2, TC-SAL-011-07) and `params.documentId`: the line's live claim (`bank_statement_line_claim`, read under the line's lock). Nothing is recorded. The line may still be matched with its own document again (UC-TRE-011); once that document is voided the line takes a new one. The database refuses the same (the claim's unique index `bank_statement_line_claim_line_uq` and the agreements since 10a-2; `bank_movement_line_uq` for two movements) |

**E10: Bank reference already used** (at Step 5, since slice 14b) `TRE_REFERENCE_DUPLICATE` (BR-TRE-018)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-007 E8: the reference (the line's by default) is held by another live document on the account as the same kind (a second line of the bank with the same slip, a receipt or a deposit already recorded): `409` with `params.documentType` and `params.documentId`. Nothing is recorded or matched and no number is taken |
| 2 | Web | The dialog says the reference is used; the treasurer types another in "Referencia bancaria" |

#### Alternative Flows

**A1: A line carried from an earlier month** (at Step 1) (BR-TRE-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | An October fee found after October's reconciliation closed (its accounting period closed or not): October closes with the line outstanding ("Débitos del banco no registrados"); in November's statement the carried line is recorded and matched there, dated in November (November 1st by default; an October date is `OUT_OF_RANGE`), so October's frozen figures keep agreeing with its ledger |

**A2: A transfer out** (at Step 1) (BR-TRE-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | A line below zero that is a transfer to another bank account of the company: "Transferencia entre cuentas propias" and the receiving account. The movement's line 1 (the sending account's credit) is matched; the receiving account's line 2 is matched later in that account's reconciliation |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/lines/{lineId}/movement`: synchronous. `@RequiresPermission("bank_movement.create")` and the service requires `bank.reconcile` (E1). **`Idempotency-Key` required** (it posts an entry). Body: UC-TRE-007's without `bankAccountId` and `amount`; `date` optional (by default the later of the line's date and the statement's month's first day); `bankReference` optional (the line's by default, required when it has none).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "kind": "NOTA_DEBITO_BANCARIA", "concept": "Comisión por manejo de cuenta", "counterpartAccountId": "0193a5c2-8a00-7b10-9c01-0000000006c2",
  "costCenterId": "0193c1a0-1b00-7a10-8c01-000000000c01" }
```

**Sample Response** `201`, `Location: /api/v1/bank-movements/{id}`, `ETag: "1"`: the movement's shape with `amount` 4500, `date` the line's, `bankReference` the line's, `entry` `{ "number": "EG-2026-000031", "status": "POSTED" }`, and `"match": { "id": "…" }`.

**Error codes:** `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_LINE_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `VALIDATION_FAILED` (400), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-012-01 | Record a fee on screen | A statement the spec imports with a fee line of −45.00; the treasurer | "Registrar movimiento" on the line, an expense account, "Registrar" | The notice with the entry's number; the line under "Conciliadas" | The movement shows in "Movimientos bancarios"; in `finally` the match is removed and the movement voided by the finance manager | e2e |
| TC-TRE-012-02 | A debit note from a line | A line of −4 500 dated the 30th | The sample | `201`, `Location`, `ETag: "1"` | `NOTA_DEBITO_BANCARIA` of 4500 dated the 30th with the line's reference; the entry `EG` posted, line 1 crediting the bank's ledger account; a live match of the line and line 1; the line `CONCILIADA`; the statement's version +1; `bank_movement.create`, `journal_entry.post` and `bank_match.create` | api |
| TC-TRE-012-03 | Kinds and the line's sign, dates | A line above zero and one below | A deposit and a credit note on the one above; a debit note on it; a transfer on the one below with a receiving account; a date the day before the line; a date after the month end; a line with no reference and no `bankReference`; (the clock on the 20th) a date the day after today, a line dated after today with no date, then today | `201`, `201`, `422 TRE_LINE_AMOUNT_MISMATCH`, `201`; `400` with `OUT_OF_RANGE` on `date` twice; `400` with `REQUIRED` on `bankReference`; `400` with `OUT_OF_RANGE` on `date` (`max` today) twice, then `201` dated today | The transfer's match names its line 1 (the sending account); nothing recorded by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-TRE-012-04 | UC-TRE-007's checks and the period | A line in a month whose period is closed; the cash account; a matched line; a statement whose previous is open | A movement on each | `409 JRN_PERIOD_CLOSED`; `400` with `REFERENCE_NOT_ALLOWED` on `counterpartAccountId`; `409 TRE_LINE_STATUS_INVALID`; `409 TRE_STATEMENT_PREVIOUS_OPEN` | No movement, entry, number or match; the same line recorded from the next month's statement (A1) with a date in it gives `201`; a carried line with an October date is `400` `OUT_OF_RANGE` on `date` (`min` November 1st), without a date `201` dated November 1st; the same while October's period is still open and only its reconciliation closed (fix round of 10a, P3) | api |
| TC-TRE-012-06 | A line posts once (BR-TRE-016) | A line recorded as a deposit, its match removed | A second movement from it; a card settlement from it; a match with its own movement; the movement voided by another person, then a movement from it | `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT` and its id, twice; `201`; `201` | The movement names its line (`statement_line_id`); no settlement written | api |
| TC-TRE-012-07 | The database keeps one posting per line | A movement recorded from a line | As the owner role: a second live movement of the line; a movement whose kind's sign is not the line's; a movement of a line that gave a live settlement; a void that changes the line; (10a-2) the live movement's claim released alone, and a second claim of the movement | Refused by `bank_movement_line_uq`; by the guard; by the line's live claim (`bank_statement_line_claim_line_uq`: the settlement's claim, then the movement's); by the guard (a void changes only its state); at commit by the movement's agreement ("holds the line's claim"), and by `bank_statement_line_claim_document_uq` | Since 10a-2 the third break meets the claim, not the guard: the settlement and its claim are forged as the application writes them, then a movement's claim of the same line (the guard's pairwise check is removed) | api |
| TC-TRE-012-08 | A void's release and a new posting of its line at once (BR-TRE-016; 10a-2) | A movement recorded from a line, its match removed | The movement's void and a new movement from the line, at once, four times; then, as the owner role, the claim released in one transaction and a new claim of the line inserted in another | The void `200`; the new movement `201` or `409 TRE_LINE_STATUS_INVALID` `POSTED`; the new claim waits for the releasing transaction (it never takes the line's lock) and, the release rolled back, is refused by `bank_statement_line_claim_line_uq` | Never two live claims or movements of the line; the live claim is the live movement's; no deadlock; after the void and the match's removal a new movement `201` | api |
| TC-TRE-012-09 | The line's reference once per bank account and kind (E10, BR-TRE-018) | Two lines of one statement with the slips `DEP-9` and `dep-9` | A deposit from the first line; one from the second with the line's reference; again with `bankReference` `DEP-9B` | `201`; `409 TRE_REFERENCE_DUPLICATE` with the first movement's type and id; `201` | One movement after the refusal | api |
| TC-TRE-012-05 | Permissions, replay, tenant isolation | Tenants A and B | As a user with `bank_movement.create` and not `bank.reconcile`; as one with `bank.reconcile` only; the same key and body twice; as B on A's statement and line | `403` with `bank.reconcile`; `403` with `bank_movement.create`; the stored `201`, one movement; `404 RESOURCE_NOT_FOUND` | Nothing written by the refusals | api |

### UC-TRE-013: Close a month's reconciliation

**Goal:** The treasurer closes the month: the bank and the books agree, the differences are only the items in transit, and what was matched stays matched.

**Description:** Closes an `ABIERTO` statement whose previous month is `CERRADO` (or that is the account's first) with the closing balance the bank's statement shows (BR-TRE-012). The checks: the opening balance plus the movement lines equals that closing balance (every line imported); the book balance of the bank account's ledger account at the month end, less the unmatched book items dated on or before it, plus the unmatched statement lines of the account up to this statement, equals it too; no match names an entry voided since; and no matched entry's document waits for an outside party (a sale pending certification or cancellation, asked of `treasury.api.ReconciliationHolds`, which `sales` implements). The close freezes the closing balance, the book balance, the four outstanding totals and the list of outstanding items (`bank_statement_outstanding`), and from then on the matched items cannot be voided (BR-TRE-013). The book balance and the outstanding book items are read in one statement (one moment of the books: a posting that commits meanwhile is in both or in neither; security review LOW-1, fix round of 10a); the close does not hold the account's postings. The second check follows from the first: with every match balanced and the bank account's ledger account frozen, the book balance less the outstanding book items plus the outstanding bank lines always equals the opening plus the lines (the matched items and lines are equal, and each side's remainder is outstanding). It is kept as a cross-check, computed independently from the ledger, so data broken outside the rules (a row changed by hand, a defect) is refused rather than frozen; through the API it cannot fail, since the opening line, its one way to fail, cannot be discarded (UC-TRE-025 E4).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Cerrar conciliación" on the statement's page; types the bank's final balance; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement `ABIERTO`, its previous `CERRADO` or none.

**Postconditions (Success):** The statement `CERRADO` with `closing_balance`, `book_balance`, the outstanding totals, `closed_at`, `closed_by`, its `version` one higher; the outstanding items frozen with the close's number; an `audit_event` `bank_statement.close` (WARNING, like a period's close but not critical: it can be reopened by another person) with the bank account, the month and the figures.

**Rules:** BR-TRE-012, BR-TRE-011, BR-APR-005

**Prototype:** none: the sketch has no close.

**Lock order:** the bank account `FOR SHARE` → the statement `FOR NO KEY UPDATE` → its previous `FOR SHARE` → the entries of its live matches `FOR SHARE` in id order (`AccountLines.lock`) → the reads (`ReconciliationHolds`, the balance, the outstanding items) → the writes ("Entities", "Lock order").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cerrar conciliación": the dialog shows the opening balance, the lines' total, the computed final balance, the book balance, the outstanding totals and the difference, and asks for "Saldo final según el banco" (prefilled with the last line's running balance when the lines carry one). Confirms |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/close` with `{ "closingBalance": … }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`closingBalance` an integer within ±100 000 000 000 000) |
| 4 | System | In one transaction, in the lock order above: the statement `ABIERTO` (E3) and the version (E9); the previous `CERRADO` (E4); the lines (E5); the matches' entries locked and live (E7); the documents' holds (E8); the book balance at the month end (`AccountLines.balance`) and the outstanding items, and the equation (E6) |
| 5 | System | Sets `CERRADO` with the figures, who and when, raising the version; inserts the outstanding items with the close's number; inserts the `audit_event`; the database checks the close at commit |
| 6 | System | Answers `200` with the statement's shape (frozen figures, `difference` 0) and the new `ETag` |
| 7 | Web | Shows "Se cerró la conciliación de {mes}." and offers the report (UC-TRE-014) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `REQUIRED`, `INVALID_FORMAT` or `OUT_OF_RANGE` on `closingBalance`; `UNKNOWN_FIELD`; `400`. The statement unknown or another tenant's: `404` |

**E3: Not open** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is `CERRADO` or `DESCARTADO`, also when two closes run at once and the other got there first. Answers `409` with `params.status` |

**E4: The previous month is open** (at Step 4) `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with the previous statement's `statementId`, `year` and `month` |

**E5: The lines do not reach the bank's balance** (at Step 4) `TRE_RECONCILIATION_LINES_INCOMPLETE` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The opening balance plus the movement lines is not `closingBalance`. Answers `422` with `params.openingBalance`, `params.linesTotal` and `params.closingBalance`; nothing changes |
| 2 | Web | Says a line is missing or wrong, or the typed balance is |

**E6: The reconciliation does not balance** (at Step 4) `TRE_RECONCILIATION_UNBALANCED` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `bookBalance − (bookDebits − bookCredits) + (bankCredits − bankDebits)` is not `closingBalance`. Answers `422` with `params.bookBalance`, `params.outstandingBook`, `params.outstandingBank`, `params.closingBalance` and `params.difference`. A defence in depth: with E5 passed and the matches balanced it holds by construction, so it fails only on data changed outside the API (a discarded opening line, a match row edited by hand); an unexplained posting on the account is not a failure but an outstanding book item |

**E7: A match names a voided entry** (at Step 4) `TRE_RECONCILIATION_MATCH_VOIDED` (BR-TRE-012, BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A live match of the statement holds an item whose entry is `VOIDED` (voided while the statement was open, UC-TRE-011 A2), unless (since slice 12e stage 1b, user decision 2026-12-07, conflict #13) the entry's reversal is dated after the month's end or the same match holds that reversal: such a match stays valid. Answers `409` with `params.entries` (their numbers) |
| 2 | Web | Lists the matches to remove (UC-TRE-023) |

**E8: A matched document waits for an outside party** (at Step 4) `TRE_RECONCILIATION_DOCUMENT_PENDING` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `ReconciliationHolds` (sales) names matched entries of sales pending certification or with their cancellation pending (ADR-0018): their entries may still be reversed by the certifier's answer. Answers `409` with `params.holder` `SALE` and `params.entries` |
| 2 | Web | Says to wait for the certifier and close again |

**E9: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement changed since it was read (a match, an import). Answers `412` with `params.current` |
| 2 | Web | Reloads the figures and asks again |

**E10: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E11: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A void of a matched document holds its entry past the lock timeout: `503` with `Retry-After: 1`; nothing changes (after the void the close finds the match voided, E7) |

#### Alternative Flows

**A1: A void and the close at the same moment** (at Step 4) [api] (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The close holds the matched entries `FOR SHARE`; a void locks its entry `FOR NO KEY UPDATE`. Whichever comes first wins: a void first makes the close find the match voided (E7); a close first makes the void find the reconciliation closed (`TRE_ENTRY_RECONCILED`) |

**A2: The month with nothing outstanding** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every line and every book item of the month matched: the outstanding totals are 0 and the book balance equals the bank's |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/close`: synchronous. **`If-Match` required** (the statement's version: a close confirms the figures the user saw). `Idempotency-Key` not used: the version makes a repeat harmless (`409` or `412`). Body `{ "closingBalance": <cents> }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "14"`

```json
{ "closingBalance": 1650400 }
```

**Sample Response** `200`, `ETag: "15"`: the statement with `"status": "CERRADO"`, `closingBalance` 1650400, the frozen `bookBalance` and `outstanding`, `difference` 0, `closedAt`, `closedBy`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `TRE_RECONCILIATION_LINES_INCOMPLETE` (422), `TRE_RECONCILIATION_UNBALANCED` (422), `TRE_RECONCILIATION_MATCH_VOIDED` (409), `TRE_RECONCILIATION_DOCUMENT_PENDING` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-013-01 | Close on screen | A statement the spec imports and matches fully, for the seeded "BAC Monetaria quetzales" | "Cerrar conciliación", the final balance, confirm | The notice; the statement "Conciliado" with its figures | "Importar" and "Conciliar" no longer offered; in `finally` the administrator reopens it (UC-TRE-024) and the spec discards its lines | e2e |
| TC-TRE-013-02 | Close with items outstanding | A first statement: opening 1 000 000 matched with the go-live entry; a deposit in the books not in the bank (+200 000); a cheque in the books not cleared (−150 000); a bank fee not in the books (−4 500); the rest matched | Close with the bank's balance | `200`, `ETag` +1 | `bookBalance` at the month end; `outstanding` `bookDebits` 200000, `bookCredits` 150000, `bankDebits` 4500; `difference` 0; four outstanding items frozen with close number 1; one `audit_event` `bank_statement.close` WARNING with the figures | api |
| TC-TRE-013-03 | The checks (E3 to E6) | A closed statement; one whose previous is open; one with a line missing; a first statement whose opening line is left unmatched while the book's opening is too; a first statement whose opening line the owner role set `DESCARTADA` by SQL | Close each | `409 TRE_STATEMENT_STATUS_INVALID`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `422 TRE_RECONCILIATION_LINES_INCOMPLETE` with the three figures; the fourth closes (both openings outstanding: the opening line under bank credits, the book's opening under book debits); the fifth `422 TRE_RECONCILIATION_UNBALANCED` with `difference` the opening | Nothing changes for the refusals | api |
| TC-TRE-013-04 | A voided match and a pending sale (E7, E8) | A match of a payment voided since; a match of a cash sale received on the bank account and still `PENDIENTE` (the certifier unreachable) | Close; remove the first match and close; certify the sale and close | `409 TRE_RECONCILIATION_MATCH_VOIDED` with the entry's number; `409 TRE_RECONCILIATION_DOCUMENT_PENDING` with `holder` `SALE`; `200` | | api |
| TC-TRE-013-05 | Versions | A statement at version 7 | `If-Match: "6"`; no header | `412` with `current` 7; `428` | Unchanged | api |
| TC-TRE-013-06 | A void and the close at once (A1) | A statement whose match holds a bank movement | The close and the movement's void (UC-TRE-008) together, many times | Either the close `200` and the void `409 TRE_ENTRY_RECONCILED`, or the void `200` and the close `409 TRE_RECONCILIATION_MATCH_VOIDED` | Never a closed statement with a voided match; no deadlock | api |
| TC-TRE-013-07 | The database keeps the close | An open statement | As the owner role: set `CERRADO` with figures that disagree with its lines and matches; with the previous open; change a frozen figure of a closed one; set `closed_by` to someone else than the updater | The database refuses each | The statement's guard and its commit-time check name the failure | api |
| TC-TRE-013-08 | Tenant isolation and no permission | A statement of tenant A | Close as B; as the auditor | `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` with `bank.reconcile` | A's statement unchanged | api |
| TC-TRE-013-09 | Every module's void is refused while its item is reconciled (BR-TRE-013; UC-PAY-010 E10, UC-SAL-010 E10, UC-POS-006 E10, UC-JRN-004 E12) | November closed with matches of: a posted supplier payment; a receipt by transfer; a cash deposit of a session still open; a deposit made after a session's close; a manual entry on the bank's ledger account | Void each, each by a person other than its author; then reopen November (UC-TRE-024) and void each again | `409 TRE_ENTRY_RECONCILED` with `bankAccountId`, `statementId`, `year` 2026 and `month` 11 for each; after the reopening `200` for each | After each refusal the document, its entry, its balances and the `RV` counter unchanged (no number taken); after the voids each match names a voided entry and November's close is refused (E7); `bankAccountId` and `statementId` only for a voider with `bank.read`, the month to all (fix round of 10a) | api |
| TC-TRE-013-10 | A reconciled sale is refused before the certifier (UC-SAL-004 E16) | A certified cash sale received on the bank account, matched in November, November closed | Void it as the finance manager; reopen November and void it again | `409 TRE_ENTRY_RECONCILED`; then the void proceeds (`200`) | The simulator counted no `find` and no `cancel` for the refused attempt; the sale `CERTIFICADO` at its version, no `CANCEL` outbox row, no `sale.void_request` | api |
| TC-TRE-013-11 | The database refuses a reconciled void (BR-TRE-013) | An entry matched in a closed statement; another matched in an open one | As the owner role, the void as the ledger writes it (the mirrored reversal, the original `VOIDED`) on each | The first refused naming BR-TRE-013; the second passes the guard (rolled back) | Treasury's guard on `journal_entry` | api |
| TC-TRE-013-12 | The close reads the books at one moment (fix round of 10a, security review LOW-1) | A first statement (opening 300, a line of 1 000) with a deposit of 1 000 unmatched | A second session holds `journal_entry` with a posting of 500 on the bank's ledger account, uncommitted; the close starts, waits for the table, and the session commits | `200`; `bookBalance` 1 500 and outstanding book debits 1 500 | Read in two statements the close answers `TRE_RECONCILIATION_UNBALANCED` (the deliberate break) | api |
| TC-TRE-013-13 | The frozen book balance is the ledger's | A movement voided in the month | Close | `200` | `bookBalance` equals the ledger's balance of the account at the month end (the voided entry and its reversal left out on one side, cancelling on the other) | api |
| TC-TRE-013-14 | A month between an entry and its later reversal ties (user decision 2026-12-07, conflict #13) | A manual entry of 30 000 dated 15 October voided with its reversal on 5 December; November's first statement (a deposit of 1 000 matched) | List November's pending items, close it; in December match the entry with its reversal and close | The entry pending in November; `200` with `bookBalance` 31 000 and `bookDebits` 30 000; both pending in December, matched as one chain, `200` with nothing outstanding | Before slice 12e stage 1b November would not tie (the balance held the entry, the book items neither line) | api |
| TC-TRE-013-15 | A closed month that held the entry outstanding is unchanged (user decision 2026-12-07, conflict #13) | November closed with a manual entry of 30 000 outstanding | Void it with a December reversal; read the report; reopen November and close it again | `200`; the report's book balance, groups and items unchanged, the frozen outstanding rows unchanged; the close `200` with the same figures | The entry is still November's book item | api |
| TC-TRE-013-16 | A match of an open month stays when the reversal falls in a later month, not in the same month (BR-TRE-013, user decision 2026-12-07, conflict #13) | A manual entry matched in open November; another matched in BAC's open November | Void the first with a December reversal, close November, read December's pending items, close December; void the second with a November reversal, close BAC's November, remove the match, match the entry alone with the line, match it with its reversal, close | `200`, `200`, the reversal alone pending (-30 000), `200`; `200`, `409 TRE_RECONCILIATION_MATCH_VOIDED`, `200`, `422 TRE_MATCH_ITEM_INVALID` `VOIDED`, `201`, `200` | The month closes with the match of an entry voided later | api |
| TC-TRE-013-18 | A reconciled document of every module voided across its closed month (BR-TRE-013, BR-TRE-011, BR-JRN-019; user decision 2026-12-08, conflict #14) | In November: a supplier payment, a receipt by transfer, a closed session's deposit, a bank movement, a cash sale into the bank account and a card settlement from its payout line, each matched in November's statement, which is closed; then 3 December with November closed | Void each, as another person with each void's permission; import December's statement | Each `200`, except the sale's, `409 JRN_PERIOD_CLOSED` with `month` 11 (a-12, UC-SAL-004 E7; the sale stays `CERTIFICADO`); each other entry `VOIDED` with a reversal dated 03/12; November's statement `CERRADO` with its six matches `ACTIVA`; December's unmatched book items are exactly the five reversals, each naming its original | The card settlement's agreement accepts the closed statement's match (`V20261209000800`); its claim released | api (`integrations`) |
| TC-TRE-013-17 | A closed month's match holds a void only when the reversal would fall in it (BR-TRE-013, user decision 2026-12-07, conflict #13) | A manual entry matched in November, November closed | As the owner role, the void as the ledger writes it with a November and with a December reversal; then the application's void with no date, with 25 November, with 3 December; reopen November and close it again | The database refuses the first (BR-TRE-013) and passes the second; `409 TRE_ENTRY_RECONCILED` twice, then `200`; the statement `CERRADO` and its match `ACTIVA`; the close `200` | `bank_statement_close_verify` accepts the match | api |

**Where these tests live.** A test reaches no module above its own (`ModuleDependencyTest`), so the cases that involve the documents of `purchasing` and `sales` (TC-TRE-011-02, TC-TRE-013-04, TC-TRE-013-09, TC-TRE-013-10, TC-TRE-013-18, TC-TRE-022-02) run in `integrations`, the lowest module above both, as the cash-session tests do; the others run in `treasury`.

### UC-TRE-014: Bank reconciliation report

**Goal:** The user prints or downloads the month's reconciliation of a bank account (estado de conciliación bancaria), for the accountant and the auditor.

**Description:** For one bank account and month: the bank's final balance, plus the deposits in transit (book debits not on the statement), less the cheques and payments not yet cleared (book credits), less the bank's credits not in the books, plus the bank's debits not in the books, equals the book balance at the month end; each group with its items (date, document or line, reference, description, amount). A `CERRADO` month answers its frozen close (the latest after a reopening); an `ABIERTO` month answers the live figures marked as a draft (`final` false). JSON for the screen, CSV with `Accept: text/csv` (the rules of `UseCase-FIN.md`, "Common to every report": UTF-8 with BOM, Spanish headers, amounts as decimal text, formula cells escaped, `report.export` audited), and print by the web. Its layout follows the groups below until the accountant answers a-35 (a format required by the auditors). **10a-2** (designed and built 2026-11-27; tested under UC-POS-010, TC-POS-010-16, and UC-SAL-011, TC-SAL-011-08): a deposit correction and a cheque's return are book items of the bank's ledger account like any other, dated the day they are recorded and never voiding the deposit's or the receipt's entry, so a month already closed keeps its figures; until matched, a credit of the bank (a `FALTANTE`, an `OTRA_CUENTA` on the deposit's account, a return) is listed under `CHEQUES_EN_CIRCULACION` and a debit (a `SOBRANTE`, an `OTRA_CUENTA` on the other account) under `DEPOSITOS_EN_TRANSITO`. A deposit the bank never credited and its `FALTANTE` (or a deposit moved whole to another account and its `OTRA_CUENTA`) are matched together without a line (UC-TRE-011 A5, the user's decision of 2026-11-27), after which both are listed apart under "Partidas compensadas sin línea del banco" (`offsetMatches`, below) and in no group; until then both stay listed, cancelling out. **Partidas compensadas sin línea del banco** (the user's decision of 2026-11-27 on the security review's M1): the answer's `offsetMatches` lists the statement's live matches of book items alone (`line_count` 0), oldest first, each `{ matchId, createdAt, items: [{ date, number, reference, description, amount (signed cents, debit less credit), entryId, lineNo, entryStatus }] }`, its items in the books' order; outside the four groups and the difference (its items are matched and add up to zero). It is derived from the statement's matches for an open and a closed month alike, not from the close's frozen rows: a match is removed only while its statement is `ABIERTO` (UC-TRE-023), so a `CERRADO` statement's are those of its last close, and no stored snapshot changes. The CSV adds their rows after the groups, Grupo "Partidas compensadas sin línea del banco", amounts signed; the web shows and prints the group. Tested by TC-TRE-011-11 (a draft and a closed month, JSON and CSV) and TC-TRE-011-15. **Permission** (Claude's choice, approved with the use cases 2026-11-26): `bank.read`, not `report.read`: it lists the bank's lines and the bank account's book items, which the reconciliation's readers see; `CONTADOR` does not hold `bank.read` today.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | "Estado de conciliación" on a statement's page; "Imprimir" or "Descargar CSV" |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read. A CSV download writes the `audit_event` `report.export` with `bank-reconciliation` and its parameters.

**Rules:** BR-TRE-012, BR-APR-005

**Prototype:** none: the sketch has no report.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Estado de conciliación" |
| 2 | Web | Sends `GET /api/v1/reports/bank-reconciliation?bankAccountId=…&year=…&month=…` |
| 3 | System | Validates the parameters; reads the statement under RLS: its frozen figures and items when `CERRADO`, the live ones otherwise |
| 4 | System | Answers `200` with `{ bankAccount, year, month, status, final, closingBalance, bookBalance, groups: [{ code, total, items: [...] }], offsetMatches: [...], difference, closedAt, closedByName }`; groups `DEPOSITOS_EN_TRANSITO`, `CHEQUES_EN_CIRCULACION`, `CREDITOS_BANCO_NO_REGISTRADOS`, `DEBITOS_BANCO_NO_REGISTRADOS` |
| 5 | Web | Shows the report with its print layout (company, bank account, month, "Borrador" while open) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing or malformed `bankAccountId`, `year` or `month`, or an unknown parameter: `400` with `params.param` |

**E3: No statement for the month** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The bank account has no live statement for the month, or is another tenant's: `404` |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the same request with `Accept: text/csv` |
| 2 | System | Answers the file `conciliacion-<cuenta>-<año>-<mes>.csv`: one header block (Cuenta bancaria, Mes, Saldo según banco, Saldo según libros, Estado) and one row per item with Grupo, Fecha, Número, Referencia, Descripción, Monto; writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/bank-reconciliation`: synchronous, served by `treasury` (as the sales book by `sales`). Query: `bankAccountId`, `year`, `month`, all required. Not paginated: a month's outstanding items are bounded (the account's unmatched lines and unmatched book items, a few dozen in a reconciled account) and listed whole. Items in each group by date, then number or position, then id. `Accept: application/json` or `text/csv`.

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-014-01 | Report on screen | The statement the spec closes in TC-TRE-013-01 | "Estado de conciliación" | The four groups and both balances | "Imprimir" opens the print layout | e2e |
| TC-TRE-014-02 | A closed month is frozen | The close of TC-TRE-013-02; afterwards an outstanding deposit voided (it was unmatched) | `GET` | `200` | `final` true; the groups as at the close: the voided deposit still listed under `DEPOSITOS_EN_TRANSITO`; the totals add up: bank + deposits − cheques − bank credits + bank debits = book balance | api |
| TC-TRE-014-03 | An open month is a draft, CSV | An open statement | `GET`; `Accept: text/csv` | `200` with `final` false and live figures; the CSV | The CSV's BOM, Spanish headers, amounts as `1234.56`, a description beginning with `=` prefixed by an apostrophe; one `report.export` | api |
| TC-TRE-014-04 | Parameters, isolation, permission | none | No `month`; `month=13`; `foo=1`; a month with no statement; A's bank account as B; as a user without `bank.read` | `400 QUERY_PARAM_INVALID` three times; `404` twice; `403` with `bank.read` | | api |

### Card settlements (increment 10a)

**The card settlement's shape** (`CardSettlementResponse`), in every answer of UC-TRE-015 to UC-TRE-018:

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `bankAccount` | `{ id, name, bankName, active }` the payout was paid into |
| `date` | ISO date of the payout and of its entry |
| `processor`, `processorReference` | The processor's name (1 to 80) and its batch or payout number (1 to 30) |
| `gross`, `fee`, `net` | Cents: the card sales settled, the commission (IVA inside, not split until a-31 is answered), and what the bank received (`gross − fee`, above zero) |
| `concept` | Text, the entry's concept |
| `branch`, `costCenter`, `businessLine`, `project` | `{ id, code, name, active }` or `null`, on every line of the entry |
| `status` | `REGISTRADA` or `ANULADA` |
| `entry`, `reversal` | `{ id, number, status }` of its entry; `{ id, number }` of the reversal once voided, else `null` |
| `statementLine` | `{ id, statementId }` of the payout line it was recorded from (always set: the user's decision 2026-11-26) |
| `match` | `{ id, statementId, year, month }` of the live match of its entry's bank line, else `null` |
| `voidReason`, `voidedAt`, `voidedBy`, `voidedByName` | Set once voided, else `null` |

### UC-TRE-015: Record a card settlement

**Goal:** The treasurer records what a card processor paid for the card sales, with its commission, and the card receivable goes down by what was settled.

**Description:** Records the payout and posts its entry `IN` in the same transaction through `ledger.api.Postings` (BR-TRE-014): line 1 the debit of the net on the bank account's ledger account, line 2 the debit of the commission on the account the system role `CARD_FEES` names (no line when it is 0), line 3 the credit of the gross on the account the role `CARD_RECEIVABLES` names. The commission's IVA, if the processor charges any, stays inside the commission until the accountant answers a-31: today it is all expense, and no IVA credit is taken. Which account `CARD_FEES` names is a-33; whether the processor withholds IVA or ISR from the payout, which this entry has no line for, is a-34. The gross may not exceed the card receivables still unsettled, the balance of the `CARD_RECEIVABLES` account (read through `ledger.api.AccountLines.balance`) both up to the settlement's date and over all dates; the company's settlements are taken one at a time (a transaction-level advisory lock per company, as `auth` does for its user changes), so two settlements cannot both use the same balance. **How the unsettled amount is known** (Claude's choice for the user): the account's balance, not a list of the card sales a settlement clears. Reasons: a processor pays a batch whose sales the company does not pick one by one (a payout mixes days and branches), the account holds only card sales and their settlements while the role names it, and its balance is what the books say is owed by the processors; a list of sales would need a sales-to-settlement link the processors' reports do not give. It is not a bank movement (BR-TRE-004, BR-TRE-005). **It is recorded only from its payout line on an imported statement, and matched with it at once** (the user's decision 2026-11-26): the bank account is the statement's, the net is the line's amount, and there is no settlement without a line nor one matched later.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Registrar liquidación de tarjetas" on a pending statement line above zero (the statement's page, UC-TRE-019); fills the dialog; "Registrar" |

**Preconditions:** Permissions `bank.read`, `bank.reconcile` and `bank_movement.create`; for the pickers `dimension.read`. A pending payout line above zero in a statement where matching is allowed (BR-TRE-011). The roles `CARD_RECEIVABLES` and `CARD_FEES` (when the commission is above 0) name accounts; an open period for the date.

**Postconditions (Success):** A settlement `REGISTRADA`; its entry `POSTED` with origin `TREASURY`, document `CARD_SETTLEMENT`, purpose `MAIN`, type `IN`, `reference` the processor's reference; the bank account marked as having movements (BR-TRE-008); a match of the payout line and the entry's line 1, the line `CONCILIADA`, the statement's version one higher; an `audit_event` `card_settlement.create` (INFO) with the bank account, the processor, its reference, gross, commission, net and the entry's number, the ledger's `journal_entry.post`, and `bank_match.create`.

**Rules:** BR-TRE-014, BR-TRE-015, BR-TRE-016, BR-TRE-008, BR-COA-007, BR-JRN-013, BR-SAL-035, BR-APR-005

**Revision 14f stage 2** (2026-12-11, BR-TRE-014 as revised; c-50 a provisional): the body may carry `vatWithheld`, the IVA the processor withheld; the net is the gross less the commission less it (E10 when nothing is left, checked before the line's amount, E8); step 4 reads the role `VAT_WITHHELD_RECEIVED`'s account when it is above 0 (E6 with that role); the entry debits it after the commission's line (or as line 2) and credits the gross last; the response and UC-TRE-016/017 carry `vatWithheld`, and a void (UC-TRE-018) reverses its line with the others. The dialog suggests 15 % of the IVA inside the gross (slice 14f stage 4).

**Prototype:** none: card sales post to `112010103` "Tarjetas por liquidar - POS" (`postSale38` L10972-10974) and nothing ever settles them (prototype-scout 2026-11-26).

**Lock order:** the bank account (`markUsed` on its first movement, else `FOR SHARE`) → the statement `FOR NO KEY UPDATE`, its previous `FOR SHARE` and the line `FOR UPDATE` → the company's settlement lock (`pg_advisory_xact_lock` of `treasury.card-settlement:<tenant>`) → the balances read → `Postings.post` (the accounts and dimensions shared, the period shared, the `IN` counter).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Registrar liquidación de tarjetas" on a pending line above zero: the bank account is the statement's and the net the line's amount, both fixed; the date the line's (changeable up to the month end or today, whichever comes first); the processor's reference the line's (changeable); the user types the processor, the gross and the commission, whose difference must be the line's amount, the concept and the dimensions; "Registrar" |
| 2 | Web | Sends `POST /api/v1/card-settlements` with the body, `statementLineId`, and an `Idempotency-Key` |
| 3 | System | Checks `bank.reconcile` besides the endpoint's `bank_movement.create` (E1); validates the body (types, limits; `fee` below `gross`; unknown fields refused) |
| 4 | System | In one transaction, in the lock order above: the bank account the company's, active and in GTQ (E3; `markUsed` on its first movement); the statement and the line (E8: the line pending, above zero, of that bank account, in a statement where matching is allowed; the net equal to the line's amount; the date within the line's date and the earlier of the statement's month end and today); the dimension values the company's; the roles' accounts (`SystemAccounts.accountFor`, E6); takes the company's settlement lock; reads the `CARD_RECEIVABLES` account's balance up to the date and over all dates (E5) |
| 5 | System | Posts the entry through `Postings.post` (UC-JRN-001's checks: the accounts posting and active, the dimensions each line requires and their state, the period of the date open, the next `IN` number; E7); inserts the settlement `REGISTRADA` with its entry and its line; inserts the match of the line and the entry's line 1, sets the line `CONCILIADA`, raises the statement's version; inserts the `audit_event`s |
| 6 | System | Answers `201` with the settlement (`statementLine` and `match` set), `Location` and `ETag` |
| 7 | Web | Shows "Se registró la liquidación {número de partida}." and opens its page (UC-TRE-017) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `bank_movement.create`: `403` with `params.permission` = `bank_movement.create`; with it but without `bank.reconcile`: `403` with `bank.reconcile` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`statementLineId`, `bankAccountId`, `date`, `processor`, `processorReference`, `gross`, `fee`, `concept`), `INVALID_FORMAT` (a date, a UUID, an amount not an integer), `OUT_OF_RANGE` (`gross` below 1 or above 1 000 000 000 000; `fee` below 0 or not below `gross`, with `params.max`; `date` after today), `TOO_LONG` (`processor` over 80, `processorReference` over 30, `concept` over 200), `UNKNOWN_FIELD` (`net`, `status`, or an unknown field) |

**E3: The bank account cannot be used** (at Step 4) `VALIDATION_FAILED` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | On `bankAccountId`: `REFERENCE_NOT_FOUND` (not a bank account of the company), `REFERENCE_INACTIVE`; a dimension id not a value of its kind: `REFERENCE_NOT_FOUND` on its field |

**E4: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another settlement of the company, a close of the period or another writer holds a lock past the timeout: `503` with `Retry-After: 1`; nothing is saved |

**E5: Above the unsettled card receivables** (at Step 4) `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The gross is above the `CARD_RECEIVABLES` account's balance up to the date, or over all dates. Answers `422` with `params.gross` and, for a holder of `report.read` only, `params.available` (the lower of the two; the account's balance, which the screen too shows only with `report.read`, fix round of 10a, security review INFO-4); nothing is saved |
| 2 | Web | Says the card sales pending settlement total Q{available} |

**E6: A role names no account** (at Step 4) `TRE_SYSTEM_ACCOUNT_MISSING` (BR-COA-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `CARD_RECEIVABLES`, or `CARD_FEES` with a commission above 0, names no account. Answers `422` with `params.role`; nothing is saved |
| 2 | Web | Points a holder of `account.update` to "Cuentas del sistema" (UC-COA-007) |

**E7: The posting is refused** (at Step 5) `JRN_PERIOD_MISSING`, `JRN_PERIOD_CLOSED`, `JRN_ACCOUNT_INACTIVE`, `JRN_LINE_DIMENSION_REQUIRED`, `JRN_LINE_DIMENSION_INACTIVE` (BR-JRN-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's answer, unchanged; `line` 1 the bank's, 2 the commission's (or the receivable's when there is no commission line), 3 the receivable's. Nothing is saved and no number is taken Since slice 13b this document stays in its own month: a closed month still refuses it (strict `Postings.checkPeriod`, UC-JRN-001 A-late step 3). |

**E8: The statement line cannot be used** (at Step 4) `TRE_LINE_AMOUNT_MISMATCH`, `TRE_LINE_STATUS_INVALID`, `TRE_STATEMENT_STATUS_INVALID`, `TRE_STATEMENT_PREVIOUS_OPEN` (BR-TRE-015, BR-TRE-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `statementLineId` names no line of the company: `400` with `REFERENCE_NOT_FOUND` on it. The net is not the line's amount, or the line is below zero (`422 TRE_LINE_AMOUNT_MISMATCH` with `lineAmount`, `amount` the net and `kind` `CARD_SETTLEMENT`); the line or the statement takes no match (as UC-TRE-011 E3 and E4); the line's bank account is not `bankAccountId` (`TRE_LINE_STATUS_INVALID` with `OTHER_ACCOUNT`); the line already gave a registered settlement (`SETTLED`) or a live bank movement (`POSTED`, BR-TRE-016, fix round of 10a; since 10a-2 stage 1 also a live deposit correction, `POSTED` with `CASH_DEPOSIT_CORRECTION`, the line's live claim; a cheque's return, `RECEIPT_RETURN`, with stage 2), both with `documentType` and `documentId`, also after that document's match was removed; the date outside the line's window, the later of the line's date and the first day of the month of the statement it is matched in, to the earlier of that month's end and today (`400` with `OUT_OF_RANGE` on `date`; the window UC-TRE-012 shares; a date after today is refused first by E2, with `params.max` today) |

**E9: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-003 E5: a replay answers the stored `201`, with no second settlement or entry |

**E10: The withholding leaves the bank nothing** (at Step 4, since slice 14f) `TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The commission plus the IVA withheld is not below the gross: `422` with `params.gross`, `params.fee`, `params.vatWithheld` and `params.max` (the gross less the commission less 1); nothing is saved |
| 2 | Web | Marks "IVA retenido" with the highest it allows |

#### Alternative Flows

**A1: No commission** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `fee` 0: the entry has two lines, the bank's debit and the receivable's credit, and `CARD_FEES` is not read |

#### API Endpoint

`POST /api/v1/card-settlements`: synchronous. **`Idempotency-Key` required** (it posts an entry). Body: `bankAccountId`, `date`, `processor` (1 to 80, trimmed), `processorReference` (1 to 30, trimmed), `gross`, `fee` (cents), since slice 14f `vatWithheld` (cents, 0 or more, optional: absent or `null` is 0; the IVA the processor withheld, BR-TRE-014 as revised), `concept` (1 to 200), `statementLineId` (required: the payout line; `bankAccountId` must be its statement's), and optionally `branchId`, `costCenterId`, `businessLineId`, `projectId`. `@RequiresPermission("bank_movement.create")` and the service requires `bank.reconcile` (E1).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "statementLineId": "0193e2a0-1c00-7a10-8c01-000000000l07", "bankAccountId": "0193c1a0-2b00-7a10-8c01-000000000k01", "date": "2026-11-04", "processor": "VisaNet", "processorReference": "LIQ-20261104-0032",
  "gross": 1250000, "fee": 43750, "concept": "Liquidación de ventas con tarjeta del 01/11/2026 al 03/11/2026",
  "branchId": "0193c1a0-1b00-7a10-8c01-000000000b01" }
```

**Sample Response** `201`, `Location: /api/v1/card-settlements/{id}`, `ETag: "1"`: the settlement's shape with `net` 1206250, `status` `REGISTRADA`, `entry` `{ "number": "IN-2026-000052", "status": "POSTED" }`, `statementLine` `{ id, statementId }` and `match` `{ id, statementId, year: 2026, month: 11 }`.

**Error codes:** `VALIDATION_FAILED` (400), `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` (422), `TRE_SYSTEM_ACCOUNT_MISSING` (422), `TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` (422, 14f), `TRE_LINE_AMOUNT_MISMATCH` (422), `TRE_LINE_STATUS_INVALID` (409), `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_STATEMENT_PREVIOUS_OPEN` (409), `JRN_PERIOD_MISSING` (409), `JRN_PERIOD_CLOSED` (409), `JRN_ACCOUNT_INACTIVE` (422), `JRN_LINE_DIMENSION_REQUIRED` (422), `JRN_LINE_DIMENSION_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-015-01 | Record on screen | The treasurer; card sales of Q500.00 at the counter (UC-SAL-003 A11) in the first demo company; `CARD_FEES` named; a statement the spec imports with a payout line of Q482.50 | "Registrar liquidación de tarjetas" on the line, gross Q500.00, commission Q17.50, "Registrar" | The notice with the entry's number; the line under "Conciliadas"; the settlement's page shows net Q482.50 | In `finally` the match is removed, the finance manager voids it and the lines are discarded | e2e |
| TC-TRE-015-02 | The entry and its match | `CARD_RECEIVABLES` on `112010103` with a balance of 1 500 000; `CARD_FEES` on a company account; a payout line of 1 206 250 | The sample | `201`, `Location`, `ETag: "1"` | `net` 1206250; the entry `IN` posted, origin `TREASURY`, document `{ CARD_SETTLEMENT, id, MAIN }`, `reference` the processor's; line 1 debit 1206250 on the bank's ledger account, line 2 debit 43750 on `CARD_FEES`'s, line 3 credit 1250000 on `112010103`, each with the branch; the card receivable's balance 250000 after; the bank account's `hasMovements` true; a live match of the line and line 1, the line `CONCILIADA`, the statement's version +1; `card_settlement.create`, `journal_entry.post` and `bank_match.create` | api |
| TC-TRE-015-03 | The unsettled amount (E5) | `CARD_RECEIVABLES` balance 100 000, of which 30 000 from a sale dated after the 4th; payout lines for each settlement below | A settlement of 100 000 dated the 4th; of 70 000 dated the 4th; then of 30 001 dated today; two settlements of 20 000 at once on the rest | `422 TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` with `available` 70000; `201`; `422` with `available` 30000; both `201` only if the balance allows both, else one `201` and one `422` | Never a settlement above the balance: the settlements serialised; a card sale voided after its settlement leaves the account below zero, which no settlement can then use | api |
| TC-TRE-015-04 | No commission, roles missing | `CARD_FEES` without an account; payout lines of the nets | `fee` 0; `fee` 100; `CARD_RECEIVABLES` cleared too and `fee` 0 | `201` with a two-line entry; `422 TRE_SYSTEM_ACCOUNT_MISSING` with `role` `CARD_FEES`; `422` with `CARD_RECEIVABLES` | Nothing saved by the refusals, no number taken | api |
| TC-TRE-015-05 | The payout line (E8) | A line of 1 206 250; a line of −500; a matched line; a line of another bank account; a statement whose previous is open; no line | The sample with the first line; with the net 1 206 249; on the line below zero; on the matched one; on the other account's; in that statement; without `statementLineId`; with an unknown one; a date before the line's; (the clock on the 26th, a line of the 20th) a date the day after today, then today | `201` with `statementLine` and `match` set, the line `CONCILIADA`; `422 TRE_LINE_AMOUNT_MISMATCH` twice; `409 TRE_LINE_STATUS_INVALID` with `MATCHED` and `OTHER_ACCOUNT`; `409 TRE_STATEMENT_PREVIOUS_OPEN`; `400` with `REQUIRED` and `REFERENCE_NOT_FOUND` on `statementLineId`; `400` with `OUT_OF_RANGE` on `date`; `400` with `OUT_OF_RANGE` on `date` (`max` today), then `201` dated today | The statement's version +1 for the first only; nothing saved by the refusals (BR-TRE-015 as revised 2026-11-27) | api |
| TC-TRE-015-06 | Validation and the ledger | A closed period; an expense account for `CARD_FEES` that requires a cost centre | Each missing field; `fee` equal to `gross`; `"net": 1`; a closed period's date; no cost centre | `400` with the field codes of E2; `409 JRN_PERIOD_CLOSED`; `422 JRN_LINE_DIMENSION_REQUIRED` with `line` 2 | Nothing saved | api |
| TC-TRE-015-07 | Replay, isolation, permission | Tenants A and B | The same key and body twice; another body with that key; as B on A's bank account and line; as the auditor; as a user with `bank_movement.create` and not `bank.reconcile` | The stored `201`, one settlement, one match; `422 IDEMPOTENCY_KEY_REUSED`; `400` with `REFERENCE_NOT_FOUND` on `bankAccountId` and `statementLineId`; `403` with `bank_movement.create`; `403` with `bank.reconcile` | | api |
| TC-TRE-015-08 | The database keeps the settlement and its entry | A recorded settlement | As the owner role: a settlement with no `statement_line_id`, or whose net is not its line's amount; whose net is not gross less fee; whose entry names another document, or debits another account on line 1, or credits another than the role's; a change of the gross; a delete; its entry voided alone; its match written in a savepoint, with the match's and the line's guards off (the settlement's own test that the match is of its transaction, `xmin`, owed from stage 2); a settlement of a line that gave a live bank movement (BR-TRE-016, fix round of 10a); (10a-2) a settlement without its line's claim | The database refuses each | The checks, the guard and the deferred agreement checks name the failure; no delete grant. Since 10a-2 the forge writes the payout line's claim as `StatementPostings` does (without it the forge itself fails at commit), and a settlement of a line that gave a live movement (the movement's match removed first) meets the line's live claim, `bank_statement_line_claim_line_uq` (the guard's pairwise check, which refused it before, is removed) | api |
| TC-TRE-015-09 | A voided settlement frees its line (BR-TRE-016) | A settlement voided (its match removed by the void); then a deposit recorded from its line and its match removed | A movement from the line; a settlement from it | `201`; `409 TRE_LINE_STATUS_INVALID` `POSTED` with `documentType` `BANK_MOVEMENT` | A line whose settlement lives refuses a movement (`POSTED`, `CARD_SETTLEMENT`), TC-TRE-015-05 | api |
| TC-TRE-015-11 | The IVA withheld (BR-TRE-014 as revised; slice 14f) | Card sales of 2 000 000; payout lines of 1 186 161 and 49 000; the role `VAT_WITHHELD_RECEIVED` first naming no account | Gross 1 250 000, fee 43 750, `vatWithheld` 20 089 (15 % of the IVA inside); the role named, the same; gross 50 000, fee 0, `vatWithheld` 1 000 | `422 TRE_SYSTEM_ACCOUNT_MISSING` with `role` `VAT_WITHHELD_RECEIVED`; `201` with `net` 1 186 161 and `vatWithheld` 20 089; `201` | Lines bank 1 186 161 Dr, fees 43 750 Dr, 112020106 20 089 Dr, receivables 1 250 000 Cr; without a fee the withholding is line 2; the row keeps the role's account; the audit event names it | api |
| TC-TRE-015-12 | What the withholding refuses (E2, E8, E10) | A payout line of 10 000 | Gross 10 000, fee 500, `vatWithheld` 9 500; `vatWithheld` -1; `"x"`; 100 (the net 9 900 not the line's); `null` | `422 TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH` with `max` 9 499; `400 OUT_OF_RANGE`; `400 INVALID_FORMAT`; `422 TRE_LINE_AMOUNT_MISMATCH` with `amount` 9 900; `201` with `vatWithheld` 0 | Nothing saved by the refusals | api |
| TC-TRE-015-13 | The database keeps the withholding (slice 14f) | A statement with pending payout lines | As the owner role: a withholding with the role naming no account, or on another account; with no account; the net not the gross less both; the commission and the withholding not below the gross; the entry's withholding line on another account; a void that changes the withholding; then as the application writes it, with and without a commission | Each refused; the last two pass | The refusing check's own text (`card_settlement_guard`, `card_settlement_vat_withheld_account_ck`, `card_settlement_net_ck`, `card_settlement_amounts_ck`, `card_settlement_entry_agrees`); in TC-TRE-015-08's test | api |
| TC-TRE-015-10 | The balance only for `report.read` (fix round of 10a) | 70 000 of card sales; a payout line of 100 000 | A settlement of 100 000 by a holder of `report.read`, and by one without | `422 TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` with `available` 70 000; the same with `gross` only | | api |
| TC-TRE-015-14 | The IVA withheld on screen (E10; slice 14f stage 4) | A card sale of the seeded cashier at the counter; its payout line the gross less Q1.75 and 15 % of the IVA inside the gross | From the line, the processor and the gross; "Usar sugerido"; "Registrar" | Before it the whole difference reads as the commission and the suggestion is offered; after it "IVA retenido" filled, the commission Q1.75; the settlement's page and the list show the IVA withheld beside the commission | The finance manager voids the settlement and the sale, the session is closed and the statement discarded, in `finally` | e2e |

### UC-TRE-016: List card settlements

**Goal:** The user finds the card processors' payouts recorded and what they settled.

**Description:** Returns the settlements, the latest first, with filters by bank account, dates, processor and state. The screen "Liquidaciones de tarjetas" (Tesorería y Bancos) shows Fecha, Cuenta bancaria, Procesador, Referencia, Bruto, Comisión, Neto, Estado, Conciliada, Partida; above it, "Ventas con tarjeta por liquidar", the `CARD_RECEIVABLES` account's balance for a holder of `report.read` (read by the web from the trial balance, UC-FIN-001).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Tesorería y Bancos, Liquidaciones de tarjetas |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-014, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Liquidaciones de tarjetas" |
| 2 | Web | Sends `GET /api/v1/card-settlements` |
| 3 | System | Validates the parameters; reads the settlements under RLS with the filters, ordered, one page plus one row, each with its bank account, its entry's number and its match |
| 4 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-TRE-005 E2 for `bankAccountId`, `from`, `to`, `status`; `processor` over 80 characters: `QUERY_PARAM_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `bankAccountId`, `from`, `to`, `processor` (contains, ignoring case and accents), `status` (repeatable) |

#### API Endpoint

`GET /api/v1/card-settlements`: synchronous. **Offset pagination** (`page`, `size` up to 200; a `page` past the first 10 000 rows refused as UC-TRE-005). Filter whitelist: `bankAccountId`, `from`, `to`, `processor`, `status`. Sortable fields: `date`, `gross`; default `-date`, then `id` descending. Served by `card_settlement_date_idx (tenant_id, settlement_date, id)`, `card_settlement_gross_idx (tenant_id, gross, id)` and `card_settlement_account_idx (tenant_id, bank_account_id, settlement_date, id)`.

**Counts:** none (`hasNext`): the list grows with the company and its filters are free.

**Sample Response** `200`: `{ "items": [ <the settlement's shape> ], "page": { "size": 50, "hasNext": false } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-016-01 | List on screen | The settlement of TC-TRE-015-01 | Open "Liquidaciones de tarjetas" | Its row with bruto, comisión and neto | A row opens its page | e2e |
| TC-TRE-016-02 | Default order, tie, filters | Four settlements on three dates (two on one), one voided, two processors | none; `size=2&page=2`; `bankAccountId`; `from`/`to`; `processor=visa`; `status=ANULADA`; `sort=gross`; `sort=-gross` | Date descending then id descending; the matches of each | No row repeated or skipped across pages | api |
| TC-TRE-016-03 | Invalid parameters, isolation, permission | Settlements in tenants A and B | `sort=net`; `status=OTRA`; `size=201`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","gross"]`); only B's; `403` with `bank.read` | | api |

### UC-TRE-017: See a card settlement

**Goal:** The user reads a settlement and goes to its entry and its match.

**Description:** Returns the settlement's shape. The page shows its data, the entry's number as a link (`journal.read`), the match's statement as a link, and "Anular liquidación" only for a holder of `bank_movement.void` while it is `REGISTRADA`, disabled for its recorder with "Usted registró esta liquidación: debe anularla otra persona." (BR-APR-007). Of the seeded profiles only `ADMIN` both records (`bank.reconcile` with `bank_movement.create`) and voids, so the disabled state is the administrator's (or a custom profile's); the treasurer, who records them, holds no `bank_movement.void` and sees no button.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a settlement from the list, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-014, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a settlement |
| 2 | Web | Sends `GET /api/v1/card-settlements/{id}` |
| 3 | System | Reads it under RLS with its bank account, dimensions, entry, reversal and match |
| 4 | System | Answers `200` with its shape and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/card-settlements/{id}`: synchronous. Answers the settlement's shape; `ETag` is the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-017-01 | Page on screen | A settlement the spec records as the administrator | The administrator opens it; the treasurer opens it; the finance manager opens it | Its data and the entry's number as a link; "Anular liquidación" disabled with the reason for the administrator (its recorder), absent for the treasurer (no `bank_movement.void`), enabled for the finance manager | In `finally` the finance manager voids it | e2e |
| TC-TRE-017-02 | Body, not found, isolation | A settlement of tenant A | `GET` (`200`, `ETag`); as B; a random id; `abc` | The whole shape; `404` each time | `statementLine` and `match` set; `entry` with `number` and `status`; no permission `403` with `bank.read` | api |

### UC-TRE-018: Void a card settlement

**Goal:** A person other than its recorder cancels a settlement recorded by mistake, without erasing it.

**Description:** Voids a `REGISTRADA` settlement with a reason, reversing its entry through `ledger.api.Postings.voidFor` on its date (BR-TRE-014, BR-JRN-014): a closed period refuses it, and so does a reconciliation in which its bank line is matched and which is closed (BR-TRE-013; answered by treasury's `EntryVoidHolds`, before anything is written). Its match in an open reconciliation is removed by the void, in the same transaction, with the void's reason (`bank_match.remove`), so its line is pending again and can take a corrected settlement (the caller's decision of 2026-11-26, built with stage 2; it departs from the design's "the match stays, naming a voided entry, and is removed before that month closes", UC-TRE-011 A2, which still holds for every other document). The whole match goes, with any other line or item a user added to it (the audit event lists them). The card receivable goes back up by the gross. The settlement stays listed as `ANULADA`.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular liquidación" on the settlement's page, writes the reason and confirms |

**Preconditions:** Permissions `bank.read` and `bank_movement.void`. The user did not record it (BR-APR-007). It is `REGISTRADA`; its period open; its bank line not matched in a closed reconciliation.

**Postconditions (Success):** The settlement `ANULADA` with `void_reason`, `voided_at`, `voided_by`, its `version` one higher; its entry `VOIDED` with a reversal `RV`; an `audit_event` `card_settlement.void` (INFO) with the reason and the reversal's number, and the ledger's `journal_entry.void` and `journal_entry.post`.

**Rules:** BR-TRE-014, BR-TRE-013, BR-JRN-014, BR-APR-005, BR-APR-007

**Prototype:** none.

**Lock order:** the settlement `FOR NO KEY UPDATE` → (since stage 2) its match's bank account `FOR SHARE`, the match's statement (its previous `FOR SHARE`, then itself `FOR NO KEY UPDATE`), the match and its line `FOR UPDATE` → the company's settlement lock → `Postings.voidFor` (the period shared, the `RV` counter, the entry, then `EntryVoidHolds`). A match in a `CERRADO` statement is left as it is and the hold refuses the void (E8).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular liquidación"; the dialog names the settlement and its entry, says the entry is reversed and the card receivable goes back up, asks for the reason; confirms |
| 2 | Web | Sends `POST /api/v1/card-settlements/{id}/void` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500 after trimming) |
| 4 | System | In one transaction: locks the settlement `FOR NO KEY UPDATE`; checks the user did not record it (E5), that it is `REGISTRADA` (E3), the version (E7); removes the live match of its entry's bank line (line 1) when its statement is `ABIERTO` (since stage 2: the line `PENDIENTE`, the statement's version one higher, `bank_match.remove`); takes the company's settlement lock; `Postings.voidFor(CARD_SETTLEMENT, id, reason)` (the period open, E4; the entry not reconciled, E8; the next `RV` number; the reversal on the entry's date); refuses the void when its line was matched again while it waited (E11); sets `ANULADA` with the reason, who and when; inserts the `audit_event` |
| 5 | System | Answers `200` with the settlement and the new `ETag` |
| 6 | Web | Shows "Se anuló la liquidación." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank_movement.void` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

**E3: Already voided** (at Step 4) `TRE_CARD_SETTLEMENT_STATUS_INVALID` (BR-TRE-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | It is `ANULADA`, also when two voids run at once. Answers `409` with `params.status` |

**E4: Period closed** (at Step 4) `JRN_PERIOD_CLOSED` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `year` and `month`; nothing changes, no number taken Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

**E5: The recorder voids it** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user recorded it (`created_by`), administrator included. Answers `422` with `params.document` `CARD_SETTLEMENT`. The database refuses it too (the settlement's guard: `voided_by` equal to `created_by`) |

**E6: No reason** (at Step 3) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A missing, `null` or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; any other field: `UNKNOWN_FIELD` |

**E7: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |

**E8: Matched in a closed reconciliation** (at Step 4) `TRE_ENTRY_RECONCILED` (BR-TRE-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its bank line is in a live match of a `CERRADO` statement and the reversal would fall on or before that statement's month end (since slice 13b a void across a closed month is dated today: a closed statement of a month before it keeps its match and the void goes through, the reversal an unmatched book item of its own month; BR-TRE-013 as revised by conflict #14, the user 2026-12-08; TC-TRE-013-18). Answers `409` with `params.year` and `params.month`, and `params.bankAccountId` and `params.statementId` only for a holder of `bank.read` (the user's rule "bank detail only with bank.read", fix round of 10a); nothing changes, no number taken |
| 2 | Web | Says the month's reconciliation must be reopened first (UC-TRE-024), with a link |

**E9: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E10: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `503` with `Retry-After: 1`; nothing changes |

**E11: Its line matched while the void waited** (at Step 4) [api] `TRE_MATCH_STATUS_INVALID` (BR-TRE-011; stage 2, db-reviewer 2026-11-26)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A match of the entry's bank line, in a statement that is not `CERRADO`, committed between the void's look for it and its lock of the entry (a closed statement's match that E8 let stay is not one: `MatchService.liveOpenMatchOf`, slice 13b). Answers `409` with `params.status` `ACTIVA` and `params.matchId`; nothing changes; the void is sent again and removes that match |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/card-settlements/{id}/void`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the settlement with `"status": "ANULADA"`, `voidReason`, `voidedAt`, `voidedBy`, `entry.status` `VOIDED` and `reversal` `{ "number": "RV-2026-000040" }`.

**Error codes:** `TRE_CARD_SETTLEMENT_STATUS_INVALID` (409), `TRE_ENTRY_RECONCILED` (409), `TRE_MATCH_STATUS_INVALID` (409), `JRN_VOID_BY_AUTHOR` (422), `JRN_PERIOD_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-018-01 | Void on screen | A settlement the spec records as the treasurer | The finance manager: "Anular liquidación", a reason, confirm | The notice; the page reads "Anulada" with the reversal's number | The list shows it "Anulada" | e2e |
| TC-TRE-018-02 | Void and its reversal | A settlement of gross 1 250 000 at version 1 | `POST` with a reason, `If-Match: "1"` | `200`, `ETag: "2"` | `ANULADA`; the entry `VOIDED` with an `RV` reversal on its date mirroring its three lines; the card receivable's balance up by 1250000; `card_settlement.void`, `journal_entry.void`, `journal_entry.post` | api |
| TC-TRE-018-03 | The recorder, the state, the period | A settlement recorded by the finance manager; a voided one; one in a closed period; one voided by two requests at once | Void each (the first by its recorder, then by another person) | `422 JRN_VOID_BY_AUTHOR` with `document` `CARD_SETTLEMENT`, then `200`; `409 TRE_CARD_SETTLEMENT_STATUS_INVALID`; `409 JRN_PERIOD_CLOSED` for November while October and November are closed, then `200` with November open, the reversal dated today (slice 13b, BR-JRN-019); one `200` and one `409` or `412` | No number taken by the refusals; one reversal; as the owner role the guard refuses `voided_by` equal to `created_by` | api |
| TC-TRE-018-04 | Reconciled (E8, BR-TRE-013) | A settlement matched in November's statement; November closed; then reopened | Void it; reopen (UC-TRE-024) and void it | `409 TRE_ENTRY_RECONCILED` with the statement's ids and month; then `200` | After the refusal the settlement, its entry, its match and the `RV` counter unchanged; after the void the match is removed (stage 2, the caller's decision: the design said it names a voided entry and November's close is refused, UC-TRE-013 E7) and November closes with the payout line outstanding; `bankAccountId` and `statementId` only for a voider with `bank.read`, the month to all (fix round of 10a) | api |
| TC-TRE-018-06 | A void mirrors the withholding (slice 14f) | A settlement of 100 000, fee 3 000, `vatWithheld` 2 000 | The void | `200` `ANULADA` | The reversal mirrors the four lines; the card receivable 100 000 higher | api |
| TC-TRE-018-05 | Body, versions, isolation, permission | A settlement of tenant A at version 1 | No reason; 501 characters; `If-Match: "2"`; no header; as B; as the treasurer | `400` twice; `412`; `428`; `404`; `403` with `bank_movement.void` | Unchanged | api |

### UC-TRE-019: See a bank statement

**Goal:** The user reads a month's statement and how far its reconciliation has gone.

**Description:** Returns the statement's shape: its figures live while `ABIERTO` (the book balance read now through `ledger.api.AccountLines.balance`, the outstanding totals over its lines and the account's book items), frozen once `CERRADO`. The page "Conciliación {cuenta} {mes}" shows the header (cuenta, mes, estado, saldo inicial, líneas, saldo final calculado, último saldo del banco and its difference when the lines carry balances, saldo según libros, partidas pendientes), and three tabs: "Pendientes" (the pending lines, UC-TRE-020, beside the pending book items, UC-TRE-021, with "Conciliar", "Sugerencias" (UC-TRE-022), "Registrar movimiento" and "Registrar liquidación de tarjetas" on a line, for who may), "Conciliadas" (the live matches with "Desconciliar", UC-TRE-023), "Descartadas"; and the actions "Importar más líneas" (UC-TRE-009), "Cerrar conciliación" (UC-TRE-013), "Reabrir conciliación" (UC-TRE-024, for a holder of `bank.approve` on the last closed month, disabled for its closer), "Estado de conciliación" (UC-TRE-014).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a statement from the list or from a bank account's page |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-TRE-012, BR-APR-005

**Prototype:** the sketch's header "Conciliación Bancaria", "Diseño de revisión: movimiento bancario ↔ documento / registro contable, sin duplicar contabilización" (`reconciliation` L5334): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a statement |
| 2 | Web | Sends `GET /api/v1/bank-statements/{id}` |
| 3 | System | Reads the statement under RLS with its bank account, its previous, its counts and its figures |
| 4 | System | Answers `200` with its shape and `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown, another tenant's, or not a UUID: `404` |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/bank-statements/{id}`: synchronous. Answers the statement's shape; `ETag` is the version.

**Counts:** COUNT bounded by the statement (justified: a statement holds at most a few thousand lines, read when a person opens it, through `bank_statement_line_statement_idx (tenant_id, statement_id, status)`; a stored counter would make every match write the line's own statement, a closed one included for a carried line). The outstanding book totals are one aggregate over the bank account's unmatched book items (`account_book_lines` anti-joined with `bank_match_item`, "Entities").

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-019-01 | Page on screen | A statement the spec imports with three lines, one matched | Open it | The header's figures; "Pendientes" with two lines; "Conciliadas" with one | The auditor sees no "Conciliar", "Importar" or "Cerrar" | e2e |
| TC-TRE-019-02 | Live and frozen figures | An open statement; then a book item posted on the account; then the month closed; then a payment dated in the month posted afterwards | `GET` after each | `200` each | The open statement's `bookBalance` and `outstanding.bookCredits` move with the new item; once closed they stay as frozen while the later payment is outstanding in the next month's statement; `difference` the last running balance less the opening and the lines (100 when a line of 100 is left out of the import), 0 once closed; `previous` and `canMatch` as BR-TRE-011 | api |
| TC-TRE-019-03 | Not found, isolation, permission | A statement of tenant A | As B; a random id; `abc`; as a user without `bank.read` | `404` three times; `403` with `bank.read` | | api |

### UC-TRE-020: List a statement's lines

**Goal:** The user sees the bank's lines of a statement, the pending ones to reconcile first.

**Description:** Returns the statement's lines, and with `carried=true` also the lines of the account's earlier statements still pending (they can be matched here, BR-TRE-011), in the order the bank listed them by default (date, then batch and position), with filters by status and text. Each line names its match.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a statement's page or one of its tabs |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** the sketch's "BANCO · {fecha}" rows with an amount and "Referencia" (`reconciliation` L5338, L5343): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/bank-statements/{id}/lines` with the tab's filters |
| 2 | System | Validates the parameters; reads the lines under RLS, ordered, one page plus one row |
| 3 | System | Answers `200` with the page and `total` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters or not found** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside its set, `carried` not `true` or `false`, `q` over 50 characters: `QUERY_PARAM_INVALID`; a `page` whose rows lie past the first 10 000: `QUERY_PARAM_INVALID` on `page`, as UC-TRE-016 (fix round of 10a, security review LOW-5); a sort outside the whitelist; `size` above 200. The statement unknown or another tenant's: `404` |

#### Alternative Flows

**A1: Filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `status` (repeatable: `PENDIENTE`, `CONCILIADA`, `DESCARTADA`; with none, the live ones), `q` (in the description and the reference, ignoring case and accents), `carried` (`true`: the earlier statements' pending lines first) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/lines`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `status`, `q`, `carried`. Sortable fields: `date`, `amount`; default `date` ascending, then batch, position and id. Served by `bank_statement_line_order_idx (tenant_id, statement_id, line_date, batch_no, position, id)` and, for the carried lines, `bank_statement_line_pending_idx (tenant_id, bank_account_id, line_date, id) WHERE status = 'PENDIENTE'`.

**Counts:** COUNT bounded by the statement (as UC-TRE-019); `total` present.

**Sample Response** `200`: `{ "items": [ <the line's shape> ], "page": { "size": 50, "hasNext": false, "total": 2 } }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-020-01 | Default order, tie and filters | Two batches, two lines of one date in each, one matched, one discarded; October closed with a pending line | none; `status=PENDIENTE`; `status=DESCARTADA`; `q=comision`; `carried=true`; `sort=-amount`; `size=1&page=3` | Date, batch, position, id; the matches of each; the carried October line first with `carried` | `match` set on the matched line; `total` counts the matches | api |
| TC-TRE-020-02 | Invalid parameters, isolation, permission | A statement of tenant A | `sort=description`; `status=OTRO`; `size=201`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","amount"]`); `404`; `403`; a `page` past the first 10 000 rows `400 QUERY_PARAM_INVALID` on `page` (fix round of 10a) | | api |

### UC-TRE-021: List a statement's book items

**Goal:** The treasurer sees what the books hold for the bank account that the bank's lines are matched with.

**Description:** Returns the book items of the statement's bank account (BR-TRE-011) dated on or before its month end: by default the unmatched ones, any date (an October cheque still pending shows in November); with `matched=true` those matched in this statement. Each item names its entry, its document, its bank reference and party (through `treasury.api.BookItemDetails`), its amount with sign and its match. A voided entry's line and its reversal's are left out, unless inside a live match (UC-TRE-011 A2).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens the "Pendientes" or "Conciliadas" tab of a statement |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-011, BR-APR-005

**Revision, slice 14a (2026-12-10):** A posted supplier payment's book item shows its bank amount (`bank_amount`, the total less the ISR withheld), the amount its bank credit carries; a payment to SAT's book item shows its BancaSAT reference (empty until UC-PAY-024 completes it) and the party "SAT" (`BookItemDetails`, implemented by `purchasing`). UC-TRE-022 scores on the reference unchanged.

**Prototype:** the sketch's "ERP · CUENTA POR COBRAR" and "ERP · CUENTA POR PAGAR" rows with a document's number and its partner (`reconciliation` L5340, L5345): designed here.

**Revision 14b stage 1** (2026-12-11, UC-PAY-025): each item adds `lot`, the bank's lot of an ACH or electronic supplier payment once completed (null for every other document); its `bankReference` is the payment's current reference, completed after posting or not.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/bank-statements/{id}/book-items` |
| 2 | System | Validates the parameters; reads the statement and its bank account's ledger account; reads `account_book_lines(account, month end)` anti-joined with the live match items (or joined with this statement's), ordered, one page plus one row; asks `BookItemDetails` of each module for the page's documents |
| 3 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters or not found** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `matched` not `true` or `false`, `q` over 50, a malformed `from` or `to`, a `page` whose rows lie past the first 10 000 (`QUERY_PARAM_INVALID` on `page`, as UC-TRE-016; fix round of 10a, security review LOW-5); a sort outside the whitelist; `size` above 200. The statement unknown or another tenant's: `404` |

#### Alternative Flows

**A1: Filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `matched`, `from` and `to` (the entry's date), `q` (the entry's number, reference and concept, ignoring case and accents), `amount` (exact cents, signed) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/book-items`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `matched`, `from`, `to`, `q`, `amount`. Sortable fields: `date`, `amount`; default `date` ascending, then the entry's posting order, the line number. Served by the ledger's `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)` through `account_book_lines`, and `bank_match_item_line_uq (tenant_id, entry_id, line_no) WHERE active` for the anti-join.

**Counts:** none (`hasNext`): the unmatched items of an account are few in a reconciled account, but the first months may hold many, and the screen shows the totals from UC-TRE-019.

**Sample Response** `200`, one item

```json
{ "items": [ { "entryId": "0193d0b1-2c00-7a10-8c01-000000000e09", "lineNo": 2, "entryNumber": "EG-2026-000014", "date": "2026-11-02",
               "type": "EG", "origin": "PURCHASING", "document": { "type": "SUPPLIER_PAYMENT", "id": "…" }, "reference": "PAG-2026-000009",
               "bankReference": "123", "party": "Distribuidora La Fe, S.A.", "concept": "Pago a proveedor", "description": null,
               "amount": -849600, "entryStatus": "POSTED", "counterpartEntryId": null, "match": null } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-021-01 | What is a book item | On the bank account's ledger account: a bank movement; a voided one and its reversal; a payment; a receipt; a deposit; a manual entry; a payment dated after the month end; a line of another account | `GET` | The live movement, the payment, the receipt, the deposit and the manual entry | The voided pair, the later payment and the other account are absent; signs: the payment below zero; `bankReference` and `party` from the documents' modules; a manual entry's `document` `null` | api |
| TC-TRE-021-02 | Default order, tie, filters | Five items on three dates, two in one entry's order; one matched in this statement | none; `matched=true`; `amount=-849600`; `q=PAG-2026`; `sort=-amount`; `size=2&page=2` | Date, posting order, line; the matched one only with `matched=true` | No row repeated or skipped across pages | api |
| TC-TRE-021-03 | Invalid parameters, isolation, permission | A statement of tenant A | `sort=party`; `matched=si`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","amount"]`); `404`; `403`; a `page` past the first 10 000 rows `400 QUERY_PARAM_INVALID` on `page` (fix round of 10a) | | api |

### UC-TRE-022: Suggest matches

**Goal:** The treasurer gets the obvious pairs proposed and only confirms them.

**Description:** Proposes pairs of one pending line (of the statement, or carried) and one unmatched book item of the same signed amount, the item dated from 45 days before to 5 days after the line, scored by the reference (the line's and the item's `bankReference` or entry reference, both normalised as BR-TRE-010 does: equal is best, one ending with the other's digits is next) and then the closeness of the dates; a pair is proposed only when each is the other's best and no other candidate ties with it, so no line or item is proposed twice (BR-TRE-011). Nothing is written: each pair is confirmed through UC-TRE-011. Many-to-one pairs are not proposed. The prototype's fixed "98 %" and "94 %" are not ported: the answer carries the reason of each pair (`REFERENCE` for equal references, `REFERENCE_PARTIAL` for one ending with the other's digits, `DATE`) instead of a percentage. **Bounds** (the fix round of 10a, security review MEDIUM-1): the candidates are weighed in the database, never all loaded. An amount held by more than 20 of the account's pending lines or 20 of its unmatched items (a payroll paid by transfer, a fixed fee) is not proposed at all; each line's candidates and each item's are ranked by the entry's own reference and then the date, and only the pairs within the first five of both sides are weighed, the document's bank reference (`treasury.api.BookItemDetails`) ranking within those; at most 2 000 pairs are read. When any of that left something out the answer says `truncated: true`: every pair shown is still each side's best among those weighed, and the screen says that more may come once these are matched or the common amounts are matched by hand.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Sugerencias" on the statement's page |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`; the statement `ABIERTO` (an answer for a closed one is empty).

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** "Reglas de match", a button with no handler, and the scores "98%" and "94%", fixed text (`reconciliation` L5336, L5339, L5344): designed here.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Sugerencias" |
| 2 | Web | Sends `GET /api/v1/bank-statements/{id}/suggestions` |
| 3 | System | Reads the pending lines and the unmatched book items of the bank account (as UC-TRE-020 and UC-TRE-021), pairs them by amount within the window, scores and keeps the mutual best |
| 4 | System | Answers `200` with `{ items: [{ line, item, reason, days }], truncated }` (the line's and the book item's shapes; `days` the item's date less the line's; `truncated` as in "Bounds") |
| 5 | Web | Lists the pairs with "Confirmar" each and "Confirmar todas" (one UC-TRE-011 request per pair shown; truncated or not, it confirms only the pairs on screen), and, when `truncated`, a note that not every candidate was weighed |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Not found or parameters** (at Step 3) [api] `RESOURCE_NOT_FOUND`, `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement unknown or another tenant's: `404`; any query parameter: `400` |

#### Alternative Flows

**A1: Nothing to propose** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No pair, or a statement not `ABIERTO`: `200` with `items` empty (`truncated` false for a closed one) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/suggestions`: synchronous. Not paginated (at most one pair per pending line, and at most 2 000 pairs weighed), no filter, a fixed order: the line's date, batch, position, id. The window, the scoring and the bounds are fixed in code (no tenant setting).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-022-01 | Suggestions on screen | A statement the spec imports whose deposit line has a bank movement of the same amount and reference | "Sugerencias", "Confirmar" | The pair proposed; after "Confirmar" it is under "Conciliadas" | In `finally` the match is removed | e2e |
| TC-TRE-022-02 | What is proposed | A line −849 600 ref `000123` on the 5th and a payment −849 600 with cheque `123` on the 2nd; two lines of 100 000 on the 10th and one receipt of 100 000; a line of 50 000 on the 20th and a deposit of 50 000 on the 1st (19 days before) and another on June 1 (outside); a line of 70 000 and a deposit of 70 000 dated 8 days after it | `GET` | The cheque pair with `REFERENCE`; no pair for the two 100 000 lines (a tie); the 50 000 pair with the deposit of the 1st and `DATE`; none for the 70 000 (outside the window) | Nothing written; a matched line or item is never proposed | api |
| TC-TRE-022-04 | Many equal amounts (fix round of 10a) | 300 lines and 300 book items of one amount on one day; a line and a movement of their own amount, the movement's reference the line's last digits | `GET` | `200` with the one pair, `reason` `REFERENCE_PARTIAL`, `days` −1, and `truncated` true | Answered within 5 s; the volume test measures 3 000 and 3 000 (`ReconciliationIndexPlanTest`) | api |
| TC-TRE-022-03 | Closed, isolation, permission | A closed statement; a statement of tenant A | `GET` on the closed one; as B; with `?x=1`; as the auditor | `200` with no items; `404`; `400`; `403` with `bank.reconcile` | | api |

### UC-TRE-023: Remove a match

**Goal:** The treasurer undoes a match made by mistake, or one whose item was voided, while the month is open.

**Description:** Removes a live match made in an `ABIERTO` statement, with a reason (BR-TRE-011): the match becomes `DESHECHA` with who, when and why, its lines go back to `PENDIENTE` and its items to unmatched; nothing is deleted. A match of a `CERRADO` statement is removed only after reopening it (UC-TRE-024). A movement or a settlement recorded from a line stays recorded: only the match is removed.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Desconciliar" on a match of the "Conciliadas" tab; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The match `ACTIVA`, its statement `ABIERTO`.

**Postconditions (Success):** The match `DESHECHA` (`version` 2) with `removed_at`, `removed_by`, `remove_reason`; its lines `PENDIENTE`; the statement's `version` one higher; an `audit_event` `bank_match.remove` (INFO) with the lines, the items and the reason.

**Rules:** BR-TRE-011, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Desconciliar"; the dialog names the lines and the items and asks for the reason |
| 2 | Web | Sends `DELETE /api/v1/bank-statements/{id}/matches/{matchId}` with `{ "reason": "…" }` and `If-Match: "<the match's version>"` |
| 3 | System | Validates the body (`reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3); the match `FOR UPDATE` (of that statement, E2; `ACTIVA`, E4; the version, E5); its lines `FOR UPDATE` in id order; sets the match `DESHECHA`, the lines `PENDIENTE`; raises the statement's version; inserts the `audit_event` |
| 5 | System | Answers `200` with the match's shape |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Not found or invalid body** (at Steps 3 and 4) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement or the match unknown, another tenant's, or the match not made in that statement: `404`. A missing or blank `reason`: `REQUIRED`; over 500: `TOO_LONG`; another field: `UNKNOWN_FIELD` |

**E3: The statement is closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` |
| 2 | Web | The closed statement offers no "Desconciliar" |

**E4: Already removed** (at Step 4) `TRE_MATCH_STATUS_INVALID` (BR-TRE-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The match is `DESHECHA`, also when two removals run at once. Answers `409` with `params.status` |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`DELETE /api/v1/bank-statements/{id}/matches/{matchId}`: synchronous. **`If-Match` required** (the match's version, 1 while live). `Idempotency-Key` not used: a repeat finds the match `DESHECHA`. Body `{ "reason": "…" }` (a `DELETE` with a body, as the reason is required; the row is kept, `DESHECHA`). Answers `200` with the match, not `204`: the record stays.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_MATCH_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-023-01 | Remove on screen | A match the spec makes | "Desconciliar", a reason, confirm | The lines back under "Pendientes" | | e2e |
| TC-TRE-023-02 | Remove, its effects and audit | A one-to-many match of an open statement | `DELETE` with a reason, `If-Match: "1"` | `200` | The match `DESHECHA` with `version` 2, `removedBy`, `removeReason`; its line `PENDIENTE`; its items unmatched in UC-TRE-021; the statement's version +1; one `bank_match.remove`; the same lines and items can be matched again | api |
| TC-TRE-023-03 | Closed, removed, versions, isolation, permission | A match of a closed statement; a removed match; a live one; a match of tenant A | `DELETE` each; `If-Match: "2"`; no header; with another statement's id; as B; as the auditor | `409 TRE_STATEMENT_STATUS_INVALID`; `409 TRE_MATCH_STATUS_INVALID`; `412`; `428`; `404` twice; `403` with `bank.reconcile` | Nothing changes; as the owner role a delete of the row is refused (no grant) | api |

### UC-TRE-024: Reopen a reconciliation

**Goal:** A person other than the one who closed it reopens a month's reconciliation, so a matched item can be corrected or voided.

**Description:** Reopens the last `CERRADO` statement of a bank account, with a reason, when no later statement of the account has a live match (BR-TRE-012); the person holds `bank.approve` and did not close it (the spirit of BR-APR-007, the administrator bound like anyone else). The statement goes back to `ABIERTO`: its matches can be removed and its items voided again; the figures of the close stay in its history (`bank_statement_outstanding` with the close's number, and the audit event), and the next close freezes them anew.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Reabrir conciliación" on a closed statement's page; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.approve`. The statement `CERRADO`, the last closed one of its bank account, no later statement with a live match; the user did not close it.

**Postconditions (Success):** The statement `ABIERTO`, its `version` one higher, a reopening in its history (who, when, why); an `audit_event` `bank_statement.reopen` (WARNING) with the bank account, the month, the reason and the frozen figures it reopens.

**Rules:** BR-TRE-012, BR-APR-005

**Prototype:** none; `bank.approve` is the prototype's FIN_GER code (`PROFILES27` L6775), enforced nowhere there.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Reabrir conciliación"; the dialog says the matched items can then be changed and voided, and asks for the reason |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/reopen` with `{ "reason": "…" }` and `If-Match: "<version>"` |
| 3 | System | Validates the body (`reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`CERRADO`, E3; the user not its closer, E4; the version, E6); the account's later statements `FOR SHARE` (none `CERRADO` nor with a live match, E5); sets `ABIERTO`, adds the reopening, raises the version; inserts the `audit_event` |
| 5 | System | Answers `200` with the statement and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.approve` |

**E2: Not found or invalid body** (at Steps 3 and 4) [api] `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown or another tenant's: `404`. `reason` missing, blank or over 500, another field: `400` |

**E3: Not closed** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The statement is `ABIERTO` or `DESCARTADO`, also when two reopenings run at once. Answers `409` with `params.status` |

**E4: Its closer reopens it** (at Step 4) `TRE_REOPEN_BY_CLOSER` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The user closed it (`closed_by`), administrator included. Answers `422`. The database refuses it too (the statement's guard) |
| 2 | Web | "Reabrir conciliación" disabled for its closer with "Usted cerró esta conciliación: debe reabrirla otra persona." |

**E5: Not the last** (at Step 4) `TRE_RECONCILIATION_NOT_LAST` (BR-TRE-012)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A later statement of the account is `CERRADO` or has a live match. Answers `409` with its `statementId`, `year` and `month` |
| 2 | Web | Says the later month is to be reopened, or its matches removed, first |

**E6: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current` |

**E7: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Cancelar". Nothing is sent |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/reopen`: synchronous. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_REOPEN_BY_CLOSER` (422), `TRE_RECONCILIATION_NOT_LAST` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-024-01 | Reopen on screen | A month the spec closes as the treasurer | The administrator: "Reabrir conciliación", a reason, confirm | The statement "Abierto" again | The treasurer sees no "Reabrir conciliación" (no `bank.approve`) | e2e |
| TC-TRE-024-02 | Reopen and its effects | November closed by the treasurer, with a matched bank movement | The finance manager reopens it; voids the movement (UC-TRE-008); closes again after removing its match | `200`; the void `200`; the close `200` | `ABIERTO`, `reopenings` with who, when, why; one `bank_statement.reopen` WARNING with the frozen figures; the first close's outstanding items kept with close number 1, the new ones with 2; the report shows the latest | api |
| TC-TRE-024-03 | The closer, the order, the state | November closed by the administrator; December closed; then December reopened and given a live match; an open statement | The administrator reopens November; the finance manager reopens November; then with December reopened but matched; an open one | `422 TRE_REOPEN_BY_CLOSER`; `409 TRE_RECONCILIATION_NOT_LAST` with December twice; `409 TRE_STATEMENT_STATUS_INVALID` | As the owner role the guard refuses a reopening by its closer | api |
| TC-TRE-024-04 | Body, versions, isolation, permission | A closed statement of tenant A at version 9 | No reason; `If-Match: "8"`; no header; as B; as the treasurer | `400`; `412`; `428`; `404`; `403` with `bank.approve` | Unchanged | api |

### UC-TRE-025: Discard statement lines

**Goal:** The treasurer takes out lines imported or typed by mistake, without erasing them.

**Description:** Discards unmatched lines of an `ABIERTO` statement with a reason (BR-TRE-009): they become `DESCARTADA` with who, when and why, leave the figures and the dedupe key (so a file discarded by mistake can be imported again), and stay listed under "Descartadas". `all: true` discards every pending line of the statement; when the statement is then left with no live line and no match and is the latest of its bank account, it becomes `DESCARTADO` too, leaving the sequence of months (a first statement imported on the wrong account or month is undone this way).

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | Selects lines and "Descartar líneas", or "Descartar importación" for a whole batch, or "Descartar estado de cuenta"; writes the reason; confirms |

**Preconditions:** Permissions `bank.read` and `bank.reconcile`. The statement `ABIERTO`; the lines pending.

**Postconditions (Success):** The lines `DESCARTADA`; the statement's `version` one higher, or the statement `DESCARTADO`; an `audit_event` `bank_statement.discard` (INFO) with the lines' count, their total, the batch when one, and the reason.

**Rules:** BR-TRE-009, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the lines (or a batch, or all), writes the reason, confirms |
| 2 | Web | Sends `POST /api/v1/bank-statements/{id}/discard` with `{ "lineIds": [...] }`, `{ "batch": n }` or `{ "all": true }`, the `reason`, and `If-Match: "<version>"` |
| 3 | System | Validates the body (exactly one of the three; 1 to 3 000 ids; `reason` 1 to 500) |
| 4 | System | In one transaction: the bank account `FOR SHARE`; the statement `FOR NO KEY UPDATE` (`ABIERTO`, E3; the version, E5); the lines `FOR UPDATE` in id order (of the statement, `PENDIENTE`: E4); sets them `DESCARTADA`; the statement `DESCARTADO` when A1 applies, else its version raised; inserts the `audit_event` |
| 5 | System | Answers `200` with the statement's shape |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.reconcile` |

**E2: Invalid body or not found** (at Steps 3 and 4) [api] `VALIDATION_FAILED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | None or more than one of `lineIds`, `batch`, `all`: `REQUIRED` or `NOT_ALLOWED_VALUE`; an id twice: `NOT_UNIQUE`; a line id of no line of the statement: `REFERENCE_NOT_FOUND`; a `batch` the statement does not have: `REFERENCE_NOT_FOUND`; the reason as UC-TRE-023 E2. The statement unknown or another tenant's: `404` |

**E3: Not open** (at Step 4) `TRE_STATEMENT_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.status` |

**E4: A line is matched or discarded** (at Step 4) `TRE_LINE_STATUS_INVALID` (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A named line is `CONCILIADA` (`MATCHED`: its match is removed first, UC-TRE-023), `DESCARTADA` (`DISCARDED`) or the `SALDO_INICIAL` line (`OPENING`: it is replaced only by a corrected opening, UC-TRE-009 A2, or goes with the whole statement, A1). Answers `409` with `params.lineId` and `params.reason`; nothing is discarded. With `batch` the matched lines of the batch are left as they are and the others discarded (the answer counts them); with `all` the opening line goes too only when the statement is discarded whole (A1), else it stays |

**E5: Stale or missing version** (at Steps 3 and 4) `VERSION_CONFLICT`, [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; no `If-Match`: `428` |

#### Alternative Flows

**A1: The whole statement** (at Step 4) (BR-TRE-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the discard the statement has no live line and no live match and no later statement exists: it becomes `DESCARTADO`, its month free for a new import; the bank account keeps `has_movements` |

#### API Endpoint

`POST /api/v1/bank-statements/{id}/discard`: synchronous. **`If-Match` required** (the statement's version). `Idempotency-Key` not used: a repeat finds the lines discarded. Body: one of `lineIds` (1 to 3 000), `batch` (a number), `all` (`true`), and `reason` (1 to 500).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `TRE_STATEMENT_STATUS_INVALID` (409), `TRE_LINE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-025-01 | Discard on screen | A statement the spec imports | Select two lines, "Descartar líneas", a reason, confirm | The lines under "Descartadas"; the counts updated | | e2e |
| TC-TRE-025-02 | Lines, a batch, the whole statement | A first statement with two batches, one line matched | `lineIds` of two pending lines; `batch` 2; then the match removed and `all` | `200` each | The lines `DESCARTADA` with reason, who, when; `linesTotal` without them; the batch's matched line left as is; after `all` the statement `DESCARTADO`, a new import of that month `201`; one `bank_statement.discard` each; the discarded lines no longer duplicates (BR-TRE-010) | api |
| TC-TRE-025-03 | Refusals | A matched line; a discarded line; the opening line of a first statement; a closed statement; a first statement with a later one | Discard each; `all` on the one with a later statement | `409 TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED` and `OPENING`; `409 TRE_STATEMENT_STATUS_INVALID`; `200` with the movement lines discarded, the opening line kept and the statement still `ABIERTO` | | api |
| TC-TRE-025-04 | Body, versions, isolation, permission | A statement of tenant A | `lineIds` and `all` together; none; an unknown batch; `If-Match` stale; none; as B; as the auditor | `400` (the field codes of E2); `412`; `428`; `404`; `403` with `bank.reconcile` | | api |

### The cash-flow rubros and the account map (slice 18e)

Designed 2026-12-08 with slice 18e (the user's approved list: the map lives in `treasury`, built by 18e; `report.read` to read, `cash_flow_map.update` to write; the default map seeded provisional, to the accountant with a-67). Package `treasury.flow`; one chain, **account, rubro, activity** (BR-TRE-017), read by the cash-flow statement (UC-FIN-011) and, later, by Treasury's planning (slice 14g): so the two cannot classify the same cash two ways. Two things `treasury.api` offers the others: `CashAccounts`, the posting accounts under group 111 in any status (the one definition of the cash, F-1 b: "Caja y bancos" of `reporting` reads it since this slice, UC-REP-003), and `CashFlowMap`, the catalogue of rubros and each account's effective rubro (its own or its nearest mapped ancestor's, BR-TRE-017).

**The rubro's shape** (`CashFlowRubroResponse`):

| Field | Holds |
|---|---|
| `id`, `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` | As in `API_CONVENTIONS.md`, section 3 |
| `code` | 2 to 30 characters, `A-Z`, digits and `_`, starting with a letter; once per company; never changes |
| `name` | 1 to 80 characters, once per company whatever the case |
| `activity` | `OPERACION`, `INVERSION` or `FINANCIAMIENTO` |
| `active` | Boolean: an inactive rubro takes no new account and keeps those it has (BR-TRE-017) |
| `mappedAccounts` | How many accounts name it as their own rubro |

**The map's rows** (`CashFlowMapRow`): one per account of the chart, by code: `accountId`, `code`, `name`, `role` (`GROUP`, `POSTING`), `level`, `status`, `parentId`, `cash` (true for the account coded `111` and every account under it), `own` (`{ rubroId, version }` or `null`), `effective` (`{ rubroId, code, name, activity, inheritedFrom }` or `null`; `inheritedFrom` is the code of the ancestor that holds the rubro, `null` when the account's own).

**What a new company gets:** nothing until its accountant maps it (every cash movement then falls to "Sin clasificar", BR-FIN-014); the demo companies are seeded with V231's thirteen rubros plus "Otros cobros y pagos de operación" and the provisional default map of the V41 groups (`db/seeds/150_demo_cash_flow_map.sql`), which the accountant reviews with a-67 (`UseCase-FIN.md`, "Questions for the accountant (slice 18e)").

**Audit:** every write inserts an `audit_event` in its transaction (ADR-0010): `cash_flow_rubro.create`, `cash_flow_rubro.update` (entity `cash_flow_rubro`) and `cash_flow_map.set`, `cash_flow_map.clear` (entity `cash_flow_map`, the id the account's), with the rubro's code and the changed fields.

### UC-TRE-026: List the cash-flow rubros

**Goal:** The user sees the catalogue of rubros the cash-flow statement classifies under.

**Description:** Every rubro of the company, with how many accounts name it. Fixed order: activity (`OPERACION`, `INVERSION`, `FINANCIAMIENTO`), then code, then id. Not paged: a catalogue of a dozen rows.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (`report.read`) |
| Trigger | Opens "Rubros de flujo de caja", or chooses a rubro in the map |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** V231 `categories113` L27005 (the thirteen rubros, with their activity `OP`, `INV` or `FIN`), `planCategory113` L27007.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page of rubros |
| 2 | Web | Sends `GET /api/v1/cash-flow-rubros` |
| 3 | System | Reads the company's rubros and the count of accounts each one is mapped to |
| 4 | System | Answers `200` with every rubro in the fixed order |

#### Error Flows

**E1: Unknown parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): any parameter but `active` answers `400` with `params.param`; `active` other than `true` or `false` too.

#### API Endpoint

`GET /api/v1/cash-flow-rubros`: synchronous, **not paged**, no sort parameter (a fixed order, E1). Filter: `active` (`true`, `false`). No `If-Match`, no `Idempotency-Key`.

**Counts:** COUNT (justified: the rows are tens, the table's own; `mappedAccounts` counts the map's rows by rubro, under a hundred per rubro on a chart of a few hundred accounts).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193a5c2-7d10-7001-8a00-0000000c0001", "code": "NOMINA", "name": "Salarios y prestaciones", "activity": "OPERACION",
      "active": true, "mappedAccounts": 0, "version": 1, "createdAt": "2026-12-08T10:00:00Z", "createdBy": null,
      "updatedAt": "2026-12-08T10:00:00Z", "updatedBy": null }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-026-01 | The catalogue in its fixed order | Three rubros, one per activity, two of them with accounts mapped | `GET` | Operating first, then investing, then financing, each by code | `mappedAccounts` right; the order has a tie broken by id | api |
| TC-TRE-026-02 | The `active` filter | One inactive rubro | `?active=false`, `?active=maybe` | The inactive one; `400` for the second | | api |
| TC-TRE-026-03 | Unknown parameter, permission, tenant | Tenant B has its own rubros | `?sort=name`; no `report.read`; B's session | `400`; `403`; B's rubros only, never A's | | api |

### UC-TRE-027: The account map

**Goal:** The user sees which rubro each account of the chart takes, and which it takes by inheritance.

**Description:** The whole chart, by code, with each account's own rubro, its effective rubro (its own or its nearest mapped ancestor's, BR-TRE-017) and whether it is cash (group 111, which takes none). The accountant reads it to see what falls to "Sin clasificar" (BR-FIN-014). Not paged: a chart of a few hundred rows.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (`report.read`) |
| Trigger | Opens the map ("Rubros de flujo de caja", the map tab), or follows the link of the statement's warning |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-017, BR-FIN-014, BR-APR-005

**Prototype:** none: V231's planning classifies by a regex on origin and concept (L26307), never by account.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the map |
| 2 | Web | Sends `GET /api/v1/cash-flow-map` |
| 3 | System | Reads the chart and the map's rows, and walks each account up its parents to its effective rubro |
| 4 | System | Answers `200` with a row per account, by code |
| 5 | Web | Shows the tree with the own rubro and, in grey, the inherited one |

#### Error Flows

**E1: Unknown parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): any query parameter answers `400`.

#### API Endpoint

`GET /api/v1/cash-flow-map`: synchronous, **not paged**, no filter or sort (a fixed order, by code: the chart's pre-order). No `If-Match`.

**Counts:** none (the chart's rows, a few hundred per tenant, `account_tenant_code_uq`).

**Sample Response** `200` (one row)

```json
{
  "items": [
    { "accountId": "0193a5c2-7d10-7001-8a00-0000000a0001", "code": "211010101", "name": "Proveedores Locales", "role": "POSTING",
      "level": 6, "status": "ACTIVE", "parentId": "0193a5c2-7d10-7001-8a00-0000000a0002", "cash": false,
      "own": null,
      "effective": { "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0006", "code": "PROVEEDORES", "name": "Proveedores / compras",
        "activity": "OPERACION", "inheritedFrom": "21101" } }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-027-01 | The map on screen | A rubro on a grouping account | Open the map, set a rubro on another account | The own rubro shows in the row, the inherited one in grey in the descendants | | e2e |
| TC-TRE-027-02 | Own and effective | A rubro on a group, another on one of its posting accounts | `GET` | The posting account's own wins; its siblings inherit the group's with `inheritedFrom` | The ancestor's code | api |
| TC-TRE-027-03 | The cash takes none | A rubro on group `11` (above 111) | `GET` | The accounts coded `111` and under it show `cash: true`, no effective rubro | The group above does not reach them | api |
| TC-TRE-027-04 | A company with no map | A new tenant | `GET` | Every row has `own` and `effective` null | | api |
| TC-TRE-027-05 | Unknown parameter, permission, tenant | Tenant B has a map | `?q=a`; no `report.read`; B's session | `400`; `403`; B's accounts and mappings only | | api |

### UC-TRE-028: Create a cash-flow rubro

**Goal:** The accountant adds a rubro to the catalogue.

**Description:** A code, a name and an activity. The code never changes after.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | "Nuevo rubro" |

**Preconditions:** Permission `cash_flow_map.update`.

**Postconditions (Success):** a rubro, active, with no account mapped; an audit event `cash_flow_rubro.create`.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none (V231's rubros are a constant, `categories113`, L27005).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills code, name and activity |
| 2 | Web | Sends `POST /api/v1/cash-flow-rubros` with an `Idempotency-Key` |
| 3 | System | Checks the fields, the unique code and name |
| 4 | System | Inserts the rubro and the audit event in one transaction |
| 5 | System | Answers `201` with the rubro, its `ETag` and `Location` |

#### Error Flows

**E1: Invalid body** [api] `VALIDATION_FAILED` (BR-TRE-017): an unknown field (`UNKNOWN_FIELD`), a missing field (`REQUIRED`), a code or name out of its shape (`INVALID_FORMAT`, `TOO_LONG`), an activity outside the three (`NOT_ALLOWED_VALUE` with `params.allowed`).

**E2: Code taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `code` (BR-TRE-017).

**E3: Name taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `name`, whatever the case (BR-TRE-017).

#### API Endpoint

`POST /api/v1/cash-flow-rubros`: synchronous. **`Idempotency-Key` required.** Body: `code`, `name`, `activity`. Answers `201`.

**Sample Request**

```json
{ "code": "SEGUROS", "name": "Seguros y fianzas", "activity": "OPERACION" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-028-01 | Create | none | A valid body | `201`, active, `mappedAccounts` 0 | The `audit_event` `cash_flow_rubro.create` with the actor and the code | api |
| TC-TRE-028-02 | Code and name taken | A rubro `SEGUROS` named "Seguros y fianzas" | The same code; the name in capitals | `NOT_UNIQUE` on `code`; on `name` | | api |
| TC-TRE-028-03 | Invalid body | none | Unknown field; no activity; activity `OTRA`; a lowercase code | `VALIDATION_FAILED` with each field's code | | api |
| TC-TRE-028-04 | Replayed key, permission, tenant | Tenant B has the same code | The same key twice; no permission; B's session | The same response; `403`; B's rubros never collide with A's | | api |

### UC-TRE-029: Change a cash-flow rubro

**Goal:** The accountant renames a rubro, moves it to another activity or deactivates it.

**Description:** Changes the name, the activity or the active flag (the code never changes). A change of activity restates every statement, past ones too, since nothing is stored (BR-TRE-017). Deactivating a rubro keeps the accounts mapped to it classifying under it; only a new mapping to it is refused (UC-TRE-030 E4).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | Edits a rubro, or its "Activo" switch |

**Preconditions:** Permission `cash_flow_map.update`; the rubro's version as `If-Match`.

**Postconditions (Success):** the rubro changed, its version up; an audit event `cash_flow_rubro.update` with the old and new values.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes fields |
| 2 | Web | Sends `PATCH /api/v1/cash-flow-rubros/{id}` with `If-Match` |
| 3 | System | Locks the rubro, compares the version, checks the fields |
| 4 | System | Updates it conditionally on the version and writes the audit event |
| 5 | System | Answers `200` with the rubro and its new `ETag` |

#### Error Flows

**E1: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id, or another company's (ADR-0004).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` answers `VERSION_REQUIRED` (428).

**E3: Invalid body** [api] `VALIDATION_FAILED`: as UC-TRE-028 E1; `code` is an unknown field here.

**E4: Name taken** `VALIDATION_FAILED` with `NOT_UNIQUE` on `name` (BR-TRE-017).

#### Alternative Flows

**A1: Nothing changes:** the body sends the values the rubro has: `200`, no write, no audit event.

#### API Endpoint

`PATCH /api/v1/cash-flow-rubros/{id}`: synchronous. **`If-Match` required.** No `Idempotency-Key`. Body: any of `name`, `activity`, `active` (merge patch).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-029-01 | Rename and move | A rubro with an account mapped | A new name and activity | `200`, version up | The `audit_event` `cash_flow_rubro.update` with the old and new values | api |
| TC-TRE-029-02 | Deactivate | A rubro with an account mapped | `active: false` | `200`; the account's effective rubro is unchanged | A new mapping to it is refused (TC-TRE-030-04) | api |
| TC-TRE-029-03 | Stale or missing version | The rubro changed since | The old `If-Match`; none | `412` `VERSION_CONFLICT`; `428` | | api |
| TC-TRE-029-04 | Invalid body, nothing changes | none | `code`; an activity `OTRA`; the same values | `VALIDATION_FAILED`; `200` with no new version | No audit event for the last | api |
| TC-TRE-029-05 | Another company's rubro, permission | Tenant B has a rubro | B's id; no permission | `404`; `403` | | api |

### UC-TRE-030: Set an account's rubro

**Goal:** The accountant says which rubro an account's cash movements are classified under.

**Description:** Sets the rubro of an account of the chart, a grouping account included (all its descendants without a rubro of their own then take it). The cash, the account coded `111` and every account under it, takes none (BR-TRE-017). Setting an account that already has a rubro replaces it.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | Chooses a rubro for an account in the map |

**Preconditions:** Permission `cash_flow_map.update`; the account's version as `If-Match`, `"0"` when it has no rubro of its own.

**Postconditions (Success):** the account's row is created or changed; an audit event `cash_flow_map.set`. No statement is stored, so every statement reads the new map at once.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an account and a rubro |
| 2 | Web | Sends `PUT /api/v1/cash-flow-map/{accountId}` with `If-Match` |
| 3 | System | Reads the account and the rubro, checks that the account is not cash and the rubro is active |
| 4 | System | Locks the account's row (or inserts it for the first time), compares the version |
| 5 | System | Writes the row and the audit event in one transaction |
| 6 | System | Answers `200` with the account's map row and its new `ETag` |

#### Error Flows

**E1: Account not found** `RESOURCE_NOT_FOUND` (404): an unknown id, or another company's (ADR-0004).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current` (0 for an account with no row); no `If-Match` answers `VERSION_REQUIRED` (428). Two first settings at once: the second waits, then answers the real version.

**E3: A cash account** `TRE_CASH_FLOW_ACCOUNT_IS_CASH` (422) with `params.accountId` and `params.code` (BR-TRE-017): the account is coded `111` or lies under it. The database refuses it too, behind this check. An account's code and parent never change after its creation (the application role has no `UPDATE` on them), so no mapped account can move under 111.

**E4: Rubro not usable** `VALIDATION_FAILED` on `rubroId`: `REQUIRED`, `REFERENCE_NOT_FOUND` (an unknown rubro, or another company's), `REFERENCE_INACTIVE` (BR-TRE-017).

#### Alternative Flows

**A1: Nothing changes:** the account already has that rubro of its own: `200`, no write, no audit event, the version unchanged.

#### API Endpoint

`PUT /api/v1/cash-flow-map/{accountId}`: synchronous. **`If-Match` required.** No `Idempotency-Key` (a PUT of the whole state). Body: `rubroId`.

**Sample Request**

```json
{ "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0006" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `TRE_CASH_FLOW_ACCOUNT_IS_CASH` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-030-01 | Set, then replace | An account with no row | `If-Match: "0"` with a rubro; then the next version with another | `200` each, version 1 then 2 | The `audit_event` `cash_flow_map.set` with the account's code and the rubros' | api |
| TC-TRE-030-02 | A group maps its descendants | A group with posting children, one with a rubro of its own | Set the group | The children without one take the group's in UC-TRE-027, the other keeps its own | | api |
| TC-TRE-030-03 | The cash is refused | none | The account `111`, `111020101`, the petty-cash fund | `422` `TRE_CASH_FLOW_ACCOUNT_IS_CASH` with the account's code | A group above 111 is accepted and does not reach the cash | api |
| TC-TRE-030-04 | Rubro not usable | An inactive rubro | An inactive rubro; an unknown id; none | `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REQUIRED` on `rubroId` | | api |
| TC-TRE-030-05 | Stale or missing version, same value | A mapped account | The old `If-Match`; none; the rubro it has | `412`; `428`; `200` with no new version | No audit event for the last | api |
| TC-TRE-030-06 | The database refuses a cash account | none | An insert of a mapping to an account under 111 as the owner | A check violation | | api |
| TC-TRE-030-07 | Another company's account or rubro, permission | Tenant B has its own | B's account id; B's rubro id; no permission | `404`; `REFERENCE_NOT_FOUND`; `403` | | api |
| TC-TRE-030-08 | The database keeps the invariants | A rubro, an inactive rubro, an account with a rubro | Owner statements: change a rubro's code, skip a version, move an account, point a row at an inactive or another company's rubro, break the code, activity or name checks, a name twice whatever the case | Each refused with its own error; an account keeps the inactive rubro it already has | The guards of `cash_flow_rubro` and `account_cash_flow_rubro` (BR-TRE-017) | api |

### UC-TRE-031: Clear an account's rubro

**Goal:** The accountant removes an account's own rubro, so it takes its nearest ancestor's or none.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | "Quitar rubro" on an account |

**Preconditions:** Permission `cash_flow_map.update`; the account's version as `If-Match`.

**Postconditions (Success):** the account's row deleted; an audit event `cash_flow_map.clear` with the rubro it had.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clears the account's own rubro |
| 2 | Web | Sends `DELETE /api/v1/cash-flow-map/{accountId}` with `If-Match` |
| 3 | System | Locks the row, compares the version |
| 4 | System | Deletes it and writes the audit event |
| 5 | System | Answers `204` |

#### Error Flows

**E1: Nothing to clear** `RESOURCE_NOT_FOUND` (404): an unknown or another company's account, or an account with no rubro of its own (BR-TRE-017).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` answers `VERSION_REQUIRED` (428).

#### API Endpoint

`DELETE /api/v1/cash-flow-map/{accountId}`: synchronous. **`If-Match` required.** No `Idempotency-Key`. Answers `204` with no body.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-031-01 | Clear | An account with a rubro, its ancestor with another | `DELETE` with its version | `204`; the account then inherits its ancestor's in UC-TRE-027 | The `audit_event` `cash_flow_map.clear` with the old rubro's code | api |
| TC-TRE-031-02 | Nothing to clear | An account with no rubro; an unknown id | `DELETE` | `404` | | api |
| TC-TRE-031-03 | Stale or missing version, permission, tenant | A mapped account; tenant B's account | The old `If-Match`; none; no permission; B's account | `412`; `428`; `403`; `404` | | api |

### Cash-flow planning (slice 14g)

Designed 2026-12-11 with slice 14g (G-08 c-90 c, §5d; the approved list `14efg-15cd-v231.md`, section 14g, every decision taken on its recommendation under the user's standing decision of 2026-12-11). Package `treasury.flow`. Treasury keeps what a person plans: **commitments** (BR-TRE-021: an expected entry or exit of cash no document holds yet, by rubro of BR-TRE-017), **moved expected dates** of open items (BR-TRE-022: a credit sale's receivable or a supplier invoice's payable expected on another date than its due date) and the company's **minimum reserve** (BR-TRE-023). Nothing here posts. The projection that reads them, with the open documents of the modules above, is `reporting`'s (UC-REP-027), and so is the treasury tray (UC-REP-025).

**Entities** (owner `treasury`, migration `V20261211240000__tre_cash_flow_planning`):

| Table | Holds |
|---|---|
| `cash_flow_commitment` | `direction` (`ENTRADA`, `SALIDA`), `rubro_id`, `description` (1 to 200), `counterparty` (1 to 120 or null; free text, no partner link), `amount` (cents, 1 to 10^12), `expected_date`, `status` (`PLANIFICADO`, `CUMPLIDO`, `CANCELADO`), the fulfilling document (`document_type`, `document_id`, `document_number`) or `cancel_reason`, `closed_at`, `closed_by`; full standard columns |
| `cash_flow_commitment_change` | One row per change of a commitment's amount or date: the version it produced, old and new amount and date, `reason` (1 to 500), `changed_at`, `changed_by`; written once |
| `cash_flow_expected_date` | `document_type` (`SALE`, `SUPPLIER_INVOICE`), `document_id`, `expected_date`, `reason` (1 to 500); one per document; full standard columns |
| `cash_flow_setting` | `minimum_reserve` (cents or null); one per company; full standard columns |

**What `treasury.api` offers for it:** `CashFlowOpenItems` (new; implemented by `sales`, the sales and receipts, and by `purchasing`, the supplier invoices, supplier payments, payments to SAT and advance refunds, the `PeriodCloseChecks` pattern): `open(type, id)`, the document shared-locked with its number, due date and open balance at today (UC-TRE-040), and `live(type, id)`, a live document's number (UC-TRE-039); `CashFlowPlans` (new): the planned commitments of a range, the moved dates and the reserve, read by `reporting`'s projection.

**Shapes.** A commitment (`CashFlowCommitmentResponse`): `id`, `version`, the standard columns, `direction`, `rubro` (`{ id, code, name, activity, active }`), `description`, `counterparty`, `amount`, `expectedDate`, `status`, `document` (`{ type, id, number }` or `null`), `cancelReason`, `closedAt`, `closedBy`, `changes` (each `{ version, oldAmount, newAmount, oldDate, newDate, reason, changedAt, changedBy }`, by version). A moved date (`CashFlowExpectedDateResponse`): `documentType`, `documentId`, `number`, `dueDate`, `expectedDate`, `reason`, `version` and the standard columns. The settings (`CashFlowSettingsResponse`): `minimumReserve` (cents or `null`), `version` (0 before the first change), `updatedAt`, `updatedBy`.

**Audit:** every write inserts an `audit_event` in its transaction (ADR-0010): `cash_flow_commitment.create`, `.update` (the changed fields and the reason), `.close` (entity `cash_flow_commitment`); `cash_flow_expected_date.set`, `.clear` (entity `cash_flow_expected_date`, the id the document's), INFO; `cash_flow_setting.update` (entity `cash_flow_setting`), WARNING.

**Prototype parity (V231):**

| V231 | Use case | Parity |
|---|---|---|
| `savePlan113` L27008: a manual plan, IN or OUT, activity, amount, name, partner, category | UC-TRE-037 | deliberate: the category is 18e's rubro (c-90 c), which carries the activity; the partner is free text (decision 6) |
| `changeDate` L26343: a scheduled item's date moved with a required reason, audited | UC-TRE-038 (a commitment), UC-TRE-040 (an open item) | same; the amount of a commitment moves the same way |
| `replacePlan`/`confirmReplace` L26344-26345: a plan replaced by a real document | UC-TRE-039 | same: `CUMPLIDO` naming the document (decision 4); also `CANCELADO` with a reason |
| `reserve110` L26382, `traffic110` L26383 | UC-TRE-042, UC-TRE-043, UC-REP-027 | same (BR-TRE-023) |
| `categories113` L27005 | none | deliberate: 18e's rubros (UC-TRE-026) |

### UC-TRE-032: List the petty-cash funds

**Goal:** See the company's boxes, what each should hold and what the ledger says it holds.

**Description:** Slice 14c-3 (BR-TRE-019). Offset paging, default sort `name`, sortable `name` and `amount`; filters `status` (`ACTIVO`, `CERRADO`) and `custodian` (a user id). Each row carries the account, the branch, the custodian, the authorised amount, the ledger balance (`petty_cash_fund_balance`) and the cents of open vouchers.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | The list of funds |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-TRE-019

**Counts:** none (a company has a handful of funds; the balance is one indexed read of the fund's account per row).

**API Endpoint:** `GET /api/v1/petty-cash-funds`; answers `200` with the list envelope.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the funds |
| 2 | System | Checks the permission and the filters |
| 3 | System | Reads the page with each fund's ledger balance and open vouchers |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-032-01 | The list by status | A fund | `GET ?status=ACTIVO` | `200` | one fund | api |
| TC-TRE-032-02 | On screen: the funds' list and its status (slice W2) | A fund of Q3,000.00; the administrator | "Fondos de caja chica"; the fund's row; the fund closed | The active funds by default, the closed ones under "Cerrado"; the row opens the fund's page | The row, its status, its amount, the URL | e2e |

### UC-TRE-033: See a petty-cash fund

**Goal:** See one fund with its balance.

**Description:** Slice 14c-3. The same row as the list, with `ETag` for UC-TRE-035.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager, auditor |
| Trigger | A fund's page |

**Preconditions:** Permission `petty_cash.read`.

**Postconditions (Success):** None.

**Rules:** BR-TRE-019

**Counts:** none.

**API Endpoint:** `GET /api/v1/petty-cash-funds/{id}`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the fund |
| 2 | System | Reads the fund and its ledger balance |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `RESOURCE_NOT_FOUND` (another company's id too).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-033-01 | A fund's page | A fund | `GET` | `200` | status `ACTIVO`, balance 0, the account | api |
| TC-TRE-033-02 | On screen: the fund's page (slice W2) | A fund of Q2,000.00 with nothing in its box; the administrator and the treasurer | The fund's page | Its position and what it lacks; "Editar" and "Cerrar fondo" for the administrator, "Nuevo comprobante" for the treasurer, no "Reponer" without open vouchers | The position, the actions each person sees | e2e |

### UC-TRE-034: Create a petty-cash fund

**Goal:** Open a box with its custodian and its authorised amount.

**Description:** Slice 14c-3 (BR-TRE-019, which widens BR-TRE-005: conflict #34). Body `{ name, accountId, branchId, custodianUserId, amount }`. The fund starts `ACTIVO` and empty: its balance comes from a payment to the custodian (BR-PAY-048). Posts nothing.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Nuevo fondo" |

**Preconditions:** Permission `petty_cash.configure`.

**Postconditions (Success):** The fund; one `audit_event` `petty_cash_fund.create`.

**Rules:** BR-TRE-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/petty-cash-funds` with `Idempotency-Key`; answers `201` with `Location` and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form |
| 2 | System | Validates the body (all faults in one answer) |
| 3 | System | Reads the account, the branch and the custodian `FOR SHARE`: the account an active posting account under 111 with no required dimension, no system role, no bank account and no other fund; the branch active; the custodian an active user |
| 4 | System | Writes the fund and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one). **E3** `VALIDATION_FAILED` (`REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, the account, branch or custodian). **E4** `VALIDATION_FAILED` (`REFERENCE_NOT_ALLOWED`: the account is not one a fund may hold). **E5** `VALIDATION_FAILED` (`NOT_UNIQUE`: the name, or the account's other fund). **E6** `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-034-01 | A fund is created; a bank account's, a role's and a second fund's account are refused | The V41 chart | The bodies | `201`, `400` | status `ACTIVO`, audit event, the refusals | api |
| TC-TRE-034-02 | On screen: create a fund (slice W2) | The administrator; a free cash account of the pool | "Nuevo fondo" on "Fondos de caja chica" | The fund's page, active, with its amount and a ledger balance of 0 | The status, the amount, the balance | e2e |

### UC-TRE-035: Change a petty-cash fund or close it

**Goal:** Move a box's amount or custodian, or close it for good.

**Description:** Slice 14c-3 (BR-TRE-019). Merge patch of `{ name?, custodianUserId?, amount?, status? }` with `If-Match`; `status` only to `CERRADO`. The account and the branch never change. A change that alters nothing answers the fund as it is.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Editar" or "Cerrar fondo" |

**Preconditions:** Permission `petty_cash.configure`.

**Postconditions (Success):** The fund; one `audit_event` `petty_cash_fund.update` or `petty_cash_fund.close`.

**Rules:** BR-TRE-019, BR-PAY-048, BR-APR-007

**Counts:** none.

**API Endpoint:** `PATCH /api/v1/petty-cash-funds/{id}` with `If-Match`; answers `200` with `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Edits |
| 2 | System | Locks the fund, checks the version |
| 3 | System | Checks the new custodian, the amount against the open vouchers and, to close, the ledger balance and the open documents |
| 4 | System | Updates under the version and audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (fields; an unknown one, `status` other than `CERRADO`). **E3** `VERSION_CONFLICT`, `PRECONDITION_REQUIRED`. **E4** `TRE_FUND_STATUS_INVALID` (a closed fund is final). **E5** `TRE_FUND_BALANCE_OPEN`. **E6** `TRE_FUND_HAS_OPEN_DOCUMENTS` (an open voucher, a report or a restoring payment waiting for approval). **E7** `TRE_FUND_AMOUNT_BELOW_OPEN`. **E8** `VALIDATION_FAILED` (the custodian, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`). **E9** `TRE_FUND_CUSTODIAN_LOCKED` (BR-APR-007, BR-PAY-048: the custodian changes only while the fund has no open voucher and no report or restoring payment waiting for approval, the three a close waits for too; the database refuses the same change in `petty_cash_fund_voucher_guard`). To hand a fund over, resolve or discard the open vouchers and wait for the waiting documents first; only the custodian discards a voucher, so a custodian who has left is replaced after their vouchers are reported or discarded (provisional: an administrator's discard is not built).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-035-01 | A fund changes, and closes only empty and with nothing open | Funds with a voucher open and a balance | The patches | `200`, `409`, `422` | codes, a closed fund final | api |
| TC-TRE-035-03 | The custodian changes only with nothing open or waiting (E9) | A fund with an open voucher; a report waiting; a restoring payment waiting; each then resolved | The patch of `custodianUserId` | `409` while open or waiting, `200` once resolved, the custodian unchanged and no audit event on a refusal | the code, the custodian, the audit events | api |
| TC-TRE-035-04 | The database keeps the custodian around an approval (E9) | A fund with a report and a restoring payment waiting; a posted report | Owner SQL: the custodian swapped and the approval stamped in one transaction, the agreement called with the approver as custodian | each refused with the text of its own clause | the clauses' texts | api |
| TC-TRE-035-02 | On screen: change the amount and close an empty fund (slice W2) | A fund with nothing in its box | "Editar", then "Cerrar fondo" | The new amount; the fund closed with no action left | The amount, the status, the note | e2e |

### UC-TRE-036: List commitments

**Goal:** The treasurer sees the planned, fulfilled and cancelled commitments of cash flow.

**Description:** The company's commitments, filtered by `status`, `direction`, `rubroId` and a range of expected dates (`from`, `to`), sorted by expected date then id (`expectedDate` by default, or `-expectedDate`), offset pages with `hasNext`. Each with its changes.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.read`) |
| Trigger | Opens "Compromisos" in "Flujo de caja histórico y proyectado" |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-021, BR-APR-005

**Prototype:** V231 `commitments111` L26923 (the planned items, projection only).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the commitments, filters |
| 2 | Web | Sends `GET /api/v1/cash-flow/commitments?status=PLANIFICADO&from=2026-12-01&to=2027-03-31&page=1&size=50` |
| 3 | System | Reads the page and its changes (one statement for the page's changes) |
| 4 | System | Answers `200` with `items` and `page.hasNext` |

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown parameter, a `status` or `direction` outside its values, `rubroId` not a UUID, a date not `YYYY-MM-DD`, `from` after `to`; `params.param` names it. A bad `sort` answers `SORT_FIELD_INVALID`, a bad `size` `PAGE_SIZE_INVALID`.

#### API Endpoint

`GET /api/v1/cash-flow/commitments`: synchronous, offset paged (`page`, `size` up to 200, default 50; `page.hasNext`, no total). Filters `status`, `direction`, `rubroId`, `from`, `to` (inclusive, on `expectedDate`). Sort `expectedDate` (default) or `-expectedDate`, then `id`. No `If-Match`.

**Counts:** none (`hasNext`, the page read one row beyond its size).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193a5c2-7d10-7001-8a00-0000000d0001", "version": 2, "direction": "SALIDA",
      "rubro": { "id": "0193a5c2-7d10-7001-8a00-0000000c0007", "code": "NOMINA", "name": "Salarios y prestaciones", "activity": "OPERACION", "active": true },
      "description": "Aguinaldo diciembre", "counterparty": null, "amount": 4500000, "expectedDate": "2026-12-15", "status": "PLANIFICADO",
      "document": null, "cancelReason": null, "closedAt": null, "closedBy": null,
      "changes": [ { "version": 2, "oldAmount": 4000000, "newAmount": 4500000, "oldDate": "2026-12-15", "newDate": "2026-12-15",
        "reason": "Incluye bono", "changedAt": "2026-12-11T16:00:00Z", "changedBy": "0193a5c2-7d10-7001-8a00-000000000101" } ],
      "createdAt": "2026-12-11T15:00:00Z", "createdBy": "0193a5c2-7d10-7001-8a00-000000000101", "updatedAt": "2026-12-11T16:00:00Z",
      "updatedBy": "0193a5c2-7d10-7001-8a00-000000000101" }
  ],
  "page": { "size": 50, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-036-01 | The list, its filters and order | Three commitments, one cancelled, two on the same date | `GET`; `?status=PLANIFICADO`; `?direction=ENTRADA`; `?rubroId=`; `?from=&to=`; `?sort=-expectedDate` | Each filter keeps its rows; the tie by id | `hasNext` at `size=1`; a commitment's `changes` | api |
| TC-TRE-036-02 | Bad parameters | | `?status=X`, `?from=2026-13-01`, `?from` after `to`, `?q=a`, `?sort=amount` | `400 QUERY_PARAM_INVALID` naming each; `SORT_FIELD_INVALID` | | api |
| TC-TRE-036-03 | Permission, tenant | Tenant B's commitment | No `cash_flow_plan.read`; A's session | `403`; B's never listed | | api |

### UC-TRE-037: Create a commitment

**Goal:** The treasurer records an expected entry or exit of cash no document holds yet.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Nuevo compromiso" |

**Preconditions:** Permission `cash_flow_plan.update`; an active rubro.

**Postconditions (Success):** a `PLANIFICADO` commitment at version 1; an audit event `cash_flow_commitment.create`.

**Rules:** BR-TRE-021, BR-TRE-017

**Prototype:** V231 `savePlan113` L27008.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the direction and the rubro, types the description, the counterparty, the amount and the date |
| 2 | Web | Sends `POST /api/v1/cash-flow/commitments` with an `Idempotency-Key` |
| 3 | System | Validates the body, locks the rubro `FOR SHARE` and checks it active (E3) |
| 4 | System | Inserts the commitment `PLANIFICADO`, writes the audit event |
| 5 | System | Answers `201` with the commitment and its `ETag` |

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `direction` missing or not `ENTRADA`/`SALIDA` (`REQUIRED`, `NOT_ALLOWED_VALUE`); `description` missing or above 200 (`REQUIRED`, `TOO_LONG`); `counterparty` above 120; `amount` missing, not a whole number of cents or outside 1 to 10^12 (`OUT_OF_RANGE`); `expectedDate` missing, not `YYYY-MM-DD` or before 2026-01-01; an unknown field (`UNKNOWN_FIELD`).

**E2: Unknown rubro** `VALIDATION_FAILED` (400) with `rubroId` `REFERENCE_NOT_FOUND` (another company's included).

**E3: Inactive rubro** `TRE_RUBRO_INACTIVE` (422) with `rubroId` (BR-TRE-021: an inactive rubro takes no new commitment).

**E4: Replayed key** the stored answer; another body with the same key `IDEMPOTENCY_KEY_REUSED` (422); one in flight `IDEMPOTENCY_IN_PROGRESS` (409).

#### API Endpoint

`POST /api/v1/cash-flow/commitments`: synchronous. **`Idempotency-Key` required.** Answers `201` with `ETag`.

**Sample Request**

```json
{ "direction": "SALIDA", "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0007", "description": "Aguinaldo diciembre",
  "counterparty": null, "amount": 4000000, "expectedDate": "2026-12-15" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `TRE_RUBRO_INACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-037-01 | Create | An active rubro | The sample | `201`, `PLANIFICADO`, version 1 | The `audit_event` `cash_flow_commitment.create`; the replay of the key answers the same | api |
| TC-TRE-037-02 | Invalid body, unknown and inactive rubro | An inactive rubro; tenant B's rubro | Each field of E1; B's rubro; the inactive one | `400` with each field's code; `400 REFERENCE_NOT_FOUND`; `422 TRE_RUBRO_INACTIVE` | | api |
| TC-TRE-037-03 | Permission, tenant, the database | | No `cash_flow_plan.update`; as the owner role a commitment inserted `CUMPLIDO`, or on an inactive rubro; a planned one updated `CUMPLIDO` with no document | `403`; each insert refused by the guard; the update by `cash_flow_commitment_close_ck` | | api |
| TC-TRE-037-04 | Commitments on screen | The treasurer | "Nuevo compromiso", then change its amount with a reason, then cancel it | The row in "Compromisos" with its change; "Cancelado" | | e2e |

### UC-TRE-038: Change a commitment

**Goal:** The treasurer corrects a planned commitment; a new amount or date keeps its reason.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Editar" on a planned commitment |

**Preconditions:** Permission `cash_flow_plan.update`; the commitment `PLANIFICADO`; its version as `If-Match`.

**Postconditions (Success):** the fields changed, the version one up; a change record when the amount or the date moved; an audit event `cash_flow_commitment.update`.

**Rules:** BR-TRE-021, BR-TRE-017

**Prototype:** V231 `changeDate` L26343.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes any of rubro, description, counterparty, amount and date; a reason when the amount or the date moves |
| 2 | Web | Sends `PATCH /api/v1/cash-flow/commitments/{id}` with `If-Match` and the fields changed, plus `reason` |
| 3 | System | Locks the commitment `FOR NO KEY UPDATE`, compares the version, checks it planned (E5) |
| 4 | System | A new rubro locked `FOR SHARE` and checked active (E4); the reason required when the amount or the date changes (E3) |
| 5 | System | Writes the change record (old and new values, the reason, the new version) then the commitment, and the audit event |
| 6 | System | Answers `200` with the commitment and its `ETag` |

#### Alternative Flows

**A1: Nothing changes** the body's values equal the stored ones: `200` with the commitment as it is, no write, no event.

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400), as UC-TRE-037 E1 for each field sent; `direction` cannot change (`UNKNOWN_FIELD`); `reason` above 500.

**E2: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` `VERSION_REQUIRED` (428). Unknown or another company's id: `RESOURCE_NOT_FOUND` (404).

**E3: No reason** `VALIDATION_FAILED` (400) with `reason` `REQUIRED` when the amount or the date changes (BR-TRE-021).

**E4: Unknown or inactive rubro** as UC-TRE-037 E2, E3.

**E5: Closed** `TRE_COMMITMENT_STATUS_INVALID` (409) with `status` (BR-TRE-021: a closed commitment never changes).

#### API Endpoint

`PATCH /api/v1/cash-flow/commitments/{id}`: synchronous. **`If-Match` required.** No `Idempotency-Key`.

**Sample Request**

```json
{ "amount": 4500000, "reason": "Incluye bono" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_RUBRO_INACTIVE` (422), `TRE_COMMITMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-038-01 | Change the amount with its reason | A planned commitment | The sample | `200`, version 2, `changes` has the old and new amount and the reason | The `audit_event` `cash_flow_commitment.update` with the reason | api |
| TC-TRE-038-02 | No reason; description alone | | The amount without `reason`; the description alone | `400 REQUIRED` on `reason`; `200` with no change record | | api |
| TC-TRE-038-03 | Closed, stale, tenant, the database | A cancelled commitment; tenant B's | A change of it; an old `If-Match`; B's id; as the owner role a date changed with no record, a change record no update made, one of amount 0 | `409 TRE_COMMITMENT_STATUS_INVALID`; `412`; `404`; refused by the guard; by the agreement trigger at commit; by `cash_flow_commitment_change_bounds_ck` | | api |

### UC-TRE-039: Close a commitment

**Goal:** The treasurer closes a commitment: fulfilled by a real document, so it leaves the projection, or cancelled.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Marcar cumplido" or "Cancelar" on a planned commitment |

**Preconditions:** Permission `cash_flow_plan.update`; the commitment `PLANIFICADO`; its version as `If-Match`.

**Postconditions (Success):** `CUMPLIDO` with the document's type, id and number, or `CANCELADO` with the reason; who and when; an audit event `cash_flow_commitment.close`.

**Rules:** BR-TRE-021

**Prototype:** V231 `replacePlan`/`confirmReplace` L26344-26345.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Marcar cumplido", picks the kind of document and the document |
| 2 | Web | Sends `POST /api/v1/cash-flow/commitments/{id}/close` with `If-Match` and `{ "status": "CUMPLIDO", "documentType", "documentId" }` |
| 3 | System | Locks the commitment, compares the version, checks it planned (E3) |
| 4 | System | Asks the document's owner whether it is a live document of the company (`CashFlowOpenItems.live`; a bank movement is treasury's own) (E4) |
| 5 | System | Writes the close with the document's number, and the audit event; answers `200` |

#### Alternative Flows

**A1: Cancel** `{ "status": "CANCELADO", "reason" }`: closed with the reason (1 to 500).

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `status` not `CUMPLIDO` or `CANCELADO`; for `CUMPLIDO`, `documentType` outside `SALE`, `RECEIPT`, `SUPPLIER_INVOICE`, `SUPPLIER_PAYMENT`, `SAT_PAYMENT`, `ADVANCE_REFUND`, `BANK_MOVEMENT` or `documentId` not a UUID, and `reason` sent (`UNKNOWN_FIELD`); for `CANCELADO`, `reason` missing or above 500 and a document sent.

**E2: Stale or missing version, unknown id** as UC-TRE-038 E2.

**E3: Not planned** `TRE_COMMITMENT_STATUS_INVALID` (409) with `status`.

**E4: No such live document** `VALIDATION_FAILED` (400) with `documentId` `REFERENCE_NOT_FOUND`: unknown, another company's, voided, rejected or awaiting approval.

#### API Endpoint

`POST /api/v1/cash-flow/commitments/{id}/close`: synchronous. **`If-Match` required.** No `Idempotency-Key` (the version makes a repeat a `412`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_COMMITMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-039-01 | Fulfilled by a bank movement | A planned commitment; a live bank movement | `CUMPLIDO` with the movement | `200`, the document with the movement's reference as number | The `audit_event`; the projection no longer counts it (TC-REP-027-03) | api |
| TC-TRE-039-02 | Fulfilled by a sale, a supplier payment | A live credit sale; a posted supplier payment; a voided payment | Each | `200`; the voided one `400 REFERENCE_NOT_FOUND` | | api |
| TC-TRE-039-03 | Cancel; closed twice | | `CANCELADO` with a reason; then a second close | `200`; `409 TRE_COMMITMENT_STATUS_INVALID` | | api |
| TC-TRE-039-04 | Invalid body, tenant | Tenant B's movement | `CUMPLIDO` with `reason`; `CANCELADO` without; B's movement | `400` each; `400 REFERENCE_NOT_FOUND` | | api |

### UC-TRE-040: Move an open item's expected date

**Goal:** The treasurer expects a receivable or a payable on another date than its due date.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Mover fecha" on a row behind a figure of the projection |

**Preconditions:** Permission `cash_flow_plan.update`; the document open; the moved date's version as `If-Match` (`"0"` for a document with none).

**Postconditions (Success):** the document's one moved date set with its reason; an audit event `cash_flow_expected_date.set` with the old and new dates.

**Rules:** BR-TRE-022

**Prototype:** V231 `changeDate` L26343.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the new date and types the reason |
| 2 | Web | Sends `PUT /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` with `If-Match` and `{ "expectedDate", "reason" }` |
| 3 | System | Asks the document's owner, `CashFlowOpenItems.open`, which locks it `FOR SHARE` and answers its number, due date and open balance (E3) |
| 4 | System | Locks the document's row of moved date, compares its version (0 when none) |
| 5 | System | Inserts or updates the row, writes the audit event; answers `200` with the moved date and its `ETag` |

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `expectedDate` missing, not `YYYY-MM-DD` or before 2026-01-01; `reason` missing or above 500; an unknown field.

**E2: Unknown document** `RESOURCE_NOT_FOUND` (404): a `documentType` other than `SALE` or `SUPPLIER_INVOICE`, an id not a UUID, unknown or another company's, a cash sale or a waiting invoice (not an item of the projection).

**E3: Not open** `TRE_OPEN_ITEM_NOT_OPEN` (422) with `documentType`, `documentId` (BR-TRE-022: collected, paid or voided).

**E4: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; `VERSION_REQUIRED` (428).

#### API Endpoint

`PUT /api/v1/cash-flow/expected-dates/{documentType}/{documentId}`: synchronous. **`If-Match` required** (`"0"` for the first move). No `Idempotency-Key` (a `PUT`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_OPEN_ITEM_NOT_OPEN` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-040-01 | Move a sale's and an invoice's date | An open credit sale; an open supplier invoice | `PUT` with `"0"`, then again with `"1"` | `200`, version 1 then 2; the number and due date answered | The `audit_event` with old and new; the projection places them on the moved date (TC-REP-027-02) | api |
| TC-TRE-040-02 | Not open, unknown | A sale collected in full; a cash sale; tenant B's invoice | `PUT` | `422 TRE_OPEN_ITEM_NOT_OPEN`; `404`; `404` | | api |
| TC-TRE-040-03 | Invalid, stale, permission | | No reason; `"0"` when a row exists; no `cash_flow_plan.update` | `400`; `412`; `403` | | api |
| TC-TRE-040-04 | "Mover fecha" on screen | An open credit sale due next week | From the projection's rows, "Mover fecha" to a later week with a reason | The sale's amount leaves its week and enters the other | | e2e |

### UC-TRE-041: Clear a moved date

**Goal:** The treasurer puts an open item back on its due date.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Volver al vencimiento" on a moved row |

**Preconditions:** Permission `cash_flow_plan.update`; the row's version as `If-Match`.

**Postconditions (Success):** the row deleted; an audit event `cash_flow_expected_date.clear`.

**Rules:** BR-TRE-022

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Volver al vencimiento" |
| 2 | Web | Sends `DELETE /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` with `If-Match` |
| 3 | System | Locks the row, compares the version, deletes it, writes the audit event; answers `204` |

#### Error Flows

**E1: Nothing to clear** `RESOURCE_NOT_FOUND` (404): no moved date for the document (any type or id). A closed document's row may be cleared.

**E2: Stale or missing version** `VERSION_CONFLICT` (412); `VERSION_REQUIRED` (428).

#### API Endpoint

`DELETE /api/v1/cash-flow/expected-dates/{documentType}/{documentId}`: synchronous. **`If-Match` required.** Answers `204`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-041-01 | Clear | A moved sale | `DELETE` with its version | `204`; the projection places it on its due date | The `audit_event` | api |
| TC-TRE-041-02 | Nothing to clear, stale, tenant | No row; tenant B's row | `DELETE`; the old version | `404`; `412`; `404` | | api |

### UC-TRE-042: See the planning settings

**Goal:** The treasurer sees the minimum reserve.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.read`) |
| Trigger | Opens "Flujo de caja histórico y proyectado" or its settings |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-023

**Prototype:** V231 `reserve110` L26382.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-flow/settings` |
| 2 | System | Reads the company's row; answers `200` with it, or `{ "minimumReserve": null, "version": 0 }` before the first change, with its `ETag` |

#### Error Flows

**E1: Unknown parameter** `QUERY_PARAM_INVALID` (400).

#### API Endpoint

`GET /api/v1/cash-flow/settings`: synchronous; answers `ETag`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-042-01 | None set, then set; permission; tenant | Tenant B with a reserve | `GET`; no code; A's session | `null`, version 0; `403`; never B's | | api |

### UC-TRE-043: Change the minimum reserve

**Goal:** The treasurer sets the cash the company should never fall below.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Reserva mínima" on the projection's page |

**Preconditions:** Permission `cash_flow_plan.update`; the settings' version as `If-Match` (`"0"` the first time).

**Postconditions (Success):** the reserve set or cleared (`null`); an audit event `cash_flow_setting.update` (WARNING) with the old and new reserve.

**Rules:** BR-TRE-023

**Prototype:** V231 `reserve110` L26382.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the reserve, or clears it |
| 2 | Web | Sends `PUT /api/v1/cash-flow/settings` with `If-Match` and `{ "minimumReserve": 2500000 }` |
| 3 | System | Locks the company's row (or inserts it, its first time), compares the version, writes it and the audit event; answers `200` with `ETag` |

#### Alternative Flows

**A1: Same value** `200` with no write and no event.

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `minimumReserve` absent, not a whole number of cents or outside 0 to 10^12; an unknown field.

**E2: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; `VERSION_REQUIRED` (428).

#### API Endpoint

`PUT /api/v1/cash-flow/settings`: synchronous. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-043-01 | Set, change, clear | | `"0"` with Q25,000.00; `"1"` with Q30,000.00; `"2"` with `null` | `200` each, versions 1, 2, 3 | The `audit_event` `cash_flow_setting.update` WARNING with old and new | api |
| TC-TRE-043-02 | Invalid, stale, permission, tenant | Tenant B's settings | `-1`; `"0"` again; no code | `400`; `412`; `403`; B's row untouched | | api |

---

## Implementation Status

Backend built 2026-11-21 (roadmap increment 5, approved by the user: "continue with recommended"): module `treasury` (`tre`), the migration `tre_bank_account`, the demo seeds `db/seeds/100_demo_bank_accounts.sql` and the permissions in the seeded profiles. The reconciliation's codes `bank.approve` and `bank.reconcile` are declared by the module (the registry asks it); since 10a stage 1 (2026-11-26) the reconciliation's endpoints check them (UC-TRE-009..013, UC-TRE-019..025). Web built 2026-11-21: the area `treasury` with "Cuentas bancarias" (list, page, the create and change dialog, deactivate and activate through a confirmation), e2e specs `web/e2e/treasury.bank-accounts.spec.ts`. What the web leaves out or adds: the list's state filter is "Activas" / "Inactivas" / all (`?estado=`); "Ver libro mayor" is a button shown only with `report.read`; the ledger account picker needs `account.read` (a user without it can still change the other fields, and creating is disabled with a note); "Activar" can be refused when another active account took the ledger account or the number meanwhile (BR-TRE-002), which the page says in the field's words.

Web of increment 6a built 2026-11-22: "Movimientos bancarios" (list, page, the record dialog, the void through a confirmation with a reason), the balance and the latest ten movements on the bank account's page with a link to the list filtered by it, the "Saldo" column of the list, and the ledger account read-only in the edit dialog once `hasMovements`; e2e specs `web/e2e/treasury.bank-movements.spec.ts` (TC-TRE-005-01..008-01 and TC-JRN-003-08). What the web leaves out or adds: the kind is a select, not a radio group (the catalogue has none); the other account's picker leaves out only the bank accounts' ledger accounts (active or not), and a system role's account or one beside a receivables, suppliers or inventory account is refused by the API with "Esta cuenta no se puede usar en un movimiento bancario"; the record dialog shows the dimension pickers only with `dimension.read` and fills the empty ones from the other account's active defaults; the list puts the concept under the reference from 600 to 1600 px and leaves it to the movement's page on a phone, and both amount columns sort by `amount`; the movement page names who voided from `voidedByName`; a closed period on a void is said in the confirmation, without a link to the periods screen (as the journal's void); the balance is the trial balance's at the end of the current month (UC-FIN-001, `report.read`), "—" when it cannot be read; pages have the back button of the other record pages, no breadcrumbs (`bba-page-header` has none yet). The dimension options moved from `ledger` to `@bba/widgets` (`dimension-options.ts`), now used by both areas.

Web of increment 10a built 2026-11-27: "Conciliación bancaria" (the statements' list, the statement's page with its three views, the close dialog, the movement dialog in a line mode), "Importar estado de cuenta" (a page), "Estado de conciliación bancaria" (print and CSV), "Liquidaciones de tarjetas" (list, page, the dialog from a payout line, the void), the statements on the bank account's page, the deposits' reconciliation on the cash session's page (UC-POS-002), the link of `TRE_ENTRY_RECONCILED` in every module's void (`reconciledVoidLink` of `@bba/widgets`, through the new `errorLink` of `ConfirmDialogService`), a card settlement's entry linked from the journal (UC-JRN-003) and the audit log's names for the new events; e2e specs `web/e2e/treasury.reconciliation.spec.ts` and `web/e2e/treasury.settlements.spec.ts` (every `e2e` test case of UC-TRE-009..025) on the seeded "BAC Monetaria quetzales" (a bank account of their own would take a ledger account for good once it had a statement, BR-TRE-008, and the first company's account list is counted by TC-TRE-001-01), not on an account the spec creates in the second company (TC-TRE-009-01 as written: the second company has no treasurer, finance manager or auditor for the other test cases).

Web, with the web stage of 10b (2026-11-28): a line dated after today (an empty window, BR-TRE-015 as revised 2026-11-27) no longer opens the movement, settlement, deposit-correction or cheque-return dialog onto a date range that reads backwards: each says "La línea tiene fecha {fecha}, posterior a hoy: no se puede registrar nada desde ella hasta ese día." and keeps its submit off (`lineWindowEmpty`, `reconciliation-rules.ts`). The CSV reader's generic part (the file's text, separator, cells and amounts) moved to `@bba/ui` (`csv.ts`), shared with SAT's received DTEs (UC-INT-002); the statement's import is unchanged. The line paths of UC-TRE-012 and UC-TRE-015 were already on screen (TC-TRE-012-01, TC-TRE-015-01); those of UC-POS-010 A1 and UC-SAL-011 A1 got TC-POS-010-24 and TC-SAL-011-18.


Fix round of increment 10a built 2026-11-27 (the security review and the parity check of 10a; the user's decisions and the caller's of that day), not committed until the user's review: migration `V20261127100000__tre_movement_statement_line` (`bank_movement.statement_line_id`, one posting per line, BR-TRE-016; the db-reviewer's PASS after two rounds); a carried line dated in the later month by both postings through one window (BR-TRE-015 reworded, `StatementRow.lineDateWindow`); the close's book balance and outstanding items in one statement (`StatementReads.bookFigures`); the suggestions bounded in the database (UC-TRE-022, "Bounds"); a `page` past the first 10 000 rows refused on UC-TRE-020 and UC-TRE-021; `TRE_ENTRY_RECONCILED`'s bank account and statement only for `bank.read`, read through `platform.api.security.RequestSessions` (the void hold has no session of its own); `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE`'s `available` only for `report.read`; `CARD_FEES` seeded on V41's `613010104` (a-33 reworded); the card sale's debit line described "Cobro tarjeta pendiente de liquidación" (UC-SAL-003). **Plans** (`EXPLAIN (ANALYZE, BUFFERS)`, `ReconciliationIndexPlanTest` with `-PvolumeTests`: 50 000 entries on the bank's ledger account, 22 earlier months of 3 000 lines with one in ten carried, November's 3 000 lines, 20 000 card settlements and 20 000 movements recorded from lines; owed from stage 2 for the settlements): UC-TRE-016's default page 0.03 ms on `card_settlement_date_idx`, by gross 0.03 ms on `card_settlement_gross_idx`, a bank account's range 0.04 ms, the deepest page allowed (offset 9 950) 2.1 ms; a line's live posting (UC-TRE-012 E9, UC-TRE-015 E8) 0.03 ms on `bank_movement_line_uq` and `card_settlement_line_uq`; the close's `bookFigures` 69 ms (one pass over the account's 50 000 lines, 30 000 of them outstanding, far more than a real month; the two reads it replaces took about 49 ms; budget 200 ms for a monthly write, to measure again at about 500 000 lines on one account); the suggestions 27 to 63 ms across runs at that account (its 6 600 carried lines read the whole book history for their amounts; budget 120 ms), and 8 ms with 3 000 lines and 3 000 items of one amount (left out whole). Not measured: many amounts each just under the per-amount bound (at most 20 times the pending lines in pairs). **Web** (the same round): the suggestions say `truncated` in a note above them, and their reason reads "Referencia parecida" for `REFERENCE_PARTIAL` and "Mismo monto, el mismo día" or "en libros N días antes/después" (one day in the singular) for `DATE`; `POSTED` has its text in both record dialogs; the over-receivable refusal names the gross alone when `available` does not come; the CSV parsers take a thousands separator only between groups of three digits (`1,50` with "." for the cents is not an amount, security review LOW-3; `statement-csv.ts`, `reconciliation-rules.ts` and their specs); the import refuses a request over 960 000 bytes (UC-TRE-009); the bank account's lock text names the card settlements and the statements (UC-TRE-004 E6).
**Increment 10a-2** (designed 2026-11-27, committed 56d700b; stage 1, the deposit corrections, backend built 2026-11-27, committed 8f9ff40; stage 2, the returned cheques, backend built 2026-11-27, committed 078ce6e; web committed f98a692; security fixes 286a7a7; `UseCase-POS.md` UC-POS-010 and UC-POS-011, `UseCase-SAL.md` UC-SAL-011 and UC-SAL-012): changes to the built UC-TRE-011 (A3, the deposit correction instead of a manual entry), UC-TRE-012 (E9) and UC-TRE-015 (E8) (`POSTED` with the two new documents, BR-TRE-016 widened), UC-TRE-014 (where a correction and a return are listed) and UC-TRE-021 (their `bankReference` and `party`), and the new `treasury.api.StatementPostings` with the line's claim ("Entities", "What 10a-2 asks of treasury"). Their test cases are the new use cases' (TC-POS-010-11, TC-POS-010-16, TC-SAL-011-07, TC-SAL-011-08, TC-SAL-011-16), so these use cases keep their built status. **Built with stage 1 (2026-11-27):** the claim per line (Claude's choice with the db-reviewer, "Entities", `bank_statement_line_claim`; migrations `V20261127120100__tre_statement_line_claim` and `V20261127120400__tre_claim_correction_type`) replacing the pairwise guards of the fix round of 10a, `treasury.api.StatementPostings` (`StatementPostingService`, `LineClaims`), UC-TRE-012 and UC-TRE-015 claiming their lines and UC-TRE-008 and UC-TRE-018 releasing them, and UC-TRE-011 A5 (`V20261127120000__tre_match_book_items_alone`; `StatementController`'s shape check; TC-TRE-011-11 to TC-TRE-011-13, `MatchBookItemsApiTest`); TC-TRE-012-08 (`LineClaimApiTest`). TC-TRE-012-07 and TC-TRE-015-08 changed where their forged writes now meet the claim (their rows say how). **Plans** (`ReconciliationIndexPlanTest`, `-PvolumeTests`, at its busy account with 40 000 claims, 38 000 live, as the migration's backfill writes them): a line's live claim (`LineClaims.live`) 0.011 ms on `bank_statement_line_claim_line_uq`; a document's live claim locked for its release 0.016 ms and an agreement's read of a document's claim 0.012 ms, both on `bank_statement_line_claim_document_uq`; `StatementPostings.lines` (a line with its statement's month) 0.053 ms on `bank_statement_line_tenant_id_uq` and a scan of the tenant's 24 statements.

| UC | Status |
|---|---|
| UC-TRE-001 | Implemented (backend and web) |
| UC-TRE-002 | Implemented (backend and web); `statementFormat` and the link to the statements designed with increment 10a (2026-11-26, TC-TRE-009-02), `statementFormat` backend built 2026-11-26 (stage 1); the payments in its balance and `hasMovements` from a posted payment built with increment 6c-2 (TC-PAY-009-02), and "Ver pagos a proveedores" (`/compras/pagos?cuenta=`, for `payment.read`) in the web 2026-11-23; the cash sales received on it (in its balance, and `hasMovements`) designed with increment 7b-1; a cash sale on a bank account sets `hasMovements`: backend built 2026-11-25 (TC-SAL-003-05); a receipt into it, in its balance and setting `hasMovements`, designed and built with increment 7b-2 (2026-11-25, backend and web) (TC-SAL-009-03); the account's statements (UC-TRE-010 filtered by it) on its page, web 2026-11-27 |
| UC-TRE-003 | Implemented (backend and web); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E3, TC-TRE-003-07) |
| UC-TRE-004 | Implemented (backend and web); `hasMovements` set by a posted supplier payment, built with increment 6c-2 (BR-TRE-008, TC-PAY-009-06); E6's texts name the posted payments (web, 2026-11-23), the cash sales, since 2026-11-25 the receipts and, since 7d, the cash deposits (D10 of parity-7d); a cash sale sets `hasMovements` too, designed with increment 7b-1 (E6); a cash sale's `hasMovements` backend built 2026-11-25 (TC-SAL-003-05); a receipt's, designed and built with increment 7b-2 (2026-11-25, TC-SAL-009-03); a cash session's deposit's, built with increment 7d (2026-11-26, TC-POS-004-02), E6's text naming the cash deposits web 2026-11-26; from 10a stage 1 to stage 2 (2026-11-26) E6 also refused a new ledger account while the bank account had a live bank statement; stage 2 reverted it (the user's decision: an inactive account without movements takes no statement, UC-TRE-009 E11, so has_movements alone keeps the ledger account; `bank_account_guard` restored in `V20261126140300__tre_statement_marked_account`); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E3, TC-TRE-004-07) |
| UC-TRE-005 | Implemented (backend and web) |
| UC-TRE-006 | Implemented (backend and web) |
| UC-TRE-007 | Implemented (backend and web); the cash account refused as the other side, built with increment 7d (2026-11-26, the user's decision; TC-POS-004-11; `BankMovementService` and, new, the database: `bank_movement_guard` refuses any system role's account at insert, `V20261126100300__tre_movement_no_role_counterpart`); TC-TRE-007-01, -02 and -06 moved to "Depósitos en tránsito"; the web's hint of a deposit's other side no longer proposes the cash account and points to "Caja" (2026-11-26); slice 12a stage 3 (2026-12-02): the accounts of catalogue nodes and products controlled (BR-INV-015) through `ledger.api.ControlledAccounts`, answered by `inventory` (E4, TC-TRE-007-11); slice 14h (2026-12-11): the five tax roles of BR-TAX-026 and `VAT_DEBIT` close their accounts through the existing role clause, no code of its own (BR-TRE-005 as widened by N-9 b1, TC-TRE-007-14) |
| UC-TRE-008 | Implemented (backend and web); E8, whoever recorded it cannot void it (BR-APR-007, `JRN_VOID_BY_AUTHOR`, application and database), built 2026-11-25 (committed 41155f2); E9, a movement matched in a closed reconciliation (BR-TRE-013, `TRE_ENTRY_RECONCILED`), designed with increment 10a (2026-11-26), backend built 2026-11-26 (stage 1), tested under UC-TRE-013 (TC-TRE-013-06); E9's refusal links to the month's reconciliation in the void dialog (web, 2026-11-27) |
| UC-TRE-009 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Importar estado de cuenta" is a page (`/tesoreria/conciliacion/importar?cuenta=&anio=&mes=`), not a dialog: the mapping and a preview of up to 3 000 lines are more than `xl` holds. The CSV is read in the browser (UTF-8, else Windows-1252; its separator found among `,`, `;` and tab; amounts read from their digits into integer cents, `statement-csv.ts` with its spec), mapped through the account's `statementFormat` or one proposed from the header's names, previewed with the lines that do not parse or fall outside the month marked and left out of the import. Departures: more than 3 000 lines are refused on screen with the advice to split the file by dates, not sent in several requests, because the server counts a line's occurrence within one request (BR-TRE-010), so equal lines of one day split across two requests would be taken as duplicates; a duplicate refusal (E5) marks the lines "Ya importada" and "Omitir las ya importadas e importar las demás" sends again with `skipDuplicates` and a new key, beside a switch that sends it from the start; the opening balance is asked only while the account has no live statement (a corrected opening of a first statement, A2, is sent by the API only, and so is the discard of a whole import batch, UC-TRE-025's `batch`). Since the fix round of 10a the web also refuses a request that would pass 960 000 bytes (3 000 lines at the field maximums with accented text pass the 1 MB body limit; about 1 900 such lines fit, while a typical export of about 150 bytes a line fits 3 000 easily), with the same advice; TC-TRE-009-13 races the first import with the account's deactivation (owed from stage 2). Departures recorded: the month's statement is created with `INSERT ... ON CONFLICT DO NOTHING` and then locked, so two imports creating one month serialise (the second appends, `200`); an `openingBalance` equal to the stored one changes nothing (A2 replaces only a different one); a month after the current one is `OUT_OF_RANGE` on `month`; a member of `format` outside its set of names is `UNKNOWN_FIELD` on `format.<name>` (a value outside its set `NOT_ALLOWED_VALUE`); an inactive bank account without movements took statements without being marked (stage 1; replaced in stage 2, 2026-11-26, the user's decision: E11 refuses it with `TRE_BANK_ACCOUNT_INACTIVE`, the database requires every statement's account to be marked, `V20261126140300__tre_statement_marked_account`, TC-TRE-009-11). Stage 2 also locks the bank account `FOR NO KEY UPDATE` when an import creates the month's statement, so two imports creating the first statements of an already used account serialise (TC-TRE-009-12; stage 1 answered `500` on `bank_statement_first_uq`); when the month's statement is discarded between the look and the lock the import upgrades its `FOR SHARE` (a rare deadlock there answers `503`) |
| UC-TRE-010 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Conciliación bancaria" (`/tesoreria/conciliacion?cuenta=&anio=&estado=&orden=&pagina=`), the total under the table |
| UC-TRE-011 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1); A5, the match of book items alone, designed with increment 10a-2 (2026-11-27), backend implemented (2026-11-27, committed 8f9ff40; TC-TRE-011-11 to TC-TRE-011-13), web implemented 2026-11-27 (committed f98a692): two or more book items and no line, adding up to zero, turn "Conciliar" into "Conciliar sin línea del banco" ("Sin línea del banco, las partidas elegidas deben sumar cero." otherwise; `selectionOf` with its spec), and "Conciliadas" shows such a match's bank side as "Sin línea del banco: las partidas se compensan" (departure: the page tells it from a line of an earlier month matched here by its items adding up to zero, since the lines' read names no match's line count; with a search on, a match may show only some of its items); A5 has no e2e test case and was looked at on the e2e stack. Since 10a-2 the pending lines also offer "Corregir depósito de caja" above zero and "Cheque devuelto" below zero (UC-POS-010 A1, UC-SAL-011 A1, `UseCase-POS.md` and `UseCase-SAL.md`, "Web of 10a-2"). Web: the "Pendientes" view of the statement's page, lines and items picked with a checkbox (the new `bba-checkbox`), the selection's totals and difference in a bar under them, "Conciliar" enabled only for one to one, one to many or many to one with equal totals, saying why otherwise; one `Idempotency-Key` per request. TC-TRE-011-02 with the card settlement since stage 2; TC-TRE-011-02 and TC-TRE-011-07 in `integrations` (`ReconciliationDocumentsApiTest`), as TC-TRE-021-01 (they need the documents of `purchasing` and `sales`). **Fix round of 2026-11-27** (the security review, the user's decisions M1 and I6): A5 free only within one document chain, else `bank.approve` (`MatchService.oneChain`, `treasury.api.BookItemChains` implemented by `sales`' `SalesBookItemChains`; the audit's `bookItemsAlone`); TC-TRE-011-11 to -14 in treasury (`MatchBookItemsApiTest`), TC-TRE-011-15 to -17 in `integrations` (`MatchChainApiTest`); web: "Conciliar sin línea del banco" disabled with the reason for a selection that is not one chain without `bank.approve` |
| UC-TRE-012 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Fix round of 10a (2026-11-27): the date's window and default from the later of the line's date and the month's first day (P3, TC-TRE-012-04), E9 (BR-TRE-016, TC-TRE-012-06, TC-TRE-012-07); the plans of its indexes in the fix round's paragraph above the table. Web: "Movimiento" on a pending line opens the bank movement dialog of UC-TRE-007 in a line mode (the account, the amount and the date window the line's; the kinds its sign allows; the reference and the concept the line's, editable). Departures recorded: the statement's bank account and a transfer's receiving one are locked `FOR NO KEY UPDATE` first, in id order (the movement locks them so; taking them after the statement would let two transfers between the same accounts, recorded from each account's statement, deadlock); a line's reference over 30 characters, the movement's limit, is not taken by default: `TOO_LONG` on `bankReference` asks for a shorter one |
| UC-TRE-013 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Cerrar conciliación" opens a dialog with the figures, the closing balance prefilled and both checks of the close said as it is typed; a `412` reads the figures again in the dialog and asks to confirm them. Implementation note: since the fix round of 10a the book balance and the outstanding items are read in one statement (TC-TRE-013-12; before it they were two reads, read again once when the equation failed); TC-TRE-013-02 freezes three outstanding items (the deposit, the cheque, the fee: the opening line and the go-live entry are matched), not four; TC-TRE-013-04, -09 and -10 in `integrations` |
| UC-TRE-014 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 2). Web: "Estado de conciliación bancaria" (`/tesoreria/conciliacion/estado?cuenta=&anio=&mes=`), linked from the statement's page, print through `bba-print-header` and the CSV through `FileDownload`; a month with no statement is a state of the screen, not an error. Implementation notes: `ReconciliationReport.kt` in `treasury.rec`; the answer also carries `statementId`; each item is `{ kind (BOOK, BANK), date, number (the entry's, null for a line), reference, description (the entry's concept or the line's description), amount (cents above zero: the group carries the sign), entryId, lineNo, statementLineId }`; while `ABIERTO`, `closingBalance` is the opening plus the lines (null when the opening is not known) and `difference` bank + deposits − cheques − bank credits + bank debits − book balance; read at repeatable read; the CSV's name slugs the bank account's name (`conciliacion-bi-monetaria-2026-11.csv`). Fix round of 2026-11-27: `offsetMatches`, "Partidas compensadas sin línea del banco", in the JSON, the CSV and the web's screen and print (TC-TRE-011-11, TC-TRE-011-15) |
| UC-TRE-015 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 2). Web: "Liquidación" on a pending line above zero opens the dialog; the card sales pending settlement are shown for who holds `report.read` and `account.read` (the `CARD_RECEIVABLES` account's balance from the trial balance); the settlement's page opens once recorded. Backend: package `treasury.card`, migrations `V20261126140000__coa_card_fees_role`, `V20261126140100__jrn_card_settlement_type`, `V20261126140200__tre_card_settlement`. Departures recorded: one live settlement per payout line (a partial unique index, `REGISTRADA` only, so a voided settlement's line takes a corrected one; E8 answers `TRE_LINE_STATUS_INVALID` with `SETTLED` while a registered one holds it, also after its match was removed, and `OPENING` for the opening line); the accounts of `CARD_RECEIVABLES` and `CARD_FEES` stored on the settlement at the record, so the agreement at the void compares with them (a role pointed elsewhere since does not refuse the void); the line is matched in its own statement while that one is not closed, and a line carried from a closed month in the bank account's first statement after it that is not closed (the body has no statement id; BR-TRE-015's route for a line of a closed period); the date from the later of the line's date and that statement's first day to its month end or today, whichever is earlier (BR-TRE-015: dated in the month it is matched in, never after today as revised 2026-11-27); TC-TRE-015-03 stands manual entries on `112010103` in for the card sales (a test of `treasury` reaches no sale; the counter's card sale is settled in `integrations`, TC-TRE-011-02) |
| UC-TRE-016 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 2). Web: "Liquidaciones de tarjetas" (`/tesoreria/liquidaciones?cuenta=&procesador=&estado=&desde=&hasta=&orden=&pagina=`) with the tile "Ventas con tarjeta por liquidar" |
| UC-TRE-017 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 2). Web departure: TC-TRE-017-01 has the administrator record the settlement and see the void disabled, since the treasurer, who records settlements, holds no `bank_movement.void` and sees no "Anular liquidación" |
| UC-TRE-018 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 2). Web: the confirmation sends the version on screen as `If-Match`; a `TRE_ENTRY_RECONCILED` refusal links to the month's reconciliation. Departure (the caller's decision of 2026-11-26): the void removes the live match of its entry's bank line in an open statement (step 4, "Lock order", TC-TRE-018-04); E11 added for a match made while the void waited (db-reviewer 2026-11-26) |
| UC-TRE-019 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Conciliación {cuenta} · {mes}" (`/tesoreria/conciliacion/{id}?vista=&q=`), the three views as tabs in the query string (`bba-tabs` gained `queryParams` and `active`); every write sends the statement's version on screen as `If-Match` itself and the page reads the statement again afterwards. Left out: "Descartar importación" of a whole batch (UC-TRE-025 `batch`), lines are picked or the statement discarded whole; a line carried from an earlier month and matched here shows in "Conciliadas" as "Línea de un mes anterior" (UC-TRE-020 lists the carried lines only while pending) |
| UC-TRE-020 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1) |
| UC-TRE-021 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). With `matched=true` the statement's matched items are read through `AccountLines.find` (a voided one included) and filtered, sorted and paged in the application, bounded by the statement's matches; TC-TRE-021-01 in `integrations`; each item's `chain` since the fix round of 2026-11-27 (TC-TRE-011-14 to TC-TRE-011-16) |
| UC-TRE-022 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). TC-TRE-022-02 in `integrations`: the receipt and its two lines dated the day of the test (a sale cannot be dated freely), the other dates as written. Fix round of 10a (2026-11-27): the bounds and `truncated` (TC-TRE-022-04), the reason `REFERENCE_PARTIAL`; LATERAL top-N per line, which the caller proposed, was not used: no index leads with the amount, so it would scan 50 days of the account's lines per pending line, where the hash join on the amount and the windows keep one pass |
| UC-TRE-023 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). The generated web client tags its `If-Match` with the statement's id (the path's `id`), so the screen passes the match's version itself (1, a live match's) |
| UC-TRE-024 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Reabrir conciliación" for `bank.approve`, disabled for its closer with the reason |
| UC-TRE-025 | Implemented (backend and web, 2026-11-27; backend 2026-11-26, increment 10a stage 1). Web: "Descartar líneas" for the lines picked and "Descartar estado de cuenta" (`all`); a whole batch (`batch`) is not offered on screen: API only, as the correction of a first statement's opening (UC-TRE-009 A2) |
| UC-TRE-026 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, the tab "Rubros" of the page) |
| UC-TRE-027 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, the tab "Mapa de cuentas": the chart as a tree with each account's own rubro, the inherited one in grey and "Sin clasificar" on the posting accounts with none) |
| UC-TRE-028 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, "Nuevo rubro" in the tab "Rubros", for `cash_flow_map.update`) |
| UC-TRE-029 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, "Editar" in the tab "Rubros": name, activity and active; the code is shown, not editable) |
| UC-TRE-030 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, "Asignar rubro" and "Cambiar" in the map, the version of the account's mapping (0 when it has none) as `If-Match`) |
| UC-TRE-031 | Implemented (backend and web), 2026-12-09 (slice 18e: backend package `treasury.flow`; web `/tesoreria/rubros-de-flujo`, "Quitar" in the map, with a confirmation) |
| UC-TRE-032 | Backend implemented 2026-12-12 (slice 14c-3: package `treasury.tre`, `PettyCashFundService`; TC-TRE-034-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: "Fondos de caja chica"; e2e TC-TRE-032-02) |
| UC-TRE-033 | Backend implemented 2026-12-12 (slice 14c-3: package `treasury.tre`, `PettyCashFundService`; TC-TRE-034-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: the fund's page; e2e TC-TRE-033-02) |
| UC-TRE-034 | Backend implemented 2026-12-12 (slice 14c-3: package `treasury.tre`, `PettyCashFundService`; TC-TRE-034-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: "Nuevo fondo"; e2e TC-TRE-034-02) |
| UC-TRE-035 | Backend implemented 2026-12-12 (slice 14c-3: package `treasury.tre`, `PettyCashFundService`; TC-TRE-034-01, TC-TRE-035-01); web implemented 2026-12-12 (slice 14c-3 web, lane W2: the fund's edit and close; e2e TC-TRE-035-02) |
| UC-TRE-036 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-037 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-038 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-039 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-040 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-041 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-042 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |
| UC-TRE-043 | Implemented, 2026-12-11 (slice 14g stage 1: package `treasury.flow`, migration `V20261211240000__tre_cash_flow_planning`, `treasury.api.CashFlowOpenItems` answered by `sales` and `purchasing`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-TRE-001..031, UC-TRE-036..043 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-TRE-001..031, UC-TRE-036..043 |
| `CSRF_TOKEN_INVALID` | 403 | UC-TRE-003, UC-TRE-004, UC-TRE-007, UC-TRE-008, UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015, UC-TRE-018, UC-TRE-023, UC-TRE-024, UC-TRE-025, UC-TRE-028..031, UC-TRE-037..041, UC-TRE-043 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-TRE-003, UC-TRE-007, UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-015, UC-TRE-028, UC-TRE-037 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-TRE-003, UC-TRE-007, UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-015, UC-TRE-028, UC-TRE-037 |
| `JRN_ACCOUNT_INACTIVE` | 422 | UC-TRE-007, UC-TRE-012, UC-TRE-015 |
| `JRN_LINE_DIMENSION_INACTIVE` | 422 | UC-TRE-007, UC-TRE-012, UC-TRE-015 |
| `JRN_LINE_DIMENSION_REQUIRED` | 422 | UC-TRE-007, UC-TRE-012, UC-TRE-015 |
| `JRN_PERIOD_CLOSED` | 409 | UC-TRE-007, UC-TRE-008, UC-TRE-012, UC-TRE-015, UC-TRE-018 |
| `JRN_PERIOD_MISSING` | 409 | UC-TRE-007, UC-TRE-012, UC-TRE-015 |
| `JRN_VOID_BY_AUTHOR` | 422 | UC-TRE-008, UC-TRE-018 (BR-APR-007) |
| `PAGE_SIZE_INVALID` | 400 | UC-TRE-001, UC-TRE-005, UC-TRE-010, UC-TRE-016, UC-TRE-020, UC-TRE-021, UC-TRE-036 |
| `QUERY_PARAM_INVALID` | 400 | UC-TRE-001, UC-TRE-005, UC-TRE-010, UC-TRE-014, UC-TRE-016, UC-TRE-020, UC-TRE-021, UC-TRE-022, UC-TRE-026, UC-TRE-027, UC-TRE-036, UC-TRE-042 |
| `RESOURCE_NOT_FOUND` | 404 | UC-TRE-002, UC-TRE-004, UC-TRE-006, UC-TRE-008, UC-TRE-009, UC-TRE-011..015, UC-TRE-017..025, UC-TRE-029..031, UC-TRE-038..041 |
| `SERVICE_UNAVAILABLE` | 503 | UC-TRE-007, UC-TRE-008, UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015, UC-TRE-018 |
| `SORT_FIELD_INVALID` | 400 | UC-TRE-001, UC-TRE-005, UC-TRE-010, UC-TRE-016, UC-TRE-020, UC-TRE-021, UC-TRE-036 |
| `TRE_BANK_ACCOUNT_HAS_MOVEMENTS` | 409 | UC-TRE-004 |
| `TRE_BANK_ACCOUNT_INACTIVE` | 409 | UC-TRE-009 |
| `TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE` | 422 | UC-TRE-015 |
| `TRE_CARD_SETTLEMENT_STATUS_INVALID` | 409 | UC-TRE-018 |
| `TRE_CASH_FLOW_ACCOUNT_IS_CASH` | 422 | UC-TRE-030 |
| `TRE_FUND_AMOUNT_BELOW_OPEN` | 422 | UC-TRE-035 |
| `TRE_FUND_BALANCE_OPEN` | 409 | UC-TRE-035 |
| `TRE_FUND_CUSTODIAN_LOCKED` | 409 | UC-TRE-035 |
| `TRE_FUND_HAS_OPEN_DOCUMENTS` | 409 | UC-TRE-035 |
| `TRE_FUND_STATUS_INVALID` | 409 | UC-TRE-035 |
| `TRE_COMMITMENT_STATUS_INVALID` | 409 | UC-TRE-038, UC-TRE-039 |
| `TRE_ENTRY_RECONCILED` | 409 | UC-TRE-008, UC-TRE-018 (and the voids of other modules: UC-PAY-010, UC-SAL-004, UC-SAL-010, UC-POS-006, UC-JRN-004) |
| `SAL_CUSTOMER_NOTE_FEE_HELD` | 409 | UC-TRE-008 (E10; raised by `sales` through `BankMovementHolds`, slice 15c) |
| `TRE_LINE_AMOUNT_MISMATCH` | 422 | UC-TRE-012, UC-TRE-015 |
| `TRE_LINE_STATUS_INVALID` | 409 | UC-TRE-011, UC-TRE-012, UC-TRE-015, UC-TRE-025 |
| `TRE_MATCH_ITEM_INVALID` | 422 | UC-TRE-011 |
| `TRE_MATCH_SHAPE_INVALID` | 422 | UC-TRE-011 |
| `TRE_MATCH_STATUS_INVALID` | 409 | UC-TRE-018, UC-TRE-023 |
| `TRE_MATCH_UNBALANCED` | 422 | UC-TRE-011 |
| `TRE_MOVEMENT_STATUS_INVALID` | 409 | UC-TRE-008 |
| `TRE_OPEN_ITEM_NOT_OPEN` | 422 | UC-TRE-040 |
| `TRE_RECONCILIATION_DOCUMENT_PENDING` | 409 | UC-TRE-013 |
| `TRE_RECONCILIATION_LINES_INCOMPLETE` | 422 | UC-TRE-013 |
| `TRE_RECONCILIATION_MATCH_VOIDED` | 409 | UC-TRE-013 |
| `TRE_RECONCILIATION_NOT_LAST` | 409 | UC-TRE-024 |
| `TRE_RECONCILIATION_UNBALANCED` | 422 | UC-TRE-013 |
| `TRE_REOPEN_BY_CLOSER` | 422 | UC-TRE-024 |
| `TRE_RUBRO_INACTIVE` | 422 | UC-TRE-037, UC-TRE-038 |
| `TRE_STATEMENT_BALANCE_CHAIN` | 422 | UC-TRE-009 |
| `TRE_STATEMENT_BEFORE_FIRST` | 409 | UC-TRE-009 |
| `TRE_STATEMENT_LINE_DUPLICATE` | 409 | UC-TRE-009 |
| `TRE_STATEMENT_PREVIOUS_MISSING` | 409 | UC-TRE-009 |
| `TRE_STATEMENT_PREVIOUS_OPEN` | 409 | UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015 |
| `TRE_STATEMENT_STATUS_INVALID` | 409 | UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015, UC-TRE-023, UC-TRE-024, UC-TRE-025 |
| `TRE_SYSTEM_ACCOUNT_MISSING` | 422 | UC-TRE-015 |
| `VALIDATION_FAILED` | 400 | UC-TRE-003, UC-TRE-004, UC-TRE-007, UC-TRE-008, UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013, UC-TRE-015, UC-TRE-018, UC-TRE-023, UC-TRE-024, UC-TRE-025, UC-TRE-028..030, UC-TRE-037..040, UC-TRE-043 |
| `VERSION_CONFLICT` | 412 | UC-TRE-004, UC-TRE-008, UC-TRE-013, UC-TRE-018, UC-TRE-023, UC-TRE-024, UC-TRE-025, UC-TRE-029..031, UC-TRE-038..041, UC-TRE-043 |
| `VERSION_REQUIRED` | 428 | UC-TRE-004, UC-TRE-008, UC-TRE-013, UC-TRE-018, UC-TRE-023, UC-TRE-024, UC-TRE-025, UC-TRE-029..031, UC-TRE-038..041, UC-TRE-043 |

The field errors are the generic ones (`REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `NOT_UNIQUE`, `REFERENCE_INACTIVE`, `REFERENCE_NOT_ALLOWED`, `REFERENCE_NOT_FOUND`, `UNKNOWN_FIELD`).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `bank.read` | UC-TRE-001, UC-TRE-002, UC-TRE-005, UC-TRE-006, UC-TRE-010, UC-TRE-014, UC-TRE-016, UC-TRE-017, UC-TRE-019, UC-TRE-020, UC-TRE-021 | `ADMIN`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `bank.reconcile` | UC-TRE-009, UC-TRE-011, UC-TRE-013, UC-TRE-022, UC-TRE-023, UC-TRE-025; also required by UC-TRE-012 and UC-TRE-015 | `ADMIN`, `TESORERIA` |
| `bank.approve` | UC-TRE-024 | `ADMIN`, `FIN_GER` |
| `bank_account.create` | UC-TRE-003 | `ADMIN`, `FIN_GER` |
| `bank_account.update` | UC-TRE-004 | `ADMIN`, `FIN_GER` |
| `bank_movement.create` | UC-TRE-007, UC-TRE-012, UC-TRE-015 | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `bank_movement.void` | UC-TRE-008, UC-TRE-018 | `ADMIN`, `FIN_GER` |
| `cash_flow_map.update` | UC-TRE-028..031 | `ADMIN`, `CONTADOR`, `FIN_GER` |
| `cash_flow_plan.read` | UC-TRE-036, UC-TRE-042 (and UC-REP-027) | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER` |
| `cash_flow_plan.update` | UC-TRE-037..041, UC-TRE-043 | `ADMIN`, `TESORERIA`, `FIN_GER` |
| `report.read` | UC-TRE-026, UC-TRE-027 | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

Audit actions written by this module: `bank_account.create`, `bank_account.update` (INFO), entity type `bank_account`; `bank_movement.create`, `bank_movement.void` (INFO), entity type `bank_movement`. Built with increment 10a (stage 1 and, for the settlements and the report, stage 2): `bank_statement.import`, `bank_statement.discard` (INFO), `bank_statement.close`, `bank_statement.reopen` (WARNING), entity type `bank_statement`; `bank_match.create`, `bank_match.remove` (INFO), entity type `bank_match`; `card_settlement.create`, `card_settlement.void` (INFO), entity type `card_settlement`; `report.export` for the reconciliation's CSV (UC-TRE-014). The ledger writes `journal_entry.post` and `journal_entry.void` for the entries (UC-JRN). Since slice 14g: `cash_flow_commitment.create`, `.update`, `.close` (INFO), entity type `cash_flow_commitment`; `cash_flow_expected_date.set`, `.clear` (INFO), entity type `cash_flow_expected_date`; `cash_flow_setting.update` (WARNING), entity type `cash_flow_setting`.
