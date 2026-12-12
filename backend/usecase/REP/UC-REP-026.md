### UC-REP-026: IVA withheld from the company ("Retenciones de IVA recibidas")

**Goal:** The accountant sees, prints and downloads the IVA the company's customers and card processors withheld from it in a month, to claim it against the month's IVA with each certificate.

**Description:** Read only (slice 14f stage 4, 2026-12-11; gap G-40; BR-SAL-035, BR-TRE-014; the 14f list taken under the user's standing decision of 2026-12-11). For one month, two sources in one list:

- **Receipts** (`RECEIPT`): each application of a live receipt (`CONTABILIZADO`) dated in the month that withholds IVA (`receipt_application.vat_withheld > 0`, BR-SAL-035): the receipt's date and REC number, the customer's legal name and NIT (or CUI, as the customer's `nit` holds it), the sale (its VTA number) and the certificate's number and date. A voided or returned receipt freed its withholding and is no row.
- **Card settlements** (`CARD_SETTLEMENT`): each live settlement (`REGISTRADA`) dated in the month with a withholding (`card_settlement.vat_withheld > 0`, BR-TRE-014): its date, the processor and its reference. A settlement has no certificate.

The date is the document's own (the receipt's, the settlement's), never its entry's: a document of a closed month posted later (BR-JRN-018) stays in its own month, as the books read their documents. Totals by source and in all close the month. Served by `reporting`, which reads `receipt`, `receipt_application`, `sale`, `customer` and `card_settlement` directly (backend/CLAUDE.md, "Modules").

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Retenciones de IVA recibidas" (Contabilidad), or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-SAL-035, BR-TRE-014, BR-APR-005

**Prototype:** none: V231 marks the agent (`agenteRetencion`) and suggests the withholding on a receipt (`vatCandidates122` L26696) but lists no withholding received; ours (the 14f list, "Retenciones de IVA recibidas" under Contabilidad > Impuestos).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Retenciones de IVA recibidas"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/vat-withheld?month=2026-12` |
| 3 | System | Validates the month. In one read-only snapshot reads the month's withholding receipts, the receipt's own `vat_withheld > 0` matching the partial `receipt_vat_withheld_idx` (no plan measured: a month holds few rows), and its settlements through `card_settlement_date_idx`, in one `UNION ALL` |
| 4 | System | Answers `200` with `month`, `items` (by date, receipts before settlements on a day, then the reference, the document and the application's line) and `totals` |
| 5 | Web | Shows the pickers "Año" and "Mes" (`?anio=&mes=`), a strip with the totals "Cobros", "Liquidaciones de tarjeta" and "Total", and the table: Fecha, Origen, Documento, Agente, NIT, Factura, Constancia, Fecha constancia, IVA retenido; "Imprimir" and "Descargar CSV" |

#### Error Flows

**E1: Invalid month** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `month` when it is missing, not `YYYY-MM`, before January 2026 or after the current month in `America/Guatemala`; an unknown parameter names itself |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers `retenciones-iva-recibidas-<YYYY-MM>.csv` in the common format, the rows and three total rows, and writes `report.export` (`report` `vat-withheld`, `year`, `month`) in the read's transaction |

**A2: An empty month** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Sin retenciones de IVA en el mes." with the totals at 0 |

#### API Endpoint

`GET /api/v1/reports/vat-withheld`: synchronous, read-only, not paged (a month holds few rows: an agent's receipts and a processor's payouts).

- **Parameters:** `month` (`YYYY-MM`, required). No filter, sort or page.
- **Row:** `{ source, date, documentId, reference, party, partyTaxId, sale: { id, number } | null, certificateNumber, certificateDate, amount }`; `source` `RECEIPT` or `CARD_SETTLEMENT`; `reference` the receipt's number or the processor's reference; `party` the customer's legal name or the processor; the last four `null` for a settlement.
- **`totals`:** `{ receipts, cardSettlements, total }` (cents).
- **Counts:** none; the totals sum the month's rows the answer carries.

**Sample Response** `200`

```json
{ "month": "2026-12",
  "items": [ { "source": "RECEIPT", "date": "2026-12-08", "documentId": "0193…", "reference": "REC-2026-000012", "party": "Corporación Ejemplo, S.A.",
               "partyTaxId": "1234567", "sale": { "id": "0193…", "number": "VTA-2026-000101" }, "certificateNumber": "CR-001",
               "certificateDate": "2026-12-08", "amount": 180 },
             { "source": "CARD_SETTLEMENT", "date": "2026-12-08", "documentId": "0193…", "reference": "LIQ-77", "party": "VisaNet",
               "partyTaxId": null, "sale": null, "certificateNumber": null, "certificateDate": null, "amount": 300 } ],
  "totals": { "receipts": 180, "cardSettlements": 300, "total": 480 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-026-01 | The month's withholdings by source | An agent customer; in December a receipt withholding 1.80 and one withholding 1.50 voided; one of November; a card settlement withholding 3.00 | `GET ?month=2026-12`; `?month=2026-11`; the CSV | The receipt's row then the settlement's; totals 1.80, 3.00 and 4.80; November's row alone in November | The certificate, the sale and the processor's reference; the CSV holds both rows and the total; one `report.export` | api |
| TC-REP-026-02 | The month, the permission and another company | | `month` 2026-13, 2025-12, 2027-01, 2026-1, `diciembre`, missing; `page=1`; a user without `report.read`; another company | `400 QUERY_PARAM_INVALID` naming `month` (then `page`); `403`; no rows | | api |
| TC-REP-026-03 | The page | The demo's accountant; whatever the month holds | "Retenciones de IVA recibidas" from the menu | The totals strip as the API's answer; its first row, or "Sin retenciones de IVA en el mes." | "Descargar CSV" downloads `retenciones-iva-recibidas-<YYYY-MM>.csv` | e2e |

---
