import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import type { PersonnelAnnexRecord, PersonnelAnnexResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { actorName, answerKey, recordName, signatureBlocks } from './annex-rules';

type Load =
  { state: 'loading' } | { state: 'missing' } | { state: 'error'; error: ApiError } | { state: 'ready'; annex: PersonnelAnnexResponse };

/**
 * "Anexo de personal" (V338 HR-4; UC-PRL-126, BR-PRL-081): the annex frozen when the run was submitted, as stored, never rebuilt: the
 * folio, the three declarations, the movements and the files "En expediente" of the fortnight, the pay changes and the four signature
 * blocks. "Imprimir anexo" prints this section alone on a letter page in portrait (the run page marks the rest `no-print`). A run with
 * none (a draft, or one submitted before the annex existed) says so; the way out is the return and a new submission.
 */
@Component({
  selector: 'bba-personnel-annex',
  imports: [BannerComponent, ButtonComponent, ErrorStateComponent, SpinnerComponent, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="annex" data-testid="personnel-annex">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner class="no-print" [label]="'payroll.annex.loading' | translate" />
        }
        @case ('missing') {
          <h2 class="heading no-print">{{ 'payroll.annex.title' | translate }}</h2>
          <bba-banner class="no-print" tone="info" data-testid="annex-missing">{{ 'payroll.annex.missing' | translate }}</bba-banner>
        }
        @case ('error') {
          <h2 class="heading no-print">{{ 'payroll.annex.title' | translate }}</h2>
          <bba-error-state class="no-print" [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (annex(); as a) {
            <header class="head">
              <div>
                <h2 class="heading" data-testid="annex-title">
                  {{ 'payroll.annex.title' | translate }} · <span class="mono" data-testid="annex-folio">{{ a.folio }}</span>
                </h2>
                <p class="print-only company">{{ session.me()?.tenant?.name }}</p>
                <p class="text-secondary" data-testid="annex-period">
                  {{ date(a.annex.periodStart) }} - {{ date(a.annex.periodEnd) }} ·
                  {{ 'payroll.frequency.' + a.annex.frequency | translate }} ·
                  {{ 'payroll.runs.kind.' + a.annex.runKind | translate }}
                </p>
                <p class="text-secondary" data-testid="annex-frozen">
                  {{ 'payroll.annex.frozen' | translate: { submission: a.submission, at: instant(a.frozenAt), by: actor(a, a.frozenBy) } }}
                </p>
                <p class="text-secondary mono small" data-testid="annex-fingerprint" [attr.title]="a.fingerprint">
                  {{ 'payroll.annex.fingerprint' | translate }} {{ a.fingerprint.slice(0, 16) }}
                </p>
              </div>
              <bba-button
                class="no-print"
                variant="outlined"
                icon="print"
                data-testid="print-annex"
                [label]="'payroll.annex.print' | translate"
                (clicked)="print()"
              />
            </header>

            <h3 class="sub">{{ 'payroll.annex.declarations' | translate }}</h3>
            <bba-table data-testid="annex-declarations" [label]="'payroll.annex.declarations' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.annex.columns.kind' | translate }}</th>
                  <th scope="col">{{ 'payroll.annex.columns.answer' | translate }}</th>
                  <th scope="col">{{ 'payroll.annex.columns.by' | translate }}</th>
                  <th scope="col">{{ 'payroll.annex.columns.at' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (declaration of a.annex.declarations; track declaration.kind) {
                  <tr data-testid="annex-declaration" [attr.data-kind]="declaration.kind" [attr.data-answer]="answer(declaration.answer)">
                    <th scope="row">{{ 'payroll.movements.kind.' + declaration.kind | translate }}</th>
                    <td>{{ 'payroll.annex.answer.' + answer(declaration.answer) | translate }}</td>
                    <td>{{ declaration.by ? actor(a, declaration.by) : '—' }}</td>
                    <td class="cell-nowrap">{{ declaration.at ? instant(declaration.at) : '—' }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>

            <h3 class="sub">{{ 'payroll.annex.records' | translate }}</h3>
            @if (a.annex.records.length === 0) {
              <p class="text-secondary" data-testid="annex-no-records">{{ 'payroll.annex.noRecords' | translate }}</p>
            } @else {
              <bba-table data-testid="annex-records" [label]="'payroll.annex.records' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.annex.columns.record' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.dates' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.position' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.annex.columns.salary' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.allowed' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.recordedBy' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (record of a.annex.records; track $index) {
                    <tr
                      data-testid="annex-record"
                      [attr.data-kind]="record.kind"
                      [attr.data-origin]="record.origin"
                      [attr.data-code]="record.code"
                    >
                      <th scope="row">
                        {{ 'payroll.movements.kind.' + record.kind | translate }}
                        <span class="text-caption mono">{{ record.number ?? ('payroll.annex.origin.FILE' | translate) }}</span>
                        @if (record.outOfPay) {
                          <bba-status-tag
                            data-testid="annex-out"
                            tone="warning"
                            [label]="'payroll.annex.out.' + (record.outReason ?? 'NONE') | translate"
                          />
                        }
                      </th>
                      <td>
                        <span class="mono">{{ record.code }}</span>
                        <span class="text-caption">{{ name(record) }}</span>
                      </td>
                      <td class="cell-nowrap">{{ dates(record) }}</td>
                      <td>{{ record.position }}</td>
                      <td class="num">
                        {{ record.salary === null || record.salary === undefined ? '—' : money(record.salary) }}
                        @if (record.extraBonus > 0) {
                          <span class="text-caption" data-testid="annex-bonus">{{
                            'payroll.annex.bonus' | translate: { amount: money(record.extraBonus) }
                          }}</span>
                        }
                        @if (record.adjustment !== null && record.adjustment !== undefined) {
                          <span class="text-caption" data-testid="annex-adjustment">{{
                            'payroll.annex.adjustment' | translate: { amount: money(record.adjustment) }
                          }}</span>
                        }
                      </td>
                      <td>
                        <span class="text-caption">{{
                          'payroll.annex.overtime' | translate: { answer: ('payroll.annex.flag.' + record.overtimeAllowed | translate) }
                        }}</span>
                        <span class="text-caption">{{
                          'payroll.annex.productivity'
                            | translate: { answer: ('payroll.annex.flag.' + record.productivityAllowed | translate) }
                        }}</span>
                      </td>
                      <td>
                        {{ record.recordedBy ? actor(a, record.recordedBy) : '—' }}
                        @if (record.revision !== null && record.revision !== undefined) {
                          <span class="text-caption">{{ 'payroll.annex.revision' | translate: { n: record.revision } }}</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }

            <h3 class="sub">{{ 'payroll.annex.payChanges' | translate }}</h3>
            @if (a.annex.payChanges.length === 0) {
              <p class="text-secondary" data-testid="annex-no-changes">{{ 'payroll.annex.noChanges' | translate }}</p>
            } @else {
              <bba-table data-testid="annex-pay-changes" [label]="'payroll.annex.payChanges' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.annex.columns.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.concept' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.annex.columns.before' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.annex.columns.after' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.from' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.proposedBy' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.approvedBy' | translate }}</th>
                    <th scope="col">{{ 'payroll.annex.columns.reason' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (change of a.annex.payChanges; track change.id) {
                    <tr data-testid="annex-pay-change" [attr.data-kind]="change.kind" [attr.data-code]="change.code">
                      <th scope="row">
                        <span class="mono">{{ change.code }}</span>
                        <span class="text-caption">{{ name(change) }}</span>
                      </th>
                      <td>{{ 'payroll.changes.kind.' + change.kind | translate }}</td>
                      <td class="num">{{ change.before === null || change.before === undefined ? '—' : money(change.before) }}</td>
                      <td class="num">
                        @if (change.kind === 'COTIZACION_INCENTIVO') {
                          {{ (change.optIn ? 'payroll.changes.optIn.yes' : 'payroll.changes.optIn.no') | translate }}
                        } @else {
                          {{ money(change.after) }}
                        }
                      </td>
                      <td class="cell-nowrap">{{ date(change.from) }}</td>
                      <td>{{ actor(a, change.proposedBy) }}</td>
                      <td>{{ change.approvedBy ? actor(a, change.approvedBy) : '—' }}</td>
                      <td>{{ change.reason }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }

            <div class="signatures" data-testid="annex-signatures">
              @for (block of signatures(); track block.key) {
                <div class="signature" data-testid="annex-signature" [attr.data-block]="block.key" [attr.data-signed]="block.name !== null">
                  <span class="signed">{{ block.name ?? '' }}</span>
                  <span class="role">{{ 'payroll.annex.signature.' + block.key | translate }}</span>
                </div>
              }
            </div>
            @if (net() !== null) {
              <p class="net" data-testid="annex-net">{{ 'payroll.annex.net' | translate: { amount: money(net() ?? 0) } }}</p>
            }
          }
        }
      }
    </section>
  `,
  styles: `
    :host {
      display: block;
    }
    .annex {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .sub {
      margin: var(--space-2) 0 0;
      font-size: var(--font-size-body);
    }
    p {
      margin: 0;
    }
    .small {
      font-size: var(--font-size-small);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .text-caption {
      display: block;
    }
    .signatures {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr));
      gap: var(--space-6);
      margin-top: var(--space-6);
      break-inside: avoid;
    }
    .signature {
      display: flex;
      flex-direction: column;
      justify-content: flex-end;
      gap: var(--space-1);
      min-height: 4.5rem;
      border-bottom: 1px solid var(--border-control);
    }
    .signed {
      min-height: 1.5em;
    }
    .role {
      border-top: 1px solid var(--border);
      padding-top: var(--space-1);
      color: var(--text-secondary);
    }
    .net {
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class PersonnelAnnex {
  /** The run whose annex is shown (`GET /api/v1/payroll/runs/{id}/personnel-annex`). */
  readonly runId = input.required<string>();
  /** The run's net, printed beside the signatures ("authorised or presented"); null prints none. */
  readonly runNet = input<number | null>(null);
  /** The run's version: the annex is read again when a step moved it (a return and a new submission replace it). */
  readonly refreshOn = input<number | null>(null);

  private readonly api = inject(PrlApi);
  private readonly document = inject(DOCUMENT);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly annex = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.annex : null;
  });
  protected readonly net = computed(() => this.runNet());
  protected readonly signatures = computed(() => {
    const annex = this.annex();
    return annex ? signatureBlocks(annex) : [];
  });

  constructor() {
    effect(() => {
      this.runId();
      this.refreshOn();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', annex: await firstValueFrom(this.api.getRunPersonnelAnnex({ path: { id: this.runId() } })) });
    } catch (error) {
      const failure = toApiError(error);
      this.load.set(failure.status === 404 ? { state: 'missing' } : { state: 'error', error: failure });
    }
  }

  protected answer = answerKey;
  protected name = recordName;

  protected actor(annex: PersonnelAnnexResponse, id: string | null | undefined): string {
    return actorName(annex.actors, id);
  }

  protected dates(record: PersonnelAnnexRecord): string {
    return record.to && record.to !== record.from ? `${formatDate(record.from)} - ${formatDate(record.to)}` : formatDate(record.from);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** UC-PRL-126: the browser's own print of this section on a letter page in portrait (`_print.scss`); the rest of the page is `no-print`. */
  protected print(): void {
    this.document.defaultView?.print();
  }
}
