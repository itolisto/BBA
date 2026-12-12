# BR-CLI: Customers

### BR-CLI-001: Customer status lifecycle and approval
| Field | Value |
|---|---|
| Statement | A new customer is PENDIENTE_VALIDACION; validation makes it PENDIENTE_APROBACION; final approval makes it ACTIVO; either step can reject it to RECHAZADO; each is a step of the customer's approval round (subject type CUSTOMER, two steps), and the reviewer and the approver are bound by segregation of duties (BR-APR-002). A sensitive change (BR-CLI-004), any save of a RECHAZADO customer, and the reactivation of a BLOQUEADO one start a new round at PENDIENTE_VALIDACION. An ACTIVO customer can become INACTIVO or BLOQUEADO; an INACTIVO one becomes ACTIVO again at once (BR-CLI-008). Only ACTIVO customers can be used by sales. A customer is never deleted. Its code is `CLI-YYYY-NNNNNN` (BR-NUM-002). The consumer final is the one exception: ACTIVO from its creation, without a round (BR-CLI-007). A roster batch's members are decided in bulk (BR-CLI-014), each still in its own round (T-AR stage 3, 2026-12-08). |
| Source | Prototype `bba29ReviewClient` L6997, `bba29ApproveClient` L6998, `bba29RejectClient` L6999, `bba29DeactivateClient` L6994; statuses `status29` L6973 (BORRADOR, no BLOQUEADO). Revised 2026-11-24 with the increment 7a list, approved by the user as is (choices: statuses as the supplier's, BR-SUP-003, so no BORRADOR and a BLOQUEADO added; the approval engine's subject CUSTOMER, ADR-0017 amendment 4) |
| Status | Draft |
| Enforced by | UC-CLI-001 (the status filter), UC-CLI-003 (main flow), UC-CLI-004 (a new round), UC-CLI-005 E4, UC-CLI-006 E2, UC-CLI-007 E4, UC-CLI-008 E3, UC-CLI-009 E2; database: the trigger on `customer` (TC-CLI-003-09, TC-CLI-006-06) and the step guard of `approval_step` (TC-CLI-005-07); UC-SAL-003 (E5 `SAL_CUSTOMER_NOT_ACTIVE`: only an ACTIVO customer is invoiced, increment 7b-1); backend built 2026-11-25 (increment 7b-1); UC-SAL-022, UC-SAL-023 (slice 15a, quotes, backend built 2026-12-07); UC-CLI-010 (each member a new customer in `PENDIENTE_VALIDACION`), UC-CLI-012, UC-CLI-017, UC-CLI-018 (each member's own transition, TC-CLI-012-02, TC-CLI-017-02, TC-CLI-018-01); UC-CLI-014 (a clean-up stops, never deletes; each customer INACTIVO as by UC-CLI-008, TC-CLI-014-02). |
| Related / Conflicts | BR-APR-001 (CUSTOMER added, two steps), BR-APR-002, BR-NUM-002, BR-CLI-004, BR-CLI-007, BR-CLI-008, BR-SUP-003 (the same lifecycle for suppliers), BR-SAL-004 (a credit sale needs an ACTIVO customer); UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-11-24 |

### BR-CLI-002: Customer NIT required and unique
| Field | Value |
|---|---|
| Statement | A customer's NIT is required and unique among the company's customers, ignoring case, punctuation and leading zeros (stored as digits with an optional final `K`, without leading zeros); "CF" is the NIT of the company's consumer final only (BR-CLI-007), never of another customer. A customer of the type `PERSONA` ("Persona individual") may be identified instead by a CUI of 13 digits (spaces and hyphens ignored, a leading zero kept); the identification is unique per kind (a NIT and a CUI with the same digits are two keys). Provisional until the accountant answers (N-22). |
| Source | Prototype `bba29SaveClient` L6993 ("Razón social y NIT son obligatorios.", "Ya existe otro cliente con ese NIT.", case-insensitive, punctuation kept), `ensureClientDefaults29` L6964, `qualify29` L6974. Revised 2026-11-24 with the increment 7a list (approved): normalised as the supplier's (BR-SUP-007); the consumer final's part moved to BR-CLI-007. Leading zeros ignored, the user 2026-11-24 (the stored NITs normalised by the migration `cli_nit_leading_zeros`, which stops on two customers of a company that would then share a NIT). Revised 2026-12-08 with the T-AR list (the user's answers N-22 b and decision 3: a CUI for a person, only for a new type `PERSONA`, provisional for the accountant); V231 `ClientesAR` keeps the NIT optional for an associate with a SAP code (deliberate difference: a person has a CUI instead) |
| Status | Draft |
| Enforced by | UC-CLI-003 E2, E3 (TC-CLI-003-04, TC-CLI-003-05, the leading zeros too; the CUI, TC-CLI-003-14); UC-CLI-004 E3 (TC-CLI-004-15); database: the checks `customer_nit_ck` (no leading zero for a NIT since 2026-11-24; 13 digits for a CUI since T-AR) and `customer_cui_person_ck`, and the unique `(tenant_id, id_kind, nit)` (TC-CLI-003-09, TC-CLI-003-15); backend and web built 2026-12-08 (T-AR stage 1); UC-CLI-010 E2, E3 per row (`rows[n].nit`, TC-CLI-010-03, TC-CLI-010-04). |
| Related / Conflicts | BR-SUP-007 (the same for suppliers; a supplier and a customer may share a NIT), BR-TAX-004 (a DTE to "CF" only below Q2,500.00), BR-CLI-007. The NIT check-digit algorithm is pending (`docs/domain/guatemala.md`); the CUI is the sale's DTE receiver since T-AR stage 2 (`sale.receiver_id_kind`, UC-SAL-003, UC-SAL-005, TC-SAL-003-53); a foreign id is not designed. For the accountant (N-22): a CUI on a credit invoice, the CUI's own check digit, and whether it may start with 0 |
| Last reviewed | 2026-12-08; 2026-11-24 |

### BR-CLI-003: Credit terms
| Field | Value |
|---|---|
| Statement | A customer on credit has a credit limit above zero and credit days above zero (at most 365); a cash customer (the default for a new customer) has both at zero. |
| Source | Prototype `qualify29` L6974 and `bba29SaveClient` L6993 ("Un cliente de crédito debe tener un límite autorizado mayor que cero."); the prototype defaults a new customer to credit with a limit of 0 (`newClient29` L6985). Revised 2026-11-24 with the increment 7a design: the cash default and the zeros of a cash customer |
| Status | Draft |
| Enforced by | UC-CLI-003 E2 (TC-CLI-003-06), UC-CLI-004 E3 and A3, on the customer as it will be stored (TC-CLI-004-12); UC-CLI-010 E2 per row (TC-CLI-010-03). |
| Related / Conflicts | BR-SAL-004 (a credit sale needs credit enabled and stays within the limit; its due date uses the credit days), BR-CLI-004 (the three fields are sensitive), BR-SUP-008 (a supplier's limit of 0 means no limit: not so for a customer, where credit off means none) |
| Last reviewed | 2026-11-24 |

### BR-CLI-004: Sensitive changes restart approval
| Field | Value |
|---|---|
| Statement | Changing a customer's NIT, credit enabled, credit limit, credit days, IVA exemption, exemption document, exemption validity, segment, employee code, identification kind (BR-CLI-013 and BR-CLI-002; since T-AR, in place of slice 12d's associate flag), own receivables, sales or IVA debit account, default branch, cost centre, business line or project, or switching on "perfil fiscal verificado" (switching it off is saved in place), starts a new approval round: the customer goes to PENDIENTE_VALIDACION, so an ACTIVO customer leaves ACTIVO until it is approved again, and a change during a round restarts it. An INACTIVO or BLOQUEADO customer is reactivated first (BR-CLI-008); until then such a change is refused. Any other change is saved in place, except on a RECHAZADO customer, where every save resubmits it. |
| Source | Prototype `sensitive29` L6975 used at L6993 (ACTIVO only; also the cost of sales and inventory accounts, not kept, and the "contrato" and profit centre texts, mapped to the project and not ported), plan `CLIENT` L6961. Revised 2026-11-24 with the increment 7a list, approved by the user as is: the supplier's handling (BR-SUP-001 as Confirmed 2026-11-20..24, the mark switched on and the stopped customer included) |
| Status | Draft |
| Enforced by | UC-CLI-004 (main flow, A2, A3, E6; TC-CLI-004-03, TC-CLI-004-04, TC-CLI-004-06, TC-CLI-004-07, TC-CLI-004-11; the segment, the employee code and the id kind TC-CLI-004-03, TC-CLI-004-13, TC-CLI-004-15, since T-AR) |
| Related / Conflicts | BR-CLI-013 (the segment; it replaced the associate flag of BR-SAL-024 in T-AR stage 1, 2026-12-08), BR-SAL-024 (the associate flag, revised 2026-12-07 with the slice 12d list, user decision D5 of 2026-12-01; an associate is now a `SOCIO`, and the rule's own text is revised by T-PRICE), BR-SUP-001 (the same for suppliers; the earlier note on BR-SUP-004 is moot since conflict #5 was decided), BR-APR-002, BR-CLI-001, BR-CLI-007 (the consumer final's fields are fixed instead), BR-CLI-011; an institutional customer's contracts are not sensitive: saved in place (BR-CLI-016, the approved T-AR list) |
| Last reviewed | 2026-12-08; 2026-12-07; 2026-11-24 |

### BR-CLI-005: Customer balance
| Field | Value |
|---|---|
| Statement | A customer's balance is the sum of the open balances of its EMITIDA credit sales, those pending certification included (a sale's open balance is its total less its collections); a cash sale is never part of it. It is stored and changes in the same transaction as the sale that changes it, and from increment 7b-2 as the receipt or the receipt's void that changes it (since slice 14f by the receipt's applications' sum, the money received plus the IVA the customer withheld, BR-SAL-035), and from increment 10a-2 (built 2026-11-27) as a returned cheque or the void of its return (BR-SAL-022). From slice 20f a sale's open balance is also less its live payroll deductions (BR-PRL-034), which change the balance in the transaction that approves the payroll run that applies them and in the one that voids it. |
| Source | Prototype `saldoCliente` L1043-1046, `bal29` L6971. Revised with the design of increment 7b-1 (2026-11-24): only credit sales are receivables (the user's decision on the 7b proposal, 2026-11-24); pending sales count (ADR-0018, BR-SAL-011); stored as the counter C-005 (`customer_balance`, `db/COUNTERS.md`), the stance of the suppliers' C-004. Revised with the design of slice 20f (2026-12-11, the 20-21 list taken under the user's standing decision of 2026-12-11): the payroll deductions. Revised with slice 14f stage 1 (2026-12-11, the 14f list taken under the user's standing decision of 2026-12-11): a receipt moves it by its applications' sum; the sum is unchanged |
| Status | Draft |
| Enforced by | UC-SAL-047 (the balances listed, TC-SAL-047-03), UC-SAL-003 (A17), UC-SAL-006 and UC-SAL-025 (20f revisions), UC-BIL-010 (E7), designed with slice 20f and 21b (2026-12-11); UC-SAL-003 (step 6 and step 12: the balance trigger; TC-SAL-003-27), UC-CLI-001 and UC-CLI-002 (the balance shown, increment 7b-1, A3; TC-SAL-003-21), UC-CLI-008 (E5); the receipts that lower it and their void that raises it again: UC-SAL-009 (step 10), UC-SAL-010 (step 4), and the aging that equals it at today, UC-SAL-006 (TC-SAL-006-09, TC-SAL-009-19), designed and built with increment 7b-2 (2026-11-25, backend and web); backend built 2026-11-25 (increment 7b-1); UC-SAL-011 (the return raises it), UC-SAL-012 (its void lowers it again), designed with increment 10a-2 (2026-11-27; TC-SAL-011-02, TC-SAL-011-10); backend built 2026-11-27 (10a-2 stage 2): `customer_balance_write()` follows the receipt's `CONTABILIZADO` to `DEVUELTO` and back (TC-SAL-011-02, TC-SAL-011-17, TC-SAL-012-02, TC-SAL-012-08); UC-SAL-025 (slice 15a, statements of account, backend built 2026-12-07) |
| Related / Conflicts | BR-SAL-004, BR-SAL-011, BR-CLI-009 (the balance that keeps a customer from being stopped), BR-SAL-017 (a sale's open balance), BR-SAL-021, BR-SAL-022 (10a-2), BR-PRL-034 (20f), BR-SAL-035 (14f) |
| Last reviewed | 2026-12-11 (slice 14f stage 1: the receipt's applications' sum, `customer_balance_write()` restated, TC-SAL-009-23); 2026-12-11 (slice 20f designed: Statement); 2026-11-27 (10a-2 built and committed: Statement); 2026-11-27 (10a-2); 2026-11-25; 2026-11-24 |

### BR-CLI-006: Receivables aging
| Field | Value |
|---|---|
| Statement | Receivables are aged from the invoice date plus a fixed 30 days, in buckets current, 1-30, 31-60, 61-90 and over 90, regardless of the customer's credit days. |
| Source | Prototype `VISTAS.cartera` L1933-1948 (single definition) |
| Status | Superseded by BR-SAL-004 (conflict #7, decided by the user 2026-11-24: question c-02 answered (a), receivables are aged from each sale's due date, the sale date plus the customer's credit days) |
| Enforced by | none: superseded; the aging from the due date is UC-SAL-006, under BR-SAL-004 and BR-SAL-021 (designed and built with increment 7b-2 (2026-11-25, backend and web)) |
| Related / Conflicts | BR-SAL-004 (conflict #7, decided: BR-SAL-004 wins). BR-PAY-007 uses the supplier's days |
| Last reviewed | 2026-11-25; 2026-11-24 |

### BR-CLI-007: The consumer final customer
| Field | Value |
|---|---|
| Statement | Each company has exactly one consumer final customer, created with the company: NIT "CF", type CONSUMIDOR_FINAL, segment PUBLICO (since T-AR) with no employee code, ACTIVO without an approval round, on cash, not exempt, with no account or dimension of its own; its legal name, NIT, type, segment, employee code, credit, exemption, fiscal mark, accounts and dimensions never change (only its trade name and contact details may), and it is never deactivated or blocked. No other customer has the NIT "CF" or the type CONSUMIDOR_FINAL. |
| Source | Prototype `ensureClientDefaults29` L6964 (id 2 or NIT CF forced ACTIVO, CONSUMIDOR_FINAL, no credit), `seedMaster` L3589-3593 (the CF record lost, a quirk); the lists hide it (L6982). Proposed with the increment 7a list and approved by the user as is (2026-11-24: "the Consumidor Final customer seeded per company (NIT CF, no credit)"); fixed fields and no stop added by the design, since a sensitive change would send it to approval and stop every sale to a consumer final; that exception (ACTIVO without a round, fixed fields) accepted by the user 2026-11-24, after the design (ADR-0017, amendment 4). Segment PUBLICO with the T-AR list (2026-12-08) |
| Status | Draft |
| Enforced by | UC-CLI-004 E7 (TC-CLI-004-13), UC-CLI-008 E6 (TC-CLI-008-05); UC-CLI-002 A2 (TC-CLI-002-06); database: the trigger on `customer` and the unique `(tenant_id) WHERE final_consumer` (TC-CLI-003-09); since T-AR the checks `customer_segment_cf_ck` and `customer_final_consumer_id_ck` (TC-CLI-003-15); UC-SAL-003 (the consumer final, the issue page's default customer: cash only, below the limit of BR-TAX-004, receiver `CF`; increment 7b-1); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-CLI-001 (its one exception), BR-CLI-002, BR-TAX-004 (a DTE to it only below Q2,500.00, enforced by the sale, UC-SAL), BR-CLI-004, BR-CLI-013 |
| Last reviewed | 2026-12-08; 2026-11-24 |

### BR-CLI-008: Reactivation depends on why the customer was stopped
| Field | Value |
|---|---|
| Statement | Reactivating an INACTIVO customer makes it ACTIVO at once; reactivating a BLOQUEADO customer sends it back through validation and approval. |
| Source | The prototype cannot reactivate a customer (L6994). The supplier's rule (BR-SUP-005, the user's answer c-04 option (c), 2026-11-20) applied to customers with the increment 7a list, approved by the user as is (2026-11-24) |
| Status | Draft |
| Enforced by | UC-CLI-009 (main flow, E2; TC-CLI-009-02, TC-CLI-009-03); UC-CLI-004 E6 |
| Related / Conflicts | BR-SUP-005 (the same for suppliers), BR-CLI-001, BR-CLI-004 |
| Last reviewed | 2026-11-24 |

### BR-CLI-009: No stop with open receivables
| Field | Value |
|---|---|
| Statement | A customer with an open receivables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to do either. |
| Source | Prototype `bba29DeactivateClient` L6994 ("No se puede dar de baja a X: mantiene saldo pendiente de Q… en Cuentas por Cobrar.", no reason), the disabled "Baja" of L6983. The reason and BLOQUEADO as the supplier's (BR-SUP-002), with the increment 7a list (approved 2026-11-24) |
| Status | Draft |
| Enforced by | UC-CLI-008 (E2: the reason; E5, designed and coded with 7a, its holder and test with 7b: a customer with a balance answers `CLI_HAS_BALANCE`, asked of `partners.api.CustomerHolds`, implemented by `sales`; until a holder exists the balance is 0); with increment 7b-1 `sales` implements `CustomerHolds` from `customer_balance` (C-005), so E5 is live: UC-SAL-003 (TC-SAL-003-22); backend built 2026-11-25 (increment 7b-1); with increment 7b-2 (designed and built with increment 7b-2 (2026-11-25, backend and web)) the receipts lower the balance and their void raises it again, so a customer collected in full can be stopped (TC-SAL-009-20), and a receipt voided afterwards leaves a stopped customer with a balance (BR-SAL-020); UC-CLI-013 (`holdReason`, TC-CLI-013-02) and UC-CLI-014 E3 (`HAS_BALANCE`, read through `CustomerHolds.owed` under the customers' locks, TC-CLI-014-06), T-AR stage 4 |
| Related / Conflicts | BR-CLI-005 (the balance), BR-SUP-002 (the same for suppliers), BR-SAL-004 (a credit sale and a stop take the same customer lock, with 7b) |
| Last reviewed | 2026-11-25; 2026-11-24 |

### BR-CLI-010: Qualification before validation
| Field | Value |
|---|---|
| Statement | A customer can be validated only when its fiscal profile is marked verified ("perfil fiscal verificado", the NIT and name checked against the RTU, or for a person identified by a CUI the CUI and name checked against RENAP, through the certifier's lookup when there is one) and, when it is exempt from IVA, its exemption's validity has not ended (it is today or later in Guatemala). Its receivables, sales and IVA debit accounts are optional: an empty one means the company's system account of that role (BR-COA-007) at posting time. |
| Source | Prototype `qualify29` L6974 (name, NIT, credit terms, the exemption's document, the accounts, each prefilled) at submission and review (L6993, L6997); the tray's stage "Valida NIT, crédito, exención y cuentas" (L6996). Proposed with the increment 7a design (2026-11-24), the supplier's mark (BR-SUP-006) kept minimal; the credit and exemption checks of `qualify29` are field checks of every save instead (BR-CLI-003, BR-SAL-007). To be confirmed by the user. The CUI's check against RENAP with the T-AR list (2026-12-08; provisional, the accountant: N-22); the mark is the same field, no lookup is built |
| Status | Draft |
| Enforced by | UC-CLI-005 E2 (`CLI_NOT_QUALIFIED`; TC-CLI-005-03); checked again at final approval, UC-CLI-006 E5 (TC-CLI-006-07; security review of 7a, L2: the mark switched off or cleared during the round, an exemption ended since the validation); UC-CLI-012 E3 and UC-CLI-017 E3, per member (`CLI_NOT_QUALIFIED` with `members`, TC-CLI-012-04). |
| Related / Conflicts | BR-SUP-006 (the supplier's qualification, with more marks), BR-SAL-007 (the exemption's validity at the sale), BR-CLI-011, BR-COA-007, BR-CLI-012, BR-CLI-002 (the CUI) |
| Last reviewed | 2026-12-08; 2026-11-24 |

### BR-CLI-011: The fiscal mark clears when the NIT or the legal name changes
| Field | Value |
|---|---|
| Statement | Changing a customer's NIT or legal name clears "perfil fiscal verificado", unless the same change marks it again. |
| Source | The supplier's rule (BR-SUP-009, Confirmed) applied to the customer's one mark with the increment 7a design (2026-11-24); the prototype has no mark. The legal name added by the user 2026-11-24 (the RTU names the NIT and the name; the customer stays ACTIVO, since the name itself is not sensitive) |
| Status | Draft |
| Enforced by | UC-CLI-004 (main flow; TC-CLI-004-04, TC-CLI-004-14) |
| Related / Conflicts | BR-SUP-009, BR-CLI-004 (the NIT is sensitive, the legal name is not; switching the mark on is, and a change that marks it again is switching it back on, so it starts a new round even when only the name changed), BR-CLI-010 |
| Last reviewed | 2026-11-24 |

### BR-CLI-012: A customer's own accounts are their role's or stand beside it
| Field | Value |
|---|---|
| Statement | A customer's own receivables account is the account the system role `RECEIVABLES` names or a posting account with the same parent (in the V41 chart, group 1120101), and its own sales account the `SALES` role's or one with the same parent (group 4110101); its own IVA debit account is only the account the role `VAT_DEBIT` names, never one beside it. None is named by a system role other than its own, and none is a bank account's ledger account, active or not. While the role names no account, no customer account of that kind is allowed. Checked when the customer is saved, and again on the account a sale posts to (UC-SAL). |
| Source | The stance of BR-SUP-010 (security review of 6c-1, 2026-11-23: an own account replaces the role's at posting, so without it `customer.create` and a sale would post to any account, past the subledger, without `journal.post`), applied to the customer's three accounts with the increment 7a list, approved by the user as is (2026-11-24). The prototype's pickers filter by family only (L6990). Narrowed by the user 2026-11-24, security review of 7a, M1: the own IVA debit account is the role's account only (its group 2110202 also holds ISR and other taxes payable) |
| Status | Draft |
| Enforced by | UC-CLI-003 E4 (`REFERENCE_NOT_ALLOWED`; TC-CLI-003-10), UC-CLI-004 E3 (`partners.common.RoleSiblingAccounts`, shared with BR-SUP-010, which keeps the IVA roles to their own account); the sale's posting with 7b. The bank-account part is tested in `purchasing` on the sales account (TC-CLI-003-10, `CustomerBankLedgerApiTest`); with increment 7b-1, UC-SAL-003 (E11 `SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED`: the accounts the posting uses, through `partners.api.CustomerAccounts`; TC-SAL-003-06); backend built 2026-11-25 (increment 7b-1) |
| Related / Conflicts | BR-SUP-010 (the same for suppliers), BR-TRE-007 (a bank account's ledger account), BR-COA-007. On the demo V41 chart the `SALES` group 4110101 has one posting account, so a customer's own sales account can only be the role's: to be confirmed with the user. Since T-PRICE stage 4 (R-21 b, 2026-12-08) a customer's own sales account applies only to a sale line whose item's account would be the role's (BR-SAL-014 as revised) Since T-AR (the user's answer N-7 b, 2026-12-08) the demo's `RECEIVABLES` role names the provisional company account 112010107 "Clientes locales (provisional)" under 1120101 (seed `070_demo_system_accounts.sql`), so 112010101..106 stand beside it; the rule is unchanged. For the accountant (N-7): does 112010107 join the chart, and do 112010101 and 112010102 stay in use |
| Last reviewed | 2026-12-08 (Related: D3 narrowed); 2026-11-24 |

### BR-CLI-013: Customer segments
| Field | Value |
|---|---|
| Statement | Every customer has one segment: `SOCIO` ("Empleado asociado"), `EMPLEADO` ("Empleado no asociado"), `PUBLICO` ("Público general"), `INSTITUCIONAL` or `ANTERIOR` ("Pendiente de clasificar"). The consumer final is `PUBLICO`. `ANTERIOR` is only the value of the customers that existed before the segments: it is never chosen, a customer leaves it once and never comes back to it, and leaving it is a sensitive change (BR-CLI-004). Credit only for `SOCIO` and `INSTITUCIONAL`, and for an `ANTERIOR` customer that had credit before, until it is classified (it gains none while `ANTERIOR`); `EMPLEADO` and `PUBLICO` are cash only. A `SOCIO` carries the company's employee code, unique among the company's customers. The segment and the employee code are sensitive (BR-CLI-004). |
| Source | V231 `ClientesAR` (the segment field and its labels, the associate's SAP code; located by the prototype scout, 2026-12-08). The user's answers of 2026-12-08: N-5 a (the segments), T-AR decision 6 (credit for SOCIO, INSTITUCIONAL and migrated credit customers until classified, each with an approved limit), and the approved T-AR list; the associate flag of slice 12d (BR-SAL-024) becomes the segment `SOCIO`. Not here: the discount per segment (BR-SAL-024, revised by T-PRICE) and hiding an `INSTITUCIONAL` customer at the till (a filter of the web, T-PRICE decision 1) |
| Status | Draft |
| Enforced by | UC-CLI-003 E2, E3 (TC-CLI-003-13), UC-CLI-004 E3 (TC-CLI-004-03, TC-CLI-004-13, TC-CLI-004-15), UC-CLI-001 A4 (TC-CLI-001-08, TC-CLI-001-09); database: the checks `customer_segment_ck`, `customer_segment_cf_ck`, `customer_final_consumer_id_ck`, `customer_segment_credit_ck` and `customer_employee_code_ck`, the unique index `customer_employee_code_uq` and the trigger `customer_segment_guard` (`ANTERIOR` written by the owner role only) (TC-CLI-003-15), the migration's backfill (`V20261209001500__cli_customer_segment`: the consumer final `PUBLICO`, an associate `SOCIO`, every other customer `ANTERIOR`; TC-CLI-003-16); backend and web built 2026-12-08 (T-AR stage 1). The "gains no credit while `ANTERIOR`" half is the application's (UC-CLI-004 E3): the database allows credit on any `ANTERIOR` row; UC-CLI-010 (every member `SOCIO` with its employee code, unique in the file and the company, TC-CLI-010-02, TC-CLI-010-04); UC-CLI-013, UC-CLI-014 (`ANTERIOR` is what the clean-up proposes, TC-CLI-013-01, TC-CLI-014-03); UC-CLI-015 E3 (contracts only for `INSTITUCIONAL`, TC-CLI-015-04). |
| Related / Conflicts | BR-CLI-004, BR-CLI-007, BR-CLI-003 (the credit terms), BR-SAL-004 (a credit sale checks the segment, T-AR stage 2), BR-SAL-024 (the associate discount: an associate is a `SOCIO`). Later stages of T-AR add the roster batch (its members `SOCIO`), the clean-up (it proposes `ANTERIOR` customers) and the contracts (only for `INSTITUCIONAL`) |
| Last reviewed | 2026-12-08 |

### BR-CLI-014: The roster batch
| Field | Value |
|---|---|
| Statement | A company loads its associates' roster as one batch: the client's own file is read in the browser and only its rows reach the server (at most 500, with a label such as the payroll month; the file is never stored). Each row becomes a customer of segment `SOCIO` and type `PERSONA` with the row's employee code, name, NIT or CUI and "perfil fiscal verificado", in PENDIENTE_VALIDACION with its own round (BR-CLI-001), naming the batch for good. Credit is off unless the row carries both a limit above 0 and credit days (BR-CLI-003; one without the other is refused); then it is on, and usable once the round approves it (BR-SAL-004). All or none: a row whose employee code, or NIT or CUI of its kind, repeats an earlier row or is already a customer's refuses the whole batch, the refusal naming the row (BR-CLI-002, BR-CLI-013). The batch's members are validated in one action by one person and approved in one action by another, or rejected in one action with one reason; each member still takes its own step of its own round, with segregation of duties as one by one (BR-APR-002), and BR-CLI-010 is checked for every member acted on. A bulk action acts on the members still at that step of their first round and unchanged since the load or the batch's validation; a member that was changed since, or that moved to another step or round on its own, has left the batch's step and goes on alone. Real people's data enters only through the client's load: never in seeds, tests or the demo. |
| Source | V231 `ClientesAR` (the roster load, the payroll's associates; located by the prototype scout, 2026-12-08). The user's answers of 2026-12-08: N-5 b (the roster batch), 5-L a (credit only with an approved limit), 5-M (bulk validation and approval), and the approved T-AR list (decision 1 a: the approval engine unchanged, one round per member) |
| Status | Draft |
| Enforced by | UC-CLI-010 (main flow, E2, E3; TC-CLI-010-02..07), UC-CLI-011 (TC-CLI-011-01, TC-CLI-011-02), UC-CLI-016 (TC-CLI-016-01, TC-CLI-016-02), UC-CLI-012 (main flow, E2..E5; TC-CLI-012-02..07), UC-CLI-017 (TC-CLI-017-02..04), UC-CLI-018 (TC-CLI-018-01, TC-CLI-018-02); database: `customer_batch` (insert only for the application role), `customer.batch_id` (written on insert only, no update grant) (TC-CLI-010-06); backend and web built 2026-12-08 (T-AR stage 3) |
| Related / Conflicts | BR-CLI-001 (each member's round), BR-CLI-002, BR-CLI-003, BR-CLI-010, BR-CLI-013 (the members are `SOCIO`), BR-APR-002, BR-SAL-004. "Unchanged" is read from the member's version: 1 at the load, 2 after its validation; a member validated alone and not changed since is at the batch's approval step like one validated in bulk |
| Last reviewed | 2026-12-08 |

### BR-CLI-015: The clean-up of customers from before the segments
| Field | Value |
|---|---|
| Statement | The clean-up proposes the company's ACTIVO customers still in segment `ANTERIOR` (BR-CLI-013), never the consumer final. A holder of `customer.block` confirms a subset of them (1 to 500) with one reason (5 to 200 characters, one line); each becomes INACTIVO as by UC-CLI-008, with the reason, and is never deleted (BR-CLI-001; it comes back by UC-CLI-009). The confirmation is all or none: it is refused, naming each customer and why, when one owes the company (`HAS_BALANCE`, BR-CLI-009) or is no longer in the proposal (`STATUS`: not ACTIVO, no longer `ANTERIOR`, or the consumer final). Each customer stopped writes its own `customer.stop` event with the reason, and the confirmation one `customer.cleanup` event with the count. |
| Source | V231 `ClientesAR` `depurar` (the customers not on the roster and not entered anew moved to a historical list at sign-in, with no balance check and no reason). The user's answers of 2026-12-08: N-5 c (a proposal confirmed by a person), 5-K a (the reason stays), and the approved T-AR list (decision 2 a: the proposal is the ACTIVO `ANTERIOR` customers) |
| Status | Draft |
| Enforced by | UC-CLI-013 (the proposal; TC-CLI-013-01..03), UC-CLI-014 (main flow, E2, E3; TC-CLI-014-01..05) |
| Related / Conflicts | BR-CLI-001 (never deleted), BR-CLI-008 (an INACTIVO customer comes back at once), BR-CLI-009 (the balance's check, read under the customers' locks), BR-CLI-013 (`ANTERIOR`). Not V231's way: V231 cleans by itself at sign-in; here a person confirms, with a reason, and a customer that owes is kept. The list's third refusal, `PENDING_ROUND`, cannot happen: an ACTIVO customer's round is closed, and a customer under review is not ACTIVO (`STATUS`) |
| Last reviewed | 2026-12-08 |

### BR-CLI-016: Institutional contracts
| Field | Value |
|---|---|
| Statement | Only a customer of segment `INSTITUCIONAL` (BR-CLI-013) has contracts: each a reference (1 to 40 characters, unique per customer ignoring case), a unit or plate (1 to 60 characters), optionally an active business line, and optionally the dates it is valid from and to (the end not before the start). The set is replaced whole by `customer.update`, in place, outside the approval round (it is not a sensitive change, BR-CLI-004), with the customer's version and an audit event; a contract kept by its reference keeps its row. A customer that leaves `INSTITUCIONAL` keeps its contracts, read only, and gets no other. From slice 20b a contract also has a billing frequency (`QUINCENAL`, `MENSUAL` or none), a branch and a project, and its posts and rentals (BR-BIL-005); a contract left out of the set is deleted only while nothing names it (a post assignment, an attendance row, a pre-invoice or a sale); once something does, it is ended (`valid_to` today) and kept, with its lines (its audit event records which). |
| Source | V231 `ClientesAR`, the institutional customer's contracts (`ar-contracts`: contract, business line, unit or plate, dates). The user's answer of 2026-12-08: N-5 d, and the approved T-AR list (decision 5 a: a sale names no contract until slice 21). Revised with the design of slices 20b and 21 (2026-12-11, the 20-21 list taken under the user's standing decision of 2026-12-11; c-125 b, c-126 b) |
| Status | Draft |
| Enforced by | UC-CLI-015 (main flow, E2..E4; TC-CLI-015-01..05; since 20b, designed, E6 and A2, TC-CLI-023-07); UC-CLI-023 (E2, E3, A1), UC-CLI-025 (the list), designed with slice 20b (2026-12-11); UC-CLI-002 (the customer's contracts); database: `customer_contract` (its checks, its unique index, and the guard that a contract is written only for an `INSTITUCIONAL` customer, TC-CLI-015-05; since 20b the guard refuses the delete of a referenced contract) |
| Related / Conflicts | BR-CLI-004 (not sensitive), BR-CLI-013, BR-BIL-005 (the lines), BR-BIL-012 (a sale naming a contract, slice 21) |
| Last reviewed | 2026-12-11 (slices 20b and 21 designed: Statement); 2026-12-08 |

### BR-CLI-017: A customer withholding agent
| Field | Value |
|---|---|
| Statement | A customer may be marked an IVA withholding agent (`vatWithholdingAgent`, false by default), shown on its page and set or cleared by `customer.update` at its creation or as a change in place, audited and not a sensitive change (BR-CLI-004: the customer keeps its status and its approval round). Only a receipt of a customer marked an agent when the receipt is recorded withholds IVA (BR-SAL-035); clearing the mark later leaves the receipts already recorded, their voids and their returns as they are. |
| Source | The 14f list (gap G-40; a-39 a, c-88 b), the 14f list taken under the user's standing decision of 2026-12-11. V231 marks the agent on the customer (`agenteRetencion`, the receipts' `vatCandidates122` L26696). Not sensitive: it changes no account, no credit and no fiscal identity (Claude's choice, Draft) |
| Status | Draft |
| Enforced by | UC-CLI-003, UC-CLI-004 (`vatWithholdingAgent`, TC-CLI-004-16), UC-CLI-001 and UC-CLI-002 (shown), UC-SAL-009 (E14); database `customer.vat_withholding_agent` (`V20261211250100__cli_customer_vat_withholding_agent`) and `receipt_insert_check` (`V20261211250200`); backend built 2026-12-11 (slice 14f stage 1) |
| Related / Conflicts | BR-SAL-035, BR-CLI-004 (not sensitive), BR-TAX-011 |
| Last reviewed | 2026-12-11 |
