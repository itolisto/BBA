### UC-INV-016: Ask to upload a product's photo

**Goal:** The logistics manager gets the links to send a product's photo and its thumbnail to the file store.

**Description:** The first of the two calls of an upload (`API_CONVENTIONS.md`, section 10; ADR-0019). The web reads the file the user picked, makes the thumbnail in the browser (at most 240 px on its longest side, JPEG), and declares the type and size of both; the server checks them against BR-INV-019 and answers one `uploadId` with a presigned `PUT` per part, valid 15 minutes. The browser then sends each file straight to the store and confirms (UC-INV-017). Nothing on the product changes here. Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Cambiar foto" (or "Agregar foto") on the product's page, then a file chosen |

**Preconditions:** Permission `product.update`.

**Postconditions (Success):** Two `stored_file` rows `PENDING` (the photo and the thumbnail, one `uploadId`), owned by the product, asked by this person, expiring 15 minutes after the clock. No audit event (nothing is attached; the confirm is audited).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `loadPhoto62` L13393 (the file input L13403). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the product's page, "Agregar foto" (no photo) or "Cambiar foto", and picks a file |
| 2 | Web | Refuses a type other than JPEG, PNG or WebP or a file over 10 MB before sending (the API checks again); draws the thumbnail on a canvas (white background, longest side 240 px, never enlarged, JPEG at quality 0.8, at quality 0.6 when it is over 200 KB) |
| 3 | Web | Sends `POST /api/v1/products/{id}/photo/uploads` with both parts' type and size |
| 4 | System | Checks `product.update`; finds the product; checks each part's declared type and size (BR-INV-019) |
| 5 | System | Through `platform.api.files.FileStorage`: writes the two rows `PENDING` and signs a `PUT` for each key (`t/<tenant>/product-photo/<product id>/<file id>`), with the `Content-Type` and the `Content-Length` signed |
| 6 | System | Answers `201` with `uploadId`, `expiresAt` and, per part, `url` and `headers` |
| 7 | Web | Sends each file with a `PUT` to its `url` and the `headers`, then confirms (UC-INV-017) |

#### Error Flows

**E1: No permission** (at Step 4) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |
| 2 | Web | The page offers no photo action without `product.update` |

**E2: Not found** (at Step 4) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID: `404` |

**E3: A type or a size not allowed** (at Step 4) `FILE_TYPE_NOT_ALLOWED`, `FILE_TOO_LARGE` (BR-INV-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The photo's type is not `image/jpeg`, `image/png` or `image/webp`: `422 FILE_TYPE_NOT_ALLOWED` with `params.part` `photo` and `params.allowed`; the thumbnail's is not `image/jpeg`: the same with `part` `thumbnail` |
| 2 | System | The photo over 10 000 000 bytes, or the thumbnail over 200 000: `422 FILE_TOO_LARGE` with `params.max` and `params.part` |
| 3 | Web | Says it under the photo ("Seleccione JPG, PNG o WebP de hasta 10 MB.") |

**E4: The body** (at Step 4) [api] `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A part missing (`REQUIRED`), a size below 1 (`OUT_OF_RANGE`), an unknown field (`UNKNOWN_FIELD`): `400` with the field errors |

#### Alternative Flows

**A1: An inactive product, or a service** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Allowed: the photo is data of the card, whatever the product's state or kind (BR-INV-019) |

**A2: Asked and never confirmed** (after Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The rows stay `PENDING`; an hour past their expiry the nightly housekeeping deletes their objects, if any were sent, and then the rows (ADR-0019) |

#### API Endpoint

`POST /api/v1/products/{id}/photo/uploads`: synchronous. No `If-Match` (nothing on the product changes) and no `Idempotency-Key` (asking again makes another upload, which the clean-up removes if it is never confirmed).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "photo": { "contentType": "image/jpeg", "size": 2481330 }, "thumbnail": { "contentType": "image/jpeg", "size": 18422 } }
```

**Sample Response** `201`

```json
{ "uploadId": "0193d0a0-2b00-7a10-8c01-0000000000u1", "expiresAt": "2026-12-04T16:15:00Z",
  "photo": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u1?X-Amz-…", "headers": { "Content-Type": "image/jpeg" } },
  "thumbnail": { "url": "https://…/t/…/product-photo/…/0193d0a0-…u2?X-Amz-…", "headers": { "Content-Type": "image/jpeg" } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `FILE_TYPE_NOT_ALLOWED` (422), `FILE_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-016-01 | The links (stage 2) | A product | Both parts declared JPEG | `201` | Two rows `PENDING` with the declared type and size, the asker and an expiry 15 minutes after the clock; each key starts `t/<tenant>/product-photo/<product>/`; each `url` signs `content-type` and `content-length`; a `PUT` of the declared bytes to each is accepted by the store; no audit event | api |
| TC-INV-016-02 | Types and sizes refused (stage 2) | A product | The photo `text/html`; the photo `application/pdf` (the store reads PDF since slice T-SUP, the photo never takes one); the thumbnail `image/png`; the photo 10 000 001 bytes; the thumbnail 200 001 | `422 FILE_TYPE_NOT_ALLOWED` `part` `photo` twice, then `thumbnail`; `422 FILE_TOO_LARGE` `max` 10 000 000 `part` `photo`, then `max` 200 000 `part` `thumbnail` | No row written | api |
| TC-INV-016-03 | The body (stage 2) | A product | No thumbnail; a size 0; an unknown field | `400 VALIDATION_FAILED` | `REQUIRED` on `thumbnail`, `OUT_OF_RANGE` on `photo.size`, `UNKNOWN_FIELD` | api |
| TC-INV-016-04 | Permission, not found and tenant isolation (stage 2) | A product of tenant A; a user of A with `product.read` only | Ask as that user; as a user of B with `product.update`; a random id; `abc` | `403` with `params.permission` `product.update`; `404 RESOURCE_NOT_FOUND` three times | No row written | api |
