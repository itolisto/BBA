-- An employee's advance takes the series AEM (UX audit, decisions UX-17 and UX-55; 2026-12-21). Owning module: purchasing.
-- Implements: UC-PAY-047, UC-PAY-071 (the number), UC-NUM-001 (the catalogue gains AEM); BR-NUM-004 (Confirmed), BR-NUM-002 (widened),
-- BR-PAY-045.
--
-- advance_number_ck (live text: V20261211160200) restated: an advance of an employee (kinds EMPLEADO and SUELDO) is numbered
-- AEM-YYYY-NNNNNN from the counter of type AEM; ANT-YYYY-NNNNNN stays the supplier's and the import's, and stays valid for an
-- employee's advance numbered before this rule (BR-NUM-004: a number already given is not changed). A supplier's or an import's
-- advance can never carry AEM. number_sequence's type check (^[A-Z]{2,4}$) already admits AEM, so the counter table is untouched.

ALTER TABLE advance
  DROP CONSTRAINT advance_number_ck,
  ADD CONSTRAINT advance_number_ck CHECK (
    number ~ '^ANT-[0-9]{4}-[0-9]{6,}$'
    OR (kind IN ('EMPLEADO', 'SUELDO') AND number ~ '^AEM-[0-9]{4}-[0-9]{6,}$'));
