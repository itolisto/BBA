# BR-COA: Chart of accounts

### BR-COA-001: Official V41 catalogue is the chart
| Field | Value |
|---|---|
| Statement | The chart of accounts is the official 9-digit nomenclature (about 364 accounts); level is derived from code length 1/2/3/5/7/9, with fields codigo, nombre, tipoFuente, rol S/M, centro, moneda, estatus A/B, padre. |
| Source | Prototype `astraNomenclaturaOficialV41` L11235, level logic L11375; system roles via `MAP41` |
| Status | Draft |
| Enforced by | UC-COA-002 (steps 3 and 4: codes, levels, parents), UC-COA-003, UC-COA-005 (a sub-account's code and level follow the catalogue's scheme). The fields tipoFuente, centro and pagina are stored but not exposed until their meaning is confirmed (UC-COA "Entities") |
| Related / Conflicts | BR-COA-002 (open conflict #1), BR-JRN-003, BR-COA-005, BR-COA-006 (a company may add accounts of its own below the catalogue's) |
| Last reviewed | 2026-11-20 |

### BR-COA-002: Legacy 4-digit accounts
| Field | Value |
|---|---|
| Statement | Early prototype layers post to legacy 4-digit or 6-digit codes (for example 2106 for ISR withholding, with 2118 as a different fallback); their relationship to the V41 9-digit catalogue is not defined. |
| Source | Prototype: `ISR_HOLD` = 2106 at L5893, defaults L6226, L7611, L7995; fallback 2118 at L6060; also 6117, 1290, 1201-1216, 1108, 1107, 110101-110104, 110301, 210101, 710104 (legacy definitions about L579-588; the earlier cite L575 is a blank line) |
| Status | Draft |
| Enforced by | none (do not port without a decision) |
| Related / Conflicts | BR-COA-001 (open conflict #1; its 2106 / 2118 withholding-account part was decided 2026-12-02, a-01 c: 211020204 «Retenciones por pagar»). Under V41 these codes make `crearPartida` answer "No existe la cuenta" (inferred), so depreciation, cash flow and the inventory check cannot work as written. The equity statement also reads families 7, 8 and 9, which V41 does not have (BR-FIN-006) |
| Last reviewed | 2026-11-09 |

### BR-COA-003: Account nature
| Field | Value |
|---|---|
| Statement | The balance of a DEUDORA account is debits minus credits; the balance of any other account is credits minus debits. |
| Source | Prototype `saldoNat` L701, `NAT` L570 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-001 |
| Last reviewed | 2026-11-09 |

### BR-COA-004: Control settings only on posting accounts
| Field | Value |
|---|---|
| Statement | The control settings of an account (the budgetable flag and the flags that require a cost centre, a business line or a project) can be set only on a posting account, never on a grouping account. |
| Source | Prototype `a44SaveAccount` L11622 (alert "Configure presupuesto y dimensiones en una cuenta de movimiento."), `renderDetail41` L11656 (save disabled for groups) |
| Status | Draft |
| Enforced by | UC-COA-004 (E1); UC-REP-013 (E4: a new budget line only on a budgetable posting account; slice 18c) |
| Related / Conflicts | BR-DIM-002 (the account's default dimensions, set only on a posting account as well), BR-JRN-003. UC-JRN-001 reads the flags: from 2026-11-17 an account that required a dimension was refused (BR-JRN-009); since 2026-11-20 a line on it must carry the dimension (BR-JRN-013). Since slice 18c (designed 2026-12-08) the budgetable flag selects the accounts a budget may carry (BR-REP-014): switching it off leaves the lines of approved versions alone and refuses new lines on the account (`REP_BUDGET_ACCOUNT_NOT_BUDGETABLE`). |
| Last reviewed | 2026-12-08 (slice 18c: Related) |

### BR-COA-005: Account family is the first digit
| Field | Value |
|---|---|
| Statement | An account belongs to the family given by the first digit of its code (1 ASSET, 2 LIABILITY, 3 EQUITY, 4 INCOME, 5 COST, 6 EXPENSE), so a sub-account is always in its parent's family. |
| Source | Prototype drawers and tree: `ROOT_PREFIX42` L11476, `inDrawer42` L11478, `TYPES41` L11374 |
| Status | Draft |
| Enforced by | UC-COA-001 (step 3), UC-COA-002 (step 3), UC-COA-005 (the family of a sub-account follows from its code) |
| Related / Conflicts | BR-COA-001. The family is the drawer, not the statement classification: the prototype's `normalType41` L11386 treats seven accounts under `6130102` as income while they sit in family 6, and the catalogue's own `tipoFuente` gives a third split. The statements classify by code prefix (BR-FIN-004..006): `6130102` is financial income there, as in the prototype's `finance()` L12109 |
| Last reviewed | 2026-11-20 |

### BR-COA-006: A company's own sub-accounts
| Field | Value |
|---|---|
| Statement | A company may add accounts of its own below an active grouping account of the chart. The new code is the parent's code followed by the digits of the next level (code lengths 1, 2, 3, 5, 7, 9), and it is neither the code of an account nor the beginning of one. An account at level 6 receives postings and one at levels 2 to 5 groups other accounts. It is marked as the company's own; the official accounts themselves are never changed. |
| Source | Prototype `createAccount41` L11728-11733 (next level L11729-11731; "Sólo se crean cuentas de movimiento en el nivel 6." and the note "Esta cuenta se añadirá como extensión local y no modificará el catálogo recibido del cliente." L11732; mark `fuente: 'ASTRA-USUARIO-V41'` L11732). User decision 2026-11-20 (roadmap increment 0): posting accounts only at level 6, grouping accounts at levels 2 to 5, a mark that tells an official account from the company's own. The active parent and the prefix condition are this design's (UseCase-COA.md, "Prototype parity") |
| Status | Draft |
| Enforced by | UC-COA-005 (E1 to E4); the database (migration `V20261120130000`: `account_company_role_ck`, trigger `account_company_guard_tg`, and INSERT granted without `origin`) |
| Related / Conflicts | BR-COA-001 (refines it: the chart is the official catalogue plus the company's own accounts), BR-COA-005 (the family follows from the code, so a sub-account is in its parent's family), BR-JRN-003 (postings go to posting accounts) |
| Last reviewed | 2026-11-20 |

### BR-COA-007: System accounts
| Field | Value |
|---|---|
| Statement | A company names, for each system role (cash, bank, receivables, IVA credit, inventory, suppliers, suppliers from abroad, IVA debit, sales, sales returns, cost of sales, cash differences, card receivables, card fees, ISR withheld, asset write-off, since slice 17-adj inventory adjustment and, since slice 19c, asset sale revenue and asset sale cost), at most one account, which is an active posting account of its chart, and an account is named by at most one role; a module that posts by role uses that account, and a role with no account cannot be posted by. A system role is the company's default account for its kind: where an item or a catalogue node names an inventory, sales or cost account (BR-INV-015) the posting of its lines uses that account instead (since slice 12b; a sale's customer's own sales account comes first, BR-SAL-014), and no role other than its own kind's names an account an item or a node names. Since slice 19b stage 2 (2026-12-08) a fifteenth role, `ASSET_WRITE_OFF`: the account an asset's write-off debits with its book value (BR-AST-015; provisional, a-70 a: V41's 613010106 "Perdida en venta de Activos fijos", seeded in the demo). Since slice 19c stage 1 (2026-12-09) an eighteenth and a nineteenth role, `ASSET_SALE_REVENUE` (the price of an asset sold on a sale invoice, IVA aside, BR-AST-017) and `ASSET_SALE_COST` (the book value in the disposal's entry; both provisional, a-70 a: V41's 421010101 "Venta de activos fijos" and 511020801 "Costo en venta de activos", seeded in the demo). Since slice 17-rest stage 5 (2026-12-10) a twentieth role, `FUEL_IDP`: the account a supplier invoice's IDP debits (BR-TAX-030; provisional, a-66: 612010161 "IDP sobre combustibles (provisional)", a company sub-account under 6120101 seeded in the demo as a-66 recommends, the user 2026-12-10). |
| Source | Prototype `MAP41` L11377 (ten roles with their V41 accounts, applied by `ensure41` L11452; `CXC_GENTRAC` and `CXC_CARD` are defined and never read); no screen edits it. ADR-0016 (accepted by the user with increment 3, 2026-11-20). The ISR-withheld role names V41's 211020204 "Retenciones por pagar" since the accountant's answer a-01 c (2026-12-02), seeded with slice 14a (the prototype's `2106` L5893 is not in the V41 chart). Widened by the user 2026-11-26 (increment 7d, the approved list): `CASH_DIFFERENCE` ("Diferencias de caja", the account a cash session's shortage or overage posts to, BR-POS-006; the V41 chart has none, so the company names one of its own, UC-COA-005) and `CARD_RECEIVABLES` (the prototype's `CXC_CARD`, 112010103 "Clientes tarjetas de credito", until now not ported, BR-POS-003). the user's decision 2026-11-26 (7d fix round) (M2): one system role per account (two roles on one account would post a cash difference, or any pair, against itself); Widened with the design of increment 10a (2026-11-26, the user's approved list): `CARD_FEES` ("Comisiones por tarjetas", the processor's commission of a card settlement, BR-TRE-014); its account must not be the bank fees' account (`613010102` Comisiones Bancarias in V41), which bank debit notes use and BR-TRE-005 refuses for any role's account; since the fix round of 10a (2026-11-27) the demo names V41's own `613010104` "Comisiones Tarjeta de credito", for the accountant to confirm (a-33), which BR-TRE-005 then closes to bank movements (stage 2 had seeded a provisional sub-account `613010109`). Widened by the user 2026-12-08 (round 2, 2.6 b, slice T-SUP): `SUPPLIERS_FOREIGN` ("Proveedores del exterior", the payables of every supplier `EXTERIOR`, BR-SUP-010, BR-SUP-022); the demo names V41's 211010105, provisional for the accountant (foreign services included). The same role check is rewritten in parallel by slices 14h, 16, T-INV and 14c, so each regenerates it from the live text at its merge |
| Status | Draft |
| Enforced by | UC-COA-007 (E1, E2, E6; E7 `COA_ACCOUNT_ROLE_TAKEN`, A2, and the database's `system_account_account_key`, TC-COA-007-14, fix round 2026-11-26); UC-COA-006 (step 3: a role with no account); database: `system_account_guard` and `account_system_role_guard` (an account a role names stays an active posting account); UC-PAY-003 (E11: a role the invoice's posting needs with no account, `PAY_SYSTEM_ACCOUNT_MISSING`, read through `ledger.api.SystemAccounts`); UC-SAL-003 (E10 `SAL_SYSTEM_ACCOUNT_MISSING`: RECEIVABLES, CASH, SALES, VAT_DEBIT, COST_OF_SALES, INVENTORY; increment 7b-1); UC-SAL-009 (step 7, E8: the `CASH` role's account for a cash receipt), designed and built with increment 7b-2 (2026-11-25, backend and web); UC-POS-004 (E7: `CASH`), UC-POS-005 (E6: `CASH`, `CASH_DIFFERENCE`), UC-SAL-003 (E10: `CARD_RECEIVABLES` for a card sale), built with increment 7d (2026-11-26; the two new roles, TC-POS-003-12); UC-POS-007 (E6: `CASH`, `CASH_DIFFERENCE` at the confirmation), fix round 2026-11-26; UC-TRE-015 (E6: `CARD_FEES` and `CARD_RECEIVABLES`, `TRE` codes through `SystemAccounts`), UC-COA-006 and UC-COA-007 (the fourteenth role), built with increment 10a (2026-11-26); since 10a stage 2 (2026-11-26) fourteen roles with `CARD_FEES` (`V20261126140000__coa_card_fees_role`; UC-TRE-015 E6, TC-TRE-015-04; seeded on the provisional 613010109, since the fix round of 10a on V41's 613010104, a-33 to confirm it); UC-POS-010 (E10 `SAL_SYSTEM_ACCOUNT_MISSING` with `CASH_DIFFERENCE`), designed with increment 10a-2 (2026-11-27), backend and web built the same day (10a-2 stage 1, TC-POS-010-09); (UC-REP-003's `cashAndBanks` read the account the role `CASH` names until slice 18b; since stage 2 "Caja y bancos" is every posting account under 111, UC-REP-008 and UC-REP-009, and the role no longer matters to the reports, TC-REP-003-06 retired 2026-12-09); UC-INV-033 (E6: `INVENTORY_ADJUSTMENT`, `INV_SYSTEM_ACCOUNT_MISSING`), designed 2026-12-08, slice 17-adj stage 1; the role's constraint and its seed on 612010160 come with the posting stage (R-11 a, provisional); UC-COA-006 and UC-COA-007 (the fifteenth role, `SUPPLIERS_FOREIGN`, `coa_suppliers_foreign_role`; TC-COA-007-16), UC-SUP-003 (E4: an EXTERIOR supplier's payables account is the role's), slice T-SUP; since slice 19b stage 2: UC-AST-013 E9 (`AST_SYSTEM_ACCOUNT_MISSING` with `role` `ASSET_WRITE_OFF`, TC-AST-013-11), `system_account_role_ck` widened (V20261209002100), UC-COA-006 (sixteen roles with SUPPLIERS_FOREIGN, TC-COA-006-02); since slice 17-adj stage 2: UC-INV-033 E6 (the role `INVENTORY_ADJUSTMENT` names no account, TC-INV-033-06), `system_account_role_ck` widened (V20261209002600), UC-COA-006 (seventeen roles, TC-COA-006-02); since slice 19c stage 1: UC-AST-013 (`AST_SYSTEM_ACCOUNT_MISSING` with `ASSET_SALE_COST`, TC-AST-013-17), `system_account_role_ck` widened (V20261209004000), UC-COA-006 (nineteen roles, TC-COA-006-02); since slice 17-rest stage 5: UC-PAY-003 (E11 with `FUEL_IDP` when the invoice carries IDP, TC-PAY-003-52), `system_account_role_ck` widened (V20261210130000), UC-COA-006 (twenty roles, TC-COA-006-01, TC-COA-006-02) |
| Related / Conflicts | BR-COA-004 (posting accounts only), BR-JRN-003, BR-JRN-011, BR-TRE-007 (an account a bank account holds); conflict #1 (the ISR account, a-01), BR-PAY-012 (refines it for supplier invoices: a supplier's own payables or IVA account, when set, is posted instead of the role's, BR-SUP-006); BR-CLI-010 and BR-CLI-012 (a customer's own receivables, sales or IVA debit account, beside its role's, increment 7a); BR-INV-015 (the accounts of items and nodes, designed 2026-12-01), BR-POS-003, BR-POS-006 (the two roles of 7d; `CARD_RECEIVABLES` is not added to the subledger groups of BR-TRE-005 and BR-TRE-007: in V41 its account sits in the `RECEIVABLES` group already, and a role's own account is refused to a bank movement anyway). R-11 a (the user, 2026-12-08): the role `INVENTORY_ADJUSTMENT`, "Ajuste de inventario", names 612010160 "Ajuste de inventario de mermas y regalías (provisional)" under 6120101 (BR-COA-006), provisional until the accountant answers R-11 (BR-INV-031) |
| Last reviewed | 2026-12-10 (slice 17-rest stage 5: `FUEL_IDP`, provisional on a-66); 2026-12-09 (slice 19c stage 1: `ASSET_SALE_REVENUE`, `ASSET_SALE_COST`); 2026-12-09 (slice 18b stage 3: the stale reference to UC-REP-003's cash tile, Enforced by); 2026-12-08 (slice 17-adj built and merged: `INVENTORY_ADJUSTMENT`, Enforced by); 2026-12-08 (slice 19b stage 2: the role `ASSET_WRITE_OFF`); 2026-12-08 (slice 17-adj designed: INVENTORY_ADJUSTMENT); 2026-12-08 (slice T-SUP: `SUPPLIERS_FOREIGN`); 2026-12-02 (slice 12b designed: Statement); 2026-11-30 (slice 11a-2 stage 2 built: Enforced by); 2026-11-30 (slice 11a-2 designed: Enforced by); 2026-11-27 (10a-2 built and committed: Enforced by); 2026-11-26 (10a); 2026-11-26; 2026-11-25; 2026-11-24 |

### BR-COA-008: An account's partner kind
| Field | Value |
|---|---|
| Statement | A posting account may say which kind of partner a manual entry's line on it names: customer or supplier (employee with slice 14b), or none. A grouping account says none. The setting binds only manual entries posted after it is set: it can change while the account has lines, and an entry posted before, or a reversal of one, is never refused for it. Module postings (ADR-0016) are not bound by it. |
| Source | User, 2026-12-07 (the 12e list approved with its recommendations, plan §5f): c-68 a (the account names the partner kind), a-56 b (receivables, payables and the advance accounts are flagged by the seeds, slice 12e stage 3); `account.update` sets it (decision 3) |
| Status | Draft |
| Enforced by | UC-COA-004 (`partnerKind`, E1 a grouping account, E4 a value that is not a kind; TC-COA-004-21, TC-COA-004-22), UC-COA-002 and UC-COA-003 (shown); database: `account_partner_kind_ck` (`V20261207150000__coa_account_partner_kind`); UC-JRN-001 (read under the accounts' shared lock, BR-JRN-017) |
| Related / Conflicts | BR-JRN-017, BR-COA-004 (the other control settings, on posting accounts only) |
| Last reviewed | 2026-12-07 |

