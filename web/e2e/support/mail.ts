import { expect } from '@playwright/test';

/**
 * The local mail catcher (Mailpit, docker-compose.yml; ADR-0014): every email the API sends in development lands there. The sender
 * runs every 5 seconds, so a message is waited for.
 */
const MAILPIT = process.env['BBA_MAILPIT_URL'] ?? 'http://127.0.0.1:18025';

interface Summary {
  readonly ID: string;
  readonly Subject: string;
  readonly To: readonly { readonly Address: string }[];
}

async function search(to: string): Promise<Summary[]> {
  const answer = await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}&limit=50`);
  expect(answer.ok, 'the mail catcher answers (docker compose up -d mailpit)').toBe(true);
  return ((await answer.json()) as { messages: Summary[] }).messages;
}

/** How many messages the catcher holds for [to]. */
export async function messagesTo(to: string): Promise<number> {
  return (await search(to)).length;
}

/**
 * The newest message to [to] once there are more than [after], with its subject and text. Waits up to [timeoutMs] for the
 * sender (UC-AUTH-007 step 10).
 */
export async function nextMessage(to: string, after = 0, timeoutMs = 20_000): Promise<{ subject: string; text: string }> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    const found = await search(to);
    if (found.length > after) {
      const answer = await fetch(`${MAILPIT}/api/v1/message/${found[0].ID}`);
      const message = (await answer.json()) as { Subject: string; Text: string };
      return { subject: message.Subject, text: message.Text };
    }
    if (Date.now() > deadline) throw new Error(`no email to ${to} within ${timeoutMs} ms`);
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
}

/** The path and fragment of the link to [path] in [text]: `/invitacion#t=…`, to open on the dev server. */
export function linkIn(text: string, path: string): string {
  const match = new RegExp(`https?://[^/\\s]+(${path.replace('/', '\\/')}#t=[A-Za-z0-9_%-]+)`).exec(text);
  expect(match, `a link to ${path} in the email`).not.toBeNull();
  return match![1];
}
