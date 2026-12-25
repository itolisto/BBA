\ir 000_guard.sql

-- The profiles every tenant starts with and the permissions each one grants: backend/PERMISSIONS.md,
-- "Seeded profiles": the eight confirmed profiles and, since increment 7a (user decision 2026-11-24), the three sales
-- profiles VENTAS_AUX, VENTAS_REV and COM_GER. Idempotent.
--
-- ADMIN lists every code of the registry one by one; there is no wildcard (PERMISSIONS.md, "Not ported").
-- Not seeded, because PERMISSIONS.md keeps them with ADMIN: account.update and account.create for CONTADOR. The chart of accounts opens for ADMIN (read, edit and
-- create sub-accounts, the last decided 2026-11-20) and for AUDITOR,
-- CONTADOR, FIN_GER and COMPRAS_AUX (read only, user decisions 2026-11-16, 2026-11-18 and 2026-11-21). The period and journal codes of the
-- first ledger slice follow PERMISSIONS.md as confirmed on 2026-11-18. The dimension codes (user decision 2026-11-20):
-- dimension.read for ADMIN, CONTADOR, FIN_GER and AUDITOR, the write codes for ADMIN only. The inventory and bank-account codes
-- (user decision 2026-11-21, increment 5), the bank-movement codes (2026-11-22, increment 6a) and the purchase-order codes
-- (2026-11-23, increment 6b: read also for CONTADOR, FIN_GER and AUDITOR; approve_unlimited for ADMIN; cancel for ADMIN,
-- COMPRAS_REV and LOG_GER) follow PERMISSIONS.md. The supplier-invoice and payables codes (2026-11-23, increment 6c-1):
-- supplier_invoice.read also for TESORERIA, FIN_GER and AUDITOR; supplier_invoice.void for ADMIN and FIN_GER; payment.read also
-- for CONTADOR. The supplier-payment codes (2026-11-23, increment 6c-2): payment.void for ADMIN and FIN_GER.
-- The customer codes (2026-11-24, increment 7a): customer.read also for CONTADOR, TESORERIA and AUDITOR; the sales profiles
-- as in the prototype, with account.read and dimension.read for VENTAS_AUX (user decision 2026-11-24). The sale codes (2026-11-24
-- with the 7b proposal, increment 7b-1): sale.create also for CONTADOR; sale.void for ADMIN and FIN_GER; sale.read also for
-- CONTADOR, TESORERIA, FIN_GER and AUDITOR; and (user decision 2026-11-25) product.read and stock.read for VENTAS_AUX, the issue
-- page's pickers. VENTAS_AUX and CONTADOR hold no bank.read, so their cash sales go to the cash account only (UC-SAL-003 E17).
-- The receipt codes (user decision 2026-11-25 with the 7b-2 list, increment 7b-2): receipt.read for ADMIN, TESORERIA,
-- CONTADOR, FIN_GER and AUDITOR; receipt.create for ADMIN, TESORERIA and CONTADOR (CONTADOR in cash only, no bank.read,
-- UC-SAL-009 E4); receipt.void for ADMIN and FIN_GER. The sales profiles get none.
-- The cash-session codes (user decision 2026-11-26 with the 7d list, increment 7d): cash.read for ADMIN, TESORERIA, CONTADOR,
-- FIN_GER and AUDITOR; cash.operate for ADMIN, CAJERO, VENTAS_AUX, CONTADOR and TESORERIA; and the new profile CAJERO
-- (cash.operate, sale.create, sale.read, customer.read, product.read, stock.read, account.lookup, dimension.lookup, receipt.create,
-- receipt.read), PERMISSIONS.md, "Seeded profiles"; the lookup codes replaced account.read and dimension.read on 2026-12-21 (below).
-- The fix round of 7d (2026-11-26): cash.configure, the company's cash-difference limit (UC-POS-009), for ADMIN only.
-- The price code (slice 12d, c-64 a, the user's approved list of 2026-12-07, stage 1): sale_price.update for ADMIN and FIN_GER.
-- The co-signature codes (slice 12d stage 3, decision 2): price_override.approve for ADMIN, FIN_GER and COM_GER (until slice 15);
-- price_override.read for ADMIN, FIN_GER, AUDITOR and COM_GER.
-- The store supervisor (slice 15b, D8, user 2026-12-10): the new profile SUPERVISOR_TIENDA (cash.read, cash.operate,
-- price_override.approve, price_override.read, sale.read, receipt.read, customer.read, product.read, stock.read, account.lookup,
-- dimension.lookup), supervisors company-wide; COM_GER loses price_override.approve (it keeps price_override.read). A database seeded
-- before keeps COM_GER's grant (seeds only add): recreate it (README.md).
-- The till's void (the user, 2026-12-24, V344:R-74a): sale.void_till for SUPERVISOR_TIENDA, and for ADMIN,
-- which holds every code so that it can grant it (it already voids any sale with sale.void) (PERMISSIONS.md).
-- The catalogue codes (user decision 2026-12-01, slice 12a stage 1): item_class.create and item_class.update for ADMIN and LOG_GER;
-- item_account.update, which names the accounts steering the postings, for ADMIN only (as the system accounts, 2026-11-20).
-- The returned-cheque code (the user's approved 10a-2 list, 2026-11-27, built with stage 2): receipt.return for ADMIN, TESORERIA and
-- FIN_GER (UC-SAL-011); its void is receipt.void (UC-SAL-012).
-- The cheque's confirmation (V344:Q3f, 2026-12-24; V344 T-REF part 5a; provisional): receipt.confirm_cheque for ADMIN and
-- TESORERIA (UC-SAL-068, UC-SAL-069), who also hold bank.read.
-- The refunds to customers (V344:Q3 to Q3h; V344 T-REF part 5b): customer_refund.read for ADMIN, TESORERIA, CONTADOR, FIN_GER and
-- AUDITOR; .prepare for ADMIN and TESORERIA (who hold bank.read); .approve for ADMIN and FIN_GER; .void for ADMIN, FIN_GER and CONTADOR.
-- The received-DTE codes (the user's approved 10b list, 2026-11-27, built with stage 1): dte_import.read for ADMIN, CONTADOR and
-- AUDITOR; dte_import.create for ADMIN and CONTADOR (UC-INT-001..006). The prototype's sat.* codes stay as they were.
-- The company profile's code (the user's approved 23a list, 2026-12-07, built with stage 1): company.update for ADMIN only.
-- The audit export (the same list, stage 3): audit.export for ADMIN only until a company builds its own profiles (23b).
-- The approval plans (the same list, stage 4): approval_plan.read for ADMIN and AUDITOR.
-- The suppliers after V231 (the user's answers of 2026-12-08, slice T-SUP stage 3): dte_import.read also for TESORERIA (UC-INT-008,
-- the supplier's tab "DTE SAT recibidos", and slice 14b's picker; without purchase_order.read its rows show no orders).
-- The fixed-asset codes (the user's approved 19 list, decision 8, 2026-12-07; slice 19a): fixed_asset.read for ADMIN, CONTADOR,
-- FIN_GER, LOG_GER and AUDITOR; fixed_asset.update and fixed_asset.import for ADMIN and CONTADOR (UC-AST-001..003, 005, 006, 010);
-- since stage 4 depreciation.post for ADMIN and CONTADOR, depreciation.void for ADMIN and FIN_GER (UC-AST-007, UC-AST-009);
-- since slice 19b fixed_asset.move for ADMIN, CONTADOR and FIN_GER (the 19b list, decision 1; UC-AST-011, 013, 014).
-- The ISR codes (slice 14a, the list approved 2026-12-07): isr_withholding.update (the SAT certificate, UC-PAY-017) for ADMIN and CONTADOR; payment_reference.update (UC-PAY-024, BR-PAY-029) for ADMIN, CONTADOR and TESORERIA.
-- The opening-load codes (the user's approved 12f list, 2026-12-07; slice 12f): stock_opening.create and stock_opening.void for
-- ADMIN and LOG_GER, and account.read for LOG_GER (decision 3, the counter account's picker; UC-INV-021, UC-INV-022).
-- The item import's code (the approved T-INV list, 2026-12-08; slice 12g): product.import for ADMIN and LOG_GER (UC-INV-035, 036).
-- The stock adjustment codes (the approved T-INV list, decision 1 of 2026-12-08; slice 17-adj): stock_adjustment.read for ADMIN,
-- LOG_GER, COMPRAS_AUX, COMPRAS_REV, CAJERO, CONTADOR, FIN_GER and AUDITOR; .create for the same but AUDITOR; .approve for ADMIN,
-- LOG_GER, FIN_GER and COMPRAS_REV (without stock_cost.read; UC-INV-030..034).
-- The budget codes (the user's approved 18c list, 2026-12-08; slice 18c): budget.read for ADMIN, CONTADOR, FIN_GER and AUDITOR;
-- budget.prepare for ADMIN and CONTADOR; budget.approve for ADMIN and FIN_GER (UC-REP-010..015, BR-REP-016); budget.configure for
-- ADMIN and FIN_GER (V270 T-BUD B1, UC-REP-030); budget_segment.prepare for ADMIN, CONTADOR and LOG_GER and budget.read for LOG_GER
-- (V270 T-BUD B2, UC-REP-031..039); budget_availability.read for ADMIN, COMPRAS_AUX, CONTADOR and TESORERIA and
-- budget_reservation.create for ADMIN and CONTADOR (V270 T-BUD B3, UC-REP-040..043; both of the second hold budget.read).
-- The cash-flow map code (the user's approved 18e list, 2026-12-08; slice 18e): cash_flow_map.update for ADMIN, CONTADOR and FIN_GER
-- (UC-TRE-028..031, BR-TRE-017).
-- The employee record's codes (slice 14b stage 4, the 14-rest list, taken under the user's standing decision of 2026-12-11):
-- employee.read for ADMIN, CONTADOR, FIN_GER, TESORERIA and AUDITOR; employee.create and employee.update for ADMIN and CONTADOR;
-- employee.verify and employee.block for ADMIN and FIN_GER (UC-SUP-010..015, BR-SUP-023).
-- The non-FEL document (slice 14b stage 2, the 14-rest list's decision 3): supplier_invoice.post also for TESORERIA, for
-- "Registrar factura y pagar" (UC-PAY-003 A6) and a support's upload and review (UC-PAY-035..037).
-- The pickers' lookups (user decision 2026-12-21, register GEN-8, BR-AUTH-017, UC-COA-010, UC-DIM-005): account.lookup and
-- dimension.lookup for CAJERO and SUPERVISOR_TIENDA, in place of the account.read and dimension.read they held only so their forms'
-- pickers loaded (they no longer open the chart of accounts or the dimension screen), and for ADMIN, who holds every code. Every other
-- profile that holds the read code needs no lookup code: the lookups accept either. A database seeded before keeps the old
-- grants (seeds only add): recreate it (README.md).
-- The profile names are working names for the demo; the prototype shows only the codes.
--
-- When PERMISSIONS.md changes, change this file with it. A code no backend module declares yet is stored
-- and simply has no effect (UC-AUTH-004, A2).

BEGIN;

CREATE TEMP TABLE seed_profile (code text PRIMARY KEY, name text NOT NULL) ON COMMIT DROP;
INSERT INTO seed_profile (code, name) VALUES
  ('ADMIN', 'Administrador'),
  ('COMPRAS_AUX', 'Auxiliar de compras'),
  ('COMPRAS_REV', 'Revisor de compras'),
  ('LOG_GER', 'Gerente de logística'),
  ('CONTADOR', 'Contador'),
  ('TESORERIA', 'Tesorería'),
  ('FIN_GER', 'Gerente financiero'),
  ('AUDITOR', 'Auditor'),
  ('VENTAS_AUX', 'Auxiliar de ventas'),
  ('VENTAS_REV', 'Revisor de ventas'),
  ('COM_GER', 'Gerente comercial'),
  ('CAJERO', 'Cajero'),
  ('SUPERVISOR_TIENDA', 'Supervisor de tienda');

CREATE TEMP TABLE seed_profile_permission (profile_code text NOT NULL, permission text NOT NULL) ON COMMIT DROP;
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  -- ADMIN
  ('ADMIN', 'customer_note.approve'),
  ('ADMIN', 'customer_note.create'),
  ('ADMIN', 'numbering.read'),
  ('ADMIN', 'account.create'),
  ('ADMIN', 'account.lookup'),
  ('ADMIN', 'account.read'),
  ('ADMIN', 'account.update'),
  ('ADMIN', 'approval_plan.read'),
  ('ADMIN', 'audit.export'),
  ('ADMIN', 'audit.read'),
  ('ADMIN', 'bank.approve'),
  ('ADMIN', 'bank.read'),
  ('ADMIN', 'bank.reconcile'),
  ('ADMIN', 'bank_account.create'),
  ('ADMIN', 'bank_account.update'),
  ('ADMIN', 'bank_movement.create'),
  ('ADMIN', 'bank_movement.void'),
  ('ADMIN', 'cash.configure'),
  ('ADMIN', 'cash.operate'),
  ('ADMIN', 'cash.read'),
  ('ADMIN', 'company.export'),
  ('ADMIN', 'company.update'),
  ('ADMIN', 'customer.approve'),
  ('ADMIN', 'customer.block'),
  ('ADMIN', 'customer.create'),
  ('ADMIN', 'customer.read'),
  ('ADMIN', 'customer.review'),
  ('ADMIN', 'customer.update'),
  ('ADMIN', 'dimension.create'),
  ('ADMIN', 'dimension.delete'),
  ('ADMIN', 'dimension.lookup'),
  ('ADMIN', 'dimension.read'),
  ('ADMIN', 'dimension.update'),
  ('ADMIN', 'isr_withholding.update'),
  ('ADMIN', 'item_account.update'),
  ('ADMIN', 'item_class.create'),
  ('ADMIN', 'item_class.update'),
  ('ADMIN', 'journal.approve'),
  ('ADMIN', 'journal.create'),
  ('ADMIN', 'journal.post'),
  ('ADMIN', 'journal.read'),
  ('ADMIN', 'journal.review'),
  ('ADMIN', 'journal.void'),
  ('ADMIN', 'payment.approve'),
  ('ADMIN', 'payment.prepare'),
  ('ADMIN', 'payment.read'),
  ('ADMIN', 'employee.block'),
  ('ADMIN', 'employee.create'),
  ('ADMIN', 'employee.read'),
  ('ADMIN', 'employee.update'),
  ('ADMIN', 'employee.verify'),
  ('ADMIN', 'payment.void'),
  ('ADMIN', 'payment_reference.update'),
  ('ADMIN', 'product.create'),
  ('ADMIN', 'product.read'),
  ('ADMIN', 'product.update'),
  ('ADMIN', 'sale_price.update'),
  ('ADMIN', 'price_override.approve'),
  ('ADMIN', 'price_override.read'),
  ('ADMIN', 'stock.read'),
  ('ADMIN', 'stock_cost.read'),
  ('ADMIN', 'stock_transfer.approve'),
  ('ADMIN', 'stock_transfer.create'),
  ('ADMIN', 'stock_transfer.read'),
  ('ADMIN', 'period.close'),
  ('ADMIN', 'period.open'),
  ('ADMIN', 'period.read'),
  ('ADMIN', 'period.reopen'),
  ('ADMIN', 'year_close.post'),
  ('ADMIN', 'purchase_order.approve'),
  ('ADMIN', 'purchase_order.approve_unlimited'),
  ('ADMIN', 'purchase_order.cancel'),
  ('ADMIN', 'purchase_order.create'),
  ('ADMIN', 'purchase_order.read'),
  ('ADMIN', 'purchase_order.review'),
  ('ADMIN', 'customer_refund.approve'),
  ('ADMIN', 'customer_refund.prepare'),
  ('ADMIN', 'customer_refund.read'),
  ('ADMIN', 'customer_refund.void'),
  ('ADMIN', 'receipt.confirm_cheque'),
  ('ADMIN', 'receipt.create'),
  ('ADMIN', 'receipt.read'),
  ('ADMIN', 'receipt.return'),
  ('ADMIN', 'receipt.void'),
  ('ADMIN', 'report.read'),
  ('ADMIN', 'sale.approve'),
  ('ADMIN', 'sale.create'),
  ('ADMIN', 'sale.read'),
  ('ADMIN', 'sale.review'),
  ('ADMIN', 'sale.void'),
  ('ADMIN', 'sale.void_till'),
  ('ADMIN', 'sale_note.authorize'),
  ('ADMIN', 'sale_note.create'),
  ('ADMIN', 'dte_import.create'),
  ('ADMIN', 'dte_import.read'),
  ('ADMIN', 'sat.approve'),
  ('ADMIN', 'sat.import'),
  ('ADMIN', 'sat.post'),
  ('ADMIN', 'sat.read'),
  ('ADMIN', 'sat.review'),
  ('ADMIN', 'supplier.approve'),
  ('ADMIN', 'supplier.block'),
  ('ADMIN', 'supplier.create'),
  ('ADMIN', 'supplier.read'),
  ('ADMIN', 'supplier.review'),
  ('ADMIN', 'supplier.update'),
  ('ADMIN', 'supplier_invoice.approve'),
  ('ADMIN', 'supplier_invoice.post'),
  ('ADMIN', 'supplier_invoice.read'),
  ('ADMIN', 'supplier_invoice.review'),
  ('ADMIN', 'supplier_invoice.void'),
  -- Users and profiles (UC-AUTH-005..009, UC-AUTH-014), ADMIN only (user decision 2026-11-20).
  ('ADMIN', 'profile.read'),
  ('ADMIN', 'profile.update'),
  ('ADMIN', 'user.create'),
  ('ADMIN', 'user.read'),
  ('ADMIN', 'user.update'),
  -- COMPRAS_AUX
  ('COMPRAS_AUX', 'account.read'),
  ('COMPRAS_AUX', 'product.read'),
  ('COMPRAS_AUX', 'stock.read'),
  ('COMPRAS_AUX', 'stock_transfer.create'),
  ('COMPRAS_AUX', 'stock_transfer.read'),
  ('COMPRAS_AUX', 'purchase_order.create'),
  ('COMPRAS_AUX', 'purchase_order.read'),
  ('COMPRAS_AUX', 'sat.import'),
  ('COMPRAS_AUX', 'sat.read'),
  ('COMPRAS_AUX', 'supplier.create'),
  ('COMPRAS_AUX', 'supplier.read'),
  ('COMPRAS_AUX', 'supplier.update'),
  ('COMPRAS_AUX', 'supplier_invoice.read'),
  -- COMPRAS_REV
  ('COMPRAS_REV', 'product.read'),
  ('COMPRAS_REV', 'stock.read'),
  ('COMPRAS_REV', 'purchase_order.cancel'),
  ('COMPRAS_REV', 'purchase_order.read'),
  ('COMPRAS_REV', 'purchase_order.review'),
  ('COMPRAS_REV', 'sat.import'),
  ('COMPRAS_REV', 'sat.read'),
  ('COMPRAS_REV', 'sat.review'),
  ('COMPRAS_REV', 'supplier.read'),
  ('COMPRAS_REV', 'supplier.review'),
  ('COMPRAS_REV', 'supplier_invoice.read'),
  ('COMPRAS_REV', 'supplier_invoice.review'),
  -- LOG_GER
  ('LOG_GER', 'item_class.create'),
  ('LOG_GER', 'item_class.update'),
  ('LOG_GER', 'product.create'),
  ('LOG_GER', 'product.read'),
  ('LOG_GER', 'product.update'),
  ('LOG_GER', 'stock.read'),
  ('LOG_GER', 'stock_cost.read'),
  ('LOG_GER', 'stock_transfer.approve'),
  ('LOG_GER', 'stock_transfer.create'),
  ('LOG_GER', 'stock_transfer.read'),
  ('LOG_GER', 'purchase_order.approve'),
  ('LOG_GER', 'purchase_order.cancel'),
  ('LOG_GER', 'purchase_order.read'),
  ('LOG_GER', 'supplier.approve'),
  ('LOG_GER', 'supplier.block'),
  ('LOG_GER', 'supplier.read'),
  ('LOG_GER', 'supplier_invoice.approve'),
  ('LOG_GER', 'supplier_invoice.read'),
  -- CONTADOR
  ('CONTADOR', 'cash.operate'),
  ('CONTADOR', 'cash.read'),
  ('CONTADOR', 'customer_note.approve'),
  ('CONTADOR', 'customer_note.create'),
  ('CONTADOR', 'product.read'),
  ('CONTADOR', 'stock.read'),
  ('CONTADOR', 'stock_cost.read'),
  ('CONTADOR', 'stock_transfer.read'),
  ('CONTADOR', 'numbering.read'),
  ('CONTADOR', 'isr_withholding.update'),
  ('CONTADOR', 'payment_reference.update'),
  ('CONTADOR', 'payment.read'),
  ('CONTADOR', 'employee.read'),
  ('CONTADOR', 'employee.create'),
  ('CONTADOR', 'employee.update'),
  ('CONTADOR', 'dimension.read'),
  ('CONTADOR', 'account.read'),
  ('CONTADOR', 'customer.read'),
  ('CONTADOR', 'dte_import.create'),
  ('CONTADOR', 'dte_import.read'),
  ('CONTADOR', 'journal.create'),
  ('CONTADOR', 'journal.post'),
  ('CONTADOR', 'journal.read'),
  ('CONTADOR', 'period.read'),
  ('CONTADOR', 'year_close.post'),
  ('CONTADOR', 'purchase_order.read'),
  ('CONTADOR', 'customer_refund.read'),
  ('CONTADOR', 'customer_refund.void'),
  ('CONTADOR', 'receipt.create'),
  ('CONTADOR', 'receipt.read'),
  ('CONTADOR', 'report.read'),
  ('CONTADOR', 'sale.create'),
  ('CONTADOR', 'sale.read'),
  ('CONTADOR', 'sale_note.create'),
  ('CONTADOR', 'sat.import'),
  ('CONTADOR', 'sat.post'),
  ('CONTADOR', 'sat.read'),
  ('CONTADOR', 'sat.review'),
  ('CONTADOR', 'supplier.read'),
  ('CONTADOR', 'supplier_invoice.post'),
  ('CONTADOR', 'supplier_invoice.read'),
  -- TESORERIA
  ('TESORERIA', 'cash.operate'),
  ('TESORERIA', 'cash.read'),
  ('TESORERIA', 'customer_note.create'),
  ('TESORERIA', 'dte_import.read'),
  ('TESORERIA', 'account.read'),
  ('TESORERIA', 'bank.read'),
  ('TESORERIA', 'customer.read'),
  ('TESORERIA', 'bank_movement.create'),
  ('TESORERIA', 'dimension.read'),
  ('TESORERIA', 'bank.reconcile'),
  ('TESORERIA', 'payment.prepare'),
  ('TESORERIA', 'payment.read'),
  ('TESORERIA', 'employee.read'),
  ('TESORERIA', 'payment_reference.update'),
  ('TESORERIA', 'customer_refund.prepare'),
  ('TESORERIA', 'customer_refund.read'),
  ('TESORERIA', 'receipt.confirm_cheque'),
  ('TESORERIA', 'receipt.create'),
  ('TESORERIA', 'receipt.read'),
  ('TESORERIA', 'receipt.return'),
  ('TESORERIA', 'report.read'),
  ('TESORERIA', 'sale.read'),
  ('TESORERIA', 'supplier.read'),
  ('TESORERIA', 'supplier_invoice.post'),
  ('TESORERIA', 'supplier_invoice.read'),
  -- FIN_GER
  ('FIN_GER', 'cash.read'),
  ('FIN_GER', 'customer_note.approve'),
  ('FIN_GER', 'product.read'),
  ('FIN_GER', 'stock.read'),
  ('FIN_GER', 'stock_cost.read'),
  ('FIN_GER', 'sale_price.update'),
  ('FIN_GER', 'price_override.approve'),
  ('FIN_GER', 'price_override.read'),
  ('FIN_GER', 'stock_transfer.read'),
  ('FIN_GER', 'bank_account.create'),
  ('FIN_GER', 'bank_account.update'),
  ('FIN_GER', 'bank_movement.create'),
  ('FIN_GER', 'bank_movement.void'),
  ('FIN_GER', 'numbering.read'),
  ('FIN_GER', 'dimension.read'),
  ('FIN_GER', 'account.read'),
  ('FIN_GER', 'bank.approve'),
  ('FIN_GER', 'bank.read'),
  ('FIN_GER', 'journal.approve'),
  ('FIN_GER', 'journal.read'),
  ('FIN_GER', 'journal.review'),
  ('FIN_GER', 'journal.void'),
  ('FIN_GER', 'payment.approve'),
  ('FIN_GER', 'payment.read'),
  ('FIN_GER', 'employee.read'),
  ('FIN_GER', 'employee.verify'),
  ('FIN_GER', 'employee.block'),
  ('FIN_GER', 'payment.void'),
  ('FIN_GER', 'period.close'),
  ('FIN_GER', 'period.open'),
  ('FIN_GER', 'period.read'),
  ('FIN_GER', 'period.reopen'),
  ('FIN_GER', 'year_close.post'),
  ('FIN_GER', 'purchase_order.read'),
  ('FIN_GER', 'customer_refund.approve'),
  ('FIN_GER', 'customer_refund.read'),
  ('FIN_GER', 'customer_refund.void'),
  ('FIN_GER', 'receipt.read'),
  ('FIN_GER', 'receipt.return'),
  ('FIN_GER', 'receipt.void'),
  ('FIN_GER', 'report.read'),
  ('FIN_GER', 'sale.read'),
  ('FIN_GER', 'sale.void'),
  ('FIN_GER', 'sale_note.authorize'),
  ('FIN_GER', 'sat.approve'),
  ('FIN_GER', 'sat.read'),
  ('FIN_GER', 'supplier_invoice.read'),
  ('FIN_GER', 'supplier_invoice.void'),
  -- AUDITOR
  ('AUDITOR', 'cash.read'),
  ('AUDITOR', 'product.read'),
  ('AUDITOR', 'stock.read'),
  ('AUDITOR', 'stock_cost.read'),
  ('AUDITOR', 'stock_transfer.read'),
  ('AUDITOR', 'numbering.read'),
  ('AUDITOR', 'dimension.read'),
  ('AUDITOR', 'account.read'),
  ('AUDITOR', 'approval_plan.read'),
  ('AUDITOR', 'audit.read'),
  ('AUDITOR', 'price_override.read'),
  ('AUDITOR', 'bank.read'),
  ('AUDITOR', 'customer.read'),
  ('AUDITOR', 'dte_import.read'),
  ('AUDITOR', 'journal.read'),
  ('AUDITOR', 'payment.read'),
  ('AUDITOR', 'employee.read'),
  ('AUDITOR', 'period.read'),
  ('AUDITOR', 'purchase_order.read'),
  ('AUDITOR', 'customer_refund.read'),
  ('AUDITOR', 'receipt.read'),
  ('AUDITOR', 'report.read'),
  ('AUDITOR', 'sale.read'),
  ('AUDITOR', 'sat.read'),
  ('AUDITOR', 'supplier.read'),
  ('AUDITOR', 'supplier_invoice.read'),
  -- VENTAS_AUX
  ('VENTAS_AUX', 'account.read'),
  ('VENTAS_AUX', 'cash.operate'),
  ('VENTAS_AUX', 'customer.create'),
  ('VENTAS_AUX', 'customer.read'),
  ('VENTAS_AUX', 'customer.update'),
  ('VENTAS_AUX', 'dimension.read'),
  ('VENTAS_AUX', 'product.read'),
  ('VENTAS_AUX', 'sale.create'),
  ('VENTAS_AUX', 'sale.read'),
  ('VENTAS_AUX', 'sale_note.create'),
  ('VENTAS_AUX', 'stock.read'),
  -- VENTAS_REV
  ('VENTAS_REV', 'customer.read'),
  ('VENTAS_REV', 'customer.review'),
  ('VENTAS_REV', 'sale.read'),
  ('VENTAS_REV', 'sale.review'),
  -- COM_GER
  ('COM_GER', 'customer.approve'),
  ('COM_GER', 'customer.block'),
  ('COM_GER', 'customer.read'),
  ('COM_GER', 'price_override.read'),
  ('COM_GER', 'sale.approve'),
  ('COM_GER', 'sale.read'),
  -- CAJERO (7d)
  ('CAJERO', 'account.lookup'),
  ('CAJERO', 'cash.operate'),
  ('CAJERO', 'customer.read'),
  ('CAJERO', 'dimension.lookup'),
  ('CAJERO', 'product.read'),
  ('CAJERO', 'receipt.create'),
  ('CAJERO', 'receipt.read'),
  ('CAJERO', 'sale.create'),
  ('CAJERO', 'sale.read'),
  ('CAJERO', 'sale_note.create'),
  ('CAJERO', 'stock.read'),
  -- SUPERVISOR_TIENDA (slice 15b, D8, user 2026-12-10)
  ('SUPERVISOR_TIENDA', 'account.lookup'),
  ('SUPERVISOR_TIENDA', 'cash.operate'),
  ('SUPERVISOR_TIENDA', 'cash.read'),
  ('SUPERVISOR_TIENDA', 'customer.read'),
  ('SUPERVISOR_TIENDA', 'dimension.lookup'),
  ('SUPERVISOR_TIENDA', 'price_override.approve'),
  ('SUPERVISOR_TIENDA', 'price_override.read'),
  ('SUPERVISOR_TIENDA', 'product.read'),
  ('SUPERVISOR_TIENDA', 'receipt.read'),
  ('SUPERVISOR_TIENDA', 'sale.read'),
  ('SUPERVISOR_TIENDA', 'sale.void_till'),
  ('SUPERVISOR_TIENDA', 'sale_note.authorize'),
  ('SUPERVISOR_TIENDA', 'stock.read'),
  -- The fixed-asset codes (the user's approved 19 list, decision 8, 2026-12-07; slice 19a stage 1).
  ('ADMIN', 'fixed_asset.import'),
  ('ADMIN', 'fixed_asset.read'),
  ('ADMIN', 'fixed_asset.update'),
  ('CONTADOR', 'fixed_asset.import'),
  ('CONTADOR', 'fixed_asset.read'),
  ('CONTADOR', 'fixed_asset.update'),
  ('FIN_GER', 'fixed_asset.read'),
  ('LOG_GER', 'fixed_asset.read'),
  ('AUDITOR', 'fixed_asset.read'),
  -- The depreciation's codes (the same list, slice 19a stage 4).
  ('ADMIN', 'depreciation.post'),
  ('ADMIN', 'depreciation.void'),
  ('CONTADOR', 'depreciation.post'),
  ('FIN_GER', 'depreciation.void'),
  -- The movement's code (the user's approved 19b list, decision 1, 2026-12-08; slice 19b).
  ('ADMIN', 'fixed_asset.move'),
  ('CONTADOR', 'fixed_asset.move'),
  ('FIN_GER', 'fixed_asset.move'),
  -- The opening-load codes (the user's approved 12f list, 2026-12-07; slice 12f).
  ('ADMIN', 'stock_opening.create'),
  ('ADMIN', 'stock_opening.void'),
  ('LOG_GER', 'stock_opening.create'),
  ('LOG_GER', 'stock_opening.void'),
  ('LOG_GER', 'account.read'),
  -- The item import's code (the approved T-INV list, 2026-12-08; slice 12g).
  ('ADMIN', 'product.import'),
  ('LOG_GER', 'product.import'),
  -- The stock adjustment codes (the approved T-INV list, 2026-12-08; slice 17-adj).
  ('ADMIN', 'stock_adjustment.read'),
  ('ADMIN', 'stock_adjustment.create'),
  ('ADMIN', 'stock_adjustment.approve'),
  ('LOG_GER', 'stock_adjustment.read'),
  ('LOG_GER', 'stock_adjustment.create'),
  ('LOG_GER', 'stock_adjustment.approve'),
  ('FIN_GER', 'stock_adjustment.read'),
  ('FIN_GER', 'stock_adjustment.create'),
  ('FIN_GER', 'stock_adjustment.approve'),
  ('COMPRAS_REV', 'stock_adjustment.read'),
  ('COMPRAS_REV', 'stock_adjustment.create'),
  ('COMPRAS_REV', 'stock_adjustment.approve'),
  ('COMPRAS_AUX', 'stock_adjustment.read'),
  ('COMPRAS_AUX', 'stock_adjustment.create'),
  ('CAJERO', 'stock_adjustment.read'),
  ('CAJERO', 'stock_adjustment.create'),
  ('CONTADOR', 'stock_adjustment.read'),
  ('CONTADOR', 'stock_adjustment.create'),
  ('AUDITOR', 'stock_adjustment.read'),
  -- The budget codes (the user's approved 18c list, 2026-12-08; slice 18c stage 1).
  ('ADMIN', 'budget.approve'),
  ('ADMIN', 'budget.configure'),
  ('ADMIN', 'budget.prepare'),
  ('ADMIN', 'budget.read'),
  ('CONTADOR', 'budget.prepare'),
  ('CONTADOR', 'budget.read'),
  ('FIN_GER', 'budget.approve'),
  ('FIN_GER', 'budget.configure'),
  ('FIN_GER', 'budget.read'),
  ('AUDITOR', 'budget.read'),
  -- V270 T-BUD B2 (the approved T-BUD list, 2026-12-14): budget_segment.prepare for ADMIN, CONTADOR and LOG_GER, who also reads the
  -- budget (UC-REP-031..039, BR-REP-030); LOG_GER's people are the demo's line managers (185_demo_budget_managers.sql).
  ('ADMIN', 'budget_segment.prepare'),
  ('CONTADOR', 'budget_segment.prepare'),
  ('LOG_GER', 'budget.read'),
  ('LOG_GER', 'budget_segment.prepare'),
  -- V270 T-BUD B3 (the approved T-BUD list, 2026-12-14): the narrow code of the people who write documents (UC-REP-040) and the
  -- accountant's reservations (UC-REP-041..043, BR-REP-033); ADMIN and CONTADOR hold budget.read, which their screen needs.
  ('ADMIN', 'budget_availability.read'),
  ('COMPRAS_AUX', 'budget_availability.read'),
  ('CONTADOR', 'budget_availability.read'),
  ('TESORERIA', 'budget_availability.read'),
  ('ADMIN', 'budget_reservation.create'),
  ('CONTADOR', 'budget_reservation.create'),
  -- The cash-flow map (the user's approved 18e list, 2026-12-08; slice 18e stage 1): cash_flow_map.update for ADMIN, CONTADOR and
  -- FIN_GER (UC-TRE-028..031, BR-TRE-017); the reads need report.read, which they hold.
  ('ADMIN', 'cash_flow_map.update'),
  ('CONTADOR', 'cash_flow_map.update'),
  ('FIN_GER', 'cash_flow_map.update');

-- The exchange-rate code (the approved 16 list, 2026-12-08; slice 16a, 2026-12-11): exchange_rate.create for ADMIN, CONTADOR and
-- FIN_GER (UC-INT-010, BR-INT-003); the rates are read by any session (UC-INT-009). Its own statement, so that other slices'
-- additions to the list above never touch these lines.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'exchange_rate.create'),
  ('CONTADOR', 'exchange_rate.create'),
  ('FIN_GER', 'exchange_rate.create');

-- The payroll and billing codes (slices 20 and 21, the 20-21 list's decision 19, taken under the user's standing decision of
-- 2026-12-11; seeded with stage 20a; PERMISSIONS.md, "Seeded profiles"): the new profiles RRHH (human resources) and OPE_JEF
-- (jefatura de operaciones, who sees no salary), and the payroll and billing codes of the profiles that had others. The billing codes
-- have no effect until slice 21 declares them (UC-AUTH-004 A2). Their own statements, so that other slices' additions never touch
-- these lines.
INSERT INTO seed_profile (code, name) VALUES
  ('RRHH', 'Recursos humanos'),
  ('OPE_JEF', 'Jefatura de operaciones');

INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('RRHH', 'payroll.read'),
  ('RRHH', 'payroll.settings'),
  ('RRHH', 'payroll.employee'),
  ('RRHH', 'payroll.attendance'),
  ('RRHH', 'payroll.prepare'),
  ('RRHH', 'employee.read'),
  ('RRHH', 'employee.create'),
  ('RRHH', 'employee.update'),
  ('RRHH', 'customer.read'),
  ('RRHH', 'dimension.read'),
  ('OPE_JEF', 'payroll.validate'),
  ('OPE_JEF', 'billing.read'),
  ('OPE_JEF', 'billing.prepare'),
  ('OPE_JEF', 'customer.read'),
  ('FIN_GER', 'payroll.read'),
  ('FIN_GER', 'payroll.approve'),
  ('FIN_GER', 'payroll.void'),
  ('TESORERIA', 'payroll.pay'),
  ('CONTADOR', 'payroll.read'),
  ('CONTADOR', 'billing.read'),
  ('AUDITOR', 'payroll.read'),
  ('AUDITOR', 'billing.read'),
  ('VENTAS_AUX', 'billing.read'),
  ('VENTAS_AUX', 'billing.prepare'),
  ('VENTAS_AUX', 'billing.emit'),
  ('VENTAS_REV', 'billing.read'),
  ('VENTAS_REV', 'billing.review'),
  ('COM_GER', 'billing.read'),
  ('ADMIN', 'payroll.approve'),
  ('ADMIN', 'payroll.attendance'),
  ('ADMIN', 'payroll.employee'),
  ('ADMIN', 'payroll.pay'),
  ('ADMIN', 'payroll.prepare'),
  ('ADMIN', 'payroll.read'),
  ('ADMIN', 'payroll.settings'),
  ('ADMIN', 'payroll.validate'),
  ('ADMIN', 'payroll.void'),
  ('ADMIN', 'billing.emit'),
  ('ADMIN', 'billing.prepare'),
  ('ADMIN', 'billing.read'),
  ('ADMIN', 'billing.review');

-- The advances' codes (slice 14c-1, the 14-rest list's decision 7, taken under the user's standing decision of 2026-12-11):
-- advance.create for ADMIN, COMPRAS_AUX and CONTADOR; advance.cancel for ADMIN, LOG_GER and FIN_GER; advance.read for ADMIN,
-- COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, TESORERIA, FIN_GER and AUDITOR; advance_refund.create for ADMIN, TESORERIA and
-- CONTADOR; advance_refund.void for ADMIN and FIN_GER (UC-PAY-027..029, UC-PAY-031..034, UC-PAY-040). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'advance.read'),
  ('ADMIN', 'advance.create'),
  ('ADMIN', 'advance.cancel'),
  ('ADMIN', 'advance_refund.create'),
  ('ADMIN', 'advance_refund.void'),
  ('COMPRAS_AUX', 'advance.read'),
  ('COMPRAS_AUX', 'advance.create'),
  ('COMPRAS_REV', 'advance.read'),
  ('LOG_GER', 'advance.read'),
  ('LOG_GER', 'advance.cancel'),
  ('CONTADOR', 'advance.read'),
  ('CONTADOR', 'advance.create'),
  ('CONTADOR', 'advance_refund.create'),
  ('TESORERIA', 'advance.read'),
  ('TESORERIA', 'advance_refund.create'),
  ('FIN_GER', 'advance.read'),
  ('FIN_GER', 'advance.cancel'),
  ('FIN_GER', 'advance_refund.void'),
  ('AUDITOR', 'advance.read');

-- The regularisation notes' codes (slice 14d-2, the 14-rest list's build stage 11, taken under the user's standing decision of
-- 2026-12-11): supplier_regularisation.request for ADMIN and CONTADOR; supplier_regularisation.approve and .void for ADMIN and FIN_GER
-- (UC-PAY-054..059). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'supplier_regularisation.request'),
  ('ADMIN', 'supplier_regularisation.approve'),
  ('ADMIN', 'supplier_regularisation.void'),
  ('CONTADOR', 'supplier_regularisation.request'),
  ('FIN_GER', 'supplier_regularisation.approve'),
  ('FIN_GER', 'supplier_regularisation.void');

-- The expense reports' codes (slice 14c-2, the 14-rest list's build stage 7, taken under the user's standing decision of 2026-12-11):
-- expense_report.create for ADMIN, CONTADOR and TESORERIA; expense_report.approve and .void for ADMIN and FIN_GER (UC-PAY-041..046).
-- Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'expense_report.create'),
  ('ADMIN', 'expense_report.approve'),
  ('ADMIN', 'expense_report.void'),
  ('CONTADOR', 'expense_report.create'),
  ('TESORERIA', 'expense_report.create'),
  ('FIN_GER', 'expense_report.approve'),
  ('FIN_GER', 'expense_report.void');

-- The petty-cash codes (slice 14c-3, the 14-rest list's build stage 8, taken under the user's standing decision of 2026-12-11):
-- petty_cash.configure for ADMIN and FIN_GER; petty_cash.operate for ADMIN and TESORERIA; petty_cash.read for ADMIN, TESORERIA,
-- CONTADOR, FIN_GER and AUDITOR (UC-TRE-032..035, UC-PAY-049, UC-PAY-065, UC-PAY-066). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'petty_cash.configure'),
  ('ADMIN', 'petty_cash.operate'),
  ('ADMIN', 'petty_cash.read'),
  ('FIN_GER', 'petty_cash.configure'),
  ('FIN_GER', 'petty_cash.read'),
  ('TESORERIA', 'petty_cash.operate'),
  ('TESORERIA', 'petty_cash.read'),
  ('CONTADOR', 'petty_cash.read'),
  ('AUDITOR', 'petty_cash.read');

-- The import files' codes (slice 16c, the 16 list's Design, taken under the user's standing decision of 2026-12-11):
-- import_file.read for ADMIN, COMPRAS_AUX, COMPRAS_REV, LOG_GER, CONTADOR, FIN_GER and AUDITOR; import_file.create for ADMIN,
-- COMPRAS_AUX and LOG_GER (UC-PUR-020..026). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'import_file.read'),
  ('ADMIN', 'import_file.create'),
  ('COMPRAS_AUX', 'import_file.read'),
  ('COMPRAS_AUX', 'import_file.create'),
  ('COMPRAS_REV', 'import_file.read'),
  ('LOG_GER', 'import_file.read'),
  ('LOG_GER', 'import_file.create'),
  ('CONTADOR', 'import_file.read'),
  ('FIN_GER', 'import_file.read'),
  ('AUDITOR', 'import_file.read');

-- The import close's codes (slice 16d, the 16 list's Design, taken under the user's standing decision of 2026-12-11):
-- import_file.close for ADMIN, LOG_GER and CONTADOR; import_file.approve for ADMIN and FIN_GER (UC-PUR-027..029). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'import_file.close'),
  ('ADMIN', 'import_file.approve'),
  ('LOG_GER', 'import_file.close'),
  ('CONTADOR', 'import_file.close'),
  ('FIN_GER', 'import_file.approve');

-- The payment settings' code (slice 14b-5, decision 4 of the 14-rest list, taken under the user's standing decision of
-- 2026-12-11): payment_setting.update for ADMIN and CONTADOR (UC-PAY-039). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'payment_setting.update'),
  ('CONTADOR', 'payment_setting.update');

-- The cash-flow planning codes (slice 14g, taken under the user's standing decision of 2026-12-11): cash_flow_plan.read for
-- ADMIN, TESORERIA, CONTADOR and FIN_GER; cash_flow_plan.update for ADMIN, TESORERIA and FIN_GER (UC-TRE-036..043, UC-REP-027).
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'cash_flow_plan.read'),
  ('ADMIN', 'cash_flow_plan.update'),
  ('TESORERIA', 'cash_flow_plan.read'),
  ('TESORERIA', 'cash_flow_plan.update'),
  ('CONTADOR', 'cash_flow_plan.read'),
  ('FIN_GER', 'cash_flow_plan.read'),
  ('FIN_GER', 'cash_flow_plan.update');

-- The store-credit matrix's codes (V270 build, track T-AR slice A1, the user's approved list of 2026-12-14; UC-CLI-026..033, UC-SAL-049):
-- store_credit_matrix.prepare for ADMIN and COM_GER; store_credit_matrix.approve for ADMIN and FIN_GER (the submitter never approves,
-- BR-APR-002); store_credit.read for ADMIN, COM_GER, FIN_GER, TESORERIA, CONTADOR, AUDITOR and RRHH. Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'store_credit_matrix.prepare'),
  ('ADMIN', 'store_credit_matrix.approve'),
  ('ADMIN', 'store_credit.read'),
  ('COM_GER', 'store_credit_matrix.prepare'),
  ('COM_GER', 'store_credit.read'),
  ('FIN_GER', 'store_credit_matrix.approve'),
  ('FIN_GER', 'store_credit.read'),
  ('TESORERIA', 'store_credit.read'),
  ('CONTADOR', 'store_credit.read'),
  ('AUDITOR', 'store_credit.read'),
  ('RRHH', 'store_credit.read');

-- T-PRL P1 (R-39, V270's flow; PERMISSIONS.md, "Seeded profiles"): the accountant reviews a run (and answers a held case, T-PRL-RUN RUN-1);
-- the administrator holds both. `payroll.close` is retired (V338:Q5): a run is paid by lots, with no month-end close. Its own statement, so
-- that earlier slices' lines stay as they were.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('CONTADOR', 'payroll.review'),
  ('ADMIN', 'payroll.review');

-- T-PRL-RUN RUN-5 (UC-PRL-094, BR-PRL-063; PERMISSIONS.md, "Seeded profiles"; V338 L39133): the management payment-control report is read with
-- payroll.payment_control, not implied by payroll.read; the finance manager, the accountant, the auditor and the administrator hold it.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('FIN_GER', 'payroll.payment_control'),
  ('CONTADOR', 'payroll.payment_control'),
  ('AUDITOR', 'payroll.payment_control'),
  ('ADMIN', 'payroll.payment_control');

-- T-PRL P3 (BR-PRL-042, the pay changes' approval, PAYROLL_CHANGE with one step; PERMISSIONS.md): payroll_change.approve for the finance
-- manager and the administrator, as payroll.approve. Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('FIN_GER', 'payroll_change.approve'),
  ('ADMIN', 'payroll_change.approve');

-- The monthly batch's codes (slice A2, UC-SAL-050..059, BR-SAL-048): store_credit.prepare (emit the batch, load RR.HH.'s return,
-- reconcile a hold) for ADMIN and COM_GER; store_credit.post (apply the return) for ADMIN, FIN_GER and TESORERIA. The emitter never
-- applies, ADMIN included (R-36, BR-APR-007). Its own statement.
INSERT INTO seed_profile_permission (profile_code, permission) VALUES
  ('ADMIN', 'store_credit.prepare'),
  ('ADMIN', 'store_credit.post'),
  ('COM_GER', 'store_credit.prepare'),
  ('FIN_GER', 'store_credit.post'),
  ('TESORERIA', 'store_credit.post');

-- RLS is forced, so each tenant's rows are written with that tenant bound.
DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000003'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    INSERT INTO profile (tenant_id, code, name)
    SELECT t, s.code, s.name FROM seed_profile s
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO profile_permission (tenant_id, profile_id, permission)
    SELECT t, p.id, s.permission
    FROM seed_profile_permission s
    JOIN profile p ON p.tenant_id = t AND p.code = s.profile_code AND p.origin = 'SEEDED'
    ON CONFLICT (tenant_id, profile_id, permission) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
