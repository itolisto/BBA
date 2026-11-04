# BR-NUM: Document numbering

### BR-NUM-001: Journal entry numbers
| Field | Value |
|---|---|
| Statement | Entries are numbered `TIPO-YYYY-NNNNNN` (type, fiscal year, six-digit sequence). Types include DI, VE, CO, PM, IN, EG, NCV, NDV, NCC, NDC, AJ, AP, CI, ENI. |
| Source | Prototype `crearPartida` L718, document types L8399 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-NUM-002; sequence scope is per tenant and year (ADR-0004, one company per tenant) |
| Last reviewed | 2026-11-03 |

### BR-NUM-002: Other document sequences
| Field | Value |
|---|---|
| Statement | Non-journal documents take sequential numbers from a per-type counter with prefixes VTA, REC, CMP, GAS, PAG, CAJ; masters use `PRV00001`-style codes. |
| Source | Prototype `correlativo()` |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-NUM-001 |
| Last reviewed | 2026-11-03 |
