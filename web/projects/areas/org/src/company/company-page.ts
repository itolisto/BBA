import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import type { CompanyResponse, EstablishmentResponse } from '@bba/api';
import { OrgApi } from '@bba/api/org';
import { ActionLock, type ApiError, OriginNav, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  InfoTipComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADDRESS_LENGTH, EMAIL_LENGTH, NAME_LENGTH, nextEstablishmentCode } from './company-rules';
import { EstablishmentDialog, type EstablishmentDialogData } from './establishment-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; company: CompanyResponse };

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
type ProfileField = 'legalName' | 'tradeName' | 'nit' | 'fiscalAddress' | 'dteEmail';
const FIELDS: readonly ProfileField[] = ['legalName', 'tradeName', 'nit', 'fiscalAddress', 'dteEmail'];
const VAT_REGIMES = ['GENERAL_12', 'PEQUENO', 'EXENTO'] as const;
const ISR_REGIMES = ['UTILIDADES', 'OPCIONAL_SIMPLIFICADO', 'EXENTO'] as const;

/**
 * "Empresa" (UC-ORG-001..004, `company.update`): the company's legal name, trade name, NIT, fiscal address and DTE email, and its
 * FEL establishments with the branches that issue under each (BR-ORG-002, BR-ORG-003). The profile is one resource without an id,
 * so its save sends the `If-Match` itself, the version read (`"0"` before the first save); a conflict reads it again and asks the
 * user to review. An establishment's branches are shown only to who reads the dimensions (the API sends none otherwise).
 */
@Component({
  selector: 'bba-company-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    MatIcon,
    InfoTipComponent,
    PageHeaderComponent,
    CardComponent,
    FieldComponent,
    SelectComponent,
    ReasonComponent,
    ButtonComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'org.company.title' | translate" [subtitle]="'org.company.subtitle' | translate" />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'org.company.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <bba-card [heading]="'org.company.profile.heading' | translate" data-testid="company-profile">
          @if (version() === 0) {
            <p class="text-secondary note" data-testid="profile-unsaved">{{ 'org.company.profile.unsaved' | translate }}</p>
          }
          <form [formGroup]="form" (ngSubmit)="save()" novalidate class="profile-form">
            <bba-field
              data-testid="profile-legal-name"
              [label]="'org.company.profile.legalName' | translate"
              [control]="form.controls.legalName"
              [maxLength]="nameLength"
              name="legalName"
            />
            <bba-field
              data-testid="profile-trade-name"
              [label]="'org.company.profile.tradeName' | translate"
              [control]="form.controls.tradeName"
              [maxLength]="nameLength"
              name="tradeName"
            />
            <bba-field
              data-testid="profile-nit"
              [label]="'org.company.profile.nit' | translate"
              [control]="form.controls.nit"
              [maxLength]="30"
              name="nit"
              [hint]="'org.company.profile.nitHint' | translate"
            />
            <bba-field
              data-testid="profile-dte-email"
              type="email"
              [label]="'org.company.profile.dteEmail' | translate"
              [control]="form.controls.dteEmail"
              [maxLength]="emailLength"
              name="dteEmail"
              infoTip="org.company.profile.dteTip"
              [hint]="'org.company.profile.dteEmailHint' | translate"
            />
            <bba-field
              class="wide"
              data-testid="profile-fiscal-address"
              [label]="'org.company.profile.fiscalAddress' | translate"
              [control]="form.controls.fiscalAddress"
              [maxLength]="addressLength"
              name="fiscalAddress"
            />
            @if (failure(); as failed) {
              <div class="form-error wide" role="alert" data-testid="profile-failure">
                <mat-icon aria-hidden="true">error</mat-icon>
                <span>{{ failed.key | translate: failed.params }}</span>
              </div>
            }
            <div class="form-actions wide">
              <bba-button
                type="submit"
                variant="filled"
                icon="check"
                data-testid="save-profile"
                [label]="'org.company.save' | translate"
                [loading]="saving()"
              />
            </div>
          </form>
        </bba-card>

        <bba-card [heading]="'org.company.regimes.heading' | translate" data-testid="company-regimes">
          <div meta class="block-head">
            <p class="text-secondary note">
              {{ 'org.company.regimes.note' | translate }}
              <bba-info-tip text="org.company.regimes.tip" [topic]="'org.company.regimes.heading' | translate" />
            </p>
          </div>
          <form [formGroup]="regimes" (ngSubmit)="saveRegimes()" novalidate class="profile-form">
            <bba-select
              data-testid="regime-vat"
              [label]="'org.company.regimes.vat' | translate"
              [control]="regimes.controls.vatRegime"
              [options]="vatOptions()"
              [emptyLabel]="company()?.vatRegime ? null : ('org.company.regimes.unset' | translate)"
            />
            <bba-select
              data-testid="regime-isr"
              [label]="'org.company.regimes.isr' | translate"
              [control]="regimes.controls.isrRegime"
              [options]="isrOptions()"
              [emptyLabel]="company()?.isrRegime ? null : ('org.company.regimes.unset' | translate)"
            />
            @if (regimesFailure(); as failed) {
              <div class="form-error wide" role="alert" data-testid="regimes-failure">
                <mat-icon aria-hidden="true">error</mat-icon>
                <span>{{ failed.key | translate: failed.params }}</span>
              </div>
            }
            <div class="form-actions wide">
              @if (version() === 0) {
                <bba-reason text="org.company.regimes.saveProfileFirst" />
              }
              <bba-button
                type="submit"
                variant="filled"
                icon="check"
                data-testid="save-regimes"
                [label]="'org.company.save' | translate"
                [loading]="savingRegimes()"
                [disabled]="version() === 0"
              />
            </div>
          </form>
        </bba-card>

        <bba-card [heading]="'org.company.establishments.heading' | translate" data-testid="company-establishments">
          <div meta class="block-head">
            <p class="text-secondary note">
              {{ 'org.company.establishments.note' | translate }}
              <bba-info-tip text="org.company.establishments.tip" [topic]="'org.company.establishments.heading' | translate" />
            </p>
            <bba-button
              variant="outlined"
              icon="add"
              data-testid="new-establishment"
              [label]="'org.company.establishments.new' | translate"
              [disabled]="busy() !== null || acting.running()"
              (clicked)="create()"
            />
          </div>
          @if (establishments().length === 0) {
            <bba-empty-state
              icon="point_of_sale"
              [title]="'org.company.establishments.emptyTitle' | translate"
              [body]="'org.company.establishments.emptyBody' | translate"
            />
          } @else {
            <bba-table [label]="'org.company.establishments.heading' | translate" data-testid="establishments-table">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'org.company.establishments.code' | translate }}</th>
                  <th scope="col">{{ 'org.company.establishments.name' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'org.company.establishments.address' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'org.company.establishments.department' | translate }}</th>
                  <th scope="col">{{ 'org.company.establishments.branches' | translate }}</th>
                  <th scope="col">{{ 'org.company.establishments.state' | translate }}</th>
                  <th scope="col" class="actions-col">
                    <span class="sr-only">{{ 'org.company.establishments.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (item of establishments(); track item.id) {
                  <tr [attr.data-code]="item.code">
                    <th scope="row" class="num mono">{{ item.code }}</th>
                    <td>{{ item.name }}</td>
                    <td class="hide-xs">{{ item.address }}</td>
                    <td class="hide-xs">{{ item.department ? ('org.dim.departments.' + item.department | translate) : '—' }}</td>
                    <td data-testid="establishment-branches">
                      @if (item.branches; as branches) {
                        @if (branches.length === 0) {
                          <span class="text-secondary">{{ 'org.company.establishments.noBranches' | translate }}</span>
                        } @else {
                          <ul class="branches">
                            @for (branch of branches; track branch.id) {
                              <li [class.text-secondary]="!branch.active">
                                <a class="link" routerLink="/organizacion/dimensiones/sucursales" [state]="origin.from()"
                                  ><span class="mono">{{ branch.code }}</span> {{ branch.name }}</a
                                >
                                @if (!branch.active) {
                                  ({{ 'org.company.establishments.inactiveBranch' | translate }})
                                }
                              </li>
                            }
                          </ul>
                        }
                      } @else {
                        —
                      }
                    </td>
                    <td>
                      <bba-status-tag
                        data-testid="establishment-state"
                        [tone]="item.active ? 'success' : 'neutral'"
                        [label]="(item.active ? 'org.company.establishments.active' : 'org.company.establishments.inactive') | translate"
                      />
                    </td>
                    <td class="actions-col">
                      <div class="row-actions">
                        <bba-button
                          size="sm"
                          variant="text"
                          icon="edit"
                          data-testid="edit-establishment"
                          [label]="'org.company.establishments.editAction' | translate"
                          [disabled]="busy() !== null || acting.running()"
                          (clicked)="edit(item)"
                        />
                        <bba-button
                          size="sm"
                          variant="text"
                          data-testid="toggle-establishment"
                          [icon]="item.active ? 'block' : 'check_circle'"
                          [label]="
                            (item.active ? 'org.company.establishments.deactivate' : 'org.company.establishments.reactivate') | translate
                          "
                          [loading]="busy() === item.id"
                          [disabled]="(busy() !== null && busy() !== item.id) || acting.running()"
                          (clicked)="toggle(item)"
                        />
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        </bba-card>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-6);
    }
    .note {
      margin: 0;
    }
    .profile-form {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(16rem, 1fr));
      gap: var(--space-4);
    }
    .wide {
      grid-column: 1 / -1;
    }
    .form-actions {
      display: flex;
      justify-content: flex-end;
    }
    .block-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      flex-wrap: wrap;
    }
    .branches {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .row-actions {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-1);
    }
  `
})
export class CompanyPage {
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(OrgApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly nameLength = NAME_LENGTH;
  protected readonly addressLength = ADDRESS_LENGTH;
  protected readonly emailLength = EMAIL_LENGTH;

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly company = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.company : null;
  });
  protected readonly version = computed(() => this.company()?.version ?? 0);
  protected readonly establishments = computed(() => this.company()?.establishments ?? []);
  protected readonly saving = signal(false);
  protected readonly savingRegimes = signal(false);
  protected readonly regimesFailure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly vatOptions = computed<SelectOption[]>(() =>
    VAT_REGIMES.map((value) => ({ value, label: this.translate.instant(`org.company.regimes.vatValue.${value}`) as string }))
  );
  protected readonly isrOptions = computed<SelectOption[]>(() =>
    ISR_REGIMES.map((value) => ({ value, label: this.translate.instant(`org.company.regimes.isrValue.${value}`) as string }))
  );
  protected readonly acting = new ActionLock();
  protected readonly busy = signal<string | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  /** UX-27, BR-ORG-006: the company's declared regimes. Once one is set it changes to another value but is never cleared. */
  protected readonly regimes = new FormGroup({
    vatRegime: new FormControl<string | null>(null),
    isrRegime: new FormControl<string | null>(null)
  });

  protected readonly form = new FormGroup({
    legalName: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    tradeName: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(NAME_LENGTH)] }),
    nit: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    fiscalAddress: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(ADDRESS_LENGTH)] }),
    dteEmail: new FormControl('', { nonNullable: true, validators: [Validators.pattern(EMAIL), Validators.maxLength(EMAIL_LENGTH)] })
  });

  constructor() {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.show(await firstValueFrom(this.api.getCompany()));
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.company();
    const body: Record<string, string | null> = {};
    for (const field of FIELDS) {
      const text = this.form.controls[field].value.trim();
      const value = text === '' ? null : text;
      // The first save sends every field written; later ones only what changed (UC-ORG-002).
      if (this.version() === 0 ? value !== null : value !== (current?.[field] ?? null)) body[field] = value;
    }
    if (this.version() > 0 && Object.keys(body).length === 0) {
      this.toast.success('org.company.profile.unchanged');
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(this.api.updateCompany({ header: { 'If-Match': `"${this.version()}"` } }, body));
      this.show(saved);
      this.toast.success('org.company.profile.saved');
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E5: another person saved first. The profile is read again (its version, and what the first save sends), the form keeps
        // the user's values, and the user reviews them and saves again: nothing is overwritten without being seen.
        try {
          this.load.set({ state: 'ready', company: await firstValueFrom(this.api.getCompany()) });
        } catch {
          // The next save answers again.
        }
        this.failure.set({ key: 'org.company.profile.conflict', params: {} });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = (FIELDS as readonly string[]).includes(item.field) ? this.form.get(item.field) : null;
          const key = item.field === 'nit' && item.code === 'INVALID_FORMAT' ? 'org.company.profile.nitInvalid' : fieldErrorKey(item.code);
          if (control) control.setErrors({ server: { key, params: item.params } });
          else this.failure.set({ key, params: item.params });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
    } finally {
      this.saving.set(false);
    }
  }

  /** The regimes' own save, through the same endpoint: only what changed, with the version read (UC-ORG-002, revision UX-28). */
  protected async saveRegimes(): Promise<void> {
    const current = this.company();
    if (this.savingRegimes() || !current || this.version() === 0) return;
    const body: Record<string, string> = {};
    const vat = this.regimes.controls.vatRegime.value;
    const isr = this.regimes.controls.isrRegime.value;
    if (vat && vat !== (current.vatRegime ?? null)) body['vatRegime'] = vat;
    if (isr && isr !== (current.isrRegime ?? null)) body['isrRegime'] = isr;
    if (Object.keys(body).length === 0) {
      this.toast.success('org.company.profile.unchanged');
      return;
    }
    this.savingRegimes.set(true);
    this.regimesFailure.set(null);
    try {
      this.show(await firstValueFrom(this.api.updateCompany({ header: { 'If-Match': `"${this.version()}"` } }, body)));
      this.toast.success('org.company.regimes.saved');
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        try {
          this.load.set({ state: 'ready', company: await firstValueFrom(this.api.getCompany()) });
        } catch {
          // The next save answers again.
        }
        this.regimesFailure.set({ key: 'org.company.profile.conflict', params: {} });
      } else {
        this.regimesFailure.set({ key: errorKey(failure.code), params: failure.params });
      }
    } finally {
      this.savingRegimes.set(false);
    }
  }

  protected async create(): Promise<void> {
    await this.openDialog({ establishment: null, proposedCode: nextEstablishmentCode(this.establishments()) }, 'created');
  }

  protected async edit(establishment: EstablishmentResponse): Promise<void> {
    await this.openDialog({ establishment, proposedCode: null }, 'saved');
  }

  protected async toggle(establishment: EstablishmentResponse): Promise<void> {
    if (this.busy()) return;
    const params = { code: establishment.code, name: establishment.name };
    if (establishment.active) {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'org.company.establishments.deactivateConfirm.title',
          message: 'org.company.establishments.deactivateConfirm.message',
          params,
          tone: 'warn',
          confirmLabel: 'org.company.establishments.deactivateConfirm.confirm',
          icon: 'block',
          action: () => this.api.updateEstablishment({ path: { id: establishment.id } }, { active: false }),
          refresh: () => this.reload()
        })
      );
      if (confirmed) this.toast.success('org.company.establishments.deactivated', params);
      return;
    }
    this.busy.set(establishment.id);
    try {
      await firstValueFrom(this.api.updateEstablishment({ path: { id: establishment.id } }, { active: true }));
      this.toast.success('org.company.establishments.reactivated', params);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      await this.reload();
      this.busy.set(null);
    }
  }

  private openDialog(data: EstablishmentDialogData, done: 'created' | 'saved'): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<EstablishmentDialog, EstablishmentDialogData, EstablishmentResponse>(EstablishmentDialog, { ...dialogSize('md'), data })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success(`org.company.establishments.${done}`, { code: saved.code, name: saved.name });
      await this.reload();
    });
  }

  /** The company as read: the page's state and the form's values. */
  private show(company: CompanyResponse): void {
    this.load.set({ state: 'ready', company });
    this.form.reset({
      legalName: company.legalName ?? '',
      tradeName: company.tradeName ?? '',
      nit: company.nit ?? '',
      fiscalAddress: company.fiscalAddress ?? '',
      dteEmail: company.dteEmail ?? ''
    });
    this.regimes.reset({ vatRegime: company.vatRegime ?? null, isrRegime: company.isrRegime ?? null });
  }
}
