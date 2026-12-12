### UC-INV-017: Set a product's photo

**Goal:** The photo and the thumbnail just sent become the product's.

**Description:** The second call of an upload (ADR-0019). The server reads each part back from the store, its size and its first bytes, and checks them against what was declared and BR-INV-019; when both pass, it attaches them to the product, releases the photo it had, bumps the product's version and audits the change. Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | The browser has sent both files (UC-INV-016, step 7) |

**Preconditions:** Permission `product.update`; an `uploadId` from UC-INV-016 for this product, asked by this person and not expired.

**Postconditions (Success):** The product names the two files (`photo_file_id`, `photo_thumbnail_id`), `version` + 1; the two rows `ATTACHED`; the files of the photo it had, if any, `RELEASED` (deleted by the nightly housekeeping); an `audit_event` `product.update` with `photo` (`before` and `after`: `null` or the file's id).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `saveTab` L13412 (the pending photo written on "Guardar cambios"). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `PUT /api/v1/products/{id}/photo` with `{ "uploadId": … }` and the `If-Match` of the version it shows |
| 2 | System | Checks `product.update`; locks the product (`FOR UPDATE`) and checks the version |
| 3 | System | Through `FileStorage`: locks the upload's rows and checks that they are this tenant's, this product's and of the purpose `product-photo`, asked by this person, `PENDING` and not expired (the clock) |
| 4 | System | For each part: `HEAD` (it exists; its size is at most the declared one), then the first 16 bytes; their signature (JPEG `FF D8 FF`, PNG `89 50 4E 47 0D 0A 1A 0A`, WebP `RIFF` … `WEBP`) is the declared type's |
| 5 | System | Marks both rows `ATTACHED`; marks the product's former files `RELEASED`; writes the two ids on the product, `version` + 1; writes the audit event |
| 6 | System | Answers `200` with the product (UC-INV-002's shape, `photo` with both links) and its `ETag` |
| 7 | Web | Shows the thumbnail; the notice "Foto guardada." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |

**E2: Not found, stale version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another tenant's product, a random id, not a UUID: `404`; a stale `If-Match`: `412` with `params.current`; none: `428` |
| 2 | Web | On `412` reloads the product and asks the user to pick the file again |

**E3: An upload that cannot be used** (at Step 3) `FILE_UPLOAD_NOT_FOUND` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The `uploadId` is unknown, another tenant's, another product's, asked by another person, expired, or already attached or released: `422 FILE_UPLOAD_NOT_FOUND`; nothing changes |
| 2 | Web | "La carga de la foto venció. Elija el archivo de nuevo." |

**E4: A part not in the store** (at Step 4) `FILE_NOT_UPLOADED` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part was never sent (or the store refused it): `422 FILE_NOT_UPLOADED` with `params.part`; the part that was sent is deleted from the store at once; nothing is attached |

**E5: Bytes that are not what was declared** (at Step 4) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-INV-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part's first bytes are not the declared type's signature: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` and `params.allowed`; a part larger than declared (a store that does not enforce the signed length): `422 FILE_TOO_LARGE` with `params.part` and `params.max`. Both objects are deleted from the store at once; nothing is attached; the rows stay `PENDING` until the clean-up |

**E6: The body** (at Step 2) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `uploadId` missing (`REQUIRED`) or not a UUID (`INVALID_FORMAT`), an unknown field (`UNKNOWN_FIELD`): `400` |

**E7: The store does not answer** (at Step 4) [api] `SERVICE_UNAVAILABLE` (ADR-0019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The store fails or does not answer within its timeouts (3 s an attempt, 8 s in all): `503` with `Retry-After: 5`; nothing is attached, the upload stays usable until it expires |
| 2 | Web | The generic text of `SERVICE_UNAVAILABLE` under the file; "Guardar foto" asks for a new upload (the one asked stays until the clean-up) |

#### Alternative Flows

**A1: The product had a photo** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its two files become `RELEASED`; the audit's `before` names the former photo |

**A2: The same upload confirmed twice** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The second time the rows are `ATTACHED`: `422 FILE_UPLOAD_NOT_FOUND` (E3); the product is unchanged |

#### API Endpoint

`PUT /api/v1/products/{id}/photo`: synchronous. **`If-Match` required** (the product's version). `Idempotency-Key` not used (guarded by the version and by the upload's single use).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "4"`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1" }
```

**Sample Response** `200`, `ETag: "5"`: the product, with

```json
{ "photo": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u1?X-Amz-…", "thumbnailUrl": "https://…/0193d0a0-…u2?X-Amz-…", "expiresAt": "2026-12-04T16:20:00Z" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `FILE_UPLOAD_NOT_FOUND` (422), `FILE_NOT_UPLOADED` (422), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-017-01 | A photo on screen (stage 3) | A product created in the second demo company (products are never deleted), with no photo | "Agregar foto", a PNG file of 600 × 400; then the thumbnail opened | The thumbnail on the page (240 px wide, drawn in the browser) and in the list; the photo opens at 600 px | The photo removed in `finally` (UC-INV-018) | e2e |
| TC-INV-017-02 | Set, then replace, audit (stage 2) | A product, an upload of a JPEG photo and its thumbnail sent to the store | Confirm; then another upload, confirmed | `200`, `version` + 1 each time | `photo.url` and `photo.thumbnailUrl` answer the bytes that were sent; the first upload's rows `RELEASED` after the second; one `audit_event` `product.update` each, `photo` `before` `null` then the first photo's id | api |
| TC-INV-017-03 | Uploads that cannot be used (stage 2) | Uploads: unknown; of another product; of another tenant's product (asked there); asked by another user of the company; one past its expiry (the clock moved 16 minutes); one already confirmed | Confirm each | `422 FILE_UPLOAD_NOT_FOUND` each time | The product unchanged; no audit event | api |
| TC-INV-017-04 | A part missing (stage 2) | An upload whose photo was sent and thumbnail not | Confirm | `422 FILE_NOT_UPLOADED` `part` `thumbnail` | The photo's object deleted from the store; nothing attached | api |
| TC-INV-017-05 | Bytes that are not an image (stage 2) | An upload declared `image/jpeg` whose `PUT` sent text of the signed length (the store accepts it); another declared `image/png` that sent a JPEG | Confirm each | `422 FILE_TYPE_NOT_ALLOWED` `part` `photo` each time | Both objects of each deleted from the store; the product unchanged | api |
| TC-INV-017-06 | Version and body (stage 2) | A product at version 2 with an upload sent | `If-Match: "1"`; none; `{}`; `{ "uploadId": "abc" }` | `412` with `params.current` 2; `428`; `400` `REQUIRED`; `400` `INVALID_FORMAT` | The upload still `PENDING` | api |
| TC-INV-017-07 | Permission and tenant isolation (stage 2) | A product of tenant A with an upload; a user of A with `product.read` only | Confirm as that user; as a user of B | `403` with `params.permission` `product.update`; `404` | | api |
| TC-INV-017-08 | The store refuses a key outside the tenant (stage 1) | Tenant A bound | `FileStorage` asked to sign, read or delete a key under `t/<B>/` | Refused (an internal error, never a signed URL) | | api |
| TC-INV-017-09 | The clean-up (stage 1) | Rows of one tenant, each with its object: `PENDING` an hour past its expiry, `PENDING` expired less than an hour ago, `PENDING` not expired, `RELEASED` (its upload an hour past its expiry), `ATTACHED` | The purge (`FileStorage.purge`), then the housekeeping's run (`auth`) | The objects and rows of the first and the released gone; the others kept | A `PENDING` row whose object was never sent goes too; a second run removes nothing; a row whose object the store refuses to delete stays for the next run; the housekeeping's report counts the files | api |
| TC-INV-017-10 | The thumbnail in the list (UC-INV-001 as revised; stage 2) | A product with a photo, one without | `GET /products` | `200` | The first's `photo.thumbnailUrl` answers the thumbnail's bytes, `photo.url` `null`, `expiresAt` 15 minutes after the real time; the second's `photo` `null` | api |
| TC-INV-017-11 | The photo's links on the product (UC-INV-002 as revised; stage 2) | A product with a photo; a reader with `product.read` only | `GET /products/{id}` as the reader | `200` | `photo.url` answers the photo's bytes and `photo.thumbnailUrl` the thumbnail's, with the stored type; each key is under `t/<tenant>/`; a product without a photo has `photo` `null` | api |
| TC-INV-017-12 | The store does not answer (stage 2) | An upload asked; the store failing (a test double of the S3 client) | Confirm | `503 SERVICE_UNAVAILABLE` with `Retry-After` | Nothing attached; the rows still `PENDING` | api |
