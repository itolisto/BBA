import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { CashSessionResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  dialogSize,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { idFilterOf } from '../sale-rules';
import { CashSessionView } from './cash-session-view';
import { myOpenSessions } from './cash-choices';
import { OpenSessionDialog } from './open-session-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; sessions: CashSessionResponse[] };

/**
 * "Caja" (`/ventas/caja`, menu "Ventas" for `cash.operate`): the cashier's own open session with everything UC-POS-002 shows and its
 * actions ("Registrar depósito", "Cerrar caja / arqueo"); with none, "Abrir caja" (UC-POS-003) and nothing else; with sessions open
 * at several branches, "Sucursal" chooses among them (`?sucursal=` keeps the choice over a reload). "Mis sesiones" lists the
 * cashier's sessions, open and closed (UC-POS-001 A2).
 */
@Component({
  selector: 'bba-cash-desk-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    CashSessionView,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.cash.desk.title' | translate" [subtitle]="'sales.cash.desk.subtitle' | translate">
      <div actions class="header-actions">
        <a class="link" data-testid="my-sessions" routerLink="/ventas/caja/sesiones">{{ 'sales.cash.desk.mySessions' | translate }}</a>
        @if (load().state === 'ready') {
          <bba-button
            [variant]="sessions().length === 0 ? 'filled' : 'outlined'"
            icon="point_of_sale"
            data-testid="open-session"
            [label]="(sessions().length === 0 ? 'sales.cash.open.action' : 'sales.cash.open.another') | translate"
            (clicked)="open()"
          />
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.cash.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (sessions().length === 0) {
          <bba-empty-state
            icon="point_of_sale"
            data-testid="no-open-session"
            [title]="'sales.cash.desk.emptyTitle' | translate"
            [body]="'sales.cash.desk.emptyBody' | translate"
          />
        } @else {
          @if (sessions().length > 1) {
            <bba-select
              class="branch"
              data-testid="desk-branch"
              [label]="'sales.cash.branch' | translate"
              [control]="branch"
              [options]="branchOptions()"
            />
          }
          @if (current(); as session) {
            <bba-cash-session-view mode="desk" [sessionId]="session.id" (changed)="followed($event)" />
          }
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .branch {
      max-width: 24rem;
    }
  `
})
export class CashDeskPage implements OnInit {
  readonly sucursal = input<string | undefined>();

  private readonly api = inject(PosApi);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly sessions = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.sessions : [];
  });
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.sessions().map((session) => ({
      value: session.branch.id,
      label: `${session.branch.code} ${session.branch.name} · ${session.number}`
    }))
  );
  private readonly chosen = signal<string | null>(null);
  protected readonly current = computed(() => {
    const sessions = this.sessions();
    const wanted = this.chosen() ?? idFilterOf(this.sucursal());
    return sessions.find((session) => session.branch.id === wanted) ?? sessions[0] ?? null;
  });

  ngOnInit(): void {
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.chosen.set(value);
      void this.router.navigate([], { queryParams: { sucursal: value }, queryParamsHandling: 'merge', replaceUrl: true });
    });
    void this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', sessions: await myOpenSessions(this.api) });
      this.branch.setValue(this.current()?.branch.id ?? null, { emitEvent: false });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A session closed here (or in another tab) is no longer the cashier's open one: its page shows how it closed. */
  protected followed(session: CashSessionResponse): void {
    if (session.status !== 'ABIERTA') void this.router.navigate(['/ventas/caja', session.id]);
  }

  protected async open(): Promise<void> {
    const opened = await firstValueFrom(
      this.dialog.open<OpenSessionDialog, null, CashSessionResponse>(OpenSessionDialog, { ...dialogSize('sm'), data: null }).afterClosed()
    );
    if (!opened) {
      await this.reload();
      return;
    }
    this.toast.success('sales.cash.open.done', { number: opened.number, float: formatMoney(opened.openingFloat) });
    this.chosen.set(opened.branch.id);
    await this.reload();
    this.branch.setValue(opened.branch.id, { emitEvent: false });
  }
}
