import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { CashSessionResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { ActionLock, type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  dialogSize,
  formatMoney
} from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { idFilterOf } from '../sale-rules';
import { CashSessionView } from './cash-session-view';
import { myOpenSessions } from './cash-choices';
import { OpenSessionDialog } from './open-session-dialog';
import { runFromTrigger } from '../run-from-trigger';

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
    PageHeaderComponent,
    ReasonComponent,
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
        <bba-reason [text]="otherBranchBlock()" />
        <bba-button
          variant="outlined"
          icon="history"
          data-testid="my-sessions"
          [label]="'sales.cash.desk.mySessions' | translate"
          (clicked)="mySessions()"
        />
        @if (load().state === 'ready' && sessions().length > 0) {
          <bba-button
            variant="outlined"
            icon="point_of_sale"
            data-testid="open-session"
            [label]="'sales.cash.open.another' | translate"
            [disabled]="otherBranchBlock() !== null || openLock.running()"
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
          >
            <bba-button
              variant="filled"
              icon="point_of_sale"
              data-testid="open-session"
              [label]="'sales.cash.open.action' | translate"
              [disabled]="openLock.running()"
              (clicked)="open()"
            />
          </bba-empty-state>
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
      gap: var(--space-2);
    }
    .branch {
      max-width: 24rem;
    }
  `
})
export class CashDeskPage implements OnInit {
  readonly sucursal = input<string | undefined>();

  private readonly api = inject(PosApi);
  private readonly dim = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  /** "Abrir caja", from the press until the sessions are read again (GEN-10). */
  protected readonly openLock = new ActionLock();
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
  /** The number of active branches where the user holds no open session (`null` until known). */
  private readonly branchesLeft = signal<number | null>(null);
  /** GAP-SALES-04: "Abrir caja en otra sucursal" says why it cannot be offered, instead of opening a dialog with no branch. */
  protected readonly otherBranchBlock = computed(() => (this.branchesLeft() === 0 ? 'sales.cash.open.noOtherBranch' : null));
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
      void this.countBranchesLeft();
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async countBranchesLeft(): Promise<void> {
    try {
      const held = new Set(this.sessions().map((session) => session.branch.id));
      const branches = (await loadDimensionOptions(this.dim)).branches;
      this.branchesLeft.set(branches.filter((branch) => !held.has(branch.value)).length);
    } catch {
      // Unknown: the button stays offered and the dialog says what is missing.
      this.branchesLeft.set(null);
    }
  }

  /** A session closed here (or in another tab) is no longer the cashier's open one: its page shows how it closed. */
  protected followed(session: CashSessionResponse): void {
    if (session.status !== 'ABIERTA') void this.router.navigate(['/ventas/caja', session.id]);
  }

  protected mySessions(): void {
    void this.router.navigate(['/ventas/caja/sesiones']);
  }

  protected async open(): Promise<void> {
    await runFromTrigger(this.openLock, async () => {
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
    });
  }
}
