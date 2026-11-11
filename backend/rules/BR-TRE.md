# BR-TRE: Treasury

The prototype's bank reconciliation is a static mock-up (fixed 98 % and 94 % match scores, no import, no matching engine), so it yields no business rule. Cash sessions are in `BR-POS.md`.

### BR-TRE-001: Cash-flow classification
| Field | Value |
|---|---|
| Statement | The cash-flow statement uses the direct method on cash movements and classifies a movement as investing when its document type is AF or its origin is ACTIVOS, as financing when the type is AP or CI or the concept matches capital or loan, and as operating otherwise. |
| Source | Prototype `cashFlowRender` L3832-3836 (`VISTAS.flujo` L3900; overrides `renderCashFlow` L2685) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-COA-002: the cash accounts are the legacy 110101-110104, not the V41 cash and bank accounts (111010101, 111020101), and `cashBalance` L2628 uses a different set (1101, 1102) |
| Last reviewed | 2026-11-09 |
