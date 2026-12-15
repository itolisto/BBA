import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { LabourFileResponse, PayChangeResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type TabLink,
  TabsComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ChangeDialog, type ChangeDialogData } from '../changes/change-dialog';
import { BenefitsPanel } from '../benefits/benefits-panel';
import type { FileBenefitsLink, FileExtraFields } from '../benefits/benefits-models';
import { ChangesPanel } from '../changes/changes-panel';
import { DocumentsPanel } from '../changes/documents-panel';
import { LoansPanel } from '../changes/loans-panel';
import { FILE_STATUS_TONE, type FileStatus, LIMITS, daysText } from '../payroll-rules';
import { FileDialog, type FileDialogData } from './file-dialog';
import { PostDialog, type PostDialogData } from './post-dialog';

/** The openings and applications of the file waiting for a decision (UC-PRL-005's `benefits` link). */
function pendingBenefits(file: (LabourFileResponse & FileBenefitsLink) | null): number {
  const benefits = file?.benefits;
  return benefits ? benefits.pendingOpenings + benefits.pendingApplications : 0;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; file: LabourFileResponse };

/**
 * A labour file's page (UC-PRL-005; V231's "Abrir ficha"): its labour data, branch and dimensions, the salary history newest first
 * and the vacation balance (BR-PRL-011), with a link to the employee's own page for the CUI and bank details (UC-SUP-011). For who
 * holds `payroll.employee`, on an active file: "Editar" (UC-PRL-006), "Cambiar sueldo" (which proposes a salary change, UC-PRL-051; UC-PRL-007
 * is retired) and "Dar de baja" with its date and reason (UC-PRL-009). Since T-PRL P3 the page has tabs in `?vista=`: the file's data,
 * "Cambios de pago" (UC-PRL-051..054), "Préstamos" (UC-PRL-055) and "Documentos" (UC-PRL-056..059). Every action sends the version on
 * screen as `If-Match`.
 */
@Component({
  selector: 'bba-labour-file-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TableComponent,
    TabsComponent,
    BenefitsPanel,
    ChangesPanel,
    LoansPanel,
    DocumentsPanel,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'payroll.list.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'payroll.page.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (file(); as f) {
          <bba-page-header [title]="f.employee.name" [subtitle]="f.employeeCode + ' · ' + f.position">
            <div meta>
              <bba-status-tag data-testid="file-status" [tone]="tone(f.status)" [label]="'payroll.status.' + f.status | translate" />
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'payroll.page.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (f.status === 'BAJA') {
            <bba-banner tone="info" data-testid="terminated">{{
              'payroll.page.terminated' | translate: { date: date(f.terminationDate), reason: f.terminationReason ?? '—' }
            }}</bba-banner>
          }

          @if (session.can('payroll.employee') && f.status === 'ACTIVO') {
            <div class="actions" data-testid="file-actions">
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit-file"
                [label]="'payroll.page.edit' | translate"
                (clicked)="edit()"
              />
              <bba-button
                variant="filled"
                icon="payments"
                data-testid="change-salary"
                [label]="'payroll.page.changeSalary' | translate"
                [disabled]="!!f.pendingChange"
                (clicked)="changeSalary()"
              />
              @if (f.scheme === 'TURNOS' && session.can('customer.read')) {
                <bba-button
                  variant="outlined"
                  icon="work_history"
                  data-testid="assign-post"
                  [label]="'payroll.page.assignPost' | translate"
                  (clicked)="assignPost()"
                />
              }
              <bba-button
                variant="outlined"
                tone="warn"
                icon="person_off"
                data-testid="terminate"
                [label]="'payroll.page.terminate' | translate"
                (clicked)="terminate()"
              />
            </div>
          }

          @if (f.pendingChange || f.pendingDocuments > 0) {
            <bba-banner tone="warning" data-testid="pending-banner">{{
              'payroll.page.pendingBanner' | translate: { changes: f.pendingChange ? 1 : 0, documents: f.pendingDocuments }
            }}</bba-banner>
          }

          <bba-tabs [label]="'payroll.page.tabs.label' | translate" [tabs]="tabs()">
            @switch (view()) {
              @case ('changes') {
                <bba-changes-panel [file]="f" (changed)="reload()" />
              }
              @case ('loans') {
                <bba-loans-panel [file]="f" />
              }
              @case ('documents') {
                <bba-documents-panel [file]="f" (changed)="reload()" />
              }
              @case ('benefits') {
                <bba-benefits-panel [file]="f" (changed)="reload()" />
              }
              @default {
                <div class="tab-body">
                  <div class="sections">
                    <bba-card [heading]="'payroll.page.general' | translate">
                      <bba-key-value data-testid="file-general" [items]="general()" />
                      @if (session.can('employee.read')) {
                        <a class="link" data-testid="see-employee" [routerLink]="['/socios/empleados', f.employee.id]">{{
                          'payroll.page.seeEmployee' | translate
                        }}</a>
                      }
                    </bba-card>
                    <bba-card [heading]="'payroll.page.dimensions' | translate">
                      <bba-key-value data-testid="file-dimensions" [items]="dimensionItems()" />
                    </bba-card>
                    <bba-card [heading]="'payroll.page.personal' | translate">
                      <bba-key-value data-testid="file-personal" [items]="personal()" />
                    </bba-card>
                    <bba-card [heading]="'payroll.page.vacation' | translate">
                      <bba-key-value data-testid="file-vacation" [items]="vacation()" />
                      <p class="text-secondary note">{{ 'payroll.page.vacationNote' | translate }}</p>
                    </bba-card>
                  </div>

                  <bba-card [heading]="'payroll.page.salaries' | translate">
                    <bba-table data-testid="salaries" [label]="'payroll.page.salaries' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'payroll.page.validFrom' | translate }}</th>
                          <th scope="col" class="num">{{ 'payroll.fields.monthlySalary' | translate }}</th>
                          <th scope="col">{{ 'payroll.page.kind' | translate }}</th>
                          <th scope="col">{{ 'payroll.page.reason' | translate }}</th>
                          <th scope="col" class="hide-sm">{{ 'payroll.page.setAt' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (salary of f.salaries; track salary.validFrom) {
                          <tr [attr.data-from]="salary.validFrom">
                            <td class="cell-nowrap">{{ date(salary.validFrom) }}</td>
                            <td class="num" data-testid="salary-amount">{{ money(salary.monthlySalary) }}</td>
                            <td>{{ 'payroll.salaryKind.' + salary.kind | translate }}</td>
                            <td>{{ salary.reason ?? '—' }}</td>
                            <td class="hide-sm cell-nowrap">{{ instant(salary.setAt) }}</td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  </bba-card>

                  @if (f.scheme === 'TURNOS') {
                    <bba-card [heading]="'payroll.page.posts' | translate">
                      @if ((f.postAssignments ?? []).length === 0) {
                        <p class="text-secondary note" data-testid="posts-none">{{ 'payroll.page.postsNone' | translate }}</p>
                      } @else {
                        <bba-table data-testid="posts" [label]="'payroll.page.posts' | translate">
                          <thead>
                            <tr>
                              <th scope="col">{{ 'payroll.page.validFrom' | translate }}</th>
                              <th scope="col">{{ 'payroll.page.validTo' | translate }}</th>
                              <th scope="col">{{ 'payroll.page.post' | translate }}</th>
                              <th scope="col" class="hide-sm">{{ 'payroll.page.schedule' | translate }}</th>
                            </tr>
                          </thead>
                          <tbody>
                            @for (post of f.postAssignments ?? []; track post.validFrom) {
                              <tr data-testid="post-row" [attr.data-from]="post.validFrom">
                                <td class="cell-nowrap">{{ date(post.validFrom) }}</td>
                                <td class="cell-nowrap">{{ post.validTo ? date(post.validTo) : ('payroll.page.postOpen' | translate) }}</td>
                                <td>
                                  <span class="mono">{{ post.contractReference }}-{{ post.lineNumber }}</span>
                                  @if (post.description) {
                                    · {{ post.description }}
                                  }
                                </td>
                                <td class="hide-sm">{{ post.schedule ?? '—' }}</td>
                              </tr>
                            }
                          </tbody>
                        </bba-table>
                      }
                    </bba-card>
                  }
                </div>
              }
            }
          </bba-tabs>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .tab-body {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 22rem), 1fr));
      gap: var(--space-4);
    }
    .link {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .note {
      margin: var(--space-3) 0 0;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class FilePage {
  readonly id = input.required<string>();
  /** The tab: `cambios`, `prestamos`, `documentos` or `prestaciones`; the file's data when absent or unknown. */
  readonly vista = input<string | undefined>();

  private readonly api = inject(PrlApi);
  private readonly dim = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly file = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.file : null;
  });

  protected readonly view = computed<'general' | 'changes' | 'loans' | 'documents' | 'benefits'>(() => {
    switch (this.vista()) {
      case 'prestaciones':
        return 'benefits';
      case 'cambios':
        return 'changes';
      case 'prestamos':
        return 'loans';
      case 'documentos':
        return 'documents';
      default:
        return 'general';
    }
  });

  protected readonly tabs = computed<TabLink[]>(() => {
    const route = `/nomina/expedientes/${this.id()}`;
    const f = this.file();
    const view = this.view();
    const counted = (key: string, count: number) => (count > 0 ? this.t('page.tabs.counted', { label: this.t(key), count }) : this.t(key));
    return [
      { id: 'general', label: this.t('page.tabs.general'), route, queryParams: { vista: null }, active: view === 'general' },
      {
        id: 'changes',
        label: counted('page.tabs.changes', f?.pendingChange ? 1 : 0),
        route,
        queryParams: { vista: 'cambios' },
        active: view === 'changes'
      },
      { id: 'loans', label: this.t('page.tabs.loans'), route, queryParams: { vista: 'prestamos' }, active: view === 'loans' },
      {
        id: 'documents',
        label: counted('page.tabs.documents', f?.pendingDocuments ?? 0),
        route,
        queryParams: { vista: 'documentos' },
        active: view === 'documents'
      },
      {
        id: 'benefits',
        label: counted('page.tabs.benefits', pendingBenefits(f)),
        route,
        queryParams: { vista: 'prestaciones' },
        active: view === 'benefits'
      }
    ];
  });

  protected readonly general = computed<KeyValueItem[]>(() => {
    const f = this.file();
    if (!f) return [];
    const items: KeyValueItem[] = [
      { label: this.t('fields.employeeCode'), value: f.employeeCode, mono: true },
      { label: this.t('fields.partnerCode'), value: f.employee.code, mono: true },
      { label: this.t('fields.scheme'), value: this.t(`scheme.${f.scheme}`) },
      { label: this.t('fields.frequency'), value: this.t(`frequency.${f.frequency}`) },
      { label: this.t('fields.hireDate'), value: formatDate(f.hireDate) },
      { label: this.t('fields.workCentre'), value: this.t(`workCentre.${f.workCentre}`) },
      { label: this.t('fields.activity'), value: this.t(`activity.${f.activity}`) },
      { label: this.t('fields.paymentMethod'), value: this.t(`paymentMethods.${f.paymentMethod}`) },
      { label: this.t('fields.igssNumber'), value: f.igssNumber ?? '—', mono: !!f.igssNumber },
      {
        label: this.t('fields.salaryInForce'),
        value: f.salaryInForce === null || f.salaryInForce === undefined ? '—' : formatMoney(f.salaryInForce)
      }
    ];
    if (f.scheme === 'SALARIO_FIJO')
      items.push({ label: this.t('fields.restWeekday'), value: f.restWeekday ? this.t(`weekday.${f.restWeekday}`) : '—' });
    return items;
  });

  /** T-PRL P4 (UC-PRL-005): the file's own personal and work data, each "—" while empty. */
  protected readonly personal = computed<KeyValueItem[]>(() => {
    const f = this.file() as (LabourFileResponse & FileExtraFields) | null;
    if (!f) return [];
    const text = (value: string | null | undefined) => (value ? value : '—');
    return [
      { label: this.t('fields.address'), value: text(f.address) },
      { label: this.t('fields.phone'), value: text(f.phone) },
      { label: this.t('fields.department'), value: text(f.department) },
      { label: this.t('fields.section'), value: text(f.section) },
      { label: this.t('fields.licenceNumber'), value: text(f.licenceNumber), mono: !!f.licenceNumber },
      { label: this.t('fields.birthDate'), value: f.birthDate ? formatDate(f.birthDate) : '—' },
      { label: this.t('fields.gender'), value: text(f.gender) },
      { label: this.t('fields.nationality'), value: text(f.nationality) }
    ];
  });

  protected readonly dimensionItems = computed<KeyValueItem[]>(() => {
    const f = this.file();
    if (!f) return [];
    const dims = this.dimensions();
    // An inactive value is not among the pickers' options: its id is what the page can show.
    const named = (options: readonly { value: string; code?: string; label: string }[], id: string | null | undefined) => {
      if (!id) return '—';
      const option = options.find((o) => o.value === id);
      return option ? `${option.code ?? ''} ${option.label}`.trim() : id;
    };
    return [
      { label: this.t('fields.branch'), value: named(dims.branches, f.branchId) },
      { label: this.t('fields.costCentre'), value: named(dims['cost-centers'], f.costCentreId) },
      { label: this.t('fields.businessLine'), value: named(dims['business-lines'], f.businessLineId) },
      { label: this.t('fields.project'), value: named(dims.projects, f.projectId) }
    ];
  });

  protected readonly vacation = computed<KeyValueItem[]>(() => {
    const f = this.file();
    if (!f) return [];
    return [
      { label: this.t('page.earned'), value: daysText(f.vacation.earned) },
      { label: this.t('page.taken'), value: daysText(f.vacation.taken) },
      { label: this.t('page.balance'), value: daysText(f.vacation.balance) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
    void this.loadDimensions();
  }

  protected tone(status: FileStatus) {
    return FILE_STATUS_TONE[status];
  }

  protected date(iso: string | null | undefined): string {
    return iso ? formatDate(iso) : '—';
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected back(): void {
    void this.router.navigate(['/nomina/expedientes']);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', file: await firstValueFrom(this.api.getLabourFile({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-006. */
  protected async edit(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<FileDialog, FileDialogData, LabourFileResponse>(FileDialog, {
          ...dialogSize('lg'),
          data: { file: this.file()! },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) this.toast.success('payroll.page.done.saved');
    await this.reload();
  }

  /** UC-PRL-051: a salary is proposed, never set: another person approves it, and the tab shows it pending (UC-PRL-007 is retired). */
  protected async changeSalary(): Promise<void> {
    const change = await firstValueFrom(
      this.dialog
        .open<ChangeDialog, ChangeDialogData, PayChangeResponse>(ChangeDialog, {
          ...dialogSize('md'),
          data: { file: this.file()!, kind: 'SUELDO' },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (change) {
      this.toast.success('payroll.changes.done.proposed');
      await this.router.navigate(['/nomina/expedientes', this.id()], { queryParams: { vista: 'cambios' } });
      await this.reload();
    }
  }

  /** UC-PRL-008: a guard's post from a date; the open one ends the day before. */
  protected async assignPost(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<PostDialog, PostDialogData, LabourFileResponse>(PostDialog, {
          ...dialogSize('md'),
          data: { file: this.file()! },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) {
      this.toast.success('payroll.page.done.post');
      this.load.set({ state: 'ready', file: saved });
    }
  }

  /** UC-PRL-009: a date and a reason; the file never changes after. */
  protected async terminate(): Promise<void> {
    const f = this.file()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.page.confirmTerminate.title',
        message: 'payroll.page.confirmTerminate.message',
        params: { name: f.employee.name, code: f.employeeCode },
        confirmLabel: 'payroll.page.confirmTerminate.confirm',
        icon: 'person_off',
        tone: 'warn',
        date: { label: 'payroll.page.confirmTerminate.date', initial: todayInGuatemala(), min: f.hireDate },
        reason: { label: 'payroll.page.confirmTerminate.reason', maxLength: LIMITS.reason, singleLine: true },
        action: (reason, date) =>
          firstValueFrom(
            this.api.terminateLabourFile(
              { path: { id: f.id }, header: { 'If-Match': `"${f.version}"` } },
              { terminationDate: date ?? todayInGuatemala(), reason: reason.trim() }
            )
          )
      })
    );
    if (done) this.toast.success('payroll.page.done.terminated');
    await this.reload();
  }

  private async loadDimensions(): Promise<void> {
    if (!this.session.can('dimension.read')) return;
    try {
      this.dimensions.set(await loadDimensionOptions(this.dim));
    } catch {
      // The ids stay on screen; the file itself loaded on its own.
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`payroll.${key}`, params) as string;
  }
}
