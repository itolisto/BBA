import { FinApi } from '@bba/api/fin';
import { todayInGuatemala } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { balancesByCode } from './movement-rules';

/**
 * The bank accounts' balances (UC-TRE-001, UC-TRE-002): the closing balances of this year up to this month, read from the trial
 * balance at level 6 (UC-FIN-001, needs `report.read`), the way the chart of accounts reads its balances. By ledger account code.
 */
export async function loadBankBalances(fin: FinApi): Promise<Map<string, number>> {
  const month = todayInGuatemala().slice(0, 7);
  const report = await firstValueFrom(fin.getTrialBalance({ query: { from: `${month.slice(0, 4)}-01`, to: month, level: 6 } }));
  return balancesByCode(report.rows);
}
