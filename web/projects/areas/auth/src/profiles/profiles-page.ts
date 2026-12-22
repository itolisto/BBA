import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { ProfileResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  dialogSize,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACTIONS, type PermissionGroup, RESOURCES, groupPermissions } from '../permission-groups';
import { ProfileDialog, type ProfileDialogData } from './profile-dialog';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: (ProfileResponse & { groups: PermissionGroup[] })[] };

/**
 * "Perfiles y permisos" (UC-AUTH-014): one card per profile, with its users and what it grants, grouped by what it applies to.
 * The seeded profiles never change; with `profile.update` a profile can be copied (UC-AUTH-016) and a copy edited, deactivated
 * and reactivated (UC-AUTH-017..019, BR-AUTH-012).
 */
@Component({
  selector: 'bba-profiles-page',
  imports: [CardComponent, ButtonComponent, StatusTagComponent, SpinnerComponent, ErrorStateComponent, EmptyStateComponent, TranslatePipe],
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
              <div class="tags">
                <bba-status-tag
                  [tone]="profile.origin === 'CUSTOM' ? 'accent' : 'neutral'"
                  [label]="'auth.profiles.origin.' + profile.origin | translate"
                />
                @if (!profile.active) {
                  <bba-status-tag tone="warning" [label]="'auth.profiles.inactive' | translate" />
                }
              </div>
              @if (profile.groups.length === 0) {
                <p class="text-secondary">{{ 'auth.profiles.none' | translate }}</p>
              } @else {
                <dl class="groups">
                  @for (group of profile.groups; track group.resource) {
                    <div class="group">
                      <dt>{{ resourceLabel(group.resource) }}</dt>
                      <dd>
                        @for (action of group.actions; track action) {
                          <span class="action">{{ actionLabel(action) }}</span>
                        }
                      </dd>
                    </div>
                  }
                </dl>
              }
              @if (canUpdate()) {
                <div footer class="actions">
                  @if (profile.active) {
                    <bba-button
                      size="sm"
                      icon="add"
                      data-testid="copy-profile"
                      [label]="'auth.profiles.copy' | translate"
                      [disabled]="!!busy()"
                      (clicked)="copy(profile)"
                    />
                  }
                  @if (profile.origin === 'CUSTOM') {
                    <bba-button
                      size="sm"
                      icon="edit"
                      data-testid="edit-profile"
                      [label]="'auth.profiles.edit' | translate"
                      [disabled]="!!busy()"
                      (clicked)="edit(profile)"
                    />
                    @if (profile.active) {
                      <bba-button
                        size="sm"
                        variant="text"
                        icon="block"
                        data-testid="deactivate-profile"
                        [label]="'auth.profiles.deactivate' | translate"
                        [disabled]="!!busy() || profile.userCount > 0"
                        (clicked)="deactivate(profile)"
                      />
                    } @else {
                      <bba-button
                        size="sm"
                        variant="text"
                        icon="check_circle"
                        data-testid="reactivate-profile"
                        [label]="'auth.profiles.reactivate' | translate"
                        [disabled]="!!busy()"
                        (clicked)="reactivate(profile)"
                      />
                    }
                  }
                </div>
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
    .tags,
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .tags {
      margin-top: var(--space-2);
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
  private readonly translate = inject(TranslateService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);
  protected readonly canUpdate = () => this.session.can('profile.update');
  protected readonly busy = signal<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly formatCount = formatCount;

  ngOnInit(): void {
    void this.reload();
  }

  /** A known resource has a label; an unknown code is shown as it is, never through translate (a code equal to a namespace would draw an object). */
  protected resourceLabel(code: string): string {
    return KNOWN_RESOURCES.has(code) ? this.translate.instant(`auth.resources.${code}`) : code;
  }

  protected actionLabel(code: string): string {
    return KNOWN_ACTIONS.has(code) ? this.translate.instant(`auth.actions.${code}`) : code;
  }

  /** UC-AUTH-016: a copy of [source] under a code and a name; the copy then opens for its codes. */
  protected async copy(source: ProfileResponse): Promise<void> {
    const saved = await this.open({ mode: 'copy', source });
    if (!saved) return;
    this.toast.success('auth.profiles.copied', { name: saved.name });
    await this.reload();
    await this.edit(saved);
  }

  /** UC-AUTH-017. */
  protected async edit(profile: ProfileResponse): Promise<void> {
    const saved = await this.open({ mode: 'edit', profile });
    if (!saved) {
      // A dialog that closed with no result may have met a newer version (412): show what is stored.
      await this.reload();
      return;
    }
    this.toast.success('auth.profiles.saved', { name: saved.name });
    await this.reload();
  }

  /** UC-AUTH-018: asks first; a profile some active user holds is refused by the server too. */
  protected async deactivate(profile: ProfileResponse): Promise<void> {
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'auth.profiles.deactivateConfirm.title',
        message: 'auth.profiles.deactivateConfirm.message',
        params: { name: profile.name },
        tone: 'warn',
        confirmLabel: 'auth.profiles.deactivateConfirm.confirm',
        icon: 'block',
        action: () => this.api.deactivateProfile({ path: { id: profile.id } })
      })
    );
    if (!confirmed) return;
    this.toast.success('auth.profiles.deactivated', { name: profile.name });
    await this.reload();
  }

  /** UC-AUTH-019. */
  protected async reactivate(profile: ProfileResponse): Promise<void> {
    if (this.busy()) return;
    this.busy.set(profile.id);
    try {
      await firstValueFrom(this.api.reactivateProfile({ path: { id: profile.id } }));
      this.toast.success('auth.profiles.reactivated', { name: profile.name });
      await this.reload();
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      if (failure.code === 'VERSION_CONFLICT') await this.reload();
    } finally {
      this.busy.set(null);
    }
  }

  private open(data: ProfileDialogData): Promise<ProfileResponse | undefined> {
    return firstValueFrom(
      this.dialog
        .open<ProfileDialog, ProfileDialogData, ProfileResponse>(ProfileDialog, { ...dialogSize('lg'), data, autoFocus: 'first-tabbable' })
        .afterClosed()
    );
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
