import type { LedgerBlock } from '@bba/api';

const CODE = /^[0-9]{1,9}$/;

/** What the API would refuse in a range of codes (UC-FIN-010 E1), so the screen can say it instead of asking. */
export function codesProblem(accountFrom: string, accountTo: string): 'invalid' | 'order' | null {
  if ((accountFrom && !CODE.test(accountFrom)) || (accountTo && !CODE.test(accountTo))) return 'invalid';
  if (accountFrom && accountTo && accountFrom > accountTo && !accountFrom.startsWith(accountTo)) return 'order';
  return null;
}

/** The lines a book on screen holds, each opening-only block counting one, as the API's pages count them. */
export function bookRows(blocks: readonly LedgerBlock[]): number {
  return blocks.reduce((rows, block) => rows + Math.max(1, block.lines.length), 0);
}
