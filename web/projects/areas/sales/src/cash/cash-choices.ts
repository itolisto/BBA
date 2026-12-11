import type { CashSessionResponse, CashTerminalResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { firstValueFrom } from 'rxjs';

/** The largest page UC-POS-001 answers; a person holds one open session per branch (BR-POS-001), far fewer. */
const PAGE_SIZE = 200;

/**
 * The user's own open cash sessions (UC-POS-001 with `mine=true&status=ABIERTA`), one per branch at most (BR-POS-001), newest first:
 * "Caja", the counter, "Nueva factura" and "Registrar cobro" read them to propose the branch and to say when a session is missing
 * (BR-POS-004). A user without `cash.operate` holds none.
 */
export async function myOpenSessions(api: PosApi): Promise<CashSessionResponse[]> {
  const answer = await firstValueFrom(api.listCashSessions({ query: { mine: true, status: ['ABIERTA'], size: PAGE_SIZE } }));
  return answer.items;
}

/** The branch of the user's last session, open or closed: the one "Abrir caja" proposes (UC-POS-003 step 1). */
export async function lastSessionBranch(api: PosApi): Promise<string | null> {
  const answer = await firstValueFrom(api.listCashSessions({ query: { mine: true, size: 1 } }));
  return answer.items[0]?.branch.id ?? null;
}

/** Slice 15b (UC-POS-012 A1, BR-POS-010): the active terminals of [branch] no open session holds, by code; "Abrir caja" offers them. */
export async function freeTerminals(api: PosApi, branch: string): Promise<CashTerminalResponse[]> {
  const answer = await firstValueFrom(
    api.listCashTerminals({ query: { branchId: branch, status: ['ACTIVA'], free: true, size: PAGE_SIZE } })
  );
  return answer.items;
}
