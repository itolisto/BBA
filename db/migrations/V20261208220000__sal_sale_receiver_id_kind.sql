-- T-AR stage 2 (2026-12-08): the kind of the DTE receiver's identification on a sale, copied from its customer at issue.
-- UC-SAL-003 (the receiver), UC-SAL-005 (the sales book's column); BR-CLI-002 as revised by T-AR stage 1 (a PERSONA customer may be
-- identified by a CUI of 13 digits, provisional for the accountant, N-22), BR-TAX-004 (CF only below the limit).
--
-- receiver_id_kind: 'NIT', 'CUI', or 'CF' for the consumer final, frozen with the rest of the receiver (sale_guard compares the
-- whole row, so the new column is frozen with no change to it). sale_receiver_nit_ck is restated whole: a NIT as before, a CUI of
-- 13 digits (a leading 0 allowed, as the customer's own check; the accountant confirms it, N-22), and 'CF' only with the kind CF.
--
-- The backfill: every sale before this migration names a NIT or CF (a customer could not carry a CUI until
-- V20261208210100__cli_customer_segment, applied with no sale on a CUI in between, since that sale's receiver check refused a CUI
-- starting with 0 and a CUI starting otherwise reads as a NIT, which stays its kind here; the two migrations reach main together,
-- T-AR stage 1 with this one, so no database holds a sale to a CUI customer before this runs). The column is added with the constant
-- default NIT (no rewrite), the consumer final's sales are set to CF, and the default dropped, so the application names the kind.
-- The one UPDATE reaches every tenant: FORCE row level security is lifted on sale for it and restored, and the triggers that would
-- refuse or re-check the change are disabled by name for that statement and enabled again (db/CLAUDE.md, "Tenancy"):
-- sale_guard_tg (the receiver is frozen) and sale_check_tg (deferred; at commit it would re-read the sale's lines, entry, stock
-- and outbox with no tenant bound). sale_balance_tg and sale_cash_session_lock_tg fire only on UPDATE OF status; the others on
-- sale fire on INSERT only.
--
-- No index: the sales book and the sale list read the column with the rows they already select.

ALTER TABLE sale ADD COLUMN receiver_id_kind text NOT NULL DEFAULT 'NIT';

ALTER TABLE sale NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sale DISABLE TRIGGER sale_guard_tg;
ALTER TABLE sale DISABLE TRIGGER sale_check_tg;
UPDATE sale SET receiver_id_kind = 'CF' WHERE receiver_nit = 'CF';
ALTER TABLE sale ENABLE TRIGGER sale_check_tg;
ALTER TABLE sale ENABLE TRIGGER sale_guard_tg;
ALTER TABLE sale FORCE ROW LEVEL SECURITY;

ALTER TABLE sale ALTER COLUMN receiver_id_kind DROP DEFAULT;

ALTER TABLE sale DROP CONSTRAINT sale_receiver_nit_ck;
ALTER TABLE sale ADD CONSTRAINT sale_receiver_nit_ck CHECK (
  (receiver_id_kind = 'NIT' AND receiver_nit ~ '^[1-9][0-9]{0,11}[0-9K]$')
  OR (receiver_id_kind = 'CUI' AND receiver_nit ~ '^[0-9]{13}$')
  OR (receiver_id_kind = 'CF' AND receiver_nit = 'CF')
);

GRANT INSERT (receiver_id_kind) ON sale TO bba_app;
