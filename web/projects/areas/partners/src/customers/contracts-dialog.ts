import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { DimApi } from '@bba/api/dim';
import { SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  CONTRACTS_MAX,
  CONTRACT_REFERENCE_MAX,
  CONTRACT_UNIT_MAX,
  type ContractDraft,
  FREQUENCIES,
  contractIssues,
  draftOf,
  requestOf
} from './contract-rules';

export interface ContractsDialogData {
  readonly customer: CustomerResponse;
}

type Row = FormGroup<{
  reference: FormControl<string>;
  businessLineId: FormControl<string | null>;
  unit: FormControl<string>;
  validFrom: FormControl<string>;
  validTo: FormControl<string>;
  frequency: FormControl<string | null>;
  branchId: FormControl<string | null>;
  projectId: FormControl<string | null>;
}>;

/**
 * "Editar contratos" (UC-CLI-015; BR-CLI-016): an institutional customer's contracts replaced whole, in place (no new approval
 * round). A contract keeps its row by its reference, whatever its case; one removed here is deleted. The browser checks what it can
 * (a reference and a unit, references unique, the dates in order); the server checks again and its refusals are shown by row.
 * Closes with the customer.
 */
@Component({
  selector: 'bba-customer-contracts-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    DateInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'partners.contracts.dialogTitle' | translate: { name: data.customer.legalName } }}</h2>
    <mat-dialog-content>
      <div class="form-stack">
        <p class="text-secondary">{{ 'partners.contracts.note' | translate }}</p>
        @for (row of rows(); track row; let i = $index) {
          <fieldset class="contract" data-testid="contract-row">
            <legend>{{ 'partners.contracts.rowTitle' | translate: { number: i + 1 } }}</legend>
            <div class="grid">
              <bba-field
                data-testid="contract-reference"
                [label]="'partners.contracts.reference' | translate"
                [control]="row.controls.reference"
                [maxLength]="referenceMax"
              />
              <bba-field
                data-testid="contract-unit"
                [label]="'partners.contracts.unit' | translate"
                [control]="row.controls.unit"
                [maxLength]="unitMax"
              />
              @if (lines().length > 0) {
                <bba-select
                  data-testid="contract-line"
                  [label]="'partners.contracts.businessLine' | translate"
                  [control]="row.controls.businessLineId"
                  [options]="lineOptions(row)"
                  [emptyLabel]="'partners.contracts.noLine' | translate"
                />
              }
              <bba-date-input [label]="'partners.contracts.validFrom' | translate" [control]="row.controls.validFrom" />
              <bba-date-input [label]="'partners.contracts.validTo' | translate" [control]="row.controls.validTo" />
              <bba-select
                data-testid="contract-frequency"
                [label]="'partners.contracts.frequency' | translate"
                [control]="row.controls.frequency"
                [options]="frequencies"
                [emptyLabel]="'partners.contracts.noFrequency' | translate"
              />
              @if (branches().length > 0) {
                <bba-select
                  data-testid="contract-branch"
                  [label]="'partners.contracts.branch' | translate"
                  [control]="row.controls.branchId"
                  [options]="dimensionOptions(row.controls.branchId.value, branches(), 'branch')"
                  [emptyLabel]="'partners.contracts.noBranch' | translate"
                />
              }
              @if (projects().length > 0) {
                <bba-select
                  data-testid="contract-project"
                  [label]="'partners.contracts.project' | translate"
                  [control]="row.controls.projectId"
                  [options]="dimensionOptions(row.controls.projectId.value, projects(), 'project')"
                  [emptyLabel]="'partners.contracts.noProject' | translate"
                />
              }
            </div>
            @if (problems(i).length > 0) {
              <p class="problems" data-testid="contract-problems" role="alert">{{ problems(i).join(' · ') }}</p>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                icon="close"
                data-testid="contract-remove"
                [label]="'partners.contracts.remove' | translate"
                [disabled]="saving()"
                (clicked)="remove(i)"
              />
            </div>
          </fieldset>
        } @empty {
          <p class="text-secondary" data-testid="contracts-none">{{ 'partners.contracts.none' | translate }}</p>
        }
        <div>
          <bba-button
            icon="add"
            data-testid="contract-add"
            [label]="'partners.contracts.add' | translate"
            [disabled]="saving() || rows().length >= contractsMax"
            (clicked)="add()"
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
        data-testid="contracts-save"
        [label]="'partners.contracts.save' | translate"
        [loading]="saving()"
        (clicked)="save()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p {
      margin: 0;
    }
    .contract {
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
    .row-actions {
      display: flex;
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
export class ContractsDialog {
  protected readonly data = inject<ContractsDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ContractsDialog, CustomerResponse>>(MatDialogRef);
  private readonly api = inject(CliApi);
  private readonly dim = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);

  protected readonly referenceMax = CONTRACT_REFERENCE_MAX;
  protected readonly unitMax = CONTRACT_UNIT_MAX;
  protected readonly contractsMax = CONTRACTS_MAX;
  /** The contracts still in force are edited; an ended one is read only and sent back as it is (UC-CLI-015 A2). */
  private readonly ended = (this.data.customer.contracts ?? []).filter((contract) => contract.ended);
  protected readonly rows = signal<readonly Row[]>(
    (this.data.customer.contracts ?? []).filter((contract) => !contract.ended).map((contract) => this.row(draftOf(contract)))
  );
  /** The references (lower case) of the contracts with a post: they keep a project (E6). */
  private readonly withPosts = new Set(
    (this.data.customer.contracts ?? [])
      .filter((contract) => contract.lines.some((line) => line.kind === 'PUESTO'))
      .map((contract) => contract.reference.toLowerCase())
  );
  protected readonly frequencies: readonly SelectOption[] = FREQUENCIES.map((value) => ({
    value,
    label: this.translate.instant(`partners.contracts.frequencies.${value}`) as string
  }));
  protected readonly branches = signal<readonly SelectOption[]>([]);
  protected readonly projects = signal<readonly SelectOption[]>([]);
  /** The company's active business lines (with `dimension.read`); none hides the picker, and a kept contract keeps its line. */
  protected readonly lines = signal<readonly SelectOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The browser's issues and, after a refusal, the server's, by row. */
  private readonly issues = signal<readonly string[][]>([]);

  constructor() {
    if (this.session.can('dimension.read')) {
      void loadDimensionOptions(this.dim).then((options) => {
        const label = (option: { value: string; code?: string; label: string }) => ({
          value: option.value,
          label: `${option.code} · ${option.label}`
        });
        this.lines.set(options['business-lines'].map(label));
        this.branches.set(options.branches.map(label));
        this.projects.set(options.projects.map(label));
      });
    }
  }

  /** The active lines, plus a kept contract's own line when it is no longer active. */
  protected lineOptions(row: Row): readonly SelectOption[] {
    const own = row.controls.businessLineId.value;
    if (!own || this.lines().some((option) => option.value === own)) return this.lines();
    const stored = (this.data.customer.contracts ?? []).find((contract) => contract.businessLine?.id === own)?.businessLine;
    return stored ? [...this.lines(), { value: stored.id, label: `${stored.code} · ${stored.name}` }] : this.lines();
  }

  /** The active values, plus a kept contract's own value when it is no longer active. */
  protected dimensionOptions(own: string | null, active: readonly SelectOption[], kind: 'branch' | 'project'): readonly SelectOption[] {
    if (!own || active.some((option) => option.value === own)) return active;
    const stored = (this.data.customer.contracts ?? []).map((contract) => contract[kind]).find((value) => value?.id === own);
    return stored ? [...active, { value: stored.id, label: `${stored.code} · ${stored.name}` }] : active;
  }

  protected problems(index: number): readonly string[] {
    return this.issues()[index] ?? [];
  }

  protected add(): void {
    this.rows.set([
      ...this.rows(),
      this.row({
        reference: '',
        businessLineId: null,
        unit: '',
        validFrom: '',
        validTo: '',
        frequency: null,
        branchId: null,
        projectId: null
      })
    ]);
  }

  protected remove(index: number): void {
    this.rows.set(this.rows().filter((_, i) => i !== index));
    this.issues.set([]);
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    const drafts: ContractDraft[] = this.rows().map((row) => row.getRawValue());
    const local = contractIssues(drafts, this.withPosts).map((list) => list.map((issue) => this.t(`issue.${issue}`)));
    this.issues.set(local);
    if (local.some((list) => list.length > 0)) return;
    this.saving.set(true);
    this.ref.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.replaceCustomerContracts(
          { path: { id: this.data.customer.id }, header: { 'If-Match': `"${this.data.customer.version}"` } },
          { contracts: [...drafts.map(requestOf), ...this.ended.map((contract) => requestOf(draftOf(contract)))] }
        )
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      const byRow: string[][] = drafts.map(() => []);
      const other: { field: string; code: string }[] = [];
      for (const item of failure.fieldErrors) {
        const match = /^contracts\[(\d+)\]\.(\w+)$/.exec(item.field);
        if (match && byRow[Number(match[1])]) {
          byRow[Number(match[1])].push(
            this.t('refused', { field: this.t(match[2]), problem: this.translate.instant(fieldErrorKey(item.code)) as string })
          );
        } else {
          other.push(item);
        }
      }
      this.issues.set(byRow);
      this.failure.set(
        failure.fieldErrors.length === 0
          ? { key: errorKey(failure.code), params: failure.params }
          : other.length > 0
            ? { key: 'partners.contracts.refusedBody', params: { problem: this.translate.instant(fieldErrorKey(other[0].code)) } }
            : { key: 'partners.contracts.refusedRows', params: {} }
      );
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }

  private row(draft: ContractDraft): Row {
    return new FormGroup({
      reference: new FormControl(draft.reference, { nonNullable: true }),
      businessLineId: new FormControl<string | null>(draft.businessLineId),
      unit: new FormControl(draft.unit, { nonNullable: true }),
      validFrom: new FormControl(draft.validFrom, { nonNullable: true }),
      validTo: new FormControl(draft.validTo, { nonNullable: true }),
      frequency: new FormControl<string | null>(draft.frequency),
      branchId: new FormControl<string | null>(draft.branchId),
      projectId: new FormControl<string | null>(draft.projectId)
    });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.contracts.${key}`, params) as string;
  }
}
