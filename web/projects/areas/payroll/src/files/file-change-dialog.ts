import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { EmployeeResponse, FileChangeResponse, LabourFileResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { SupApi } from '@bba/api/sup';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  type ToggleOption,
  formatMoney
} from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  EMPLOYEE_FIELDS,
  FILE_SCOPES,
  type FieldSpec,
  type FileScope,
  SCOPE_FIELDS,
  SETTINGS_FIELDS,
  WEEKDAY_VALUES,
  changedFields,
  isMaskedNumber,
  supportRequired,
  toText
} from './file-change-rules';
import { missingParameterParams } from '../payroll-rules';

export interface FileChangeDialogData {
  readonly file: LabourFileResponse;
  /** A draft to complete or a returned request to correct (UC-PRL-113): the scope is fixed, the dialog sends `PUT`. */
  readonly change?: FileChangeResponse;
}

/**
 * "Editar" a labour file (UC-PRL-112, UC-PRL-113; BR-PRL-077; V338's modal, ASTRA338 L38599-38709): the file changes only through a
 * request in one of five scopes, authorised by another person. The tabs are the scopes; each shows the values in force and the person
 * changes what is wrong, gives the reason (optional for the book) and sends, or keeps a draft. `before` is what the dialog saw when it
 * opened, the account number as the API showed it (masked for a reader who may not see it whole, TC-PRL-112-11: the form never holds it,
 * a number typed is the change), `after` the changed fields only. The employee's record and the company's settings are read for the
 * fields that live there; one that cannot be read is left out. Every refusal, the stale values included, shows in the dialog.
 */
@Component({
  selector: 'bba-file-change-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    BannerComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.dialog.editTitle' | translate: { code: file.employeeCode } }}</h2>
    <mat-dialog-content>
      <p class="text-secondary intro">{{ 'payroll.fileChange.intro' | translate }}</p>
      @if (change && change.status === 'DEVUELTA' && change.decisionNote) {
        <bba-banner tone="warning" data-testid="returned-note">{{
          'payroll.requests.returnedNote' | translate: { note: change.decisionNote }
        }}</bba-banner>
      }
      <bba-button-toggle-group
        data-testid="file-scopes"
        [label]="'payroll.fileChange.scopes' | translate"
        [options]="scopeOptions"
        [multiple]="false"
        [selected]="[scope()]"
        (selectedChange)="pick($event)"
      />
      @if (ready()) {
        <div class="form-stack fields">
          @for (spec of specs(); track spec.name) {
            @switch (spec.kind) {
              @case ('date') {
                <bba-date-input
                  [attr.data-testid]="'fc-' + spec.name"
                  [name]="spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                />
              }
              @case ('enum') {
                <bba-select
                  [attr.data-testid]="'fc-' + spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                  [options]="options[spec.name]"
                  [emptyLabel]="spec.required ? null : ('payroll.fileChange.none' | translate)"
                />
              }
              @case ('flag') {
                <bba-select
                  [attr.data-testid]="'fc-' + spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                  [options]="options[spec.name]"
                />
              }
              @case ('weekday') {
                <bba-select
                  [attr.data-testid]="'fc-' + spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                  [options]="options[spec.name]"
                  [emptyLabel]="'payroll.dialog.noRest' | translate"
                />
              }
              @case ('dimension') {
                <bba-combobox
                  [attr.data-testid]="'fc-' + spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                  [options]="dimensions()[spec.dimension!]"
                />
              }
              @default {
                <bba-field
                  [attr.data-testid]="'fc-' + spec.name"
                  [name]="spec.name"
                  [label]="'payroll.fileChange.fields.' + spec.name | translate"
                  [control]="$any(controls[spec.name])"
                  [maxLength]="spec.max ?? null"
                  [inputMode]="spec.kind === 'digits' ? 'numeric' : null"
                  [hint]="hint(spec)"
                />
              }
            }
          }
          @if (unreadable().length > 0) {
            <bba-banner tone="info" data-testid="fc-unreadable">{{ 'payroll.fileChange.unreadable' | translate }}</bba-banner>
          }
          <bba-field
            name="support"
            data-testid="fc-support"
            [multiline]="true"
            [label]="'payroll.fileChange.support' | translate"
            [hint]="(supportNeeded() ? 'payroll.fileChange.supportHint' : 'payroll.fileChange.supportOptional') | translate"
            [control]="support"
            [maxLength]="160"
          />
        </div>
      }
      @if (failure(); as failure) {
        <div class="form-error" role="alert" data-testid="fc-error">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      @if (!change || change.status === 'BORRADOR') {
        <bba-button
          variant="outlined"
          data-testid="fc-draft"
          [label]="'payroll.requests.saveDraft' | translate"
          [disabled]="saving() || !ready()"
          (clicked)="save(true)"
        />
      }
      <bba-button
        variant="filled"
        data-testid="fc-send"
        [label]="'payroll.requests.send' | translate"
        [loading]="saving()"
        [disabled]="!ready()"
        (clicked)="save(false)"
      />
    </mat-dialog-actions>
  `,
  styles: `
    .intro {
      margin: 0 0 var(--space-3);
    }
    .fields {
      margin-top: var(--space-3);
    }
  `
})
export class FileChangeDialog implements OnInit {
  private readonly data = inject<FileChangeDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<FileChangeDialog, FileChangeResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly sup = inject(SupApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly file = this.data.file;
  protected readonly change = this.data.change ?? null;
  protected readonly scope = signal<FileScope>(this.data.change ? (this.data.change.scope as FileScope) : 'IDENTIDAD');
  protected readonly specs = computed(() => SCOPE_FIELDS[this.scope()]);
  protected readonly saving = signal(false);
  protected readonly ready = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  /** The values in force when the dialog opened: the file's, the employee's and the settings' (`before` of the request). */
  private current: Record<string, unknown> = {};
  private readonly unseen = signal<ReadonlySet<string>>(new Set());
  protected readonly unreadable = computed(() => this.specs().filter((spec) => this.unseen().has(spec.name)));

  protected readonly scopeOptions: ToggleOption[] = FILE_SCOPES.map((scope) => ({
    value: scope,
    label: this.translate.instant(`payroll.fileChange.scope.${scope}`) as string
  }));

  /** One control for each field of every scope: a text, a date or a choice, empty for `null`. */
  protected readonly controls: Record<string, FormControl<string | null>> = Object.fromEntries(
    FILE_SCOPES.flatMap((scope) => SCOPE_FIELDS[scope]).map((spec) => [spec.name, new FormControl<string | null>('')])
  );
  protected readonly support = new FormControl(this.data.change?.support ?? '', { nonNullable: true });
  protected readonly options: Record<string, SelectOption[]> = Object.fromEntries(
    FILE_SCOPES.flatMap((scope) => SCOPE_FIELDS[scope])
      .filter((spec) => spec.kind === 'enum' || spec.kind === 'flag' || spec.kind === 'weekday')
      .map((spec) => [spec.name, this.optionsOf(spec)])
  );
  protected readonly supportNeeded = computed(() => supportRequired(this.scope(), false));

  ngOnInit(): void {
    void this.load();
  }

  protected pick(selected: readonly string[]): void {
    if (selected[0]) this.scope.set(selected[0] as FileScope);
  }

  protected hint(spec: FieldSpec): string | null {
    if (spec.name === 'bankAccountNumber' && this.current['bankAccountNumber']) {
      return this.translate.instant('payroll.fileChange.accountInForce', { number: String(this.current['bankAccountNumber']) }) as string;
    }
    return null;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  private optionsOf(spec: FieldSpec): SelectOption[] {
    const t = (key: string) => this.translate.instant(key) as string;
    if (spec.kind === 'flag')
      return [
        { value: 'true', label: t('payroll.fileChange.yes') },
        { value: 'false', label: t('payroll.fileChange.no') }
      ];
    if (spec.kind === 'weekday') return WEEKDAY_VALUES.map((value) => ({ value, label: t(`payroll.weekday.${value}`) }));
    return (spec.values ?? []).map((value) => ({ value, label: t(`payroll.${spec.labels}.${value}`) }));
  }

  /** The values in force, and the request's own over them when it is a draft or a returned one. */
  private async load(): Promise<void> {
    try {
      const [dimensions, employee, settings] = await Promise.all([
        loadDimensionOptions(this.dim),
        firstValueFrom(this.sup.getEmployee({ path: { id: this.file.employee.id } })).catch(() => null),
        firstValueFrom(this.api.getPayrollSettings()).catch(() => null)
      ]);
      this.dimensions.set(dimensions);
      this.current = this.currentValues(this.file, employee, settings?.employerIgssNumber);
      const unseen = new Set<string>();
      if (!employee) EMPLOYEE_FIELDS.forEach((name) => unseen.add(name));
      if (!settings) SETTINGS_FIELDS.forEach((name) => unseen.add(name));
      this.unseen.set(unseen);
      for (const [name, control] of Object.entries(this.controls)) {
        control.setValue(name === 'bankAccountNumber' ? '' : toText(this.current[name]));
        if (unseen.has(name)) control.disable({ emitEvent: false });
      }
      // A request's own values over those in force; a masked account number is never put back in the form.
      for (const [name, value] of Object.entries(this.data.change?.after ?? {}))
        if (this.controls[name] && !isMaskedNumber(value)) this.controls[name].setValue(toText(value));
      this.ready.set(true);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  private currentValues(file: LabourFileResponse, employee: EmployeeResponse | null, employerIgss: string | null | undefined) {
    return {
      givenNames: file.givenNames,
      surnames: file.surnames,
      cui: employee?.cui,
      birthDate: file.birthDate,
      address: file.address,
      phone: file.phone,
      igssNumber: file.igssNumber,
      licenceStatus: file.licenceStatus,
      licenceNumber: file.licenceNumber,
      employerIgssNumber: employerIgss,
      nationality: file.nationality,
      gender: file.gender,
      department: file.department,
      section: file.section,
      branchId: file.branchId,
      businessLineId: file.businessLineId,
      costCentreId: file.costCentreId,
      projectId: file.projectId,
      position: file.position,
      overtimeAllowed: file.overtimeAllowed,
      productivityAllowed: file.productivityAllowed,
      isrMethod: file.isrMethod,
      scheme: file.scheme,
      frequency: file.frequency,
      hireDate: file.hireDate,
      workCentre: file.workCentre,
      activity: file.activity,
      restWeekday: file.restWeekday,
      paymentMethod: file.paymentMethod,
      bankName: employee?.bankName,
      bankAccountType: employee?.bankAccountType,
      bankAccountNumber: employee?.bankAccountNumber
    } as Record<string, unknown>;
  }

  protected async save(draft: boolean): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const scope = this.scope();
    const support = this.support.value.trim();
    if (supportRequired(scope, draft) && support.length < 3) {
      this.support.setErrors({ server: { key: 'core.fieldErrors.REQUIRED', params: {} } });
      this.support.markAsTouched();
      return;
    }
    const entered = Object.fromEntries(Object.entries(this.controls).map(([name, control]) => [name, control.value]));
    const { before, after } = changedFields(scope, this.current, entered, this.unseen());
    if (Object.keys(after).length === 0) {
      this.failure.set({ key: errorKey('PRL_FILE_CHANGE_NO_CHANGE'), params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const body = { before, after, support: support === '' ? null : support, draft };
      const saved = this.change
        ? await firstValueFrom(
            this.api.updateFileChange({ path: { id: this.change.id }, header: { 'If-Match': `"${this.change.version}"` } }, body)
          )
        : await firstValueFrom(
            this.api.proposeFileChange(
              { path: { id: this.file.id }, header: { 'Idempotency-Key': this.key.current() } },
              { scope, ...body }
            )
          );
      this.dialogRef.close(saved);
    } catch (error) {
      this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private refused(failure: ReturnType<typeof toApiError>): void {
    if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
    if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const name = field.field.replace(/^(after|before)\./, '');
        const control = name === 'support' ? this.support : this.controls[name];
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
    } else if (failure.code === 'PRL_SALARY_BELOW_MINIMUM') {
      this.failure.set({ key: 'payroll.errors.belowMinimum', params: { minimum: formatMoney(Number(failure.params['minimum'])) } });
    } else if (failure.code === 'PRL_LEGAL_PARAMETER_MISSING') {
      this.failure.set({
        key: 'payroll.errors.missingParameter',
        params: missingParameterParams(this.translate, failure.params)
      });
    } else if (failure.code === 'PRL_REQUEST_STALE') {
      // The values in force moved since the dialog opened: the person reopens it to see the new ones.
      this.failure.set({ key: errorKey(failure.code), params: { fields: this.fieldNames(failure.params['fields']) } });
    } else {
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  private fieldNames(value: unknown): string {
    const names = Array.isArray(value) ? value.map(String) : [];
    return names.map((name) => this.translate.instant(`payroll.fileChange.fields.${name}`) as string).join(', ');
  }
}
