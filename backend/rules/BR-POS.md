# BR-POS: Point of sale and cash sessions

The prototype has two cash engines: the older session engine (`abrirCaja` and `cerrarCaja`, L1191-1228, screen L1976) and the POS v38 engine (`summary38` L10797, `cashOpen38` L10990, `closeCash38` L10994). Their defaults and formulas differ; the new system implements one.

### BR-POS-001: Cash session
| Field | Value |
|---|---|
| Statement | Only one cash session is open at a time; the expected cash is the opening float plus cash sales (CONTADO, EFECTIVO) plus inflows minus outflows; at close the counted cash minus the expected cash is recorded, and any non-zero difference is logged CRITICO, with no tolerance. |
| Source | Prototype `abrirCaja` L1191-1200, `estadoCaja` L1202-1216, `cerrarCaja` L1218-1228 (faltante if negative, sobrante if positive); v38 version in the three functions named above |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-NUM-002 (CAJ), BR-AUD-002. Opening float default is Q500.00 in one engine and Q0.00 in the other, and only v38 subtracts declared deposits from the expected cash: decision for the user |
| Last reviewed | 2026-11-09 |

### BR-POS-002: Declared deposits
| Field | Value |
|---|---|
| Statement | A declared cash deposit must be above zero and not exceed the expected cash, needs a deposit-slip reference, and stays PENDIENTE_CONCILIACION until reconciled. |
| Source | Prototype `deposit38` L10993 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-POS-001. No bank entry is posted for the deposit |
| Last reviewed | 2026-11-09 |

### BR-POS-003: POS payment methods
| Field | Value |
|---|---|
| Statement | A POS sale is paid by EFECTIVO, TARJETA or TRANSFERENCIA; a cash sale needs received cash at least equal to the total, and card sales are posted to a card receivable account. |
| Source | Prototype POS38 buttons L10878-10879, checks L10952-10963, posting L10969-10973 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | The POS38 posting does not read the cash session (L10969 versus L1192) and applies no final-consumer check (BR-TAX-004): the new system must enforce both |
| Last reviewed | 2026-11-09 |
