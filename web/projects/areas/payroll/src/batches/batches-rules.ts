/**
 * "Lotes de nómina" (UC-PRL-050, RUN-1): the payment lots waiting and the paid ones, and the runs built before the lots that wait for
 * their one payment or were paid.
 */
export const BATCH_STATUSES = ['POR_PAGAR', 'PAGADO'] as const;
export type BatchStatus = (typeof BATCH_STATUSES)[number];

/** The columns the API sorts by (UC-PRL-050), its default being `-number`. */
export const BATCH_SORTS = ['number', 'periodStart'] as const;
export const DEFAULT_BATCH_SORT = '-number';

/** The sort the URL asks for, or the default when it is not one of the whitelisted columns (ascending or descending). */
export function batchSort(orden: string | null | undefined): string {
  if (!orden) return DEFAULT_BATCH_SORT;
  const field = orden.startsWith('-') ? orden.slice(1) : orden;
  return (BATCH_SORTS as readonly string[]).includes(field) ? orden : DEFAULT_BATCH_SORT;
}

/** The page the URL asks for: a positive whole number, else the first. */
export function batchPage(pagina: string | null | undefined): number {
  const page = Number(pagina);
  return Number.isInteger(page) && page >= 1 ? page : 1;
}

/** The years the filter offers: the current one and the three before it, newest first. */
export function batchYears(currentYear: number): number[] {
  return [0, 1, 2, 3].map((back) => currentYear - back);
}

/** Whether the batch waits for its payment, which "Pagar" opens on the run's page (UC-PRL-026). */
export function isWaiting(status: string): boolean {
  return status === 'POR_PAGAR';
}

/** The tone of a batch's status. */
export function batchTone(status: string): 'warning' | 'success' | 'neutral' {
  if (status === 'POR_PAGAR') return 'warning';
  return status === 'PAGADO' ? 'success' : 'neutral';
}

/** Where a row's number leads: the lot when it has one, else the run built before the lots (UC-PRL-074). */
export function batchRoute(batch: { lotId?: string | null; runId: string }): string[] {
  return batch.lotId ? ['/nomina/lotes', batch.lotId] : ['/nomina/planillas', batch.runId];
}

/** The number a row shows: the lot's (`LOT-2026-000001`), else the run's. */
export function batchNumber(batch: { lotNumber?: string | null; number: string }): string {
  return batch.lotNumber ?? batch.number;
}
