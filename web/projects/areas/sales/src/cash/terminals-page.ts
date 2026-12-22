import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuContent, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { RouterLink } from '@angular/router';
import type { CashTerminalResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize
} from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CASH_TERMINAL_TONE } from '../cash-rules';
import { TerminalDialog, type TerminalDialogData } from './terminal-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CashTerminalResponse[] };

/** UC-POS-012 answers at most 200 a page; a company has a few terminals per branch. */
const PAGE_SIZE = 200;

/**
 * "Cajas" (slice 15b, D8; UC-POS-012..014, `cash.configure`): the company's cash terminals by code, filtered by branch, each with
 * its status and the open session that holds it. "Nueva caja" creates one at a branch; on each row "Cambiar nombre" renames it and
 * "Desactivar" or "Activar" changes its status, confirmed first. A terminal is never deleted, and one a session holds (open or
 * waiting for its close's review) is not deactivated (`POS_TERMINAL_IN_USE`, shown in the confirmation). The row's actions live in
 * a menu (SALES-14), sorted by branch then code; the page is light (UX-5).
 */
@Component({
  selector: 'bba-terminals-page',
  imports: [
    MatButton,
    MatIcon,
    MatMenu,
    MatMenuContent,
    MatMenuItem,
    MatMenuTrigger,
    RouterLink,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    PageHeaderComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.terminals.title' | translate" [subtitle]="'sales.terminals.intro' | translate">
      <div actions>
        <bba-button
          variant="filled"
          icon="add"
          data-testid="new-terminal"
          [label]="'sales.terminals.create' | translate"
          [disabled]="branches().length === 0 || openLock.running()"
          (clicked)="create()"
        />
      </div>
    </bba-page-header>

    <div class="filters">
      <bba-select
        class="branch"
        data-testid="terminal-branch-filter"
        [label]="'sales.cash.branch' | translate"
        [control]="branch"
        [options]="branchFilter()"
      />
    </div>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.terminals.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (items().length === 0) {
          <bba-empty-state icon="point_of_sale" data-testid="terminals-empty" [title]="'sales.terminals.empty' | translate" />
        } @else {
          <bba-table data-testid="cash-terminals" [label]="'sales.terminals.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'sales.terminals.code' | translate }}</th>
                <th scope="col">{{ 'sales.terminals.name' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.cash.branch' | translate }}</th>
                <th scope="col">{{ 'sales.terminals.status' | translate }}</th>
                <th scope="col">{{ 'sales.terminals.session' | translate }}</th>
                @if (canConfigure) {
                  <th scope="col">
                    <span class="sr-only">{{ 'sales.terminals.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (terminal of items(); track terminal.id) {
                <tr [attr.data-code]="terminal.code" [attr.data-branch]="terminal.branch.code">
                  <th scope="row" class="mono cell-nowrap">{{ terminal.code }}</th>
                  <td data-testid="terminal-name-cell">{{ terminal.name }}</td>
                  <td class="hide-sm">{{ terminal.branch.code }} {{ terminal.branch.name }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="terminal-status"
                      [tone]="tone[terminal.status]"
                      [label]="'sales.terminals.statuses.' + terminal.status | translate"
                    />
                  </td>
                  <td data-testid="terminal-session">
                    @if (terminal.openSession; as held) {
                      <a class="mono link" [routerLink]="['/ventas/caja', held.id]" [state]="origin.from()">{{ held.number }}</a>
                      <span class="caption text-secondary">{{ held.cashier.name ?? '—' }}</span>
                    } @else if (terminal.busy) {
                      {{ 'sales.terminals.busy' | translate }}
                    } @else {
                      <span class="text-secondary">{{ 'sales.terminals.free' | translate }}</span>
                    }
                  </td>
                  @if (canConfigure) {
                    <td class="actions">
                      <!-- prettier-ignore -->
                      <button
                        type="button"
                        data-testid="terminal-menu"
                        matButton="text"
                        [matMenuTriggerFor]="rowMenu"
                        [matMenuTriggerData]="{ terminal }"
                        [attr.aria-label]="'sales.terminals.rowActions' | translate: { code: terminal.code }"
                      >
                        {{ 'sales.terminals.actions' | translate }}
                        <mat-icon iconPositionEnd aria-hidden="true">expand_more</mat-icon>
                      </button>
                    </td>
                  }
                </tr>
              }
            </tbody>
          </bba-table>
          <p class="text-secondary note">{{ 'sales.terminals.note' | translate }}</p>
          <mat-menu #rowMenu="matMenu">
            <ng-template matMenuContent let-terminal="terminal">
              <button type="button" mat-menu-item data-testid="rename-terminal" [disabled]="openLock.running()" (click)="rename(terminal)">
                <mat-icon aria-hidden="true">edit</mat-icon>
                <span>{{ 'sales.terminals.rename' | translate }}</span>
              </button>
              <button type="button" mat-menu-item data-testid="toggle-terminal" [disabled]="openLock.running()" (click)="toggle(terminal)">
                <mat-icon aria-hidden="true">{{ terminal.status === 'ACTIVA' ? 'block' : 'check_circle' }}</mat-icon>
                <span>{{ (terminal.status === 'ACTIVA' ? 'sales.terminals.deactivate' : 'sales.terminals.activate') | translate }}</span>
              </button>
            </ng-template>
          </mat-menu>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .filters {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3);
    }
    .branch {
      flex: 0 1 20rem;
    }
    .note {
      margin: 0;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .actions {
      text-align: end;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class TerminalsPage implements OnInit {
  private readonly api = inject(PosApi);
  protected readonly origin = inject(OriginNav);
  private readonly dim = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly canConfigure = inject(SessionStore).can('cash.configure');
  protected readonly tone = CASH_TERMINAL_TONE;

  /** The branch filter: empty is every branch. */
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly branches = signal<SelectOption[]>([]);
  protected readonly branchFilter = signal<SelectOption[]>([]);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = signal<CashTerminalResponse[]>([]);

  /** "Nueva caja" and the rows' actions, from the press until the list is read again (GEN-10). */
  protected readonly openLock = new ActionLock();

  ngOnInit(): void {
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => void this.reload());
    void this.loadBranches();
    void this.reload();
  }

  private async loadBranches(): Promise<void> {
    try {
      const dimensions = await loadDimensionOptions(this.dim);
      const options = dimensions.branches.map((item) => ({ value: item.value, label: `${item.code ?? ''} ${item.label}`.trim() }));
      this.branches.set(options);
      this.branchFilter.set([{ value: '', label: this.translate.instant('sales.terminals.allBranches') as string }, ...options]);
    } catch {
      // The list still loads; "Nueva caja" waits for the branches (it stays disabled with none).
    }
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    const branchId = this.branch.value || undefined;
    try {
      const answer = await firstValueFrom(this.api.listCashTerminals({ query: { ...(branchId ? { branchId } : {}), size: PAGE_SIZE } }));
      // By branch, then code: the code repeats in every branch, so one branch's registers stay together (SALES-14).
      const items = [...answer.items].sort((a, b) => a.branch.code.localeCompare(b.branch.code) || a.code.localeCompare(b.code));
      this.items.set(items);
      this.load.set({ state: 'ready', items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async create(): Promise<void> {
    await runFromTrigger(this.openLock, async () => {
      const saved = await this.openDialog({ branches: this.branches(), branchId: this.branch.value });
      if (!saved) return;
      this.toast.success('sales.terminals.created', { code: saved.code });
      await this.reload();
    });
  }

  protected async rename(terminal: CashTerminalResponse): Promise<void> {
    await runFromTrigger(this.openLock, async () => {
      const saved = await this.openDialog({ branches: [], terminal });
      if (!saved) return;
      this.toast.success('sales.terminals.renamed', { code: saved.code });
      await this.reload();
    });
  }

  protected async toggle(terminal: CashTerminalResponse): Promise<void> {
    const deactivate = terminal.status === 'ACTIVA';
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: deactivate ? 'sales.terminals.deactivateTitle' : 'sales.terminals.activateTitle',
        message: deactivate ? 'sales.terminals.deactivateMessage' : 'sales.terminals.activateMessage',
        params: { code: terminal.code, branch: `${terminal.branch.code} ${terminal.branch.name}` },
        tone: deactivate ? 'warn' : 'default',
        confirmLabel: deactivate ? 'sales.terminals.deactivate' : 'sales.terminals.activate',
        icon: deactivate ? 'block' : 'check_circle',
        action: () =>
          this.api.updateCashTerminal(
            { path: { id: terminal.id }, header: { 'If-Match': `"${terminal.version}"` } },
            { status: deactivate ? 'INACTIVA' : 'ACTIVA' }
          ),
        refresh: () => this.reload()
      })
    );
    if (!confirmed) return;
    this.toast.success(deactivate ? 'sales.terminals.deactivated' : 'sales.terminals.activated', { code: terminal.code });
  }

  private openDialog(data: TerminalDialogData): Promise<CashTerminalResponse | undefined> {
    return firstValueFrom(
      this.dialog
        .open<TerminalDialog, TerminalDialogData, CashTerminalResponse>(TerminalDialog, {
          ...dialogSize('sm'),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
  }
}
