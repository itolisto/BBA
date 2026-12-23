import { type ApiError, toApiError } from '@bba/core';
import { type ConfirmDialogService, type ConfirmOptions, formatDate, formatMoney } from '@bba/ui';
import { type Observable, firstValueFrom } from 'rxjs';

/** What a confirmed action of a document's page answered: the saved document, or the refusal the dialog said inline. */
export interface ActionAnswer<T> {
  readonly saved: T | null;
  readonly refused: ApiError | null;
}

export type ActionOptions<T> = Omit<ConfirmOptions, 'action' | 'errorParams' | 'refresh'> & {
  action: (reason: string) => Observable<T>;
  /** The page's read, run while the confirmation is still open so its old buttons are never pressed (GEN-10). */
  refresh: () => Promise<unknown>;
};

/**
 * Confirms and runs an action of a document's page (approve, reject, void): the confirmation runs the request and says a refusal
 * inline; the answer carries what the page needs afterwards (the saved document to show, or the refusal for an advice). A page
 * hands its read as `refresh`, and reads again itself when nothing was saved, so after a `412` or a `409` it shows what is stored now.
 */
export async function confirmAndRun<T>(
  confirm: ConfirmDialogService,
  options: ActionOptions<T>,
  refusalParams: (error: ApiError) => Record<string, unknown>
): Promise<ActionAnswer<T>> {
  const answer: { saved: T | null; refused: ApiError | null } = { saved: null, refused: null };
  const confirmed = await firstValueFrom(
    confirm.confirm({
      ...options,
      refresh: options.refresh,
      errorParams: refusalParams,
      action: async (reason) => {
        try {
          answer.saved = await firstValueFrom(options.action(reason));
          answer.refused = null;
        } catch (error) {
          answer.refused = toApiError(error);
          throw error;
        }
      }
    })
  );
  return confirmed ? answer : { saved: null, refused: answer.refused };
}

/** A refusal's params as its text shows them: cents as money, an ISO date as DD/MM/YYYY, a closed period as MM/YYYY. */
export function shapedParams(
  error: ApiError,
  moneyNames: readonly string[] = ['total', 'amount', 'balance', 'open']
): Record<string, unknown> {
  const params = { ...error.params } as Record<string, unknown>;
  for (const name of moneyNames) {
    if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
  }
  for (const [name, value] of Object.entries(params)) {
    if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) params[name] = formatDate(value);
  }
  if (error.code === 'JRN_PERIOD_CLOSED' && typeof params['month'] === 'number') {
    params['period'] = `${String(params['month']).padStart(2, '0')}/${String(params['year'] ?? '')}`;
  }
  return params;
}

/** Refusals of an approval whose advice the dialog cannot hold: said on the page once the dialog is closed. */
export const ADVISED_REFUSALS = ['JRN_PERIOD_CLOSED', 'JRN_PERIOD_MISSING'];
