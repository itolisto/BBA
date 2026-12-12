-- A debit note is authorised on a live, certified sale, proved by the database, slice 15d stage 5 fix (2026-12-12; db-reviewer finding
-- on V20261213960000). Owning module: sales. Implements: BR-SAL-002, BR-SAL-041; UC-SAL-038 (A1, E5).
--
-- sale_note_check's NDV branch returned before sale_note_caps, which is where the credit notes prove their sale EMITIDA and CERTIFICADO
-- at the authorisation. So the database no longer proved an authorised debit note stands on such a sale; only the service
-- (SaleNoteService.notAllowed, "ANNULLED" or "NOT_CERTIFIED") held it, and a sale voided between the request and the authorisation
-- is the case it protects.
--
-- 1. sale_note_debit_sale_live(tenant, note): an invoker function, new, that reads the note's sale FOR SHARE (the void of a sale
--    updates it, so the check waits for a void in flight and then sees it) and refuses a sale that is not EMITIDA and CERTIFICADO.
--    A function of its own, so a test reaches the clause's text without forging an authorisation that the checks before it would
--    refuse first.
-- 2. sale_note_check, restated whole from V20261213960000 (its newest text; V20261213960100 does not restate it): the NDV branch calls
--    the function when the note becomes AUTORIZADA (an insert authorised, or a change of status to it), before the hold. A debit
--    note already authorised is not read again on every later change, so a sale's later state never blocks a debit note's own
--    certification outcome or a receipt applied to it (a sale with an authorised note is not voided: SAL_HAS_NOTES).
--
-- No table, no backfill, no new definer function.

CREATE FUNCTION sale_note_debit_sale_live(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  SELECT s2.number, s2.status, s2.fel_status INTO s
    FROM public.sale_note n
    JOIN public.sale s2 ON s2.tenant_id = n.tenant_id AND s2.id = n.sale_id
   WHERE n.tenant_id = p_tenant AND n.id = p_note
     FOR SHARE OF s2;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note %: its sale does not exist (BR-SAL-041)', p_note USING ERRCODE = 'check_violation';
  END IF;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO' THEN
    RAISE EXCEPTION 'sale %: a debit note is authorised only on a sale that is still issued and certified (BR-SAL-002, BR-SAL-041)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION sale_note_debit_sale_live(uuid, uuid) TO bba_app;

-- sale_note_check, from V20261213960000 (its newest text) with the debit note's sale proved at its authorisation.
CREATE OR REPLACE FUNCTION sale_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sale_note_line' THEN
    PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.note_id);
    RETURN NULL;
  END IF;
  PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.id);
  -- Slice 15d stage 5 (BR-SAL-041): a debit note is a receivable document of its own, held by what is applied to it.
  IF NEW.type = 'NDV' THEN
    -- Its sale is still issued and certified when it is authorised (BR-SAL-002); the credit notes' own proof is sale_note_caps'.
    IF NEW.status = 'AUTORIZADA' AND (TG_OP = 'INSERT' OR OLD.status <> 'AUTORIZADA') THEN
      PERFORM public.sale_note_debit_sale_live(NEW.tenant_id, NEW.id);
    END IF;
    PERFORM public.sale_note_holds(NEW.tenant_id, NEW.id);
    RETURN NULL;
  END IF;
  IF NEW.status = 'AUTORIZADA' AND (TG_OP = 'INSERT' OR OLD.status <> 'AUTORIZADA') THEN
    -- The sale's sums, then what holds its balance (receipts, abonos and now the notes). The application locks the sale before the customer;
    -- the order is the application's, a direct writer must keep it.
    PERFORM public.sale_note_caps(NEW.tenant_id, NEW.sale_id);
    PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
  END IF;
  RETURN NULL;
END
$$;
