# BR-SUP: Suppliers

### BR-SUP-001: Sensitive changes restart approval
| Field | Value |
|---|---|
| Statement | Changing a supplier's NIT, its country or its foreign tax id (a supplier from abroad's, BR-SUP-022), bank details (bank, account type, account number, beneficiary), payment method, credit limit, credit days, ISR regime, ISR withholding mode, "ISR pagado directamente", IVA regime, payables account or IVA credit account, or switching on "datos bancarios verificados" or "perfil fiscal verificado" (switching one off is saved in place), starts a new approval round: the supplier goes to PENDIENTE_VALIDACION, so an ACTIVO supplier leaves ACTIVO until it is approved again, and a change during a round restarts it. An INACTIVO or BLOQUEADO supplier is reactivated first (BR-SUP-005); until then such a change is refused. Any other change is saved in place, except on a RECHAZADO supplier, where every save resubmits it. |
| Source | Prototype sensitive-only logic L6206-6218; it is dead for the live form (L7623-7624 resets on any save). Chosen by the user over BR-SUP-004 on 2026-11-20 (question c-01, conflict #5); the list of fields, the payment method among them, and leaving ACTIVO approved by the user on 2026-11-21 (increment 4 proposal); tax fields and the two accounts added by the user 2026-11-23 (security review of 6c-1, M2: each decides what an invoice posts, BR-PAY-008, BR-PAY-010, BR-PAY-012); verification marks switched on, added by the user 2026-11-24 (security review of 6c-2, M1); the country and the foreign tax id added by the user 2026-12-08 (list T-SUP, decision 1: they identify a supplier from abroad as the NIT identifies a local one; the origin itself never changes, BR-SUP-022) |
| Status | Confirmed (user, 2026-11-20, 2026-11-21, 2026-11-23, 2026-11-24 and 2026-12-08); widened with the supplier's `bank_code` among the bank details (slice 14b-5, BR-PAY-042, the 14-rest list's conflict 3, decided under the standing decision of 2026-12-11; the migration's one-time backfill of the code is exempt), statement not edited |
| Enforced by | UC-SUP-004 (main flow, A2, E6; TC-SUP-004-03, TC-SUP-004-12, TC-SUP-004-13; the country and the foreign tax id since slice T-SUP, TC-SUP-004-16) |
| Related / Conflicts | BR-APR-001, BR-APR-002, BR-SUP-003, BR-SUP-009, BR-SUP-010; supersedes BR-SUP-004 (conflict #5, decided 2026-11-20); BR-PAY-014 (a supplier back in approval is not paid until approved again, increment 6c-2), BR-PAY-020 (a payment is approved only for the payee it was prepared for); UC-APR-001 shows it, read only, on the screen of the approval plans (slice 23a, 2026-12-07) |
| Last reviewed | 2026-12-08 |

### BR-SUP-002: No deactivation with open payables
| Field | Value |
|---|---|
| Statement | A supplier with an outstanding payables balance, or with open purchase orders, cannot be made INACTIVO or BLOQUEADO, and a reason is required to do either. An order is open while it is in BORRADOR, PENDIENTE_REVISION or PENDIENTE_AUTORIZACION, while it is APROBADA with a pending amount above 0, while a revision of it is pending, and while an invoice of it waits for the authorisation of its differences (BR-PAY-021). An invoice of its orders whose differences were rejected (DIFERENCIA_RECHAZADA, BR-PAY-022) posts nothing and owes nothing, yet holds the supplier as a waiting one does, until it is compared again and posts or is discarded (BR-PAY-023); a supplier invoice holds it while it is unposted and not discarded. Open imports join the same refusal with slice 16. Since slice 16c (2026-12-11, Draft) a supplier from abroad with an import file `ABIERTO` or `CIERRE_SOLICITADO` is not stopped either: `SUP_HAS_OPEN_IMPORTS`, asked in the same read as the open orders. |
| Source | Prototype live guard: wrapper `bba19ToggleSupplier` L6388, inner guard L5923, reason and status select L5927 (the earlier cite L6368 is the menu constant). The open orders added by the user 2026-12-08 (round 2, 2.9 a; V231's guard also counts open imports, which come with slice 16). Revised with the user's decision of 2026-12-08: an invoice whose differences were rejected still holds its supplier until it is compared again or discarded |
| Status | Draft |
| Enforced by | UC-SUP-008 (E2: the reason; E5, increment 6c-1: a supplier with a payables balance answers `SUP_HAS_BALANCE`, asked of `partners.api.SupplierHolds`, implemented by `purchasing` from the stored `supplier_balance`, the pattern of `ledger.api.AccountHolds`; TC-PAY-003-25; E6, slice T-SUP: open orders answer `SUP_HAS_OPEN_ORDERS`, asked of `SupplierHolds.openOrders`, implemented by `purchasing`; TC-SUP-008-05; the invoices whose differences were rejected counted with the waiting ones in `params.waitingInvoices` since the user's decision of 2026-12-08, TC-SUP-008-06) |
| Related / Conflicts | BR-PAY-001 (an invoice and a stop of one supplier take the same supplier lock, so they serialise), BR-PAY-003 (the same balance), BR-PAY-018 and BR-PAY-019 (a posted payment lowers the balance, its void raises it back; increment 6c-2), BR-PAY-021, BR-PAY-022 and BR-PAY-023 (the invoices that wait, are rejected, compared again or discarded, slice 12c) |
| Last reviewed | 2026-12-08 (the rejected invoices' hold) |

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
| Statement | A supplier `LOCAL` has a NIT, unique among suppliers, ignoring case, punctuation and leading zeros (stored as digits with an optional final `K`, without leading zeros). A supplier `EXTERIOR` has no NIT and a foreign tax id instead, unique among the company's suppliers of the same country, ignoring case and punctuation (stored upper case, letters and digits only, 1 to 30 characters: spaces, dots, dashes and slashes are removed; any other character refuses it) (BR-SUP-022). |
| Source | Prototype L7616-7620; `normNit` L7965 keeps digits and K. No format or check-digit validation exists in the prototype. Leading zeros ignored, the user 2026-11-24 (the stored NITs normalised by the migration `sup_nit_leading_zeros`, which stops on two suppliers of a company that would then share a NIT). The foreign tax id, unique per country, by the user 2026-12-08 (round 2, 2.7 a, c-38 a); its normalisation is Claude's choice in slice T-SUP, to confirm |
| Status | Draft |
| Enforced by | UC-SUP-003 E2, E3 (TC-SUP-003-04, TC-SUP-003-05, the leading zeros too); UC-SUP-004 E3; database: the check `supplier_nit_ck` (no leading zero since 2026-11-24) and the unique `(tenant_id, nit)` (TC-SUP-003-09); UC-INT-002 (the issuer's NIT normalised; TC-INT-002-02, TC-INT-002-03), UC-INT-003 (the supplier by the normalised NIT, `partners.api.Suppliers.byNits`), increment 10b, built 2026-11-27/28; the foreign tax id: UC-SUP-003 E2 and E3, UC-SUP-004 E3 (`NOT_UNIQUE` on `foreignTaxId`, as on `nit`; TC-SUP-003-11, TC-SUP-003-12), database `supplier_origin_ck` and `supplier_foreign_tax_id_uq` (TC-SUP-003-13), slice T-SUP; UC-INT-012 (an equivalence's NIT, slice 17-rest, designed 2026-12-10) |
| Related / Conflicts | The NIT check-digit algorithm is pending (see `docs/domain/guatemala.md`). BR-PUR-005 (an order and an invoice are matched by supplier id) |
| Last reviewed | 2026-12-08 (slice T-SUP: the foreign tax id) |

### BR-SUP-008: Supplier defaults and tax regimes
| Field | Value |
|---|---|
| Statement | A new supplier defaults to 0 credit days, GTQ and payment by CHEQUE; its ISR and IVA regimes have no default: the person who records it chooses both. Its IVA regime is one of GENERAL_12, PEQUENO, EXENTO or NO_APLICA, NO_APLICA only for a supplier `EXTERIOR` (BR-SUP-022); its ISR regime one of UTILIDADES, OPCIONAL_SIMPLIFICADO, PEQUENO, EXENTO, NO_RESIDENTE or OTRO; and ISR withholding is automatic only for OPCIONAL_SIMPLIFICADO. |
| Source | Prototype `normalize` L5905; options L5917, L7636; `taxLabel20` L6004. Revised by the user 2026-12-08 (round 2, 2.8 b: CHEQUE, 0 days, regimes empty, as V231); NO_APLICA for a supplier from abroad with the origin (2.6 b), provisional for the accountant together with ISR NO_RESIDENTE or OTRO |
| Status | Draft |
| Enforced by | UC-SUP-003 (defaults; E2: `REQUIRED` on the regimes, `NOT_ALLOWED_VALUE` for NO_APLICA on a supplier `LOCAL`; TC-SUP-003-02, TC-SUP-003-11), UC-SUP-004 (E3: NO_APLICA on a supplier `LOCAL`), database `supplier_vat_regime_origin_ck` (TC-SUP-003-13) |
| Related / Conflicts | BR-TAX-006, BR-TAX-009. Withholding on non-resident payments is not researched. BR-PAY-003 (the credit limit refuses an invoice), BR-PAY-010 (the withholding mode and regime refuse an invoice until withholding is built) |
| Last reviewed | 2026-12-08 |

### BR-SUP-009: A verification clears when what it verified changes
| Field | Value |
|---|---|
| Statement | Changing a supplier's bank details or payment method clears "datos bancarios verificados", and changing its NIT, country, foreign tax id, legal name, ISR regime, ISR withholding mode, "ISR pagado directamente" or IVA regime clears "perfil fiscal verificado", unless the same change marks it again. |
| Source | Approved by the user with the increment 4 proposal, 2026-11-21. The prototype keeps both marks through any change (`saveSupplier` L7616-7628). Tax fields added by the user 2026-11-24 (security review of 6c-2). Legal name added by the user 2026-11-24 (the supplier stays ACTIVO: the name itself is not sensitive). The country and the foreign tax id added by the user 2026-12-08 (list T-SUP, decision 1) |
| Status | Confirmed (user, 2026-11-21, 2026-11-24 and 2026-12-08) |
| Enforced by | UC-SUP-004 (main flow; TC-SUP-004-04, TC-SUP-004-14, TC-SUP-004-15, TC-SUP-004-16) |
| Related / Conflicts | BR-SUP-001 (every field that clears a mark is sensitive but the legal name; switching a mark on is too, and a change that marks it again is switching it back on, so it starts a new round even when only the name changed), BR-SUP-006, BR-PAY-015 (an electronic payment needs the mark, increment 6c-2) |
| Last reviewed | 2026-12-08 |

### BR-SUP-010: A supplier's payables account stands beside its role's, its IVA credit account is the role's
| Field | Value |
|---|---|
| Statement | Refines BR-SUP-006. A supplier's own payables account is the account the system role `SUPPLIERS` names or a posting account with the same parent (in the V41 chart, group 2110101), and its own IVA credit account is only the account the role `VAT_CREDIT` names, never one beside it, and, since slice 14a, its own ISR withheld account (`isr_withheld_account_id`) is empty or only the account the role `ISR_WITHHELD` names, never one beside it, so one account is paid to SAT; neither is named by a system role other than its own, and neither is a bank account's ledger account, active or not. While the role names no account, no supplier account of that kind is allowed (there is nothing to be beside). A supplier `EXTERIOR`'s own payables account is only the account the role `SUPPLIERS_FOREIGN` names (BR-SUP-022), and an empty one means that role's account at posting; a supplier `LOCAL` may not name it, since another role names it. Checked when the supplier is saved, and again on the account an invoice posts to, since a supplier saved before this rule may name another. |
| Source | Security review of increment 6c-1, 2026-11-23 (finding M1: a supplier's own account replaces the role's account at posting, BR-PAY-012, so without this `supplier.create` and `supplier_invoice.post` together would post the payables or the IVA to any account, past the subledgers, without `journal.post`); user decision 2026-11-23. Narrowed by the user 2026-11-24, security review of 7a, M1: the own IVA credit account is the role's account only, so a supplier saved before with one beside it is refused at the next posting. The suppliers from abroad and their role by the user 2026-12-08 (round 2, 2.6 b; 211010105 provisional, the accountant to confirm). The ISR withheld account by slice 14a (the list approved by the user 2026-12-07, decision 7, recommended: as the IVA credit account) |
| Status | Draft |
| Enforced by | UC-SUP-003 (E4: `REFERENCE_NOT_ALLOWED` on `payablesAccountId` or `vatCreditAccountId`; TC-SUP-003-10), UC-SUP-004 (validates as UC-SUP-003; TC-SUP-003-10), UC-PAY-003 (E16: `PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED` for an account the posting uses; TC-PAY-003-31, which also covers the bank accounts at save, since `treasury` is reachable only from `purchasing`'s tests, and an IVA credit account beside the role's saved before 2026-11-24); one implementation, `partners.api.SupplierAccounts` over `partners.common.RoleSiblingAccounts`, shared with BR-CLI-012 (since slice T-SUP the payables account by the supplier's origin, `SupplierAccount.PAYABLES_FOREIGN`; TC-SUP-003-14); UC-INT-003 (`SUPPLIER_ACCOUNT_NOT_ALLOWED` keeps a row out of bulk, through `partners.api.SupplierAccounts.allowedAmong`; TC-INT-003-05), increment 10b, built 2026-11-27 |
| Related / Conflicts | BR-SUP-006 (refined), BR-PAY-012 (the posting it guards), BR-TRE-007 (the same stance for a bank account's ledger account), BR-PAY-009 (the same stance for an invoice line's account), BR-COA-007, BR-SUP-001 (the two accounts are sensitive). The ISR withheld account (`isr_withheld_account_id`) is checked since slice 14a (UC-SUP-003, UC-SUP-004, `REFERENCE_NOT_ALLOWED`): the payment's withholding credits the role's account, never the supplier's own (BR-PAY-018) |
| Last reviewed | 2026-12-10 (slice 14a stage 1: the ISR withheld account); 2026-12-08 (slice T-SUP: the suppliers from abroad) |

### BR-SUP-020: A supplier's documents
| Field | Value |
|---|---|
| Statement | A supplier keeps files on its page: each a PDF, JPEG, PNG or WebP file of at most 10 MB, with a free name of 1 to 100 characters, at most 30 live documents per supplier. A document is attached by a holder of `supplier.update` and removed only by a holder of both `supplier.update` and `supplier.block`, with a reason of 1 to 500 characters; a removed document's row stays (name, type, size, who removed it, when and why) and its file is released. Every attach and every removal is audited. A document neither sets nor clears the qualification and verification marks (BR-SUP-006, BR-SUP-009). |
| Source | V231's tab "Documentos" of the supplier's workspace `#bp137` (prototype inventory of slice T-SUP); the user 2026-12-08 (round 2, N-14 a: PDF and images up to 10 MB, not V231's office files and 25 MB) |
| Status | Draft |
| Enforced by | UC-SUP-020 (the list), UC-SUP-021 (E3: the type and the size declared), UC-SUP-022 (E3: the type read back; E4: the limit of 30, `SUP_DOCUMENT_LIMIT`), UC-SUP-023 (E1: both permissions; E3: `SUP_DOCUMENT_STATUS_INVALID`), UC-SUP-027 and UC-SUP-028 (a third party's proof under the same policy); ADR-0019 as amended 2026-12-08 (the PDF signature) |
| Related / Conflicts | BR-SUP-006, BR-SUP-009 (untouched by a document), BR-SUP-021 (a third party's proof follows the same policy), BR-INV-019 (the item photo's policy, the same store) |
| Last reviewed | 2026-12-08 |

### BR-SUP-021: Authorised third parties
| Field | Value |
|---|---|
| Statement | A supplier may name third parties authorised to collect its cheques. A third party is requested by a holder of `supplier.create` with a name (1 to 200 characters), a DPI of 13 digits unique among the company's third parties that are not RECHAZADO, an optional phone and email, the responsible supplier, and a proof under BR-SUP-020's policy; it is numbered `TE-YYYY-NNNNNN` (BR-NUM-002). It is approved or rejected (with a reason) in one step by another person holding `supplier.approve`, never its requester (BR-APR-002); approval needs the proof attached and the supplier ACTIVO. Its data never changes after the request: a correction is a new request. An ACTIVO third party is inactivated, for good, by a holder of `supplier.block` with a reason. A third party carries no bank details: it can only be named on a CHEQUE payment (slice 14b). |
| Source | V231's workspace `#te141` "Terceros autorizados" (prototype inventory of slice T-SUP); the user 2026-12-08 (round 2, N-8/R-22 b: third parties in, with our controls: cheque only, the master approved by another person, the payment keeps its approval and its fingerprint gains the party). **A real case is still to be confirmed with the client** (ASTRA: an agent or a relative collecting a cheque for a supplier); without one, this rule and 14b's payment side are dropped |
| Status | Draft |
| Enforced by | UC-SUP-024 and UC-SUP-025 (the statuses read), UC-SUP-026 (E2; E3: `SUP_THIRD_PARTY_DPI_DUPLICATE`), UC-SUP-027 and UC-SUP-028 (the proof, by its requester, while pending), UC-SUP-029 (E3: `APR_SEGREGATION_OF_DUTIES`; E4: `SUP_THIRD_PARTY_PROOF_MISSING`; E5: the supplier not ACTIVO), UC-SUP-030, UC-SUP-031; database `authorised_third_party_guard` and `authorised_third_party_dpi_uq` (TC-SUP-029-06) |
| Related / Conflicts | BR-APR-001 (the subject `THIRD_PARTY`, one step; ADR-0017 amendment 9, Proposed), BR-APR-002, BR-NUM-002 (`TE`), BR-SUP-020 (the proof's policy), BR-PAY-020 (the payee fingerprint gains the party with slice 14b) |
| Last reviewed | 2026-12-08 |

### BR-SUP-022: A supplier's origin and country
| Field | Value |
|---|---|
| Statement | A supplier is `LOCAL` or `EXTERIOR`, chosen when it is requested and never changed. A supplier `LOCAL` is in Guatemala (country `GT`) and has a NIT (BR-SUP-007). A supplier `EXTERIOR` has a country other than `GT` (ISO 3166 alpha-2) and a foreign tax id instead of a NIT (BR-SUP-007); its payables are the role `SUPPLIERS_FOREIGN`'s (BR-SUP-010), and its IVA regime may be `NO_APLICA` (BR-SUP-008). An invoice of a supplier `EXTERIOR` is refused until slice 16 brings dollars, the foreign document and the purchases book's treatment. |
| Source | V231's local and foreign supplier (`PL-`, `PE-`, the pre-fill of 211010105; prototype inventory of slice T-SUP); the user 2026-12-08 (round 2, 2.6 b: an attribute and a system role, not V231's codes; list T-SUP, decision 2: the invoices refused until 16) |
| Status | Draft |
| Enforced by | UC-SUP-003 (E2: the origin, the country and the identifiers together), UC-SUP-004 (E3: `UNKNOWN_FIELD` on `origin`, as on `code` and `status`), UC-SUP-001 (the filter `origin`), UC-SUP-002 (the origin and country shown); database `supplier_origin_ck`, `supplier_country_ck` and the frozen origin in `supplier_guard` (TC-SUP-003-13); UC-PAY-003 (E21: `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`; TC-PAY-003-46) |
| Related / Conflicts | BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-COA-007 (`SUPPLIERS_FOREIGN`), BR-PAY-012 (the payables account by origin) |
| Last reviewed | 2026-12-08 |

### BR-SUP-023: The employee record
| Field | Value |
|---|---|
| Statement | An employee of the company, a payee distinct from the suppliers and customers, is recorded once in the employee record with a name (1 to 200 characters, one line), the CUI of its DPI (13 digits, unique among the company's employees), an optional NIT (BR-SUP-007's format; not unique) and an optional company user who is that employee (one employee per user); it is numbered `EMP-YYYY-NNNNNN` (BR-NUM-002) and starts `ACTIVO`. Its bank details are the bank's name, the account's type (`MONETARIA` or `AHORRO`) and its number, all three or none; whoever last set or changed them is recorded, and any change of them, or of the company user linked to the employee (a link, an unlink or a relink, added 2026-12-11), clears their verification. The details are verified by a holder of `employee.verify` who is neither whoever last set them (BR-APR-002) nor the company user linked to the employee, even when another person set them (added 2026-12-11), only while the employee is `ACTIVO` and has details; a verification is never undone except by a change of the details. The account number is read whole only by a holder of `employee.update` or `employee.verify`; a reader with `employee.read` alone reads it masked to `****` and its last four characters, as the audit log keeps it (added 2026-12-11; the modules below payroll read it whole through `partners.api.Employees`). A holder of `employee.block` makes it `INACTIVO` or `ACTIVO` again, with a reason each time. An employee is never deleted. Real employees enter only through the company's own screens: seeds and tests use invented ones. |
| Source | 14-rest list (2026-12-10, build stage 4, gap G-15) on the user's answers c-31 a and c-79 b (employees paid as payees, their bank details verified), R-3 a (the type EMP, 2026-12-08) and R-7 (employees), taken under the user's standing decision of 2026-12-11 (`20-21-v231.md`, "Prerequisite": exactly the fields payroll reads, `partners.api.Employees`); the masked account number for a reader alone and the bar on the linked user, the two points of the stage's report, decided under the same standing decision (2026-12-11). V231 has no employee master that stores or verifies bank details (its payroll roster is fixed demo data and its "Nuevo empleado" saves nothing; prototype inventory of slice 14b-4): the verification follows BR-SUP-001's stance on a supplier's bank details |
| Status | Draft |
| Enforced by | UC-SUP-010, UC-SUP-011 (read; the account number masked for a reader alone, TC-SUP-011-03), UC-SUP-012 (E2 the fields and the bank details together; E3 `NOT_UNIQUE` on `cui` or `userId`), UC-SUP-013 (A2 a change of the details clears the verification and records its author; A3 a change of the linked user clears it, TC-SUP-013-04, TC-SUP-013-05), UC-SUP-014 (E2 `SUP_EMPLOYEE_STATUS_INVALID`, E3 `SUP_EMPLOYEE_BANK_MISSING`, E4 `SUP_EMPLOYEE_BANK_ALREADY_VERIFIED`, E5 `SUP_EMPLOYEE_BANK_SELF_VERIFY`, `params.reason` `setBy` or `self`; TC-SUP-014-02, TC-SUP-014-06), UC-SUP-015 (E3 `SUP_EMPLOYEE_STATUS_INVALID`); database `employee_guard`, `employee_verified_ck`, `employee_bank_complete_ck`, `employee_cui_uq` and `employee_user_uq` (`V20261211120000__sup_employee`; the linked user's bar since `V20261211120200__sup_employee_linked_verify`, the link's change clearing the verification since `V20261211120300__sup_employee_link_clears_verification`; TC-SUP-014-04); `partners.api.Employees` (payroll, slice 20; a payment to an employee, 14c-2); UC-PRL-026 (E4: only the employees paid by transfer) (T-PRL P1, designed 2026-12-14, not built) |
| Related / Conflicts | BR-APR-002 (the verifier is not whoever last set the details), BR-SUP-001 (a supplier's bank details restart its approval; an employee's clear their verification), BR-SUP-007 (the NIT's format), BR-NUM-002 (`EMP`; conflict #18, decided under the user's standing decision of 2026-12-11), BR-JRN-017 and BR-COA-008 (an employee as a manual entry's partner); BR-CLI-013 (the customer segment `EMPLEADO` and its `employeeCode` are a customer's, not this record) |
| Last reviewed | 2026-12-11 |
