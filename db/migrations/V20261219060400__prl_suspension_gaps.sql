-- Slice HR-1 stage 2 of T-PRL-HR (V338 parity build): the one grant the staff document still lacked, and nothing else.
--
-- UC-PRL-056 (BR-PRL-047, BR-PRL-073): an `AUSENCIA_SIN_GOCE` document may carry the backed salary adjustment ("Ajuste salarial
-- respaldado", cents, 0 to the salary in force; the application bounds it by the salary, the column's check by the kind and by
-- 100 000 000). HR-3's migration (`V20261219046100`) added the column and the UPDATE grant for a returned document's correction
-- (UC-PRL-123) and left the INSERT grant to this slice, so the recording (UC-PRL-056) can set it.
--
-- Nothing else is missing: `payroll_staff_document_guard` already refuses an INSERT of kind SUSPENSION (HR-3), so the database refuses
-- it as the application does, and the rows that already hold that kind stay valid, readable and decidable; the movement table
-- (`V20261219060300`) already has the suspension's columns, checks, proof columns, guard arm and INSERT/UPDATE grants.

GRANT INSERT (salary_adjustment) ON payroll_staff_document TO bba_app;
