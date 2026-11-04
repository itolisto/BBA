# BR-PUR: Purchasing

### BR-PUR-001: PO final approver by amount
| Field | Value |
|---|---|
| Statement | PO total up to Q5,000: final approver COMPRAS_REV; up to Q25,000: LOG_GER; above Q25,000: ADMIN. |
| Source | Prototype L7285 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001, BR-APR-002 (is the threshold on total with or without IVA? undefined in the prototype) |
| Last reviewed | 2026-11-03 |

### BR-PUR-002: PO status lifecycle
| Field | Value |
|---|---|
| Statement | BORRADOR → PENDIENTE_REVISION → PENDIENTE_AUTORIZACION or APROBADA → FACTURADA_PARCIAL → FACTURADA; any review step may end in RECHAZADA. |
| Source | Prototype L7267, L7709 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PUR-001 |
| Last reviewed | 2026-11-03 |
