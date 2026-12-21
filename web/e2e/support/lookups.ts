import { type Page } from '@playwright/test';
import { headers } from './api';

/**
 * What a page asked of the API and what it refused (BR-AUTH-017): the specs of a lookup-only profile (the cashier) assert that no
 * request went to the chart's or the dimension screen's endpoints and that no answer was a 403.
 */
export interface ApiWatch {
  /** `METHOD /path` of every request to `/api`, in order. */
  readonly requests: string[];
  /** `STATUS METHOD /path` of every `/api` answer of 403. */
  readonly forbidden: string[];
  /** The requests to the chart and to the dimension screen's endpoints. */
  screenReads(): string[];
}

/** Starts watching [page]'s `/api` traffic. */
export function watchApi(page: Page): ApiWatch {
  const requests: string[] = [];
  const forbidden: string[] = [];
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.pathname.startsWith('/api/')) requests.push(`${request.method()} ${url.pathname}${url.search}`);
  });
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (url.pathname.startsWith('/api/') && response.status() === 403) {
      forbidden.push(`403 ${response.request().method()} ${url.pathname}${url.search}`);
    }
  });
  return {
    requests,
    forbidden,
    screenReads: () => requests.filter((line) => /^GET \/api\/v1\/(accounts|system-accounts|account-families|dimensions\/)/.test(line))
  };
}

/** The settings of an account a spec changes, as the account answers them. */
interface AccountSettingsJson {
  id: string;
  version: number;
  requireCostCenter: boolean;
  defaultCostCenter?: { id: string } | null;
}

/**
 * Sets an account's "Centro de costo" requirement and default (UC-COA-004) through the API as [page]'s user (`account.update`) and
 * answers what puts it back: the spec calls it in `finally`. [costCenterId] null clears the default.
 */
export async function setCostCenterSettings(
  page: Page,
  code: string,
  family: string,
  settings: { require: boolean; costCenterId: string | null }
): Promise<() => Promise<void>> {
  const read = async (): Promise<AccountSettingsJson> => {
    const items = (
      (await (await page.request.get(`/api/v1/accounts?family=${family}&size=200`)).json()) as {
        items: (AccountSettingsJson & { code: string })[];
      }
    ).items;
    const found = items.find((item) => item.code === code);
    if (!found) throw new Error(`account ${code} not found in ${family}`);
    return found;
  };
  const write = async (changes: { requireCostCenter: boolean; defaultCostCenterId: string | null }): Promise<void> => {
    const current = await read();
    const same =
      current.requireCostCenter === changes.requireCostCenter && (current.defaultCostCenter?.id ?? null) === changes.defaultCostCenterId;
    if (same) return;
    const answer = await page.request.patch(`/api/v1/accounts/${current.id}`, {
      data: changes,
      headers: await headers(page, { 'If-Match': `"${current.version}"` })
    });
    if (!answer.ok()) throw new Error(`setting ${code} answered ${answer.status()}: ${await answer.text()}`);
  };
  const before = await read();
  await write({ requireCostCenter: settings.require, defaultCostCenterId: settings.costCenterId });
  return () => write({ requireCostCenter: before.requireCostCenter, defaultCostCenterId: before.defaultCostCenter?.id ?? null });
}
