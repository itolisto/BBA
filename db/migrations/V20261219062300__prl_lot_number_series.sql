-- NUM stage 2 (the user, V338 wave end, 2026-12-21: every number series takes BR-NUM-002's TIPO-YYYY-NNNNNN; closes conflict #44;
-- BR-NUM-002, BR-PRL-051; UC-PRL-050, UC-PRL-022, UC-PRL-074, UC-PRL-094): a payroll payment lot is numbered `LOT-YYYY-NNNNNN` from the
-- `LOT` counter (the year of the run's period end, as NOM's), not `LOT-YYYY-MM-<Q1|Q2|MES>[-Cnn]` derived from its cut.
--
-- Only the check on `payroll_lot.number` changes. `number_sequence`'s type check (`^[A-Z]{2,4}$`) already admits LOT, no function, trigger or
-- grant moves, and the unique index on (tenant_id, number) stays. The `-Cnn` of the old text is gone: a complementary lot of a run is
-- told by its `sequence` (the lot's own field), the month and the cut by the period (the lot's response carries them).
--
-- No row is renumbered: no release carries these tables (V20261219050000 is this wave's), and the e2e and demo stacks are built fresh. The
-- new CHECK is validated against the rows there are, so a database still holding an old-format lot fails the migration loudly, which is
-- wanted: it must be rebuilt, not patched.
ALTER TABLE payroll_lot DROP CONSTRAINT payroll_lot_number_ck;
ALTER TABLE payroll_lot ADD CONSTRAINT payroll_lot_number_ck CHECK (number ~ '^LOT-[0-9]{4}-[0-9]{6,7}$');
