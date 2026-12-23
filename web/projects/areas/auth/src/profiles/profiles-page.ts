import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { Router } from '@angular/router';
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
  InfoTipComponent,
  ReasonComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACTIONS, RESOURCES } from '../permission-groups';
import { permissionMatrix } from '../permission-matrix';
import { ProfileDialog, type ProfileDialogData } from './profile-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ProfileResponse[] };

/**
 * "Perfiles y permisos" (UC-AUTH-014): one card per profile, with its users, and under them the profiles side by side: one row per
 * thing a permission applies to, grouped by area of work, one column per profile (AUTH-06), filtered by text (`?q=`). The seeded
 * profiles never change; with `profile.update` a profile can be copied (UC-AUTH-016) and a copy edited, deactivated and reactivated
 * (UC-AUTH-017..019, BR-AUTH-012). Codes show only to who audits the controls: the profile's and each resource's, in a "Código" column
 * (UX-6).
 */
@Component({
  selector: 'bba-profiles-page',
  imports: [
    CardComponent,
    ButtonComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    ReasonComponent,
    SearchComponent,
    TableComponent,
    TranslatePipe
  ],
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
        <p class="text-secondary intro">
          {{ 'auth.profiles.intro' | translate }}
          <bba-info-tip text="auth.profiles.originTip" [topic]="'auth.profiles.originTopic' | translate" />
        </p>
        <div class="cards">
          @for (profile of $any(load()).items; track profile.id) {
            <bba-card [heading]="profile.name" [attr.data-profile]="profile.code">
              <span meta class="text-secondary">
                @if (codes) {
                  <span class="mono" data-testid="profile-code">{{ profile.code }}</span> ·
                }
                {{ 'auth.profiles.users' | translate: { count: formatCount(profile.userCount) } }} ·
                {{ 'auth.profiles.matrix.permissions' | translate: { count: formatCount(profile.permissions.length) } }}
              </span>
              <div class="tags">
                <bba-status-tag
                  [tone]="profile.origin === 'CUSTOM' ? 'accent' : 'neutral'"
                  [label]="'auth.profiles.origin.' + profile.origin | translate"
                />
                @if (!profile.active) {
                  <bba-status-tag tone="warning" [label]="'auth.profiles.inactive' | translate" />
                }
              </div>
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
                      <bba-reason
                        data-testid="deactivate-reason"
                        [text]="
                          profile.userCount === 0
                            ? null
                            : profile.userCount === 1
                              ? 'auth.profiles.deactivateBlockedOne'
                              : 'auth.profiles.deactivateBlocked'
                        "
                        [params]="{ count: formatCount(profile.userCount) }"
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

        <section class="matrix" data-testid="permission-matrix">
          <div class="matrix-head">
            <h2 class="matrix-title">
              {{ 'auth.profiles.matrix.title' | translate }}
              <bba-info-tip text="auth.profiles.matrix.tip" [topic]="'auth.profiles.matrix.tipTopic' | translate" />
            </h2>
            <bba-search
              class="matrix-search"
              [label]="'auth.profiles.matrix.search' | translate"
              [value]="q() ?? ''"
              (valueChange)="search($event)"
            />
          </div>
          @if (matrix().length === 0) {
            <bba-empty-state variant="filtered" (clearFilters)="search('')" />
          } @else {
            <bba-table [label]="'auth.profiles.matrix.title' | translate" [stickyFirstColumn]="true">
              <thead>
                <tr>
                  <th scope="col">{{ 'auth.profiles.matrix.resource' | translate }}</th>
                  @if (codes) {
                    <th scope="col">{{ 'auth.profiles.matrix.code' | translate }}</th>
                  }
                  @for (profile of $any(load()).items; track profile.id) {
                    <th scope="col" [attr.data-profile]="profile.code">{{ profile.name }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (area of matrix(); track area.area) {
                  <tr class="area-row" [attr.data-area]="area.area">
                    <th scope="colgroup" [attr.colspan]="columns()">{{ 'auth.profiles.area.' + area.area | translate }}</th>
                  </tr>
                  @for (row of area.rows; track row.resource) {
                    <tr [attr.data-resource]="row.resource">
                      <th scope="row">{{ resourceLabel(row.resource) }}</th>
                      @if (codes) {
                        <td class="mono">{{ row.resource }}</td>
                      }
                      @for (cell of row.cells; track $index) {
                        <td [attr.data-profile]="$any(load()).items[$index].code" [attr.data-resource]="row.resource">
                          @if (cell.length === 0) {
                            <span class="text-secondary" aria-hidden="true">—</span>
                            <span class="sr-only">{{ 'auth.profiles.matrix.noneHeldSr' | translate }}</span>
                          } @else {
                            {{ actionList(cell) }}
                          }
                        </td>
                      }
                    </tr>
                  }
                }
              </tbody>
            </bba-table>
          }
        </section>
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
      align-items: center;
      gap: var(--space-2);
    }
    .tags {
      margin-top: var(--space-2);
    }
    .cards {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 18rem), 1fr));
      gap: var(--space-4);
    }
    .matrix {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .matrix-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .matrix-title {
      margin: 0;
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .matrix-search {
      flex: 0 1 20rem;
    }
    .area-row th {
      background: var(--bg-sunken);
      font-weight: var(--font-weight-semibold);
      text-align: start;
    }
  `
})
export class ProfilesPage implements OnInit {
  /** The text the matrix is cut to (`?q=`): a resource's name or, for who sees codes, its code. */
  readonly q = input<string | undefined>();

  private readonly api = inject(AuthApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);
  protected readonly canUpdate = () => this.session.can('profile.update');
  protected readonly busy = signal<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly formatCount = formatCount;
  /** Codes are for who audits the controls: the holders of `approval_plan.read` (the auditor and the administrator), UX-6. */
  protected readonly codes = this.session.can('approval_plan.read');
  protected readonly matrix = computed(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    const wanted = fold(this.q() ?? '');
    return permissionMatrix(
      load.items,
      (resource) => wanted === '' || fold(this.resourceLabel(resource)).includes(wanted) || (this.codes && resource.includes(wanted))
    );
  });
  protected readonly columns = computed(() => {
    const load = this.load();
    return 1 + (this.codes ? 1 : 0) + (load.state === 'ready' ? load.items.length : 0);
  });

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

  /** A cell's actions in words: "Ver · Crear". */
  protected actionList(actions: readonly string[]): string {
    return actions.map((action) => this.actionLabel(action)).join(' · ');
  }

  protected search(text: string): void {
    void this.router.navigate([], { queryParams: { q: text === '' ? null : text.slice(0, 50) }, queryParamsHandling: 'merge' });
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
        action: () => this.api.deactivateProfile({ path: { id: profile.id } }),
        refresh: () => this.reload()
      })
    );
    if (confirmed) this.toast.success('auth.profiles.deactivated', { name: profile.name });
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
        items: answer.items
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}

/** Lower case and no accents, so "catalogo" finds "Catálogo". */
const fold = (text: string): string =>
  text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .trim();

const KNOWN_RESOURCES = new Set<string>(RESOURCES);
const KNOWN_ACTIONS = new Set<string>(ACTIONS);
