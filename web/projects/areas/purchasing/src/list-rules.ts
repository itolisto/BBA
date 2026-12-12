/**
 * What the lists of slices 14d and 14c-2 share (regularisation notes, credit notes, expense reports, employee advances): reading the
 * URL's statuses and sort, and the actions of a document that another person decides or voids. Nothing here decides: the API does.
 */

/** The statuses of `all` the URL's comma list names, in the order of `all`; an unknown value is dropped (the API would refuse it). */
export function statusesOf<T extends string>(all: readonly T[], estado: string | undefined): T[] {
  const asked = new Set((estado ?? '').split(','));
  return all.filter((status) => asked.has(status));
}

/** The URL's sort when it is one the list sorts by, else the default. */
export function sortIn(allowed: readonly string[], fallback: string, orden: string | undefined): string {
  return allowed.includes(orden ?? '') ? orden! : fallback;
}

/** An action of a document's page: hidden, shown, or shown disabled because its own author may not take it (BR-APR-002, BR-APR-007). */
export type DocActionState = { readonly show: false } | { readonly show: true; readonly barred: boolean };

export const HIDDEN_ACTION: DocActionState = { show: false };

/** An action shown for who holds `permission` while `applies`, barred for the document's author (`author` is its requester's id). */
export function authorBarred(
  applies: boolean,
  permission: string,
  author: string | null,
  me: string | null,
  can: (code: string) => boolean
): DocActionState {
  if (!applies || !can(permission)) return HIDDEN_ACTION;
  return { show: true, barred: me !== null && author !== null && me === author };
}
