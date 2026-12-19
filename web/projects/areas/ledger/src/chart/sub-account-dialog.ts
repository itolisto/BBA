import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountCreateRequest } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, SelectComponent, SwitchComponent, type SelectOption } from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Account, childLength } from './chart-tree';

/**
 * What the chart hands the dialog. `parents` is null when the parent is fixed (opened from the card) and the active grouping
 * accounts of the open drawer when the dialog is opened from the chart's header (UC-COA-005 A3). `proposeFor` is the code the
 * chart proposes under a parent, null when none is left. `sibling` is the code of the posting account the header preselected the
 * parent of, for the hint.
 */
export interface SubAccountDialogData {
  readonly parent: Account;
  readonly parents: readonly Account[] | null;
  readonly proposeFor: (parent: Account) => string | null;
  readonly sibling: string | null;
}

/** The three default dimensions of a posting account (BR-DIM-002): the field the API takes and the kind of their values. */
const DEFAULTS = [
  {
    field: 'defaultCostCenterId',
    kind: 'cost-centers',
    label: 'ledger.card.settings.defaultCostCenter',
    none: 'ledger.card.settings.byOperation'
  },
  {
    field: 'defaultBusinessLineId',
    kind: 'business-lines',
    label: 'ledger.card.settings.defaultBusinessLine',
    none: 'ledger.card.settings.byOperation'
  },
  { field: 'defaultProjectId', kind: 'projects', label: 'ledger.card.settings.defaultProject', none: 'ledger.card.settings.noProject' }
] as const;

/** The codes of UC-COA-005 that belong on the code field rather than above the actions. */
const CODE_ERRORS = new Set(['COA_CODE_IN_USE', 'COA_CODE_NOT_UNDER_PARENT']);

/**
 * "Nueva subcuenta" (UC-COA-005 steps 2 to 4): the parent (read only from the card, a picker from the chart's header), the
 * proposed code, the name, what the account will be and, for a posting account and a holder of `account.update`, its control
 * settings and default dimensions (A4). The dialog owns its request, with one `Idempotency-Key` for its whole life, and answers
 * the created account.
 */
@Component({
  selector: 'bba-sub-account-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    TranslatePipe,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    SwitchComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'ledger.subAccount.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()">
      <mat-dialog-content>
        <div class="form-stack fields">
          @if (data.parents) {
            <bba-select
              data-testid="sub-account-parent"
              [label]="'ledger.subAccount.parent' | translate"
              [control]="parentControl"
              [options]="parentOptions"
              [hint]="siblingHint()"
            />
          } @else {
            <p class="parent" data-testid="sub-account-parent-fixed">
              <span class="text-overline">{{ 'ledger.subAccount.parent' | translate }}</span>
              <span>{{ parent().code }} · {{ parent().name }}</span>
            </p>
          }
          <bba-field
            [label]="'ledger.subAccount.code' | translate: { digits: length() }"
            [control]="code"
            inputMode="numeric"
            [maxLength]="length()"
            [hint]="'ledger.subAccount.codeHint' | translate: { parent: parent().code }"
          />
          <bba-field [label]="'ledger.subAccount.name' | translate" [control]="name" [maxLength]="nameLength" />
        </div>
        <p class="role" data-testid="sub-account-role">
          {{ 'ledger.subAccount.level' | translate: { level: level() } }}.
          {{ (posting() ? 'ledger.subAccount.posting' : 'ledger.subAccount.grouping') | translate }}
        </p>
        <p class="text-caption">{{ 'ledger.subAccount.note' | translate }}</p>
        @if (posting() && canSetSettings) {
          <section class="form-stack settings" data-testid="sub-account-settings">
            <h3 class="text-overline">{{ 'ledger.subAccount.settingsHeading' | translate }}</h3>
            <bba-switch [label]="'ledger.card.settings.requireCostCenter' | translate" [control]="requireCostCenter" />
            <bba-switch [label]="'ledger.card.settings.requireBusinessLine' | translate" [control]="requireBusinessLine" />
            <bba-switch [label]="'ledger.card.settings.requireProject' | translate" [control]="requireProject" />
            @if (canReadDimensions) {
              @for (d of defaults; track d.field) {
                <bba-select
                  [attr.data-testid]="'sub-account-' + d.field"
                  [label]="d.label | translate"
                  [control]="defaultControls[d.field]"
                  [options]="options(d.kind)"
                  [emptyLabel]="d.none | translate"
                />
              }
            }
          </section>
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'ledger.subAccount.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button type="submit" variant="filled" icon="add" [label]="'ledger.subAccount.create' | translate" [loading]="saving()" />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .fields,
    .role,
    .settings,
    .form-error {
      margin-top: var(--space-4);
    }
    .parent {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .role + .text-caption {
      margin-top: var(--space-1);
    }
  `
})
export class SubAccountDialogComponent {
  protected readonly data = inject<SubAccountDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<SubAccountDialogComponent, Account>>(MatDialogRef);
  private readonly api = inject(CoaApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  private readonly session = inject(SessionStore);
  private readonly dimensionsApi = inject(DimApi);

  protected readonly nameLength = 200;
  protected readonly defaults = DEFAULTS;
  protected readonly parent = signal<Account>(this.data.parent);
  /** The code length of the level below the parent (BR-COA-006); a parent at level 6 is never offered. */
  protected readonly length = computed(() => childLength(this.parent().code) ?? 9);
  protected readonly level = computed(() => this.parent().level + 1);
  protected readonly posting = computed(() => this.length() === 9);
  /** The settings are `account.update`'s (UC-COA-004), so only its holders see them (E9). */
  protected readonly canSetSettings = this.session.can('account.update');
  protected readonly canReadDimensions = this.session.can('dimension.read');
  private readonly dimensionOptions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly parentControl = new FormControl(this.data.parent.id, { nonNullable: true });
  protected readonly parentOptions: SelectOption[] = (this.data.parents ?? []).map((account) => ({
    value: account.id,
    label: `${account.code} · ${account.name}`
  }));
  /** "La nueva subcuenta quedará al mismo nivel que …": only while the parent is the one the selected posting account hangs from. */
  protected readonly siblingHint = computed(() =>
    this.data.sibling !== null && this.parent().id === this.data.parent.id
      ? (this.translate.instant('ledger.subAccount.sameLevel', { code: this.data.sibling }) as string)
      : null
  );
  protected readonly code = new FormControl(this.data.proposeFor(this.data.parent) ?? this.data.parent.code, {
    nonNullable: true,
    validators: [Validators.required]
  });
  protected readonly name = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(200)] });
  protected readonly requireCostCenter = new FormControl(false, { nonNullable: true });
  protected readonly requireBusinessLine = new FormControl(false, { nonNullable: true });
  protected readonly requireProject = new FormControl(false, { nonNullable: true });
  protected readonly defaultControls = {
    defaultCostCenterId: new FormControl<string | null>(null),
    defaultBusinessLineId: new FormControl<string | null>(null),
    defaultProjectId: new FormControl<string | null>(null)
  };
  /** The fields as one form, so Enter and "Crear" submit through Angular, never as a page's own form. */
  protected readonly form = new FormGroup({ code: this.code, name: this.name });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    // A changed parent re-proposes the code; the level and the role follow from it (UC-COA-005 A3).
    this.parentControl.valueChanges.subscribe((id) => {
      const next = this.data.parents?.find((account) => account.id === id);
      if (!next) return;
      this.parent.set(next);
      this.code.setValue(this.data.proposeFor(next) ?? next.code);
      this.code.setErrors(null);
    });
    if (this.canSetSettings && this.canReadDimensions) {
      loadDimensionOptions(this.dimensionsApi).then(
        (options) => this.dimensionOptions.set(options),
        () => this.dimensionOptions.set(NO_DIMENSIONS)
      );
    }
  }

  protected options(kind: (typeof DEFAULTS)[number]['kind']): SelectOption[] {
    return this.dimensionOptions()[kind].map((o) => ({ value: o.value, label: `${o.code} · ${o.label}` }));
  }

  /** Only what was set is sent: the three flags that are on, the defaults that are chosen (A4); nothing for a grouping account. */
  private body(code: string): AccountCreateRequest {
    const body: AccountCreateRequest = { parentId: this.parent().id, code, name: this.name.value.trim() };
    if (!this.posting() || !this.canSetSettings) return body;
    if (this.requireCostCenter.value) body.requireCostCenter = true;
    if (this.requireBusinessLine.value) body.requireBusinessLine = true;
    if (this.requireProject.value) body.requireProject = true;
    for (const d of DEFAULTS) {
      const value = this.defaultControls[d.field].value;
      if (value) body[d.field] = value;
    }
    return body;
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.code.markAsTouched();
    this.name.markAsTouched();
    const code = this.code.value.trim();
    // The shape of the code is checked here too, with the API's own text, so a typo does not cost a request (BR-COA-006).
    if (this.code.valid && (!/^\d+$/.test(code) || !code.startsWith(this.parent().code) || code.length !== this.length())) {
      this.code.setErrors({
        server: { key: errorKey('COA_CODE_NOT_UNDER_PARENT'), params: { parentCode: this.parent().code, length: this.length() } }
      });
    }
    if (this.code.invalid || this.name.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const created = await firstValueFrom(this.api.createAccount({ header: { 'Idempotency-Key': this.key.current() } }, this.body(code)));
      this.ref.close(created);
    } catch (error) {
      const failure = toApiError(error);
      if (CODE_ERRORS.has(failure.code)) {
        this.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = item.field === 'code' ? this.code : item.field === 'name' ? this.name : null;
          if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      // A refused request did nothing, so the next attempt is a new one; after a lost answer the same key is sent again.
      if (failure.status >= 400 && failure.status < 500) this.key.renew();
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
