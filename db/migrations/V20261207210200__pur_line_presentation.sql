-- The presentation of a purchase line, slice 12c stage 2. Owning module: purchasing. Implements: UC-PUR-002, UC-PUR-003, UC-PUR-004,
-- UC-PAY-002 and UC-PAY-003 as revised by slice 12c (list approved by the user 2026-12-07); BR-PUR-008 (an INVENTARIO line copies
-- its item's purchase presentation and factor when it is saved, BR-INV-016, or is in the base unit; the price is per presentation),
-- BR-PUR-006 and BR-PAY-009 (the line's fields).
--
-- On `purchase_order_line` and `supplier_invoice_line`:
-- 1. `presentation` (UNIDAD, DOCENA, CAJA, PAQUETE) and `factor` (1 to 100 000), copied by the service at save; UNIDAD is 1, and an
--    ACTIVO_FIJO or GASTO line is UNIDAD/1. Existing rows take UNIDAD/1 (a constant default: no rewrite for these two).
-- 2. `quantity` keeps its meaning, base units in thousandths, so the stock, the billing checks (`purchase_order_billing_agrees`,
--    `supplier_invoice_stock_agrees`) and every sum over it are unchanged. It must be a whole number of thousandths of a presentation
--    (`..._factor_ck`: quantity % factor = 0).
-- 3. `presentation_quantity`, the presentations the line says (thousandths), generated as quantity / factor: stored, so a reader
--    never divides, and written by no one, so it cannot disagree with the base quantity.
-- 4. `unit_price` becomes the price per presentation, IVA included, and the generated `amount` becomes
--    round(quantity × unit_price / (1000 × factor)) = round(presentation_quantity × unit_price / 1000), half up once per line in
--    exact numeric (ADR-0005). With factor 1 it is the old expression, so every stored amount, total, base and VAT stays the same.
--    `ALTER COLUMN ... SET EXPRESSION` (PostgreSQL 17+) rewrites both tables once; a rewrite fires no trigger, and the amount checks
--    (`..._amount_ck`, `supplier_invoice_line_split_ck`) are validated again over values that did not change.
--
-- The generated columns cannot read each other, so `amount` divides by the factor itself. Nothing else reads `unit_price` as a price
-- per base unit in the database. Reads and writes: none beyond the lines' own rows. No seed data here.

-- 1, 2, 3 ---------------------------------------------------------------------------------------------------------------------------

ALTER TABLE purchase_order_line
  ADD COLUMN presentation text    NOT NULL DEFAULT 'UNIDAD',
  ADD COLUMN factor       integer NOT NULL DEFAULT 1;

ALTER TABLE purchase_order_line
  ADD COLUMN presentation_quantity bigint NOT NULL GENERATED ALWAYS AS (quantity / factor) STORED,
  ADD CONSTRAINT purchase_order_line_presentation_ck CHECK (presentation IN ('UNIDAD', 'DOCENA', 'CAJA', 'PAQUETE')),
  ADD CONSTRAINT purchase_order_line_factor_range_ck CHECK (factor BETWEEN 1 AND 100000),
  ADD CONSTRAINT purchase_order_line_presentation_unit_ck CHECK (presentation <> 'UNIDAD' OR factor = 1),
  ADD CONSTRAINT purchase_order_line_presentation_kind_ck CHECK (kind = 'INVENTARIO' OR (presentation = 'UNIDAD' AND factor = 1)),
  ADD CONSTRAINT purchase_order_line_factor_ck CHECK (quantity % factor = 0);

ALTER TABLE supplier_invoice_line
  ADD COLUMN presentation text    NOT NULL DEFAULT 'UNIDAD',
  ADD COLUMN factor       integer NOT NULL DEFAULT 1;

ALTER TABLE supplier_invoice_line
  ADD COLUMN presentation_quantity bigint NOT NULL GENERATED ALWAYS AS (quantity / factor) STORED,
  ADD CONSTRAINT supplier_invoice_line_presentation_ck CHECK (presentation IN ('UNIDAD', 'DOCENA', 'CAJA', 'PAQUETE')),
  ADD CONSTRAINT supplier_invoice_line_factor_range_ck CHECK (factor BETWEEN 1 AND 100000),
  ADD CONSTRAINT supplier_invoice_line_presentation_unit_ck CHECK (presentation <> 'UNIDAD' OR factor = 1),
  ADD CONSTRAINT supplier_invoice_line_presentation_kind_ck
    CHECK (kind = 'INVENTARIO' OR (presentation = 'UNIDAD' AND factor = 1)),
  ADD CONSTRAINT supplier_invoice_line_factor_ck CHECK (quantity % factor = 0);

-- 4 ---------------------------------------------------------------------------------------------------------------------------------

ALTER TABLE purchase_order_line
  ALTER COLUMN amount SET EXPRESSION AS (round(quantity::numeric * unit_price / (1000::numeric * factor))::bigint);

ALTER TABLE supplier_invoice_line
  ALTER COLUMN amount SET EXPRESSION AS (round(quantity::numeric * unit_price / (1000::numeric * factor))::bigint);

GRANT INSERT (presentation, factor) ON purchase_order_line TO bba_app;
GRANT INSERT (presentation, factor) ON supplier_invoice_line TO bba_app;
