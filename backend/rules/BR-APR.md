# BR-APR: Approvals and segregation of duties

### BR-APR-001: Three-step approval plans
| Field | Value |
|---|---|
| Statement | Approvable objects (SUPPLIER, PO, PAY, JOURNAL, SAT, PAYROLL, ASSET, PERIOD) go through capture, then review, then approval. |
| Source | Prototype `PLANS27` L6788 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-002, BR-PUR-001 |
| Last reviewed | 2026-11-03 |

### BR-APR-002: Segregation of duties
| Field | Value |
|---|---|
| Statement | The user who creates an object cannot validate it, and the validator cannot give the final approval. |
| Source | Prototype L6239 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 |
| Last reviewed | 2026-11-03 |

### BR-APR-004: Legacy coarse roles
| Field | Value |
|---|---|
| Statement | Four roles (CAJERO, CONTADOR, GERENTE, AUDITOR) with coarse permissions (pos, ver, crear, contabilizar, anular, cerrar). |
| Source | Prototype L623 |
| Status | Superseded by BR-APR-005 |
| Enforced by | none (not ported) |
| Related / Conflicts | BR-APR-005 (conflict #2, decided 2026-11-04: fine-grained RBAC wins) |
| Last reviewed | 2026-11-04 |

### BR-APR-005: Fine-grained RBAC profiles
| Field | Value |
|---|---|
| Statement | Access is granted through profiles of fine-grained permissions (`supplier.approve`, `po.create`, `journal.post`, `sat.import`, `payment.approve`, `period.close`, ...); profiles in V52: ADMIN (`*`), COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER, AUDITOR. |
| Source | Prototype `PROFILES27` L6768 |
| Status | Confirmed |
| Enforced by | `backend/PERMISSIONS.md` (registry); no use case yet, to be enforced by UC-AUTH (gap until it is written) |
| Related / Conflicts | Supersedes BR-APR-004 (conflict #2, decided by Mauricio 2026-11-04) |
| Last reviewed | 2026-11-04 |
