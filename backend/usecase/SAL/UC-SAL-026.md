### UC-SAL-026: List customer advances

**Goal:** A reader sees a customer's advances with what each still holds, to apply one on a sale or follow them.

**Description:** Designed and built with slice 14f stage 3 (2026-12-11, BR-SAL-033, BR-SAL-034). The advances (sales of kind `ANTICIPO`, UC-SAL-003 A18) of the company, each with what its live applications took (those of a sale still `EMITIDA`), what its authorised credit notes returned (UC-SAL-036 A3) and its balance (the total less both). "Nueva factura" reads it for its customer when it offers "Aplicar anticipo" (UC-SAL-003 A19).

| Field | Value |
|---|---|
| Primary Actor | Reader (holder of `sale.read`) |
| Trigger | "Aplicar anticipo" on "Nueva factura" (UC-SAL-003 A19) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-033, BR-SAL-034, BR-APR-005

**Prototype:** V231's advances are receipts of a kind of their own (the 14f list, decision 1: not taken).

**Counts:** none: an offset list with `hasNext`; the open advances of one customer are few, the company's at most its advances of a range.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-advances?customerId=&open=&from=&to=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the company's advances: by default the open ones (`open=true`: `EMITIDA` with a balance above 0), with `open=false` all of them, of the customer named, dated `from`..`to`; each with its live applications and its authorised credit notes summed (slice 15d stage 5, UC-SAL-036 A3) |
| 3 | System | Answers `200` with `items` `[{ id, number, saleDate, customer { id, code, legalName }, description, status, felStatus, total, applied, credited, balance }]` sorted by `saleDate` (default ascending), or `number`, then the id, and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `sale.read`: `403` |

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `customerId` that is not an id, `open` not `true` or `false`, a malformed date, or an unknown parameter: `400 QUERY_PARAM_INVALID` naming it; a sort field off `saleDate` and `number`: `400 SORT_FIELD_INVALID` |

#### Alternative Flows

**A1: Another company's customer** (at Step 2) (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `customerId` of another company, or of none, finds nothing: `200` with no items |

#### API Endpoint

`GET /api/v1/customer-advances` (`listCustomerAdvances`): `@RequiresPermission("sale.read")`. Query `customerId`, `open` (default `true`), `from`, `to`, `sort` (`saleDate`, `number`; default `saleDate`), `page`, `size`.

**Sample Response** `200`

```json
{ "items": [ { "id": "…", "number": "VTA-2026-000041", "saleDate": "2026-12-11", "customer": { "id": "…", "code": "CLI-2026-000012", "legalName": "Seguridad Integral, S.A." }, "description": "Anticipo contrato 2027", "status": "EMITIDA", "felStatus": "CERTIFICADO", "total": 11200, "applied": 1000, "balance": 10200 } ], "hasNext": false }
```

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-026-01 | The list (BR-SAL-033, BR-SAL-034; E1, E2) | Three advances of two customers, one used up and one partly applied | The default; `open=false`; `customerId`; `sort=-number`; a range; `sort=total`; `open=maybe`; without `sale.read`; the partial sale voided | `200` each; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403` | The open ones by date, then number; `applied` and `balance`; the used-up one only with `open=false`; the balance back after the void | api |
