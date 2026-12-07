import type { BankAccountResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import type { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { Period } from '../reconciliation-rules';

const PAGE_SIZE = 200;

/** Every bank account of the company, inactive ones too (their statements stay listed), by name. */
export async function loadAllBankAccounts(api: TreApi): Promise<BankAccountResponse[]> {
  const accounts: BankAccountResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(api.listBankAccounts({ query: { page, size: PAGE_SIZE } }));
    accounts.push(...answer.items);
    if (!answer.page.hasNext) return accounts;
  }
}

/** A month as people say it ("noviembre de 2026"). */
export function periodText(translate: TranslateService, period: Period): string {
  return translate.instant('treasury.period', { month: translate.instant(`ui.months.${period.month}`), year: period.year }) as string;
}

/** A month's short form for tight cells ("nov 2026"). */
export function periodShort(translate: TranslateService, period: Period): string {
  return translate.instant('treasury.periodShort', {
    month: translate.instant(`ui.monthsShort.${period.month}`),
    year: period.year
  }) as string;
}

/** A label of the area, or the raw code when it has none (web/CLAUDE.md: an enum value without a label shows its raw code). */
export function areaLabel(translate: TranslateService, key: string, raw: string): string {
  const full = `treasury.${key}`;
  const text = translate.instant(full) as string;
  return text === full ? raw : text;
}
