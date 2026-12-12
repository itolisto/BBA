import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PettyCashFundResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  MoneyInputComponent,
  formatInstant
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadBranchChoices, loadCashAccountChoices, loadUserChoices } from './fund-choices';
import { FUND_NAME_LENGTH, MAX_FUND_AMOUNT, fundChangeBody, fundCreateBody, moneyParams } from './fund-rules';

export interface FundDialogData {
  /** The fund to change, or null to create one. */
  readonly fund: PettyCashFundResponse | null;
}

function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

function amountInRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  return value === null || (value >= 1 && value <= MAX_FUND_AMOUNT)
    ? null
    : { server: { key: 'treasury.fundDialog.amountInvalid', params: {} } };
}

/**
 * "Nuevo fondo" (UC-TRE-034) and "Editar" (UC-TRE-035), for `petty_cash.configure`: the name, the cash account (an active posting
 * account under 111 that no role, bank account or other fund holds), the branch, the custodian (a user, read with `user.read`) and
 * the authorised amount. A fund's account and branch never change, so an edit shows them read-only. A change sends only what changed
 * with the version it opened with as `If-Match`; a `412` reloads the fund, keeps what was typed and says so. Closes with the saved fund.
 */
@Component({
  selector: 'bba-fund-dialog',
  imports: [
    ReactiveFormsModule,
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (baseline() ? 'treasury.fundDialog.editTitle' : 'treasury.fundDialog.newTitle') | translate: { name: baseline()?.name } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (conflict(); as conflict) {
            <bba-banner tone="warning" data-testid="conflict">{{ 'treasury.fundDialog.conflict' | translate: conflict }}</bba-banner>
          }
          @if (!canUsers) {
            <bba-banner tone="info" data-testid="no-user-read">{{
              (baseline() ? 'treasury.fundDialog.noUserReadEdit' : 'treasury.fundDialog.noUserRead') | translate
            }}</bba-banner>
          }
          <bba-field
            data-testid="fund-name"
            [label]="'treasury.funds.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
            name="name"
          />
          @if (baseline(); as fund) {
            <dl class="facts" data-testid="fund-fixed">
              <div>
                <dt class="text-caption">{{ 'treasury.funds.account' | translate }}</dt>
                <dd>{{ fund.account.code }} {{ fund.account.name }}</dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'treasury.funds.branch' | translate }}</dt>
                <dd>{{ fund.branch.name }}</dd>
              </div>
            </dl>
          } @else {
            <bba-combobox
              data-testid="fund-account"
              [label]="'treasury.funds.account' | translate"
              [control]="form.controls.accountId"
              [options]="accounts()"
              [hint]="'treasury.fundDialog.accountHint' | translate"
            />
            <bba-combobox
              data-testid="fund-branch"
              [label]="'treasury.funds.branch' | translate"
              [control]="form.controls.branchId"
              [options]="branches()"
            />
          }
          @if (canUsers) {
            <bba-combobox
              data-testid="fund-custodian"
              [label]="'treasury.funds.custodian' | translate"
              [control]="form.controls.custodianUserId"
              [options]="users()"
              [hint]="'treasury.fundDialog.custodianHint' | translate"
            />
          }
          <bba-money-input
            data-testid="fund-amount-input"
            [label]="'treasury.funds.amount' | translate"
            [control]="form.controls.amount"
            [hint]="'treasury.fundDialog.amountHint' | translate"
            name="amount"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="fund-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.fundDialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="baseline() ? 'check' : 'add'"
          data-testid="save-fund"
          [label]="(baseline() ? 'treasury.fundDialog.save' : 'treasury.fundDialog.create') | translate"
          [loading]="saving()"
          [disabled]="!canUsers && !baseline()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class FundDialog implements OnInit {
  private readonly data = inject<FundDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<FundDialog, PettyCashFundResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly auth = inject(AuthApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = FUND_NAME_LENGTH;
  protected readonly canUsers = this.session.can('user.read');
  protected readonly baseline = signal<PettyCashFundResponse | null>(this.data.fund);
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly users = signal<ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal<{ name: string; when: string } | null>(null);

  protected readonly form = new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(FUND_NAME_LENGTH), notBlank] }),
    accountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    custodianUserId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, amountInRange] })
  });

  ngOnInit(): void {
    const fund = this.baseline();
    if (fund) {
      this.form.controls.accountId.disable();
      this.form.controls.branchId.disable();
      this.form.setValue({
        name: fund.name,
        accountId: fund.account.id,
        branchId: fund.branch.id,
        custodianUserId: fund.custodian.id,
        amount: fund.amount
      });
    }
    void this.loadChoices(fund);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      let saved: PettyCashFundResponse;
      if (current) {
        const body = fundChangeBody(current, { name: v.name, custodianUserId: v.custodianUserId!, amount: v.amount! });
        if (Object.keys(body).length === 0) {
          this.dialogRef.close(current);
          return;
        }
        saved = await firstValueFrom(
          this.api.updatePettyCashFund({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body)
        );
      } else {
        saved = await firstValueFrom(
          this.api.createPettyCashFund(
            { header: { 'Idempotency-Key': this.key.current() } },
            fundCreateBody({
              name: v.name,
              accountId: v.accountId!,
              branchId: v.branchId!,
              custodianUserId: v.custodianUserId!,
              amount: v.amount!
            })
          )
        );
      }
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.code === 'VERSION_CONFLICT' && current) {
        await this.reloadBaseline(current.id);
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: moneyParams(failure.params) });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** UC-TRE-035 E3: the next save compares with what is stored now and sends its version; the form keeps what was typed. */
  private async reloadBaseline(id: string): Promise<void> {
    try {
      const fresh = await firstValueFrom(this.api.getPettyCashFund({ path: { id } }));
      this.baseline.set(fresh);
      this.conflict.set({ name: fresh.name, when: formatInstant(fresh.updatedAt) });
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  private async loadChoices(fund: PettyCashFundResponse | null): Promise<void> {
    try {
      const [accounts, branches, users] = await Promise.all([
        fund || !this.session.can('account.read') ? Promise.resolve([]) : loadCashAccountChoices(this.coa),
        fund ? Promise.resolve([]) : loadBranchChoices(this.inventory, this.dimensions, (code) => this.session.can(code)),
        this.canUsers ? loadUserChoices(this.auth) : Promise.resolve([])
      ]);
      this.accounts.set(accounts);
      this.branches.set(branches);
      this.users.set(users);
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }
}
