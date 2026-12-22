import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { AuditEventDetailResponse } from '@bba/api';
import { AudApi } from '@bba/api/aud';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  KeyValueComponent,
  type KeyValueItem,
  SpinnerComponent,
  StatusTagComponent,
  formatInstant
} from '@bba/ui';
import { type ChangeRow, EventFormatter } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { hasHistory, recordRoute, recordText, severityReasonKey, severityTone, summariseAgent } from './describe';

/** What the dialog answers: nothing, or the record whose history the auditor asked to see. */
export interface RecordFilter {
  readonly entityType: string;
  readonly entityId: string;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; event: AuditEventDetailResponse };

/**
 * One event of the log (UC-AUD-002): when, who, what and on which record, then the changed fields side by side, then where the
 * request came from. "Ver historial del registro" closes the dialog asking the list to filter by that record.
 */
@Component({
  selector: 'bba-event-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    ButtonComponent,
    KeyValueComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'audit.detail.title' | translate }}</h2>
    <mat-dialog-content data-testid="audit-event">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'audit.detail.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @let event = $any(load()).event;
          <div class="head">
            <bba-status-tag [tone]="tone(event.severity)" [label]="'audit.severity.' + event.severity | translate" />
            @if (reasonKey(event); as reason) {
              <span class="text-secondary" data-testid="severity-reason">{{ reason | translate }}</span>
            }
          </div>
          <bba-key-value [items]="facts()" />
          @if (recordLink(); as link) {
            <p class="open-record">
              <a class="link" data-testid="open-record" [routerLink]="link" [state]="origin.from()" (click)="ref.close()">{{
                'audit.detail.openRecord' | translate
              }}</a>
            </p>
          }
          <h3 class="section">{{ 'audit.detail.changes' | translate }}</h3>
          @if (rows().length === 0) {
            <p class="text-secondary">{{ 'audit.detail.noChanges' | translate }}</p>
          } @else {
            <div class="table-wrap">
              <table class="data-table" data-testid="audit-changes">
                <caption class="sr-only">
                  {{
                    'audit.detail.changes' | translate
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col">{{ 'audit.detail.field' | translate }}</th>
                    <th scope="col">{{ 'audit.detail.before' | translate }}</th>
                    <th scope="col">{{ 'audit.detail.after' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rows(); track row.field) {
                    <tr>
                      <th scope="row" [class.mono]="!row.known">{{ row.label }}</th>
                      <td class="value">{{ row.before }}</td>
                      <td class="value">{{ row.after }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
          <h3 class="section">{{ 'audit.detail.origin' | translate }}</h3>
          <bba-key-value [items]="sourceFacts()" />
          @if (technical().length > 0) {
            <bba-button
              variant="text"
              size="sm"
              data-testid="toggle-technical"
              [icon]="showTechnical() ? 'unfold_less' : 'unfold_more'"
              [label]="(showTechnical() ? 'audit.detail.hideTechnical' : 'audit.detail.showTechnical') | translate"
              (clicked)="showTechnical.set(!showTechnical())"
            />
            @if (showTechnical()) {
              <bba-key-value [items]="technical()" />
            }
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      @if (record(); as record) {
        <bba-button
          variant="text"
          icon="history"
          data-testid="record-history"
          [label]="'audit.detail.history' | translate"
          (clicked)="ref.close(record)"
        />
      }
      <bba-button variant="filled" [label]="'audit.detail.close' | translate" (clicked)="ref.close()" />
    </mat-dialog-actions>
  `,
  styles: `
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-3);
      margin-bottom: var(--space-3);
    }
    .open-record {
      margin: var(--space-3) 0 0;
    }
    .section {
      margin: var(--space-5) 0 var(--space-2);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .value {
      overflow-wrap: anywhere;
    }
  `
})
export class EventDialog implements OnInit {
  private readonly id = inject<string>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<EventDialog, RecordFilter>>(MatDialogRef);
  private readonly api = inject(AudApi);
  private readonly translate = inject(TranslateService);
  private readonly events = inject(EventFormatter);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly facts = signal<KeyValueItem[]>([]);
  protected readonly sourceFacts = signal<KeyValueItem[]>([]);
  protected readonly rows = signal<ChangeRow[]>([]);
  protected readonly record = signal<RecordFilter | null>(null);
  protected readonly recordLink = signal<string[] | null>(null);
  protected readonly technical = signal<KeyValueItem[]>([]);
  protected readonly showTechnical = signal(false);
  protected readonly origin = inject(OriginNav);
  protected readonly tone = severityTone;
  protected readonly reasonKey = (event: { severity: string; action: string }): string | null =>
    severityReasonKey(event.severity, event.action);

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const event = await firstValueFrom(this.api.getAuditEvent({ path: { id: this.id } }));
      const t = (text: { key: string; params: Record<string, unknown> }) => this.translate.instant(text.key, text.params) as string;
      this.facts.set([
        { label: this.translate.instant('audit.columns.time') as string, value: formatInstant(event.occurredAt, true) },
        {
          label: this.translate.instant('audit.columns.user') as string,
          value: event.actor.name ?? (this.translate.instant('audit.system') as string)
        },
        { label: this.translate.instant('audit.columns.event') as string, value: this.events.label(event.action).text },
        { label: this.translate.instant('audit.columns.record') as string, value: t(recordText(event.entityType, event.summary)) }
      ]);
      // The origin as an auditor reads it: the browser and system and the network address; the full agent string and the trace are one
      // click away (GAP-AUD-02), not seven lines of every event.
      const summary = summariseAgent(event.userAgent);
      this.sourceFacts.set([
        { label: this.translate.instant('audit.detail.userAgent') as string, value: summary ?? event.userAgent ?? null },
        { label: this.translate.instant('audit.detail.ip') as string, value: event.ip ?? null, mono: true }
      ]);
      this.technical.set([
        ...(summary && event.userAgent
          ? [{ label: this.translate.instant('audit.detail.fullAgent') as string, value: event.userAgent, mono: true }]
          : []),
        ...(event.traceId ? [{ label: this.translate.instant('audit.detail.trace') as string, value: event.traceId, mono: true }] : [])
      ]);
      // The audit log is the record of everything: a field the catalogue does not name shows as stored (`raw`), still with no id and no dump.
      this.rows.set(this.events.change(event.before, event.after, { unknownFields: 'raw' }));
      this.record.set(hasHistory(event.entityType, event.entityId) ? { entityType: event.entityType, entityId: event.entityId! } : null);
      this.recordLink.set(event.entityId ? recordRoute(event.entityType, event.entityId) : null);
      this.load.set({ state: 'ready', event });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
