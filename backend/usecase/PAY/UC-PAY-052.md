### UC-PAY-052: See a supplier's credit note

**Goal:** The note with its lines, its figures (what was applied and the debit balance), its entry and, once voided, its reversal.

**Description:** Slice 14d-1. Permission `supplier_invoice.read`; `404` for another company's id.

**Rules:** BR-PAY-049

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-credit-notes/{id}`; answers `200` with the note and `ETag`.

**Test cases:** TC-PAY-051-01 (UC-PAY-051).
