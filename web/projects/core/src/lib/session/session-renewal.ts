import { HttpContextToken, HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { AuthApi } from '@bba/api/auth';
import { Observable, catchError, defer, finalize, firstValueFrom, from, of, shareReplay, switchMap, throwError } from 'rxjs';
import { toApiError } from '../errors/api-error';
import { withTextBody } from '../http/file-download';
import { SessionService } from './session.service';

/** Marks a request repeated after a renewal, so a second 401 is final. */
const REPEATED = new HttpContextToken<boolean>(() => false);

const LOCK = 'bba-session-renewal';
const RENEWED_AT = 'bba.session.renewedAt';

function readRenewedAt(): number {
  try {
    return Number(localStorage.getItem(RENEWED_AT) ?? 0);
  } catch {
    return 0;
  }
}

function writeRenewedAt(value: number): void {
  try {
    localStorage.setItem(RENEWED_AT, String(value));
  } catch {
    // Storage unavailable: the other tabs renew on their own, at the cost of one extra call.
  }
}

/**
 * One renewal of the session for every request that got a 401 at the same time (UC-AUTH-002). The cookies are shared by all tabs,
 * so the renewal runs under a browser-wide lock (Web Locks API, A1): a tab that waited finds that another tab renewed after its
 * request was sent, and repeats the request without calling the endpoint. Only a timestamp is stored, never a token.
 */
@Injectable({ providedIn: 'root' })
export class SessionRenewal {
  private readonly api = inject(AuthApi);
  private readonly session = inject(SessionService);
  private running: Observable<void> | null = null;

  renew(sentAt: number): Observable<void> {
    this.running ??= defer(() => from(this.underLock(sentAt))).pipe(
      finalize(() => (this.running = null)),
      shareReplay({ bufferSize: 1, refCount: false })
    );
    return this.running;
  }

  private async underLock(sentAt: number): Promise<void> {
    // `waited`: another tab held the lock, so it was renewing the session for every tab; this one only repeats its requests. The
    // stored time alone is not enough: a write to localStorage reaches another tab with a delay, so a tab that read it right after
    // the lock was released could renew a second time (TC-AUTH-002-12, found 2026-11-20).
    const run = async (waited: boolean): Promise<void> => {
      if (waited || readRenewedAt() > sentAt) return;
      try {
        // write-lock-ignore: no button; one renewal at a time, shared by every request of the tab and locked across tabs.
        await firstValueFrom(this.api.refreshSession());
      } catch (error) {
        await this.session.lost();
        throw error;
      }
      writeRenewedAt(Date.now());
    };
    if (typeof navigator !== 'undefined' && navigator.locks) {
      const ran = await navigator.locks.request(LOCK, { ifAvailable: true }, async (lock) => {
        if (!lock) return false;
        await run(false);
        return true;
      });
      if (!ran) await navigator.locks.request(LOCK, () => run(true));
    } else {
      await run(false);
    }
  }
}

/** A request that can be repeated after a renewal: not one of the sign-in calls, and not already a repetition. */
function renewable(request: HttpRequest<unknown>, error: unknown): boolean {
  if (!(error instanceof HttpErrorResponse) || error.status !== 401) return false;
  if (request.context.get(REPEATED) || request.url.includes('/api/v1/auth/')) return false;
  return toApiError(error).code === 'AUTH_UNAUTHENTICATED';
}

const isBlobError = (error: unknown): boolean =>
  error instanceof HttpErrorResponse && error.status === 401 && typeof Blob !== 'undefined' && error.error instanceof Blob;

export const sessionRenewalInterceptor: HttpInterceptorFn = (request, next) => {
  const renewal = inject(SessionRenewal);
  const sentAt = Date.now();
  return next(request).pipe(
    catchError((error: unknown) =>
      // A download asks for a Blob, so its 401 carries the error envelope as one: it is read before the code can be looked at.
      (isBlobError(error) ? from(withTextBody(error)) : of(error)).pipe(
        switchMap((readable) => {
          if (!renewable(request, readable)) return throwError(() => error);
          return renewal.renew(sentAt).pipe(
            catchError(() => throwError(() => error)),
            switchMap(() => next(request.clone({ context: request.context.set(REPEATED, true) })))
          );
        })
      )
    )
  );
};
