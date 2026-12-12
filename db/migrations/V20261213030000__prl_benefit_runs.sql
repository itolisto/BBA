-- The aguinaldo and Bono 14 runs (slice 20h, lane D3 of the parity sprint). Owning module: payroll. Implements: UC-PRL-017 (the kinds
-- `AGUINALDO` and `BONO14`), BR-PRL-036, BR-PRL-016, BR-PRL-029, BR-TAX-020, BR-TAX-021. The registration migration V20261212000000 and
-- 20d's V20261212040000 already admit the kinds, the concepts `AGUINALDO_PAGO` and `BONO14_PAGO`, the roles and the entry; nothing of
-- them is restated here but the two functions below.
--
-- What a benefit run is. It hangs on the period that closes the benefit's year (30 November for the aguinaldo, 30 June for Bono 14:
-- a period already validated and closed when December and July come, so no ordinary period is held open for the payment), is
-- prepared, approved, posted, paid and voided as any run, and holds per employee one `AGUINALDO_PAGO` (or `BONO14_PAGO`) line, the
-- amount paid, which the entry debits to the provision's liability (the provision drawn down), and, when the employee's provision
-- does not cover it, one `PROVISION_AGUINALDO` (or `PROVISION_BONO14`) line for the shortfall (debit to the expense role, credit to the
-- provision), so the preview and the posting build the same entry from the lines alone. The payment is not IGSS-based and carries no
-- ISR line: the part above the exemption feeds the next month-closing ordinary run's projection (BR-PRL-028, BR-PRL-036).
--
-- This migration adds:
--   - `payroll_run.aguinaldo_part` (`FULL`, `FIRST_HALF`, `SECOND_HALF`; null for every other kind): the 50 % December and 50 % January
--     split is a run for the employees chosen (decision 10 of the 20-21 list), and a recomputation needs to know which one it is. It
--     is written at the insert only (no UPDATE grant, and `payroll_run_part_frozen_tg` for the owner role).
--   - `payroll_run_benefit_ck`: a benefit run's period ends on 30 November (`AGUINALDO`) or 30 June (`BONO14`); a part exists exactly
--     for the aguinaldo.
--   - `payroll_run_totals_agree`, restated whole from V20261212040000__prl_payroll_run (the newest text): a benefit run holds only its
--     payment's and its provision's concepts (no ISR line), and no employee's provision line exceeds that employee's payment.
--   - `payroll_run_line_benefit_uq`: one payment line per employee in a run (a partial unique index, which also serves the probe below).
--   - `payroll_run_benefit_agrees` (new, run by `payroll_run_check`): no employee holds a live payment of the same kind and year in two
--     live runs, but a `FIRST_HALF` and a `SECOND_HALF` pair; a `SECOND_HALF` run's employees each hold a live `FIRST_HALF` of the year,
--     and a `FIRST_HALF` run that is no longer live (voided or discarded) leaves no live `SECOND_HALF` payment without one.
--   - `payroll_run_check`, restated whole from V20261212076000__prl_payroll_payment (the newest text): the benefit proof added.
-- The amount an employee is owed is the application's (it depends on the salary history and the service year); the database proves the
-- shape and that nobody is paid twice, not the entitlement.
--
-- Index: `payroll_run_line_benefit_uq (tenant_id, payroll_employee_id, run_id) WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')`:
-- the probe of `payroll_run_benefit_agrees` (an employee's payment lines of the other runs, once per employee of a benefit run, at every
-- row event of such a run) reads only the employee's payment lines, never the whole history of the employee's lines in
-- `payroll_run_line_employee_idx`; unique, it also keeps one payment line per employee in a run. Volume evidence (EXPLAIN at 2,500
-- employees) is owed to the integrator's volume pass: the index holds one entry per employee per benefit run (a few thousand rows a year).
-- Concurrency: the proof reads committed rows, and two runs of one period are serialised by the application's lock of the period `FOR NO
-- KEY UPDATE`; a MENSUAL and a QUINCENAL period that both end on 30 November are not serialised by it (a recorded gap: the application's
-- one-live-whole-run rule per employee makes them refuse each other in turn, and the database proof catches the second commit only once
-- the first is visible).

CREATE UNIQUE INDEX payroll_run_line_benefit_uq ON payroll_run_line (tenant_id, payroll_employee_id, run_id)
  WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO');

ALTER TABLE payroll_run ADD COLUMN aguinaldo_part text
  CONSTRAINT payroll_run_aguinaldo_part_ck CHECK (aguinaldo_part IN ('FULL', 'FIRST_HALF', 'SECOND_HALF'));

ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_benefit_ck CHECK (
  (kind = 'AGUINALDO') = (aguinaldo_part IS NOT NULL)
  AND (kind <> 'AGUINALDO' OR (extract(month FROM period_end) = 11 AND extract(day FROM period_end) = 30))
  AND (kind <> 'BONO14' OR (extract(month FROM period_end) = 6 AND extract(day FROM period_end) = 30)));

GRANT INSERT (aguinaldo_part) ON payroll_run TO bba_app;

CREATE FUNCTION payroll_run_part_frozen() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'payroll_run %: the part of an aguinaldo run never changes (BR-PRL-036)', OLD.number USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER payroll_run_part_frozen_tg BEFORE UPDATE OF aguinaldo_part ON payroll_run
  FOR EACH ROW WHEN (OLD.aguinaldo_part IS DISTINCT FROM NEW.aguinaldo_part) EXECUTE FUNCTION payroll_run_part_frozen();

-- payroll_run_totals_agree, restated whole from V20261212040000__prl_payroll_run: the benefit kinds' concepts, and the shortfall proof.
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
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO')
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14') END)) AS foreign_concepts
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
END
$$;

-- One payment per person per year and kind, but the two halves; a second half follows a first (BR-PRL-036).
CREATE FUNCTION payroll_run_benefit_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND OR r.kind NOT IN ('AGUINALDO', 'BONO14') THEN
    RETURN;
  END IF;
  IF r.status NOT IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA') THEN
    -- A first half that is no longer live (voided or discarded) leaves no live second half paying an employee without a live first half.
    IF r.aguinaldo_part = 'FIRST_HALF' AND EXISTS (
         SELECT 1 FROM public.payroll_run_line l2
           JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id AND r2.kind = 'AGUINALDO'
                                      AND r2.aguinaldo_part = 'SECOND_HALF'
                                      AND r2.status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA')
                                      AND extract(year FROM r2.period_end) = extract(year FROM r.period_end)
          WHERE l2.tenant_id = r.tenant_id AND l2.concept = 'AGUINALDO_PAGO'
            AND l2.payroll_employee_id IN (SELECT payroll_employee_id FROM public.payroll_run_line
                                            WHERE tenant_id = r.tenant_id AND run_id = r.id AND concept = 'AGUINALDO_PAGO')
            AND NOT EXISTS (
                  SELECT 1 FROM public.payroll_run_line l3
                    JOIN public.payroll_run r3 ON r3.tenant_id = l3.tenant_id AND r3.id = l3.run_id AND r3.kind = 'AGUINALDO'
                                               AND r3.aguinaldo_part = 'FIRST_HALF'
                                               AND r3.status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA')
                                               AND extract(year FROM r3.period_end) = extract(year FROM r.period_end)
                   WHERE l3.tenant_id = r.tenant_id AND l3.payroll_employee_id = l2.payroll_employee_id
                     AND l3.concept = 'AGUINALDO_PAGO')) THEN
      RAISE EXCEPTION 'payroll_run %: the first half of an aguinaldo stays while a second half of the same year follows it (BR-PRL-036)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
         JOIN public.payroll_run_line l2 ON l2.tenant_id = l.tenant_id AND l2.payroll_employee_id = l.payroll_employee_id
                                         AND l2.run_id <> l.run_id AND l2.concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')
         JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id AND r2.kind = r.kind
                                    AND r2.status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA')
                                    AND extract(year FROM r2.period_end) = extract(year FROM r.period_end)
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')
          AND coalesce(r.aguinaldo_part, '-') || '/' || coalesce(r2.aguinaldo_part, '-')
              NOT IN ('FIRST_HALF/SECOND_HALF', 'SECOND_HALF/FIRST_HALF')) THEN
    RAISE EXCEPTION 'payroll_run %: an employee is paid once a year in a % run, but for the two halves (BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.aguinaldo_part = 'SECOND_HALF' AND EXISTS (
       SELECT 1 FROM (SELECT DISTINCT payroll_employee_id FROM public.payroll_run_line
                       WHERE tenant_id = r.tenant_id AND run_id = r.id) e
        WHERE NOT EXISTS (
                SELECT 1 FROM public.payroll_run_line l2
                  JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id
                 WHERE l2.tenant_id = r.tenant_id AND l2.payroll_employee_id = e.payroll_employee_id AND l2.concept = 'AGUINALDO_PAGO'
                   AND r2.kind = 'AGUINALDO' AND r2.aguinaldo_part = 'FIRST_HALF'
                   AND r2.status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA')
                   AND extract(year FROM r2.period_end) = extract(year FROM r.period_end))) THEN
    RAISE EXCEPTION 'payroll_run %: the second half of an aguinaldo follows a first half of the same year (BR-PRL-036)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_run_check, restated whole from V20261212076000__prl_payroll_payment (the newest text): the benefit proof added.
CREATE OR REPLACE FUNCTION payroll_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_run_totals_agree(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_entry_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_payment_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_benefit_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

GRANT EXECUTE ON FUNCTION payroll_run_benefit_agrees(uuid, uuid) TO bba_app;
