/** "Lotes de nómina" (UC-PRL-050): the runs waiting for payment and the paid ones. */
export const BATCH_STATUSES = ['APROBADA', 'CERRADA', 'PAGADA'] as const;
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

/** Whether the batch waits for its payment: a closed run, or an approved fortnight advance (T-PRL P2), which "Pagar" opens (UC-PRL-026). */
export function isWaiting(status: string, kind: string = 'ORDINARIA'): boolean {
  return status === 'CERRADA' || (status === 'APROBADA' && kind === 'ANTICIPO');
}
