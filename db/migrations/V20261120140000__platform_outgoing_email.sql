-- The outbox of outgoing email. Owning module: platform.
-- Implements: ADR-0014 (an email is queued in the transaction of the change that caused it, delivered after commit by a
-- sender that retries, and its body is cleared once it is sent or given up). Queued by UC-AUTH-007, UC-AUTH-009 and
-- UC-AUTH-011.
--
-- PLATFORM-LEVEL TABLE, OUTSIDE RLS, on purpose (ADR-0014, ADR-0004 as amended): a reset email has no company, since a
-- person asks for it before any tenant is known, and the sender delivers every company's mail without listing tenants.
-- The body carries a link that is a credential, so the application role has NO privilege on the table. It queues through
-- outgoing_email_enqueue(), inside the transaction of the change, and the sender works through the claim and mark
-- functions. The claim function is the second recorded exception to "one key in, that key's rows out" (db/CLAUDE.md):
-- it hands out a batch of due messages, which is what a queue is.
--
-- No created_by / updated_* / version: a message is a queue row, never a resource, and nobody edits it. The tenant is
-- kept when there is one (an invitation), for the operator; it is not a scope.
--
-- States: PENDING (waiting for next_attempt_at), SENDING (claimed; next_attempt_at is the end of the claim, after which
-- another sender may take it again), SENT and FAILED (finished; the bodies are gone).
--
-- A claim is fenced by the attempt number it handed out: a sender whose claim ran out can no longer mark the message,
-- so it cannot undo the work of the sender that took it over (review of 2026-11-20). Delivery is at least once: a sender
-- that dies between the mail server's answer and its mark leaves the message to be sent again after the claim runs out.
--
-- Blast radius, recorded on purpose: the application role can claim, so a compromised application can read the bodies
-- still waiting (each holds a live link). A role of its own for the sender is a later option (ADR-0014).

CREATE TABLE outgoing_email (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        REFERENCES tenant (id),
  recipient        text        NOT NULL CHECK (length(recipient) BETWEEN 3 AND 254),
  template         text        NOT NULL CHECK (template ~ '^[a-z][a-z0-9-]*/[a-z][a-z0-9-]*$'),
  subject          text        NOT NULL CHECK (length(subject) BETWEEN 1 AND 200 AND subject !~ '[\r\n]'),
  body_text        text,
  body_html        text,
  status           text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED')),
  attempts         integer     NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  next_attempt_at  timestamptz NOT NULL,
  created_at       timestamptz NOT NULL,
  sent_at          timestamptz,
  failed_at        timestamptz,
  -- A message waiting or being sent has its text; a finished one has none (the link in it is a credential, ADR-0014).
  CONSTRAINT outgoing_email_body_ck CHECK ((status IN ('PENDING', 'SENDING')) = (body_text IS NOT NULL)),
  CONSTRAINT outgoing_email_html_ck CHECK (status IN ('PENDING', 'SENDING') OR body_html IS NULL),
  CONSTRAINT outgoing_email_sent_ck CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
  CONSTRAINT outgoing_email_failed_ck CHECK ((status = 'FAILED') = (failed_at IS NOT NULL))
);

COMMENT ON TABLE outgoing_email IS
  'Platform-level outbox, outside RLS (ADR-0014). No grant to bba_app: written and read only through the outgoing_email_* functions.';

-- Serves the claim: the due messages, oldest due first. Partial, so finished rows (most of the table) are not in it.
CREATE INDEX outgoing_email_due_idx ON outgoing_email (next_attempt_at, id) WHERE status IN ('PENDING', 'SENDING');
-- Serves the nightly purge of finished messages by age.
CREATE INDEX outgoing_email_finished_idx ON outgoing_email (created_at, id) WHERE status IN ('SENT', 'FAILED');
-- Covers the foreign key only; no query reads by tenant.
CREATE INDEX outgoing_email_tenant_idx ON outgoing_email (tenant_id) WHERE tenant_id IS NOT NULL;

-- Queues one message, due at once. Called inside the transaction of the change that caused it, so a rolled-back change
-- sends nothing. A message tagged with a company must be the bound company's: a module cannot queue in another's name.
CREATE FUNCTION outgoing_email_enqueue(
  p_id uuid,
  p_tenant_id uuid,
  p_recipient text,
  p_template text,
  p_subject text,
  p_body_text text,
  p_body_html text,
  p_now timestamptz
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_id IS NULL OR p_now IS NULL OR p_body_text IS NULL THEN
    RAISE EXCEPTION 'outgoing_email_enqueue: id, time and text are required';
  END IF;
  -- Checked here as well as by the table's CHECKs: a failed CHECK would put the whole row, link included, in the error's
  -- detail, and from there in a log.
  IF p_recipient IS NULL OR length(p_recipient) NOT BETWEEN 3 AND 254
     OR p_template IS NULL OR p_template !~ '^[a-z][a-z0-9-]*/[a-z][a-z0-9-]*$'
     OR p_subject IS NULL OR length(p_subject) NOT BETWEEN 1 AND 200 OR p_subject ~ '[\r\n]' THEN
    RAISE EXCEPTION 'outgoing_email_enqueue: invalid recipient, template or subject';
  END IF;
  IF p_tenant_id IS NOT NULL AND p_tenant_id IS DISTINCT FROM public.app_current_tenant() THEN
    RAISE EXCEPTION 'outgoing_email_enqueue: the message''s tenant is not the bound tenant';
  END IF;
  INSERT INTO public.outgoing_email (id, tenant_id, recipient, template, subject, body_text, body_html, next_attempt_at, created_at)
  VALUES (p_id, p_tenant_id, p_recipient, p_template, p_subject, p_body_text, p_body_html, p_now, p_now);
END
$$;

-- Claims up to p_limit due messages for one sender: PENDING ones whose time has come, and SENDING ones whose claim ran
-- out (their sender died). Each is marked SENDING until p_now + p_lease and its attempt counted, and returned with its
-- text, ordered by id. SKIP LOCKED lets several senders run at once without taking the same message; the claim commits
-- at once, so the delivery itself runs outside any transaction. A message whose claims already reached p_max_attempts
-- (one that keeps killing its sender, say) is given up here instead: FAILED, its text cleared.
CREATE FUNCTION outgoing_email_claim(p_now timestamptz, p_limit integer, p_lease interval, p_max_attempts integer)
RETURNS TABLE (id uuid, recipient text, subject text, body_text text, body_html text, attempts integer)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_now IS NULL OR p_limit IS NULL OR p_lease IS NULL OR p_max_attempts IS NULL OR p_limit < 1 OR p_limit > 100
     OR p_lease < interval '1 second' OR p_lease > interval '1 hour' OR p_max_attempts < 1 THEN
    RAISE EXCEPTION 'outgoing_email_claim: invalid arguments';
  END IF;

  UPDATE public.outgoing_email e
  SET status = 'FAILED', failed_at = p_now, body_text = NULL, body_html = NULL
  WHERE e.id IN (
    SELECT x.id FROM public.outgoing_email x
    WHERE x.status = 'SENDING' AND x.next_attempt_at <= p_now AND x.attempts >= p_max_attempts
    ORDER BY x.next_attempt_at, x.id
    LIMIT p_limit
    FOR UPDATE SKIP LOCKED
  );

  RETURN QUERY
  WITH due AS (
    SELECT e.id
    FROM public.outgoing_email e
    WHERE e.status IN ('PENDING', 'SENDING') AND e.next_attempt_at <= p_now
    ORDER BY e.next_attempt_at, e.id
    LIMIT p_limit
    FOR UPDATE SKIP LOCKED
  ),
  claimed AS (
    UPDATE public.outgoing_email e
    SET status = 'SENDING', attempts = e.attempts + 1, next_attempt_at = p_now + p_lease
    FROM due
    WHERE e.id = due.id
    RETURNING e.id, e.recipient, e.subject, e.body_text, e.body_html, e.attempts
  )
  SELECT c.id, c.recipient, c.subject, c.body_text, c.body_html, c.attempts FROM claimed c ORDER BY c.id;
END
$$;

-- A claimed message was delivered: SENT, and its text cleared. p_attempts is the attempt number the claim handed out;
-- false when the claim was lost (it ran out and another sender took the message), which the sender only logs.
CREATE FUNCTION outgoing_email_mark_sent(p_id uuid, p_attempts integer, p_now timestamptz)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.outgoing_email
  SET status = 'SENT', sent_at = p_now, body_text = NULL, body_html = NULL
  WHERE id = p_id AND status = 'SENDING' AND attempts = p_attempts AND p_now IS NOT NULL;
  RETURN FOUND;
END
$$;

-- A claimed message could not be delivered. With p_next it waits until then (PENDING); with p_next NULL the sender gives
-- up: FAILED, and its text cleared, so a link never stays in the table for an operator to read. Fenced by p_attempts
-- like outgoing_email_mark_sent.
CREATE FUNCTION outgoing_email_mark_failed(p_id uuid, p_attempts integer, p_now timestamptz, p_next timestamptz)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_now IS NULL OR (p_next IS NOT NULL AND p_next <= p_now) THEN
    RAISE EXCEPTION 'outgoing_email_mark_failed: invalid arguments';
  END IF;
  IF p_next IS NULL THEN
    UPDATE public.outgoing_email
    SET status = 'FAILED', failed_at = p_now, body_text = NULL, body_html = NULL
    WHERE id = p_id AND status = 'SENDING' AND attempts = p_attempts;
  ELSE
    UPDATE public.outgoing_email
    SET status = 'PENDING', next_attempt_at = p_next
    WHERE id = p_id AND status = 'SENDING' AND attempts = p_attempts;
  END IF;
  RETURN FOUND;
END
$$;

-- Nightly housekeeping: deletes up to p_limit finished messages queued before p_before. Only SENT and FAILED rows, so no
-- cut-off can lose a message still to be sent; the cut-off is still refused when it is less than a day ago.
CREATE FUNCTION outgoing_email_purge(p_before timestamptz, p_limit integer)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_count integer;
BEGIN
  IF p_before IS NULL OR p_limit IS NULL OR p_limit < 1 OR p_limit > 10000 OR p_before > now() - interval '1 day' THEN
    RAISE EXCEPTION 'outgoing_email_purge: invalid arguments';
  END IF;
  DELETE FROM public.outgoing_email
  WHERE id IN (
    SELECT e.id FROM public.outgoing_email e
    WHERE e.status IN ('SENT', 'FAILED') AND e.created_at < p_before
    ORDER BY e.created_at, e.id
    LIMIT p_limit
  );
  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN v_count;
END
$$;

REVOKE ALL ON FUNCTION outgoing_email_enqueue(uuid, uuid, text, text, text, text, text, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION outgoing_email_claim(timestamptz, integer, interval, integer) FROM PUBLIC;
REVOKE ALL ON FUNCTION outgoing_email_mark_sent(uuid, integer, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION outgoing_email_mark_failed(uuid, integer, timestamptz, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION outgoing_email_purge(timestamptz, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION outgoing_email_enqueue(uuid, uuid, text, text, text, text, text, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION outgoing_email_claim(timestamptz, integer, interval, integer) TO bba_app;
GRANT EXECUTE ON FUNCTION outgoing_email_mark_sent(uuid, integer, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION outgoing_email_mark_failed(uuid, integer, timestamptz, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION outgoing_email_purge(timestamptz, integer) TO bba_app;
