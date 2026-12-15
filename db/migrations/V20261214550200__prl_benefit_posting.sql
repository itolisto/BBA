-- The posting of a benefit application and the netted line of a 20h run (slice P4 of track T-PRL, stage 2, 2026-12-15). Owning module: payroll
-- (package prl). Implements: BR-PRL-050 (the payment of a cash application posts one entry EG, document PAYROLL_BENEFIT_PAYMENT: debit the
-- benefit's PROVISION_* role on the employee's branch, cost centre and business line, credit the bank's ledger account; voided with it),
-- BR-PRL-036 (rev.: a 20h run pays the statutory amount less the cycle's PAGADA applications, one negative APLICACION_NETEADA line per
-- employee), BR-JRN-014 (a document and its entry agree), BR-TRE-011 (one bank line, one book item). UC-PRL-071, UC-PRL-072, UC-PRL-017.
-- After V20261214540000 (the tables, whose `entry_id` foreign key, its unique index and the `payroll_benefit_application_guard` already stand:
-- nothing of them is repeated here). V20261214000000 already admits the document PAYROLL_BENEFIT_PAYMENT in `journal_entry_document_ck` and in
-- `bank_reference_document_kind_ck`; nothing of the ledger's or the bank reference's checks is restated here.
--
-- What this migration restates, each whole from its newest live text (V20261214550000__prl_pay_changes, found by grep):
--   - `payroll_run_line_concept_ck`: the new concept APLICACION_NETEADA (the whole list kept);
--   - `payroll_run_line_sign_ck` (its only text is V20261212040000__prl_payroll_run's): the one negative concept besides AUSENCIA is
--     APLICACION_NETEADA, so the sign check says (concept IN ('AUSENCIA', 'APLICACION_NETEADA')) = (amount < 0);
--   - `payroll_run_totals_agree`: APLICACION_NETEADA counts in gross (a negative amount, so net = gross - deductions = S - A), is a concept of
--     the AGUINALDO and BONO14 runs only (and of no ORDINARIA, ANTICIPO or COMPLEMENTARIA run), and one new clause (at most one per employee,
--     below 0, at most the employee's payment). Every other clause is kept as it was, the clause "a provision line is at most the payment
--     line" included: UC-PRL-017 (b) fixes the shortfall as the statutory amount less the provision held, which ignores the applications, so
--     the shortfall never depends on what is netted and the old bound still holds. (The entry debits the provision's liability S - A: the
--     line's role is the payment's, so a negative line lowers the role's sum; it stays above 0 by the new clause);
--   - `payroll_payment_agrees` and `payroll_payment_cheques_agree`: the net per branch, cost centre and business line, and per employee, counts
--     APLICACION_NETEADA as an earning, so the payment's debit to SALARIES_PAYABLE and a cheque are for S - A.
-- No payment line of 0 is ever stored (`payroll_run_line_amount_ck`): an employee whose applications cover the statutory amount keeps his
-- payment line S and a netted line -S, and a net of 0, which the payment and the cheques already skip (net <> 0).
--
-- The agreement of an application with its entry (db/CLAUDE.md, "document that posts"; `document_date` compared from the start): two deferred
-- constraint triggers, one on `payroll_benefit_application` and one on `journal_entry` (document type PAYROLL_BENEFIT_PAYMENT, which also
-- requires the application to name that very entry), both calling `payroll_benefit_application_agrees`. For a PAGADA or ANULADA application: its
-- entry is its own EG (origin PAYROLL, document PAYROLL_BENEFIT_PAYMENT naming it, purpose MAIN, dated `payment_date`, of its amount, with no
-- partner, POSTED while PAGADA and VOIDED once ANULADA); its lines are one credit on the bank account's ledger account for the amount with no
-- dimension and one debit for the amount with no project; while PAGADA that debit is on the account the benefit's PROVISION_* role names now
-- and on the employee's own branch, cost centre and business line (once voided, a later remap of the role or a change of the file's dimensions
-- cannot undo the proof); an application that is not PAGADA or ANULADA has no entry naming it.
-- Lock order and the guard of the application: V20261214540000's.
-- Indexes: none new (the two lookups, by entry and by document, are served by `payroll_benefit_application_entry_uq` and the journal's own
-- document index).

-- ---- the line concept --------------------------------------------------------------------------------------------------------------------

-- Restated whole from V20261214550000__prl_pay_changes (its newest text) with APLICACION_NETEADA.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_concept_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
  'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
  'IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
  'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'ANTICIPO_APLICADO',
  'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'APLICACION_NETEADA')) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_concept_ck;

-- The sign check, restated whole from V20261212040000__prl_payroll_run (its only text): AUSENCIA and APLICACION_NETEADA are negative, every
-- other concept positive.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_sign_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_sign_ck CHECK ((concept IN ('AUSENCIA', 'APLICACION_NETEADA')) = (amount < 0)) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_sign_ck;

-- ---- the application's agreement with its entry ----------------------------------------------------------------------------------------

CREATE FUNCTION payroll_benefit_application_agrees(p_tenant uuid, p_application uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  f        record;
  bank     uuid;
  provider uuid;
  s        record;
BEGIN
  SELECT * INTO a FROM public.payroll_benefit_application WHERE tenant_id = p_tenant AND id = p_application;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_benefit_application %: an entry of a benefit payment needs its application (BR-JRN-014)', p_application
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.status NOT IN ('PAGADA', 'ANULADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = a.tenant_id AND e.document_type = 'PAYROLL_BENEFIT_PAYMENT' AND e.document_id = a.id) THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a % application has no entry (BR-PRL-050, BR-JRN-014)', a.id, a.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = a.tenant_id AND e.id = a.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_BENEFIT_PAYMENT' AND e.document_id = a.id AND e.document_purpose = 'MAIN'
          AND e.document_date = a.payment_date AND e.total = a.amount AND e.partner_id IS NULL
          AND e.status = CASE a.status WHEN 'ANULADA' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_benefit_application %: its entry must be its own EG, dated the payment''s date, of its amount, posted while the application stands and voided once annulled (BR-PRL-050, BR-JRN-014)',
      a.id USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = a.tenant_id AND id = a.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND credit = a.amount AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND debit = a.amount AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = a.tenant_id AND entry_id = a.entry_id;
  IF s.n <> 2 OR s.bank_lines <> 1 OR s.debit_lines <> 1 OR s.debits <> a.amount OR s.credits <> a.amount THEN
    RAISE EXCEPTION 'payroll_benefit_application %: one credit on the bank account''s ledger account for the amount with no dimension and one debit for the amount (BR-PRL-050, BR-TRE-011)',
      a.id USING ERRCODE = 'check_violation';
  END IF;
  IF a.status = 'PAGADA' THEN
    SELECT s2.account_id INTO provider FROM public.system_account s2
     WHERE s2.tenant_id = a.tenant_id
       AND s2.role = CASE a.benefit WHEN 'AGUINALDO' THEN 'PROVISION_AGUINALDO' WHEN 'BONO14' THEN 'PROVISION_BONO14'
                                    ELSE 'PROVISION_SEVERANCE' END;
    SELECT branch_id, cost_centre_id, business_line_id INTO f
      FROM public.payroll_employee WHERE tenant_id = a.tenant_id AND id = a.payroll_employee_id;
    IF NOT EXISTS (
         SELECT 1 FROM public.journal_entry_line l
          WHERE l.tenant_id = a.tenant_id AND l.entry_id = a.entry_id AND l.debit = a.amount AND l.credit = 0
            AND l.account_id = provider AND l.branch_id IS NOT DISTINCT FROM f.branch_id
            AND l.cost_center_id IS NOT DISTINCT FROM f.cost_centre_id AND l.business_line_id IS NOT DISTINCT FROM f.business_line_id
            AND l.project_id IS NULL) THEN
      RAISE EXCEPTION 'payroll_benefit_application %: its debit is on the benefit''s provision account, on the employee''s branch, cost centre and business line (BR-PRL-050, BR-PRL-041)',
        a.id USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;

CREATE FUNCTION payroll_benefit_application_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_benefit_application_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_benefit_application_check_tg
  AFTER INSERT OR UPDATE ON payroll_benefit_application DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_benefit_application_check();

-- The journal's side: an entry naming a benefit payment is that application's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_payroll_benefit_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.payroll_benefit_application a
                  WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.document_id AND a.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a benefit payment is that application''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_benefit_application_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_payroll_benefit_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'PAYROLL_BENEFIT_PAYMENT') EXECUTE FUNCTION journal_entry_payroll_benefit_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION payroll_benefit_application_agrees(uuid, uuid) TO bba_app;

-- ---- the run lines' net with the netted applications ------------------------------------------------------------------------------------

-- payroll_payment_cheques_agree, restated whole from V20261214550000__prl_pay_changes (its newest text): the employee's net on the run counts
-- APLICACION_NETEADA (a negative amount) as an earning. Every other proof is P3's.
CREATE OR REPLACE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y       record;
  r       record;
  cheques bigint;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment_cheque: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0 AND r.kind <> 'ANTICIPO'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_payment_agrees, restated whole from V20261214550000__prl_pay_changes (its newest text): the net per branch, cost centre and
-- business line counts APLICACION_NETEADA as an earning, so a 20h run's payment is the statutory amount less the applications netted (the
-- payment's entry debits SALARIES_PAYABLE for exactly that net). Every other proof is P3's.
CREATE OR REPLACE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
  expect bigint[];
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
    RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, and its run PAGADA while it stands (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = r.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_payment of %: its entry must be its own EG, dated the payment''s date, of the net, posted while the payment stands and voided once annulled (BR-PRL-033, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: credits on the bank account''s ledger account with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The bank's credit lines are one for the transfer total (when above 0) and one per cheque, each its own amount, so each bank
  -- movement is one book item (BR-TRE-011): the sorted amounts of the two sides are the same.
  SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
    FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
          UNION ALL
          SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
  SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
    FROM public.journal_entry_line
   WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
     AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
  IF expect IS DISTINCT FROM got THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque (BR-PRL-033, BR-TRE-011)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR and the store deductions (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = y.tenant_id AND run_id = y.run_id
           GROUP BY branch_id, cost_centre_id, business_line_id),
       paid AS MATERIALIZED (
          SELECT branch_id, cost_center_id, business_line_id, sum(debit) AS net FROM public.journal_entry_line
           WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
           GROUP BY branch_id, cost_center_id, business_line_id)
       SELECT 1 FROM run_net a
        WHERE a.net <> 0 AND NOT EXISTS (SELECT 1 FROM paid p WHERE p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)
       UNION ALL
       SELECT 1 FROM paid p
        WHERE NOT EXISTS (SELECT 1 FROM run_net a WHERE a.net <> 0 AND p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)) THEN
    RAISE EXCEPTION 'payroll_payment of %: its debit lines are the run''s net per branch, cost centre and business line (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The run's side, whichever row moved: a payment voided with its entry while its run stays PAGADA leaves the run unpaid in fact
  -- (db-reviewer 2026-12-12). The run's own check (PAGADA exactly while one live payment stands) is the same function.
  PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
END
$$;

-- payroll_run_totals_agree, restated whole from V20261214550000__prl_pay_changes (its newest text). Moves of P4: APLICACION_NETEADA counts in
-- gross (it is negative), only an AGUINALDO or BONO14 run holds it, and a new clause bounds it (see the clause). The clause "a provision line is
-- at most the employee's payment" is kept as it was: the shortfall of a 20h run is the statutory amount less the provision held, which ignores
-- the applications (UC-PRL-017 b), so it does not depend on them. Every other clause is P3's.
CREATE OR REPLACE FUNCTION payroll_run_totals_agree(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  s  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_line: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, count(DISTINCT payroll_employee_id) AS emp,
         coalesce(sum(amount) FILTER (WHERE concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES',
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                         'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO',
                                                         'PRESTAMO_ABONO', 'CUOTA_ASOCIACION')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO', 'APLICACION_NETEADA')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO', 'APLICACION_NETEADA')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14', 'APLICACION_NETEADA') END)) AS foreign_concepts
    INTO s
    FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id;
  IF s.n <> r.line_count OR s.emp <> r.employee_count OR s.gross <> r.gross OR s.deductions <> r.deductions OR s.employer <> r.employer_cost
     OR s.provisions <> r.provisions THEN
    RAISE EXCEPTION 'payroll_run %: its figures are not its lines'' (BR-PRL-026, BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.foreign_concepts > 0 THEN
    RAISE EXCEPTION 'payroll_run %: a % run holds only the concepts of its kind (BR-PRL-030, BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The advance netted (BR-PRL-021, BR-PRL-026): each ANTICIPO_APLICADO of the settlement is its employee's ANTICIPO of the advance it names,
  -- and each ANTICIPO of that advance is netted in full. A run that names no advance holds none.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND NOT (r.advance_run_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM public.payroll_run_line a
                 WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.payroll_employee_id = l.payroll_employee_id
                   AND a.concept = 'ANTICIPO' AND a.amount = l.amount)))
     OR (r.advance_run_id IS NOT NULL AND EXISTS (
           SELECT 1 FROM public.payroll_run_line a
            WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.concept = 'ANTICIPO'
              AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                               WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = a.payroll_employee_id
                                 AND l.concept = 'ANTICIPO_APLICADO' AND l.amount = a.amount))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are the advance it names, employee by employee and in full (BR-PRL-021, BR-PRL-026)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- A benefit run's provision line is only the shortfall of its employee's payment (BR-PRL-036): never more than it.
  IF r.kind IN ('AGUINALDO', 'BONO14') AND EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14')), 0)
              > coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')), 0)) THEN
    RAISE EXCEPTION 'payroll_run %: a provision line of a % run is the shortfall of its employee''s payment, at most that payment (BR-PRL-036)',
      r.number, r.kind USING ERRCODE = 'check_violation';
  END IF;
  -- T-PRL P4 (BR-PRL-036 rev., UC-PRL-017): a benefit run's netted applications are one negative line of the employee, APLICACION_NETEADA, which
  -- counts as an earning, so the payment line S and the line -A make the employee's net S - A. At most one for an employee, below 0, and never
  -- more than the employee's payment line (a net of 0 is allowed: the applications cover the payment). Only an AGUINALDO or BONO14 run holds one
  -- (the kind filter above). That the amounts are the employee's PAGADA applications of the cycle is the application's and the close's.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING count(*) FILTER (WHERE concept = 'APLICACION_NETEADA') > 1
           OR count(*) FILTER (WHERE concept = 'APLICACION_NETEADA' AND amount > 0) > 0
           OR coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO', 'APLICACION_NETEADA')), 0) < 0) THEN
    RAISE EXCEPTION 'payroll_run %: an employee has at most one APLICACION_NETEADA line, below 0 and at most his payment (BR-PRL-036)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;
