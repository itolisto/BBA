### UC-SAL-035: See a sale's fiscal note

**Goal:** A reader sees one note whole: its sale, lines, DTE, round and entry.

**Description:** Designed and built with slice 15d stage 2. Answers the note's fields: `number`, `type`, `status`, the sale (`saleId`, `saleNumber`), the customer and the receiver copied from the sale, `reasonKind` and `reason`, `noteDate`, `base`, `vat`, `total`, `refundForm`, `goodsOutcome` and `goodsReference` (what happened to the units a credit note takes back and the warehouse's receipt, BR-SAL-039; null otherwise and on a note from before; the rows of UC-SAL-034 carry them too), the `lines` (`saleLineNo`, `quantityReturned`, `amount`, `base`, `vat`), `fel` (`status`, `series`, `number`, `uuid`, `certifiedAt`, `bookDate`, `rejectCode`, `cancelRefusalCode`), who requested, authorised, rejected and cancelled it and when, `entryId` and `entryNumber`, `voidableUntil` (the last day of the note's month while it is cancellable) and `version`.

**What a pending note would post** (V344 N-108, T-NOTE stage N2, decision V344:N-108a). While the note is `PENDIENTE`, and only on this `GET`, the answer carries `posting`, in the shape of UC-SAL-070: `base`, `vat`, `total`, `balanceLowered`, `refundOwed`, `entry`, `costEntry`, `entryHidden`, `costEntryHidden` and `refusal`. It is what `POST .../authorize` would post now, built by the same code, read with no lock: the figures are as of that moment, so a receipt recorded before the authorisation changes the split. When the authorisation would refuse, `refusal` carries its code and the note still opens (`200`). The amounts are every reader's; the accounts need `journal.read`, the cost entry also `stock_cost.read`; what is not shown is absent. A debit note shows its entry before authorising, with no split and no cost. The ledger's own checks of the entry (inactive account or dimension, required dimension, closed month) are not run here.

**On screen** (web): the pending note's page shows "Lo que se contabilizaría al autorizar", the same block as the credit note's review (UC-SAL-070 A1), before the lines; it goes once the note is decided. A note that took units back shows, with its data, "Mercadería" (what happened to them) and, when it has one, "Recepción o acta", on screen and in print; any other note, one from before they were asked included, says nothing of them.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale.read` |
| Trigger | A row of UC-SAL-034, or the link of a message |

**Preconditions:** Permission `sale.read`; the note is the company's (another company's answers `404`, ADR-0004).

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-SAL-039, BR-SAL-050, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sale-notes/{id}` |
| 2 | System | Reads the note, its lines and its entry; for a pending note, what it would post (`posting`) |
| 3 | System | Answers `200` with the note and `ETag` its version |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403, BR-APR-005). **E2: Unknown or another company's** `RESOURCE_NOT_FOUND` (404).

#### API Endpoint

`GET /api/v1/sale-notes/{id}`: synchronous. `@RequiresPermission("sale.read")`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-035-01 | The page of an authorised note, and of another company's | An authorised note | `GET` as a reader; as company B | `200`; `404` | The sale, the entry number, the DTE (in TC-SAL-034-01) | api |
| TC-SAL-035-02 | A pending note shows what it would post | A pending credit note and a pending debit note | `GET`, then withdraw one and authorise the other | `posting` while pending, none after | The debit note's posted entry equals the shown one | api |
| TC-SAL-035-03 | On screen: a pending note without `journal.read` | A pending return requested by the seller | The note's page as the seller | The amounts and the split; one line in place of the accounts | No entry table (in TC-SAL-036-65) | e2e |
| TC-SAL-035-04 | On screen: what happened to the goods, on the page and in print | A pending return | The note's page as the finance manager, then the print view | The outcome and the receipt's number beside "Autorizar", and in print | (in TC-SAL-036-69; a note without them in TC-SAL-036-73) | e2e |
