import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayrollRunItem } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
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
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitActions } from '../benefits/benefit-actions';
import { BenefitApi } from '../benefits/benefits-api';
import type { BenefitApplication, BenefitOpening } from '../benefits/benefits-models';
import { type RowAction, applicationActions, openingActions } from '../benefits/benefits-rules';
import { BenefitRowActions } from '../benefits/row-actions';
import { HeldCasesPanel } from '../cases/cases-panel';
import { stagesFor } from '../cases/cases-rules';
import { DecisionBoard } from './decision-board';
import { RUN_STATUS_TONE, type RunStatus, type RunStep, STEP_STATUSES, barredFrom, stepsOf } from '../runs/runs-rules';

/** One tray: the step, and the runs waiting for the person to take it. */
interface Tray {
  readonly step: RunStep;
  readonly runs: readonly PayrollRunItem[];
}

/** The papers waiting for the person's decision; `null` when the person's profile does not decide them (BR-PRL-042, BR-PRL-047). */
interface Papers {
  /** T-PRL P4: the openings (UC-PRL-073) and the applications (UC-PRL-068) waiting for the decision. */
  readonly openings: readonly BenefitOpening[] | null;
  readonly applications: readonly BenefitApplication[] | null;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | ({ state: 'ready'; trays: Tray[] } & Papers);

/**
 * "Autorizaciones" (T-PRL P1; the register's N-39): the payroll runs waiting for the person, one tray for each step of the run's flow
 * the person's permissions open: to review (`payroll.review`), to authorize (`payroll.approve`) and to pay (`payroll.pay`, the runs
 * authorized with a lot to pay). Since RUN-1 the held cases waiting for the accountant or for Gerencia sit in their own tray (UC-PRL-080), with "Responder", "Liberar" and "Devolver al contador" (UC-PRL-077..079). Each tray reads the runs list filtered on the step's status and leaves out the runs the person's own part in the run
 * bars them from (a hint: the API decides, BR-PRL-030, BR-PRL-040). A row opens the run's page, where the action is. Later slices add
 * their own trays (P3, P4). Since P4 the same person finds the pending opening balances (UC-PRL-073) and benefit applications (UC-PRL-068) of the accounts, with "Aprobar" and "Rechazar" (UC-PRL-062, UC-PRL-063, UC-PRL-069, UC-PRL-070), the ones the person recorded or requested listed disabled with the reason. Since P3 a person who holds `payroll_change.approve` also finds the pay changes (UC-PRL-052) and the staff
 * documents (UC-PRL-057) waiting, each with "Aprobar" and "Rechazar" (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059): the ones the
 * person proposed or recorded stay listed with the buttons disabled and the reason, since the person cannot decide them (BR-APR-002).
 */
@Component({
  selector: 'bba-payroll-approvals-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    BenefitRowActions,
    ButtonComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    HeldCasesPanel,
    DecisionBoard,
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
        @if (trays().length === 0 && caseStages.length === 0 && !decides && openings() === null) {
          <bba-empty-state
            icon="inbox"
            data-testid="approvals-none"
            [title]="'payroll.approvals.noStepsTitle' | translate"
            [body]="'payroll.approvals.noStepsBody' | translate"
          />
        }
        @if (nothingWaits()) {
          <bba-empty-state
            icon="inbox"
            data-testid="approvals-nothing"
            [title]="'payroll.approvals.nothingTitle' | translate"
            [body]="'payroll.approvals.nothingBody' | translate"
          />
        } @else if (emptyNames(); as names) {
          <p class="text-secondary summary" data-testid="approvals-summary">
            {{ 'payroll.approvals.summary' | translate: { names: names } }}
          </p>
        }
        @for (tray of waitingTrays(); track tray.step) {
          <section class="tray" [attr.data-testid]="'tray-' + tray.step">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.' + tray.step | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ tray.runs.length }})</span>
            </h2>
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
                      <a
                        class="link mono"
                        data-testid="approval-link"
                        [routerLink]="['/nomina/planillas', run.id]"
                        [state]="origin.from()"
                        >{{ run.number }}</a
                      >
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
          </section>
        }
        @if (caseStages.length > 0) {
          <section class="tray" data-testid="tray-cases" [hidden]="nothingWaits()">
            <h2 class="heading">{{ 'payroll.approvals.trays.cases' | translate }}</h2>
            <bba-held-cases-panel [stages]="caseStages" [compact]="true" (counted)="casesCount.set($event)" />
          </section>
        }
        @if (decides) {
          <bba-decision-board [hidden]="nothingWaits()" (saved)="fetch()" (counted)="boardCount.set($event)" />
        }
        @if (openingsWaiting(); as rows) {
          <section class="tray" data-testid="tray-openings">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.openings' | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ rows.length }})</span>
            </h2>
            <bba-table [label]="'payroll.approvals.trays.openings' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                  <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                  <th scope="col">{{ 'payroll.benefits.columns.cycleStart' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.benefits.columns.amount' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.benefits.columns.reference' | translate }}</th>
                  <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (opening of rows; track opening.id) {
                  <tr data-testid="opening-row" [attr.data-code]="opening.employee.code" [attr.data-benefit]="opening.benefit">
                    <td class="cell-nowrap">
                      <a
                        class="link mono"
                        data-testid="opening-link"
                        [state]="origin.from()"
                        [routerLink]="['/nomina/expedientes', opening.employeeId]"
                        [queryParams]="{ vista: 'prestaciones' }"
                        >{{ opening.employee.code }}</a
                      >
                    </td>
                    <td>{{ 'payroll.benefits.kind.' + opening.benefit | translate }}</td>
                    <td class="cell-nowrap">{{ date(opening.cycleStart) }}</td>
                    <td class="num">{{ money(opening.amount) }}</td>
                    <td class="hide-sm">{{ opening.reference }}</td>
                    <td>
                      <bba-benefit-row-actions kind="opening" [actions]="openingSteps(opening)" (act)="onOpening(opening, $event)" />
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </section>
        }
        @if (applicationsWaiting(); as rows) {
          <section class="tray" data-testid="tray-applications">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.applications' | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ rows.length }})</span>
            </h2>
            <bba-table [label]="'payroll.approvals.trays.applications' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                  <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                  <th scope="col">{{ 'payroll.benefits.columns.date' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.benefits.columns.amount' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.benefits.columns.reference' | translate }}</th>
                  <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (application of rows; track application.id) {
                  <tr data-testid="application-row" [attr.data-code]="application.employee.code" [attr.data-benefit]="application.benefit">
                    <td class="cell-nowrap">
                      <a
                        class="link mono"
                        data-testid="application-link"
                        [state]="origin.from()"
                        [routerLink]="['/nomina/expedientes', application.employee.id]"
                        [queryParams]="{ vista: 'prestaciones' }"
                        >{{ application.employee.code }}</a
                      >
                    </td>
                    <td>{{ 'payroll.benefits.kind.' + application.benefit | translate }}</td>
                    <td class="cell-nowrap">{{ date(application.date) }}</td>
                    <td class="num">{{ money(application.amount) }}</td>
                    <td class="hide-sm">{{ application.reference }}</td>
                    <td>
                      <bba-benefit-row-actions
                        kind="application"
                        [actions]="applicationSteps(application)"
                        (act)="onApplication(application, $event)"
                      />
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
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
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly session = inject(SessionStore);
  private readonly benefitApi = inject(BenefitApi);
  private readonly benefits = inject(BenefitActions);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly trays = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.trays : [];
  });

  protected readonly openings = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.openings : null;
  });
  protected readonly casesCount = signal<number | null>(null);
  protected readonly boardCount = signal<number | null>(null);
  protected readonly openingsWaiting = computed(() => {
    const rows = this.openings();
    return rows && rows.length > 0 ? rows : null;
  });
  protected readonly applicationsWaiting = computed(() => {
    const rows = this.applications();
    return rows && rows.length > 0 ? rows : null;
  });
  protected readonly waitingTrays = computed(() => this.trays().filter((tray) => tray.runs.length > 0));
  /** Nothing waits for the person: every list the page reads is empty (PAY-14: one statement instead of a page of "No hay…"). */
  protected readonly nothingWaits = computed(
    () =>
      this.load().state === 'ready' &&
      this.waitingTrays().length === 0 &&
      this.openingsWaiting() === null &&
      this.applicationsWaiting() === null &&
      (this.trays().length > 0 || this.caseStages.length > 0 || this.decides || this.openings() !== null) &&
      (this.caseStages.length === 0 || this.casesCount() === 0) &&
      (!this.decides || this.boardCount() === 0)
  );
  /** The sections with nothing waiting, named in one line ("Sin pendientes: …"). */
  protected readonly emptyNames = computed(() => {
    const names: string[] = [];
    for (const tray of this.trays())
      if (tray.runs.length === 0) names.push(this.translate.instant(`payroll.approvals.trays.${tray.step}`) as string);
    if (this.openings() !== null && this.openingsWaiting() === null)
      names.push(this.translate.instant('payroll.approvals.trays.openings') as string);
    if (this.applications() !== null && this.applicationsWaiting() === null)
      names.push(this.translate.instant('payroll.approvals.trays.applications') as string);
    return names.join(', ');
  });
  protected readonly applications = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.applications : null;
  });
  private readonly userId = computed(() => this.session.me()?.user?.id);
  /** The stages of held cases that wait for the person: the accountant's and Gerencia's (UC-REP-004). */
  protected readonly caseStages = stagesFor((code) => this.session.can(code));
  /** Gerencia's board of staff requests (V338 HR-4, UC-PRL-124) is for the holder of `payroll_change.approve`; the server decides. */
  protected readonly decides = this.session.can('payroll_change.approve');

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
          const answer = await firstValueFrom(this.api.listPayrollRuns({ query: { status: [...STEP_STATUSES[step]], size: 200 } }));
          return { step, runs: answer.items.filter((run) => !barredFrom(step, run, userId)) };
        })
      );
      // The benefit openings and applications need `payroll_change.approve` to be decided and `payroll.read` to be listed; the pay changes and staff documents are decided on the board.
      const decides = this.session.can('payroll_change.approve') && this.session.can('payroll.read');
      const [openings, applications] = decides
        ? await Promise.all([
            firstValueFrom(this.benefitApi.listOpenings({ status: ['PENDIENTE'], size: 200 })),
            firstValueFrom(this.benefitApi.listApplications({ status: ['PENDIENTE'], sort: 'createdAt', size: 200 }))
          ])
        : [null, null];
      this.load.set({
        state: 'ready',
        trays,
        openings: openings?.items ?? null,
        applications: applications?.items ?? null
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected openingSteps(opening: BenefitOpening): RowAction[] {
    return openingActions(opening, this.userId(), this.session);
  }

  protected applicationSteps(application: BenefitApplication): RowAction[] {
    return applicationActions(application, this.userId(), this.session);
  }

  protected async onOpening(opening: BenefitOpening, step: RowAction['action']): Promise<void> {
    const refresh = () => this.fetch();
    if (step === 'approve') await this.benefits.approveOpening(opening, refresh);
    else await this.benefits.rejectOpening(opening, refresh);
  }

  protected async onApplication(application: BenefitApplication, step: RowAction['action']): Promise<void> {
    const refresh = () => this.fetch();
    if (step === 'approve') await this.benefits.approveApplication(application, refresh);
    else await this.benefits.rejectApplication(application, refresh);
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
