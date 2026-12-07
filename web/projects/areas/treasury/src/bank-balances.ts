import { FinApi } from '@bba/api/fin';
import { monthEnd, todayInGuatemala } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { balancesByCode } from './movement-rules';

/**
 * The bank accounts' balances (UC-TRE-001, UC-TRE-002): the closing balances of this year up to the end of this month, read from the
 * trial balance at level 6 (UC-FIN-001, needs `report.read`), the way the chart of accounts reads its balances. By ledger account code.
 */
export async function loadBankBalances(fin: FinApi): Promise<Map<string, number>> {
  const month = todayInGuatemala().slice(0, 7);
  const query = { from: `${month.slice(0, 4)}-01-01`, to: monthEnd(month), level: 6 };
  const report = await firstValueFrom(fin.getTrialBalance({ query }));
  return balancesByCode(report.rows);
}
