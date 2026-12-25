import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import type { SignInRequest, SignInResponse, SwitchRequest } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { Observable, firstValueFrom, tap } from 'rxjs';
import { PageLeave } from '../navigation/page-leave';
import { SessionStore } from './session.store';

export const SIGN_IN_PATH = '/ingresar';
const SESSION_CHANNEL = 'bba-session';
const COMPANY_SWITCHED = 'company-switched';

/** Only a path inside the app may be the place to return to after signing in; anything else goes home. */
export function safeReturnUrl(value: string | null | undefined): string {
  if (!value || !value.startsWith('/') || value.startsWith('//') || value.includes('\\') || value.startsWith(SIGN_IN_PATH)) return '/';
  return value;
}

@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly api = inject(AuthApi);
  private readonly store = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly pageLeave = inject(PageLeave);
  private watching = false;

  /**
   * Learns who is signed in when the app starts (UC-AUTH-004). A 401 has already been through one renewal (UC-AUTH-002) by the
   * interceptor; it also leaves the XSRF cookie the sign-in form needs (UC-AUTH-001, preconditions).
   */
  async start(): Promise<void> {
    if (!this.watching) {
      this.watching = true;
      this.watchCompanySwitch(() => {
        if (this.store.status() !== 'signedIn') return;
        // No question, and no browser prompt: staying would work in the new company from the old one's screen.
        this.pageLeave.release();
        location.assign('/');
      });
    }
    try {
      this.store.signedIn(await firstValueFrom(this.api.getMe()));
    } catch (error) {
      this.store.signedOut();
      if (!(error instanceof HttpErrorResponse) || error.status !== 401) console.error('the session could not be read', error);
    }
  }

  signIn(request: SignInRequest): Observable<SignInResponse> {
    // write-lock-ignore: not a button; the sign-in and invitation pages, the only callers, lock their own button until the next screen.
    return this.api.signIn(request).pipe(
      tap((response) => {
        if (response.status === 'SIGNED_IN' && response.me) this.store.signedIn(response.me);
      })
    );
  }

  /**
   * UC-AUTH-020: moves the session to another company of the person, typing the password again (BR-AUTH-014). The caller reloads the
   * app at `/` once it resolves: the old company's screens, versions and drafts must not survive; the other tabs are told to do the same.
   */
  async switchCompany(request: SwitchRequest): Promise<void> {
    // write-lock-ignore: not a button; the change-company dialog, the only caller, stays locked from the first press until it closes.
    const response = await firstValueFrom(this.api.switchCompany(request));
    if (response.status === 'SIGNED_IN' && response.me) this.store.signedIn(response.me);
    if (typeof BroadcastChannel !== 'undefined') {
      const channel = new BroadcastChannel(SESSION_CHANNEL);
      channel.postMessage(COMPANY_SWITCHED);
      channel.close();
    }
  }

  /**
   * The other tabs of the app share the cookies, so a switch made in one makes them reload at `/` (a stale tab would write into the
   * new company with the old one's screen). A browser without `BroadcastChannel` falls back to its next `/me`.
   */
  watchCompanySwitch(reload: () => void): void {
    if (typeof BroadcastChannel === 'undefined') return;
    const channel = new BroadcastChannel(SESSION_CHANNEL);
    channel.onmessage = (event) => {
      if (event.data === COMPANY_SWITCHED) reload();
    };
  }

  /** UC-AUTH-003: whatever the server answers, the in-memory user is dropped and the sign-in screen shown. */
  async signOut(): Promise<void> {
    try {
      // write-lock-ignore: not a button; the shell's "Cerrar sesión", the only caller, stays loading until the sign-in screen shows.
      await firstValueFrom(this.api.signOut());
    } catch (error) {
      console.error('sign-out failed on the server', error);
    }
    this.store.signedOut();
    await this.router.navigateByUrl(SIGN_IN_PATH);
  }

  /** The session could not be renewed: back to sign-in, remembering where the user was (UC-AUTH-002, error flows). */
  async lost(): Promise<void> {
    const wasSignedIn = this.store.status() === 'signedIn';
    this.store.signedOut();
    if (!wasSignedIn) return;
    const current = this.router.url;
    await this.router.navigate([SIGN_IN_PATH], { queryParams: { volver: safeReturnUrl(current) } });
  }
}
