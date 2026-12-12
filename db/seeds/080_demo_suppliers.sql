\ir 000_guard.sql

-- Demo suppliers of the first company, one or more in each status a screen shows (provenance: README.md). Synthetic names and
-- NITs. Each goes through real approval rounds by the three purchasing users of 030 (BR-APR-002), so the database's guards
-- accept it; its code comes from the company's PRV series like any other (BR-NUM-002). Idempotent: a supplier whose NIT exists
-- is left as it is, and no number is taken for it.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  assistant uuid;
  reviewer uuid;
  manager uuid;
  s record;
  sid uuid;
  rid uuid;
  num bigint;
  yr int := extract(year FROM (now() AT TIME ZONE 'America/Guatemala'))::int;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO assistant FROM app_user u WHERE u.tenant_id = t AND u.email = 'compras@example.test';
  SELECT u.id INTO reviewer FROM app_user u WHERE u.tenant_id = t AND u.email = 'revisor@example.test';
  SELECT u.id INTO manager FROM app_user u WHERE u.tenant_id = t AND u.email = 'logistica@example.test';
  IF assistant IS NULL OR reviewer IS NULL OR manager IS NULL THEN
    RAISE EXCEPTION 'seed 080: run 030_demo_users.sql first';
  END IF;

  FOR s IN SELECT * FROM (VALUES
    -- nit, legal name, trade name, products, payment method, final status
    ('45871236', 'Distribuidora La Económica, S.A.', 'La Económica', 'Abarrotes y productos de limpieza', 'TRANSFERENCIA', 'ACTIVO', 1),
    ('1234567K', 'Papelería y Suministros El Estudiante', 'El Estudiante', 'Papelería y útiles de oficina', 'CHEQUE', 'ACTIVO', 2),
    ('98765432', 'Servicios de Limpieza Brillante, S.A.', 'Brillante', 'Limpieza de oficinas', 'CHEQUE', 'PENDIENTE_VALIDACION', 3),
    ('55443322', 'Transportes Rápidos del Sur', NULL, 'Fletes y mensajería', 'ACH', 'PENDIENTE_APROBACION', 4),
    ('33221100', 'Ferretería La Llave', NULL, 'Herramientas y materiales', 'CHEQUE', 'BLOQUEADO', 5),
    -- Slice 14a: a supplier whose ISR is withheld at payment (OPCIONAL_SIMPLIFICADO, mode AUTO, BR-PAY-025), fiscal profile verified.
    ('77665544', 'Rivera y Asociados, Contadores', 'Rivera', 'Asesoría contable y legal', 'TRANSFERENCIA', 'ACTIVO', 6)
  ) AS v (nit, legal_name, trade_name, products, payment_method, final_status, ord) ORDER BY ord
  LOOP
    CONTINUE WHEN EXISTS (SELECT 1 FROM supplier WHERE tenant_id = t AND nit = s.nit);

    sid := uuidv7();
    rid := uuidv7();
    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at)
    VALUES (rid, t, 'SUPPLIER', sid, 1, now() - interval '10 days');
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'SUBMIT', assistant, now() - interval '10 days');

    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'PRV', yr, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
    RETURNING last_value INTO num;

    INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, trade_name, nit, products, contact_name,
      email, phone, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed, fiscal_verified, bank_verified,
      isr_regime, vat_regime, isr_withholding_mode, usual_purchase_type, credit_limit, credit_days, currency, payment_method,
      bank_name, bank_code, bank_account_type, bank_account_number, beneficiary, created_by, updated_by)
    VALUES (sid, t, format('PRV-%s-%s', yr, lpad(num::text, 6, '0')), 'PENDIENTE_VALIDACION', rid, s.legal_name, s.trade_name,
      s.nit, s.products, 'Contacto ' || coalesce(s.trade_name, s.legal_name), 'ventas' || s.ord || '@proveedor.example.test',
      '2200-000' || s.ord, true, true, true, true, s.payment_method <> 'CHEQUE',
      CASE WHEN s.ord = 6 THEN 'OPCIONAL_SIMPLIFICADO' ELSE 'UTILIDADES' END, 'GENERAL_12',
      CASE WHEN s.ord = 6 THEN 'AUTO' ELSE 'NO_APLICA' END,
      'INVENTARIO', 2500000, 30, 'GTQ', s.payment_method, CASE WHEN s.payment_method <> 'CHEQUE' THEN 'Banco Industrial' END,
      CASE WHEN s.payment_method <> 'CHEQUE' THEN 'BI' END, 'MONETARIA', CASE WHEN s.payment_method <> 'CHEQUE' THEN '000-' || s.ord || '00000-1' END,
      CASE WHEN s.payment_method <> 'CHEQUE' THEN s.legal_name END, assistant, assistant);

    CONTINUE WHEN s.final_status = 'PENDIENTE_VALIDACION';
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'VALIDATE', reviewer, now() - interval '9 days');
    UPDATE supplier SET status = 'PENDIENTE_APROBACION', updated_by = reviewer, version = version + 1 WHERE tenant_id = t AND id = sid;

    CONTINUE WHEN s.final_status = 'PENDIENTE_APROBACION';
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'APPROVE', manager, now() - interval '8 days');
    UPDATE supplier SET status = 'ACTIVO', updated_by = manager, version = version + 1 WHERE tenant_id = t AND id = sid;

    CONTINUE WHEN s.final_status = 'ACTIVO';
    UPDATE supplier SET status = 'BLOQUEADO', stop_reason = 'Reclamo por entregas incompletas en revisión.',
      stopped_at = now() - interval '2 days', stopped_by = manager, updated_by = manager, version = version + 1
    WHERE tenant_id = t AND id = sid;
  END LOOP;
END
$$;

COMMIT;
