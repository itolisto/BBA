/** The reports of slice 20g: the salary book (UC-PRL-033), the month's IGSS payroll (UC-PRL-034), the ISR withheld in a month (UC-PRL-035) and an employee's yearly certificate (UC-PRL-044). */
export const REPORT_KINDS = ['SALARY_BOOK', 'IGSS', 'ISR', 'CERTIFICATE'] as const;
export type ReportKind = (typeof REPORT_KINDS)[number];

/** The last [count] years up to [today]'s (an ISO date), newest first, as text. */
export function yearChoices(today: string, count = 6): string[] {
  const year = Number(today.slice(0, 4));
  return Array.from({ length: count }, (_, back) => String(year - back));
}
