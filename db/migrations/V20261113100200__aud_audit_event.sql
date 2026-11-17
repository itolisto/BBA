-- The audit log: append-only, written in the same transaction as the change it records.
-- Implements: ADR-0010 (columns, grants), ADR-0004 (tenant scope). Owning module: audit.
-- Read side: UC-AUD (not written yet). Writers so far: UC-AUTH-001..003, UC-COA-004.
--
-- The application role can INSERT and SELECT, never UPDATE or DELETE. Nothing purges this table until the
-- retention period is decided (ADR-0010, amended 2026-11-11).
-- There are no created_by / version columns: an event is never edited, and its actor is the row's own data.
-- actor_id and entity_id have no foreign key: they point at different tables depending on actor_type and
-- entity_type.
-- A failed audit insert fails the business change, so the backend truncates user_agent and trace_id to the
-- lengths below and stores ip only when it parses; a client header can never make a write fail.

CREATE TABLE audit_event (
  id           uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  occurred_at  timestamptz NOT NULL DEFAULT now(),
  actor_type   text        NOT NULL CHECK (actor_type IN ('USER', 'SYSTEM', 'PLATFORM_STAFF')),
  actor_id     uuid,
  action       text        NOT NULL CHECK (action <> ''),
  entity_type  text        NOT NULL CHECK (entity_type <> ''),
  entity_id    uuid,
  before       jsonb,
  after        jsonb,
  trace_id     text        CHECK (length(trace_id) <= 64),
  ip           inet,
  user_agent   text        CHECK (length(user_agent) <= 512),
  CONSTRAINT audit_event_actor_ck CHECK (actor_type = 'SYSTEM' OR actor_id IS NOT NULL)
);

ALTER TABLE audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;

CREATE POLICY audit_event_isolation ON audit_event
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON audit_event TO bba_app;

-- Serves the audit log list (ADR-0010: cursor mode, newest first, id as the last key) and covers the foreign
-- key on tenant_id. EXPLAIN evidence is added with UC-AUD, when the list query exists.
CREATE INDEX audit_event_tenant_occurred_idx ON audit_event (tenant_id, occurred_at DESC, id DESC);
