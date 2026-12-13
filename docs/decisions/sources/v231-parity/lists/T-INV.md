# T-INV use-case list: stock adjustments (17 merged with N-1) and the item import 12g (N-2) (draft for approval, 2026-12-08)

T-INV (module `inventory`) delivers two slices from round 6 (`v231-parity/answers-2026-12-08.md:95-100`).

**17-adj: one "Ajuste de inventario" (N-1 accepted).**
- It merges V136 plan row 17's shrinkage and internal consumption (c-105 b, c-24 c) with V231's six reasons.
- Another person approves it through the engine, with a new subject STOCK_ADJUSTMENT.
- Stock moves on the approval's date.
- Number `AJI-YYYY-NNNNNN`. Entry type AJ, origin INVENTORY, document STOCK_ADJUSTMENT.
- A branch and an optional cost centre. Physical counts are out.
- The difference goes to 612010160 through a new role (R-11 a, c-53 a), **provisional**.

**12g: the item import (N-2 accepted).**
- The browser sends chunks of at most 499 rows.
- The ready and review rows are imported. The 67 blocked rows are skipped.
- Never the synthetic cost or the source price.
- Family and subfamily codes are proposed by Claude and confirmed by the client. Create only.
- "For sale" starts off (6-D b).
- **The user decided (2026-12-08, confirmed again)** that the demo may be seeded with the real catalogue's item rows, without costs or
  stock. The seed is designed below. **It waits for the orchestrator's revision of root `CLAUDE.md`** («never copy … a catalogue row»).
  Associates' names and SAP codes stay banned everywhere.

**N-20 (gift certificates and vouchers) is HELD for the user's review.** They stay out of 12g's import and seed (see the section below).
Rest of 17 (purchase reports c-39, SAT XML/XLSX and the item map, IDP a-66, replenishment c-106) is not in this list.

**Provisional, to confirm:**
- 612010160 «Ajuste de inventario de mermas y regalías (provisional)» under 6120101 (BR-COA-006), named by role `INVENTORY_ADJUSTMENT`.
- The meaning of «regalía» and «cambio» (accountant, R-11).
- The class accounts the import relies on (a-42, and R-21 for SO's sales account per branch, T-PRICE).

**Ids (T7's 17 range, now T-INV's; T-PRICE leaves 030..039 untouched, `T-PRICE.md:295`):**
- Taken: UC-INV-030..036 and BR-INV-030..033.
- Spare: UC-INV-037..039 and BR-INV-034..039.

**Facts checked by a counts-only script over V231 L6 (no row printed or copied):**
- 2,641 rows. 2,574 are importable: APTO PROPUESTO 2,327 and REVISAR 247.
- All 2,574 importable rows are PRODUCTO: AB 1,060, SO 1,471, RE 43.
- They span 26 class–family pairs and 124 subfamilies. Family names are at most 27 characters, subfamily names at most 39.
- Every importable code fits `product_code_ck`. Every barcode fits `product_barcode_ck`, and none repeats.
- No name exceeds 200 characters, is untrimmed or holds a control character.
- 19 importable rows have a blank unit. 4 distinct unit values.
- 247 review notes, each at most 56 characters.
- No code or barcode collides with the strings of `db/seeds/090_demo_inventory.sql`.
- The 15 kindless rows and the 17 services are all among the 67 blocked rows.

## Entities (owner `inventory`)
- **`stock_adjustment`:**
  - the document: `number`, `branch_id`, optional `cost_centre_id`, `reason`, `request_date`, `notes` (0 to 500);
  - the reason's extras:
    - `supplier_id`, required for REGALIA_PROVEEDOR and CAMBIO_PROVEEDOR;
    - `count_reference` (1 to 60), required for SOBRANTE_CONTEO and FALTANTE_CONTEO;
    - `consumption_account_id`, required for CONSUMO_INTERNO only;
  - the state: `status` (`PENDIENTE`, `APLICADO`, `RECHAZADO`), `current_round_id`, `applied_on` (the approval's business date),
    `entry_id`, `rejection_reason`, and the standard columns.
  - The guard ties the status to the round, as the stock transfer does.
  - `reason` takes one of: `REGALIA_PROVEEDOR` (in), `SOBRANTE_CONTEO` (in), `PRODUCTO_VENCIDO` (out), `PRODUCTO_DANADO` (out),
    `FALTANTE_CONTEO` (out), `CAMBIO_PROVEEDOR` (both), `CONSUMO_INTERNO` (out).
- **`stock_adjustment_line`:**
  - `product_id`, `direction` (`ENTRADA`, `SALIDA`, by the reason), `quantity` (thousandths, above 0);
  - `value` (cents): for ENTRADA typed at request or set at approval; for SALIDA set at approval at the average (BR-INV-001).
  - 1 to 100 lines. Write-once after approval.
- **`stock_movement`:** kinds `AJUSTE_ENTRADA` and `AJUSTE_SALIDA` with document type `STOCK_ADJUSTMENT`. This is a whole-constraint
  migration after 12f's `V20261208100100__inv_stock_opening.sql:168-191`, regenerated at rebase; 16 adds `IMPORTACION` after it.
- **`product`:** new column `review_note` (null or 1 to 500), written by the import and cleared by UC-INV-005.
- **`ledger`:**
  - role `INVENTORY_ADJUSTMENT` (whole-constraint migration) and its seed;
  - document type `STOCK_ADJUSTMENT` (entry type AJ, origin INVENTORY), the 12f pattern of AP/`STOCK_OPENING`.
- **`approval`:** subject `STOCK_ADJUSTMENT` with one step (ADR-0017 amendment); `inventory`'s `AdjustmentApprovalPlans` for
  UC-APR-001.

## Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-INV-030 | List adjustments (branch, reason, status, dates); values only with `stock_cost.read` | GET /api/v1/stock-adjustments | `stock_adjustment.read` (new) | BR-INV-030 |
| UC-INV-031 | See one, with its lines, round and entry | GET /api/v1/stock-adjustments/{id} | `stock_adjustment.read` | BR-INV-030, BR-INV-031 |
| UC-INV-032 | Request an adjustment (AJI number taken) | POST /api/v1/stock-adjustments (Idempotency-Key) | `stock_adjustment.create` (new) | BR-INV-030, BR-INV-032, BR-INV-017, BR-NUM-002 |
| UC-INV-033 | Approve it: checks again, values the lines, posts, moves stock | POST /api/v1/stock-adjustments/{id}/approve (If-Match; values of ENTRADA lines without one) | `stock_adjustment.approve` (new) | BR-INV-031, BR-INV-001, BR-INV-002, BR-INV-009, BR-APR-002 |
| UC-INV-034 | Reject it, with a reason | POST /api/v1/stock-adjustments/{id}/reject (If-Match) | `stock_adjustment.approve` | BR-INV-030, BR-APR-002 |
| UC-INV-035 | Check a chunk of the item import: per row NEW, EXISTS (skipped) or the refusals; nothing written | POST /api/v1/product-imports/check | `product.import` (new) | BR-INV-033 |
| UC-INV-036 | Import a chunk (1 to 499 rows; all or nothing; existing codes skipped) | POST /api/v1/product-imports (Idempotency-Key) | `product.import` | BR-INV-033, BR-INV-014, BR-INV-010, BR-INV-018 |
| UC-INV-003 (rev.) | The kardex names an adjustment (AJI number, reason) | (unchanged) | `stock.read` | BR-INV-008 |
| UC-INV-005 (rev.) | Shows and clears `reviewNote` | (unchanged) | `product.update` | BR-INV-033 |
| UC-PAY-004 (rev.) | A later adjustment blocks a purchase void | (unchanged) | (unchanged) | BR-INV-012 |
| UC-APR-001 (rev.) | Shows STOCK_ADJUSTMENT | (unchanged) | `approval_plan.read` | BR-APR-001 |
| UC-REP-004 (rev., T6's file) | "Ajustes de inventario por autorizar" for `stock_adjustment.approve` | (unchanged) | (unchanged) | BR-REP-008 |

## Rules
**New:**
- **BR-INV-030: a stock adjustment (N-1).**
  - Content: the reasons and their extras as in Entities, at an active branch, with lines of active PRODUCTO items.
  - Who: requested with `stock_adjustment.create`; approved or rejected (with a reason, 1 to 500) by another person with
    `stock_adjustment.approve` (BR-APR-002, through the engine as BR-INV-005's transfer).
  - Checks: the request's checks run again at approval.
  - Number: AJI from the request date's year.
  - No void: a mistake is corrected by another adjustment (Decision 2).
- **BR-INV-031: its posting (N-1, R-11 a).**
  - The stock moves on the approval's business date (Guatemala), so BR-INV-009 never fails it. The request date stays as the count date.
  - An exit takes the average cost at that branch (BR-INV-001) and never exceeds the stock (BR-INV-002). An entry takes its line value
    in cents, above 0.
  - One AJ entry (origin INVENTORY, document STOCK_ADJUSTMENT), with the branch, the optional cost centre and each item's business line
    (BR-INV-015).
    - An exit: Dr `INVENTORY_ADJUSTMENT` (or the consumption account) / Cr the item's inventory account.
    - An entry: Dr the inventory account / Cr `INVENTORY_ADJUSTMENT`.
    - A CAMBIO: both sides, the difference on `INVENTORY_ADJUSTMENT`.
  - An entry that is an item's first movement fixes its inventory account (`ItemAccounts.fixInventory`, as 12f).
  - A dimension the account requires (BR-JRN-009) must be on the request.
- **BR-INV-032: internal consumption (c-105 b, c-24 c).**
  - The item must be for consumption (BR-INV-017, read now for the first time).
  - The account is chosen at the request with BR-PAY-009's test for a GASTO line's account, and of family 6. So `create` plus `approve`
    cannot post to a controlled, role, bank or subledger account without `journal.post`.
  - The approver sees it.
- **BR-INV-033: the item import (N-2).**
  - Chunks: 1 to 499 rows, synchronous, all or nothing, one company's imports serialised by a transaction-level advisory lock (as
    UC-INT-002).
  - Classes and nodes:
    - Each row names an existing active class, a family code and name, and a subfamily code and name.
    - A missing family or subfamily is created under its parent with the code given (BR-INV-014). A code that exists under the parent
      with another name is refused.
    - Classes are never created: their accounts are set first (UC-INV-014, `item_account.update`).
  - Product fields:
    - The product takes the row's code (kept: BR-INV-018 does not generate), barcode, name and unit (required; a blank is refused), and
      its review note.
    - Kind PRODUCTO, minimum 0, no price (BR-INV-024 «Sin precio»), no stock, no cost.
    - For purchase on, **for sale off**, for consumption off. 6-D b: an import default, no change to BR-INV-017's statement.
  - Create only: an existing code is reported and skipped, never overwritten; an existing barcode refuses the row.
  - The file's blocked rows, its source price and its synthetic cost are never sent: the web drops those columns before the first
    request.

**Revised:**
- **BR-INV-012 (Draft):** today «… a transfer, an opening, a live purchase or a live sale still blocks the void» gains «or an adjustment».
- **BR-INV-017 (Draft):** «Nothing reads "for consumption" until internal consumption is built» is replaced by BR-INV-032's check.
- **BR-INV-022 (12f's):** already counts a later adjustment as a blocking movement; its «Related» gains BR-INV-030.
- **BR-COA-007 (Draft).** Today: «A company names, for each system role (cash, bank, receivables, …, ISR withheld), at most one
  account». Gains `INVENTORY_ADJUSTMENT`. T-SUP, 14h, 16 and 14c rewrite the same constraint.
- **BR-APR-001 (Draft):** subject STOCK_ADJUSTMENT {1}.
- **BR-NUM-001 (Draft).** Today: «a manual entry is DI (diario), AJ (ajuste) or AP (apertura), as the person posting it chooses».
  AJ is also posted by a module (origin INVENTORY), as 12f did for AP.

**Confirmed rules the answers change:** BR-NUM-002 gains AJI (user decision 2026-12-08, R-3 a). BR-INV-001, BR-INV-005 and BR-INV-009
hold unchanged; BR-INV-009 holds because stock moves on the approval date.

## N-20, the 15 gift certificates and vouchers: HELD for the user's review
They are among the 67 blocked rows, so 12g's import and its seed skip them under every option. No BR-INV-015 conflict entry is drafted.
- **The user's pick (b):** import them as SERVICIO items whose «sales» account is a liability.
  - This contradicts BR-INV-015 (Draft): «… 4 (income) for sales …».
  - Redemption is not modelled, so a sold certificate's liability is never cleared.
- **The recommended option (a, then c):** out until the accountant answers. The likely design is a document of its own:
  - issuing a certificate credits a liability (deferred income);
  - redeeming it at the till is a means of payment (BR-POS-003) that clears the liability while the goods are sold then.
  - It is a later slice in `sales` with a liability role (BR-COA-007).
- **Accountant and legal, either way:** how a certificate is sold and redeemed in the books; when its IVA arises; whether a company
  voucher given to employees is a wage in kind.

## Design
- **CAJERO and cost** (12d's security finding):
  - Without `stock_cost.read`, the request answers no average, no pre-fill and no value preview, and an ENTRADA line may be sent without
    a value.
  - The approver sets the missing values. Approvers hold `stock_cost.read` (Decision 1).
  - With `stock_cost.read`, an ENTRADA's value is pre-filled from the branch's average, or the last net purchase when there is no stock
    (12f decision 4's line value). V231's 4-decimal unit cost is not taken.
- **Lock order of the approval:**
  1. adjustment;
  2. round;
  3. products `FOR NO KEY UPDATE` in id order (`fixInventory`, stock);
  4. `Postings.post`;
  5. the movements, which the stock triggers value (`V20261121120100__inv_stock.sql`).
  - A rejection locks the adjustment and round only.
- **Codes (INV):**
  - adjustments: `INV_ADJUSTMENT_STATUS_INVALID` 409, `INV_ADJUSTMENT_VALUE_REQUIRED` 422 (`line`), `INV_PRODUCT_NOT_FOR_CONSUMPTION`
    422, `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` 422;
  - the import: `INV_IMPORT_CLASS_UNKNOWN` 422, `INV_IMPORT_NODE_NAME_MISMATCH` 409, `INV_IMPORT_BARCODE_TAKEN` 409; per-row codes in
    UC-INV-035's answer;
  - reused: `INV_INSUFFICIENT_STOCK`, `INV_MOVEMENT_BEFORE_LAST`, `PAY_`/`JRN_` period codes.
  - Field `REQUIRED` covers the supplier, the count reference and the unit.
- **Permissions (INV):**
  - `stock_adjustment.read`: CAJERO, COMPRAS_*, LOG_GER, CONTADOR, FIN_GER, AUDITOR, ADMIN;
  - `stock_adjustment.create`: CAJERO, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, FIN_GER, ADMIN (V231 L27562);
  - `stock_adjustment.approve`: LOG_GER, FIN_GER, ADMIN;
  - `product.import`: LOG_GER, ADMIN.
- **Audit:**
  - `stock_adjustment.request`, `.approve`, `.reject` (WARNING);
  - `product_import.chunk` (INFO), one event per chunk with the created codes and node codes.
- **Web:**
  - Inventarios gets «Ajustes de inventario»: V231's tiles Entradas, Salidas, Autorizaciones and Historial; the request form; approve or
    reject. The navy style is per T-UI's 1i.
  - The catalogue gets «Importar artículos» (read the XLSX or CSV in the browser, show the counts by status and the blocked rows, check
    then send by chunks, report the skipped codes).
- **Glossary first:** ajuste de inventario (`stockAdjustment`), regalía de proveedor, sobrante/faltante de conteo, consumo interno,
  importación de artículos.

## The demo seed of the real catalogue (waits for the `CLAUDE.md` revision)
- **Generator:** `scripts/catalogue-seed.py`, run by hand.
  - It reads V231's L6 JSON and keeps only APTO PROPUESTO and REVISAR rows (2,574).
  - It writes `db/seeds/data/astra_items.csv` with: code, barcode, name, class code, family code, subfamily code, unit, review note.
  - **It never reads out:** the source price (col 17), the synthetic cost (col 20), the reported stock (col 12), the source rows (13/14),
    the barcode check (15), the per-row accounts (8-10) or the short name (18).
  - It prints counts only.
- **The code table:** `db/seeds/data/astra_item_nodes.csv` (class code, family code and name, subfamily code and name). It is the same
  table the import uses: Claude proposes the codes, the client confirms them. **Neither file's rows appear in any list or doc.**
- **Seed:** `140_demo_astra_items.sql`, run from `db/seeds/` with a relative path as `040_demo_chart.sql` is.
  - First company only. Additive (`ON CONFLICT DO NOTHING` on code, barcode and node path).
  - It creates the nodes under 120's classes AB, SO and RE, and products for purchase, not for sale, with no price, stock or cost.
  - The 19 blank units become the column default `unidad` (counted in the generator's output).
- **Meeting the existing tree:** 120's V136 families stay, since the 8 synthetic demo products and e2e specs sit on them. The code table
  reuses 120's family code where V231's family name in the same class is the same node, so one family is never seeded twice.
- **Tests:**
  - The backend's import tests use a synthetic file of the same shape. Backend tests read `db/seeds/data` only for the chart (ADR-0013).
  - e2e specs never depend on a real item's name.
  - T-PRICE's practice company may reuse this seed (`T-PRICE.md:260`).
- **Exposure:** the AWS demo (ADR-0022, plain HTTP) would show the real item names to whoever reaches it. This was accepted by the user.

## Stages
- **17-adj:**
  1. Glossary, rules, use-case text, the ADR-0017 amendment (advisor).
  2. The ledger role and document type, the approval subject, the `inv` migration (tables, kinds, guard); UC-INV-030..034, BR-INV-012.
     db-reviewer, then the advisor (posting, stock, approvals).
  3. Web and e2e; UC-REP-004's line with T6.
  4. Seeds: 612010160 and its role, profiles, one adjustment in `scripts/demo-data.py`.
- **12g:**
  1. Rules and use-case text; `product.review_note`; UC-INV-035, 036 with a synthetic file.
  2. Web «Importar artículos», e2e.
  3. The code table proposed by Claude, sent to the client.
  4. **After the `CLAUDE.md` revision:** the generator and the seed.

12g's stages 1-2 can run beside 17-adj; both are `inventory`, so they run one after the other in one worktree, or rebase.

## Touches the serial core / other tracks
- **Serial core:**
  - a new posting caller (ADR-0016's list: the inventory's adjustment) and an ADR-0017 amendment;
  - whole-constraint migrations: role, document type, journal document check, stock kinds, approval subject;
  - after 13b for 17-adj stage 2, since it posts, or bridged as 12f was.
- **No void,** so no 12e or 13 void path. A pending adjustment posts nothing and holds no close.
- **T-PRICE:** R-21's sales account per branch on the SO class (the import relies on it); the practice seed.
- **16:** adds `IMPORTACION` after `AJUSTE_*`.
- **T6:** UC-REP-004.
- **T-UI:** the menu and style.
- **Orchestrator:** the `CLAUDE.md` catalogue sentence.
- **Shared files:** ERROR_CODES (INV), PERMISSIONS (four INV rows and their profiles), BR-NUM, `openapi.json`.

## Conflicts
None open. N-20's conflict with BR-INV-015 is held (above), not drafted.

## What the user decides at this list
1. **Who approves.**
   - **Recommended:** LOG_GER, FIN_GER and ADMIN, the holders of `stock_cost.read`, who see the values they approve.
   - V231 also lets COMPRAS_REV approve. That needs `stock_cost.read` granted to COMPRAS_REV, or values it cannot see.
2. **A void of an approved adjustment.**
   - **Recommended:** none (as V231); a counter-adjustment corrects it.
   - Alternative: a void by another person, blocked by any later movement (BR-INV-022's test).
3. **The seed's node codes.**
   - **Recommended:** wait for the client's confirmed code table, since codes never change (BR-INV-014) and the demo database is kept.
   - Alternative: seed Claude's proposed codes now, re-seeding a fresh demo database if the client changes them.

## Accountant flags
- R-11: does «Ajuste de inventario de mermas y regalías» (612010160) take supplier gifts received and an exchange's difference, or only
  goods given away?
- N-20: held (above).
- a-42: the class accounts the import relies on.

## V231 parity notes
- V231's `AJI-000001` (no year): ours is AJI-YYYY (R-3 a).
- V231's stock dated on the request date (L27643): ours uses the approval date (N-1.3 a).
- V231's fixed CC-03: not ported.
- V231 posts the difference to the item's cost of sales: ours uses 612010160 (R-11 a).
- V231's demo master self-approval: bucket 1.
- V231's import keeps blocked rows as «bloqueados» and marks old items «anterior». Ours skips the blocked rows and keeps existing items as
  they are (create only).
- The short name is not imported.
