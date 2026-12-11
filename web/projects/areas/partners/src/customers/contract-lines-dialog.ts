import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CustomerContractView, CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { InvApi } from '@bba/api/inv';
import { SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  LINES_MAX,
  LINE_DESCRIPTION_MAX,
  LINE_KINDS,
  LINE_SCHEDULE_MAX,
  type LineDraft,
  lineDraftOf,
  lineIssues,
  lineRequestOf
} from './contract-rules';

export interface ContractLinesDialogData {
  readonly customer: CustomerResponse;
  readonly contract: CustomerContractView;
}

type Row = FormGroup<{
  id: FormControl<string | null>;
  kind: FormControl<string | null>;
  productId: FormControl<string | null>;
  description: FormControl<string>;
  schedule: FormControl<string>;
  shiftHours: FormControl<string>;
  monthlyHours: FormControl<string>;
  quantity: FormControl<string>;
  validFrom: FormControl<string>;
  validTo: FormControl<string>;
}>;

/**
 * "Editar puestos y rentas" (UC-CLI-023; BR-BIL-005): one contract's lines replaced whole, in place. A kept line keeps its number,
 * kind and service; a new one takes the contract's next number; one removed here is deleted, or ended when something names it
 * (a guard's post, a sale). An ended line is read only and sent back as it is. Closes with `true` once saved.
 */
@Component({
  selector: 'bba-contract-lines-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    SelectComponent,
    DateInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'partners.contracts.lines.dialogTitle' | translate: { reference: data.contract.reference } }}</h2>
    <mat-dialog-content>
      <div class="form-stack">
        <p class="text-secondary">{{ 'partners.contracts.lines.note' | translate }}</p>
        @for (row of rows(); track row; let i = $index) {
          <fieldset class="line" data-testid="line-row">
            <legend>
              {{
                row.controls.id.value
                  ? ('partners.contracts.lines.rowTitle' | translate: { number: numberOf(row) })
                  : ('partners.contracts.lines.newRow' | translate)
              }}
            </legend>
            <div class="grid">
              <bba-select
                data-testid="line-kind"
                [label]="'partners.contracts.lines.kind' | translate"
                [control]="row.controls.kind"
                [options]="kinds"
              />
              <bba-combobox
                data-testid="line-service"
                [label]="'partners.contracts.lines.service' | translate"
                [control]="row.controls.productId"
                [options]="serviceOptions(row)"
              />
              <bba-field
                data-testid="line-description"
                [label]="'partners.contracts.lines.description' | translate"
                [control]="row.controls.description"
                [maxLength]="descriptionMax"
              />
              @if (row.controls.kind.value === 'PUESTO') {
                <bba-field
                  data-testid="line-schedule"
                  [label]="'partners.contracts.lines.schedule' | translate"
                  [control]="row.controls.schedule"
                  [maxLength]="scheduleMax"
                />
                <bba-field
                  data-testid="line-shift"
                  [inputMode]="'decimal'"
                  [label]="'partners.contracts.lines.shiftHours' | translate"
                  [control]="row.controls.shiftHours"
                />
                <bba-field
                  data-testid="line-monthly"
                  [inputMode]="'decimal'"
                  [label]="'partners.contracts.lines.monthlyHours' | translate"
                  [control]="row.controls.monthlyHours"
                />
              } @else {
                <bba-field
                  data-testid="line-quantity"
                  [inputMode]="'decimal'"
                  [label]="'partners.contracts.lines.quantity' | translate"
                  [control]="row.controls.quantity"
                />
              }
              <bba-date-input [label]="'partners.contracts.validFrom' | translate" [control]="row.controls.validFrom" />
              <bba-date-input [label]="'partners.contracts.validTo' | translate" [control]="row.controls.validTo" />
            </div>
            @if (problems(i).length > 0) {
              <p class="problems" data-testid="line-problems" role="alert">{{ problems(i).join(' · ') }}</p>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                icon="close"
                data-testid="line-remove"
                [label]="'partners.contracts.remove' | translate"
                [disabled]="saving()"
                (clicked)="remove(i)"
              />
            </div>
          </fieldset>
        } @empty {
          <p class="text-secondary">{{ 'partners.contracts.lines.none' | translate }}</p>
        }
        <div class="add">
          <bba-button
            icon="add"
            data-testid="line-add-post"
            [label]="'partners.contracts.lines.addPost' | translate"
            [disabled]="saving() || rows().length >= linesMax"
            (clicked)="add('PUESTO')"
          />
          <bba-button
            icon="add"
            data-testid="line-add-rental"
            [label]="'partners.contracts.lines.addRental' | translate"
            [disabled]="saving() || rows().length >= linesMax"
            (clicked)="add('RENTA')"
          />
        </div>
      </div>
      @if (failure(); as failure) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'partners.contracts.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="check"
        data-testid="lines-save"
        [label]="'partners.contracts.lines.save' | translate"
        [loading]="saving()"
        (clicked)="save()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p {
      margin: 0;
    }
    .line {
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      padding: var(--space-3) var(--space-4);
      margin: 0;
    }
    legend {
      padding: 0 var(--space-2);
      font-weight: var(--font-weight-semibold);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(12rem, 1fr));
      gap: var(--space-3);
    }
    .row-actions,
    .add {
      display: flex;
      gap: var(--space-2);
    }
    .row-actions {
      justify-content: flex-end;
    }
    .problems {
      color: var(--danger);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ContractLinesDialog {
  protected readonly data = inject<ContractLinesDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ContractLinesDialog, boolean>>(MatDialogRef);
  private readonly api = inject(CliApi);
  private readonly inv = inject(InvApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);

  protected readonly descriptionMax = LINE_DESCRIPTION_MAX;
  protected readonly scheduleMax = LINE_SCHEDULE_MAX;
  protected readonly linesMax = LINES_MAX;
  protected readonly kinds: readonly SelectOption[] = LINE_KINDS.map((value) => ({
    value,
    label: this.t(`kinds.${value}`)
  }));
  /** An ended line is read only and sent back as it is (UC-CLI-023 A1). */
  private readonly ended = this.data.contract.lines.filter((line) => line.ended);
  protected readonly rows = signal<readonly Row[]>(
    this.data.contract.lines.filter((line) => !line.ended).map((line) => this.row(lineDraftOf(line)))
  );
  /** The company's active services (with `product.read`); a kept line keeps its own. */
  private readonly services = signal<readonly ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly issues = signal<readonly string[][]>([]);

  constructor() {
    if (this.session.can('product.read')) void this.loadServices();
  }

  protected numberOf(row: Row): number | null {
    return this.data.contract.lines.find((line) => line.id === row.controls.id.value)?.number ?? null;
  }

  /** The active services, plus a kept line's own. */
  protected serviceOptions(row: Row): readonly ComboOption[] {
    const own = this.data.contract.lines.find((line) => line.id === row.controls.id.value)?.product;
    if (!own || this.services().some((option) => option.value === own.id)) return this.services();
    return [...this.services(), { value: own.id, label: own.name, code: own.code }];
  }

  protected problems(index: number): readonly string[] {
    return this.issues()[index] ?? [];
  }

  protected add(kind: string): void {
    this.rows.set([
      ...this.rows(),
      this.row({
        id: null,
        kind,
        productId: null,
        description: '',
        schedule: '',
        shiftHours: '',
        monthlyHours: '',
        quantity: '',
        validFrom: '',
        validTo: ''
      })
    ]);
  }

  protected remove(index: number): void {
    this.rows.set(this.rows().filter((_, i) => i !== index));
    this.issues.set([]);
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close(false);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    const drafts: LineDraft[] = this.rows().map((row) => {
      const value = row.getRawValue();
      return { ...value, kind: value.kind ?? 'PUESTO' };
    });
    const local = lineIssues(drafts).map((list) => list.map((issue) => this.t(`issue.${issue}`)));
    this.issues.set(local);
    if (local.some((list) => list.length > 0)) return;
    this.saving.set(true);
    this.ref.disableClose = true;
    try {
      await firstValueFrom(
        this.api.replaceCustomerContractLines(
          {
            path: { id: this.data.customer.id, contractId: this.data.contract.id },
            header: { 'If-Match': `"${this.data.customer.version}"` }
          },
          { lines: [...drafts.map(lineRequestOf), ...this.ended.map((line) => lineRequestOf(lineDraftOf(line)))] }
        )
      );
      this.ref.close(true);
    } catch (error) {
      const failure = toApiError(error);
      const byRow: string[][] = drafts.map(() => []);
      const line = Number(failure.params['line']);
      if (failure.code === 'CLI_CONTRACT_LINE_KIND_INVALID' && byRow[line - 1]) {
        byRow[line - 1].push(this.t(`issue.${failure.params['reason'] === 'NOT_SERVICE' ? 'notService' : 'fields'}`));
      }
      for (const item of failure.fieldErrors) {
        const match = /^lines\[(\d+)\]\.(\w+)$/.exec(item.field);
        if (match && byRow[Number(match[1])]) {
          byRow[Number(match[1])].push(
            this.translate.instant('partners.contracts.refused', {
              field: this.t(`field.${match[2]}`),
              problem: this.translate.instant(fieldErrorKey(item.code))
            }) as string
          );
        }
      }
      this.issues.set(byRow);
      this.failure.set(
        failure.fieldErrors.length > 0 || failure.code === 'CLI_CONTRACT_LINE_KIND_INVALID'
          ? { key: 'partners.contracts.lines.refusedRows', params: {} }
          : { key: errorKey(failure.code), params: failure.params }
      );
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }

  private async loadServices(): Promise<void> {
    const page = await firstValueFrom(this.inv.listProducts({ query: { kind: ['SERVICIO'], active: true, size: 200, sort: 'name' } }));
    this.services.set(page.items.map((product) => ({ value: product.id, label: product.name, code: product.code })));
  }

  /** A kept line's kind and service never change (UC-CLI-023 E2): their controls are disabled, and read raw at the save. */
  private row(draft: LineDraft): Row {
    const kept = draft.id !== null;
    return new FormGroup({
      id: new FormControl<string | null>(draft.id),
      kind: new FormControl<string | null>({ value: draft.kind, disabled: kept }),
      productId: new FormControl<string | null>({ value: draft.productId, disabled: kept }),
      description: new FormControl(draft.description, { nonNullable: true }),
      schedule: new FormControl(draft.schedule, { nonNullable: true }),
      shiftHours: new FormControl(draft.shiftHours, { nonNullable: true }),
      monthlyHours: new FormControl(draft.monthlyHours, { nonNullable: true }),
      quantity: new FormControl(draft.quantity, { nonNullable: true }),
      validFrom: new FormControl(draft.validFrom, { nonNullable: true }),
      validTo: new FormControl(draft.validTo, { nonNullable: true })
    });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.contracts.lines.${key}`, params) as string;
  }
}
