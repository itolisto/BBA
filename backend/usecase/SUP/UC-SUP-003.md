### UC-SUP-003: Request a new supplier

**Goal:** The purchasing assistant records a new supplier and sends it for review.

**Description:** Creates the supplier in PENDIENTE_VALIDACION with the next `PRV` code and opens its first approval round, with the requester as submitter. Saving never makes a supplier usable (BR-SUP-003). **Slice T-SUP** (designed 2026-12-08): the supplier's origin, `LOCAL` (the default) or `EXTERIOR`, chosen here and never changed; a LOCAL supplier has a NIT and the country `GT`, an EXTERIOR one a country other than `GT` and a foreign tax id instead (BR-SUP-022, BR-SUP-007); the ISR and IVA regimes have no default and are required, the IVA regime `NO_APLICA` only for EXTERIOR; the defaults are CHEQUE, 0 days and GTQ (BR-SUP-008 as revised); an EXTERIOR supplier's own payables account may only be the `SUPPLIERS_FOREIGN` role's (BR-SUP-010). Both origins take `PRV` codes (R-3 a).


**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-SUP-001 as widened): the body may carry `bankCode`, a code of the list of banks (see UC-TRE-003), beside `bankName`; an unknown code is `VALIDATION_FAILED` (`NOT_ALLOWED_VALUE`).
| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Nuevo proveedor" on the list, fills the four tabs, "Enviar a revisión" |

**Preconditions:** Permissions `supplier.read` and `supplier.create`.

**Postconditions (Success):** A supplier in PENDIENTE_VALIDACION with its code; round 1 `OPEN` with the `SUBMIT` step by the requester; an `audit_event` `supplier.create` with the code, the legal name and the NIT (since slice T-SUP also the origin, the country and the foreign tax id).

**Rules:** BR-SUP-003, BR-SUP-006, BR-SUP-007, BR-SUP-008, BR-SUP-010, BR-SUP-022, BR-NUM-002, BR-APR-005

**Revision, slice 14a (2026-12-10):** `isrWithheldAccountId` is refused with `REFERENCE_NOT_ALLOWED` unless it is the account the role `ISR_WITHHELD` names (BR-SUP-010 as revised: the supplier's own ISR withheld account is empty or the role's, so one account is paid to SAT); the test is `partners.api.SupplierAccounts` with a new `ISR_WITHHELD` account kind, TC-SUP-003-16.

**Prototype:** `bba37SupplierForm` L7629, `saveSupplier` L7616-7628, `providerDefaults` L7611. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo proveedor": a dialog with the tabs General, Fiscal, Contabilidad, Crédito y pagos, the defaults of BR-SUP-008 filled in; fills it and clicks "Enviar a revisión" |
| 2 | Web | Sends `POST /api/v1/suppliers` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, codes; unknown fields refused); normalises the NIT; checks that each account given is an active posting account of the company and the cost centre an active one, reading them shared, and that the payables and IVA credit accounts stand beside their role's account (BR-SUP-010, `partners.api.SupplierAccounts`) |
| 4 | System | In one transaction: takes the next `PRV` number for the year of today in Guatemala, inserts the supplier with status PENDIENTE_VALIDACION, opens its round (`Approvals.submit`), and inserts the `audit_event` `supplier.create` |
| 5 | System | Answers `201` with the supplier, `Location` and `ETag` |
| 6 | Web | Closes the dialog, shows "Se envió el proveedor a revisión." and opens the supplier's page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.create` |
| 2 | Web | A user without it sees no "Nuevo proveedor" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-SUP-007, BR-SUP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`legalName`, `nit`), `TOO_LONG`, `INVALID_FORMAT` (`nit` not shaped like a NIT, `email`, a UUID), `NOT_ALLOWED_VALUE` (a code outside its list), `OUT_OF_RANGE` (`creditLimit`, `creditDays`), `UNKNOWN_FIELD` (`code`, `status` or an unknown field) |
| 2 | System | Since slice T-SUP (BR-SUP-022, BR-SUP-008): `REQUIRED` on `isrRegime` and `vatRegime` (no default); for `LOCAL`: `REQUIRED` on `nit`, `NOT_ALLOWED_VALUE` on a `foreignTaxId`, on a `country` other than `GT` (`allowed` `["GT"]`) and on `vatRegime` `NO_APLICA`; for `EXTERIOR`: `REQUIRED` on `foreignTaxId` and `country`, `NOT_ALLOWED_VALUE` on a `nit` and on the country `GT`; `INVALID_FORMAT` on a `country` that is not two letters and on a `foreignTaxId` empty, over 30 or with another character once normalised |
| 3 | Web | Shows each error under its field and moves to the first tab with one |

**E3: NIT already used** (at Step 4) `VALIDATION_FAILED` (BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another supplier of the company has the same normalised NIT (leading zeros ignored since 2026-11-24), in any status: field error `NOT_UNIQUE` on `nit`. Two requests at once with one NIT: the unique index refuses the second the same way. No number is taken |
| 2 | Web | Shows "Ya existe otro proveedor con ese NIT." under the field (the area's translation of `NOT_UNIQUE` on `nit`) |
| 3 | System | Since slice T-SUP: for an EXTERIOR supplier, another supplier of the company with the same country and normalised foreign tax id: `NOT_UNIQUE` on `foreignTaxId`; the unique `supplier_foreign_tax_id_uq` refuses the second of two at once the same way (the two unique violations told apart by the constraint's name). No number is taken |
| 4 | Web | "Ya existe otro proveedor de ese país con esa identificación." under the field |

**E4: An account or the cost centre cannot be used** (at Step 3) `VALIDATION_FAILED` (BR-SUP-006, BR-SUP-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id that is not an account or cost centre of the company: `REFERENCE_NOT_FOUND`; a grouping account: `REFERENCE_NOT_ALLOWED`; an inactive account or cost centre: `REFERENCE_INACTIVE`; a payables account that is not the `SUPPLIERS` role's account or beside it (same parent), or an IVA credit account that is not the `VAT_CREDIT` role's account itself (one beside it is refused since 2026-11-24), or either named by another system role or held by a bank account (active or not), or either while its role names no account: `REFERENCE_NOT_ALLOWED` on `payablesAccountId` or `vatCreditAccountId` (BR-SUP-010). Since slice T-SUP: an EXTERIOR supplier's payables account other than the `SUPPLIERS_FOREIGN` role's account itself, and a LOCAL supplier's naming that account (another role's): `REFERENCE_NOT_ALLOWED` on `payablesAccountId` |
| 2 | Web | The payables picker offers only what BR-SUP-010 allows (the role's account and its active posting siblings, none named by another role, none a bank account's ledger account the user may list), plus the supplier's current account so an edit keeps it; without the system accounts it offers every active posting account and the refusal is shown under the field (added 2026-11-23). The IVA credit account has no picker (2026-11-24): the dialog shows "Cuenta del sistema: <code> <name>" (or that the company has none) and sends nothing; a supplier saved before with an own IVA credit account keeps a picker that offers only that account, so it can be cleared back to the system account |

**E5: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No `Idempotency-Key` header, or one that is not a UUID: `400 VALIDATION_FAILED` with the field error on `Idempotency-Key`. The same key with the same body answers the stored `201` again, with no second supplier and no number taken; with another body `422 IDEMPOTENCY_KEY_REUSED`; while the first is running `409 IDEMPOTENCY_IN_PROGRESS` (`API_CONVENTIONS.md`, section 8) |

**E6: Waited too long for the number** (at Step 4) [api] `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another request holds the `PRV` counter past the lock timeout: nothing is saved, `503` with `Retry-After: 1` (BR-NUM-002) |

#### Alternative Flows

**A1: Without accounts** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The Contabilidad tab shows, under each empty account, the system account that will apply ("Si queda vacía: 211010101 Proveedores Locales…"), read from UC-COA-006 when the user holds `account.read` |

#### API Endpoint

`POST /api/v1/suppliers`: synchronous. **`Idempotency-Key` required** (a number is taken). Body: the fields of the supplier's shape with ids for the references; absent fields take the defaults of BR-SUP-008, as revised by slice T-SUP (`origin` `LOCAL`, `country` `GT` for a LOCAL supplier, `creditDays` 0, `currency` `GTQ`, `paymentMethod` `CHEQUE`, `bankAccountType` `MONETARIA`, `isrWithholdingMode` `NO_APLICA`, `usualPurchaseType` `INVENTARIO`, every mark `false`, `creditLimit` 0); `isrRegime` and `vatRegime` have no default (before slice T-SUP: 30 days, `TRANSFERENCIA`, `UTILIDADES`, `GENERAL_12`).

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "origin": "LOCAL", "legalName": "Distribuidora La Económica, S.A.", "tradeName": "La Económica", "nit": "4587123-6",
  "isrRegime": "UTILIDADES", "vatRegime": "GENERAL_12",
  "products": "Abarrotes y limpieza", "contactName": "Ana Pérez", "email": "ana@laeconomica.example",
  "paymentMethod": "TRANSFERENCIA", "bankName": "Banco Industrial", "bankAccountNumber": "000-123456-7",
  "beneficiary": "Distribuidora La Económica, S.A.", "creditLimit": 2500000, "creditDays": 30 }
```

**Sample Response** `201`, `Location: /api/v1/suppliers/{id}`, `ETag: "1"`: the supplier with `code` `PRV-2026-000005`, `status` `PENDIENTE_VALIDACION`, `nit` `45871236`, `round` `{ "number": 1, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-003-01 | Request on screen | The purchasing assistant of the second demo company | "Nuevo proveedor", fill the General tab and the bank details, "Enviar a revisión" | The notice; the supplier's page with its `PRV` code and "Pendiente de revisión" | The history shows the request by the assistant | e2e |
| TC-SUP-003-02 | Created with defaults | none | The sample request | `201`, `Location`, `ETag: "1"` | Code `PRV-<year>-000001` for a new company; status PENDIENTE_VALIDACION; NIT normalised; the defaults of BR-SUP-008; round 1 `OPEN` with one `SUBMIT` by the caller | api |
| TC-SUP-003-03 | Audit event | none | Create a supplier | `201` | One `audit_event` `supplier.create` with `code`, `legalName`, `nit` in `after` | api |
| TC-SUP-003-04 | Invalid body | none | `{ "nit": "12-AB", "email": "x", "creditDays": 400, "currency": "EUR", "status": "ACTIVO" }` | `400 VALIDATION_FAILED` | `REQUIRED` on `legalName`; `INVALID_FORMAT` on `nit` and `email`; `OUT_OF_RANGE`; `NOT_ALLOWED_VALUE`; `UNKNOWN_FIELD` on `status`; no number taken | api |
| TC-SUP-003-05 | NIT already used, leading zeros ignored | A supplier with NIT `45871236` | `nit` `4587123-6`; `0045871236`; `00-1234567-k`, then `1234567K`; `000`, `0K`, `05`; then two requests at once with a new NIT | `400` with `NOT_UNIQUE` on `nit` twice; `201` with `nit` `1234567K`, then `400`; `400 INVALID_FORMAT` each; of the two, one `201` and one `400` | The series' next number is not skipped; BR-SUP-007 as revised 2026-11-24 | api |
| TC-SUP-003-06 | Accounts and cost centre | A grouping account, an inactive account, an inactive cost centre; the `SUPPLIERS` role named (BR-SUP-010), so its account is accepted as the payables account | Each as the supplier's | `400 VALIDATION_FAILED` | `REFERENCE_NOT_ALLOWED` on the grouping account; `REFERENCE_INACTIVE` twice; an unknown id `REFERENCE_NOT_FOUND` | api |
| TC-SUP-003-07 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one supplier; then `422 IDEMPOTENCY_KEY_REUSED` | One number taken | api |
| TC-SUP-003-08 | No permission | A user with `supplier.read` only | `POST /suppliers` | `403 AUTH_FORBIDDEN` | `params.permission` is `supplier.create` | api |
| TC-SUP-003-09 | The database keeps the shape | As the owner role | Insert a supplier ACTIVO with no round; with code `PRV001`; with NIT `12-3` or `012345` (a leading zero, since 2026-11-24) | The database refuses each | BR-SUP-003 and BR-SUP-007 hold without the application | api |
| TC-SUP-003-10 | The payables account stands beside its role's, the IVA credit account is its role's (BR-SUP-010) | The V41 chart with no role named; then `SUPPLIERS` on 211010101, `VAT_CREDIT` on 112020101, `ISR_WITHHELD` on 112020104, `VAT_DEBIT` on 211010103 | Request with payables 211010101 and with IVA 112020101 (no role yet); then payables 612010109 (outside), 211010103 (beside but another role's), 112020105 (the other group); IVA 112020104 (another role's), 211010104 (the other group), 112020105 (beside: refused since 2026-11-24); then payables 211010101 with IVA 112020101; change its payables to 612010109, then to 211010105, then its IVA to 112020105 (UC-SUP-004) | `400` with `REFERENCE_NOT_ALLOWED` on the field alone each time; `201`; `400`; `200`; `400` | The supplier keeps its version after the refused change; a bank account's ledger account is TC-PAY-003-31 (`treasury` is reachable from `purchasing`'s tests only) | api |
| TC-SUP-003-11 | A supplier from abroad, the regimes and the new defaults (BR-SUP-022, BR-SUP-008 as revised; slice T-SUP) | none | `origin` `EXTERIOR`, `country` `us`, `foreignTaxId` ` ab-12.3/4 `, `vatRegime` `NO_APLICA`, `isrRegime` `NO_RESIDENTE`; a LOCAL body without `isrRegime` and `vatRegime`; a LOCAL body with `vatRegime` `NO_APLICA` | `201` with `origin` `EXTERIOR`, `country` `US`, `foreignTaxId` `AB1234`, `nit` null, `creditDays` 0, `paymentMethod` `CHEQUE`; `400` with `REQUIRED` on both regimes; `400` with `NOT_ALLOWED_VALUE` on `vatRegime` (`allowed` without `NO_APLICA`) | A LOCAL supplier sent without `origin` and `country` is `LOCAL` in `GT`; the `supplier.create` event carries the origin, the country and the foreign tax id | api |
| TC-SUP-003-12 | The identifiers by origin (E2, E3; BR-SUP-022, BR-SUP-007) | An EXTERIOR supplier of `US` with `AB1234` | LOCAL with `foreignTaxId`, with `country` `SV`, without `nit`; EXTERIOR with a `nit`, with `country` `GT`, without `foreignTaxId` and `country`; `country` `USA`; `foreignTaxId` `AB_1`; `origin` `MARTE`; EXTERIOR `US` `AB-1234` again; EXTERIOR `MX` `AB1234`; two EXTERIOR `CA` `ZZ9` at once | `400` with each field's code (`NOT_ALLOWED_VALUE`, `REQUIRED`, `INVALID_FORMAT`; a NIT refused for its format is not also `REQUIRED`); `400` with `NOT_UNIQUE` on `foreignTaxId`; `201` for `MX`; one `201` and one `400` `NOT_UNIQUE` on `foreignTaxId` | No number taken by a refusal | api |
| TC-SUP-003-13 | The database keeps the origin (BR-SUP-022, BR-SUP-008) | A LOCAL and an EXTERIOR supplier | As the owner: a LOCAL row with a `foreign_tax_id`, with `nit` null, with `country` `SV`; an EXTERIOR row with a `nit`, with `country` `GT`; a LOCAL row with `vat_regime` `NO_APLICA`; `country` `usa`; the origin changed; a second EXTERIOR row with the same country and foreign tax id | Each refused (`check_violation`, `unique_violation`) | `supplier_origin_ck`, `supplier_country_ck`, `supplier_vat_regime_origin_ck`, `supplier_foreign_tax_id_uq`, `supplier_guard` | api |
| TC-SUP-003-14 | The payables account by origin (E4; BR-SUP-010 as widened) | The V41 chart; `SUPPLIERS` on 211010101 | EXTERIOR with payables 211010105 while `SUPPLIERS_FOREIGN` names none; then `SUPPLIERS_FOREIGN` on 211010105: EXTERIOR with 211010101, with 211010102 (beside), with 211010105; LOCAL with 211010105 | `400` `REFERENCE_NOT_ALLOWED` on `payablesAccountId`; `400`; `400`; `201`; `400` (another role's account) | An EXTERIOR supplier's own payables account is the role's account itself | api |
| TC-SUP-003-15 | A supplier from abroad on screen (BR-SUP-022, BR-SUP-008 as revised; slice T-SUP) | The purchasing assistant of the second demo company; `SUPPLIERS_FOREIGN` on 211010105 (seed 070) | "Nuevo proveedor" with the regimes left "Por verificar"; then "PE · Proveedor del exterior", the country `us` and a foreign tax id with a hyphen; "Enviar a revisión"; "Editar" | The dialog refuses to send without the regimes; the origin hides the NIT and pre-fills USD, "No residente" and "No aplica", and the payables show the system account 211010105; the page shows the origin, `US` and the id without its hyphen, the account 211010105, and no tab "DTE SAT recibidos"; the edit shows the origin fixed | Nothing is sent while the dialog refuses | e2e |
| TC-SUP-003-16 | The ISR-withheld account is the role's account itself (BR-SUP-010 as revised; slice 14a) | A company whose `ISR_WITHHELD` names 211020204 after a first try with no account | Create a supplier with `isrWithheldAccountId` of 211020204 before the role names it, of 211020201, of 211010101, and of 211020204 after | `400` with `REFERENCE_NOT_ALLOWED` on `isrWithheldAccountId` three times; `201` | | api |
