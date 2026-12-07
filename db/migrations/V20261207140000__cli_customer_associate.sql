-- A customer's associate flag (slice 12d stage 3). Owning module: partners. Implements: BR-SAL-024 (the associate discount at the
-- till reads it), BR-CLI-004 as revised (a sensitive change), BR-CLI-007 (never on the consumer final); UC-CLI-001..004 as revised.
--
-- One column with a constant default, so the existing rows read false without a rewrite of the table. The check reads only the
-- row it is on. The consumer final's guard (`customer_guard`) already refuses any change of this column on that row: it compares
-- the whole row but its contact columns. No index: nothing filters on it.

ALTER TABLE customer
  ADD COLUMN associate boolean NOT NULL DEFAULT false,
  -- BR-CLI-007, BR-SAL-024: the consumer final is never an associate.
  ADD CONSTRAINT customer_associate_ck CHECK (NOT (associate AND final_consumer));

GRANT INSERT (associate), UPDATE (associate) ON customer TO bba_app;
