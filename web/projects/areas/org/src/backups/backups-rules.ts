/** The tone of an export's state tag (UC-ORG-006): being prepared is a warning, ready is success, failed is danger, expired is neutral. */
export function exportTone(status: string): 'warning' | 'success' | 'danger' | 'neutral' {
  switch (status) {
    case 'PENDING':
      return 'warning';
    case 'READY':
      return 'success';
    case 'FAILED':
      return 'danger';
    default:
      return 'neutral';
  }
}

/** Whether a page of exports holds one still being prepared: the page asks again while it does, and "Exportar datos" waits. */
export function hasPending(items: readonly { status: string }[]): boolean {
  return items.some((item) => item.status === 'PENDING');
}

/** A size as people read it: bytes, KB, MB or GB with at most one decimal, 1024-based (es-GT writes the decimal with a point). */
export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let value = bytes / 1024;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  return `${Math.round(value * 10) / 10} ${units[unit]}`;
}
