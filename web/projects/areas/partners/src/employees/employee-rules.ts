import type { StatusTone } from '@bba/ui';

/** An employee's states (UC-SUP-015). */
export const EMPLOYEE_STATUSES = ['ACTIVO', 'INACTIVO'] as const;
export type EmployeeStatus = (typeof EMPLOYEE_STATUSES)[number];

export const EMPLOYEE_STATUS_TONE: Record<EmployeeStatus, StatusTone> = { ACTIVO: 'success', INACTIVO: 'neutral' };

/** The kinds of bank account an employee is paid to (UC-SUP-012). */
export const ACCOUNT_TYPES = ['MONETARIA', 'AHORRO'] as const;
export type AccountType = (typeof ACCOUNT_TYPES)[number];

/** The list's verification filter (`?verificacion=`): the API's `bankVerified`. */
export const VERIFICATIONS = ['VERIFICADA', 'POR_VERIFICAR'] as const;
export type Verification = (typeof VERIFICATIONS)[number];

/** What the page and the list say of an employee's bank details. */
export type BankState = 'NONE' | 'POR_VERIFICAR' | 'VERIFICADA';

export interface EmployeeBankFacts {
  readonly status: string;
  readonly bankName?: string | null;
  readonly bankAccountNumber?: string | null;
  readonly bankVerified: boolean;
  readonly bankDetailsSetBy?: string | null;
  readonly user?: { readonly id: string } | null;
}

export function bankState(employee: EmployeeBankFacts): BankState {
  if (!employee.bankName && !employee.bankAccountNumber) return 'NONE';
  return employee.bankVerified ? 'VERIFICADA' : 'POR_VERIFICAR';
}

export const BANK_STATE_TONE: Record<BankState, StatusTone> = { NONE: 'neutral', POR_VERIFICAR: 'warning', VERIFICADA: 'success' };

/**
 * Why [me] may not verify the employee's bank details now (UC-SUP-014), or null when the button is live. The API decides; the page
 * shows the button disabled with this reason: not active (E2), nothing to verify (E3), already verified (E4), or [me] is the
 * employee's own user or set them (E5, BR-SUP-023, BR-APR-002).
 */
export function verifyBar(employee: EmployeeBankFacts, me: string | null): 'inactive' | 'missing' | 'verified' | 'linked' | 'self' | null {
  if (employee.status !== 'ACTIVO') return 'inactive';
  const state = bankState(employee);
  if (state === 'NONE') return 'missing';
  if (state === 'VERIFICADA') return 'verified';
  if (me !== null && employee.user?.id === me) return 'linked';
  if (me !== null && employee.bankDetailsSetBy === me) return 'self';
  return null;
}

/** The fields the dialog edits, as the API names them. */
export interface EmployeeValues {
  readonly name: string;
  readonly cui: string;
  readonly nit: string | null;
  readonly bankName: string | null;
  readonly bankAccountType: AccountType | null;
  readonly bankAccountNumber: string | null;
}

/** A form's text as the API takes it: trimmed, and empty as null. */
export function blankToNull(value: string | null | undefined): string | null {
  const trimmed = (value ?? '').trim();
  return trimmed === '' ? null : trimmed;
}

/** Only the changed fields, for the merge patch (UC-SUP-013); a CUI or NIT compared by its digits, as the API keeps them. */
export function employeeDiff(stored: EmployeeValues, edited: EmployeeValues): Partial<EmployeeValues> {
  const changed: Partial<Record<keyof EmployeeValues, string | null>> = {};
  const digits = (value: string | null): string | null => (value === null ? null : value.replace(/[\s-]/g, '').toUpperCase());
  for (const key of Object.keys(edited) as (keyof EmployeeValues)[]) {
    const before = stored[key] ?? null;
    const after = edited[key] ?? null;
    const same = key === 'cui' || key === 'nit' ? digits(before) === digits(after) : before === after;
    if (!same) changed[key] = after;
  }
  return changed as Partial<EmployeeValues>;
}

/** Whether the change touches the bank details, which clears a verification (UC-SUP-013 A2). */
export function touchesBank(changed: Partial<EmployeeValues>): boolean {
  return 'bankName' in changed || 'bankAccountType' in changed || 'bankAccountNumber' in changed;
}

/** The bank details are all three or none (UC-SUP-012 E3): the fields missing when some are given. */
export function incompleteBank(values: EmployeeValues): ('bankName' | 'bankAccountType' | 'bankAccountNumber')[] {
  const fields = ['bankName', 'bankAccountType', 'bankAccountNumber'] as const;
  const given = fields.filter((field) => values[field] !== null);
  return given.length === 0 || given.length === fields.length ? [] : fields.filter((field) => values[field] === null);
}
