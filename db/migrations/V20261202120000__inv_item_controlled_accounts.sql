-- The accounts of an item are controlled accounts, in the database. Owning module: inventory. Implements: BR-INV-015 (slice 12a,
-- stage 3: the controlled-account guards), with BR-TRE-007 as widened; UC-INV-004 E6, UC-INV-005 E8, UC-INV-013 E5 and UC-INV-014
-- E8 (the item side, which `ItemAccountRules` answers first as INV_ITEM_ACCOUNT_NOT_ALLOWED), UC-COA-007 E6 (COA_ACCOUNT_HELD with
-- holder ITEM_ACCOUNT, answered first through `ledger.api.ControlledAccounts`), UC-TRE-003 E3 and UC-TRE-004 E3 (a bank account's
-- ledger account, REFERENCE_NOT_ALLOWED first).
--
-- 1. item_account_guard (item_class and product): an account a node or a product newly names as inventory, sales or cost is not
--    named by a system role other than that kind's (INVENTORY, SALES, COST_OF_SALES), is not a bank account's ledger account
--    (active or not), and is not in the group (same parent) of the account the role RECEIVABLES or SUPPLIERS names. Only a newly
--    named account is checked (an insert, or a column that changes), so no row written since stage 1 is frozen by it. The
--    nature (family) and the posting role of the account stay the application's (`ItemAccountRules`), as stated with stage 2a.
-- 2. system_account_item_guard: a role cannot name an account a node or a product names under another kind than the role's.
--    The exact account only, as BR-INV-015 states the role direction; the group of an inventory account binds the ordinary
--    postings (3, and the application's checks of a bank movement's other side and an invoice's expense line).
-- 3. bank_account_item_guard: a bank account's ledger account (at its creation, or when it changes) is not an account a node or
--    a product names, nor in the group of one named as inventory (BR-TRE-007 as widened).
--
-- A node's or a product's accounts control whether the node or the product is active or not, as a bank account's do (it can be
-- reactivated). Two of these triggers sit on another module's table and name inventory's tables: 2 on ledger's
-- `system_account` (a lower module, like treasury's `system_account_bank_guard`), and 3 on treasury's `bank_account`, a sibling
-- module that inventory does not depend on: the first trigger between siblings (db/CLAUDE.md, "Tenancy and data types"). Inventory
-- owns them because it owns the rule; treasury's migrations never read inventory's tables. Guard 1 reads ledger's
-- `system_account` and `account`, and treasury's `bank_account` (a sibling read, the mirror of 3).
--
-- Neither guard locks the other side, the stance of `V20261123110000__tre_bank_ledger_controlled`: in the database a role, a bank
-- account and a node or a product naming one account at the same moment can all pass (raced on Postgres 18, db-reviewer
-- 2026-12-02), and such a pair stays until the account column of one of them is changed to another value and back (a same-value
-- or an unrelated update passes); no reconciliation query detects it. In the application a role's change and a node's or a
-- product's naming serialise on the account row (`SystemAccountService` takes it `FOR NO KEY UPDATE`, `ItemAccountRules` `FOR
-- SHARE`), but a bank account's creation and a naming both only share it and can still both pass. In the serialised order (the
-- role first) `ItemAccountRules` reads the account again after its lock, so it sees the role just named and answers
-- INV_ITEM_ACCOUNT_NOT_ALLOWED, not this guard's refusal (TC-INV-013-10).
-- The "stage 3 guard on `account`" the headers of V20261201140000 and V20261201160000 mention is guards 2 and 3 (they read the item
-- tables' account indexes); no trigger is put on `account` itself. A backfill that lifts FORCE on one table leaves these guards'
-- reads of the other tables hidden by RLS, so they pass: such a fix binds the tenant.
--
-- Every function is security invoker with the fixed search_path; the reads can use system_account_account_key (tenant_id,
-- account_id), bank_account_ledger_account_idx, account_parent_idx and the partial indexes of the item tables' account columns (at
-- a company's size the planner reads the small system_account, bank_account and item_class by a scan instead; measured by the
-- db-reviewer at 620 nodes and 6,000 products: a guard probe about 0.1 ms, a helper call about 35 µs, controlledAmong of 50 ids
-- 1.5 ms). No new table,
-- column or index; one grant, EXECUTE on the helper `item_account_controlled` to the application role (the trigger runs as the
-- writer, and the default privileges revoke PUBLIC's EXECUTE).

-- 1 ---------------------------------------------------------------------------------------------------------------------------------

-- Whether [p_account] may be an item's account of the kind whose system role is [p_kind_role] (the controlled-account clauses of
-- BR-INV-015; the application checks the rest). Invoker, bound to the request's tenant through RLS and the explicit tenant.
CREATE FUNCTION item_account_controlled(p_tenant uuid, p_account uuid, p_kind_role text) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (SELECT 1 FROM public.system_account s
                  WHERE s.tenant_id = p_tenant AND s.account_id = p_account AND s.role <> p_kind_role)
      OR EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = p_tenant AND b.ledger_account_id = p_account)
      OR EXISTS (SELECT 1 FROM public.system_account s
                   JOIN public.account r ON r.tenant_id = s.tenant_id AND r.id = s.account_id
                   JOIN public.account a ON a.tenant_id = p_tenant AND a.id = p_account
                  WHERE s.tenant_id = p_tenant AND s.role IN ('RECEIVABLES', 'SUPPLIERS') AND r.parent_id = a.parent_id)
$$;

GRANT EXECUTE ON FUNCTION item_account_controlled(uuid, uuid, text) TO bba_app;

CREATE FUNCTION item_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.inventory_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.inventory_account_id IS DISTINCT FROM OLD.inventory_account_id)
     AND public.item_account_controlled(NEW.tenant_id, NEW.inventory_account_id, 'INVENTORY') THEN
    RAISE EXCEPTION '% %: its inventory account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.sales_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.sales_account_id IS DISTINCT FROM OLD.sales_account_id)
     AND public.item_account_controlled(NEW.tenant_id, NEW.sales_account_id, 'SALES') THEN
    RAISE EXCEPTION '% %: its sales account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.cost_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.cost_account_id IS DISTINCT FROM OLD.cost_account_id)
     AND public.item_account_controlled(NEW.tenant_id, NEW.cost_account_id, 'COST_OF_SALES') THEN
    RAISE EXCEPTION '% %: its cost account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER item_class_account_guard_tg
  BEFORE INSERT OR UPDATE OF inventory_account_id, sales_account_id, cost_account_id ON item_class
  FOR EACH ROW EXECUTE FUNCTION item_account_guard();
CREATE TRIGGER product_account_guard_tg
  BEFORE INSERT OR UPDATE OF inventory_account_id, sales_account_id, cost_account_id ON product
  FOR EACH ROW EXECUTE FUNCTION item_account_guard();

-- 2 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION system_account_item_guard() RETURNS trigger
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
        OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.sales_account_id = NEW.account_id)))
     OR (NEW.role <> 'COST_OF_SALES' AND (
        EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.cost_account_id = NEW.account_id)
        OR EXISTS (SELECT 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.cost_account_id = NEW.account_id))) THEN
    RAISE EXCEPTION 'system_account %: the account is held by a catalogue node or a product (BR-INV-015)', NEW.role
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER system_account_item_guard_tg
  BEFORE INSERT OR UPDATE OF account_id, role ON system_account
  FOR EACH ROW EXECUTE FUNCTION system_account_item_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION bank_account_item_guard() RETURNS trigger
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

CREATE TRIGGER bank_account_item_guard_tg
  BEFORE INSERT OR UPDATE OF ledger_account_id ON bank_account
  FOR EACH ROW EXECUTE FUNCTION bank_account_item_guard();
