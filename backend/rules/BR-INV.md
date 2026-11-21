# BR-INV: Inventory

Quantities are integer thousandths and money is integer cents (ADR-0005).

### BR-INV-001: Average-cost valuation
| Field | Value |
|---|---|
| Statement | Inventory is valued at moving weighted-average cost: an outflow takes round(value × quantity / stock quantity) and an outflow of all the stock takes the remaining value. |
| Source | Prototype `moverInventario` L864-868; label "costo promedio" L1862 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | Which valuation methods the tax law accepts is not researched: pending. Unit-cost displays round differently (L839-842, L875, L2898) |
| Last reviewed | 2026-11-09 |

### BR-INV-002: No negative stock
| Field | Value |
|---|---|
| Statement | An outflow larger than the stock of that product at that branch is rejected. |
| Source | Prototype `moverInventario` L861-863 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-INV-003: Services do not move stock
| Field | Value |
|---|---|
| Statement | A product of type SERVICIO never moves stock and has zero inventory value. |
| Source | Prototype `moverInventario` L846-848 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-INV-004: Low-stock flag
| Field | Value |
|---|---|
| Statement | A product is flagged low at a branch when its minimum is above zero and its quantity at that branch is at or below the minimum; a minimum of zero is never flagged. The flag is per branch, never on the total of all branches. |
| Source | Prototype: per branch on Productos (L1801-1802), across all branches on Existencias and alerts (`inventarioGlobal` L1312, `alertasStock` L1296-1302). Scope decided by the user 2026-11-21 (c-09 a: per branch, stock is held per branch) |
| Status | Draft (decided 2026-11-21; Confirmed when its use case is built) |
| Enforced by | none yet |
| Related / Conflicts | The prototype's total-of-branches flag on Existencias and alerts is not ported |
| Last reviewed | 2026-11-21 |

### BR-INV-005: Stock transfers
| Field | Value |
|---|---|
| Statement | A stock transfer needs different origin and destination, starts PENDIENTE, and is authorised by a person other than its requester (BR-APR-002); on authorisation it moves the stock out of the origin and into the destination at the origin's average cost, in one transaction, becoming COMPLETADO. |
| Source | Prototype `transferAdd` L2700, `transferApprove` L2701 (single definitions); number TRA-000001. Authorisation by another person decided by the user 2026-11-21 (c-08 a), through the approval engine (ADR-0017) |
| Status | Draft (decided 2026-11-21; Confirmed when its use case is built) |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 (TRANSFER becomes an approvable object), BR-APR-002 (the prototype let the requester authorise: not ported). The prototype's non-atomic move (a failed inflow left the outflow) is not ported |
| Last reviewed | 2026-11-21 |

### BR-INV-006: Volume price tiers
| Field | Value |
|---|---|
| Statement | The unit price comes from the volume tier whose "desde" quantity the sale reaches, and a branch price table replaces the product table when it exists. |
| Source | Prototype `precioAplicable` L902-909 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-INV-007: Customer returns
| Field | Value |
|---|---|
| Statement | A customer return restores stock at the cost of the original sale line. |
| Source | Prototype annulment path L3082 (`DEVOLUCION_CLIENTE`) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-002 |
| Last reviewed | 2026-11-09 |

### BR-INV-008: Inventory book
| Field | Value |
|---|---|
| Statement | The inventory book shows, for a cut date, the last balance of each product and branch that has a non-zero quantity or value. |
| Source | Prototype `ledgerRenderInventoryBook` L2898 (`ledgerInventoryBook` L2897). Law: Código de Comercio art. 368 lists Inventarios among the mandatory books (ICNL copy, off-list, PARTIAL) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-REP-001 |
| Last reviewed | 2026-11-09 |
