-- The issuer and the establishment of a sale's DTE, snapshotted on the sale at its issue (slice 23e, ADR-0018 amendment 3).
-- Owning module: sales. Implements: BR-INT-013 (an issuer complete before a real certifier), BR-ORG-003 (a DTE carries its branch's
-- establishment once a certifier is connected). After V20261212060300__org_company_export.
--
-- `SaleFelRecorder.document` builds the DTE again from the sale's rows on every attempt (ADR-0018), so without a snapshot a change
-- of the company's profile or of a branch's establishment between two attempts would change what is sent. With one, the document
-- sent is the document recorded. The checks copy the sources' widths and the NIT's pattern (the values come from rows those
-- sources already validated, so the trimming, control-character and email-format clauses are not repeated), and are added NOT VALID
-- then validated, as on any populated table.
--
-- The columns are set only by the INSERT and are null for a sale issued before this migration and for a sale issued while the
-- company's profile or the branch's establishment was missing (the simulated certifier does not need them). `sale_guard` compares
-- whole rows (`to_jsonb(NEW) - own`, V20261125140300__sal_void_by_author), so the new columns are frozen with the sale with no
-- change to it, and no trigger of another module is touched. The two groups are all or none, so a half-written snapshot cannot
-- be read as a document; the formats are those of the sources (`company_profile`, `fel_establishment`) in the same widths.
--
-- No index: the columns are read with the one sale, by its id. The application role inserts them (column grant, as the sale's
-- other columns; nothing updates them).

ALTER TABLE sale
  ADD COLUMN issuer_nit                 text,
  ADD COLUMN issuer_legal_name          text,
  ADD COLUMN issuer_trade_name          text,
  ADD COLUMN issuer_fiscal_address      text,
  ADD COLUMN issuer_dte_email           text,
  ADD COLUMN establishment_code         integer,
  ADD COLUMN establishment_name         text,
  ADD COLUMN establishment_address      text;

ALTER TABLE sale
  ADD CONSTRAINT sale_issuer_snapshot_ck CHECK (
    (issuer_nit IS NULL) = (issuer_legal_name IS NULL)
    AND (issuer_nit IS NULL) = (issuer_fiscal_address IS NULL)
    AND (issuer_nit IS NOT NULL OR (issuer_trade_name IS NULL AND issuer_dte_email IS NULL))
    AND (issuer_nit IS NULL OR issuer_nit ~ '^[1-9][0-9]{0,11}[0-9K]$')
    AND (issuer_legal_name IS NULL OR length(issuer_legal_name) BETWEEN 1 AND 200)
    AND (issuer_trade_name IS NULL OR length(issuer_trade_name) BETWEEN 1 AND 200)
    AND (issuer_fiscal_address IS NULL OR length(issuer_fiscal_address) BETWEEN 1 AND 300)
    AND (issuer_dte_email IS NULL OR length(issuer_dte_email) <= 254)) NOT VALID,
  ADD CONSTRAINT sale_establishment_snapshot_ck CHECK (
    (establishment_code IS NULL) = (establishment_name IS NULL)
    AND (establishment_code IS NULL) = (establishment_address IS NULL)
    AND (establishment_code IS NULL OR establishment_code BETWEEN 1 AND 999)
    AND (establishment_name IS NULL OR length(establishment_name) BETWEEN 1 AND 120)
    AND (establishment_address IS NULL OR length(establishment_address) BETWEEN 1 AND 300)) NOT VALID;
ALTER TABLE sale VALIDATE CONSTRAINT sale_issuer_snapshot_ck;
ALTER TABLE sale VALIDATE CONSTRAINT sale_establishment_snapshot_ck;

GRANT INSERT (issuer_nit, issuer_legal_name, issuer_trade_name, issuer_fiscal_address, issuer_dte_email,
              establishment_code, establishment_name, establishment_address) ON sale TO bba_app;
