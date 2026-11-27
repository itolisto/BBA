-- One claim per statement line (increment 10a-2, stage 1). Owning module: treasury (package treasury.rec, written only through
-- treasury.api.StatementPostings). Implements: BR-TRE-016 as widened (a statement line from which a live document was recorded, of
-- any kind, takes no second posting from it, also after its match was removed; the document's void frees it), UC-TRE-012 (E9),
-- UC-TRE-015 (E8), UC-POS-010 (A1, E11) and UC-POS-011 (the release); BR-TRE-015.
--
-- Replaces the mechanism of V20261127100000__tre_movement_statement_line: there, each document's guard locked the line and refused
-- it while the OTHER kind's live document named it (two kinds, two pairwise checks). With a third kind (the deposit correction of
-- `sales`, UC-POS-010; a fourth, the cheque's return, with stage 2) the pairs grow and would reach `sales`' tables from treasury's
-- guards. Instead, every document recorded from a line holds that line's claim, a row of this table, and the line has at most one
-- live claim (a partial unique index): two documents of one line meet there whatever their kinds.
--
-- 1. bank_statement_line_claim: statement_line_id, document_type, document_id, entry_id, status ACTIVA (the document is live) or
--    LIBERADA (voided: the line is free again), who and when of each. One live claim per line (bank_statement_line_claim_line_uq),
--    one claim per document ever (bank_statement_line_claim_document_uq: a document is recorded from one line, and its release is
--    final). Standard columns: created_at and created_by, released_at and released_by, no version and no updated_*: the row is
--    written once and released once, each its own who and when, as bank_match_item and bank_statement_reopening (db/CLAUDE.md).
--    document_type takes only the types whose agreement trigger is installed, so no claim can exist that nothing checks (an
--    unchecked claim would block its line for good): BANK_MOVEMENT and CARD_SETTLEMENT here; CASH_DEPOSIT_CORRECTION is added by
--    V20261127120400__tre_claim_correction_type, after the sales migration that checks it; RECEIPT_RETURN with stage 2.
-- 2. Existing rows: a claim for every bank movement and card settlement that names its line (bank_movement.statement_line_id,
--    card_settlement.statement_line_id, which stay as the documents' own record), ACTIVA while the document is live, LIBERADA
--    (released when and by whom it was voided) once voided. Written before the claim's triggers exist and with FORCE lifted on the
--    two documents' tables (db/CLAUDE.md, "Tenancy and data types"); the claim table's RLS is enabled after the backfill. A line
--    with two live documents (which V20261127100000's guards refused since; none before it, since a movement named no line until
--    then) makes the migration fail, naming the line, rather than choose one.
-- 3. The claim's guard: inserted ACTIVA for a MOVIMIENTO line (the opening line feeds no posting); the only change is ACTIVA to
--    LIBERADA with released_at and released_by; every other column frozen; no delete, no truncate. It locks nothing: a release
--    takes the claim row only (never the line). The application's posting reads the live claim under the line's lock and answers
--    POSTED while the release is not committed; a writer that does not read it first waits on the unique index for the releasing
--    transaction, never the other way round (db-reviewer 2026-11-27, I1).
-- 4. The agreement both ways, at commit (the document pattern of db/CLAUDE.md, "BBA addition"): each document's own deferred check
--    now also proves its claim, and a deferred check on the claim proves its document.
--    - bank_movement_agrees (replaced; its definition of V20261122100100): a movement recorded from a line holds that line's claim
--      for its entry, ACTIVA while REGISTRADO and LIBERADA once ANULADO; one recorded without a line holds none. The clause comes
--      last, so the earlier refusals keep their messages.
--    - card_settlement_entry_agrees (replaced; V20261126140200): the same for a settlement (always from a line), REGISTRADA and
--      ANULADA.
--    - bank_statement_line_claim_check (new, deferred, AFTER INSERT OR UPDATE, WHEN the type is one of treasury's two): the claim
--      names a document of its type that names it back (its line and its entry), then that document's own agreement runs, which
--      compares the claim's status with the document's. So no live claim outlives its document, and no document recorded from a
--      line lacks its live claim. The sales migration (V20261127120300__pos_deposit_correction) owns the same check for its type,
--      because treasury's migration does not read sales' tables (ADR-0013, one owner per table; the pattern of the journal's
--      halves owned by each document module).
-- 5. bank_movement_guard and card_settlement_guard, replaced: the two pairwise checks of V20261127100000 removed, with the line's
--    lock that served them; what they guarded is now the claim's unique index and the agreements of 4. Kept: the line's shape
--    (a MOVIMIENTO line of the document's bank account with its signed amount or its net, BR-TRE-015), the per-kind unique indexes
--    bank_movement_line_uq and card_settlement_line_uq, and everything else of each guard. The diffs, unified, old to new:
--
--    bank_movement_guard (its fourth definition; base V20261127100000):
--      @@ BR-TRE-015, BR-TRE-016 block @@
--      -    -- BR-TRE-015, BR-TRE-016: a movement recorded from a line is of that movement line of its bank account, signed as its kind,
--      -    -- and the line has no live card settlement (two movements of one line meet bank_movement_line_uq). The line is locked first,
--      -    -- so a settlement of it committed while this waited is read below.
--      +    -- BR-TRE-015: a movement recorded from a line is of that movement line of its bank account, signed as its kind. BR-TRE-016
--      +    -- (one live posting per line, of any kind) is the line's claim (bank_statement_line_claim_line_uq, and the agreement).
--           IF NEW.statement_line_id IS NOT NULL THEN
--      -      PERFORM 1 FROM public.bank_statement_line l
--      -        WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id FOR NO KEY UPDATE;
--             IF NOT EXISTS ( ... signed amount ... ) THEN RAISE ... (BR-TRE-015) ... END IF;
--      -      IF EXISTS (
--      -           SELECT 1 FROM public.card_settlement c
--      -            WHERE c.tenant_id = NEW.tenant_id AND c.statement_line_id = NEW.statement_line_id AND c.status = 'REGISTRADA') THEN
--      -        RAISE EXCEPTION 'bank_movement: its statement line already gave a live card settlement (BR-TRE-016)'
--      -          USING ERRCODE = 'check_violation';
--      -      END IF;
--           END IF;
--
--    card_settlement_guard (its third definition; base V20261127100000):
--      -    -- BR-TRE-016: the line locked first, so a movement recorded from it and committed while this waited is read below.
--      -    PERFORM 1 FROM public.bank_statement_line l
--      -      WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id FOR NO KEY UPDATE;
--           -- BR-TRE-015: recorded from a payout line of its bank account whose amount is the net (the line is never edited).
--           IF NOT EXISTS ( ... ) THEN RAISE ... (BR-TRE-015) ... END IF;
--      -    -- BR-TRE-016: no live bank movement recorded from the line (two settlements of one line meet card_settlement_line_uq).
--      -    IF EXISTS (SELECT 1 FROM public.bank_movement m
--      -                WHERE m.tenant_id = NEW.tenant_id AND m.statement_line_id = NEW.statement_line_id AND m.status = 'REGISTRADO') THEN
--      -      RAISE EXCEPTION 'card_settlement: its statement line already gave a live bank movement (BR-TRE-016)'
--      -        USING ERRCODE = 'check_violation';
--      -    END IF;
--
--    Checks removed and where each is now enforced:
--      - "a movement's line has no live card settlement" (bank_movement_guard) and "a settlement's line has no live bank movement"
--        (card_settlement_guard): bank_statement_line_claim_line_uq (two live claims of one line, any kinds, at the second insert;
--        the second waits for the first's transaction and fails once it commits), and the agreements (a document recorded from a
--        line without its live claim is refused at commit).
--      - the line's FOR NO KEY UPDATE in both guards: it only ordered the pairwise read after a concurrent writer of the line; the
--        unique index waits for that writer by itself. The application still takes the line FOR UPDATE first (UC-TRE-012 step 4,
--        UC-TRE-015 step 4, StatementPostings.lockLine), so two postings of one line queue there and the second answers
--        TRE_LINE_STATUS_INVALID with POSTED, never a database error.
--
-- Cost: one more index probe per posting recorded from a line (the claim's insert into two unique indexes) and per void of one (the
-- claim's update); one more lookup per agreement (bank_statement_line_claim_document_uq). Plans: UseCase-TRE.md, "Implementation
-- Status", 10a-2 (ReconciliationIndexPlanTest).

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_statement_line_claim (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  statement_line_id  uuid        NOT NULL,
  document_type      text        NOT NULL CONSTRAINT bank_statement_line_claim_document_type_ck
                                   CHECK (document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT')),
  document_id        uuid        NOT NULL,
  entry_id           uuid        NOT NULL,
  status             text        NOT NULL DEFAULT 'ACTIVA' CONSTRAINT bank_statement_line_claim_status_ck
                                   CHECK (status IN ('ACTIVA', 'LIBERADA')),
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid,
  released_at        timestamptz,
  released_by        uuid,
  CONSTRAINT bank_statement_line_claim_tenant_id_uq UNIQUE (tenant_id, id),
  -- A document is recorded from one line, once: its claim is unique, released or not.
  CONSTRAINT bank_statement_line_claim_document_uq UNIQUE (tenant_id, document_type, document_id),
  CONSTRAINT bank_statement_line_claim_released_ck CHECK (
    (status = 'LIBERADA') = (released_at IS NOT NULL) AND (released_at IS NULL) = (released_by IS NULL)),
  CONSTRAINT bank_statement_line_claim_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT bank_statement_line_claim_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- BR-TRE-016: one live claim per line (UC-TRE-012 E9, UC-TRE-015 E8, UC-POS-010 E11 read it under the line's lock).
CREATE UNIQUE INDEX bank_statement_line_claim_line_uq ON bank_statement_line_claim (tenant_id, statement_line_id)
  WHERE status = 'ACTIVA';
-- The foreign keys (a line's or an entry's claims, released ones included).
CREATE INDEX bank_statement_line_claim_line_idx ON bank_statement_line_claim (tenant_id, statement_line_id);
CREATE INDEX bank_statement_line_claim_entry_idx ON bank_statement_line_claim (tenant_id, entry_id);

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE bank_movement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE card_settlement NO FORCE ROW LEVEL SECURITY;

-- A line with two live documents is refused, naming the line (db-reviewer 2026-11-27, I4), rather than left to the unique index.
DO $$
DECLARE
  twice record;
BEGIN
  SELECT x.tenant_id, x.line INTO twice FROM (
      SELECT m.tenant_id, m.statement_line_id AS line FROM bank_movement m
       WHERE m.statement_line_id IS NOT NULL AND m.status = 'REGISTRADO'
      UNION ALL
      SELECT c.tenant_id, c.statement_line_id FROM card_settlement c WHERE c.status = 'REGISTRADA') x
   GROUP BY x.tenant_id, x.line HAVING count(*) > 1 ORDER BY x.tenant_id, x.line LIMIT 1;
  IF FOUND THEN
    RAISE EXCEPTION 'bank_statement_line_claim: statement line % of tenant % feeds two live documents; repair it before this migration (BR-TRE-016)',
      twice.line, twice.tenant_id USING ERRCODE = 'check_violation';
  END IF;
END
$$;

INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id, status, created_at,
                                       created_by, released_at, released_by)
SELECT uuidv7(), m.tenant_id, m.statement_line_id, 'BANK_MOVEMENT', m.id, m.entry_id,
       CASE m.status WHEN 'REGISTRADO' THEN 'ACTIVA' ELSE 'LIBERADA' END, m.created_at, m.created_by,
       CASE m.status WHEN 'REGISTRADO' THEN NULL ELSE m.voided_at END, CASE m.status WHEN 'REGISTRADO' THEN NULL ELSE m.voided_by END
  FROM bank_movement m
 WHERE m.statement_line_id IS NOT NULL
 ORDER BY m.tenant_id, m.created_at, m.id;

INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id, status, created_at,
                                       created_by, released_at, released_by)
SELECT uuidv7(), c.tenant_id, c.statement_line_id, 'CARD_SETTLEMENT', c.id, c.entry_id,
       CASE c.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END, c.created_at, c.created_by,
       CASE c.status WHEN 'REGISTRADA' THEN NULL ELSE c.voided_at END, CASE c.status WHEN 'REGISTRADA' THEN NULL ELSE c.voided_by END
  FROM card_settlement c
 ORDER BY c.tenant_id, c.created_at, c.id;

ALTER TABLE card_settlement FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_movement FORCE ROW LEVEL SECURITY;

ALTER TABLE bank_statement_line_claim ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_line_claim FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_line_claim_isolation ON bank_statement_line_claim
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION bank_statement_line_claim_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ACTIVA' OR NEW.released_at IS NOT NULL OR NEW.released_by IS NOT NULL THEN
      RAISE EXCEPTION 'bank_statement_line_claim: a claim is inserted ACTIVA (BR-TRE-016)' USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-015: only a movement line feeds a posting (the opening line is matched with the book's opening, never posted from).
    IF NOT EXISTS (SELECT 1 FROM public.bank_statement_line l
                    WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.kind = 'MOVIMIENTO') THEN
      RAISE EXCEPTION 'bank_statement_line_claim: a document is recorded from a movement line (BR-TRE-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'ACTIVA' OR NEW.status <> 'LIBERADA' OR NEW.released_at IS NULL OR NEW.released_by IS NULL THEN
    RAISE EXCEPTION 'bank_statement_line_claim: the only change is its release, ACTIVA to LIBERADA, with who and when (BR-TRE-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.statement_line_id, NEW.document_type, NEW.document_id, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.statement_line_id, OLD.document_type, OLD.document_id, OLD.entry_id, OLD.created_at, OLD.created_by)
  THEN
    RAISE EXCEPTION 'bank_statement_line_claim: a release changes only the state, who and when' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_statement_line_claim_guard_tg BEFORE INSERT OR UPDATE ON bank_statement_line_claim
  FOR EACH ROW EXECUTE FUNCTION bank_statement_line_claim_guard();
CREATE TRIGGER bank_statement_line_claim_no_delete_tg BEFORE DELETE ON bank_statement_line_claim
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_line_claim_no_truncate_tg BEFORE TRUNCATE ON bank_statement_line_claim
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The agreement of one movement with its entry and its claim, as all stand at commit. Its definition of V20261122100100 with one
-- clause added at the end (BR-TRE-016, the claim).
CREATE OR REPLACE FUNCTION bank_movement_agrees(p_tenant uuid, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m record;
  c record;
BEGIN
  SELECT * INTO m FROM public.bank_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'bank_movement %: an entry of a bank movement needs its movement (BR-TRE-006)', p_movement
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = m.tenant_id AND e.id = m.entry_id AND e.origin = 'TREASURY'
          AND e.document_type = 'BANK_MOVEMENT' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = m.movement_date AND e.total = m.amount
          AND e.type = CASE m.kind WHEN 'NOTA_DEBITO_BANCARIA' THEN 'EG' WHEN 'TRANSFERENCIA' THEN 'TB' ELSE 'IN' END
          AND e.status = CASE m.status WHEN 'REGISTRADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'bank_movement %: its entry must be its own, posted while it is registered and voided once it is annulled (BR-TRE-006)',
      m.id USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l JOIN public.bank_account b ON b.tenant_id = m.tenant_id AND b.id = m.bank_account_id
        WHERE l.tenant_id = m.tenant_id AND l.entry_id = m.entry_id AND l.line_no = 1 AND l.account_id = b.ledger_account_id
          AND CASE WHEN m.kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA') THEN l.debit ELSE l.credit END = m.amount) THEN
    RAISE EXCEPTION 'bank_movement %: line 1 of its entry is its bank account on the movement''s side (BR-TRE-006)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = m.tenant_id AND b.id IN (m.bank_account_id, m.destination_bank_account_id) AND NOT b.has_movements) THEN
    RAISE EXCEPTION 'bank_movement %: its bank accounts are marked as having movements (BR-TRE-002)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds that line's claim for its entry, live while it is and released once voided;
  -- recorded without one, it holds none.
  SELECT k.statement_line_id, k.entry_id, k.status INTO c FROM public.bank_statement_line_claim k
   WHERE k.tenant_id = m.tenant_id AND k.document_type = 'BANK_MOVEMENT' AND k.document_id = m.id;
  IF (m.statement_line_id IS NULL AND FOUND)
     OR (m.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (c.statement_line_id, c.entry_id, c.status)
            IS DISTINCT FROM (m.statement_line_id, m.entry_id, CASE m.status WHEN 'REGISTRADO' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'bank_movement %: recorded from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      m.id USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The agreement of one settlement with its entry and its claim, as all stand at commit. Its definition of V20261126140200 with one
-- clause added at the end (BR-TRE-016, the claim).
CREATE OR REPLACE FUNCTION card_settlement_entry_agrees(p_tenant uuid, p_settlement uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
  k record;
  lines integer;
BEGIN
  SELECT * INTO c FROM public.card_settlement WHERE tenant_id = p_tenant AND id = p_settlement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'card_settlement %: an entry of a card settlement needs its settlement (BR-JRN-014)', p_settlement
      USING ERRCODE = 'check_violation';
  END IF;
  lines := CASE WHEN c.fee > 0 THEN 3 ELSE 2 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = c.tenant_id AND e.id = c.entry_id AND e.origin = 'TREASURY' AND e.type = 'IN'
          AND e.document_type = 'CARD_SETTLEMENT' AND e.document_id = c.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = c.settlement_date AND e.total = c.gross AND e.reference = c.processor_reference
          AND e.line_count = lines
          AND e.status = CASE c.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'card_settlement %: its entry must be its own, of its date, gross and reference, posted while registered and voided once annulled (BR-TRE-014, BR-JRN-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id) <> lines
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
         JOIN public.bank_account b ON b.tenant_id = c.tenant_id AND b.id = c.bank_account_id
        WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM c.branch_id AND l.cost_center_id IS NOT DISTINCT FROM c.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM c.business_line_id AND l.project_id IS NOT DISTINCT FROM c.project_id
            AND ((l.line_no = 1 AND l.account_id = b.ledger_account_id AND l.debit = c.net AND l.credit = 0)
                 OR (l.line_no = 2 AND lines = 3 AND l.account_id = c.fee_account_id AND l.debit = c.fee AND l.credit = 0)
                 OR (l.line_no = lines AND l.account_id = c.receivable_account_id AND l.credit = c.gross AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'card_settlement %: its entry debits the net to the bank on line 1, the commission to CARD_FEES on line 2 and credits the gross to CARD_RECEIVABLES last, with its dimensions (BR-TRE-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b WHERE b.tenant_id = c.tenant_id AND b.id = c.bank_account_id AND b.has_movements) THEN
    RAISE EXCEPTION 'card_settlement %: its bank account is marked as having movements (BR-TRE-008)', c.processor_reference
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_recorded AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = c.tenant_id AND l.id = c.statement_line_id AND l.status = 'CONCILIADA' AND m.status = 'ACTIVA'
          AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = c.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND c.settlement_date >= l.line_date AND c.settlement_date >= make_date(s.year, s.month, 1)
          AND c.settlement_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'card_settlement %: it is matched with its payout line when it is recorded, dated within the line''s window (BR-TRE-015)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF c.status = 'ANULADA' AND EXISTS (
       SELECT 1 FROM public.bank_match_item i
        WHERE i.tenant_id = c.tenant_id AND i.entry_id = c.entry_id AND i.line_no = 1 AND i.active) THEN
    RAISE EXCEPTION 'card_settlement %: its void removes the match of its entry (UC-TRE-018)', c.processor_reference
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: it holds its payout line's claim for its entry, live while it is and released once voided.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = c.tenant_id AND x.document_type = 'CARD_SETTLEMENT' AND x.document_id = c.id;
  IF NOT FOUND OR (k.statement_line_id, k.entry_id, k.status)
                  IS DISTINCT FROM (c.statement_line_id, c.entry_id, CASE c.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END) THEN
    RAISE EXCEPTION 'card_settlement %: it holds its payout line''s claim while registered and releases it once annulled (BR-TRE-016)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The claim's side, for treasury's two types: the claim names a document of its type that names it back (its line, its entry);
-- then that document's own agreement compares their states. Sales' type has its own trigger in the sales migration.
CREATE FUNCTION bank_statement_line_claim_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.document_type = 'BANK_MOVEMENT' THEN
    IF NOT EXISTS (SELECT 1 FROM public.bank_movement m
                    WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.document_id AND m.statement_line_id = NEW.statement_line_id
                      AND m.entry_id = NEW.entry_id) THEN
      RAISE EXCEPTION 'bank_statement_line_claim %: it names a bank movement recorded from its line, with its entry (BR-TRE-016)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.bank_movement_agrees(NEW.tenant_id, NEW.document_id);
  ELSIF NEW.document_type = 'CARD_SETTLEMENT' THEN
    IF NOT EXISTS (SELECT 1 FROM public.card_settlement c
                    WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.document_id AND c.statement_line_id = NEW.statement_line_id
                      AND c.entry_id = NEW.entry_id) THEN
      RAISE EXCEPTION 'bank_statement_line_claim %: it names a card settlement recorded from its line, with its entry (BR-TRE-016)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.card_settlement_entry_agrees(NEW.tenant_id, NEW.document_id, false);
  ELSE
    RAISE EXCEPTION 'bank_statement_line_claim %: % is not a type this check knows (BR-TRE-016)', NEW.id, NEW.document_type
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_line_claim_check_tg
  AFTER INSERT OR UPDATE ON bank_statement_line_claim DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT')) EXECUTE FUNCTION bank_statement_line_claim_check();

-- 5 ---------------------------------------------------------------------------------------------------------------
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
    -- BR-TRE-015: a movement recorded from a line is of that movement line of its bank account, signed as its kind. BR-TRE-016
    -- (one live posting per line, of any kind) is the line's claim (bank_statement_line_claim_line_uq, and the agreement).
    IF NEW.statement_line_id IS NOT NULL THEN
      IF NOT EXISTS (
           SELECT 1 FROM public.bank_statement_line l
            WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.bank_account_id = NEW.bank_account_id
              AND l.kind = 'MOVIMIENTO'
              AND l.amount = CASE WHEN NEW.kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA') THEN NEW.amount ELSE -NEW.amount END) THEN
        RAISE EXCEPTION 'bank_movement: it is recorded from a movement line of its bank account with its signed amount (BR-TRE-015)'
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
    -- BR-TRE-015: recorded from a payout line of its bank account whose amount is the net (the line is never edited). BR-TRE-016
    -- (one live posting per line, of any kind) is the line's claim (bank_statement_line_claim_line_uq, and the agreement).
    IF NOT EXISTS (SELECT 1 FROM public.bank_statement_line l
                    WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.bank_account_id = NEW.bank_account_id
                      AND l.kind = 'MOVIMIENTO' AND l.amount = NEW.net) THEN
      RAISE EXCEPTION 'card_settlement: it is recorded from a payout line of its bank account whose amount is its net (BR-TRE-015)'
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

-- ---- grants --------------------------------------------------------------------------------------------------------
-- StatementPostings.claimAndMatch inserts a claim; StatementPostings.release (a void) releases it, its row locked FOR UPDATE.
-- Nothing deletes one. The trigger functions run as the application role and read the documents it already reads.
GRANT SELECT ON bank_statement_line_claim TO bba_app;
GRANT INSERT (id, tenant_id, statement_line_id, document_type, document_id, entry_id, created_at, created_by)
  ON bank_statement_line_claim TO bba_app;
GRANT UPDATE (status, released_at, released_by) ON bank_statement_line_claim TO bba_app;

-- Writers: StatementPostings writes the claim in the document's own transaction, after the document's insert (or, for a sales
-- document, just before it); the deferred agreements read both at commit. A void releases the claim in its own transaction.
