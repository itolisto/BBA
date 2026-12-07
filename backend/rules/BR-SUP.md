# BR-SUP: Suppliers

### BR-SUP-001: Sensitive changes restart approval
| Field | Value |
|---|---|
| Statement | Changing a supplier's NIT, bank details (bank, account type, account number, beneficiary), payment method, credit limit, credit days, ISR regime, ISR withholding mode, "ISR pagado directamente", IVA regime, payables account or IVA credit account, or switching on "datos bancarios verificados" or "perfil fiscal verificado" (switching one off is saved in place), starts a new approval round: the supplier goes to PENDIENTE_VALIDACION, so an ACTIVO supplier leaves ACTIVO until it is approved again, and a change during a round restarts it. An INACTIVO or BLOQUEADO supplier is reactivated first (BR-SUP-005); until then such a change is refused. Any other change is saved in place, except on a RECHAZADO supplier, where every save resubmits it. |
| Source | Prototype sensitive-only logic L6206-6218; it is dead for the live form (L7623-7624 resets on any save). Chosen by the user over BR-SUP-004 on 2026-11-20 (question c-01, conflict #5); the list of fields, the payment method among them, and leaving ACTIVO approved by the user on 2026-11-21 (increment 4 proposal); tax fields and the two accounts added by the user 2026-11-23 (security review of 6c-1, M2: each decides what an invoice posts, BR-PAY-008, BR-PAY-010, BR-PAY-012); verification marks switched on, added by the user 2026-11-24 (security review of 6c-2, M1) |
| Status | Confirmed (user, 2026-11-20, 2026-11-21, 2026-11-23 and 2026-11-24) |
| Enforced by | UC-SUP-004 (main flow, A2, E6; TC-SUP-004-03, TC-SUP-004-12, TC-SUP-004-13) |
| Related / Conflicts | BR-APR-001, BR-APR-002, BR-SUP-003, BR-SUP-009, BR-SUP-010; supersedes BR-SUP-004 (conflict #5, decided 2026-11-20); BR-PAY-014 (a supplier back in approval is not paid until approved again, increment 6c-2), BR-PAY-020 (a payment is approved only for the payee it was prepared for); UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-11-24 |

### BR-SUP-002: No deactivation with open payables
| Field | Value |
|---|---|
| Statement | A supplier with an outstanding payables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to do either. |
| Source | Prototype live guard: wrapper `bba19ToggleSupplier` L6388, inner guard L5923, reason and status select L5927 (the earlier cite L6368 is the menu constant) |
| Status | Draft |
| Enforced by | UC-SUP-008 (E2: the reason; E5, increment 6c-1: a supplier with a payables balance answers `SUP_HAS_BALANCE`, asked of `partners.api.SupplierHolds`, implemented by `purchasing` from the stored `supplier_balance`, the pattern of `ledger.api.AccountHolds`; TC-PAY-003-25) |
| Related / Conflicts | BR-PAY-001 (an invoice and a stop of one supplier take the same supplier lock, so they serialise), BR-PAY-003 (the same balance), BR-PAY-018 and BR-PAY-019 (a posted payment lowers the balance, its void raises it back; increment 6c-2) |
| Last reviewed | 2026-11-23 |

### BR-SUP-003: Supplier status lifecycle
| Field | Value |
|---|---|
| Statement | A new supplier is PENDIENTE_VALIDACION; validation makes it PENDIENTE_APROBACION; final approval makes it ACTIVO; either step can reject it to RECHAZADO. A sensitive change (BR-SUP-001), any save of a RECHAZADO supplier, and the reactivation of a BLOQUEADO one start a new round at PENDIENTE_VALIDACION. An ACTIVO supplier can become INACTIVO or BLOQUEADO; an INACTIVO one becomes ACTIVO again at once (BR-SUP-005). Only ACTIVO suppliers can be used by purchases, invoices and imports. A supplier is never deleted. Its code is `PRV-YYYY-NNNNNN` (BR-NUM-002). |
| Source | Prototype statuses `statusBadge` L7645, filter L6263; transitions `bba21Validate` L6828, `bba21Approve` L6829, `reject27` L6830-6832, `saveSupplier` L7616-7628, toggle L5919-5930; readers that refuse a non-ACTIVO supplier L6268, L6053, L7836. Revised 2026-11-21 with the user's answers c-01, c-04 and the increment 4 proposal. The prototype's "Reactivar" from a pending or rejected status (L5928-5929) skipped approval and is not kept |
| Status | Draft |
| Enforced by | UC-SUP-001 (the status filter), UC-SUP-003 (main flow), UC-SUP-004 (a new round), UC-SUP-005 E4, UC-SUP-006 E2, UC-SUP-007 E4, UC-SUP-008 E3, UC-SUP-009 E2; UC-PUR-003 (E3), UC-PUR-004 (E2), UC-PUR-005 (E4), UC-PUR-006 (E4), UC-PUR-007 (E5) (a purchase order needs an ACTIVO supplier, BR-PUR-007); UC-PAY-003 (E4) (a supplier invoice needs an ACTIVO supplier, BR-PAY-001); UC-PAY-008 (E6), UC-PAY-009 (E4) (a supplier payment needs an ACTIVO supplier when prepared and when approved, BR-PAY-014); UC-INT-003 (`BLOQUEADA`), UC-INT-004 (E3, E6), UC-INT-005 (E4, E5) (a received DTE is recorded only for an ACTIVO supplier, the "imports" of the statement; designed with increment 10b, 2026-11-27, backend built 2026-11-28: the analysis under the row's lock and UC-PAY-003's check under the supplier's lock, TC-INT-004-06); database: the trigger on `supplier` (TC-SUP-003-09, TC-SUP-006-06); UC-INV-004 (E8) and UC-INV-005 (E11): a product's main supplier is `ACTIVO` when named, and the database's `product_supplier_guard` (slice 12a-2 stage 1, built 2026-12-03; TC-INV-004-12, TC-INV-005-20) |
| Related / Conflicts | BR-APR-001, BR-NUM-002, BR-SUP-001, BR-SUP-005, BR-PUR-007 (refines "used by purchases" for purchase orders), BR-PAY-001 (refines "used by invoices" for supplier invoices) |
| Last reviewed | 2026-11-27 (10b: Enforced by) |

### BR-SUP-004: Any edit restarts approval
| Field | Value |
|---|---|
| Statement | Saving an existing supplier resets its status to PENDIENTE_VALIDACION and clears its validator and approver. |
| Source | Prototype live form `bba37SupplierForm` L7629 via `saveSupplier` L7616, reset at L7623-7624 |
| Status | Superseded by BR-SUP-001 |
| Enforced by | none |
| Related / Conflicts | BR-SUP-001 (conflict #5, decided 2026-11-20: only the NIT, the bank account and the credit terms restart approval) |
| Last reviewed | 2026-11-20 |

### BR-SUP-005: Reactivation depends on why the supplier was stopped
| Field | Value |
|---|---|
| Statement | Reactivating an INACTIVO supplier makes it ACTIVO at once; reactivating a BLOQUEADO supplier sends it back through validation and approval. |
| Source | Prototype L5929 reactivates either at once; the user chose otherwise on 2026-11-20 (question c-04, option c): a block is a concern about the supplier, so it is reviewed again |
| Status | Confirmed (user, 2026-11-20 and 2026-11-21) |
| Enforced by | UC-SUP-009 (main flow) |
| Related / Conflicts | BR-APR-001, BR-SUP-001, BR-SUP-003; UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-11-20 |

### BR-SUP-006: Qualification before validation
| Field | Value |
|---|---|
| Statement | A supplier can be validated only when its fiscal profile is verified, its legal documents, due diligence and conflict-of-interest review are marked done, its bank details are verified when it is paid by TRANSFERENCIA, ACH or ELECTRONICO, and it has a debit account unless its usual purchase is inventory. Its payables, IVA credit, ISR withheld and bank accounts are optional: an empty one means the company's system account of that role (BR-COA-007) at posting time. |
| Source | Prototype `qualify27` L6825 (overrides `qualify` L6193), which also required the debit, payables and IVA accounts, each prefilled from `CTA` (L7611). Revised 2026-11-21, approved by the user with the increment 4 proposal: the accounts the system accounts cover are optional, so a change of a system account reaches every supplier that names none |
| Status | Draft |
| Enforced by | UC-SUP-005 E2; checked again at final approval, UC-SUP-006 E5 (TC-SUP-006-07; security review of 7a, L2: a mark switched off or cleared during the round); UC-SUP-003 E4 (the accounts named are active posting accounts); UC-PAY-003 (step 9: an invoice posts to the supplier's own payables and IVA credit accounts when set, else to the role's at posting time; the debit account is only the record page's default for an ACTIVO_FIJO or GASTO line, BR-PAY-012) |
| Related / Conflicts | BR-APR-002, BR-COA-007, BR-SUP-009, BR-PAY-012, BR-SUP-010 (refines it: which payables and IVA credit accounts a supplier may name). Whether due diligence has an anti-money-laundering basis is not researched |
| Last reviewed | 2026-11-24 |

### BR-SUP-007: NIT required and unique
| Field | Value |
|---|---|
| Statement | A supplier's NIT is required and unique among suppliers, ignoring case, punctuation and leading zeros (stored as digits with an optional final `K`, without leading zeros). |
| Source | Prototype L7616-7620; `normNit` L7965 keeps digits and K. No format or check-digit validation exists in the prototype. Leading zeros ignored, the user 2026-11-24 (the stored NITs normalised by the migration `sup_nit_leading_zeros`, which stops on two suppliers of a company that would then share a NIT) |
| Status | Draft |
| Enforced by | UC-SUP-003 E2, E3 (TC-SUP-003-04, TC-SUP-003-05, the leading zeros too); UC-SUP-004 E3; database: the check `supplier_nit_ck` (no leading zero since 2026-11-24) and the unique `(tenant_id, nit)` (TC-SUP-003-09); UC-INT-002 (the issuer's NIT normalised; TC-INT-002-02, TC-INT-002-03), UC-INT-003 (the supplier by the normalised NIT, `partners.api.Suppliers.byNits`), increment 10b, built 2026-11-27/28 |
| Related / Conflicts | The NIT check-digit algorithm is pending (see `docs/domain/guatemala.md`). BR-PUR-005 (an order and an invoice are matched by supplier id) |
| Last reviewed | 2026-11-28 (10b built: Enforced by) |

### BR-SUP-008: Supplier defaults and tax regimes
| Field | Value |
|---|---|
| Statement | A new supplier defaults to 30 credit days, GTQ and payment by transfer; its IVA regime is one of GENERAL_12, PEQUENO or EXENTO, its ISR regime one of UTILIDADES, OPCIONAL_SIMPLIFICADO, PEQUENO, EXENTO, NO_RESIDENTE or OTRO, and ISR withholding is automatic only for OPCIONAL_SIMPLIFICADO. |
| Source | Prototype `normalize` L5905; options L5917, L7636; `taxLabel20` L6004 |
| Status | Draft |
| Enforced by | UC-SUP-003 (defaults), E2 |
| Related / Conflicts | BR-TAX-006, BR-TAX-009. Withholding on non-resident payments is not researched. BR-PAY-003 (the credit limit refuses an invoice), BR-PAY-010 (the withholding mode and regime refuse an invoice until withholding is built) |
| Last reviewed | 2026-11-23 |

### BR-SUP-009: A verification clears when what it verified changes
| Field | Value |
|---|---|
| Statement | Changing a supplier's bank details or payment method clears "datos bancarios verificados", and changing its NIT, legal name, ISR regime, ISR withholding mode, "ISR pagado directamente" or IVA regime clears "perfil fiscal verificado", unless the same change marks it again. |
| Source | Approved by the user with the increment 4 proposal, 2026-11-21. The prototype keeps both marks through any change (`saveSupplier` L7616-7628). Tax fields added by the user 2026-11-24 (security review of 6c-2). Legal name added by the user 2026-11-24 (the supplier stays ACTIVO: the name itself is not sensitive) |
| Status | Confirmed (user, 2026-11-21 and 2026-11-24) |
| Enforced by | UC-SUP-004 (main flow; TC-SUP-004-04, TC-SUP-004-14, TC-SUP-004-15) |
| Related / Conflicts | BR-SUP-001 (every field that clears a mark is sensitive but the legal name; switching a mark on is too, and a change that marks it again is switching it back on, so it starts a new round even when only the name changed), BR-SUP-006, BR-PAY-015 (an electronic payment needs the mark, increment 6c-2) |
| Last reviewed | 2026-11-24 |

### BR-SUP-010: A supplier's payables account stands beside its role's, its IVA credit account is the role's
| Field | Value |
|---|---|
| Statement | Refines BR-SUP-006. A supplier's own payables account is the account the system role `SUPPLIERS` names or a posting account with the same parent (in the V41 chart, group 2110101), and its own IVA credit account is only the account the role `VAT_CREDIT` names, never one beside it; neither is named by a system role other than its own, and neither is a bank account's ledger account, active or not. While the role names no account, no supplier account of that kind is allowed (there is nothing to be beside). Checked when the supplier is saved, and again on the account an invoice posts to, since a supplier saved before this rule may name another. |
| Source | Security review of increment 6c-1, 2026-11-23 (finding M1: a supplier's own account replaces the role's account at posting, BR-PAY-012, so without this `supplier.create` and `supplier_invoice.post` together would post the payables or the IVA to any account, past the subledgers, without `journal.post`); user decision 2026-11-23. Narrowed by the user 2026-11-24, security review of 7a, M1: the own IVA credit account is the role's account only, so a supplier saved before with one beside it is refused at the next posting |
| Status | Draft |
| Enforced by | UC-SUP-003 (E4: `REFERENCE_NOT_ALLOWED` on `payablesAccountId` or `vatCreditAccountId`; TC-SUP-003-10), UC-SUP-004 (validates as UC-SUP-003; TC-SUP-003-10), UC-PAY-003 (E16: `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` for an account the posting uses; TC-PAY-003-31, which also covers the bank accounts at save, since `treasury` is reachable only from `purchasing`'s tests, and an IVA credit account beside the role's saved before 2026-11-24); one implementation, `partners.api.SupplierAccounts` over `partners.common.RoleSiblingAccounts`, shared with BR-CLI-012; UC-INT-003 (`SUPPLIER_ACCOUNT_NOT_ALLOWED` keeps a row out of bulk, through `partners.api.SupplierAccounts.allowedAmong`; TC-INT-003-05), increment 10b, built 2026-11-27 |
| Related / Conflicts | BR-SUP-006 (refined), BR-PAY-012 (the posting it guards), BR-TRE-007 (the same stance for a bank account's ledger account), BR-PAY-009 (the same stance for an invoice line's account), BR-COA-007, BR-SUP-001 (the two accounts are sensitive). The ISR withheld account (`isr_withheld_account_id`) is not checked yet: nothing posts to it until withholding is built (BR-PAY-004, BR-PAY-010); it needs the same test, beside the role `ISR_WITHHELD`, when withholding posts to it |
| Last reviewed | 2026-11-28 (10b built: Enforced by) |
