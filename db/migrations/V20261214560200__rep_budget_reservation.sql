-- The budget's reservations, V270 T-BUD B3 (the user's approved T-BUD list, 2026-12-14, N-28 and decision 1 (a); ADR-0029). Owning module:
-- reporting (`reporting.rep`). Implements BR-REP-033 (a reservation sets an amount aside on a debit-direction cell of a month; it counts as
-- Comprometido while PENDIENTE and not settled; released by its creator or a holder of budget.approve) and its guard; UC-REP-040..043.
--
-- budget_reservation: one row per reservation, never deleted. Standard columns in full (created_*, updated_*, version) plus released_by and
--   released_at. The cell is the account, the cost centre and the business line (each dimension null is "Sin asignar"), all with the
--   company's own foreign keys. A document is named by (document_type, document_id), both or neither: the reservation is for it, and the
--   document is a row of `purchasing` (supplier_invoice, expense_report, petty_cash_voucher, purchase_order), so no foreign key crosses the
--   module: the application checks it exists through `purchasing.api.BudgetDocuments` (ADR-0013). "Settled" is never stored: it is read from
--   the document's state at every read (BR-REP-033).
--   Guard (budget_reservation_guard): inserted PENDIENTE at version 1; PENDIENTE goes LIBERADA (final) by its creator or by a holder of
--   budget.approve (budget_version_may_approve, V20261209002300), and nothing else about a reservation ever changes; no delete, no truncate.
-- The reference is unique per company and year without case (BR-REP-033): the unique index is on lower(reference), the reference stored
--   trimmed.
--
-- Lock order (as UC-REP-015): the reservation FOR NO KEY UPDATE (its If-Match) before the year's advisory lock; a creation takes the lock
-- first and reads the version in force. Either way the floor of an approval (BR-REP-032), under the same lock, sees the reservation.

-- ---- budget_reservation --------------------------------------------------------------------------------------------------------------

CREATE TABLE budget_reservation (
  id               uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  fiscal_year      integer     NOT NULL CONSTRAINT budget_reservation_fiscal_year_ck CHECK (fiscal_year BETWEEN 2000 AND 2999),
  month            integer     NOT NULL CONSTRAINT budget_reservation_month_ck CHECK (month BETWEEN 1 AND 12),
  account_id       uuid        NOT NULL,
  cost_center_id   uuid,
  business_line_id uuid,
  amount           bigint      NOT NULL CONSTRAINT budget_reservation_amount_ck CHECK (amount BETWEEN 1 AND 3000000000000),
  reference        text        NOT NULL CONSTRAINT budget_reservation_reference_ck
                                 CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 80),
  document_type    text        CONSTRAINT budget_reservation_document_type_ck
                                 CHECK (document_type IN ('SUPPLIER_INVOICE', 'EXPENSE_REPORT', 'PETTY_CASH_VOUCHER', 'PURCHASE_ORDER')),
  document_id      uuid,
  status           text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT budget_reservation_status_ck
                                 CHECK (status IN ('PENDIENTE', 'LIBERADA')),
  released_by      uuid,
  released_at      timestamptz,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  version          bigint      NOT NULL DEFAULT 1,
  CONSTRAINT budget_reservation_document_ck CHECK ((document_type IS NULL) = (document_id IS NULL)),
  CONSTRAINT budget_reservation_released_ck CHECK ((status = 'LIBERADA') = (released_by IS NOT NULL AND released_at IS NOT NULL)),
  CONSTRAINT budget_reservation_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT budget_reservation_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT budget_reservation_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT budget_reservation_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id)
);

-- BR-REP-033: the reference is unique per company and year, compared without case (the application trims it).
CREATE UNIQUE INDEX budget_reservation_reference_uq ON budget_reservation (tenant_id, fiscal_year, lower(reference));
-- UC-REP-041's list, UC-REP-040's and UC-REP-016's committed amounts and the floor's (BR-REP-032): the year's reservations by status.
CREATE INDEX budget_reservation_year_idx ON budget_reservation (tenant_id, fiscal_year, status);
-- The reservations that name a document (UC-REP-040's own-document exclusion, UC-REP-041's `documentId` filter).
CREATE INDEX budget_reservation_document_idx ON budget_reservation (tenant_id, document_type, document_id) WHERE document_id IS NOT NULL;
-- The foreign keys' indexes (a change of the chart or of a dimension reads them).
CREATE INDEX budget_reservation_account_idx ON budget_reservation (tenant_id, account_id);
CREATE INDEX budget_reservation_cost_center_idx ON budget_reservation (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX budget_reservation_business_line_idx ON budget_reservation (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

-- ---- guard ---------------------------------------------------------------------------------------------------------------------------

-- BR-REP-033: inserted PENDIENTE; PENDIENTE goes LIBERADA by its creator or a holder of budget.approve; nothing else changes.
CREATE FUNCTION budget_reservation_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'released_by', 'released_at', 'updated_at', 'updated_by', 'version'];
  a record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT role, code INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id;
    IF a.role IS DISTINCT FROM 'POSTING' THEN
      RAISE EXCEPTION 'budget_reservation: account % is not a posting account (BR-REP-033)', coalesce(a.code, '?')
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.released_by IS NOT NULL OR NEW.released_at IS NOT NULL THEN
      RAISE EXCEPTION 'budget_reservation: a reservation is inserted PENDIENTE at version 1 (BR-REP-033)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status <> 'PENDIENTE' OR NEW.status <> 'LIBERADA' THEN
    RAISE EXCEPTION 'budget_reservation %: % cannot go % (BR-REP-033)', OLD.id, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'budget_reservation %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.released_by IS DISTINCT FROM OLD.created_by AND NOT public.budget_version_may_approve(NEW.tenant_id, NEW.released_by) THEN
    RAISE EXCEPTION 'budget_reservation %: released only by its creator or a holder of budget.approve (BR-REP-033)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'budget_reservation %: only its status and release change (BR-REP-033)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER budget_reservation_guard_tg BEFORE INSERT OR UPDATE ON budget_reservation
  FOR EACH ROW EXECUTE FUNCTION budget_reservation_guard();
CREATE TRIGGER budget_reservation_no_delete_tg BEFORE DELETE ON budget_reservation FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER budget_reservation_no_truncate_tg BEFORE TRUNCATE ON budget_reservation FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------------

ALTER TABLE budget_reservation ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_reservation FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_reservation_isolation ON budget_reservation
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-REP-042 inserts a reservation; UC-REP-043 releases it; UC-REP-040, 041, 016 and the floor read them.
GRANT SELECT ON budget_reservation TO bba_app;
GRANT INSERT (id, tenant_id, fiscal_year, month, account_id, cost_center_id, business_line_id, amount, reference, document_type,
              document_id, created_at, created_by, updated_at, updated_by) ON budget_reservation TO bba_app;
GRANT UPDATE (status, released_by, released_at, updated_at, updated_by, version) ON budget_reservation TO bba_app;
