-- What happened to the goods of a credit note (V344 N-103, T-NOTE stage N3, 2026-12-25; decisions V344:N-103a, N-103c). Owning module: sales
-- (sales.sal). Implements: UC-SAL-036 E11, UC-SAL-070, BR-SAL-039.
--
-- 1. sale_note gains goods_outcome (RECIBIDA, NO_SALIO) and goods_reference (the warehouse's receipt, 3 to 80 characters). Written
--    with the note's insert and never changed: bba_app has no UPDATE grant on them, and sale_note_guard (V20261224120000) refuses any
--    column it does not list, for the owner too, so it is not restated.
-- 2. The row's own rules are plain CHECKs: a debit note has neither; a reference comes with an outcome; goods the
--    warehouse received come with a reference, except on a cash refund at the till; goods that never left may name one. Every note from before has both columns NULL, so each CHECK holds for it and is
--    added validated (no NOT VALID, no backfill).
-- 3. "An outcome exactly when the note takes units back" reads the lines, which are written after the note: a new deferred constraint
--    trigger AFTER INSERT on sale_note. INSERT only, so a note from before that takes goods back with nothing said is still authorised,
--    rejected, withdrawn and cancelled; sale_note_lines_agree runs on every update too, so it is neither the place for this rule nor
--    restated. A trigger of its own also leaves the insert check and the guard to whoever restates them next.
-- 4. A deferred check can be run early (SET CONSTRAINTS), before the lines are there. So each line that takes units back also asks its
--    note at once, when it is written: the note must be seen and say what happened. A note's two columns never change, so one look at
--    the note's key is enough, and no line is added to a note from before.

ALTER TABLE sale_note
  ADD COLUMN goods_outcome   text
    CONSTRAINT sale_note_goods_outcome_ck CHECK (goods_outcome IN ('RECIBIDA', 'NO_SALIO')),
  -- One line, trimmed: the application trims every white space, the database at least the spaces.
  ADD COLUMN goods_reference text
    CONSTRAINT sale_note_goods_reference_ck CHECK (btrim(goods_reference) = goods_reference
      AND char_length(goods_reference) BETWEEN 3 AND 80 AND goods_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD CONSTRAINT sale_note_goods_shape_ck CHECK (
    (goods_outcome IS NULL AND goods_reference IS NULL)
    OR (goods_outcome IS NOT NULL AND type = 'NCV' AND (goods_reference IS NOT NULL OR goods_outcome = 'NO_SALIO' OR refund_form = 'EFECTIVO')));

GRANT INSERT (goods_outcome, goods_reference) ON sale_note TO bba_app;

CREATE FUNCTION sale_note_goods_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF (NEW.goods_outcome IS NOT NULL) IS DISTINCT FROM EXISTS (
       SELECT 1 FROM public.sale_note_line x
        WHERE x.tenant_id = NEW.tenant_id AND x.note_id = NEW.id AND x.quantity_returned > 0) THEN
    RAISE EXCEPTION 'sale_note %: what happened to the goods is said exactly when the note takes units back (BR-SAL-039)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE FUNCTION sale_note_line_goods_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.sale_note n
                  WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.note_id AND n.goods_outcome IS NOT NULL) THEN
    RAISE EXCEPTION 'sale_note_line %: a note says what happened to the goods before it takes units back (BR-SAL-039)', NEW.line_no
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- Not deferrable: nothing postpones it or runs it early.
CREATE TRIGGER sale_note_line_goods_tg
  BEFORE INSERT ON sale_note_line
  FOR EACH ROW WHEN (NEW.quantity_returned > 0) EXECUTE FUNCTION sale_note_line_goods_check();

-- It fires after sale_note_check_tg (name order), so the lines' own refusals come first.
CREATE CONSTRAINT TRIGGER sale_note_goods_tg
  AFTER INSERT ON sale_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_note_goods_check();
