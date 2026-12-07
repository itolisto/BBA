-- The purchase presentation of an item, slice 12c stage 2. Owning module: inventory. Implements: UC-INV-001, UC-INV-002, UC-INV-004
-- and UC-INV-005 as revised by slice 12c (list approved by the user 2026-12-07); BR-INV-016 (an item's purchase presentation: one per
-- item, c-60 a; a factor from 1 to 100 000; UNIDAD is 1; none on a SERVICIO; a change reaches new purchase lines only).
--
-- 1. `product.purchase_presentation`: UNIDAD, DOCENA, CAJA or PAQUETE (V136's list, L13403), default UNIDAD.
-- 2. `product.units_per_presentation`: the base units in one presentation, 1 to 100 000, default 1; UNIDAD forces 1
--    (`product_presentation_unit_ck`) and a SERVICIO keeps UNIDAD/1 (`product_presentation_service_ck`), so a kind change to
--    SERVICIO sets both back in the same UPDATE (the service's, UC-INV-005 A5).
-- Both may change at any time: a purchase line copies them when it is saved (BR-PUR-008, purchasing's
-- V20261207210200__pur_line_presentation), so no stored line changes with the card.
--
-- Existing rows take the defaults (UNIDAD/1), which every existing check accepts: `ADD COLUMN ... DEFAULT` with a constant is a
-- catalogue-only change in PostgreSQL 11+, no table rewrite; the CHECKs are validated once over the existing rows (the defaults pass).
-- Reads and writes: none beyond the product's own row. No seed data here.

ALTER TABLE product
  ADD COLUMN purchase_presentation  text    NOT NULL DEFAULT 'UNIDAD',
  ADD COLUMN units_per_presentation integer NOT NULL DEFAULT 1;

ALTER TABLE product
  ADD CONSTRAINT product_purchase_presentation_ck
    CHECK (purchase_presentation IN ('UNIDAD', 'DOCENA', 'CAJA', 'PAQUETE')),
  ADD CONSTRAINT product_units_per_presentation_ck CHECK (units_per_presentation BETWEEN 1 AND 100000),
  ADD CONSTRAINT product_presentation_unit_ck CHECK (purchase_presentation <> 'UNIDAD' OR units_per_presentation = 1),
  ADD CONSTRAINT product_presentation_service_ck
    CHECK (kind = 'PRODUCTO' OR (purchase_presentation = 'UNIDAD' AND units_per_presentation = 1));

GRANT INSERT (purchase_presentation, units_per_presentation) ON product TO bba_app;
GRANT UPDATE (purchase_presentation, units_per_presentation) ON product TO bba_app;
