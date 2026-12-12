### UC-INV-018: Remove a product's photo

**Goal:** A product shows no photo any more.

**Description:** Releases the product's photo and thumbnail; the nightly housekeeping deletes them from the store (ADR-0019). Slice 12a-3 (designed 2026-12-04).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Quitar foto" on the product's page, confirmed |

**Preconditions:** Permission `product.update`.

**Postconditions (Success):** The product names no photo, `version` + 1; its two files `RELEASED`; an `audit_event` `product.update` with `photo` (`before` the file's id, `after` `null`).

**Rules:** BR-INV-019, BR-APR-005

**Prototype:** V136 `removePhoto62` L13394 ("Quitar", saved by "Guardar cambios"). Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Quitar foto", then "Quitar" in the confirmation |
| 2 | Web | Sends `DELETE /api/v1/products/{id}/photo` with the `If-Match` of the version it shows |
| 3 | System | Checks `product.update`; locks the product and checks the version |
| 4 | System | Marks its two files `RELEASED`; clears them on the product, `version` + 1; writes the audit event |
| 5 | System | Answers `200` with the product (`photo` `null`) and its `ETag` |
| 6 | Web | Shows "Sin foto"; the notice "Foto quitada." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `product.update` |

**E2: Not found, stale version** (at Step 3) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another tenant's product, a random id, not a UUID: `404`; a stale `If-Match`: `412` with `params.current`; none: `428` |

#### Alternative Flows

**A1: No photo** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Nothing changes: `200` with the product, the same version, no audit event |

#### API Endpoint

`DELETE /api/v1/products/{id}/photo`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "6"`: the product, with `"photo": null`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-018-01 | Remove on screen (stage 3) | A product created in the second demo company and given a photo through the API (ask, both `PUT`s, confirm) | "Quitar foto", "Quitar" | "Sin foto" on the page, nothing in the list's row | | e2e |
| TC-INV-018-02 | Remove, audit, nothing to remove (stage 2) | A product with a photo | `DELETE`; again with the new version | `200`, `photo` `null`, `version` + 1; then `200`, the same version | The two rows `RELEASED`; one `audit_event` `product.update` with `photo` `before` the id and `after` `null`, none the second time | api |
| TC-INV-018-03 | Version, permission and tenant isolation (stage 2) | A product of tenant A with a photo at version 3 | `If-Match: "2"`; none; as a user of A with `product.read` only; as a user of B | `412` with `params.current` 3; `428`; `403` with `params.permission` `product.update`; `404` | The photo kept | api |
