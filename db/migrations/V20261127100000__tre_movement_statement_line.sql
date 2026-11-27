-- A statement line feeds one live posting (the fix round of increment 10a, security review LOW-2). Owning module: treasury.
-- Implements: BR-TRE-016 (a statement line from which a live bank movement or card settlement was recorded takes no second
-- posting, whatever kind either is; a void frees it), UC-TRE-012 (E9), UC-TRE-015 (E8), BR-TRE-015.
--
-- Before this migration a bank movement recorded from a line (UC-TRE-012) kept no trace of its line once its match was removed
-- (UC-TRE-023 releases the line: its match_id goes back to NULL and the removed match's items name the entry only), so the line
-- could be posted again: a second movement, or a card settlement, from the same bank line. A card settlement already names its
-- line (card_settlement.statement_line_id, one live settlement per line).
--
-- 1. bank_movement.statement_line_id: the line a movement was recorded from (UC-TRE-012), NULL for one recorded by UC-TRE-007.
--    Written at the insert and frozen afterwards (the guard's comparison). One live movement per line (a partial unique index on
--    REGISTRADO: a voided movement frees its line, as a voided settlement does); the plain partial index serves the foreign key.
-- 2. Existing rows: a movement recorded from a line is found through the audit log: UC-TRE-012 writes its bank_movement.create
--    and the bank_match.create of the line with its entry's line 1 in one request, so both events carry the request's trace_id,
--    and the match's one item is that movement's entry line 1 (a UC-TRE-011 match of a line with a movement recorded earlier is
--    another request; a trace id comes from the client's traceparent when it sends one, so the item's test is what makes a false
--    pair implausible, db-reviewer 2026-11-27, N2). The line is the one the match still holds, or, once the match was removed, the
--    one line of the movement's bank account with the date, amount and reference its creation event recorded, when exactly one
--    such line exists, discarded ones counted (a removed match keeps no line id; W1); a line with a live card settlement is not
--    taken (that double posting would stay visible rather than be bound, N1). A movement whose line cannot be told apart stays
--    NULL. The earliest live movement per line takes it (the unique index of 1).
--    The seven tables read are under forced RLS, so FORCE is lifted on each for these statements and restored below (db/CLAUDE.md,
--    "Tenancy and data types"); the movement's guard and its deferred agreement would refuse or re-check a plain UPDATE (the
--    guard allows only a void, and the agreement reads under the bound tenant at commit), so both are disabled for the one UPDATE
--    and enabled again in this transaction. The local database held 20 movements and no match on 2026-11-27, and 10a was never
--    deployed elsewhere, so the backfill finds nothing today; it is written for any database that ran 10a's build.
-- 3. bank_movement_guard, replaced (its third definition: V20261122100100, V20261125140100 added BR-APR-007's void by another
--    person, V20261126100300 the system role refused as the other side). Changes: at the insert, a movement recorded from a line
--    locks the line FOR NO KEY UPDATE, and the line must be a movement line (kind MOVIMIENTO) of the movement's bank account whose
--    signed amount is the movement's (above zero for a deposit or a credit note, below zero for a debit note or a transfer out),
--    with no registered card settlement recorded from it; statement_line_id joins the columns a void must not change.
-- 4. card_settlement_guard, replaced (its second definition, after V20261126140200). Change: at the insert, the line is locked FOR
--    NO KEY UPDATE and must have no registered bank movement recorded from it.
--
-- The line's lock serialises two writers of one line whatever their kinds (the application takes it FOR UPDATE first, so it never
-- waits here); after it, each guard's check reads with a new snapshot (READ COMMITTED, a volatile function), so a movement or a
-- settlement committed meanwhile is seen. Two movements of one line meet the unique index of 1, two settlements
-- card_settlement_line_uq. The guards stay security invokers: bba_app holds UPDATE on columns of bank_statement_line, which a row
-- lock needs, and reads bank_movement and card_settlement. The line's lock happens only for a movement recorded from a line.
--
-- Cost: one more index lookup per movement or settlement recorded from a line (bank_movement_line_uq, card_settlement_line_uq);
-- the plans are recorded in UseCase-TRE.md, "Implementation Status" (UC-TRE-012), from ReconciliationIndexPlanTest.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE bank_movement ADD COLUMN statement_line_id uuid;
ALTER TABLE bank_movement ADD CONSTRAINT bank_movement_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
  REFERENCES bank_statement_line (tenant_id, id);

-- BR-TRE-016: one live movement per line (UC-TRE-012 E9 and the settlement's guard read it); the plain one serves the foreign key.
CREATE UNIQUE INDEX bank_movement_line_uq ON bank_movement (tenant_id, statement_line_id)
  WHERE status = 'REGISTRADO' AND statement_line_id IS NOT NULL;
CREATE INDEX bank_movement_line_idx ON bank_movement (tenant_id, statement_line_id) WHERE statement_line_id IS NOT NULL;

GRANT INSERT (statement_line_id) ON bank_movement TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE bank_movement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE audit_event NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_match NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_match_item NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_statement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE card_settlement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_movement DISABLE TRIGGER bank_movement_guard_tg;
ALTER TABLE bank_movement DISABLE TRIGGER bank_movement_entry_tg;

WITH recorded AS (
  -- Each movement with the match its own request made of one line and its entry's line 1.
  SELECT m.tenant_id, m.id AS movement_id, m.bank_account_id, m.created_at, k.id AS match_id, k.statement_id,
         made.after -> 'lines' -> 0 AS line
    FROM bank_movement m
    JOIN audit_event created ON created.tenant_id = m.tenant_id AND created.entity_type = 'bank_movement'
     AND created.entity_id = m.id AND created.action = 'bank_movement.create' AND created.trace_id IS NOT NULL
    JOIN audit_event made ON made.tenant_id = created.tenant_id AND made.trace_id = created.trace_id
     AND made.action = 'bank_match.create'
    JOIN bank_match k ON k.tenant_id = made.tenant_id AND k.id = made.entity_id AND k.line_count = 1 AND k.item_count = 1
    JOIN bank_match_item i ON i.tenant_id = k.tenant_id AND i.match_id = k.id AND i.entry_id = m.entry_id AND i.line_no = 1
   WHERE m.status = 'REGISTRADO'
), candidate AS (
  -- The line the match holds while live; once removed, the lines of its account with its recorded date, amount and reference.
  SELECT r.tenant_id, r.movement_id, r.created_at, l.id AS line_id
    FROM recorded r
    JOIN bank_statement s ON s.tenant_id = r.tenant_id AND s.id = r.statement_id AND s.bank_account_id = r.bank_account_id
    JOIN bank_statement_line l ON l.tenant_id = r.tenant_id AND l.bank_account_id = s.bank_account_id AND l.kind = 'MOVIMIENTO'
     AND (l.match_id = r.match_id
          OR (l.match_id IS DISTINCT FROM r.match_id
              AND NOT EXISTS (SELECT 1 FROM bank_statement_line h WHERE h.tenant_id = r.tenant_id AND h.match_id = r.match_id)
              AND l.line_date = (r.line ->> 'date')::date AND l.amount = (r.line ->> 'amount')::bigint
              AND l.reference IS NOT DISTINCT FROM (r.line ->> 'reference')))
), single AS (
  SELECT tenant_id, movement_id, created_at, min(line_id::text)::uuid AS line_id
    FROM candidate GROUP BY tenant_id, movement_id, created_at HAVING count(DISTINCT line_id) = 1
), free AS (
  SELECT g.* FROM single g
   WHERE NOT EXISTS (SELECT 1 FROM card_settlement c
                      WHERE c.tenant_id = g.tenant_id AND c.statement_line_id = g.line_id AND c.status = 'REGISTRADA')
), chosen AS (
  SELECT DISTINCT ON (tenant_id, line_id) tenant_id, movement_id, line_id
    FROM free ORDER BY tenant_id, line_id, created_at, movement_id
)
UPDATE bank_movement m SET statement_line_id = c.line_id
  FROM chosen c
 WHERE m.tenant_id = c.tenant_id AND m.id = c.movement_id;

ALTER TABLE bank_movement ENABLE TRIGGER bank_movement_entry_tg;
ALTER TABLE bank_movement ENABLE TRIGGER bank_movement_guard_tg;
ALTER TABLE card_settlement FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_line FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_statement FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_match_item FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_match FORCE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_movement FORCE ROW LEVEL SECURITY;

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION bank_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_movement: a movement is inserted REGISTRADO at version 1' USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-005 (revised 2026-11-26): the other side of a deposit or a bank note is not an account a system role names,
    -- the cash account included.
    IF NEW.counterpart_account_id IS NOT NULL AND EXISTS (
         SELECT 1 FROM public.system_account s
          WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.counterpart_account_id) THEN
      RAISE EXCEPTION 'bank_movement: the other side is not an account a system role names (BR-TRE-005)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-015, BR-TRE-016: a movement recorded from a line is of that movement line of its bank account, signed as its kind,
    -- and the line has no live card settlement (two movements of one line meet bank_movement_line_uq). The line is locked first,
    -- so a settlement of it committed while this waited is read below.
    IF NEW.statement_line_id IS NOT NULL THEN
      PERFORM 1 FROM public.bank_statement_line l
        WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id FOR NO KEY UPDATE;
      IF NOT EXISTS (
           SELECT 1 FROM public.bank_statement_line l
            WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.bank_account_id = NEW.bank_account_id
              AND l.kind = 'MOVIMIENTO'
              AND l.amount = CASE WHEN NEW.kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA') THEN NEW.amount ELSE -NEW.amount END) THEN
        RAISE EXCEPTION 'bank_movement: it is recorded from a movement line of its bank account with its signed amount (BR-TRE-015)'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (
           SELECT 1 FROM public.card_settlement c
            WHERE c.tenant_id = NEW.tenant_id AND c.statement_line_id = NEW.statement_line_id AND c.status = 'REGISTRADA') THEN
        RAISE EXCEPTION 'bank_movement: its statement line already gave a live card settlement (BR-TRE-016)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'REGISTRADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'bank_movement: the only change is REGISTRADO to ANULADO (BR-TRE-006)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.kind, NEW.bank_account_id, NEW.destination_bank_account_id, NEW.counterpart_account_id,
      NEW.movement_date, NEW.amount, NEW.bank_reference, NEW.concept, NEW.branch_id, NEW.cost_center_id, NEW.business_line_id,
      NEW.project_id, NEW.entry_id, NEW.statement_line_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.kind, OLD.bank_account_id, OLD.destination_bank_account_id, OLD.counterpart_account_id,
      OLD.movement_date, OLD.amount, OLD.bank_reference, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id,
      OLD.project_id, OLD.entry_id, OLD.statement_line_id, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_movement: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_movement: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the movement cannot void it (voided_by is set exactly when ANULADO, bank_movement_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'bank_movement: whoever recorded a movement cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION card_settlement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'card_settlement: a settlement is inserted REGISTRADA at version 1' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active AND b.currency = 'GTQ') THEN
      RAISE EXCEPTION 'card_settlement: a settlement is paid into an active bank account in GTQ (BR-TRE-014)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-014: the accounts the roles name at the record (the agreement compares the entry with these, now and at the void).
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CARD_RECEIVABLES' AND s.account_id = NEW.receivable_account_id)
       OR (NEW.fee_account_id IS NOT NULL AND NOT EXISTS (
             SELECT 1 FROM public.system_account s
              WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CARD_FEES' AND s.account_id = NEW.fee_account_id)) THEN
      RAISE EXCEPTION 'card_settlement: it credits the account CARD_RECEIVABLES names and debits the one CARD_FEES names (BR-TRE-014)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-016: the line locked first, so a movement recorded from it and committed while this waited is read below.
    PERFORM 1 FROM public.bank_statement_line l
      WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id FOR NO KEY UPDATE;
    -- BR-TRE-015: recorded from a payout line of its bank account whose amount is the net (the line is never edited).
    IF NOT EXISTS (SELECT 1 FROM public.bank_statement_line l
                    WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.bank_account_id = NEW.bank_account_id
                      AND l.kind = 'MOVIMIENTO' AND l.amount = NEW.net) THEN
      RAISE EXCEPTION 'card_settlement: it is recorded from a payout line of its bank account whose amount is its net (BR-TRE-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-016: no live bank movement recorded from the line (two settlements of one line meet card_settlement_line_uq).
    IF EXISTS (SELECT 1 FROM public.bank_movement m
                WHERE m.tenant_id = NEW.tenant_id AND m.statement_line_id = NEW.statement_line_id AND m.status = 'REGISTRADO') THEN
      RAISE EXCEPTION 'card_settlement: its statement line already gave a live bank movement (BR-TRE-016)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'REGISTRADA' OR NEW.status <> 'ANULADA' THEN
    RAISE EXCEPTION 'card_settlement: the only change is REGISTRADA to ANULADA (BR-TRE-014)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id, NEW.settlement_date, NEW.processor, NEW.processor_reference, NEW.gross, NEW.fee,
      NEW.net, NEW.concept, NEW.branch_id, NEW.cost_center_id, NEW.business_line_id, NEW.project_id, NEW.statement_line_id,
      NEW.receivable_account_id, NEW.fee_account_id, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.settlement_date, OLD.processor, OLD.processor_reference, OLD.gross, OLD.fee,
      OLD.net, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id, OLD.project_id, OLD.statement_line_id,
      OLD.receivable_account_id, OLD.fee_account_id, OLD.entry_id, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'card_settlement: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'card_settlement: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the settlement cannot void it (voided_by is set exactly when ANULADA, card_settlement_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'card_settlement: whoever recorded it cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
