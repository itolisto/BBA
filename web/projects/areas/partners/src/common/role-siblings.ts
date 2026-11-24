import type { AccountResponse, SystemAccountResponse } from '@bba/api';
import type { ComboOption } from '@bba/ui';

/** A system role of BR-COA-007, as the API names it. */
export type SystemRole = SystemAccountResponse['role'];

/**
 * The accounts a partner's own-account picker offers for [role] (BR-SUP-010 for suppliers, BR-CLI-012 for customers; the web side
 * of the backend's `partners.common.RoleSiblingAccounts`): the role's own account and the active posting accounts beside it (the
 * same parent), leaving out any another system role names and the bank accounts' ledger accounts the user can see; none while the
 * role names no account. [current] (the partner's own account, perhaps saved before the rule) stays offered so an edit does not
 * blank it. Null when the system accounts are unknown: the caller offers every active posting account and the API refuses what the
 * rule does not allow.
 */
export function roleSiblingOptions(
  accounts: readonly AccountResponse[],
  role: SystemRole,
  systemAccounts: readonly SystemAccountResponse[] | null,
  bankLedgerIds: ReadonlySet<string>,
  current: string | null
): ComboOption[] | null {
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
  return [...allowed, ...(kept ? [kept] : [])].map((account) => ({ value: account.id, code: account.code, label: account.name }));
}
