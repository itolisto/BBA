# BR-CLI: Customers

### BR-CLI-001: Customer approval flow
| Field | Value |
|---|---|
| Statement | A new customer goes PENDIENTE_VALIDACION → PENDIENTE_APROBACION → ACTIVO; the reviewer cannot be the creator, and the approver cannot be the creator or the reviewer. |
| Source | Prototype `bba29ReviewClient` L6997, `bba29ApproveClient` L6998 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 (CUSTOMER is not in its object list), BR-APR-002 |
| Last reviewed | 2026-11-09 |

### BR-CLI-002: NIT and consumer-final customer
| Field | Value |
|---|---|
| Statement | A customer's NIT is required, "CF" is the final-consumer placeholder, and the seeded final-consumer customer has no credit. |
| Source | Prototype `ensureClientDefaults29` L6964, `qualify29` L6974 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-004, BR-SUP-007 |
| Last reviewed | 2026-11-09 |

### BR-CLI-003: Credit terms
| Field | Value |
|---|---|
| Statement | Enabling credit for a customer requires a credit limit above zero and credit days above zero. |
| Source | Prototype `qualify29` L6974 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-004 |
| Last reviewed | 2026-11-09 |

### BR-CLI-004: Sensitive changes restart validation
| Field | Value |
|---|---|
| Statement | Changing an ACTIVO customer's NIT, credit terms, IVA exemption, accounts, branch or cost centres sends it back to validation. |
| Source | Prototype `sensitive29` L6975, used at L6993 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SUP-001 and BR-SUP-004 take different approaches for suppliers |
| Last reviewed | 2026-11-09 |

### BR-CLI-005: Customer balance
| Field | Value |
|---|---|
| Statement | A customer's balance is the sum of the open balances of its EMITIDA credit sales. |
| Source | Prototype `saldoCliente` L1043-1046, `bal29` L6971 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-004 |
| Last reviewed | 2026-11-09 |

### BR-CLI-006: Receivables aging
| Field | Value |
|---|---|
| Statement | Receivables are aged from the invoice date plus a fixed 30 days, in buckets current, 1-30, 31-60, 61-90 and over 90, regardless of the customer's credit days. |
| Source | Prototype `VISTAS.cartera` L1933-1948 (single definition) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-004 (conflict #7): a credit sale's due date is the sale date plus the customer's credit days. BR-PAY-007 uses the supplier's days |
| Last reviewed | 2026-11-09 |
