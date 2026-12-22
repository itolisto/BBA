import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import type { PeriodCheckItem, PeriodResponse } from '@bba/api';
import { PerApi } from '@bba/api/per';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  type StatusTone,
  TableComponent,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { checkLink, checkStateKey, checkTone, isKnownCheck, sortChecks } from './period-checks';

/** What the periods screen hands the dialog: the month, and whether it only shows the checks or also closes the month. */
export interface PeriodChecksDialogData {
  readonly period: PeriodResponse;
  readonly mode: 'view' | 'close';
}

type Checks = { state: 'loading' } | { state: 'error'; key: string } | { state: 'ready'; items: PeriodCheckItem[] };

/**
 * A month's close checks (UC-PER-006) and, in `close` mode, its close (UC-PER-003 since slice 13a): every check of the month with
 * "Correcto", "Pendiente" or "Aviso", its count for who reads it and a link to its list. The close is the API's decision: the
 * dialog shows what fails, sends `confirmWarnings` when a warning fails (closing after seeing it is accepting it) and says a refusal
 * inline. Answers `true` once the month closed.
 */
@Component({
  selector: 'bba-period-checks-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    RouterLink,
    TranslatePipe,
    ButtonComponent,
    ReasonComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (data.mode === 'close' ? 'ledger.periods.closeTitle' : 'ledger.periods.checks.title') | translate: { period: name } }}
    </h2>
    <mat-dialog-content>
      @if (data.mode === 'close') {
        <p>{{ 'ledger.periods.closeMessage' | translate }}</p>
      }
      @switch (checks().state) {
        @case ('loading') {
          <bba-spinner [label]="'ledger.periods.checks.loading' | translate" />
        }
        @case ('error') {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ $any(checks()).key | translate }}</span>
          </div>
        }
        @default {
          <bba-table class="checks" data-testid="period-checks" [label]="'ledger.periods.checks.title' | translate: { period: name }">
            <thead>
              <tr>
                <th scope="col">{{ 'ledger.periods.checks.check' | translate }}</th>
                <th scope="col">{{ 'ledger.periods.checks.state' | translate }}</th>
                <th scope="col" class="num">{{ 'ledger.periods.checks.count' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (item of items(); track item.code) {
                <tr [attr.data-check]="item.code">
                  <th scope="row">
                    {{ known(item.code) ? ('ledger.periods.checks.code.' + item.code | translate) : item.code }}
                    @if (!item.passed && item.severity === 'BLOCKING') {
                      <bba-status-tag tone="danger" [label]="'ledger.periods.checks.blocksClose' | translate" />
                    }
                    @if (!item.passed && link(item); as to) {
                      <a
                        class="link check-link"
                        data-testid="check-link"
                        [routerLink]="to.route"
                        [queryParams]="to.query"
                        (click)="ref.close(false)"
                        >{{ 'ledger.periods.checks.open' | translate }}</a
                      >
                    }
                  </th>
                  <td><bba-status-tag [tone]="tone(item)" [label]="stateKey(item) | translate" /></td>
                  <td class="num">{{ item.passed || item.count === null || item.count === undefined ? '—' : count(item.count) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
          <!-- Slice 14e (UC-PER-006 A2): a failing line that tells its oldest's age, the deposits in transit. -->
          @for (item of items(); track item.code) {
            @if (!item.passed && item.oldestDays !== null && item.oldestDays !== undefined) {
              <p class="note text-secondary" [attr.data-oldest]="item.code">
                {{
                  (item.oldestDays === 1 ? 'ledger.periods.checks.oldestDay' : 'ledger.periods.checks.oldestDays')
                    | translate: { days: item.oldestDays }
                }}
              </p>
            }
          }
          @if (data.mode === 'close' && blocking() > 0) {
            <p class="note text-secondary" data-testid="checks-blocking">{{ 'ledger.periods.checks.blocking' | translate }}</p>
          }
          @if (data.mode === 'close' && warnings() > 0) {
            <p class="note text-secondary" data-testid="checks-warnings">{{ 'ledger.periods.checks.warnings' | translate }}</p>
          }
        }
      }
      @if (failure(); as failed) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failed.key | translate: failed.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      @if (data.mode === 'close') {
        <bba-reason [text]="blocking() > 0 ? 'ledger.periods.checks.resolve' : null" [params]="{ count: blocking() }" />
        <bba-button variant="text" [label]="'ledger.periods.cancel' | translate" [disabled]="closing()" (clicked)="ref.close(false)" />
        <bba-button
          variant="filled"
          tone="warn"
          icon="lock"
          [label]="'ledger.periods.close' | translate"
          [loading]="closing()"
          [disabled]="checks().state === 'loading' || blocking() > 0"
          (clicked)="close()"
        />
      } @else {
        <bba-button variant="filled" [label]="'ledger.periods.checks.done' | translate" (clicked)="ref.close(false)" />
      }
    </mat-dialog-actions>
  `,
  styles: `
    .checks,
    .note,
    .form-error {
      margin-top: var(--space-3);
    }
    .check-link {
      display: block;
      font-weight: normal;
    }
  `
})
export class PeriodChecksDialogComponent {
  protected readonly data = inject<PeriodChecksDialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<PeriodChecksDialogComponent, boolean>>(MatDialogRef);
  private readonly api = inject(PerApi);
  private readonly session = inject(SessionStore);

  private readonly translate = inject(TranslateService);
  /** "noviembre 2026", the month in words (GAP-LED-01: the ISO "2026-11" is for the address bar, not the title). */
  protected readonly name = `${(this.translate.instant(`ledger.month.${this.data.period.month}`) as string).toLowerCase()} ${this.data.period.year}`;
  protected readonly checks = signal<Checks>({ state: 'loading' });
  protected readonly items = computed(() => {
    const checks = this.checks();
    return checks.state === 'ready' ? sortChecks(checks.items) : [];
  });
  protected readonly blocking = computed(() => this.items().filter((item) => !item.passed && item.severity === 'BLOCKING').length);
  protected readonly warnings = computed(() => this.items().filter((item) => !item.passed && item.severity === 'WARNING').length);
  protected readonly closing = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly known = isKnownCheck;
  protected readonly tone = (item: PeriodCheckItem): StatusTone => checkTone(item);
  protected readonly stateKey = checkStateKey;
  protected readonly count = formatCount;

  constructor() {
    void this.load();
  }

  /** A failing check's list, for who reads it (its `readCode`); none otherwise. */
  protected link(item: PeriodCheckItem): { route: string; query: Record<string, string> } | null {
    return this.session.can(item.readCode) ? checkLink(item.code) : null;
  }

  private async load(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.getPeriodChecks({ path: { id: this.data.period.id } }));
      this.checks.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.checks.set({ state: 'error', key: errorKey(toApiError(error).code) });
    }
  }

  protected async close(): Promise<void> {
    if (this.closing()) return;
    this.closing.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      // The warnings the person saw are the ones accepted (UC-PER-003 step 2); the API refuses if one appears meanwhile.
      const body = this.warnings() > 0 ? { confirmWarnings: true } : undefined;
      await firstValueFrom(this.api.closePeriod({ path: { id: this.data.period.id } }, body));
      this.ref.close(true);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
      this.closing.set(false);
      this.ref.disableClose = false;
      // The checks may have changed since the dialog opened: show them as they are now.
      if (failure.code === 'PER_DOCUMENTS_PENDING' || failure.code === 'PER_CLOSE_WARNINGS') void this.load();
    }
  }
}
