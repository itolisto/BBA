# ADR-0016: How a module posts to the ledger

- **Status:** Accepted (2026-11-20)
- **Date:** 2026-11-20
- **Deciders:** Mauricio Flores (approved with increment 3, 2026-11-20: "go with recommendation")

## Context

Purchases, payments, sales, inventory, payroll, fixed assets and the SAT imports all post journal entries (roadmap increments 5 to 10). UC-JRN-001 is the only posting path today, and `UseCase-JRN.md` ("Posting for other modules") says the others will run through the same code, in the caller's transaction (ADR-0013, "Same transaction goes down"). How they do it was left to an ADR. Facts from the prototype (inventory of 2026-11-20):

- **One function posts everything.** `crearPartida` L2848-2854 takes a date, a concept, the lines and an origin, maps the origin to a type (`VENTAS` to VE, `COMPRAS` to CO, `NOMINA` to NO, `ANULACION` to AJ, L2850) and keeps the document's number in `referencia`. The document keeps the entry (`venta.partida`, `venta.partidaCosto`, `n.partida`); the entry does not know its document.
- **Accounts come from a role map.** `MAP41` (L11377) names ten accounts by role (cash, bank, receivables, IVA credit and debit, inventory, suppliers, sales, returns, cost of sales). Nothing edits it. Other postings hard-code legacy codes (`6117` and `1290` for depreciation L3135, `2106` for the ISR withheld L5893) that the V41 chart does not have.
- **Only a sale voids its entries.** `anularVenta` L1018 reverses both of the sale's entries (L1036-1037); no other document can, and nothing stops a person from voiding a document's entry by hand.
- **The types drift.** The callers use FC and RETISR besides the 18 codes of `LEDGER_DOCS` (L2773-2792), and the origin map overrides the type a caller passes. BR-NUM-001 (Draft) says the type is taken from the origin; BR-NUM-002 (Confirmed) lists the number series of the documents.

## Options considered

**How the call is made**
1. **In-process, in the caller's transaction**, through `ledger.api.Postings`. The document and its entry commit or fail together. Cost: the ledger's checks (period, accounts, dimensions, balance) run inside the caller's request.
2. **An event after the document commits**, posted by the ledger. Cost: a document can exist without its entry until the event runs, and a refusal (closed period, inactive account) comes after the user was told the document is saved.

**How an entry knows its document**
1. **Columns on `journal_entry`**: the document's type and id, and a purpose (one document may post more than one entry: a sale and its cost). Cost: three columns and a unique index.
2. **Only the number in `reference`**, as the prototype does. Cost: no way to find a document's entries but by text, and nothing refuses a second entry for the same document.

**How accounts are named**
1. **By role, through a company's system accounts**: a role key (cash, bank, suppliers, IVA credit...) that each company maps to one of its posting accounts, seeded from `MAP41`. Cost: a mapping table and its screen.
2. **By account code in each module.** Cost: a company with another chart cannot use the module, as with the prototype's legacy codes.

## Decision

Option 1 in each case.

- **`ledger.api.Postings.post`**, called in the caller's transaction:
  - The command carries the origin (the module), the entry type, the document (type, id, number), a purpose, the date, a concept and the lines. Each line names its account by id or by system role, and carries its dimensions.
  - It runs the same checks and the same SQL as UC-JRN-001; a manual posting is origin `MANUAL` with no document.
  - The document's number goes in `reference`, so the books show it as today (P2).
- **One live entry per document and purpose.** A unique index over the document columns among posted entries refuses a second one, so a retried document cannot post twice.
- **A document's entries are voided from the document.** `Postings.voidFor(document, reason)` reverses every live entry of the document in the document's transaction. UC-JRN-004 refuses to void by hand an entry that belongs to a document, with a new code.
- **System accounts** (a new UC-COA use case): each company maps every role to a posting account, read and changed on a tab of the chart, seeded from `MAP41`. A posting by a role with no account is refused with a code that names the role. The ISR-withheld role waits for the accountant (a-01).
- **Entry types** join the catalogue with the module that posts them, each with its number series (BR-NUM-002 grows with it). BR-NUM-001 is revised so that the type is the caller's, from the catalogue, instead of being derived from the origin. A manual entry stays DI.
- **When it is built.** `Postings` and the document columns are built with their first caller (inventory or purchases); the system accounts are built first, since every caller needs them. Built 2026-11-22 with the bank movements (increment 6a, UC-TRE-007/008): accounts are named by id there (the movement's own accounts); naming a line by system role arrives with the first caller that needs it (6b).

## Consequences

- `journal_entry` gains the document's type, id and purpose, nullable, with a partial unique index; the register and the entry's detail show the origin and link to the document.
- BR-NUM-001 is revised (a Draft rule, revised 2026-11-20 with this ADR's approval). BR-JRN-014 (Draft) says an entry that belongs to a document is voided from the document; it takes effect with the first module that posts.
- `ledger.api` becomes the one way into the books for every module; the architecture tests already keep the others from writing the ledger's tables.
- A document and its entry agree in the database (built with the bank movements, 2026-11-22): deferred constraint triggers on the document's table and on `journal_entry`, in the document module's migration, refuse at commit a document whose entry is not its own, or an entry voided without its document (`db/CLAUDE.md`, "Tenancy and data types").
- Hard-coded account codes are not ported: depreciation, withholdings and payroll name roles, added to the system accounts with their modules.

## Amendment 1 (2026-11-23): a supplier payment's copied lines

Accepted by the user on 2026-11-23 (increment 6c-2, question on inactive values). Until now a module's entry used only active accounts and dimension values, like a manual one; only a reversal could reuse values deactivated since. A supplier payment's debit lines copy the payables account and the branch, cost centre, business line and project of the credit line of the invoice each one pays, and those copied values are no longer refused for being inactive now (BR-JRN-015, refining BR-JRN-011 and BR-JRN-013): otherwise an invoice whose branch or payables account was closed after it was recorded could never be paid, and preparing the payment again would meet the same refusal. The exemption is narrow and held by the database: the ledger's line guard skips the active check only on debit lines of an entry of origin `PURCHASING`, type `EG`, document `SUPPLIER_PAYMENT`, and purchasing's commit-time check proves each such line is a copy (account, dimensions, amount) of a credit line of its invoice's entry. The posting-account check, the dimensions an account requires and every check on the bank's credit line still apply. Revised with it: `docs/architecture/arquitectura-tecnica.md` v1.8, section 3.6, "Cuentas válidas".

Widened by the user on 2026-11-24 (security review of 6c-2, decision 4): the copied debit lines also skip the "required dimension" check, so a payables account set to require a cost centre after an invoice was posted without one does not block that invoice's payment. They must still be exact copies of the invoice's credit line, which purchasing's commit-time check proves for the account, the four dimension values (a missing one copied as missing) and the amount. The ledger's line guard gains the same narrow exemption in its required-dimension block (`V20261124100100__jrn_payment_required_dimension`); the posting-account check and every check on the bank's credit line, its required dimensions included, still apply. The same revision of `arquitectura-tecnica.md` (v1.8, section 3.6, "Cuentas válidas") was updated in place.

## Amendment 2 (2026-11-26): a void that an upper module may refuse

Accepted by the user on 2026-11-26 (increment 10a, the design's questions, "all recommended"). The bank reconciliation (UC-TRE-013, BR-TRE-013) needs every void of an entry matched in a closed reconciliation refused: a supplier payment's, a sale's, a receipt's, a cash deposit's, a bank movement's, a card settlement's, and a manual entry's. Those voids live in `purchasing`, `sales`, `treasury` and the ledger itself, while the reconciliation lives in `treasury`, below purchasing and sales (ADR-0013). Asking each upper module to call `treasury.api` before its void would leave the manual void out (the ledger cannot call treasury) and lets a new void forget the call.

- **A holder declared by the ledger.** `ledger.api.EntryVoidHolds` is declared by the ledger and implemented by an upper module (first: `treasury`, the bank reconciliation), as `AccountHolds` and `PeriodHolds` are. The ledger asks every implementation, with the ids of the entries about to be voided, inside every void path: `Postings.voidFor`, `Postings.checkVoid` and the manual void (UC-JRN-004), after the entries are locked. An implementation refuses by throwing its own code (`TRE_ENTRY_RECONCILED`); the void then changes nothing and keeps no number.
- **`checkVoid` locks too.** `Postings.checkVoid` (the local checks of a sale's void before the certifier is asked, UC-SAL-004) now also locks the document's live entries `FOR NO KEY UPDATE` and asks the holders, so a check and a holder's own change (a reconciliation's close, which locks the matched entries `FOR SHARE`) are serialised on the entry's row: whichever comes first, the other sees it.
- **Backed by the database.** The holder's rule is also a guard owned by the holder's module: treasury's migration adds a `BEFORE UPDATE OF status` trigger on `journal_entry` that fires only on a change to `VOIDED` and refuses it while a line of the entry is in a live match of a closed statement, read by entry id on an index (`bank_match_item_line_uq`). Every void, by a person or by the system, passes through that update. At build time this trigger joins `db/CLAUDE.md`'s list of triggers a module places on a lower module's table.
- **No new dependency.** The ledger knows only its interface; the arrows of ADR-0013 are unchanged.

Revised with it: `docs/architecture/arquitectura-tecnica.md` v1.13, section 3.6, "Partidas de documentos". Use cases: `UseCase-TRE.md` ("Entities", "What 10a asks of the ledger"), UC-TRE-008 E9, UC-TRE-018 E8, UC-PAY-010 E10, UC-SAL-004 E16, UC-SAL-010 E10, UC-POS-006 E10, UC-JRN-004 E12.

## Amendment 3 (2026-12-01): an item's accounts, with the system roles as the default

**Accepted by the user on 2026-12-01**, as written. Written with the use cases of slice 12a (UC-INV-012..014, BR-INV-014, BR-INV-015) from the user's decisions of 2026-12-01 (`docs/reviews/2026-12-01-prototype-v136-and-manuals.md`, 4g); the advisor reviewed the use-case text first. Stage 1 of slice 12a (the catalogue and the checks of the accounts it names, UC-INV-012..014, commit `0084a37`) was built before the acceptance, at the user's instruction to start; it stores and checks accounts and posts nothing, so it does not depend on the posting rule this amendment sets (slice 12b), which the acceptance now allows to be designed.

It refines "a line names its account by id or by system role", it does not contradict it: the command's lines already name an account by id, so the posting API does not change. What changes is where a module finds the id of an item's line.

- **Resolution order.** The account of an item's line is the item's own, else its nearest catalogue node's, else the system role's (BR-INV-015). For a sale line of a customer that names its own sales account that one comes first (BR-SAL-014, BR-CLI-012; the user's decision, D3). The roles stay the company's default account of each kind (BR-COA-007), so a company that names no account on any item posts exactly as before.
- **Who owns what.** `inventory` owns the catalogue (`item_class`) and the accounts on a product; `ledger` owns the roles and the chart. `purchasing` and `sales` read the effective accounts of the products of a document through `inventory.api` (a read, never a table) and post them through `Postings`. The posting modules never resolve the order themselves: one function answers it, and the stamp below uses the same one.
- **The stamp (slice 12b).** At a product's first stock movement the account its stock is posted to is written into the product and never changes, whatever its nodes or the role do, so stock already on an account stays there and no entry has to move it. It lands with the posting that uses item accounts, not before: in slice 12a postings still use the role, and a stamp taken from the item or its node could name an account the ledger never debited. A product that already has movements when the stamp arrives is stamped with the INVENTORY role's account, where its stock was posted.
- **Controlled accounts.** The accounts an item or a node names as inventory, sales or cost, and the group (same parent) of one it names as inventory, are closed to a bank account's ledger account, a bank movement's other side and a supplier invoice's expense line, and to a role of another kind (BR-TRE-005 as widened by the user, BR-TRE-007, BR-PAY-009, BR-COA-007). `treasury` and `purchasing` may not depend on `inventory` (ADR-0013), so the question goes through a `ledger.api` interface declared by the ledger and implemented by `inventory`, as `AccountHolds` is implemented by `treasury`.
- **Backed by the database, through one owner.** The same rules are guards in SQL, as for the bank accounts. A guard of treasury or of the ledger that must know whether an item or a node names an account calls a function owned by `inventory` (its migration defines it), never reads `item_class` or `product` itself; the guards on the accounts a node or a product names are owned by `inventory` and fire on its tables. The owner role can not bypass either, as with `system_account_bank_guard`.
- **No new dependency.** `inventory` gains the `ledger` Gradle edge that the module table of `backend/CLAUDE.md` already allows; no other arrow of ADR-0013 changes.
- **Nature by family.** An inventory account is of the family 1, a sales account of the family 4 and a cost account of the family 5; no module names chart codes, which this ADR rejected in its options. V136 narrows them to the groups 113, 41 and 5; the company's chart is the V41 chart and its own sub-accounts, so a family is as safe and survives a chart that changes.

**Built with slice 12b (2026-12-03, review 4j).** As written, with two points of detail: a purchase fixes its products' inventory account itself, under their locks, before its entry posts (`inventory.api.ItemAccounts.fixInventory`), and the movement's trigger fixes it on every other path; and the write of the account a product already posts to into its empty column is not a new naming, so the controlled-account guard lets it pass (db-reviewer 2026-12-03). The lines that name an item carry its active business line (BR-DIM-002 as revised), and a sale's cost entry has one inventory credit per line.

**Not decided here.** The posting of a line on its item's account and the stamp are slice 12b; expense accounts are not controlled and are not named by an item (nothing reads them); the date of a reversal and the closing entry have their own decisions (a later amendment or ADR, with the revision of `docs/architecture/arquitectura-tecnica.md` section 3.6).

**Documents.** `docs/architecture/arquitectura-tecnica.md` does not state how accounts are named (it speaks of the holds and the guards of section 3.6), so this amendment revises nothing in it; the reversal-date decision will. Use cases and rules: `UseCase-INV.md` (UC-INV-001, 002, 004, 005 revised; UC-INV-012..014), `UseCase-COA.md` (UC-COA-007 E6), `UseCase-TRE.md` (UC-TRE-003 E3, UC-TRE-004 E3, UC-TRE-007 E4), `UseCase-PAY.md` (UC-PAY-003 E3), BR-INV-014, BR-INV-015, BR-INV-010 (revised), BR-COA-007, BR-TRE-005, BR-TRE-007, BR-PAY-009.

## Amendment 4 (2026-12-08): inventory posts its opening loads

**Accepted by the user on 2026-12-08**, before slice 12f merged (proposed the same day, after the advisor's check). Written with slice 12f (the opening load of stock, UC-INV-019..022, BR-INV-021, BR-INV-022; the list approved by the user on 2026-12-07 with its recommendations).

- **A new caller.** `inventory` becomes a caller of `Postings`, with the origin `INVENTORY` (new) and the document type `STOCK_OPENING`, purpose `MAIN`. Its entry is of type `AP`: the AP series of a year is shared with the manual AP entries of slice 12e, one counter whichever origin posts (the precedent of `EG`, shared by treasury, purchasing and sales). The journal's checks gain one branch each (`journal_entry_origin_check`, `journal_entry_origin_type_ck`, `journal_entry_document_ck`), regenerated from their live text on `main` (at the merge, slice 19a's `V20261208150000__jrn_depreciation_type`: `V20261208170000__jrn_stock_opening_type` keeps its `ASSETS`, `DEP` and `DEPRECIATION_RUN`).
- **The entry.** One debit per line of the load on its product's fixed inventory account (BR-INV-015: the load fixes it, as a purchase does, under the product's lock before the entry posts), carrying the item's effective business line; one credit of the total on the counter account the load names, an equity account chosen per load (a-29 c; equity only, provisional on a-59). Every line carries the load's branch and cost centre. No line copies another entry's lines, so the ledger's line guard gains no exemption; no partner (D2).
- **Agreement and void.** The load and its entry agree through the document pattern of this ADR: deferred checks on `stock_opening` and on `journal_entry` (`WHEN (NEW.document_type = 'STOCK_OPENING')`) in inventory's migration (`db/CLAUDE.md`, the twenty-fifth trigger on a lower module's table). The load is voided from itself (BR-JRN-014) through `Postings.voidFor`, with 12e's guards: its author is refused (BR-APR-007), the reversal is dated the entry's own date and needs its month open; a void of a load whose month is closed is slice 13's (c-75 a), which re-dates the voids of every document type, this one included. Every `EntryVoidHolds` is asked as for any document.
- **No new dependency.** `inventory` already depends on `ledger` (ADR-0013); no arrow changes.

**Documents.** `docs/architecture/arquitectura-tecnica.md` section 3.6 ("Partidas de documentos") gains one line at the merge (the orchestrator's). Use cases and rules: `UseCase-INV.md` (UC-INV-019..022; UC-INV-003, UC-INV-005 revised), `UseCase-JRN.md` (UC-JRN-003, the link to the load), BR-INV-021, BR-INV-022, BR-NUM-001, BR-NUM-002, BR-APR-007.

## Amendment 5 (2026-12-08): the posting date and the void across a closed month

**Accepted by the user on 2026-12-08** with ADR-0023, which holds the decision; this line only points there. An entry no longer always
carries its document's date: a document whose month is closed posts in the current month, dated the day it is recorded, and keeps its
own date for the books (BR-JRN-018); a document's void whose entry's month is closed is dated today in the current month (BR-JRN-019).
`Postings` picks the date; the `*_entry_agrees` functions accept it. Built by slice 13b; until then every document posts and voids on
its own date, as above. Slice 13a (merged 2026-12-08) adds only the `FUTURE` month, which refuses a posting (`JRN_PERIOD_FUTURE`) and
opens on its own once the calendar reaches it (BR-PER-006).

## Amendment 6 (2026-12-12): payroll posts its runs

**Accepted** (the user, 2026-12-12, as built; slice 20d, lane D of the parity sprint). `payroll` becomes a caller of `Postings`: an approved run posts one entry of type `PL` (origin `PAYROLL`, document `PAYROLL_RUN`, purpose `MAIN`) dated the last day of its period (BR-JRN-018 applies as to every document), and the void of an approved, unpaid run reverses it through `voidFor` (BR-JRN-019, `refuseVoidByAuthor` with `PAYROLL_RUN`). The registration migration `V20261212000000__reg_v231_codes` already admits the origin, the type, the document types and the sixteen system roles the lines name (BR-TRE-005 widened). From slice 20e the payment posts an `EG` entry (`PAYROLL_PAYMENT`) and, from 20g, the contribution payments post `EG` (`PAYROLL_CONTRIBUTION_PAYMENT`).

- **Debit lines keep the project, credit lines drop it.** The salary, relief, overtime and absence lines are split by the guard's attendance hours per contract project (largest remainder, so the parts add up to the amount); the payable and withheld lines carry the employee's branch, cost centre and business line and no project. Lines of one account and dimensions are summed within a side and never netted across sides.
- **Agreement.** A deferred constraint trigger (`payroll_run_entry_agrees`) proves the entry's total is the run's gross plus the employer's cost plus the provisions and that the document's entry is its own `PL` (reference the run's number); no other writer can post or void it alone (BR-JRN-014).
- **No receivable lines yet.** The store deductions (BR-PRL-034) arrive with slice 20f; until then the entry has no receivable credits, and BR-JRN-016's exemption is not needed.
- **Consequences.** `backend/CLAUDE.md`'s module table gains the edges `payroll -> numbering` and `payroll -> approval` (and, from 20e, `treasury`); `arquitectura-tecnica.md` section 3.6 gains the run among the documents' entries. Both edits were made (the module table of `backend/CLAUDE.md` and section 3.6 of `arquitectura-tecnica.md`).

## Amendment 7 (2026-12-12): the ledger posts the year's closing entry

**Accepted** (the user, 2026-12-12, as built; slice 22, lane E of the parity sprint). The `ledger` becomes a poster of a document of its own: the year-end closing entry (BR-JRN-020) posts through `Postings` with the document type `YEAR_CLOSE` (origin `LEDGER`, a new `PostingOrigin`, type `CI`), requested and approved through the approval subject of ADR-0017 amendment 18, and voided by a third person through `voidFor` (BR-APR-007, `refuseVoidByAuthor` with `YEAR_CLOSE`).

- **Every line is a copy.** The type is posted with `copiesAllLines`: each closing line copies a result account's net for one combination of dimensions, so the lines are exempt from the active-account, dimension and required-dimension checks of `journal_entry_line_account_guard`, as BR-JRN-016's copied lines are (BR-JRN-021's own refusal of result lines in a closed year is the guard's last block). A closing line on an inactive result account is exempt too (conflict #24), never a 500.
- **The closing flag and the closing columns.** A line of a closing entry carries `closing = true` (set by the database in `journal_entry_line_copy_entry`), and `account_period_balance` keeps the closing lines' totals apart in `closing_debit` and `closing_credit`, so the readers can include or leave out the closing (BR-FIN-007 as revised, conflict #23): the income statement and every operations report leave it out; the balance sheet, the trial balance (with its "Cierre" columns), the general ledger and the chart's balances count it.
- **Agreement.** A deferred constraint trigger on `journal_entry` (`journal_entry_year_close_check`) proves the entry's shape against its `year_close_part` (dated 31 December, closing lines only, at most one line on the year-result account, the entry never voided alone). The database does not prove that the closing zeroes the result accounts or that the year-result line equals their net; the amounts rest on the fingerprint of the request, read again at the approval (BR-JRN-020).
- **Consequences.** `arquitectura-tecnica.md` section 3.6 gains the closing entry among the documents' entries. The restated functions (`journal_entry_line_copy_entry`, `account_period_balance_add`, `account_period_balance_drift`, `journal_entry_line_account_guard`, `account_status_guard`) start from the text of `V20261212075100__jrn_year_close.sql` in any later restatement.
