-- A catalogue node's sales account per branch. Owning module: inventory. Implements: BR-INV-015 as revised (T-PRICE stage 4, the
-- user's answer R-21 b of 2026-12-08, provisional until the accountant answers; D3 narrowed), BR-SAL-014 as revised, BR-TRE-007 as
-- widened; UC-INV-012 (the node's branch accounts listed), UC-INV-014 (set with the node, `branchSalesAccounts`), UC-SAL-003 (a sale
-- line's credit account at the sale's branch).
--
-- 1. item_class_branch_account: one row per node and branch, naming the sales account an item under the node posts to when it is
--    sold at that branch (walking up from the item's nearest node, a node's branch account before its own sales account). The
--    node's change (UC-INV-014) sends the whole set; the application deletes the rows removed or whose account changes and inserts
--    the new ones, leaving a row that stays as it was untouched, so the guard checks only a newly named account (V20261202120000's
--    stance). A row is never updated: no `version` or `updated_*` (db/CLAUDE.md, "Standard columns"); the node's own version and
--    audit event carry who and when. Departure from T-PRICE's list, which granted UPDATE: none is granted, and the guard refuses
--    one.
-- 2. item_class_branch_account_guard: the account is a controlled one, as a node's own sales account (`item_account_controlled`
--    with the SALES role, the clauses of V20261202120000 guard 1).
-- 3. system_account_item_guard and bank_account_item_guard (V20261202120000 guards 2 and 3) are replaced by CREATE OR REPLACE,
--    their triggers kept, to look in the new table too: a role other than SALES, and a bank account's ledger account, cannot name an
--    account a node names for a branch. Their text is restated whole with the one added EXISTS each; nothing else changes.
--    The pair keeps V20261202120000's stance on races: a guard locks nothing on the other side; the application closes the race
--    (a system role's change takes the account FOR NO KEY UPDATE, a node's change takes it FOR SHARE).
--
-- Lock order: the application takes the node `FOR NO KEY UPDATE` (UC-INV-014), then each newly named branch `FOR SHARE`
-- (`org.api.Dimensions`), then each named account `FOR SHARE` (`ItemAccountRules`), each in id order, then deletes and inserts the
-- rows that change. A sale reads the rows plainly with its items' accounts
-- (`JdbcItemAccounts.posting`), as it reads a node's own accounts.

CREATE TABLE item_class_branch_account (
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  node_id           uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  sales_account_id  uuid        NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  -- Null only for a seeded row, as item_class's own.
  created_by        uuid,
  -- One account per node and branch; also the node's foreign key index and the posting's lookup by node.
  CONSTRAINT item_class_branch_account_pk PRIMARY KEY (tenant_id, node_id, branch_id),
  CONSTRAINT item_class_branch_account_node_fk FOREIGN KEY (tenant_id, node_id) REFERENCES item_class (tenant_id, id),
  CONSTRAINT item_class_branch_account_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT item_class_branch_account_account_fk FOREIGN KEY (tenant_id, sales_account_id) REFERENCES account (tenant_id, id)
);

-- The foreign keys' indexes (db/CLAUDE.md), and the guards' reads by account (system_account_item_guard, bank_account_item_guard,
-- `ItemControlledAccounts`).
CREATE INDEX item_class_branch_account_branch_idx ON item_class_branch_account (tenant_id, branch_id);
CREATE INDEX item_class_branch_account_account_idx ON item_class_branch_account (tenant_id, sales_account_id);

-- 2 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION item_class_branch_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'item_class_branch_account: a row is replaced (deleted and inserted), never updated'
      USING ERRCODE = 'check_violation';
  END IF;
  IF public.item_account_controlled(NEW.tenant_id, NEW.sales_account_id, 'SALES') THEN
    RAISE EXCEPTION 'item_class_branch_account %: its sales account is a controlled account (BR-INV-015)', NEW.node_id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER item_class_branch_account_guard_tg BEFORE INSERT OR UPDATE ON item_class_branch_account
  FOR EACH ROW EXECUTE FUNCTION item_class_branch_account_guard();
CREATE TRIGGER item_class_branch_account_no_truncate_tg BEFORE TRUNCATE ON item_class_branch_account
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE item_class_branch_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE item_class_branch_account FORCE ROW LEVEL SECURITY;
CREATE POLICY item_class_branch_account_isolation ON item_class_branch_account
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, DELETE ON item_class_branch_account TO bba_app;
GRANT INSERT (tenant_id, node_id, branch_id, sales_account_id, created_at, created_by) ON item_class_branch_account TO bba_app;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION system_account_item_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.account_id IS NULL
     OR (TG_OP = 'UPDATE' AND NEW.account_id IS NOT DISTINCT FROM OLD.account_id AND NEW.role = OLD.role) THEN
    RETURN NEW;
  END IF;
  IF (NEW.role <> 'INVENTORY' AND (
        EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.inventory_account_id = NEW.account_id)
        OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.inventory_account_id = NEW.account_id)))
     OR (NEW.role <> 'SALES' AND (
        EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.sales_account_id = NEW.account_id)
        OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.sales_account_id = NEW.account_id)
        -- T-PRICE stage 4 (R-21 b): a node's sales account for a branch.
        OR EXISTS (SELECT 1 FROM public.item_class_branch_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.sales_account_id = NEW.account_id)))
     OR (NEW.role <> 'COST_OF_SALES' AND (
        EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.cost_account_id = NEW.account_id)
        OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.cost_account_id = NEW.account_id))) THEN
    RAISE EXCEPTION 'system_account %: the account is held by a catalogue node or a product (BR-INV-015)', NEW.role
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION bank_account_item_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND NEW.ledger_account_id IS NOT DISTINCT FROM OLD.ledger_account_id THEN
    RETURN NEW;
  END IF;
  IF EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.inventory_account_id = NEW.ledger_account_id)
     OR EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.sales_account_id = NEW.ledger_account_id)
     OR EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.cost_account_id = NEW.ledger_account_id)
     OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.inventory_account_id = NEW.ledger_account_id)
     OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.sales_account_id = NEW.ledger_account_id)
     OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.cost_account_id = NEW.ledger_account_id)
     -- T-PRICE stage 4 (R-21 b): a node's sales account for a branch.
     OR EXISTS (SELECT 1 FROM public.item_class_branch_account b
                 WHERE b.tenant_id = NEW.tenant_id AND b.sales_account_id = NEW.ledger_account_id)
     -- The group of an inventory account: a sibling of the ledger account (itself included) a node or a product names as inventory.
     OR EXISTS (
       SELECT 1 FROM public.account l
         JOIN public.account s ON s.tenant_id = l.tenant_id AND s.parent_id = l.parent_id
        WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.ledger_account_id
          AND (EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = s.tenant_id AND c.inventory_account_id = s.id)
               OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = s.tenant_id AND p.inventory_account_id = s.id))) THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is a catalogue node''s or a product''s controlled account (BR-INV-015)',
      NEW.name USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
