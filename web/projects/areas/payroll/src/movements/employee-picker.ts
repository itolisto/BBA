import type { PrlApi } from '@bba/api/prl';
import type { ComboOption } from '@bba/ui';

/** A picker option that also says how the employee is paid: the period a movement needs open is of that frequency (GAP-PAY-02). */
export interface ActiveFileOption extends ComboOption {
  readonly frequency: string;
}
import { firstValueFrom } from 'rxjs';

/**
 * The active labour files whose code or name has [q], as picker options (UC-PRL-101, UC-PRL-103: a Baja and a suspension are recorded
 * for an `ACTIVO` file; the API checks it again, `PRL_EMPLOYEE_NOT_ACTIVE`).
 */
export async function searchActiveFiles(api: PrlApi, q: string, frequencyName: (frequency: string) => string): Promise<ActiveFileOption[]> {
  const answer = await firstValueFrom(
    api.listLabourFiles({ query: { status: ['ACTIVO'], ...(q.trim() ? { q: q.trim() } : {}), size: 50 } })
  );
  return answer.items.map((file) => ({
    value: file.id,
    code: file.employeeCode,
    label: `${file.employee.name} · ${frequencyName(file.frequency)}`,
    frequency: file.frequency
  }));
}
