-- Idempotency keys. Owning module: platform.
-- Implements: ADR-0009 and backend/API_CONVENTIONS.md, section 8 (Idempotency-Key on creates); first user:
-- UC-PER-002 and UC-JRN-001.
--
-- One row per (tenant, user, key): the hash of the request (method, path and body) and the response that was sent,
-- written in the SAME transaction as the change it protects, so either both exist or neither does. Only successful
-- (2xx) answers are stored: a request that failed changed nothing and can be sent again with the same key.
--
-- The response is kept as text, byte for byte, so a replay is identical (jsonb would reorder the keys).
-- A row older than 24 hours is not a replay and does not block a new request with the key: the application deletes
-- it when it meets it. The job that purges the rest is not written yet.
--
-- The application role may select, insert and delete (the delete is for the 24-hour rule). It cannot update: a
-- stored response is never edited.

CREATE TABLE idempotency_key (
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  user_id           uuid        NOT NULL,
  key               uuid        NOT NULL,
  request_hash      bytea       NOT NULL CHECK (length(request_hash) = 32),
  response_status   integer     NOT NULL CHECK (response_status BETWEEN 200 AND 299),
  response_headers  jsonb       NOT NULL DEFAULT '{}'::jsonb,
  response_body     text        NOT NULL,
  created_at        timestamptz NOT NULL,
  PRIMARY KEY (tenant_id, user_id, key)
);

ALTER TABLE idempotency_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_key FORCE ROW LEVEL SECURITY;

CREATE POLICY idempotency_key_isolation ON idempotency_key
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT, DELETE ON idempotency_key TO bba_app;

-- Serves the purge job (rows older than 24 hours, one tenant bound per run, since RLS is forced) and nothing else: the
-- primary key serves every lookup.
CREATE INDEX idempotency_key_created_idx ON idempotency_key (tenant_id, created_at);
