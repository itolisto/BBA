import { AbstractControl, type ValidationErrors, type ValidatorFn } from '@angular/forms';

/**
 * The token of an emailed link, `…#t=<token>` (ADR-0014: in the fragment, so it never reaches a server log). Null when the
 * fragment holds none.
 */
export function readLinkToken(hash: string): string | null {
  const match = /(?:^#|&)t=([A-Za-z0-9_%-]+)/.exec(hash);
  if (!match) return null;
  try {
    return decodeURIComponent(match[1]);
  } catch {
    return null;
  }
}

/** Reads the token once and takes it out of the address bar and the history, so it is not left on the screen or shared. */
export function takeLinkToken(): string | null {
  const token = readLinkToken(window.location.hash);
  if (window.location.hash) window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  return token;
}

/** The two password fields of a form agree; the error goes on the second (`mismatch`). */
export function passwordsMatch(first: string, second: string): ValidatorFn {
  return (group: AbstractControl): ValidationErrors | null => {
    const a = group.get(first);
    const b = group.get(second);
    if (!a || !b) return null;
    const errors = { ...(b.errors ?? {}) };
    delete errors['mismatch'];
    if (b.value && a.value !== b.value) errors['mismatch'] = true;
    b.setErrors(Object.keys(errors).length ? errors : null, { emitEvent: false });
    return null;
  };
}

/** BR-AUTH-002 as the form checks it before sending: at least 10 characters, at most 128 (the API decides the rest). */
export const PASSWORD_MIN = 10;
export const PASSWORD_MAX = 128;
