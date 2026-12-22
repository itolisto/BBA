import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { HeldCaseResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { HeldCaseActions } from './case-actions';
import { CASE_STAGE_TONE, type CaseAction, type CaseStage, caseActions } from './cases-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: HeldCaseResponse[] };

/**
 * The held cases of a run or of the company, with the actions the person may try on each (RUN-1, UC-PRL-075..080): "Responder" for the
 * accountant on a `CONTABILIDAD` case, "Liberar" and "Devolver al contador" for Gerencia on a `GERENCIA` case, "Quitar la retención" on a
 * mark while the run is reviewed. Lists `GET /api/v1/payroll/held-cases` filtered on [runId] and [stages]; the API decides who may
 * (BR-PRL-053). After an action the list is read again, with [reloadHolder], the screen holding the panel reading what depends on
 * it (the run, its lots); a confirmation waits for both (GEN-10).
 */
@Component({
  selector: 'bba-held-cases-panel',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.cases.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @if (items().length === 0) {
          @if (compact()) {
            <bba-banner tone="info" data-testid="cases-empty">{{ 'payroll.cases.emptyBody' | translate }}</bba-banner>
          } @else {
            <bba-empty-state
              icon="person_off"
              data-testid="cases-empty"
              [title]="'payroll.cases.emptyTitle' | translate"
              [body]="'payroll.cases.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table data-testid="cases" [label]="'payroll.cases.title' | translate">
            <thead>
              <tr>
                @if (!runId()) {
                  <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                }
                <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                <th scope="col">{{ 'payroll.cases.columns.stage' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.cases.columns.note' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.cases.columns.outcome' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.cases.columns.net' | translate }}</th>
                <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (held of items(); track held.id) {
                <tr data-testid="case-row" [attr.data-code]="held.employeeCode" [attr.data-stage]="held.stage">
                  @if (!runId()) {
                    <td class="cell-nowrap">
                      <a
                        class="link mono"
                        data-testid="case-run-link"
                        [routerLink]="['/nomina/planillas', held.runId]"
                        [state]="origin.from()"
                        >{{ held.runNumber }}</a
                      >
                    </td>
                  }
                  <th scope="row">
                    <span class="mono code">{{ held.employeeCode }}</span>
                    <span class="text-secondary name">{{ held.employeeName }}</span>
                  </th>
                  <td class="cell-nowrap">
                    <bba-status-tag
                      data-testid="case-stage"
                      [tone]="tone(held.stage)"
                      [label]="'payroll.cases.stage.' + held.stage | translate"
                    />
                    @if (held.lotNumber) {
                      <span class="text-secondary mono" data-testid="case-lot"> {{ held.lotNumber }}</span>
                    }
                  </td>
                  <td class="hide-sm note">
                    <span data-testid="case-note">{{ held.note }}</span>
                    @if (held.answerNote) {
                      <span class="text-secondary block" data-testid="case-answer-note">{{ held.answerNote }}</span>
                    }
                    @if (held.askNote) {
                      <span class="text-secondary block" data-testid="case-ask-note">
                        {{ 'payroll.cases.askedNote' | translate: { note: held.askNote } }}
                      </span>
                    }
                  </td>
                  <td class="hide-sm">
                    {{ held.outcome ? ('payroll.cases.outcome.' + held.outcome | translate) : '—' }}
                  </td>
                  <td class="num hide-sm" data-testid="case-net">
                    {{ net(held) }}
                    @if (held.markedAt) {
                      <span class="text-secondary block">{{ instant(held.markedAt) }}</span>
                    }
                  </td>
                  <td>
                    <div class="row-actions">
                      @for (action of actions(held); track action) {
                        <bba-button
                          size="sm"
                          [variant]="action === 'release' || action === 'answer' ? 'filled' : 'outlined'"
                          [attr.data-testid]="'case-' + action"
                          [label]="'payroll.cases.actions.' + action | translate"
                          [disabled]="dialogLock.running()"
                          (clicked)="act(held, action)"
                        />
                      }
                    </div>
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name,
    .block {
      display: block;
    }
    .note {
      max-inline-size: 24rem;
      white-space: normal;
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
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class HeldCasesPanel {
  /** Only the cases of this run. */
  readonly runId = input<string | null>(null);
  /** Only the cases in these stages (all when empty). */
  readonly stages = input<readonly CaseStage[]>([]);
  /** A banner for an empty list instead of the empty state, for a panel inside another page. */
  readonly compact = input(false);
  /** The holder's own version (a run's): a change reads the list again, since the holder's step moves the cases (the approval sends them). */
  readonly refreshOn = input<number | null>(null);
  /** The holder's read of what depends on the cases; none on a page that shows nothing else of them. */
  readonly reloadHolder = input<() => Promise<unknown>>(() => Promise.resolve());
  /** The cases the list holds, after each read (the Autorizaciones page counts what waits). */
  readonly counted = output<number>();

  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly session = inject(SessionStore);
  private readonly actionsOf = inject(HeldCaseActions);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });

  constructor() {
    effect(() => {
      this.runId();
      this.stages();
      this.refreshOn();
      untracked(() => void this.fetch());
    });
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const stages = this.stages();
      const answer = await firstValueFrom(
        this.api.listPayrollHeldCases({
          query: {
            ...(this.runId() ? { runId: this.runId()! } : {}),
            ...(stages.length > 0 ? { stage: [...stages] } : {}),
            size: 200
          }
        })
      );
      this.load.set({ state: 'ready', items: answer.items });
      this.counted.emit(answer.items.length);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected tone(stage: string) {
    return CASE_STAGE_TONE[stage as CaseStage];
  }

  protected actions(held: HeldCaseResponse): CaseAction[] {
    return caseActions(held, (code) => this.session.can(code), this.session.me()?.user?.id);
  }

  protected net(held: HeldCaseResponse): string {
    const cents = held.finalNet ?? held.proposedNet;
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async act(held: HeldCaseResponse, action: CaseAction): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const refresh = () => Promise.all([this.fetch(), this.reloadHolder()()]);
      if (action === 'answer') await this.actionsOf.answer(held, refresh);
      else if (action === 'release') await this.actionsOf.release(held, refresh);
      else if (action === 'ask') await this.actionsOf.ask(held, refresh);
      else await this.actionsOf.remove({ id: held.id, version: held.version, employeeCode: held.employeeCode }, refresh);
    });
  }
}
