import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashFlowCommitmentResponse, ProjectionItem } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REASON_LENGTH } from '../cash-flow-plan-rules';

type Failure = { key: string; params: Record<string, unknown> } | null;

function failureOf(error: unknown): Failure {
  const failure = toApiError(error);
  const field = failure.fieldErrors[0];
  return field ? { key: fieldErrorKey(field.code), params: field.params } : { key: errorKey(failure.code), params: failure.params };
}

const DIALOG_STYLES = `
  form {
    display: contents;
  }
  .form-error {
    margin-top: var(--space-4);
  }
  .lead {
    margin: 0 0 var(--space-3);
  }
`;

/**
 * "Mover fecha" (UC-TRE-040, UC-TRE-041): an open sale's or invoice's expected date with its reason, sent with the moved date's
 * version (`"0"` when none); "Volver a la fecha de vencimiento" clears it. Closes with true when it saved.
 */
@Component({
  selector: 'bba-move-date-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.moveDate.title' | translate: { number: data.item.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="lead">{{ 'treasury.moveDate.lead' | translate: { due: date(data.item.dueDate), amount: money(data.item.amount) } }}</p>
        <div class="form-stack">
          <bba-date-input [label]="'treasury.moveDate.expectedDate' | translate" [control]="expected" name="expectedDate" />
          <bba-field
            [label]="'treasury.moveDate.reason' | translate"
            [control]="reason"
            [maxLength]="reasonLength"
            [multiline]="true"
            name="reason"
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
        @if (moved) {
          <bba-button
            variant="text"
            icon="undo"
            data-testid="clear-date"
            [label]="'treasury.moveDate.clear' | translate"
            [disabled]="saving()"
            (clicked)="clear()"
          />
        }
        <bba-button variant="text" [label]="'treasury.plan.dialog.cancel' | translate" [disabled]="saving()" (clicked)="ref.close()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-date"
          [label]="'treasury.moveDate.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: DIALOG_STYLES
})
export class MoveDateDialog {
  protected readonly data = inject<{ item: ProjectionItem }>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<MoveDateDialog, boolean>>(MatDialogRef);
  private readonly api = inject(TreApi);
  protected readonly reasonLength = REASON_LENGTH;
  protected readonly moved = (this.data.item.movedVersion ?? 0) > 0;
  protected readonly expected = new FormControl(this.data.item.expectedDate, { nonNullable: true, validators: [Validators.required] });
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(REASON_LENGTH)]
  });
  protected readonly form = new FormGroup({ expected: this.expected, reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure>(null);

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  private get target() {
    return {
      documentType: this.data.item.source as 'SALE' | 'SUPPLIER_INVOICE',
      documentId: this.data.item.id
    };
  }

  protected async save(): Promise<void> {
    this.expected.markAsTouched();
    this.reason.markAsTouched();
    if (this.saving() || this.expected.invalid || this.reason.invalid) return;
    this.saving.set(true);
    await this.run(() =>
      this.api.setCashFlowExpectedDate(
        { path: this.target, header: { 'If-Match': `"${this.data.item.movedVersion ?? 0}"` } },
        { expectedDate: this.expected.value, reason: this.reason.value.trim() }
      )
    );
  }

  protected async clear(): Promise<void> {
    if (this.saving()) return;
    this.saving.set(true);
    await this.run(() =>
      this.api.clearCashFlowExpectedDate({ path: this.target, header: { 'If-Match': `"${this.data.item.movedVersion}"` } })
    );
  }

  private async run(call: () => import('rxjs').Observable<unknown>): Promise<void> {
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      await firstValueFrom(call(), { defaultValue: null });
      this.ref.close(true);
    } catch (error) {
      this.failure.set(failureOf(error));
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}

/** "Reserva mínima" (UC-TRE-042, UC-TRE-043): the amount the light compares with, or none. Closes with true when it saved. */
@Component({
  selector: 'bba-reserve-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    MoneyInputComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.reserve.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="lead">{{ 'treasury.reserve.lead' | translate }}</p>
        @if (version() === null) {
          <bba-spinner [compact]="true" [label]="'treasury.reserve.loading' | translate" />
        } @else {
          <bba-money-input
            [label]="'treasury.reserve.amount' | translate"
            [control]="amount"
            [hint]="'treasury.reserve.hint' | translate"
            name="minimumReserve"
          />
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.plan.dialog.cancel' | translate" [disabled]="saving()" (clicked)="ref.close()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-reserve"
          [label]="'treasury.reserve.save' | translate"
          [loading]="saving()"
          [disabled]="version() === null"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: DIALOG_STYLES
})
export class ReserveDialog implements OnInit {
  protected readonly ref = inject<MatDialogRef<ReserveDialog, boolean>>(MatDialogRef);
  private readonly api = inject(TreApi);
  protected readonly amount = new FormControl<number | null>(null, { validators: [Validators.min(0)] });
  protected readonly form = new FormGroup({ amount: this.amount });
  protected readonly version = signal<number | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure>(null);

  async ngOnInit(): Promise<void> {
    try {
      const settings = await firstValueFrom(this.api.getCashFlowSettings());
      this.amount.setValue(settings.minimumReserve ?? null);
      this.version.set(settings.version);
    } catch (error) {
      this.failure.set(failureOf(error));
    }
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.amount.invalid || this.version() === null) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      await firstValueFrom(
        this.api.updateCashFlowSettings({ header: { 'If-Match': `"${this.version()}"` } }, { minimumReserve: this.amount.value ?? null })
      );
      this.ref.close(true);
    } catch (error) {
      this.failure.set(failureOf(error));
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}

/**
 * "Marcar cumplido" and "Cancelar compromiso" (UC-TRE-039): fulfilled against the real document that replaced it, picked among the
 * open sales (an inflow) or supplier invoices (an outflow) the projection places in the commitment's period, or cancelled with its
 * reason. Closes with true when it saved.
 */
@Component({
  selector: 'bba-close-commitment-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{
        (data.status === 'CUMPLIDO' ? 'treasury.closePlan.fulfilTitle' : 'treasury.closePlan.cancelTitle')
          | translate: { name: data.commitment.description }
      }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (data.status === 'CUMPLIDO') {
            <p class="lead">{{ 'treasury.closePlan.fulfilLead' | translate }}</p>
            @if (candidates.length === 0) {
              <p class="lead" data-testid="no-candidates">{{ 'treasury.closePlan.noCandidates' | translate }}</p>
            } @else {
              <bba-select
                [label]="'treasury.closePlan.document' | translate"
                [control]="document"
                [options]="candidates"
                data-testid="document"
              />
            }
          } @else {
            <bba-field
              [label]="'treasury.closePlan.reason' | translate"
              [control]="reason"
              [maxLength]="reasonLength"
              [multiline]="true"
              name="reason"
            />
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.plan.dialog.cancel' | translate" [disabled]="saving()" (clicked)="ref.close()" />
        <bba-button
          type="submit"
          variant="filled"
          [tone]="data.status === 'CANCELADO' ? 'warn' : 'default'"
          [icon]="data.status === 'CANCELADO' ? 'cancel' : 'task_alt'"
          data-testid="close-commitment"
          [label]="(data.status === 'CUMPLIDO' ? 'treasury.closePlan.fulfil' : 'treasury.closePlan.cancel') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: DIALOG_STYLES
})
export class CloseCommitmentDialog {
  protected readonly data = inject<{
    commitment: CashFlowCommitmentResponse;
    status: 'CUMPLIDO' | 'CANCELADO';
    items: readonly ProjectionItem[];
  }>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<CloseCommitmentDialog, boolean>>(MatDialogRef);
  private readonly api = inject(TreApi);
  protected readonly reasonLength = REASON_LENGTH;
  protected readonly candidates: SelectOption[] = this.data.items
    .filter((item) => item.source === (this.data.commitment.direction === 'ENTRADA' ? 'SALE' : 'SUPPLIER_INVOICE'))
    .map((item) => ({
      value: `${item.source}:${item.id}`,
      label: `${item.number} · ${item.party ?? '—'} · Q ${formatMoney(item.amount)}`
    }));
  protected readonly document = new FormControl<string | null>(null, { validators: [Validators.required] });
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(REASON_LENGTH)]
  });
  // Each control is checked on its own by the kind of close (`save`), not through the group's validity.
  protected readonly form = new FormGroup({ document: this.document, reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure>(null);

  protected async save(): Promise<void> {
    const fulfil = this.data.status === 'CUMPLIDO';
    const controls = fulfil ? [this.document] : [this.reason];
    controls.forEach((c) => c.markAsTouched());
    if (this.saving() || controls.some((c) => c.invalid)) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const body = fulfil
        ? {
            status: 'CUMPLIDO' as const,
            documentType: this.document.value!.split(':')[0] as 'SALE' | 'SUPPLIER_INVOICE',
            documentId: this.document.value!.split(':')[1]
          }
        : { status: 'CANCELADO' as const, reason: this.reason.value.trim() };
      await firstValueFrom(
        this.api.closeCashFlowCommitment(
          { path: { id: this.data.commitment.id }, header: { 'If-Match': `"${this.data.commitment.version}"` } },
          body
        )
      );
      this.ref.close(true);
    } catch (error) {
      this.failure.set(failureOf(error));
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
