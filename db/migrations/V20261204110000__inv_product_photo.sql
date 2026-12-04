-- A product's photo and its thumbnail (slice 12a-3; UC-INV-017, UC-INV-018, BR-INV-019; ADR-0019).
--
-- The two files are `platform`'s `stored_file` rows, named by composite foreign keys (the file store's register is the lower
-- module's table, read here). Both are set together or neither. A deferred check proves, whoever writes the product, that the files
-- it names are attached, the product's own, of the purpose `product-photo`, the parts `photo` and `thumbnail` of one upload: the
-- application attaches them and releases the former ones in the same transaction as it changes the product (`ProductPhotoService`),
-- so the product never names a file the purge may take (db review of 2026-12-04, W4).

ALTER TABLE product
  ADD COLUMN photo_file_id      uuid,
  ADD COLUMN photo_thumbnail_id uuid,
  ADD CONSTRAINT product_photo_file_fk FOREIGN KEY (tenant_id, photo_file_id) REFERENCES stored_file (tenant_id, id),
  ADD CONSTRAINT product_photo_thumbnail_fk FOREIGN KEY (tenant_id, photo_thumbnail_id) REFERENCES stored_file (tenant_id, id),
  ADD CONSTRAINT product_photo_pair_ck CHECK ((photo_file_id IS NULL) = (photo_thumbnail_id IS NULL));

-- Serve the foreign keys: a purge's DELETE of a stored file checks that no product names it (db review of 2026-12-04, W4). Partial:
-- most products have no photo.
CREATE INDEX product_photo_file_idx ON product (tenant_id, photo_file_id) WHERE photo_file_id IS NOT NULL;
CREATE INDEX product_photo_thumbnail_idx ON product (tenant_id, photo_thumbnail_id) WHERE photo_thumbnail_id IS NOT NULL;

CREATE FUNCTION product_photo_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  photo public.stored_file%ROWTYPE;
  thumbnail public.stored_file%ROWTYPE;
BEGIN
  IF NEW.photo_file_id IS NULL THEN
    RETURN NULL;
  END IF;
  SELECT * INTO photo FROM public.stored_file f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.photo_file_id;
  SELECT * INTO thumbnail FROM public.stored_file f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.photo_thumbnail_id;
  IF photo.status IS DISTINCT FROM 'ATTACHED' OR thumbnail.status IS DISTINCT FROM 'ATTACHED'
     OR photo.purpose <> 'product-photo' OR thumbnail.purpose <> 'product-photo'
     OR photo.owner_id <> NEW.id OR thumbnail.owner_id <> NEW.id
     OR photo.part <> 'photo' OR thumbnail.part <> 'thumbnail'
     OR photo.upload_id <> thumbnail.upload_id THEN
    RAISE EXCEPTION 'product: % names a photo that is not its own attached upload', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER product_photo_check_tg AFTER INSERT OR UPDATE OF photo_file_id, photo_thumbnail_id ON product
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.photo_file_id IS NOT NULL) EXECUTE FUNCTION product_photo_check();

GRANT UPDATE (photo_file_id, photo_thumbnail_id) ON product TO bba_app;
