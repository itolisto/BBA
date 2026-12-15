import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayChangeResponse, PayrollRunItem, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PayChangeActions } from '../changes/change-actions';
import { changeValueText, ownPaper } from '../changes/changes-rules';
import { RUN_STATUS_TONE, type RunStatus, type RunStep, STEP_STATUS, barredFrom, stepsOf } from '../runs/runs-rules';

/** One tray: the step, and the runs waiting for the person to take it. */
interface Tray {
  readonly step: RunStep;
  readonly runs: readonly PayrollRunItem[];
}

/** The papers waiting for the person's decision; `null` when the person's profile does not decide them (BR-PRL-042, BR-PRL-047). */
interface Papers {
  readonly changes: readonly PayChangeResponse[] | null;
  readonly documents: readonly StaffDocumentResponse[] | null;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | ({ state: 'ready'; trays: Tray[] } & Papers);

/**
 * "Autorizaciones" (T-PRL P1; the register's N-39): the payroll runs waiting for the person, one tray for each step of the run's flow
 * the person's permissions open: to review (`payroll.review`), to authorize (`payroll.approve`), to close (`payroll.close`) and to pay
 * (`payroll.pay`). Each tray reads the runs list filtered on the step's status and leaves out the runs the person's own part in the run
 * bars them from (a hint: the API decides, BR-PRL-030, BR-PRL-040). A row opens the run's page, where the action is. Later slices add
 * their own trays (P3, P4). Since P3 a person who holds `payroll_change.approve` also finds the pay changes (UC-PRL-052) and the staff
 * documents (UC-PRL-057) waiting, each with "Aprobar" and "Rechazar" (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059): the ones the
 * person proposed or recorded stay listed with the buttons disabled and the reason, since the person cannot decide them (BR-APR-002).
 */
@Component({
  selector: 'bba-payroll-approvals-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    ButtonComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.approvals.title' | translate" [subtitle]="'payroll.approvals.subtitle' | translate" />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.approvals.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @if (trays().length === 0 && changes() === null && documents() === null) {
          <bba-empty-state
            icon="inbox"
            data-testid="approvals-none"
            [title]="'payroll.approvals.noStepsTitle' | translate"
            [body]="'payroll.approvals.noStepsBody' | translate"
          />
        }
        @for (tray of trays(); track tray.step) {
          <section class="tray" [attr.data-testid]="'tray-' + tray.step">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.' + tray.step | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ tray.runs.length }})</span>
            </h2>
            @if (tray.runs.length === 0) {
              <bba-banner tone="info" data-testid="tray-empty">{{ 'payroll.approvals.empty.' + tray.step | translate }}</bba-banner>
            } @else {
              <bba-table [label]="'payroll.approvals.trays.' + tray.step | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.columns.period' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.runs.columns.kind' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.runs.preparedBy' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (run of tray.runs; track run.id) {
                    <tr data-testid="approval-row" [attr.data-number]="run.number">
                      <td class="cell-nowrap">
                        <a class="mono" data-testid="approval-link" [routerLink]="['/nomina/planillas', run.id]">{{ run.number }}</a>
                      </td>
                      <td class="cell-nowrap">{{ date(run.periodStart) }} - {{ date(run.periodEnd) }}</td>
                      <td class="hide-sm">{{ 'payroll.runs.kind.' + run.kind | translate }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag [tone]="tone(run.status)" [label]="'payroll.runs.status.' + run.status | translate" />
                      </td>
                      <td class="hide-sm">{{ run.preparedByName ?? '—' }}</td>
                      <td class="num">{{ money(run.net) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </section>
        }
        @if (changes(); as rows) {
          <section class="tray" data-testid="tray-changes">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.changes' | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ rows.length }})</span>
            </h2>
            @if (rows.length === 0) {
              <bba-banner tone="info" data-testid="tray-empty">{{ 'payroll.approvals.empty.changes' | translate }}</bba-banner>
            } @else {
              <bba-table [label]="'payroll.approvals.trays.changes' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.changes.columns.kind' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.changes.columns.value' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.changes.columns.previous' | translate }}</th>
                    <th scope="col">{{ 'payroll.changes.columns.validFrom' | translate }}</th>
                    <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (change of rows; track change.id) {
                    <tr data-testid="change-row" [attr.data-code]="change.employee.code" [attr.data-kind]="change.kind">
                      <td class="cell-nowrap">
                        <a
                          class="mono"
                          data-testid="change-link"
                          [routerLink]="['/nomina/expedientes', change.employeeId]"
                          [queryParams]="{ vista: 'cambios' }"
                          >{{ change.employee.code }}</a
                        >
                      </td>
                      <td>{{ 'payroll.changes.kind.' + change.kind | translate }}</td>
                      <td class="num">{{ value(change) }}</td>
                      <td class="num hide-sm">
                        {{ change.previousAmount === null || change.previousAmount === undefined ? '—' : money(change.previousAmount) }}
                      </td>
                      <td class="cell-nowrap">{{ date(change.effectiveFrom) }}</td>
                      <td>
                        <div class="row-actions">
                          <bba-button
                            variant="filled"
                            size="sm"
                            data-testid="approve-change"
                            [label]="'payroll.changes.approve.action' | translate"
                            [disabled]="ownChange(change)"
                            (clicked)="approveChange(change)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            data-testid="reject-change"
                            [label]="'payroll.changes.reject.action' | translate"
                            [disabled]="ownChange(change)"
                            (clicked)="rejectChange(change)"
                          />
                        </div>
                        @if (ownChange(change)) {
                          <p class="text-secondary note" data-testid="own-change">{{ 'payroll.changes.ownChange' | translate }}</p>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </section>
        }
        @if (documents(); as rows) {
          <section class="tray" data-testid="tray-documents">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.documents' | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ rows.length }})</span>
            </h2>
            @if (rows.length === 0) {
              <bba-banner tone="info" data-testid="tray-empty">{{ 'payroll.approvals.empty.documents' | translate }}</bba-banner>
            } @else {
              <bba-table [label]="'payroll.approvals.trays.documents' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.documents.columns.kind' | translate }}</th>
                    <th scope="col">{{ 'payroll.documents.columns.span' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.documents.columns.days' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.documents.columns.reference' | translate }}</th>
                    <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (doc of rows; track doc.id) {
                    <tr data-testid="document-row" [attr.data-code]="doc.employee.code" [attr.data-kind]="doc.kind">
                      <td class="cell-nowrap">
                        <a
                          class="mono"
                          data-testid="document-link"
                          [routerLink]="['/nomina/expedientes', doc.employeeId]"
                          [queryParams]="{ vista: 'documentos' }"
                          >{{ doc.employee.code }}</a
                        >
                      </td>
                      <td>{{ 'payroll.documents.kind.' + doc.kind | translate }}</td>
                      <td class="cell-nowrap">{{ date(doc.dateFrom) }}{{ doc.dateTo !== doc.dateFrom ? ' - ' + date(doc.dateTo) : '' }}</td>
                      <td class="num hide-sm">{{ days(doc.days) }}</td>
                      <td class="hide-sm">{{ doc.reference }}</td>
                      <td>
                        <div class="row-actions">
                          <bba-button
                            variant="filled"
                            size="sm"
                            data-testid="approve-document"
                            [label]="'payroll.documents.approve.action' | translate"
                            [disabled]="ownDocument(doc)"
                            (clicked)="approveDocument(doc)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            data-testid="reject-document"
                            [label]="'payroll.documents.reject.action' | translate"
                            [disabled]="ownDocument(doc)"
                            (clicked)="rejectDocument(doc)"
                          />
                        </div>
                        @if (ownDocument(doc)) {
                          <p class="text-secondary note" data-testid="own-document">{{ 'payroll.documents.ownDocument' | translate }}</p>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </section>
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
    .tray {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note {
      margin: var(--space-1) 0 0;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollApprovalsPage implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly session = inject(SessionStore);
  private readonly actions = inject(PayChangeActions);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly trays = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.trays : [];
  });

  protected readonly changes = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.changes : null;
  });
  protected readonly documents = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.documents : null;
  });
  private readonly userId = computed(() => this.session.me()?.user?.id);

  ngOnInit(): void {
    void this.fetch();
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const userId = this.session.me()?.user?.id;
    try {
      const steps = stepsOf((code) => this.session.can(code));
      const trays = await Promise.all(
        steps.map(async (step): Promise<Tray> => {
          const answer = await firstValueFrom(this.api.listPayrollRuns({ query: { status: [STEP_STATUS[step]], size: 200 } }));
          return { step, runs: answer.items.filter((run) => !barredFrom(step, run, userId)) };
        })
      );
      // The papers need `payroll_change.approve` to be decided and `payroll.read` to be listed (UC-PRL-052, UC-PRL-057).
      const decides = this.session.can('payroll_change.approve') && this.session.can('payroll.read');
      const [changes, documents] = decides
        ? await Promise.all([
            firstValueFrom(this.api.listPayChanges({ query: { status: ['PENDIENTE'], size: 200 } })),
            firstValueFrom(this.api.listStaffDocuments({ query: { status: ['PENDIENTE'], size: 200 } }))
          ])
        : [null, null];
      this.load.set({ state: 'ready', trays, changes: changes?.items ?? null, documents: documents?.items ?? null });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected ownChange(change: PayChangeResponse): boolean {
    return ownPaper(this.userId(), change.proposedBy);
  }

  protected ownDocument(document: StaffDocumentResponse): boolean {
    return ownPaper(this.userId(), document.recordedBy);
  }

  protected value(change: PayChangeResponse): string {
    return changeValueText(change, (key) => this.translate.instant(`payroll.changes.${key}`) as string);
  }

  protected days(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected async approveChange(change: PayChangeResponse): Promise<void> {
    if (await this.actions.approveChange(change)) await this.fetch();
  }

  protected async rejectChange(change: PayChangeResponse): Promise<void> {
    if (await this.actions.rejectChange(change)) await this.fetch();
  }

  protected async approveDocument(document: StaffDocumentResponse): Promise<void> {
    if (await this.actions.approveDocument(document)) await this.fetch();
  }

  protected async rejectDocument(document: StaffDocumentResponse): Promise<void> {
    if (await this.actions.rejectDocument(document)) await this.fetch();
  }

  protected tone(status: string) {
    return RUN_STATUS_TONE[status as RunStatus];
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
