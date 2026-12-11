-- The bank reference registry, slice 14b stage 1 (BR-TRE-018; c-28 a, c-82 c; decisions 1 and 14 of the 14-rest list, taken under
-- the user's standing decision of 2026-12-11). Owning module: treasury (package treasury.tre, written only through
-- treasury.api.BankReferences, in the caller's transaction). Implements: UC-PAY-008, UC-PAY-010, UC-PAY-011, UC-PAY-020, UC-PAY-022,
-- UC-PAY-023, UC-PAY-024, UC-PAY-025, UC-TRE-007, UC-TRE-008, UC-SAL-009, UC-SAL-010, UC-POS-004 and the deposit's void (revised).
--
-- 1. bank_reference: one row per bank reference a live document holds on one bank account, as one kind of voucher. The reference is
--    kept as its key (BR-PAY-016's key, bank_reference_key below: a cheque's 1 to 20 digits without leading zeros, "0" when all are
--    zeros; any other reference upper-cased without spaces), with the document that claims it. One live claim per bank account, kind
--    and key (bank_reference_live_uq, partial on released_at IS NULL): a second document of any type that claims the same key on the
--    same account as the same kind is refused (TRE_REFERENCE_DUPLICATE, or the caller's own code). A rejection, a void and a late
--    change release the claim (released_at, released_by), which frees the key for good; an own cheque that is voided keeps its claim
--    (c-82 c: the cheque was annulled, not reissued), as supplier_payment_cheque_uq keeps it. Standard columns: created_at and
--    created_by, released_at and released_by, no version and no updated_*: written once and released once, each with its own who and
--    when (bank_statement_line_claim's shape, db/CLAUDE.md).
--    Who claims what (UseCase-TRE.md, "The bank reference registry"):
--    - SUPPLIER_PAYMENT: its method as the kind, CHEQUE, ACH or ELECTRONICO (a payment by the legacy TRANSFERENCIA claims nothing);
--    - SAT_PAYMENT: BANCASAT, once it has a reference;
--    - BANK_MOVEMENT: DEPOSITO, NOTA_CREDITO (NOTA_CREDITO_BANCARIA), NOTA_DEBITO (NOTA_DEBITO_BANCARIA), TRANSFERENCIA, on its bank
--      account, and a transfer also on its destination account;
--    - RECEIPT: a receipt into a bank account by TRANSFERENCIA or DEPOSITO, as that kind; a receipt by CHEQUE claims nothing (the
--      customer's cheque number is its drawer bank's, and two customers' cheques may share one);
--    - CASH_DEPOSIT: DEPOSITO, the slip.
--    bank_reference_document_kind_ck holds that table. The registry is an application contract with the unique index behind it: no
--    agreement trigger ties a document to its claim (a document left unclaimed by a direct write only escapes the duplicate refusal,
--    never changes a figure), so no trigger here reads another module's table.
-- 2. Existing rows: every live document's reference is claimed in document order (created_at, then id, across every type), with
--    FORCE lifted on the five documents' tables for the reads (db/CLAUDE.md, "Tenancy and data types"): a document whose key another
--    live document of the same account and kind claimed first is left unclaimed (ON CONFLICT DO NOTHING on the partial index), and
--    the count is raised as a NOTICE (dev and demo data only: there is no production; 0 on a database migrated from empty). Live
--    means: a supplier payment PENDIENTE_APROBACION or CONTABILIZADO, and a voided cheque; a payment to SAT PENDIENTE_APROBACION or
--    CONTABILIZADO with a reference; a bank movement REGISTRADO; a receipt not ANULADO; a cash deposit not ANULADO. The rows go in
--    before the table's triggers exist and before its RLS is enabled, so nothing re-checks them under no bound tenant. This
--    migration reads purchasing's and sales' tables once, as the owner (the one-time owner read of
--    V20261128140000__pay_invoice_dte_type_supplier; the alternative, each module writing treasury's table from its own migration,
--    breaks one owner per table instead).
-- 3. The guard: inserted live; the only change is the release, once, with who and when; every other column frozen; no delete, no
--    truncate. It locks nothing.
--
-- Lock order: a claim takes no row lock of its own. Its insert waits on bank_reference_live_uq only for a concurrent uncommitted claim
-- of the same account, kind and key, and then fails or passes as that transaction ends; a release updates its own rows. Callers
-- claim after their document's own locks and before their number counter (UseCase-TRE.md, "The bank reference registry").
-- Cost: one index probe per claim and one indexed update per release (bank_reference_document_idx).

-- 1 ---------------------------------------------------------------------------------------------------------------
-- BR-PAY-016's key (supplier_payment.reference_key's expression), for every kind: the one definition the application calls in its
-- insert and the backfill below uses.
CREATE FUNCTION bank_reference_key(p_kind text, p_reference text) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE WHEN p_kind = 'CHEQUE' AND p_reference ~ '^[0-9]{1,20}$'
              THEN coalesce(nullif(ltrim(p_reference, '0'), ''), '0')
              ELSE upper(replace(p_reference, ' ', ''))
         END
$$;

CREATE TABLE bank_reference (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  bank_account_id  uuid        NOT NULL,
  voucher_kind     text        NOT NULL CONSTRAINT bank_reference_voucher_kind_ck
                                 CHECK (voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO', 'BANCASAT', 'DEPOSITO', 'NOTA_CREDITO',
                                                         'NOTA_DEBITO', 'TRANSFERENCIA')),
  reference_key    text        COLLATE "C" NOT NULL CONSTRAINT bank_reference_key_ck
                                 CHECK (char_length(reference_key) BETWEEN 1 AND 40 AND strpos(reference_key, ' ') = 0),
  document_type    text        NOT NULL,
  document_id      uuid        NOT NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  -- The claimer; null only on a backfilled claim whose document had none.
  created_by       uuid,
  released_at      timestamptz,
  released_by      uuid,
  CONSTRAINT bank_reference_tenant_id_uq UNIQUE (tenant_id, id),
  -- The kinds each document type claims (1. above).
  CONSTRAINT bank_reference_document_kind_ck CHECK (
    (document_type = 'SUPPLIER_PAYMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))
    OR (document_type = 'SAT_PAYMENT' AND voucher_kind = 'BANCASAT')
    OR (document_type = 'BANK_MOVEMENT' AND voucher_kind IN ('DEPOSITO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'TRANSFERENCIA'))
    OR (document_type = 'RECEIPT' AND voucher_kind IN ('DEPOSITO', 'TRANSFERENCIA'))
    OR (document_type = 'CASH_DEPOSIT' AND voucher_kind = 'DEPOSITO')),
  CONSTRAINT bank_reference_released_ck CHECK ((released_at IS NULL) = (released_by IS NULL)),
  CONSTRAINT bank_reference_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id)
);

-- BR-TRE-018: one live claim per bank account, voucher kind and key (BankReferences.claim reads the holder first; the index refuses
-- the second of two concurrent claims once the first commits).
CREATE UNIQUE INDEX bank_reference_live_uq ON bank_reference (tenant_id, bank_account_id, voucher_kind, reference_key)
  WHERE released_at IS NULL;
-- BankReferences.release and replace: a document's live claims.
CREATE INDEX bank_reference_document_idx ON bank_reference (tenant_id, document_type, document_id);
-- The bank account's foreign key (released claims included).
CREATE INDEX bank_reference_bank_account_idx ON bank_reference (tenant_id, bank_account_id);

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE bank_movement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier_payment NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sat_payment NO FORCE ROW LEVEL SECURITY;
ALTER TABLE receipt NO FORCE ROW LEVEL SECURITY;
ALTER TABLE cash_deposit NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
  candidates bigint;
  claimed    bigint;
BEGIN
  CREATE TEMPORARY TABLE bank_reference_backfill ON COMMIT DROP AS
  SELECT x.* FROM (
      SELECT p.tenant_id, p.bank_account_id, p.method AS voucher_kind, p.reference, 'SUPPLIER_PAYMENT' AS document_type, p.id,
             p.created_at, p.created_by
        FROM supplier_payment p
       WHERE p.method IN ('CHEQUE', 'ACH', 'ELECTRONICO') AND p.reference IS NOT NULL
         AND (p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') OR (p.status = 'ANULADO' AND p.method = 'CHEQUE'))
      UNION ALL
      SELECT s.tenant_id, s.bank_account_id, 'BANCASAT', s.reference, 'SAT_PAYMENT', s.id, s.created_at, s.created_by
        FROM sat_payment s
       WHERE s.reference IS NOT NULL AND s.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')
      UNION ALL
      SELECT m.tenant_id, m.bank_account_id,
             CASE m.kind WHEN 'NOTA_CREDITO_BANCARIA' THEN 'NOTA_CREDITO' WHEN 'NOTA_DEBITO_BANCARIA' THEN 'NOTA_DEBITO' ELSE m.kind END,
             m.bank_reference, 'BANK_MOVEMENT', m.id, m.created_at, m.created_by
        FROM bank_movement m
       WHERE m.status = 'REGISTRADO'
      UNION ALL
      SELECT m.tenant_id, m.destination_bank_account_id, 'TRANSFERENCIA', m.bank_reference, 'BANK_MOVEMENT', m.id, m.created_at,
             m.created_by
        FROM bank_movement m
       WHERE m.status = 'REGISTRADO' AND m.kind = 'TRANSFERENCIA'
      UNION ALL
      SELECT r.tenant_id, r.bank_account_id, r.form, r.reference, 'RECEIPT', r.id, r.created_at, r.created_by
        FROM receipt r
       WHERE r.form IN ('TRANSFERENCIA', 'DEPOSITO') AND r.status <> 'ANULADO'
      UNION ALL
      SELECT d.tenant_id, d.bank_account_id, 'DEPOSITO', d.slip_reference, 'CASH_DEPOSIT', d.id, d.created_at, d.created_by
        FROM cash_deposit d
       WHERE d.status <> 'ANULADO') x;

  SELECT count(*) INTO candidates FROM bank_reference_backfill;

  INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, created_at,
                              created_by)
  SELECT uuidv7(), b.tenant_id, b.bank_account_id, b.voucher_kind, bank_reference_key(b.voucher_kind, b.reference), b.document_type,
         b.id, b.created_at, b.created_by
    FROM bank_reference_backfill b
   ORDER BY b.tenant_id, b.created_at, b.id, b.bank_account_id
  ON CONFLICT (tenant_id, bank_account_id, voucher_kind, reference_key) WHERE released_at IS NULL DO NOTHING;
  GET DIAGNOSTICS claimed = ROW_COUNT;

  RAISE NOTICE 'bank_reference: % live references claimed, % left unclaimed as duplicates of an earlier document (BR-TRE-018)',
    claimed, candidates - claimed;
END
$$;

ALTER TABLE cash_deposit FORCE ROW LEVEL SECURITY;
ALTER TABLE receipt FORCE ROW LEVEL SECURITY;
ALTER TABLE sat_payment FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier_payment FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_movement FORCE ROW LEVEL SECURITY;

ALTER TABLE bank_reference ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_reference FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_reference_isolation ON bank_reference
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION bank_reference_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.released_at IS NOT NULL OR NEW.released_by IS NOT NULL THEN
      RAISE EXCEPTION 'bank_reference: a claim is inserted live (BR-TRE-018)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.released_at IS NOT NULL OR NEW.released_at IS NULL OR NEW.released_by IS NULL THEN
    RAISE EXCEPTION 'bank_reference: the only change is its release, once, with who and when (BR-TRE-018)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id, NEW.voucher_kind, NEW.reference_key, NEW.document_type, NEW.document_id,
      NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.voucher_kind, OLD.reference_key, OLD.document_type, OLD.document_id,
      OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_reference: a release changes only who and when' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_reference_guard_tg BEFORE INSERT OR UPDATE ON bank_reference
  FOR EACH ROW EXECUTE FUNCTION bank_reference_guard();
CREATE TRIGGER bank_reference_no_delete_tg BEFORE DELETE ON bank_reference
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_reference_no_truncate_tg BEFORE TRUNCATE ON bank_reference
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

GRANT EXECUTE ON FUNCTION bank_reference_key(text, text) TO bba_app;
GRANT SELECT ON bank_reference TO bba_app;
GRANT INSERT (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, created_at, created_by)
  ON bank_reference TO bba_app;
GRANT UPDATE (released_at, released_by) ON bank_reference TO bba_app;
