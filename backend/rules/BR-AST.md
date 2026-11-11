# BR-AST: Fixed assets

The live asset list is the nine-class one in `controlInit` (L2988-2997); the seven-class list in `seedAssets` (L3645-3648) is dead in the official build. The live Activos screen offers only the asset book, so creation and monthly depreciation are unreachable from the menu (inferred).

### BR-AST-001: Asset classes and rates
| Field | Value |
|---|---|
| Statement | An asset belongs to a class that sets its annual depreciation rate: LAND 0 %, BUILD 5 %, PLANT 15 %, FURN 20 %, MACH 20 %, VEH 20 %, COMP 33.33 %, TOOLS 25 %, OTHER 10 %. |
| Source | Prototype `controlInit` L2988-2997 (live; re-run at boot L3145; class names re-read 2026-11-09); the note at L3845 says the rates must be validated with fiscal policy. Life in months (LAND 0, BUILD 240, PLANT 80, FURN 60, MACH 60, VEH 60, COMP 36, TOOLS 48, OTHER 120) is stored but unused in the calculation |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-013 (statutory maximums; each prototype class matches a law class and rate). The class accounts are legacy codes 1201-1216 (BR-COA-002). An invoice-created asset with no matching class falls back to the first class, LAND, at 0 % and is never depreciated |
| Last reviewed | 2026-11-09 |

### BR-AST-002: Monthly straight-line depreciation
| Field | Value |
|---|---|
| Statement | Monthly depreciation is round(original cost × annual rate / 12) per asset, without pro-rating, capped at the remaining value, and an asset is skipped when it is BAJA, has rate 0, was acquired after the month end, or was already depreciated that month. |
| Source | Prototype `controlRunDepreciation` L3135 (sole definition), `controlProjectedDep` L3128 (counts months differently) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-013, BR-JRN-004. The entry debits 6117 and credits 1290, legacy codes absent from V41 (BR-COA-002). A rate typed by the user defaults to 0, which silently disables depreciation. The prototype has no capitalisation threshold, residual value or disposal posting: questions for the accountant |
| Last reviewed | 2026-11-09 |

### BR-AST-003: Capitalised value from an invoice
| Field | Value |
|---|---|
| Statement | An asset created from a supplier invoice is capitalised at the invoice line base, net of IVA when the IVA credit applies and at the gross when it does not. |
| Source | Prototype `splitTax20` L6005, `postInvoice20` asset branch L6063 |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-TAX-016, BR-PAY-008 |
| Last reviewed | 2026-11-09 |

### BR-AST-004: Manual asset data
| Field | Value |
|---|---|
| Statement | A manually created asset requires a unique code, a description, an invoice and a capitalised cost above zero. |
| Source | Prototype `assetAdd` L3366 (overrides L2715 and L3132) |
| Status | Draft |
| Enforced by | none yet |
| Related / Conflicts | BR-APR-001 lists ASSET as approvable, but the prototype creates it ACTIVO with no approval |
| Last reviewed | 2026-11-09 |
