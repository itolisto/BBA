-- The indexes of the audit log's list. Owning module: audit.
-- Implements: UC-AUD-001 (newest first or oldest first, by cursor; filters by severity, dates, user, action and record),
-- BR-AUD-001 (filtered by severity).
--
-- audit_event_tenant_occurred_idx (V20261113100200) already serves the list with no filter and a date range. Each index
-- below serves one filter and ends with the time and the id, the list's order; each is paid by every audit insert. Without
-- the action index, a rare action (36 period closes in three years) walked the time index in 59.7 ms, the whole budget. Their plans at three years of a busy company (600 000
-- events, 0.5% WARNING, 0.05% CRITICAL, next to 20 small companies) are asserted by AuditIndexPlanTest (scripts/verify.sh
-- --full) and recorded in UseCase-AUD.md.

-- One record's history: entityType and entityId.
CREATE INDEX audit_event_tenant_entity_idx ON audit_event (tenant_id, entity_type, entity_id, occurred_at DESC, id DESC);

-- One user's events. The system's events have no actor and are not in it.
CREATE INDEX audit_event_tenant_actor_idx ON audit_event (tenant_id, actor_id, occurred_at DESC, id DESC)
  WHERE actor_id IS NOT NULL;

-- The rare severities. A filter that leaves INFO out repeats this predicate (AuditLogService), so the planner uses it.
CREATE INDEX audit_event_tenant_notable_idx ON audit_event (tenant_id, occurred_at DESC, id DESC)
  WHERE severity <> 'INFO';

-- One action, or a few: "who closed the periods", "every change of a user".
CREATE INDEX audit_event_tenant_action_idx ON audit_event (tenant_id, action, occurred_at DESC, id DESC);
