import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { ProfileResponse, UserResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { ActionLock, type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { userStatusTag } from '../user-status';
import { UserDialog, type UserDialogData, type UserDialogResult } from './user-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: UserResponse[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['name', '-name', 'email', '-email'] as const;
const STATUSES = ['ACTIVE', 'PENDING', 'INACTIVE'] as const;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * The company's users (UC-AUTH-005): by name, filtered by text, status and profile, all in the URL
 * (`?q=&estado=PENDING&perfil=<id>&orden=email&pagina=2`). Inviting, editing, resending an invitation and deactivating or
 * reactivating are offered by permission (UC-AUTH-007..009); deactivating and reactivating are in the edit dialog, and the caller's own has no "Desactivar" (BR-AUTH-009).
 */
@Component({
  selector: 'bba-users-page',
  imports: [
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './users-page.html',
  styleUrl: './users-page.scss'
})
export class UsersPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly perfil = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AuthApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly profiles = signal<ProfileResponse[]>([]);
  protected readonly acting = new ActionLock();
  protected readonly busy = signal<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly profile = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`auth.status.${value}`) as string
  }));
  protected readonly profileOptions = computed<SelectOption[]>(() => this.profiles().map((p) => ({ value: p.id, label: p.name })));
  protected readonly formatCount = formatCount;
  protected readonly formatInstant = formatInstant;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'name'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() => ((STATUSES as readonly string[]).includes(this.estado() ?? '') ? this.estado()! : null));
  protected readonly profileFilter = computed(() => (UUID.test(this.perfil() ?? '') ? this.perfil()! : null));
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter() || this.profileFilter()));
  protected readonly canInvite = computed(() => this.session.can('user.create') && this.session.can('profile.read'));
  protected readonly myId = computed(() => this.session.me()?.user.id ?? null);

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.profileFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.profile.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ perfil: value, pagina: null }));
    if (this.session.can('profile.read')) void this.loadProfiles();
  }

  private async loadProfiles(): Promise<void> {
    try {
      this.profiles.set((await firstValueFrom(this.api.listProfiles())).items);
      this.profile.setValue(this.profileFilter(), { emitEvent: false });
    } catch {
      this.profiles.set([]);
    }
  }

  protected tag(user: UserResponse) {
    return userStatusTag(user, new Date());
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'name' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.profile.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, perfil: null, pagina: null });
  }

  /** UC-AUTH-007 (no user) and UC-AUTH-008 (a user). */
  protected edit(user: UserResponse | null): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const data: UserDialogData = { profiles: this.profiles(), user, self: user?.id === this.myId() };
      const result = await firstValueFrom(
        this.dialog
          .open<UserDialog, UserDialogData, UserDialogResult>(UserDialog, { ...dialogSize('md'), data, autoFocus: 'first-tabbable' })
          .afterClosed()
      );
      if (!result) return;
      // Deactivating and reactivating live in the edit dialog, one step from the list (AUTH-07): the list asks first and does it.
      if ('toggleActive' in result) {
        await this.setActive(user!, result.toggleActive);
        return;
      }
      const saved = result;
      this.toast.success(user ? 'auth.users.saved' : 'auth.users.invited', { name: saved.name, email: saved.email });
      // UC-AUTH-007 step 9: the invited user shows in the list, whatever page it would fall on, so the list searches for it.
      if (!user) this.navigate({ q: saved.email, estado: null, perfil: null, pagina: null });
      else await this.reload();
    });
  }

  /** UC-AUTH-009. */
  protected async resend(user: UserResponse): Promise<void> {
    if (this.busy()) return;
    this.busy.set(user.id);
    try {
      await firstValueFrom(this.api.resendInvitation({ path: { id: user.id } }));
      this.toast.success('auth.users.resent', { email: user.email });
      await this.reload();
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      if (failure.code === 'VERSION_CONFLICT') await this.reload();
    } finally {
      this.busy.set(null);
    }
  }

  /** UC-AUTH-008 A1 (asks first) and A2. */
  protected async setActive(user: UserResponse, active: boolean): Promise<void> {
    if (this.busy()) return;
    if (!active) {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'auth.users.deactivateConfirm.title',
          message: 'auth.users.deactivateConfirm.message',
          params: { name: user.name },
          tone: 'warn',
          confirmLabel: 'auth.users.deactivateConfirm.confirm',
          icon: 'person_off',
          action: () => this.api.updateUser({ path: { id: user.id } }, { active: false }),
          refresh: () => this.reload()
        })
      );
      if (confirmed) this.toast.success('auth.users.deactivated', { name: user.name });
      return;
    }
    this.busy.set(user.id);
    try {
      await firstValueFrom(this.api.updateUser({ path: { id: user.id } }, { active: true }));
      this.toast.success('auth.users.reactivated', { name: user.name });
      await this.reload();
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      if (failure.code === 'VERSION_CONFLICT') await this.reload();
    } finally {
      this.busy.set(null);
    }
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listUsers({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(this.statusFilter() ? { status: [this.statusFilter() as 'ACTIVE' | 'PENDING' | 'INACTIVE'] } : {}),
            ...(this.profileFilter() ? { profileId: this.profileFilter()! } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation)
        this.load.set({
          state: 'ready',
          items: answer.items,
          hasNext: answer.page.hasNext,
          total: answer.page.total ?? answer.items.length
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
