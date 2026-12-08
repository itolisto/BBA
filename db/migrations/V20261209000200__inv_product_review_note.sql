-- An item's review note (slice 12g stage 1, the item master's import; V231 round 6, N-2). Owning module: inventory. Implements:
-- UC-INV-036 (an imported row's note is written with its product), UC-INV-005 (a change may clear it or write it), UC-INV-002 (the
-- product's page shows it); BR-INV-033.
--
-- `product.review_note`: null, or 1 to 500 characters of one line with no outer spaces, the same shape as a product's name. The
-- client's item master marks some rows "REVISAR" with the reason (a nonstandard barcode, an incomplete unit, ...): the import keeps
-- that reason on the item so someone looks at it, and whoever changes the item clears it once seen. Nothing posts or refuses on it.
-- No index: no query filters or sorts by it.
--
-- Adding a nullable column with no default rewrites no row; the check is validated by one scan of `product` (every value null),
-- all under the ALTER's ACCESS EXCLUSIVE lock, short at this size.

ALTER TABLE product
  ADD COLUMN review_note text,
  ADD CONSTRAINT product_review_note_ck
    CHECK (btrim(review_note) = review_note AND char_length(review_note) BETWEEN 1 AND 500 AND review_note !~ '[\x01-\x1f\x7f-\x9f]');

-- The product's grants are per column: the import writes the note with the product, a change may write or clear it.
GRANT INSERT (review_note) ON product TO bba_app;
GRANT UPDATE (review_note) ON product TO bba_app;
