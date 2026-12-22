import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { AccountLookupResponse, CashSessionResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  InfoTipComponent,
  MoneyInputComponent,
  StatusTagComponent,
  formatMoney
} from '@bba/ui';
import {
  type DimensionOptions,
  NO_DIMENSIONS,
  canLookUpAccounts,
  canLookUpDimensions,
  loadDimensionOptions,
  lookUpAccountsByRole
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  CLOSE_NOTES_LENGTH,
  DEFAULT_DIFFERENCE_LIMIT,
  DIFFERENCE_TONE,
  MAX_COUNTED_CASH,
  closeBody,
  differenceKind,
  differenceOf,
  needsReview
} from '../cash-rules';
import { type DimensionField, dimensionField } from '../sale-rules';
import { period, required } from './deposit-dialog';

export interface CloseDialogData {
  readonly session: CashSessionResponse;
  /** UC-POS-005 A5 (BR-POS-008): a supervisor closes a session whose cashier can no longer close it. */
  readonly supervisor?: boolean;
}

/**
 * The session after the close, with the limit it was compared with (A6: above it the session waits for review), or a refusal that
 * closed the dialog so the page shows what is stored now.
 */
export type CloseDialogResult = { readonly saved: CashSessionResponse; readonly limit: number } | { readonly reload: true };

/** P5 of the 7d parity check: the use case's texts for a missing count and missing notes. */
const REQUIRED_TEXT: Readonly<Record<string, string | undefined>> = {
  countedCash: 'sales.cash.close.countRequired',
  notes: 'sales.cash.close.notesRequired'
};

function countRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  if (value === null) return null;
  if (value < 0) return { server: { key: 'sales.cash.close.countNegative', params: {} } };
  return value > MAX_COUNTED_CASH
    ? { server: { key: 'sales.cash.close.countTooHigh', params: { max: formatMoney(MAX_COUNTED_CASH) } } }
    : null;
}

/**
 * "Cerrar caja / arqueo" (UC-POS-005): the expected cash and, for reference, the card sales and the deposits; the physical count;
 * as the cashier types, the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…") and, with a difference, "Observaciones"
 * (required) and the cost centre, business line and project of its entry (each proposed from the default of the account the
 * difference posts to, for who may read the chart, and required where that account requires it: "Diferencias de caja" for a
 * shortage, "Sobrantes de caja" for an overage since slice 15b stage 4, BR-POS-013). It warns that a difference posts at once and is
 * logged as critical, and that the session cannot be reopened. Sends the expected cash it showed and the session's version as
 * `If-Match`, with one `Idempotency-Key` per body. E3 (the expected cash changed) reads the session again and keeps the count; E5 and
 * E6 are said with what to do; E7 closes the dialog and the page reloads.
 */
@Component({
  selector: 'bba-close-session-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    InfoTipComponent,
    MoneyInputComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.close.title' | translate: { number: session().number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts">
            <div>
              <dt class="text-caption">{{ 'sales.cash.expectedCash' | translate }}</dt>
              <dd class="figure" data-testid="close-expected">Q {{ money(session().expectedCash) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.close.reference' | translate }}</dt>
              <dd class="text-secondary">
                {{
                  'sales.cash.close.referenceFigures'
                    | translate: { cards: money(session().cardSales), deposits: money(session().deposits) }
                }}
              </dd>
            </div>
          </dl>
          @if (data.supervisor) {
            <bba-banner tone="info" data-testid="close-supervisor">{{ 'sales.cash.close.supervisorNote' | translate }}</bba-banner>
          }
          @if (session().pendingCertification > 0) {
            <bba-banner tone="warning" data-testid="close-pending">{{
              'sales.cash.pendingCertification' | translate: { count: session().pendingCertification }
            }}</bba-banner>
          }
          <bba-money-input
            data-testid="close-count"
            [label]="'sales.cash.close.count' | translate"
            [control]="form.controls.countedCash"
            name="countedCash"
          />
          @if (difference(); as shown) {
            <div class="difference" data-testid="close-difference" aria-live="polite">
              <span class="text-caption">{{ 'sales.cash.difference' | translate }}</span>
              <bba-status-tag [tone]="shown.tone" [label]="shown.label" />
            </div>
          }
          @if (consequence(); as shown) {
            <bba-banner
              [tone]="shown.tone"
              [attr.data-testid]="shown.key === 'aboveLimit' ? 'close-above-limit' : 'close-consequence'"
              aria-live="polite"
            >
              {{ 'sales.cash.close.consequence.' + shown.key | translate: { limit: money(limit()) } }}
              @if (shown.key === 'withinLimit') {
                <bba-info-tip text="sales.cash.close.criticalTip" [topic]="'sales.cash.close.criticalTopic' | translate" />
              }
            </bba-banner>
          }
          @if (different()) {
            <bba-field
              data-testid="close-notes"
              [label]="'sales.cash.close.notes' | translate"
              [control]="form.controls.notes"
              [multiline]="true"
              [rows]="2"
              [maxLength]="notesLength"
              [hint]="'sales.cash.close.notesHint' | translate"
            />
            @if (canDimensions) {
              <fieldset class="dimensions">
                <legend class="text-caption text-secondary">
                  {{ (overage() ? 'sales.cash.close.dimensionsOverage' : 'sales.cash.close.dimensions') | translate }}
                </legend>
                <div class="grid">
                  <bba-combobox
                    data-testid="close-cost-center"
                    [label]="'sales.sale.costCenter' | translate"
                    [control]="form.controls.costCenterId"
                    [options]="dimensions()['cost-centers']"
                    [hint]="dimensionHint('costCenterId')"
                  />
                  <bba-combobox
                    data-testid="close-business-line"
                    [label]="'sales.sale.businessLine' | translate"
                    [control]="form.controls.businessLineId"
                    [options]="dimensions()['business-lines']"
                    [hint]="dimensionHint('businessLineId')"
                  />
                  <bba-combobox
                    data-testid="close-project"
                    [label]="'sales.sale.project' | translate"
                    [control]="form.controls.projectId"
                    [options]="dimensions().projects"
                    [hint]="dimensionHint('projectId')"
                  />
                </div>
              </fieldset>
            }
          }
          <p class="text-secondary note">{{ 'sales.cash.close.warning' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="close-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              data-testid="close-system-accounts"
              [label]="'sales.form.systemAccounts' | translate"
              (clicked)="goToSystemAccounts()"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="lock"
          data-testid="confirm-close"
          [label]="'sales.cash.close.confirm' | translate"
          [loading]="saving()"
          [disabled]="session().pendingCertification > 0"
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
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
      font-size: var(--font-size-subheading);
    }
    .difference {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .dimensions {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    .dimensions legend {
      padding: 0;
      margin-bottom: var(--space-2);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CloseSessionDialog implements OnInit {
  protected readonly data = inject<CloseDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CloseSessionDialog, CloseDialogResult>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly notesLength = CLOSE_NOTES_LENGTH;
  protected readonly canDimensions = canLookUpDimensions((code) => this.store.can(code));
  /** The session as the dialog last read it: E3 reads it again. */
  protected readonly session = signal(this.data.session);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  /** BR-POS-007: the company's limit (UC-POS-008), read when the dialog opens; the default until it answers. */
  protected readonly limit = signal(DEFAULT_DIFFERENCE_LIMIT);
  /**
   * The accounts a difference posts to, for the dimensions they require and propose (UC-COA-010, with `account.lookup` or `account.read`): CASH_DIFFERENCE for
   * a shortage, CASH_OVERAGE for an overage (BR-POS-013); a shortage put on the cashier is decided at the review, not here.
   */
  private readonly differenceAccounts = signal<{ shortage: AccountLookupResponse | null; overage: AccountLookupResponse | null }>({
    shortage: null,
    overage: null
  });

  protected readonly form = new FormGroup({
    countedCash: new FormControl<number | null>(null, [Validators.required, required('sales.cash.close.countRequired'), countRange]),
    notes: new FormControl('', { nonNullable: true, validators: Validators.maxLength(CLOSE_NOTES_LENGTH) }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });
  private readonly counted = toSignal(this.form.controls.countedCash.valueChanges.pipe(startWith(null)), { initialValue: null });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);

  /** The difference as the cashier types (BR-POS-006): "Cuadra", "Faltante de Q…", "Sobrante de Q…". */
  protected readonly difference = computed(() => {
    this.counted();
    const value = differenceOf(
      this.form.controls.countedCash.valid ? this.form.controls.countedCash.value : null,
      this.session().expectedCash
    );
    if (value === null) return null;
    const kind = differenceKind(value);
    return {
      tone: DIFFERENCE_TONE[kind],
      label: this.translate.instant(`sales.cash.differenceKind.${kind}`, { amount: formatMoney(Math.abs(value)) }) as string
    };
  });
  /** A6: the difference as typed is above the limit, so the close will wait for review. */
  protected readonly review = computed(() => {
    this.counted();
    const value = differenceOf(
      this.form.controls.countedCash.valid ? this.form.controls.countedCash.value : null,
      this.session().expectedCash
    );
    return needsReview(value, this.limit());
  });
  /** One line that follows the count (GAP-SALES-02): "Cuadra", within the limit (posts now) or above it (a second person reviews). */
  protected readonly consequence = computed((): { tone: 'info' | 'warning'; key: 'balanced' | 'withinLimit' | 'aboveLimit' } | null => {
    this.counted();
    const value = differenceOf(
      this.form.controls.countedCash.valid ? this.form.controls.countedCash.value : null,
      this.session().expectedCash
    );
    if (value === null) return null;
    if (value === 0) return { tone: 'info', key: 'balanced' };
    return this.review() ? { tone: 'warning', key: 'aboveLimit' } : { tone: 'info', key: 'withinLimit' };
  });
  protected readonly different = computed(() => {
    this.counted();
    const value = differenceOf(this.form.controls.countedCash.value, this.session().expectedCash);
    return value !== null && value !== 0;
  });
  /** The count as typed is above the expected cash: its entry credits "Sobrantes de caja" (BR-POS-013). */
  protected readonly overage = computed(() => {
    this.counted();
    const value = differenceOf(this.form.controls.countedCash.value, this.session().expectedCash);
    return value !== null && value > 0;
  });
  private readonly differenceAccount = computed(() =>
    this.overage() ? this.differenceAccounts().overage : this.differenceAccounts().shortage
  );
  private readonly required = computed(() => {
    const account = this.differenceAccount();
    const fields = new Set<DimensionField>();
    if (account?.requireCostCenter) fields.add('costCenterId');
    if (account?.requireBusinessLine) fields.add('businessLineId');
    if (account?.requireProject) fields.add('projectId');
    return fields;
  });

  ngOnInit(): void {
    // The notes are required with a difference (E2); the dimensions where the difference account requires them (E9).
    this.form.controls.countedCash.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.syncRequired());
    void this.loadChoices();
  }

  private syncRequired(): void {
    const different = this.different();
    const { notes } = this.form.controls;
    notes.setValidators(
      different
        ? [Validators.required, required('sales.cash.close.notesRequired'), Validators.maxLength(CLOSE_NOTES_LENGTH)]
        : Validators.maxLength(CLOSE_NOTES_LENGTH)
    );
    notes.updateValueAndValidity({ emitEvent: false });
    this.offerDefaults();
    for (const field of ['costCenterId', 'businessLineId', 'projectId'] as const) {
      const control = this.form.controls[field];
      control.setValidators(different && this.canDimensions && this.required().has(field) ? Validators.required : null);
      control.updateValueAndValidity({ emitEvent: false });
    }
  }

  /** The dimension values, and the difference accounts with their defaults; a lookup that fails is said in the dialog (BR-AUTH-017). */
  private async loadChoices(): Promise<void> {
    void this.loadLimit();
    try {
      const [dimensions, accounts] = await Promise.all([
        this.canDimensions ? loadDimensionOptions(this.dim) : Promise.resolve(NO_DIMENSIONS),
        canLookUpAccounts((code) => this.store.can(code))
          ? this.loadDifferenceAccounts()
          : Promise.resolve({ shortage: null, overage: null })
      ]);
      this.dimensions.set(dimensions);
      this.differenceAccounts.set(accounts);
    } catch (error) {
      const refused = toApiError(error);
      this.failure.set({ key: errorKey(refused.code), params: { ...refused.params } });
    }
    this.syncRequired();
  }

  /**
   * Proposes the difference account's defaults in the dimensions the person has not chosen: a count that turns from a shortage to an
   * overage proposes the other account's (an untouched picker follows the sign; one the person changed is kept).
   */
  private offerDefaults(): void {
    const account = this.differenceAccount();
    const dimensions = this.dimensions();
    const offer = (field: DimensionField, options: readonly ComboOption[], ref: { id: string; active: boolean } | null | undefined) => {
      const control = this.form.controls[field];
      if (control.dirty) return;
      const proposed = ref?.active && options.some((option) => option.value === ref.id) ? ref.id : null;
      if (control.value !== proposed) control.setValue(proposed, { emitEvent: false });
    };
    offer('costCenterId', dimensions['cost-centers'], account?.defaultCostCenter);
    offer('businessLineId', dimensions['business-lines'], account?.defaultBusinessLine);
    offer('projectId', dimensions.projects, account?.defaultProject);
  }

  /** UC-POS-008: the limit; a failure keeps the default, and the server decides anyway. */
  private async loadLimit(): Promise<void> {
    try {
      this.limit.set((await firstValueFrom(this.api.getCashSettings())).differenceLimit);
    } catch {
      // The warning uses the default; the close's answer says what happened.
    }
  }

  /** UC-COA-010 A1: the two roles in one request. */
  private async loadDifferenceAccounts(): Promise<{ shortage: AccountLookupResponse | null; overage: AccountLookupResponse | null }> {
    const accounts = await lookUpAccountsByRole(this.coa, ['CASH_DIFFERENCE', 'CASH_OVERAGE']);
    const held = (role: string) => accounts.find((account) => account.systemRoles.includes(role)) ?? null;
    return { shortage: held('CASH_DIFFERENCE'), overage: held('CASH_OVERAGE') };
  }

  protected dimensionHint(field: DimensionField): string {
    return this.translate.instant(this.required().has(field) ? 'sales.cash.close.dimensionRequired' : 'sales.form.optional') as string;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected goToSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.syncRequired();
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const session = this.session();
    const body = closeBody({
      countedCash: value.countedCash!,
      expectedCash: session.expectedCash,
      notes: value.notes,
      costCenterId: value.costCenterId,
      businessLineId: value.businessLineId,
      projectId: value.projectId
    });
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.closeCashSession(
          { path: { id: session.id }, header: { 'If-Match': `"${session.version}"`, 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      this.dialogRef.close({ saved, limit: this.limit() });
    } catch (error) {
      await this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async refused(failure: ReturnType<typeof toApiError>): Promise<void> {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'POS_SESSION_NOT_OPEN':
        this.dialogRef.close({ reload: true });
        return;
      case 'POS_EXPECTED_CHANGED':
      case 'VERSION_CONFLICT':
        // E3, E8: a sale, receipt or void since the page was read: the session is read again, the count kept, and the cashier counts again.
        await this.reread();
        this.failure.set({
          key: failure.code === 'POS_EXPECTED_CHANGED' ? errorKey(failure.code) : 'sales.cash.close.conflict',
          params: { expected: formatMoney(typeof params['expected'] === 'number' ? params['expected'] : this.session().expectedCash) }
        });
        this.syncRequired();
        return;
      case 'POS_SALES_PENDING_CERTIFICATION':
        await this.reread();
        this.failure.set({
          key: 'sales.cash.pendingCertification',
          params: { count: params['count'] ?? this.session().pendingCertification }
        });
        return;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        // E6: "Diferencias de caja" (or "Caja") names no account; who may name it is pointed to "Cuentas del sistema" (UC-COA-007).
        this.failure.set({
          key: 'sales.cash.close.roleMissing',
          params: { role: this.roleLabel(String(params['role'] ?? 'CASH_DIFFERENCE')) },
          systemAccounts: this.store.can('account.update')
        });
        return;
      case 'JRN_LINE_DIMENSION_REQUIRED':
      case 'JRN_LINE_DIMENSION_INACTIVE': {
        const field = dimensionField(params['dimension']);
        if (field && field !== 'branchId') {
          this.form.controls[field].setErrors({
            server: {
              key: failure.code === 'JRN_LINE_DIMENSION_REQUIRED' ? 'sales.cash.close.dimensionRequired' : 'sales.form.dimensionInactive',
              params: {}
            }
          });
          this.form.controls[field].markAsTouched();
        }
        this.failure.set({ key: errorKey(failure.code), params });
        return;
      }
      case 'JRN_PERIOD_CLOSED':
        this.failure.set({ key: 'sales.cash.periodClosed', params: { period: period(params) } });
        return;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            // P5: the count's and the notes' REQUIRED read as the use case says, from the server as from the page.
            const own = field.code === 'REQUIRED' ? REQUIRED_TEXT[field.field] : undefined;
            control?.setErrors({ server: { key: own ?? fieldErrorKey(field.code), params: field.params } });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'sales.cash.invalid', params: {} });
          return;
        }
        this.failure.set({ key: errorKey(failure.code), params });
    }
  }

  private async reread(): Promise<void> {
    try {
      this.session.set(await firstValueFrom(this.api.getCashSession({ path: { id: this.session().id } })));
    } catch {
      // The figures stay as shown; the next try answers again.
    }
  }

  private roleLabel(role: string): string {
    const key = `sales.role.${role}`;
    const text = this.translate.instant(key) as string;
    return text === key ? role : text;
  }
}
