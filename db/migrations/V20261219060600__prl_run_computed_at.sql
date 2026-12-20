-- Slice HR-1 review stopgap of T-PRL-HR (V338 parity build, 2026-12-20): the instant a run's lines were last computed.
-- Owning module: payroll. Implements: BR-PRL-071, BR-PRL-030 (a run computed before a personnel movement changed is refused at its
-- submission and approval: `PRL_RUN_MOVEMENTS_CHANGED`, UC-PRL-021 E7, UC-PRL-022 E11). The check compares each movement's `updated_at`
-- (`payroll_personnel_movement`, set from the clock by every change) with this column; the run's own `updated_at` cannot serve, because the
-- submission, the review and the approval move it too. The stopgap is retired by HR-2's "Control de personal" gate; the column stays.
-- Starting text: `payroll_run` is V20261212040000's with the columns the later migrations added; no guard is restated: `payroll_run_guard`
-- freezes only the columns it names, and the application sets this one at the preparation (UC-PRL-017) and at each recomputation
-- (UC-PRL-020) from its clock, the one writer.
-- The column is nullable and has no backfill (an update of a run would need the guard's version step): a run prepared before this
-- migration reads as computed at its `created_at` (the application's `COALESCE`), so one left in `BORRADOR` is recomputed once if a
-- movement of its fortnight changed since. No index: the movements are found by their own index (`payroll_movement_period_idx`).

ALTER TABLE payroll_run ADD COLUMN computed_at timestamptz;

GRANT INSERT (computed_at) ON payroll_run TO bba_app;
GRANT UPDATE (computed_at) ON payroll_run TO bba_app;
