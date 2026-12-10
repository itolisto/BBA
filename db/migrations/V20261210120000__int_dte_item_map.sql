-- A supplier's item equivalences (slice 17-rest stage 4). Owning module: integrations (package integrations.dte). Implements:
-- BR-INT-010 (one equivalence per key: the issuer's NIT, the DTE line's description and unit normalised, the kind `B`; to one item
-- and a factor of 1 to 100 000), UC-INT-012 (save: insert or replace the item and factor), UC-INT-013 (list), UC-INT-014 (remove),
-- UC-INT-011 (a row's lines resolved through it).
--
-- dte_item_map: a configuration row, not a document. A save inserts the key's row at version 1 or replaces its item and factor
-- with the version one up; a removal is a hard DELETE (granted, as product_price_tier's), the audit event keeping what it was.
-- The guard freezes the id, the tenant, the key and the creation, and wants the version one up on every update. The key's texts
-- are the server's normalisation (BR-INT-010: upper case, no accents, every run of characters other than letters and digits one
-- space, trimmed), so the checks only bound them: the description key 1 to 200 characters, the unit key 0 to 40, neither with
-- surrounding or doubled spaces nor lower-case letters. Whether the item is an active PRODUCTO for purchase is the application's
-- check under the product's FOR SHARE (UC-INT-012 E4): an item that later becomes unavailable keeps its equivalence, which is then
-- not used (UC-INT-011 A1), so the database never refuses on it.
--
-- Indexes: the unique key (tenant_id, issuer_nit, description_key, unit_key, kind) serves UC-INT-011's lookup of a row's keys
-- under its issuer, UC-INT-012's lock of the key and UC-INT-013's `nit` filter; dte_item_map_product_idx (tenant_id, product_id)
-- the foreign key to product and UC-INT-013's `productId` filter. UC-INT-013's default order (updated_at descending, then id)
-- sorts the tenant's rows (hundreds to a few thousand), stated in the use case, no index of its own.
--
-- Lock order (UseCase-INT.md, "Lock order", "The item map"): the key's row (FOR NO KEY UPDATE, or the insert's unique key), then
-- the product FOR SHARE through purchasing.api.PurchasableProducts. A removal deletes by id and version and locks nothing else.
--
-- Reviewed by the db-reviewer (2026-12-10): PASS. The cross-module foreign key's FOR KEY SHARE is compatible with every product
-- update (no grant on its id or tenant, products never deleted); the default order's sort without an index is the use case's
-- stated choice.

CREATE TABLE dte_item_map (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  issuer_nit       text        NOT NULL CONSTRAINT dte_item_map_issuer_nit_ck CHECK (issuer_nit ~ '^[1-9][0-9]{0,11}[0-9K]$'),
  description_key  text        NOT NULL CONSTRAINT dte_item_map_description_key_ck
                                 CHECK (char_length(description_key) BETWEEN 1 AND 200 AND description_key = btrim(description_key)
                                        AND description_key !~ '  ' AND description_key = upper(description_key)),
  unit_key         text        NOT NULL CONSTRAINT dte_item_map_unit_key_ck
                                 CHECK (char_length(unit_key) <= 40 AND unit_key = btrim(unit_key) AND unit_key !~ '  '
                                        AND unit_key = upper(unit_key)),
  kind             text        NOT NULL CONSTRAINT dte_item_map_kind_ck CHECK (kind = 'B'),
  product_id       uuid        NOT NULL,
  factor           integer     NOT NULL CONSTRAINT dte_item_map_factor_ck CHECK (factor BETWEEN 1 AND 100000),
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid        NOT NULL,
  version          bigint      NOT NULL DEFAULT 1,
  CONSTRAINT dte_item_map_key_uq UNIQUE (tenant_id, issuer_nit, description_key, unit_key, kind),
  CONSTRAINT dte_item_map_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX dte_item_map_product_idx ON dte_item_map (tenant_id, product_id);

-- Inserted at version 1; id, tenant, key and creation never change; the version goes up by one (as margin_light_rule).
CREATE FUNCTION dte_item_map_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'dte_item_map: an equivalence is inserted at version 1 (BR-INT-010)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.issuer_nit <> OLD.issuer_nit
     OR NEW.description_key <> OLD.description_key OR NEW.unit_key <> OLD.unit_key OR NEW.kind <> OLD.kind
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'dte_item_map %: id, tenant, key and creation never change (BR-INT-010)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'dte_item_map %: version goes up by one' , OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER dte_item_map_guard_tg BEFORE INSERT OR UPDATE ON dte_item_map
  FOR EACH ROW EXECUTE FUNCTION dte_item_map_guard();
CREATE TRIGGER dte_item_map_no_truncate_tg BEFORE TRUNCATE ON dte_item_map
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE dte_item_map ENABLE ROW LEVEL SECURITY;
ALTER TABLE dte_item_map FORCE ROW LEVEL SECURITY;
CREATE POLICY dte_item_map_isolation ON dte_item_map
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INT-011 and UC-INT-013 read; UC-INT-012 inserts and replaces (its FOR NO KEY UPDATE needs the UPDATE grant); UC-INT-014 deletes.
GRANT SELECT, DELETE ON dte_item_map TO bba_app;
GRANT INSERT (id, tenant_id, issuer_nit, description_key, unit_key, kind, product_id, factor, created_at, created_by, updated_at,
              updated_by) ON dte_item_map TO bba_app;
GRANT UPDATE (product_id, factor, updated_at, updated_by, version) ON dte_item_map TO bba_app;
