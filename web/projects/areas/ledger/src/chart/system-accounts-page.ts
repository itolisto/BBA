import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialog, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { SystemAccountResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { ActionLock, type ApiError, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { groupSystemRoles, toConfirm } from './system-groups';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; roles: SystemAccountResponse[] };

interface DialogData {
  readonly role: SystemAccountResponse;
  readonly options: readonly ComboOption[];
}

const PAGE_SIZE = 200;

/**
 * "Cambiar" (UC-COA-007): picks an active posting account for a role, or none (an empty choice), and saves it with the role's
 * version as `If-Match` (`"0"` for a role never set). Closes with the saved role.
 */
@Component({
  selector: 'bba-system-account-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ 'ledger.system.dialogTitle' | translate: { role: ('ledger.system.roles.' + data.role.role + '.name' | translate) } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'ledger.system.roles.' + data.role.role + '.use' | translate }}</p>
          <p data-testid="current-account">
            {{ 'ledger.system.current' | translate }}:
            @if (data.role.account; as account) {
              <span class="mono">{{ account.code }}</span> {{ account.name }}
            } @else {
              {{ 'ledger.system.none' | translate }}
            }
          </p>
          <p class="text-secondary" data-testid="consequence">{{ 'ledger.system.consequence' | translate }}</p>
          <bba-combobox
            [label]="'ledger.system.account' | translate"
            [control]="form.controls.accountId"
            [options]="data.options"
            [hint]="'ledger.system.accountHint' | translate"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'ledger.system.cancel' | translate" [disabled]="saving()" (clicked)="ref.close()" />
        <bba-button type="submit" variant="filled" icon="check" [label]="'ledger.system.save' | translate" [loading]="saving()" />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .form-error {
      margin-top: var(--space-4);
    }
    // The combobox's open panel would otherwise cover Cancelar and Guardar (GAP-LED-02): the content keeps room under it.
    mat-dialog-content {
      min-height: 22rem;
    }
  `
})
export class SystemAccountDialog {
  protected readonly data = inject<DialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<SystemAccountDialog, SystemAccountResponse>>(MatDialogRef);
  private readonly api = inject(CoaApi);
  private readonly translate = inject(TranslateService);

  protected readonly form = new FormGroup({ accountId: new FormControl<string | null>(this.data.role.account?.id ?? null) });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setSystemAccount(
          { path: { role: this.data.role.role }, header: { 'If-Match': `"${this.data.role.version}"` } },
          { accountId: this.form.controls.accountId.value }
        )
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      const field = failure.fieldErrors[0];
      // E7 (one role per account, the 7d fix round): the role that already names the account, by its label.
      const params =
        failure.code === 'COA_ACCOUNT_ROLE_TAKEN'
          ? { ...failure.params, role: this.translate.instant(`ledger.system.roles.${String(failure.params['role'])}.name`) as string }
          : failure.params;
      this.failure.set(field ? { key: fieldErrorKey(field.code), params: field.params } : { key: errorKey(failure.code), params });
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}

/**
 * "Cuentas del sistema" (UC-COA-006): for each role a module posts by (BR-COA-007), its account or "Sin cuenta"; "Cambiar" for
 * who may change the chart's settings (UC-COA-007). Reached from the chart of accounts.
 */
@Component({
  selector: 'bba-system-accounts-page',
  imports: [
    PageHeaderComponent,
    TableComponent,
    StatusTagComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    SearchComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'ledger.system.title' | translate" [subtitle]="'ledger.system.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="account_tree" [label]="'ledger.system.toChart' | translate" (clicked)="toChart()" />
      </div>
    </bba-page-header>
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'ledger.system.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <bba-search class="search" [label]="'ledger.system.search' | translate" [value]="query()" (valueChange)="query.set($event)" />
        @if (groups().length === 0) {
          <bba-empty-state variant="filtered" (clearFilters)="query.set('')" />
        } @else {
          <bba-table data-testid="system-accounts" [label]="'ledger.system.title' | translate" [stickyFirstColumn]="true">
            <thead>
              <tr>
                <th scope="col">{{ 'ledger.system.role' | translate }}</th>
                <th scope="col">{{ 'ledger.system.account' | translate }}</th>
                <th scope="col" class="actions-col">
                  <span class="sr-only">{{ 'ledger.system.actions' | translate }}</span>
                </th>
              </tr>
            </thead>
            @for (group of groups(); track group.key) {
              <tbody [attr.data-group]="group.key">
                <tr class="group-row">
                  <th scope="colgroup" colspan="3">{{ 'ledger.system.groups.' + group.key | translate }}</th>
                </tr>
                @for (item of group.items; track item.role) {
                  <tr [attr.data-role]="item.role">
                    <th scope="row">
                      <span class="name">{{ 'ledger.system.roles.' + item.role + '.name' | translate }}</span>
                      <span class="use text-secondary">{{ 'ledger.system.roles.' + item.role + '.use' | translate }}</span>
                    </th>
                    <td data-testid="role-account">
                      @if (item.account; as account) {
                        <span class="mono">{{ account.code }}</span> {{ account.name }}
                        @if (account.status !== 'ACTIVE') {
                          <bba-status-tag tone="neutral" [label]="'ledger.card.inactive' | translate" />
                        }
                      } @else {
                        <span class="text-secondary">{{ 'ledger.system.none' | translate }}</span>
                      }
                      @if (confirmable(item)) {
                        <bba-status-tag data-testid="to-confirm" tone="warning" [label]="'ledger.system.toConfirm' | translate" />
                        <bba-info-tip text="ledger.system.tips.toConfirm" [topic]="'ledger.system.toConfirm' | translate" />
                      }
                    </td>
                    <td class="actions-col">
                      @if (canUpdate) {
                        <bba-button
                          size="sm"
                          variant="text"
                          icon="edit"
                          data-testid="change"
                          [label]="'ledger.system.change' | translate"
                          [disabled]="acting.running()"
                          (clicked)="change(item)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            }
          </bba-table>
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
    .name,
    .use {
      display: block;
    }
    .group-row th {
      background: var(--bg-sunken);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class SystemAccountsPage {
  private readonly api = inject(CoaApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  protected readonly canUpdate = inject(SessionStore).can('account.update');
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly translate = inject(TranslateService);
  protected readonly query = signal('');
  protected readonly confirmable = toConfirm;
  protected readonly groups = computed(() => {
    const state = this.load();
    if (state.state !== 'ready') return [];
    return groupSystemRoles(state.roles, this.query(), (role) => this.translate.instant(`ledger.system.roles.${role}.name`) as string);
  });
  private options: ComboOption[] | null = null;

  constructor() {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listSystemAccounts());
      this.load.set({ state: 'ready', roles: answer.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected change(role: SystemAccountResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const options = await this.postingAccounts();
      const saved = await firstValueFrom(
        this.dialog
          .open<SystemAccountDialog, DialogData, SystemAccountResponse>(SystemAccountDialog, {
            ...dialogSize('md'),
            data: { role, options }
          })
          .afterClosed()
      );
      if (saved) this.toast.success('ledger.system.saved');
      // A refused change (a role set meanwhile) also reloads, so the list shows the role as it is.
      await this.reload();
    });
  }

  protected toChart(): void {
    void this.router.navigate(['/contabilidad/plan-de-cuentas']);
  }

  /** The active posting accounts, every page of the chart (BR-COA-007). */
  private async postingAccounts(): Promise<ComboOption[]> {
    if (this.options) return this.options;
    const options: ComboOption[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listAccounts({ query: { page, size: PAGE_SIZE } }));
      for (const account of answer.items) {
        if (account.role === 'POSTING' && account.status === 'ACTIVE')
          options.push({ value: account.id, code: account.code, label: account.name });
      }
      if (!answer.page.hasNext) break;
    }
    this.options = options;
    return options;
  }
}
