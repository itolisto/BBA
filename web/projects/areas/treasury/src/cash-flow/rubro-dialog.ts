import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashFlowRubroResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, type SelectOption, SelectComponent, SwitchComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACTIVITIES, CODE_LENGTH, NAME_LENGTH, type Activity, isRubroCode, rubroChanges, rubroCodeFrom } from './cash-flow-map-rules';

export interface RubroDialogData {
  /** The rubro to change, or null to create one. */
  readonly rubro: CashFlowRubroResponse | null;
}

/** BR-TRE-017: the code's shape, said in the field's own words. */
function codeShape(control: AbstractControl<string>): ValidationErrors | null {
  const value = control.value.trim();
  return value === '' || isRubroCode(value) ? null : { server: { key: 'treasury.flow.dialog.codeShape', params: {} } };
}

const OWN_TEXTS: Readonly<Record<string, readonly string[]>> = { code: ['NOT_UNIQUE'], name: ['NOT_UNIQUE'] };

/**
 * "Nuevo rubro" (UC-TRE-028) and "Editar rubro" (UC-TRE-029): code (create only, it never changes), name, activity and, on a change,
 * whether it is active. A create carries one `Idempotency-Key` for the dialog's life; a change sends only what changed with the
 * version it opened with as `If-Match`, and a `412` reloads the rubro, keeps what was typed and says so. Closes with the saved rubro.
 */
@Component({
  selector: 'bba-rubro-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    SwitchComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (baseline() ? 'treasury.flow.dialog.editTitle' : 'treasury.flow.dialog.newTitle') | translate: { name: baseline()?.name } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (conflict()) {
            <bba-banner tone="warning" data-testid="conflict">{{ 'treasury.flow.dialog.conflict' | translate }}</bba-banner>
          }
          @if (baseline()) {
            <bba-field [label]="'treasury.flow.fields.code' | translate" [control]="lockedCode" name="code" data-testid="code-locked" />
          } @else {
            <bba-field
              [label]="'treasury.flow.fields.code' | translate"
              [control]="form.controls.code"
              [maxLength]="codeLength"
              [hint]="'treasury.flow.dialog.codeHint' | translate"
              name="code"
            />
          }
          <bba-field
            [label]="'treasury.flow.fields.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
            name="name"
          />
          <bba-select
            [label]="'treasury.flow.fields.activity' | translate"
            [control]="form.controls.activity"
            [options]="activities"
            data-testid="activity"
          />
          @if (baseline()) {
            <bba-switch
              [label]="'treasury.flow.fields.active' | translate"
              [control]="form.controls.active"
              [hint]="'treasury.flow.dialog.activeHint' | translate"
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
        <bba-button variant="text" [label]="'treasury.flow.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="baseline() ? 'check' : 'add'"
          data-testid="save-rubro"
          [label]="(baseline() ? 'treasury.flow.dialog.save' : 'treasury.flow.dialog.create') | translate"
          [loading]="saving()"
        />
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
  `
})
export class RubroDialog implements OnInit {
  private readonly data = inject<RubroDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<RubroDialog, CashFlowRubroResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  private readonly destroy = inject(DestroyRef);
  /** The code follows the name until the person types one of their own. */
  private codeEdited = false;

  protected readonly codeLength = CODE_LENGTH;
  protected readonly nameLength = NAME_LENGTH;
  protected readonly baseline = signal<CashFlowRubroResponse | null>(this.data.rubro);
  protected readonly activities: SelectOption[] = ACTIVITIES.map((value) => ({
    value,
    label: this.translate.instant(`treasury.flow.activity.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    code: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(CODE_LENGTH), codeShape] }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    activity: new FormControl<string | null>('OPERACION', { validators: [Validators.required] }),
    active: new FormControl(true, { nonNullable: true })
  });
  protected readonly lockedCode = new FormControl({ value: this.data.rubro?.code ?? '', disabled: true }, { nonNullable: true });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);

  ngOnInit(): void {
    const rubro = this.baseline();
    if (rubro) {
      this.form.controls.code.clearValidators();
      this.form.controls.code.updateValueAndValidity();
      this.form.setValue({ code: rubro.code, name: rubro.name, activity: rubro.activity, active: rubro.active });
      return;
    }
    this.form.controls.name.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((name) => {
      if (!this.codeEdited) this.form.controls.code.setValue(rubroCodeFrom(name), { emitEvent: false });
    });
    this.form.controls.code.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => (this.codeEdited = true));
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const value = this.form.getRawValue();
    const activity = value.activity as Activity;
    const body = current ? rubroChanges(current, { name: value.name, activity, active: value.active }) : null;
    if (current && body && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(
            this.api.updateCashFlowRubro({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body!)
          )
        : await firstValueFrom(
            this.api.createCashFlowRubro(
              { header: { 'Idempotency-Key': this.key.current() } },
              { code: value.code.trim(), name: value.name.trim(), activity }
            )
          );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-TRE-029 E2: the next save compares with what is stored now; the form keeps what was typed.
        await this.reloadBaseline(current.id);
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const text = OWN_TEXTS[field.field]?.includes(field.code)
            ? `treasury.flow.fieldErrors.${field.field}.${field.code}`
            : fieldErrorKey(field.code);
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: text, params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        const own = OWN_TEXTS[first.field]?.includes(first.code)
          ? `treasury.flow.fieldErrors.${first.field}.${first.code}`
          : fieldErrorKey(first.code);
        this.failure.set({ key: own, params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async reloadBaseline(id: string): Promise<void> {
    try {
      const all = await firstValueFrom(this.api.listCashFlowRubros());
      const fresh = all.items.find((item) => item.id === id);
      if (fresh) {
        this.baseline.set(fresh);
        this.conflict.set(true);
      }
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }
}
