# BR-JRN: Journal entries and periods

All rules seeded from prototype V52 (`crearPartida`, L718). Status Draft until confirmed.

### BR-JRN-001: Entry must balance exactly
| Field | Value |
|---|---|
| Statement | The sum of debits equals the sum of credits, to the cent, or the entry is rejected. |
| Source | Prototype `crearPartida` L718 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-002 |
| Last reviewed | 2026-11-03 |

### BR-JRN-002: Minimum two lines, one side per line
| Field | Value |
|---|---|
| Statement | An entry has at least 2 lines, and no line carries both a debit and a credit. |
| Source | Prototype `crearPartida` L718 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-001 |
| Last reviewed | 2026-11-03 |

### BR-JRN-003: Posting accounts only
| Field | Value |
|---|---|
| Statement | Lines may only reference posting accounts (role `M`, not grouping accounts `S`). |
| Source | Prototype `crearPartida` L718; account fields in `astraNomenclaturaOficialV41` |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-001 |
| Last reviewed | 2026-11-03 |

### BR-JRN-004: Open period required
| Field | Value |
|---|---|
| Statement | An entry can only be created or posted in an accounting period whose status is open. |
| Source | Prototype `crearPartida` L718 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-03 |

### BR-JRN-005: Voiding is a reversal
| Field | Value |
|---|---|
| Statement | A posted entry is never deleted or edited; voiding it creates a reversal entry that references the original (`reversaDe`). |
| Source | Prototype `crearPartida` L718 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-004 (reversal into a closed period: undefined in the prototype, to decide) |
| Last reviewed | 2026-11-03 |
