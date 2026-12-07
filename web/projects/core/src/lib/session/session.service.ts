import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import type { SignInRequest, SignInResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { Observable, firstValueFrom, tap } from 'rxjs';
import { SessionStore } from './session.store';

export const SIGN_IN_PATH = '/ingresar';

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

  /**
   * Learns who is signed in when the app starts (UC-AUTH-004). A 401 has already been through one renewal (UC-AUTH-002) by the
   * interceptor; it also leaves the XSRF cookie the sign-in form needs (UC-AUTH-001, preconditions).
   */
  async start(): Promise<void> {
    try {
      this.store.signedIn(await firstValueFrom(this.api.getMe()));
    } catch (error) {
      this.store.signedOut();
      if (!(error instanceof HttpErrorResponse) || error.status !== 401) console.error('the session could not be read', error);
    }
  }

  signIn(request: SignInRequest): Observable<SignInResponse> {
    return this.api.signIn(request).pipe(
      tap((response) => {
        if (response.status === 'SIGNED_IN' && response.me) this.store.signedIn(response.me);
      })
    );
  }

  /** UC-AUTH-003: whatever the server answers, the in-memory user is dropped and the sign-in screen shown. */
  async signOut(): Promise<void> {
    try {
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
