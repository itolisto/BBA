import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { MovementResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type ValueEntry, movementTone, proofSize, valueEntries } from './movements-rules';

export interface MovementDetailData {
  readonly id: string;
  /** The employee's name when the list knows it (the answer carries the code only). */
  readonly employeeName?: string | null;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; movement: MovementResponse };

/**
 * A movement whole (UC-PRL-107): its status and dates, the values it holds (an Alta's read from its file, the account number as the API
 * sends it, masked unless the reader may see it), each revision a correction left (BR-PRL-078) and a suspension's proof, downloaded
 * through a fresh link (UC-PRL-108; the key is never shown). A read-only dialog.
 */
@Component({
  selector: 'bba-movement-detail',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    ButtonComponent,
    ErrorStateComponent,
    KeyValueComponent,
    SpinnerComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.movements.detail.title' | translate }}</h2>
    <mat-dialog-content>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.movements.detail.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="read()" />
        }
        @default {
          @if (ready(); as m) {
            <div class="head">
              <span class="mono" data-testid="detail-number">{{ m.number }}</span>
              <bba-status-tag
                data-testid="detail-status"
                [tone]="tone(m.status)"
                [label]="'payroll.movements.status.' + m.status | translate"
              />
            </div>
            <bba-key-value data-testid="detail-facts" [items]="facts(m)" />
            @if (m.proof; as proof) {
              <div class="proof" data-testid="detail-proof">
                <span>{{ proof.name }} · {{ size(proof.size) }}</span>
                <bba-button
                  variant="outlined"
                  icon="download"
                  data-testid="download-proof"
                  [label]="'payroll.movements.detail.downloadProof' | translate"
                  [loading]="downloading()"
                  (clicked)="download(m)"
                />
              </div>
            }
            <h3 class="subheading">{{ 'payroll.movements.detail.values' | translate }}</h3>
            <bba-key-value data-testid="detail-values" [items]="items(m.values)" />
            @if (m.revisions.length > 0) {
              <h3 class="subheading">{{ 'payroll.movements.detail.revisions' | translate }}</h3>
              @for (revision of m.revisions; track revision.revision) {
                <section class="revision" data-testid="detail-revision" [attr.data-revision]="revision.revision">
                  <p class="text-secondary">
                    {{ 'payroll.movements.detail.revision' | translate: { revision: revision.revision, at: instant(revision.recordedAt) } }}
                  </p>
                  <bba-key-value [items]="items(revision.snapshot)" />
                </section>
              }
            }
          }
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="filled" data-testid="close-detail" [label]="'payroll.movements.detail.close' | translate" (clicked)="close()" />
    </mat-dialog-actions>
  `,
  styles: `
    .head,
    .proof {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
      margin-bottom: var(--space-3);
    }
    .subheading {
      margin: var(--space-4) 0 var(--space-2);
      font-size: var(--font-size-subheading);
    }
    .revision {
      margin-bottom: var(--space-3);
    }
    .revision p {
      margin: 0 0 var(--space-2);
    }
  `
})
export class MovementDetail implements OnInit {
  private readonly data = inject<MovementDetailData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<MovementDetail>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);

  ngOnInit(): void {
    void this.read();
  }

  protected ready(): MovementResponse | null {
    const load = this.load();
    return load.state === 'ready' ? load.movement : null;
  }

  protected async read(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', movement: await firstValueFrom(this.api.getMovement({ path: { id: this.data.id } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected close(): void {
    this.ref.close();
  }

  protected tone = movementTone;
  protected size = proofSize;
  protected instant = formatInstant;

  protected facts(m: MovementResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(key) as string;
    const item = (label: string, value: string | null | undefined, mono = false): KeyValueItem => ({
      label: t(label),
      value: value ?? null,
      mono
    });
    const employee = [m.employeeCode, this.data.employeeName].filter(Boolean).join(' · ');
    return [
      item('payroll.movements.columns.kind', t(`payroll.movements.kind.${m.kind}`)),
      item('payroll.fields.employee', employee || null),
      item('payroll.movements.fields.effectiveFrom', m.effectiveFrom ? formatDate(m.effectiveFrom) : null),
      item('payroll.movements.fields.effectiveTo', m.effectiveTo ? formatDate(m.effectiveTo) : null),
      item('payroll.movements.fields.reference', m.reference),
      item('payroll.movements.fields.reason', m.reason),
      item(
        'payroll.movements.fields.salaryAdjustment',
        m.salaryAdjustment === null || m.salaryAdjustment === undefined ? null : formatMoney(m.salaryAdjustment)
      ),
      item('payroll.movements.detail.revisionNumber', String(m.revision)),
      item('payroll.movements.detail.recordedAt', formatInstant(m.recordedAt)),
      item('payroll.movements.detail.authorisedAt', m.authorisedAt ? formatInstant(m.authorisedAt) : null),
      item('payroll.movements.detail.withdrawnAt', m.withdrawnAt ? formatInstant(m.withdrawnAt) : null),
      item('payroll.movements.detail.withdrawReason', m.withdrawReason)
    ].filter((entry) => entry.value !== null);
  }

  /** A value as the person reads it. A label the catalogue lacks shows the field's raw name. */
  protected items(values: Readonly<Record<string, unknown>>): KeyValueItem[] {
    return valueEntries(values).map((entry) => ({
      label: this.label(entry.key),
      value: this.text(entry),
      mono: entry.key === 'cui' || entry.key.endsWith('Number')
    }));
  }

  private label(key: string): string {
    for (const path of [`payroll.movements.fields.${key}`, `payroll.fields.${key}`]) {
      const text = this.translate.instant(path) as string;
      if (text !== path) return text;
    }
    return key;
  }

  private text(entry: ValueEntry): string {
    const t = (key: string) => this.translate.instant(key) as string;
    switch (entry.kind) {
      case 'money':
        return formatMoney(Number(entry.value));
      case 'date':
        return formatDate(String(entry.value));
      case 'flag':
        return t(entry.value ? 'payroll.movements.yes' : 'payroll.movements.no');
      case 'enum': {
        for (const path of [
          `payroll.${entry.key}.${entry.value}`,
          `payroll.weekday.${entry.value}`,
          `payroll.movements.${entry.key}.${entry.value}`,
          `payroll.movements.isr.${entry.value}`,
          `payroll.movements.accountType.${entry.value}`,
          `payroll.movements.licence.${entry.value}`
        ]) {
          const text = t(path);
          if (text !== path) return text;
        }
        return String(entry.value);
      }
      default:
        return String(entry.value);
    }
  }

  /** UC-PRL-108: a fresh link each time (it lasts minutes); a PDF saves, an image opens (ADR-0019). */
  protected async download(m: MovementResponse): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      const link = await firstValueFrom(this.api.getSuspensionProof({ path: { id: m.id } }));
      window.open(link.url, '_blank', 'noopener');
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.downloading.set(false);
    }
  }
}
