-- The lookup of live supplier invoices by their DTE authorisation (increment 10b; UseCase-PAY.md, "What increment 10b adds";
-- UseCase-INT.md, "The analysis' queries"). Owning module: purchasing (package purchasing.pay). Implements the duplicate by
-- authorisation of BR-INT-004 (UC-INT-003, through purchasing.api.ReceivedDteChecks), which refines BR-PAY-002: a received DTE is
-- also a duplicate of a live invoice that carries its authorisation, whatever series and number were typed.
--
-- Not unique: BR-PAY-002 is unchanged (an invoice's identity stays the supplier, the series and the number), so two invoices may
-- still carry one authorisation; the analysis names the live one it finds. Partial: most invoices recorded by hand carry none.
-- The series and number lookup uses supplier_invoice_dte_uq, and the supplier by NIT the unique (tenant_id, nit) of supplier.
--
-- Plan: in the migration int_dte_import (V20261127180100), with the analysis' other lookups.

CREATE INDEX supplier_invoice_dte_authorization_idx ON supplier_invoice (tenant_id, dte_authorization)
  WHERE dte_authorization IS NOT NULL;
