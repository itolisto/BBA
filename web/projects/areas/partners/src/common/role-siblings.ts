import type { AccountResponse, SystemAccountResponse } from '@bba/api';
import type { ComboOption } from '@bba/ui';

/** A system role of BR-COA-007, as the API names it. */
export type SystemRole = SystemAccountResponse['role'];

/**
 * The roles whose own account may only be the account the role names, never one beside it (BR-CLI-012, BR-SUP-010, narrowed by
 * the user 2026-11-24): a partner's own IVA debit or IVA credit account, and since slice T-SUP an EXTERIOR supplier's payables
 * (`SUPPLIERS_FOREIGN`, BR-SUP-022). The backend's `partners.common.RoleSiblingAccounts` holds the same set.
 */
export const ROLE_ONLY: ReadonlySet<string> = new Set(['VAT_DEBIT', 'VAT_CREDIT', 'SUPPLIERS_FOREIGN']);

/** Whether a partner's own account for [role] may only be the role's account (an IVA account), so no picker is offered for it. */
export function roleOnly(role: string): boolean {
  return ROLE_ONLY.has(role);
}

/**
 * The accounts a partner's own-account picker offers for [role] (BR-SUP-010 for suppliers, BR-CLI-012 for customers; the web side
 * of the backend's `partners.common.RoleSiblingAccounts`): the role's own account and the active posting accounts beside it (the
 * same parent), leaving out any another system role names and the bank accounts' ledger accounts the user can see; none while the
 * role names no account. [current] (the partner's own account, perhaps saved before the rule) stays offered so an edit does not
 * blank it. Null when the system accounts are unknown: the caller offers every active posting account and the API refuses what the
 * rule does not allow.
 *
 * A [roleOnly] role (the IVA accounts) offers no account to choose: an empty one is the role's account at posting, and pinning a
 * copy of it would go stale when the company points the role elsewhere. Only [current] is offered, so a partner saved with its own
 * IVA account keeps it visible and can clear it.
 */
export function roleSiblingOptions(
  accounts: readonly AccountResponse[],
  role: SystemRole,
  systemAccounts: readonly SystemAccountResponse[] | null,
  bankLedgerIds: ReadonlySet<string>,
  current: string | null
): ComboOption[] | null {
  const option = (account: AccountResponse): ComboOption => ({ value: account.id, code: account.code, label: account.name });
  if (roleOnly(role)) {
    const kept = current === null ? undefined : accounts.find((account) => account.id === current);
    return kept ? [option(kept)] : [];
  }
  if (systemAccounts === null) return null;
  const roleId = systemAccounts.find((item) => item.role === role)?.account?.id ?? null;
  const roleAccount = roleId === null ? null : (accounts.find((account) => account.id === roleId) ?? null);
  const otherRoles = new Set(systemAccounts.filter((item) => item.role !== role && item.account).map((item) => item.account!.id));
  const parent = roleAccount?.parentId ?? null;
  const allowed = roleAccount
    ? accounts.filter(
        (account) =>
          account.role === 'POSTING' &&
          account.status === 'ACTIVE' &&
          (account.id === roleAccount.id || (parent !== null && account.parentId === parent)) &&
          !otherRoles.has(account.id) &&
          !bankLedgerIds.has(account.id)
      )
    : [];
  const kept = current !== null && !allowed.some((account) => account.id === current) ? accounts.find((a) => a.id === current) : undefined;
  return [...allowed, ...(kept ? [kept] : [])].map(option);
}
