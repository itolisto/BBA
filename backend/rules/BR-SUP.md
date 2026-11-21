# BR-SUP: Suppliers

### BR-SUP-001: Sensitive changes restart approval
| Field | Value |
|---|---|
| Statement | Changing a supplier's NIT, bank account or credit terms sends it back to the start of the approval flow. |
| Source | Prototype sensitive-only logic L6206-6218; it is dead for the live form (L7623-7624 resets on any save). Chosen by the user over BR-SUP-004 on 2026-11-20 (question c-01, conflict #5) |
| Status | Draft (decided by the user 2026-11-20; Confirmed once UC-SUP enforces it, increment 4) |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001; supersedes BR-SUP-004 (conflict #5, decided 2026-11-20) |
| Last reviewed | 2026-11-20 |

### BR-SUP-002: No deactivation with open payables
| Field | Value |
|---|---|
| Statement | A supplier with an outstanding payables balance cannot be made INACTIVO or BLOQUEADO, and a reason is required to do either. |
| Source | Prototype live guard: wrapper `bba19ToggleSupplier` L6388, inner guard L5923, reason and status select L5927 (the earlier cite L6368 is the menu constant) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-SUP-003: Supplier status lifecycle
| Field | Value |
|---|---|
| Statement | PENDIENTE_VALIDACION → PENDIENTE_APROBACION → ACTIVO or RECHAZADO; an ACTIVO supplier can become INACTIVO or BLOQUEADO. Codes are `PRV00001`-style sequential. |
| Source | Prototype statuses `statusBadge` L7645, filter L6263; transitions `bba21Validate` L6828, `bba21Approve` L6829, `reject27` L6830-6832. The earlier statement ACTIVO → BAJA is wrong: BAJA exists only for fixed assets |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001, BR-NUM-002, BR-SUP-005 |
| Last reviewed | 2026-11-09 |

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
| Status | Draft (decided by the user 2026-11-20; Confirmed once UC-SUP enforces it, increment 4) |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001, BR-SUP-001, BR-SUP-003 |
| Last reviewed | 2026-11-20 |

### BR-SUP-006: Qualification before validation
| Field | Value |
|---|---|
| Statement | A supplier can be validated only when it has a NIT, fiscal verification, legal documents, due diligence, a conflict-of-interest declaration and its debit, payables and IVA accounts, plus bank verification when the payment method is TRANSFERENCIA, ACH or ELECTRONICO. |
| Source | Prototype `qualify27` L6825 (overrides `qualify` L6193) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-002. Whether due diligence has an anti-money-laundering basis is not researched |
| Last reviewed | 2026-11-09 |

### BR-SUP-007: NIT required and unique
| Field | Value |
|---|---|
| Statement | A supplier's NIT is required and unique among suppliers, ignoring case and punctuation. |
| Source | Prototype L7616-7620; `normNit` L7965 keeps digits and K. No format or check-digit validation exists in the prototype |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | The NIT check-digit algorithm is pending (see `docs/domain/guatemala.md`) |
| Last reviewed | 2026-11-09 |

### BR-SUP-008: Supplier defaults and tax regimes
| Field | Value |
|---|---|
| Statement | A new supplier defaults to 30 credit days, GTQ and payment by transfer; its IVA regime is one of GENERAL_12, PEQUENO or EXENTO, its ISR regime one of UTILIDADES, OPCIONAL_SIMPLIFICADO, PEQUENO, EXENTO, NO_RESIDENTE or OTRO, and ISR withholding is automatic only for OPCIONAL_SIMPLIFICADO. |
| Source | Prototype `normalize` L5905; options L5917, L7636; `taxLabel20` L6004 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-006, BR-TAX-009. Withholding on non-resident payments is not researched |
| Last reviewed | 2026-11-09 |
