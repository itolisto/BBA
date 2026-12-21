\ir 000_guard.sql

-- The Asociación Solidarista's profiles and association codes (T-ASOC S1, ADR-0030; backend/PERMISSIONS.md, "Association profiles"), in its
-- tenant only (...0003), by T-UI's contract (T-UI.md, U1 §6): no other tenant's profile, ADMIN included, holds an `association_*` code,
-- so ASTRA's menu does not move. `020_demo_profiles.sql` gives ADMIN every code of the registry one by one in the four tenants; the
-- association's codes are not in it, so ADMIN of ...0003 gets them here. Idempotent. It runs before 030, which names the profiles.
-- Slice S1's codes and the five seat codes of the authorisation matrix (UC-ASO-013), and slice S2's two (association_saving.create: ASO_OPERACIONES;
-- association_saving.void: ASO_GERENCIA, so recording and voiding are two people) and slice S4's three (below) and its stage 3's three (the disbursement's); each later slice adds its own in its own statement. PROVISIONAL: which profile verifies a member's bank details
-- (ASO_GERENCIA and ADMIN: the person who recorded them cannot), and what the seats read until their own codes exist.

BEGIN;

CREATE TEMP TABLE seed_asoc_profile (code text PRIMARY KEY, name text NOT NULL) ON COMMIT DROP;
INSERT INTO seed_asoc_profile (code, name) VALUES
  ('ASO_OPERACIONES', 'Operaciones de la asociación'),
  ('ASO_GERENCIA', 'Gerencia de la asociación'),
  ('ASO_JUNTA', 'Junta directiva'),
  ('ASO_PRESIDENCIA', 'Presidencia de la Junta'),
  ('ASO_VICEPRESIDENCIA', 'Vicepresidencia de la Junta'),
  ('ASO_TESORERIA_JD', 'Tesorería de la Junta');

CREATE TEMP TABLE seed_asoc_permission (profile_code text NOT NULL, permission text NOT NULL) ON COMMIT DROP;
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_member.read'),
  ('ADMIN', 'association_member.create'),
  ('ADMIN', 'association_member.update'),
  ('ADMIN', 'association_member.verify'),
  ('ADMIN', 'association_member.bank_read'),
  ('ADMIN', 'association_settings.update'),
  ('ADMIN', 'association_policy.update'),
  ('ADMIN', 'association_credit.approve'),
  ('ADMIN', 'association_credit.approve_unlimited'),
  ('ADMIN', 'association_release.sign_presidency'),
  ('ADMIN', 'association_release.sign_vice_presidency'),
  ('ADMIN', 'association_release.sign_treasury'),
  ('ADMIN', 'association_saving.create'),
  ('ADMIN', 'association_saving.void'),
  ('ASO_OPERACIONES', 'association_member.read'),
  ('ASO_OPERACIONES', 'association_member.create'),
  ('ASO_OPERACIONES', 'association_member.update'),
  ('ASO_OPERACIONES', 'association_member.bank_read'),
  ('ASO_OPERACIONES', 'association_saving.create'),
  ('ASO_GERENCIA', 'association_member.read'),
  ('ASO_GERENCIA', 'association_member.verify'),
  ('ASO_GERENCIA', 'association_member.bank_read'),
  ('ASO_GERENCIA', 'association_credit.approve'),
  ('ASO_GERENCIA', 'association_saving.void'),
  ('ASO_JUNTA', 'association_member.read'),
  ('ASO_JUNTA', 'association_policy.update'),
  ('ASO_JUNTA', 'association_credit.approve'),
  ('ASO_JUNTA', 'association_credit.approve_unlimited'),
  ('ASO_PRESIDENCIA', 'association_member.read'),
  ('ASO_PRESIDENCIA', 'association_release.sign_presidency'),
  ('ASO_VICEPRESIDENCIA', 'association_member.read'),
  ('ASO_VICEPRESIDENCIA', 'association_release.sign_vice_presidency'),
  ('ASO_TESORERIA_JD', 'association_member.read'),
  ('ASO_TESORERIA_JD', 'association_release.sign_treasury'),
  ('CONTADOR', 'association_member.read'),
  ('CONTADOR', 'association_settings.update'),
  ('AUDITOR', 'association_member.read');
-- Slice S4's three (T-ASOC): association_loan.create and association_loan.analyze: ASO_OPERACIONES (V338 gives the analysis to the Operaciones
-- seat, ASOC338 L42469; the quote's creator and its analyst are two different people of that profile, BR-ASO-017, so the demo has operaciones3
-- and analista3), the approval staying with ASO_GERENCIA and ASO_JUNTA (association_credit.approve); association_loan.read: the association's
-- profiles that read the book, CONTADOR and AUDITOR. ADMIN holds all three and is bound by segregation of duties like anyone (BR-APR-002).
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_loan.read'),
  ('ADMIN', 'association_loan.create'),
  ('ADMIN', 'association_loan.analyze'),
  ('ASO_OPERACIONES', 'association_loan.read'),
  ('ASO_OPERACIONES', 'association_loan.create'),
  ('ASO_OPERACIONES', 'association_loan.analyze'),
  ('ASO_GERENCIA', 'association_loan.read'),
  ('ASO_JUNTA', 'association_loan.read'),
  ('ASO_PRESIDENCIA', 'association_loan.read'),
  ('ASO_VICEPRESIDENCIA', 'association_loan.read'),
  ('ASO_TESORERIA_JD', 'association_loan.read'),
  ('CONTADOR', 'association_loan.read'),
  ('AUDITOR', 'association_loan.read');
-- Slice S4 stage 3's three (T-ASOC; BR-ASO-021): association_disbursement.create: TESORERIA (tesoreria3) and ADMIN; association_disbursement.read:
-- TESORERIA, CONTADOR, AUDITOR and ADMIN; association_disbursement.void: CONTADOR (contador3) and ADMIN, so recording and voiding are two people.
-- PROVISIONAL (the accountant and the client confirm the profiles). Never a seat profile (ASO_PRESIDENCIA, ASO_VICEPRESIDENCIA, ASO_TESORERIA_JD):
-- the recorder signed neither side of the release; no ASO_* profile is a treasury or accounting seat. TESORERIA also reads the book of loans and
-- the members, and the whole bank account number (association_member.bank_read: the treasurer needs it to make a transfer). ADMIN holds create and
-- void both and is bound by segregation of duties like anyone (BR-APR-007: the voider is not the recorder).
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_disbursement.create'),
  ('ADMIN', 'association_disbursement.read'),
  ('ADMIN', 'association_disbursement.void'),
  ('TESORERIA', 'association_disbursement.create'),
  ('TESORERIA', 'association_disbursement.read'),
  ('TESORERIA', 'association_member.read'),
  ('TESORERIA', 'association_member.bank_read'),
  ('TESORERIA', 'association_loan.read'),
  ('CONTADOR', 'association_disbursement.read'),
  ('CONTADOR', 'association_disbursement.void'),
  ('AUDITOR', 'association_disbursement.read');
-- Slice S5 stage 1's nine (T-ASOC; BR-ASO-022..028), PROVISIONAL (the client and the accountant confirm the profiles):
--   association_lot.read: every profile that reads the book (the six ASO_* profiles, TESORERIA, CONTADOR, AUDITOR, ADMIN);
--   association_lot.create (issue, send, return, apply): ASO_OPERACIONES, ADMIN;  association_lot.cancel (request a cancellation): ASO_OPERACIONES, ADMIN;
--   association_lot.approve (approve or reject it, another person): ASO_GERENCIA, ADMIN;
--   association_payment.create: ASO_OPERACIONES, TESORERIA, ADMIN;  association_payment.void: CONTADOR, ADMIN (the voider is never the recorder);
--   association_exception.create: ASO_OPERACIONES, ADMIN;  .approve (a loan up to the Gerencia's limit): ASO_GERENCIA, ADMIN;
--   .approve_unlimited (any amount): ASO_JUNTA, ADMIN.
-- The three seat profiles (ASO_PRESIDENCIA, ASO_VICEPRESIDENCIA, ASO_TESORERIA_JD) read lots and hold no creating or approving code. ADMIN holds all
-- nine and is bound by segregation of duties like anyone (BR-APR-002, BR-APR-007). The queue of exceptions and the live plan need only
-- association_loan.read (UC-ASO-073, UC-ASO-078). Demo users: operaciones3 requests, gerencia3 and junta3 decide, contador3 voids.
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_lot.read'),
  ('ADMIN', 'association_lot.create'),
  ('ADMIN', 'association_lot.cancel'),
  ('ADMIN', 'association_lot.approve'),
  ('ADMIN', 'association_payment.create'),
  ('ADMIN', 'association_payment.void'),
  ('ADMIN', 'association_exception.create'),
  ('ADMIN', 'association_exception.approve'),
  ('ADMIN', 'association_exception.approve_unlimited'),
  ('ASO_OPERACIONES', 'association_lot.read'),
  ('ASO_OPERACIONES', 'association_lot.create'),
  ('ASO_OPERACIONES', 'association_lot.cancel'),
  ('ASO_OPERACIONES', 'association_payment.create'),
  ('ASO_OPERACIONES', 'association_exception.create'),
  ('ASO_GERENCIA', 'association_lot.read'),
  ('ASO_GERENCIA', 'association_lot.approve'),
  ('ASO_GERENCIA', 'association_exception.approve'),
  ('ASO_JUNTA', 'association_lot.read'),
  ('ASO_JUNTA', 'association_exception.approve'),
  ('ASO_JUNTA', 'association_exception.approve_unlimited'),
  ('ASO_PRESIDENCIA', 'association_lot.read'),
  ('ASO_VICEPRESIDENCIA', 'association_lot.read'),
  ('ASO_TESORERIA_JD', 'association_lot.read'),
  ('TESORERIA', 'association_lot.read'),
  ('TESORERIA', 'association_payment.create'),
  ('CONTADOR', 'association_lot.read'),
  ('CONTADOR', 'association_payment.void'),
  ('AUDITOR', 'association_lot.read');
-- Slice S6 stage 2's one (T-ASOC; BR-ASO-031, BR-ASO-032), PROVISIONAL (the client confirms the profiles): association_report.read reads the Board
-- report and the association's whole log (UC-ASO-085, UC-ASO-087): the Junta, the Gerencia and the three seats of the Board, the accountant, the
-- auditor and ADMIN. Never ASO_OPERACIONES (the log shows who did what, the Board's view is not the operator's) and never TESORERIA.
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_report.read'),
  ('ASO_GERENCIA', 'association_report.read'),
  ('ASO_JUNTA', 'association_report.read'),
  ('ASO_PRESIDENCIA', 'association_report.read'),
  ('ASO_VICEPRESIDENCIA', 'association_report.read'),
  ('ASO_TESORERIA_JD', 'association_report.read'),
  ('CONTADOR', 'association_report.read'),
  ('AUDITOR', 'association_report.read');
-- Slice S6 stage 1's three (T-ASOC; BR-ASO-029), PROVISIONAL (the client confirms the profiles): association_entry.read reads the posting queue
-- (UC-ASO-080): CONTADOR, AUDITOR and ADMIN; association_entry.post posts a movement (UC-ASO-081): CONTADOR and ADMIN;
-- association_entry.void voids a posting (UC-ASO-082): CONTADOR and ADMIN, never the poster (BR-APR-007): the demo's contador3 and admin3 are two people who both hold post and void, so one posts and the other voids. Never a seat profile, ASO_OPERACIONES nor TESORERIA.
INSERT INTO seed_asoc_permission (profile_code, permission) VALUES
  ('ADMIN', 'association_entry.read'),
  ('ADMIN', 'association_entry.post'),
  ('ADMIN', 'association_entry.void'),
  ('CONTADOR', 'association_entry.read'),
  ('CONTADOR', 'association_entry.post'),
  ('CONTADOR', 'association_entry.void'),
  ('AUDITOR', 'association_entry.read');

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM profile WHERE tenant_id = t AND code = 'ADMIN') THEN
    RAISE EXCEPTION 'seed 025: run 020_demo_profiles.sql first';
  END IF;

  INSERT INTO profile (tenant_id, code, name)
  SELECT t, s.code, s.name FROM seed_asoc_profile s
  ON CONFLICT (tenant_id, code) DO NOTHING;

  INSERT INTO profile_permission (tenant_id, profile_id, permission)
  SELECT t, p.id, s.permission
  FROM seed_asoc_permission s
  JOIN profile p ON p.tenant_id = t AND p.code = s.profile_code AND p.origin = 'SEEDED'
  ON CONFLICT (tenant_id, profile_id, permission) DO NOTHING;
END
$$;

COMMIT;
