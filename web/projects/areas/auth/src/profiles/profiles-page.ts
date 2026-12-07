import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import type { ProfileResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { type ApiError, toApiError } from '@bba/core';
import { CardComponent, EmptyStateComponent, ErrorStateComponent, SpinnerComponent, formatCount } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACTIONS, type PermissionGroup, RESOURCES, groupPermissions } from '../permission-groups';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: (ProfileResponse & { groups: PermissionGroup[] })[] };

/**
 * "Perfiles y permisos" (UC-AUTH-014): one card per profile, read only (a company assigns profiles and does not edit them,
 * decided 2026-11-20), with its users and what it grants, grouped by what it applies to.
 */
@Component({
  selector: 'bba-profiles-page',
  imports: [CardComponent, SpinnerComponent, ErrorStateComponent, EmptyStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'auth.profiles.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <p class="text-secondary intro">{{ 'auth.profiles.intro' | translate }}</p>
        <div class="cards">
          @for (profile of $any(load()).items; track profile.id) {
            <bba-card [heading]="profile.name" [attr.data-profile]="profile.code">
              <span meta class="text-secondary"
                ><span class="mono">{{ profile.code }}</span> ·
                {{ 'auth.profiles.users' | translate: { count: formatCount(profile.userCount) } }}</span
              >
              @if (profile.groups.length === 0) {
                <p class="text-secondary">{{ 'auth.profiles.none' | translate }}</p>
              } @else {
                <dl class="groups">
                  @for (group of profile.groups; track group.resource) {
                    <div class="group">
                      <dt>{{ resourceKey(group.resource) | translate }}</dt>
                      <dd>
                        @for (action of group.actions; track action) {
                          <span class="action">{{ actionKey(action) | translate }}</span>
                        }
                      </dd>
                    </div>
                  }
                </dl>
              }
            </bba-card>
          }
        </div>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .intro {
      margin: 0;
    }
    .cards {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 20rem), 1fr));
      gap: var(--space-4);
    }
    .groups {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: 0;
    }
    .group dt {
      font-weight: var(--font-weight-semibold);
    }
    .group dd {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
      margin: var(--space-1) 0 0;
    }
    .action {
      padding: 0 var(--space-2);
      border: 1px solid var(--border);
      border-radius: var(--radius-sm);
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
  `
})
export class ProfilesPage implements OnInit {
  private readonly api = inject(AuthApi);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly formatCount = formatCount;

  ngOnInit(): void {
    void this.reload();
  }

  /** A known resource has a label; an unknown one shows its raw code (web/CLAUDE.md, i18n). */
  protected resourceKey(code: string): string {
    return KNOWN_RESOURCES.has(code) ? `auth.resources.${code}` : code;
  }

  protected actionKey(code: string): string {
    return KNOWN_ACTIONS.has(code) ? `auth.actions.${code}` : code;
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listProfiles());
      this.load.set({
        state: 'ready',
        items: answer.items.map((profile) => ({ ...profile, groups: groupPermissions(profile.permissions) }))
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}

const KNOWN_RESOURCES = new Set<string>(RESOURCES);
const KNOWN_ACTIONS = new Set<string>(ACTIONS);
