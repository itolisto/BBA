import type { ApiError } from '@bba/core';
import type { BudgetSegmentItem } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { formatMoney } from '@bba/ui';

/** A segment's states (BR-REP-030, BR-REP-031). */
export type SegmentStatus = BudgetSegmentItem['status'];
export type SegmentKind = BudgetSegmentItem['kind'];

export const SEGMENT_STATUSES: readonly SegmentStatus[] = ['BORRADOR', 'EN_APROBACION', 'APROBADA', 'DESCARTADA'];
export const SEGMENT_KINDS: readonly SegmentKind[] = ['INICIAL', 'AJUSTE'];

/** The tone of each state (components.md, "Status tone table"): the one in approval waits for someone, the approved one is merged. */
export const SEGMENT_TONE: Record<SegmentStatus, StatusTone> = {
  BORRADOR: 'neutral',
  EN_APROBACION: 'warning',
  APROBADA: 'success',
  DESCARTADA: 'neutral'
};

/** A segment's scope: 1 to 300 characters, one line (UC-REP-034). */
export const SCOPE_LENGTH = 300;

/** A rejection's reason: 5 to 500 characters (UC-REP-038). */
export const SEGMENT_REJECT_LENGTH = 500;

/** The route of a segment's page. */
export const segmentRoute = (id: string): string[] => ['/reportes/segmentos-presupuestarios', id];

/** A cell shown as one text: its account and its dimensions, "Sin asignar" for an empty one. */
export function cellText(
  account: { code: string; name: string },
  costCenter: { code: string } | null | undefined,
  businessLine: { code: string } | null | undefined,
  unassigned: string
): string {
  return `${account.code} ${account.name} · ${costCenter?.code ?? unassigned} · ${businessLine?.code ?? unassigned}`;
}

/**
 * The params a refusal's text is translated with: the amounts the API sends in cents (`amount`, `floor`, `annual`, `sum`) as money,
 * the month (1 to 12) as its name, and the cell the API names (`accountId`) as text when the page knows it (UC-REP-037 E4).
 */
export function refusalParams(
  failure: ApiError,
  monthName: (month: number) => string,
  cellOf: (accountId: string, costCenterId: string | null, businessLineId: string | null) => string | null
): Record<string, unknown> {
  const params: Record<string, unknown> = { ...failure.params };
  for (const amount of ['amount', 'floor', 'annual', 'sum'] as const) {
    if (typeof params[amount] === 'number') params[amount] = formatMoney(params[amount] as number);
  }
  if (typeof params['month'] === 'number') params['month'] = monthName(params['month'] as number);
  const accountId = typeof params['accountId'] === 'string' ? (params['accountId'] as string) : null;
  params['cell'] = accountId
    ? (cellOf(
        accountId,
        (params['costCenterId'] as string | undefined) ?? null,
        (params['businessLineId'] as string | undefined) ?? null
      ) ?? '—')
    : '—';
  return params;
}
