### UC-INT-002: Import a SAT file of received DTEs

**Goal:** The accountant brings the DTEs the company received, as SAT lists them, into the system once, to record them as supplier invoices.

**Description:** Creates a batch with the rows of a SAT "DTE recibidos" file that the browser read (above, "How the file travels"). A DTE already imported for the company, in an earlier batch or earlier in the same request, is skipped and named, never stored twice (BR-INT-007), whatever was done with it, but discarded: a discarded row frees its DTE, which a later import brings in again as a new pending row, the discarded row staying as it was (the user's decision 2026-11-28, fix round of 10b). A skipped DTE that SAT now shows annulled while its stored row is `VIGENTE` under the same NIT is updated (a file row that has a stored row's authorisation under another NIT is skipped and annuls nothing: Claude's choice 2026-11-28): the earlier row's `sat_status` becomes `ANULADO`, so an invoice recorded from it is flagged (BR-INT-007, BR-INT-004); this is how the system learns that a supplier annulled a DTE after the accountant recorded it. The import always creates its batch, even when every row was skipped (the batch records that the file was imported and what it found). The rows are not analysed by the import: the web opens the batch, which analyses them (UC-INT-003).

**Revision 17-rest (designed 2026-12-10; BR-INT-009, BR-INT-007 as revised):** the file may be an XLSX (read by the web into the same rows as a CSV, `source` `XLSX`) or one or more FEL XML files, one DTE each (`source` `XML`): each row of an XML load carries its `receiverNit` and its `lines` (`[{ description, unit, kind, quantity, total, vat, idp, otherTax }]`, 1 to 200, adding to the row's `total` within one cent), and the body names the files (`files`, 1 to 200, `{ name, sha256 }`, for the audit event; `fileName` is the first file's name followed by "+ N más", `fileSha256` absent). A load holds at most 2 000 lines. A request row whose DTE is already stored (skipped, BR-INT-007) and whose stored row is `PENDIENTE` with no lines **gets the lines** (and its receiver's NIT when it had none) when its issue date, total and issuer's NIT agree with the file's (A4); otherwise it is named in `conflicts` and nothing of it is stored (A5); a stored row with lines, or recorded, is skipped as before. The batch stores `line_count` (the lines stored, new rows' and attached) and `attached_count`. The answer's `import` gains `attached` and `conflicts`. Lock order: "Entities", "Lock order", "Import with lines". Its test cases (TC-INT-002-12..16: the lines, their checks, A4 and A5, the database's guards, and the XLSX and XML on screen) are added to the table with stage 3, which builds it.

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Importar archivo de SAT" on the batches' list; picks the CSV, XLSX or XML file(s); checks the preview; "Importar" |

**Preconditions:** Permissions `dte_import.read` and `dte_import.create`.

**Postconditions (Success):** A batch with its new rows `PENDIENTE`, its counts, date range and total; each earlier row found annulled with `sat_status` `ANULADO` and its batch's `version` one higher; an `audit_event` `dte_import_batch.import` (INFO) with the file's name and SHA-256, the rows imported, skipped and omitted, the earlier rows found annulled (their ids), the date range and the total; for each earlier row found annulled, a `dte_import_row.sat_annulled` (WARNING) with the batch, the DTE's NIT, series and number, and the number of its live invoice (or `null`).

**Rules:** BR-INT-007, BR-INT-004, BR-APR-005

**Prototype:** the file input of `VISTAS.partidasMasivasSAT` (L7919, the v47 wrappers L8318-8346), which reads the file with a library the prototype lacks. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Importar archivo de SAT" (`/integraciones/dte-recibidos/importar`): the file ("Archivo CSV de DTE recibidos"), the decimal separator (`.` by default). The page finds the header row and the columns by name and shows the columns it found and, for each row, the NIT, the issuer, the type, the series and number, the date, the state in SAT, the currency, the total, the IVA and the IDP; the rows it cannot convert marked with their reason; the count of rows and their total. The user clicks "Importar" |
| 2 | Web | Sends `POST /api/v1/dte-batches` with the rows it could convert, `omittedRows`, the file's name and SHA-256, and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, formats; unknown fields refused) and normalises each NIT (BR-SUP-007) |
| 4 | System | In one transaction: takes the company's import lock; finds, by the DTE's key (the NIT, the series and the number, upper-cased) and by its authorisation, the rows of the request already imported among the rows that are not `DESCARTADA`, and those that repeat an earlier row of the request (BR-INT-007); of the already imported, those the file shows `ANULADO` whose stored row is `VIGENTE` and has the file row's NIT: locks their batches and the rows in id order and sets `sat_status` `ANULADO` and `sat_status_changed_at`, raising each row's and batch's `version` |
| 5 | System | Inserts the batch with its counts, date range and total, and its new rows `PENDIENTE` numbered by their order in the request; inserts the `audit_event`s |
| 6 | System | Answers `201` with the batch's shape, `Location: /api/v1/dte-batches/{id}`, `ETag`, and `import: { imported, skipped: [positions], annulled: [{ position, rowId, batchId }] }` |
| 7 | Web | Shows "Se importaron {n} DTE. {m} ya estaban importados." (and, when some, "{k} DTE importados antes aparecen ahora anulados en SAT.") and opens the batch (UC-INT-003) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.create` |
| 2 | Web | A user without it sees no "Importar archivo de SAT" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`source`, `fileName`, `rows`; `rows[n].issuerNit`, `issuerName`, `dteType`, `series`, `number`, `issueDate`, `satStatus`, `total`), `INVALID_FORMAT` (a date; an amount that is not an integer; `fileSha256` not 64 hexadecimal characters; `authorization` not a UUID; `series` or `number` with a character outside letters, digits and dashes; `issuerNit` with no digit left once normalised; `dteType` outside 2 to 10 letters; `currency` not 3 letters; `issuerName` with a control character other than a tab; `fileName` with any control character, a tab included: a single line), `TOO_LONG` (`fileName` or `issuerName` over 200, `series` or `number` over 20, `issuerNit` over 20), `OUT_OF_RANGE` (`rows` empty or over 2 000; `issueDate` after today in Guatemala with `params.max`, or before 2026-01-01 with `params.min`, as an invoice's date, BR-PAY-009; `total` below 1 or above 1 000 000 000 000; `vat` or `idp` below 0 or above the total, or their sum above it; `omittedRows` below 0), `NOT_ALLOWED_VALUE` (`source` other than `CSV`; `satStatus` outside `VIGENTE`, `ANULADO`), `UNKNOWN_FIELD` (`status`, `position`, `invoiceId` or an unknown field) |
| 2 | Web | The preview marks the same rows before anything is sent |

**E3: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` or one that is not a UUID: `400 VALIDATION_FAILED` naming the header. The same key and body answer the stored `201` again, with no second batch; another body `422 IDEMPOTENCY_KEY_REUSED`; while the first runs `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E4: Waited too long for a lock** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another import of the company, or a record or discard of an earlier batch whose row the file finds annulled, holds its lock past the lock timeout: nothing is imported, `503` with `Retry-After: 1` |

**E5: Request too large** (at Step 2) [api] `PAYLOAD_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is over 1 MB: `413` before it is read (`API_CONVENTIONS.md`, section 12). The web refuses above 960 000 bytes first, with the advice to split SAT's query by dates |

**E6: A DTE's lines do not add to its total** (at Step 3) `INT_DTE_LINES_MISMATCH` (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | After the body's validation (E2), a row whose lines' totals differ from its `total` by more than one cent: `422` with `params.row` (its position in the request, from 1), `params.expected` (the row's total) and `params.actual` (the lines' sum); nothing is imported |
| 2 | Web | The reader marks such a file first ("Detalle XML no cuadra con gran total") and leaves it out |

E2 since revision 17-rest also refuses: `source` outside `CSV`, `XLSX`, `XML` (`NOT_ALLOWED_VALUE`); `lines` or `receiverNit` on a row of a `CSV` or `XLSX` load, `fileSha256` with `XML`, `files` without `XML` (`NOT_ALLOWED_VALUE`); `files` missing with `XML` (`REQUIRED`), empty or over 200 (`OUT_OF_RANGE`), a file's `name` (1 to 200, a single line) or `sha256` (64 hexadecimal) malformed; on an `XML` load more than 200 rows (`OUT_OF_RANGE` on `rows`); `lines` empty or over 200, or the load's lines over 2 000 (`OUT_OF_RANGE`); a line's `description` (1 to 500, no control character but a tab), `unit` (0 to 40, a single line), `kind` (`B`, `S`), `quantity` (1 to 999 999 999 999), `total` (0 to 1 000 000 000 000), `vat`, `idp`, `otherTax` (0 or more, at most the line's total each); `receiverNit` not a NIT once normalised (BR-SUP-007; `INVALID_FORMAT`)

#### Alternative Flows

**A1: Every DTE already imported** (at Step 4) (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The batch is created with `rowCount` 0, `skippedCount` the request's rows and `dateFrom`, `dateTo` `null`; the annulled ones are updated as in step 4 |
| 2 | Web | Says that every DTE of the file was already imported, and how many appear annulled now |

**A2: An overlapping export** (at Step 4) (BR-INT-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The DTEs of the 1st to the 15th were imported, then a file of the 1st to the 30th: those up to the 15th are skipped, the rest imported |

**A3: Annulled DTEs never imported before** (at Step 5) (BR-INT-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A row the file shows `ANULADO` and not imported before is stored like any other; its analysis is `ANULADA_SAT` and it is never recorded |

**A4: An XML of a DTE already imported from the report** (at Step 4) (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The stored row is `PENDIENTE` with no lines and its issue date, total and issuer's NIT are the file's: locks its batch and the row (in the import's order), sets `line_count` (and `receiver_nit` when null) and raises the row's and the batch's `version`, then inserts the lines; the row is counted in `skipped` and named in `import.attached` (`{ position, rowId, batchId }`) |
| 2 | Web | Says "{n} DTE ya importados recibieron su detalle del XML." |

**A5: An XML whose DTE is stored with other data** (at Step 4) (BR-INT-009; revision 17-rest)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The stored row, `PENDIENTE` with no lines, differs from the file in its issue date, total or issuer's NIT: nothing of the file's row is stored; it is counted in `skipped` and named in `import.conflicts` (`{ position, rowId, fields }`, `fields` among `issueDate`, `total`, `issuerNit`) |
| 2 | Web | Says "Documento repetido con datos distintos: {serie}-{número}." for each |

#### API Endpoint

`POST /api/v1/dte-batches`: synchronous (a bounded import, `API_CONVENTIONS.md`, section 9). **`Idempotency-Key` required** (a create). No `If-Match` (it creates; the earlier rows it updates are locked, and their change is a fact of SAT's, not the user's edit). **Request limits:** at most 2 000 rows; the platform's 1 MB body limit (the web stops at 960 000 bytes). Body: `source` (`CSV`), `fileName` (1 to 200), `fileSha256` (optional), `omittedRows` (optional, 0 or more, default 0), `rows` (1 to 2 000, each `{ "issuerNit", "issuerName", "dteType", "series", "number", "authorization", "issueDate", "satStatus", "currency", "total", "vat", "idp" }`; `authorization`, `currency` (default `GTQ`), `vat` and `idp` optional; texts trimmed, `dteType`, `currency` and `satStatus` upper-cased).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "source": "CSV", "fileName": "DTE-recibidos-noviembre.csv",
  "fileSha256": "4be15c0d9a8e7f6c5b4a3e2d1c0b9a8f7e6d5c4b3a2f1e0d9c8b7a6f5e4d3c2b", "omittedRows": 1,
  "rows": [ { "issuerNit": "1234567-K", "issuerName": "Servicios de Limpieza, S.A.", "dteType": "FACT",
              "series": "A1B2C3D4", "number": "1234567890", "authorization": "a1b2c3d4-0000-4e5f-8a9b-0c1d2e3f4a5b",
              "issueDate": "2026-11-03", "satStatus": "VIGENTE", "currency": "GTQ", "total": 112000, "vat": 12000, "idp": null },
            { "issuerNit": "7654321", "issuerName": "Combustibles del Sur", "dteType": "FACT",
              "series": "9F8E7D6C", "number": "55501", "authorization": null,
              "issueDate": "2026-11-05", "satStatus": "VIGENTE", "currency": "GTQ", "total": 45000, "vat": 3915, "idp": 4700 } ] }
```

**Sample Response** `201`, `Location: /api/v1/dte-batches/{id}`, `ETag: "1"`

```json
{ "id": "0194a1b0-1c00-7a10-8c01-000000000d01", "version": 1, "source": "CSV", "fileName": "DTE-recibidos-noviembre.csv",
  "fileSha256": "4be15c0d…", "rowCount": 2, "skippedCount": 0, "omittedCount": 1, "annulledCount": 0,
  "dateFrom": "2026-11-03", "dateTo": "2026-11-05", "total": 157000, "recordedCount": 0, "discardedCount": 0,
  "importedBy": { "id": "…", "name": "Ana López" }, "createdAt": "…", "createdBy": "…", "updatedAt": "…", "updatedBy": "…",
  "import": { "imported": 2, "skipped": [], "annulled": [] } }
```

**Error codes:** `VALIDATION_FAILED` (400), `PAYLOAD_TOO_LARGE` (413), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-002-01 | Import a CSV on screen | The accountant of the first demo company; a CSV fixture of six DTEs of seeded suppliers, with headers spelled as aliases ("NIT del emisor", "Número de documento", "Vigencia"), its columns in another order than the table, one row without a total | "Importar archivo de SAT", the file, "Importar" | The preview finds the columns by name and marks the row without a total; the notice; the batch's page with five rows | A second import of the same file says every DTE was already imported; in `finally` the spec discards the rows it imported (UC-INT-006) | e2e |
| TC-INT-002-02 | The batch, its rows and the audit | none | The sample request | `201`, `Location`, `ETag: "1"` | Two rows `PENDIENTE` at positions 1 and 2; `issuer.nit` `1234567K`; `rowCount` 2, `omittedCount` 1, `dateFrom`, `dateTo`, `total` 157000; one `audit_event` `dte_import_batch.import` INFO with the file's name, SHA-256, 2 imported, 0 skipped, 1 omitted, the dates and the total | api |
| TC-INT-002-03 | A DTE is imported once (BR-INT-007) | The sample imported | The same file again; a file of the first row with the series and number in lower case and the NIT `01234567k`; a file with the first row twice; a file with a new series and number but the first row's authorisation; a file with a discarded row of the first import | `201` each | `rowCount` 0 and `skipped` both positions; skipped (the key ignores case and leading zeros); one stored, the second position skipped; skipped (the authorisation); imported again as a new pending row beside the discarded one (revised 2026-11-28, the user's decision; it was "skipped" before); as the owner role a second row with the same key, or the same authorisation, is refused by `dte_import_row_dte_uq` and `dte_import_row_authorization_uq`, and so is a third row of the re-imported DTE | api |
| TC-INT-002-04 | A later export shows an earlier DTE annulled | Row 1 of the sample recorded as an invoice (UC-INT-004); row 2 pending | A file with both rows `ANULADO` | `201` with `rowCount` 0, `annulled` both | Both earlier rows `ANULADO` with `satStatusChangedAt`, their versions and their batch's raised; UC-INT-003 shows row 1 `REGISTRADA` with `alert` `ANULADA_SAT_REGISTRADA` and row 2 `ANULADA_SAT`; two `dte_import_row.sat_annulled` WARNING, the first naming the invoice; a third import of the file annuls nothing again | api |
| TC-INT-002-05 | Validation | none | Each missing field; `issueDate` tomorrow and 2025-12-31; `total` 0 and 12.5; `vat` above the total; `vat` and `idp` summing above it; `series` `A 1`; `number` of 21; `authorization` `abc`; `issuerNit` `---`; `satStatus` `PENDIENTE`; `source` `XLS` (`XLSX` since slice 17-rest); 2 001 rows; `"status": "REGISTRADA"`; a name with a control character | `400 VALIDATION_FAILED` each | Each field error on its path (`rows[n].issueDate` …) with `min` or `max` where it applies, every error in one answer; nothing saved | api |
| TC-INT-002-06 | Idempotent replay | none | The same key and body twice; the same key with another body; no key | The stored `201` twice, one batch; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED` naming `Idempotency-Key` | One `audit_event` | api |
| TC-INT-002-07 | Tenant isolation and no permission | A DTE imported in tenant A; the auditor (`dte_import.read` only) | The same DTE imported in tenant B; as the auditor | `201` in B with the row stored (the key is per company); `403 AUTH_FORBIDDEN` with `dte_import.create` | Nothing of A changed | api |
| TC-INT-002-08 | Two imports at once | none | Two imports of overlapping files at once, several times | Both `201` | Each DTE stored once; the second batch's `skipped` names exactly the rows the first stored; never a `500` | api |
| TC-INT-002-09 | The database keeps the batch and its rows | A batch with a row | As the owner role: a change of a batch's file name or counts; a row inserted into an earlier batch; a change of a row's total, NIT, series or date; `sat_status` from `ANULADO` to `VIGENTE`; a row `DESCARTADA` without a reason, or back to `PENDIENTE`; a delete of each | The database refuses each | The guards and the checks name the failure; no delete grant | api |
| TC-INT-002-10 | A discarded DTE frees its key and its authorisation (BR-INT-007, revised 2026-11-28) | A row with an authorisation, discarded | Import its file again; discard that row and import the authorisation under another series and number; import the first file once more | `201` each | Imported again (`rowCount` 1, nothing skipped); imported again; skipped (a live row holds the authorisation); the DTE's rows `DESCARTADA`, `DESCARTADA`, `PENDIENTE`; as the owner role a row beside discarded twins only is accepted, one with a live twin's authorisation refused by `dte_import_row_authorization_uq`, and a discarded row taken back to `PENDIENTE` refused by the row's guard (a discard is final) | api |
| TC-INT-002-11 | An annulment by authorisation reaches a stored row only under its own NIT (Claude's choice 2026-11-28) | A stored `VIGENTE` row with an authorisation | A file row of another NIT with that authorisation, `ANULADO`; then one of the same NIT with that authorisation under another series and number, `ANULADO` | `201` each | The first skipped, `annulledCount` 0, the stored row `VIGENTE` at its version, no `dte_import_row.sat_annulled`; the second skipped and the stored row `ANULADO` with one `sat_annulled` event | api |
| TC-INT-002-12 | An XML load with lines (revision 17-rest, BR-INT-009) | none | Two XML rows (`source` `XML`, two `files`), one of three lines (B, B, S) adding to its total, one of one line one cent short, each with `receiverNit` | `201` | `lineCount` 3 and 1 on the rows; `line_count` 4 on the batch; `fileSha256` null; the audit event lists both files' names and SHA-256 and the line count | api |
| TC-INT-002-13 | The lines' checks (E2, E6) | none | Lines on a `CSV` load; `fileSha256` with `XML`; a line's kind `X`; 201 lines; 201 rows; a load of 2 001 lines; lines two cents short of the total | `400 VALIDATION_FAILED` on each path; `422 INT_DTE_LINES_MISMATCH` with `row`, `expected`, `actual` | Nothing saved | api |
| TC-INT-002-14 | Lines attached to a stored row (A4) and a conflict (A5) | A CSV import of DTEs D1, D2, D3; D3 then recorded | An XML load of D1 (same data), D2 with another total, D3 | `201` | D1 `attached` with its lines, its version and its batch's raised, `receiverNit` set; D2 in `conflicts` with `fields` `["total"]`, unchanged; D3 skipped, unchanged; a second XML load of D1 skips it (it has lines) | api |
| TC-INT-002-15 | The database keeps the lines (BR-INT-009) | A row with lines; a row without | As the owner role: a line inserted into the first in a later transaction; a line updated or deleted; `line_count` changed from 3 to 2, or set on a row no longer pending (discarded); a row whose lines add to its total less 2 cents; `receiver_nit` changed once set; a stored row given lines by no import (its batch's version not raised); a batch whose `line_count` is not its rows' lines; the lines truncated | The database refuses each | The guards and the deferred check name the failure | api |
| TC-INT-002-16 | An XLSX and an XML on screen | The accountant; an XLSX fixture built by the spec of six DTEs (the CSV fixture's), two XML fixtures | "Importar archivo de SAT" with each | The preview as for the CSV; the XML's lines counted; the batch's page | `finally` discards the rows | e2e |
