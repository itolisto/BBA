import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { FileChangeResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatInstant
} from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DECISION_TONE, type DecisionStatus } from '../changes/changes-rules';
import { SCOPE_FIELDS } from './file-change-rules';

export interface FileChangeDetailData {
  readonly id: string;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; change: FileChangeResponse };

interface RevisionRow {
  readonly revision: number;
  readonly status: string;
  readonly note: string | null;
  readonly support: string | null;
  readonly at: string;
}

/**
 * A file-change request with its history (UC-PRL-116; V338 ASTRA338 L38589): the values seen and asked, the reason, the decision note,
 * each earlier revision with the note that returned it, and the approval rounds. The account number shows as the API sends it.
 */
@Component({
  selector: 'bba-file-change-detail',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    BannerComponent,
    ButtonComponent,
    ErrorStateComponent,
    KeyValueComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.fileChange.detail.title' | translate }}</h2>
    <mat-dialog-content>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.fileChange.detail.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
        }
        @default {
          @if (ready(); as change) {
            <bba-key-value data-testid="fc-summary" [items]="summary(change)" />
            @if (change.decisionNote) {
              <bba-banner tone="info" data-testid="fc-decision-note">{{
                'payroll.fileChange.detail.decisionNote' | translate: { note: change.decisionNote }
              }}</bba-banner>
            }
            <bba-table data-testid="fc-values" [label]="'payroll.fileChange.detail.values' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fileChange.detail.field' | translate }}</th>
                  <th scope="col">{{ 'payroll.fileChange.detail.before' | translate }}</th>
                  <th scope="col">{{ 'payroll.fileChange.detail.after' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (name of names(change); track name) {
                  <tr [attr.data-field]="name">
                    <th scope="row">{{ 'payroll.fileChange.fields.' + name | translate }}</th>
                    <td>{{ value(name, change.before[name]) }}</td>
                    <td>{{ value(name, change.after[name]) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
            <h3 class="heading">{{ 'payroll.fileChange.detail.revisions' | translate }}</h3>
            <bba-table data-testid="fc-revisions" [label]="'payroll.fileChange.detail.revisions' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fileChange.detail.revision' | translate }}</th>
                  <th scope="col">{{ 'payroll.fileChange.detail.state' | translate }}</th>
                  <th scope="col">{{ 'payroll.fileChange.detail.note' | translate }}</th>
                  <th scope="col">{{ 'payroll.fileChange.detail.when' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of revisions(change); track row.revision) {
                  <tr data-testid="fc-revision" [attr.data-revision]="row.revision">
                    <td>{{ row.revision }}</td>
                    <td>
                      <bba-status-tag [tone]="tone(row.status)" [label]="'payroll.decision.' + row.status | translate" />
                    </td>
                    <td>{{ row.note ?? row.support ?? '—' }}</td>
                    <td class="cell-nowrap">{{ instant(row.at) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
            @if (change.rounds.length > 0) {
              <h3 class="heading">{{ 'payroll.fileChange.detail.rounds' | translate }}</h3>
              <bba-table data-testid="fc-rounds" [label]="'payroll.fileChange.detail.rounds' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fileChange.detail.round' | translate }}</th>
                    <th scope="col">{{ 'payroll.fileChange.detail.step' | translate }}</th>
                    <th scope="col">{{ 'payroll.fileChange.detail.person' | translate }}</th>
                    <th scope="col">{{ 'payroll.fileChange.detail.when' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (round of change.rounds; track round.id) {
                    @for (step of round.steps; track $index) {
                      <tr data-testid="fc-step" [attr.data-round]="round.number" [attr.data-kind]="step.kind">
                        <td>{{ round.number }}</td>
                        <td>{{ stepLabel(step.kind) }}</td>
                        <td data-testid="fc-step-actor">
                          {{ step.actor.name ?? ('payroll.fileChange.detail.unknownPerson' | translate) }}
                        </td>
                        <td class="cell-nowrap">{{ instant(step.occurredAt) }}</td>
                      </tr>
                    }
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" data-testid="fc-close" [label]="'payroll.fileChange.detail.close' | translate" (clicked)="close()" />
    </mat-dialog-actions>
  `,
  styles: `
    .heading {
      margin: var(--space-3) 0 var(--space-1);
      font-size: var(--font-size-subheading);
    }
  `
})
export class FileChangeDetail implements OnInit {
  private readonly data = inject<FileChangeDetailData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<FileChangeDetail>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);

  ngOnInit(): void {
    void this.fetch();
  }

  protected ready(): FileChangeResponse | null {
    const load = this.load();
    return load.state === 'ready' ? load.change : null;
  }

  protected async fetch(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [change, dimensions] = await Promise.all([
        firstValueFrom(this.api.getFileChange({ path: { id: this.data.id } })),
        loadDimensionOptions(this.dim).catch(() => NO_DIMENSIONS)
      ]);
      this.dimensions.set(dimensions);
      this.load.set({ state: 'ready', change });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected close(): void {
    this.ref.close();
  }

  protected tone(status: string) {
    return DECISION_TONE[status as DecisionStatus] ?? 'neutral';
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** A round's step as the person reads it; a kind the list does not name keeps its code. */
  protected stepLabel(kind: string): string {
    const key = `payroll.fileChange.detail.stepKind.${kind}`;
    const text = this.translate.instant(key) as string;
    return text === key ? kind : text;
  }

  protected names(change: FileChangeResponse): string[] {
    return SCOPE_FIELDS[change.scope as keyof typeof SCOPE_FIELDS].map((spec) => spec.name).filter((name) => name in change.after);
  }

  protected summary(change: FileChangeResponse): KeyValueItem[] {
    const t = (key: string, params?: object) => this.translate.instant(key, params) as string;
    return [
      { label: t('payroll.fileChange.detail.number'), value: change.number, mono: true },
      { label: t('payroll.fileChange.detail.scope'), value: t(`payroll.fileChange.scope.${change.scope}`) },
      {
        label: t('payroll.fileChange.detail.state'),
        value: null,
        tag: { tone: this.tone(change.status), label: t(`payroll.decision.${change.status}`), testId: 'fc-status' }
      },
      { label: t('payroll.fileChange.detail.revision'), value: String(change.revision) },
      { label: t('payroll.fileChange.support'), value: change.support ?? '—' },
      { label: t('payroll.fileChange.detail.proposedBy'), value: change.proposer.name ?? t('payroll.fileChange.detail.unknownPerson') },
      { label: t('payroll.fileChange.detail.proposedAt'), value: formatInstant(change.proposedAt) },
      ...(change.decider
        ? [
            {
              label: t('payroll.fileChange.detail.decidedBy'),
              value: `${change.decider.name ?? t('payroll.fileChange.detail.unknownPerson')}${change.decidedAt ? ` · ${formatInstant(change.decidedAt)}` : ''}`
            }
          ]
        : [])
    ];
  }

  protected revisions(change: FileChangeResponse): RevisionRow[] {
    const earlier: RevisionRow[] = change.revisions.map((revision) => ({
      revision: revision.revision,
      status: String(revision.snapshot['status'] ?? 'DEVUELTA'),
      note: revision.note ?? null,
      support: typeof revision.snapshot['support'] === 'string' ? revision.snapshot['support'] : null,
      at: revision.recordedAt
    }));
    const now: RevisionRow = {
      revision: change.revision,
      status: change.status,
      note: change.decisionNote ?? null,
      support: change.support ?? null,
      at: change.decidedAt ?? change.proposedAt
    };
    return [...earlier, now];
  }

  /** A value as the person reads it: yes or no, a date, the label of an enumeration or a dimension, else the text as the API sent it. */
  protected value(name: string, raw: unknown): string {
    if (raw === null || raw === undefined || raw === '') return '—';
    const t = (key: string) => this.translate.instant(key) as string;
    if (typeof raw === 'boolean') return t(raw ? 'payroll.fileChange.yes' : 'payroll.fileChange.no');
    const spec = Object.values(SCOPE_FIELDS)
      .flat()
      .find((field) => field.name === name);
    const text = String(raw);
    if (spec?.kind === 'date') return formatDate(text);
    if (spec?.kind === 'weekday') return t(`payroll.weekday.${text}`);
    if (spec?.kind === 'enum') return t(`payroll.${spec.labels}.${text}`);
    if (spec?.kind === 'dimension' && spec.dimension) {
      const option = this.dimensions()[spec.dimension].find((item) => item.value === text);
      return option ? `${option.code ?? ''} ${option.label}`.trim() : text;
    }
    return text;
  }
}
