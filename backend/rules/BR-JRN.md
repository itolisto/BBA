# BR-JRN: Journal entries

Seeded from prototype V52. The winning `crearPartida` is the override at L2848-2854; the original at L718 is dead (the earlier citations pointed to it). Periods have their own file: `BR-PER.md`. Status Draft until confirmed.

### BR-JRN-001: Entry must balance exactly
| Field | Value |
|---|---|
| Statement | The sum of debits equals the sum of credits, to the cent, or the entry is rejected. |
| Source | Prototype `crearPartida` L2852 (overrides L718 L741-743) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-002 |
| Last reviewed | 2026-11-09 |

### BR-JRN-002: Minimum two lines, one side per line
| Field | Value |
|---|---|
| Statement | An entry has at least 2 lines with an amount, and no line carries both a debit and a credit. |
| Source | Prototype `crearPartida` L2851-2852 (overrides L718 L725-737); lines with zero debit and credit are dropped silently before counting |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-001, BR-JRN-007 |
| Last reviewed | 2026-11-09 |

### BR-JRN-003: Posting accounts only
| Field | Value |
|---|---|
| Statement | Lines may only reference posting accounts (role `M`, not grouping accounts `S`). |
| Source | Prototype `crearPartida` L2851 (overrides L718 L726-729); account fields in `astraNomenclaturaOficialV41` L11235 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-001 |
| Last reviewed | 2026-11-09 |

### BR-JRN-004: Open period required
| Field | Value |
|---|---|
| Statement | An entry can only be created or posted in an accounting period whose status is open. |
| Source | Prototype `crearPartida` L2849 (overrides L718); a second posting guard with different texts exists at L5820 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-PER-001. The prototype creates a missing monthly period already open for any year (`ledgerEnsurePeriod` L2838-2842), which defeats the control: decision for the user whether periods must be created in advance |
| Last reviewed | 2026-11-09 |

### BR-JRN-005: Voiding is a reversal
| Field | Value |
|---|---|
| Statement | A posted entry's lines and amounts are never edited or deleted; voiding creates a reversal entry (same date, debits and credits swapped, referencing the original) and marks the original ANULADA with its motive. |
| Source | Prototype `anularPartida` L758-774: only CONTABILIZADA entries can be voided; the reversal has type AJ and concept "ANULACIÓN de N: motivo"; L772 sets estado, motivo and reversaId on the original; the reversal goes through the same guards, so a closed period refuses it (L2848-2849). Law: Código de Comercio art. 373, entries without blanks or erasures (ICNL copy, off-list, PARTIAL) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-004, BR-FIN-001. The prototype writes no audit event when voiding (L758-774); ADR-0010 requires one. The open question about reversing into a closed period is answered by the prototype (refused); to confirm |
| Last reviewed | 2026-11-09 |

### BR-JRN-006: Entry states
| Field | Value |
|---|---|
| Statement | A journal entry is CONTABILIZADA on creation and can later become ANULADA; there is no draft state. |
| Source | Prototype `crearPartida` L2853 (overrides L750) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 lists JOURNAL as approvable (capture, review, approval) but the prototype never enforces it (L2848 has no permission or approval check): decision for the user whether drafts and approval precede posting |
| Last reviewed | 2026-11-09 |

### BR-JRN-007: Amounts are non-negative integer cents
| Field | Value |
|---|---|
| Statement | Debit and credit amounts are non-negative integers in cents. |
| Source | ADR-0005. Prototype gap: `crearPartida` L2851 rejects only both-sides lines; negative or non-integer amounts are flagged later by the ledger audit (L12124) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-JRN-002 |
| Last reviewed | 2026-11-09 |
