### UC-SAL-021: See a quote

**Goal:** A reader sees a quote with its lines, its state and the sales that named it.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030, BR-SAL-031). The quote's shape with `lines` in order and `sales`: every sale that names the quote, newest first, a rejected or voided one included; `sale` is the live one. The page offers "Imprimir / PDF" (the browser's print layout, the approved list), "Editar" and "Anular" while the quote may change (`sale.create`), and "Convertir a venta" while it is `ABIERTA` or `VENCIDA` (`sale.create`, UC-SAL-003 A13).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a quote from the list, from a sale's page or by its link |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** none (the prototype's quote has no page; parity table "Cotizaciones").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/quotes/{id}` |
| 2 | System | Reads the quote of the tenant (E2), its lines, its products as they are now (`active`, `forSale`), its sales and its party |
| 3 | System | Answers `200` with the quote and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

#### Alternative Flows

**A1: Printed** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Imprimir / PDF" prints the quote on letter portrait: the company, the number, the dates, the party, the lines, the totals and the validity; the browser saves it as a PDF. Spanish only (`backend/CLAUDE.md`, "Errors are codes") |

#### API Endpoint

`GET /api/v1/quotes/{id}`: synchronous. `@RequiresPermission("sale.read")`.

**The quote's shape** (`QuoteResponse`): `id`, `number`, `status` (as read), `quoteDate`, `validityDays`, `validUntil`, `customer` (`{ id, code, legalName, nit, status, finalConsumer }` or `null`), `prospect` (`{ name, nit, contact }` or `null`), `branch` (`{ id, code, name, active }`), `notes`, `currency`, `vatRate`, `vatExempt`, `subtotal`, `discount`, `total`, `base`, `vat`, `lineCount`, `sale` (`{ id, number, status, felStatus, saleDate, total }` of the live sale, or `null`), `quotedBy` and `cancelledBy` (`{ id, name }`), `cancelReason`, `cancelledAt`, the standard columns; on a single quote `lines` (`[{ lineNo, product: { id, code, name, unit, kind, active, forSale }, description, quantity, listPrice, unitPrice, amount, discount, base, vat }]`) and `sales` (the same refs as `sale`, newest first).

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-021-01 | Lines and sales | A quote of a service with a description and a good; a conversion the certifier rejected, then a live one | `GET /quotes/{id}`; an unknown id | `200`; `404 RESOURCE_NOT_FOUND` | Lines in order with the product's kind; `CONVERTIDA`; `sale` the live one; `sales` both | api |
| TC-SAL-021-02 | The page and its print | A prospect's quote (the spec creates it) | Opens it; "Imprimir / PDF" | The party, lines, totals and validity; the buttons by permission and state | The print layout shows the quote without the rail | e2e |
