### UC-ORG-002: Change the company profile

**Goal:** The administrator records the company's legal name, trade name, NIT, fiscal address and DTE email.

**Description:** A merge patch of the profile. The first save inserts the row (`If-Match: "0"`) and must bring the legal name, the NIT and the fiscal address; later saves send only what changed. The tenant's name (`UseCase-AUTH.md`) never changes here.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Edits "Empresa" and clicks "Guardar" |

**Preconditions:** Permission `company.update`.

**Postconditions (Success):** The profile holds the values, `version` one higher (1 after the first save); an `audit_event` `company.update` (entity type `company_profile`) holds the changed fields before and after.

**Rules:** BR-ORG-002, BR-ORG-006, BR-APR-005

**Revision UX-28 (designed 2026-12-21; the user's decision UX-28; BR-ORG-006; not built; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** the merge patch also takes `vatRegime` (`GENERAL_12`, `PEQUENO`, `EXENTO`) and `isrRegime` (`UTILIDADES`, `OPCIONAL_SIMPLIFICADO`, `EXENTO`). Neither is required on the first save (both stay `null`); once a regime is set it can change to another value of its list but not be cleared. The values are checked at step 3, every change is in the audit event's before and after (the fields `vatRegime` and `isrRegime` join `nit` and the rest), and nothing else in the system reads them yet. The web's "Régimen fiscal" card has its own "Guardar" through this same endpoint.

**Prototype:** V136 `VISTAS.fel` L3110 ("NIT emisor", "Correo para DTE"), `VISTAS.configEnt` L3773 ("Nombre de empresa"). Differences: a permission, an audit event, a stale save refused.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Changes fields on "Empresa" and clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/company` with the changed fields and `If-Match` the version it read (the web sends the header itself: the path has no id) |
| 3 | System | Validates the body: `legalName` 1 to 200 characters, `fiscalAddress` 1 to 300, both trimmed, single line and not `null`; `tradeName` at most 200 and `dteEmail` at most 254 with one `@` and a dot after it, both `null` to clear; `nit` a NIT, normalised (BR-SUP-007: digits and K, upper case, without punctuation or leading zeros) |
| 4 | System | Locks the profile's row (`FOR UPDATE`) and checks the version (0 with no row) |
| 5 | System | In one transaction: inserts the row (no row) or updates it where the version matches, raising the version, and inserts the `audit_event` `company.update` |
| 6 | System | Answers `200` with the profile (as UC-ORG-001) and the new `ETag` |
| 7 | Web | Shows "Datos de la empresa guardados" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `company.update` |
| 2 | Web | The menu offers "Empresa" only with it; its address opens the no-access page without it |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A blank or `null` `legalName`, `fiscalAddress` or `nit` gives `REQUIRED`; over-long text `TOO_LONG` with `max`; a control character or a line break, or an email without its shape, `INVALID_FORMAT`; any other field `UNKNOWN_FIELD`. Every error in one answer |

**E3: Not a NIT** (at Step 3) `VALIDATION_FAILED` (BR-ORG-002, BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A letter other than a final K, or fewer than 2 or more than 13 characters left: `INVALID_FORMAT` on `nit` |

**E4: The first save without its required fields** (at Step 4) [api] `VALIDATION_FAILED` (BR-ORG-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row yet and the body lacks `legalName`, `nit` or `fiscalAddress`: `REQUIRED` on each missing one; nothing is written |

**E5: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The version sent is not the stored one (0 with no row). Two first saves at once: the second waits on the unique tenant key, inserts nothing and answers `412` too. `params.current` holds the version |
| 2 | Web | Says someone else changed the profile, reads it again for its version and keeps the form's values for the user to review and save again |

**E6: Missing or malformed `If-Match`** (at Step 2) [api] `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Missing: `428`. Not a quoted number: `400` with `INVALID_FORMAT` on `If-Match` |

**E7: A regime outside its list, or cleared** (at Step 3) [api] `VALIDATION_FAILED` (BR-ORG-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A value outside the list: `NOT_ALLOWED_VALUE` on `vatRegime` or `isrRegime` with `allowed`; `null` on a regime that is already set: `NOT_ALLOWED_VALUE` too. Every error in one answer; nothing is written |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body repeats the stored values (or is `{}` on a saved profile): `200` with the profile as it is, the same version, no audit event. The version is still checked |

#### API Endpoint

`PATCH /api/v1/company`: synchronous, JSON merge patch. **`If-Match` required** (`"0"` before the first save). `Idempotency-Key` not used (guarded by the version).

**Sample Request** `If-Match: "1"`

```json
{ "tradeName": "ASTRA Demo", "dteEmail": "dte@example.test" }
```

**Sample Response** `200`, `ETag: "2"`: the profile as in UC-ORG-001.

**Error codes:** `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ORG-002-01 | Save on screen | The administrator on "Empresa" | Change the trade name, "Guardar" | Notice; the field keeps the value after a reload | | e2e |
| TC-ORG-002-02 | First save, then a change | A new company | `PATCH` with `If-Match: "0"` and the three required fields; then `If-Match: "1"` with the trade name | `200`, `ETag: "1"`, then `"2"` | The row holds the values; `updatedBy` the caller; the tenant's name unchanged | api |
| TC-ORG-002-03 | Audit event | A saved profile | Change the NIT | `200` | One `audit_event` `company.update`, entity type `company_profile`, `before` and `after` holding `nit` only | api |
| TC-ORG-002-04 | NIT normalised and refused | none | `"nit": "001234567-k"`; `"nit": "12A4"`; `"nit": "1"` | `1234567K` stored; `400` twice | `INVALID_FORMAT` on `nit` | api |
| TC-ORG-002-05 | Invalid body and the first save's required fields | A new company | `{ "legalName": "Demo" }` with `"0"`; a name of 201 characters; `"dteEmail": "sin-arroba"`; `"active": true` | `400 VALIDATION_FAILED` | `REQUIRED` on `nit` and `fiscalAddress`; `TOO_LONG`; `INVALID_FORMAT`; `UNKNOWN_FIELD`; nothing written | api |
| TC-ORG-002-06 | Stale `If-Match` gives 412 | A profile at version 2 | `If-Match: "1"`; a new company with `If-Match: "1"`; two first saves at once | `412 VERSION_CONFLICT` | `params.current` 2, then 0; of the two first saves one wins and the other answers `412`; no audit event for a refusal | api |
| TC-ORG-002-07 | Missing `If-Match` | none | No header | `428 VERSION_REQUIRED` | | api |
| TC-ORG-002-08 | Nothing changes | A profile at version 1 | The stored trade name again | `200`, `version` 1 | No audit event | api |
| TC-ORG-002-09 | No permission | A user with no permission | `PATCH` | `403 AUTH_FORBIDDEN` | `params.permission` is `company.update` | api |
| TC-ORG-002-10 | Tenant isolation | Profiles in A and B | Save B's | `200` | A's row unchanged | api |
| TC-ORG-002-11 | The database keeps the row | A saved profile | As the owner role: a second row for the tenant; a NIT with a leading zero; the tenant changed | Each refused | BR-ORG-002 holds without the application | api |
| TC-ORG-002-12 | Set and change the regimes (revision UX-28) | A saved profile with no regime | `PATCH` `GENERAL_12` and `UTILIDADES`; then `OPCIONAL_SIMPLIFICADO`; then `"vatRegime": "NO_APLICA"`; then `"isrRegime": null` | `200`, `200`, `400`, `400` | The audit events hold the regimes before and after; `NOT_ALLOWED_VALUE` with `allowed` on the last two; the stored values stay | api (designed UX-28, not built) |
| TC-ORG-002-13 | Regimes are not required (revision UX-28) | A new company | The first save with the three required fields only | `200` | `vatRegime` and `isrRegime` stay `null` | api (designed UX-28, not built) |
| TC-ORG-002-14 | "Régimen fiscal" on screen (revision UX-28) | The administrator | Choose a regime on "Empresa", "Guardar" | The notice; the value after a reload | | e2e (designed UX-28, not built) |
