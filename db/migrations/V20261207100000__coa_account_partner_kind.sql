-- An account's partner kind (BR-COA-008, Draft; slice 12e, user 2026-12-07: c-68 a, a-56 b). Owning module: ledger (ledger.coa).
-- Implements: UC-COA-004 (the setting, `partnerKind`), UC-COA-002 and UC-COA-003 (shown), UC-JRN-001 (read at the posting of a
-- manual entry, BR-JRN-017).
--
-- `partner_kind` says "a line of a manual entry on this account names a partner of this kind": `CUSTOMER` or `SUPPLIER` (`EMPLOYEE`
-- comes with the employee record of slice 14b, which widens the check below). Null is no requirement. Like the other control settings
-- (BR-COA-004) it is set only on a posting account; it has its own check rather than a rewrite of `account_settings_ck`, so a later
-- widening of one does not have to restate the other (the whole-constraint hazard of plan §5c).
--
-- It binds only new manual entries (the ledger's line guard reads it at the insert of a manual entry's lines, migration
-- V20261207100200__jrn_entry_partner); it can change while the account has lines, so no trigger freezes it. Module postings (ADR-0016)
-- carry no partner and are never checked against it (D2). The application changes it through UC-COA-004 only, audited
-- (`account.update`), so `bba_app` gains UPDATE on this one column.
--
-- A nullable column with no default: no rewrite of `account`. The check is validated at once (every existing row is null).

ALTER TABLE account ADD COLUMN partner_kind text;

ALTER TABLE account ADD CONSTRAINT account_partner_kind_ck CHECK (
  partner_kind IS NULL OR (partner_kind IN ('CUSTOMER', 'SUPPLIER') AND role = 'POSTING')
);

GRANT UPDATE (partner_kind) ON account TO bba_app;
