import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountResponse, ItemClassRequest } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, type ComboOption, ComboboxComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  ACCOUNT_KINDS,
  type AccountField,
  type CatalogueNode,
  accountOptions,
  branchAccountIds,
  ownIds,
  parentOptions,
  sameBranchAccounts
} from './catalogue-tree';
import { loadAccounts, loadBranches, loadBusinessLines, loadCatalogue } from './item-account-choices';

export interface ClassDialogData {
  /** The node to change, or null to create one. */
  readonly node: CatalogueNode | null;
  /** For a new node, the parent proposed (the selected class or family); null for a class. */
  readonly parent: CatalogueNode | null;
  /** The catalogue as loaded, for the parent picker and the inherited accounts. */
  readonly nodes: readonly CatalogueNode[];
}

const NAME_LENGTH = 100;
const CODE_LENGTH = 6;
type RefField = AccountField | 'businessLineId';
const REF_FIELDS: readonly RefField[] = ['inventoryAccountId', 'salesAccountId', 'costAccountId', 'businessLineId'];

/** A node's code (BR-INV-014): 1 to 6 capital letters or digits. */
function codeValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  return text === '' || /^[A-Z0-9]{1,6}$/.test(text) ? null : { server: { key: 'inventory.catalogue.dialog.codeInvalid', params: {} } };
}

/**
 * "Nuevo" (UC-INV-013) and "Editar" (UC-INV-014) of a class, family or subfamily. The code (upper case as it is typed) and the
 * parent are set only at creation, and the level follows from the parent (BR-INV-014). The accounts and the business line the
 * items under the node inherit are shown only to who holds `item_account.update` (BR-INV-015), and each picker only to who may
 * read its list (`account.read`, `dimension.read`); each says what applies when it is left empty. A create sends one
 * `Idempotency-Key` for the dialog's life; a change sends only what changed (an emptied picker as null) with the version shown as
 * `If-Match`, and on a `412` reloads the node and keeps what the user typed. Closes with the saved node.
 */
@Component({
  selector: 'bba-class-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    ComboboxComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ title() | translate: { code: baseline()?.path, parent: parent()?.name } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (baseline(); as node) {
            <dl class="fixed">
              <div>
                <dt>{{ 'inventory.catalogue.fields.code' | translate }}</dt>
                <dd class="mono" data-testid="fixed-code">{{ node.code }}</dd>
              </div>
              <div>
                <dt>{{ 'inventory.catalogue.fields.level' | translate }}</dt>
                <dd>{{ 'inventory.catalogue.level.' + node.level | translate }}</dd>
              </div>
              <div>
                <dt>{{ 'inventory.catalogue.fields.parent' | translate }}</dt>
                <dd>{{ parentText(node) }}</dd>
              </div>
            </dl>
          } @else {
            <bba-field
              [label]="'inventory.catalogue.fields.code' | translate"
              [control]="form.controls.code"
              [maxLength]="codeLength"
              [hint]="'inventory.catalogue.dialog.codeHint' | translate"
              name="code"
            />
          }
          <bba-field
            [label]="'inventory.catalogue.fields.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
            name="name"
          />
          @if (!baseline()) {
            <bba-combobox
              data-testid="parent"
              [label]="'inventory.catalogue.fields.parent' | translate"
              [control]="form.controls.parentId"
              [options]="parents"
              [hint]="'inventory.catalogue.dialog.parentHint' | translate"
            />
          }

          @if (canAccounts) {
            <section class="accounts" aria-labelledby="class-accounts">
              <h3 class="text-section" id="class-accounts">{{ 'inventory.catalogue.dialog.accounts' | translate }}</h3>
              <p class="text-secondary note">{{ 'inventory.catalogue.dialog.accountsNote' | translate }}</p>
              @if (readAccounts) {
                @for (kind of accountKinds; track kind.field) {
                  <bba-combobox
                    [attr.data-field]="kind.field"
                    [label]="'inventory.catalogue.fields.' + kind.key | translate"
                    [control]="ref(kind.field)"
                    [options]="accountOptionsFor(kind.field, kind.family)"
                    [hint]="inheritedHint(kind.key)"
                  />
                }
              } @else {
                <p class="text-secondary">{{ 'inventory.catalogue.dialog.noAccountRead' | translate }}</p>
              }
              @if (readDimensions) {
                <bba-combobox
                  data-field="businessLineId"
                  [label]="'inventory.catalogue.fields.businessLine' | translate"
                  [control]="form.controls.businessLineId"
                  [options]="businessLines()"
                  [hint]="inheritedHint('businessLine')"
                />
              } @else {
                <p class="text-secondary">{{ 'inventory.catalogue.dialog.noDimensionRead' | translate }}</p>
              }
            </section>
            @if (readAccounts && readDimensions && branches().length > 0) {
              <section class="accounts" aria-labelledby="class-branch-accounts" data-testid="branch-accounts">
                <h3 class="text-section" id="class-branch-accounts">{{ 'inventory.catalogue.dialog.branchAccounts' | translate }}</h3>
                <p class="text-secondary note">{{ 'inventory.catalogue.dialog.branchAccountsNote' | translate }}</p>
                @for (branch of branches(); track branch.id) {
                  <bba-combobox
                    [attr.data-branch]="branch.code"
                    [label]="branch.code + ' ' + branch.name"
                    [control]="branchControl(branch.id)"
                    [options]="branchAccountOptions(branch.id)"
                    [hint]="'inventory.catalogue.dialog.branchAccountHint' | translate"
                  />
                }
              </section>
            }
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
        <bba-button variant="text" [label]="'inventory.catalogue.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-class"
          [icon]="baseline() ? 'check' : 'add'"
          [label]="(baseline() ? 'inventory.catalogue.dialog.save' : 'inventory.catalogue.dialog.create') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    section {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    h3,
    .note {
      margin: 0;
    }
    .fixed {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-6);
      margin: 0;
    }
    .fixed div {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .fixed dt {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .fixed dd {
      margin: 0;
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ClassDialog implements OnInit {
  protected readonly data = inject<ClassDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ClassDialog, CatalogueNode>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = NAME_LENGTH;
  protected readonly codeLength = CODE_LENGTH;
  protected readonly accountKinds = ACCOUNT_KINDS;
  protected readonly canAccounts = this.session.can('item_account.update');
  protected readonly readAccounts = this.canAccounts && this.session.can('account.read');
  protected readonly readDimensions = this.canAccounts && this.session.can('dimension.read');
  protected readonly baseline = signal<CatalogueNode | null>(this.data.node);
  protected readonly parents: ComboOption[] = parentOptions(this.data.nodes);
  private readonly accounts = signal<AccountResponse[]>([]);
  protected readonly businessLines = signal<ComboOption[]>([]);
  /** T-PRICE stage 4 (R-21 b): the branches a sales account may be named for, and one picker per branch. */
  protected readonly branches = signal<{ id: string; code: string; name: string }[]>([]);
  private readonly branchControls = new Map<string, FormControl<string | null>>();
  protected branchStored: Record<string, string> = branchAccountIds(this.data.node);
  /** The branches in the order the last request sent them, to put a field error of `branchSalesAccounts[i]` under its picker. */
  private sentBranches: string[] = [];

  protected readonly form = new FormGroup({
    parentId: new FormControl<string | null>(this.data.parent?.id ?? null),
    code: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(CODE_LENGTH), codeValidator] }),
    name: new FormControl(this.data.node?.name ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(NAME_LENGTH)]
    }),
    inventoryAccountId: new FormControl<string | null>(null),
    salesAccountId: new FormControl<string | null>(null),
    costAccountId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null)
  });
  /** The parent chosen in the form (create) or the node's own (edit), for the inherited values. */
  private readonly parent = signal<CatalogueNode | null>(this.data.node ? this.parentOf(this.data.node) : this.data.parent);

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    const node = this.baseline();
    if (node) {
      this.form.patchValue(ownIds(node), { emitEvent: false });
      // The code and the parent never change (BR-INV-014): their controls leave the form's checks.
      this.form.controls.code.disable({ emitEvent: false });
      this.form.controls.parentId.disable({ emitEvent: false });
    }
    // A code is upper case (BR-INV-014): what is typed becomes upper case at once.
    this.form.controls.code.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const upper = value.toUpperCase();
      if (upper !== value) this.form.controls.code.setValue(upper);
    });
    this.form.controls.parentId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      this.parent.set(this.data.nodes.find((n) => n.id === id) ?? null);
    });
    if (this.readAccounts) void this.loadAccounts();
    if (this.readDimensions) void this.loadBusinessLines();
    if (this.readAccounts && this.readDimensions) void this.loadBranches();
  }

  /** The income posting accounts a branch picker offers, and the one stored even if no longer offered. */
  protected branchAccountOptions(branchId: string): ComboOption[] {
    return accountOptions(this.accounts(), 'INCOME', this.branchStored[branchId] ?? null);
  }

  protected branchControl(branchId: string): FormControl<string | null> {
    let control = this.branchControls.get(branchId);
    if (!control) {
      control = new FormControl<string | null>(this.branchStored[branchId] ?? null);
      this.branchControls.set(branchId, control);
    }
    return control;
  }

  protected title(): string {
    const node = this.baseline();
    if (node) return 'inventory.catalogue.dialog.editTitle';
    const parent = this.parent();
    return `inventory.catalogue.dialog.new.${parent ? parent.level + 1 : 1}`;
  }

  protected ref(field: RefField): FormControl<string | null> {
    return this.form.controls[field];
  }

  protected accountOptionsFor(field: AccountField, family: string): ComboOption[] {
    return accountOptions(this.accounts(), family, this.baseline() ? ownIds(this.baseline()!)[field] : null);
  }

  protected parentText(node: CatalogueNode): string {
    const parent = this.parentOf(node);
    return parent ? `${parent.path} ${parent.name}` : (this.translate.instant('inventory.catalogue.dialog.noParent') as string);
  }

  /** What an empty picker leaves in force: the parent's effective value, else (for an account) the system role's. */
  protected inheritedHint(key: 'inventoryAccount' | 'salesAccount' | 'costAccount' | 'businessLine'): string {
    const inherited = this.parent()?.effective?.[key] ?? null;
    if (inherited) {
      return this.translate.instant('inventory.catalogue.dialog.inherits', { code: inherited.code, name: inherited.name }) as string;
    }
    return this.translate.instant(
      key === 'businessLine' ? 'inventory.catalogue.dialog.inheritsNone' : 'inventory.catalogue.dialog.inheritsRole',
      { role: this.translate.instant(`inventory.catalogue.dialog.role.${key}`) }
    ) as string;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const body = current ? this.diff(current) : this.request();
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(this.api.updateItemClass({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body))
        : await firstValueFrom(this.api.createItemClass({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-INV-014 E2: the next save compares with what is stored now and sends its version; what the user typed stays.
        try {
          const fresh = (await loadCatalogue(this.api)).find((n) => n.id === current.id);
          if (fresh) this.baseline.set(fresh);
        } catch {
          // The conflict is said below either way.
        }
        this.failure.set({ key: 'inventory.catalogue.dialog.conflict', params: {} });
      } else if (failure.code === 'INV_ITEM_ACCOUNT_NOT_ALLOWED') {
        // UC-INV-013 E5: the field and the reason come as params; the text goes under that picker.
        const field = String(failure.params['field'] ?? '');
        const text = { key: `inventory.catalogue.accountReason.${String(failure.params['reason'] ?? '')}`, params: {} };
        const control = this.controlFor(field);
        control?.setErrors({ server: text });
        control?.markAsTouched();
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.controlFor(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** UC-INV-013: the code, the name, the parent when there is one, and the references named. */
  private request(): ItemClassRequest {
    const v = this.form.getRawValue();
    const body: Record<string, unknown> = { code: v.code.trim(), name: v.name.trim() };
    if (v.parentId) body['parentId'] = v.parentId;
    if (this.canAccounts) for (const field of REF_FIELDS) if (v[field]) body[field] = v[field];
    const branches = this.readAccounts && this.readDimensions ? this.branchValues() : {};
    if (Object.keys(branches).length > 0) body['branchSalesAccounts'] = this.branchList(branches);
    return body as ItemClassRequest;
  }

  /** The branch pickers' values: branch id to account id, the empty ones left out. */
  private branchValues(): Record<string, string> {
    const values: Record<string, string> = {};
    for (const [branch, control] of this.branchControls) if (control.value) values[branch] = control.value;
    return values;
  }

  private branchList(values: Record<string, string>): { branchId: string; salesAccountId: string }[] {
    const order = this.branches().map((b) => b.id);
    this.sentBranches = Object.keys(values).sort((a, b) => order.indexOf(a) - order.indexOf(b));
    return this.sentBranches.map((branchId) => ({ branchId, salesAccountId: values[branchId] }));
  }

  /** The control a field error names: a form field, or a branch picker for `branchSalesAccounts[i]...`. */
  private controlFor(field: string): AbstractControl | null {
    const branch = /^branchSalesAccounts\[(\d+)\]/.exec(field);
    if (branch) {
      const id = this.sentBranches[Number(branch[1])];
      return id ? this.branchControl(id) : null;
    }
    return this.form.get(field);
  }

  /** UC-INV-014: only what differs from the stored node; an emptied picker is sent as null. */
  private diff(current: CatalogueNode): ItemClassRequest {
    const v = this.form.getRawValue();
    const body: Record<string, unknown> = {};
    const name = v.name.trim();
    if (name !== current.name) body['name'] = name;
    if (this.canAccounts) {
      const stored = ownIds(current);
      for (const field of REF_FIELDS) {
        const readable = field === 'businessLineId' ? this.readDimensions : this.readAccounts;
        if (readable && (v[field] ?? null) !== stored[field]) body[field] = v[field] ?? null;
      }
      // R-21 b: the whole set when it differs from the stored one (the pickers show only once the branches are read).
      if (this.readAccounts && this.readDimensions && this.branches().length > 0) {
        const branches = this.branchValues();
        if (!sameBranchAccounts(branches, branchAccountIds(current))) body['branchSalesAccounts'] = this.branchList(branches);
      }
    }
    return body as ItemClassRequest;
  }

  private parentOf(node: CatalogueNode): CatalogueNode | null {
    return node.parentId ? (this.data.nodes.find((n) => n.id === node.parentId) ?? null) : null;
  }

  private async loadAccounts(): Promise<void> {
    try {
      this.accounts.set(await loadAccounts(this.coa));
    } catch {
      this.accounts.set([]);
    }
  }

  private async loadBranches(): Promise<void> {
    try {
      const keep = (this.data.node?.branchSalesAccounts ?? []).map((row) => row.branch);
      this.branches.set(await loadBranches(this.dim, keep));
    } catch {
      this.branches.set([]);
    }
  }

  private async loadBusinessLines(): Promise<void> {
    try {
      this.businessLines.set(await loadBusinessLines(this.dim, this.baseline()?.businessLine ?? null));
    } catch {
      this.businessLines.set([]);
    }
  }
}
