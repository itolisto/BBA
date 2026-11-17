import { Injectable, computed, inject, signal } from '@angular/core';
import { ResourceVersions } from '../http/resource-versions';
import type { MeResponse } from '@bba/api';

export type SessionStatus = 'unknown' | 'signedIn' | 'signedOut';

/**
 * Who is signed in, in memory only (UC-AUTH-001 step 11, UC-AUTH-004). The session itself is in httpOnly cookies the app never
 * reads (ADR-0006); the permissions only decide what the UI offers, every endpoint still decides on the server (BR-APR-005).
 */
@Injectable({ providedIn: 'root' })
export class SessionStore {
  private readonly versions = inject(ResourceVersions);
  private readonly state = signal<{ status: SessionStatus; me: MeResponse | null }>({ status: 'unknown', me: null });

  readonly status = computed(() => this.state().status);
  readonly me = computed(() => this.state().me);
  readonly permissions = computed(() => new Set(this.state().me?.permissions ?? []));

  can(permission: string): boolean {
    return this.permissions().has(permission);
  }

  signedIn(me: MeResponse): void {
    this.versions.clear();
    this.state.set({ status: 'signedIn', me });
  }

  signedOut(): void {
    this.versions.clear();
    this.state.set({ status: 'signedOut', me: null });
  }
}
