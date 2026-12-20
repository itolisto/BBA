import type { PrlApi } from '@bba/api/prl';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/**
 * The active labour files whose code or name has [q], as picker options (UC-PRL-101, UC-PRL-103: a Baja and a suspension are recorded
 * for an `ACTIVO` file; the API checks it again, `PRL_EMPLOYEE_NOT_ACTIVE`).
 */
export async function searchActiveFiles(api: PrlApi, q: string): Promise<ComboOption[]> {
  const answer = await firstValueFrom(
    api.listLabourFiles({ query: { status: ['ACTIVO'], ...(q.trim() ? { q: q.trim() } : {}), size: 50 } })
  );
  return answer.items.map((file) => ({ value: file.id, code: file.employeeCode, label: file.employee.name }));
}
