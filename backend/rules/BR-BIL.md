# BR-BIL: Batch billing

### BR-BIL-001: Billable hours
| Field | Value |
|---|---|
| Statement | Billable hours are the lesser of the client's contract target and the verified hours, and the amount is round(billable hours times the client's hourly rate). |
| Source | Prototype `btClientStats` L4655 (exported L4724). Contract targets (360 hours a month, 180 a half-month) and rates are demo client data |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-BIL-002: IVA on a batch invoice
| Field | Value |
|---|---|
| Statement | A batch invoice adds IVA of 12 % on top of the base, and zero for an exempt client. |
| Source | Prototype `recalc49` L8549, preview L8559 |
| Status | Superseded by BR-SAL-005 (conflict #4, decided by the user 2026-12-02: a-03 a, contract rates include IVA, and a-04 a, IVA per line) |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-005 (conflict #4, decided 2026-12-02: contract rates include IVA, so a batch invoice backs IVA out of its total as a sale does). BR-TAX-001 |
| Last reviewed | 2026-12-02 (answered on the Decisiones page, review 4i: Status); 2026-11-09 |

### BR-BIL-003: Invoice date of a batch
| Field | Value |
|---|---|
| Statement | The invoice date of a first-half batch is the 15th; for the second half or the whole month it is the last day of the month. |
| Source | Prototype `invoiceDate49` L8545 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | none |
| Last reviewed | 2026-11-09 |

### BR-BIL-004: Batch statuses and emission guards
| Field | Value |
|---|---|
| Statement | A batch draft goes BORRADOR → REVISADA → EMITIDA, and emission needs an ACTIVO client with credit, a REVISADA draft, a total within the available credit and an open period. |
| Source | Prototype L8550, L8558, L8560 (`available49` L8555); an emitted invoice is a credit sale with number VTA and lot FM-YYYYMM-half |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-SAL-004, BR-APR-002: the review step has no creator check (L8558) and is not ported as such |
| Last reviewed | 2026-11-09 |
