# BR-SUP: Suppliers

### BR-SUP-001: Sensitive changes restart approval
| Field | Value |
|---|---|
| Statement | Changing a supplier's NIT, bank account or credit terms sends it back to the start of the approval flow. |
| Source | Prototype L6239 region |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 |
| Last reviewed | 2026-11-03 |

### BR-SUP-002: No deactivation with open payables
| Field | Value |
|---|---|
| Statement | A supplier with an outstanding payables balance cannot be deactivated. |
| Source | Prototype L6368+ |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-03 |

### BR-SUP-003: Supplier status lifecycle
| Field | Value |
|---|---|
| Statement | PENDIENTE_VALIDACION → PENDIENTE_APROBACION → ACTIVO or RECHAZADO; ACTIVO → BAJA. Codes are `PRV00001`-style sequential. |
| Source | Prototype L5745 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001, BR-NUM-002 |
| Last reviewed | 2026-11-03 |
