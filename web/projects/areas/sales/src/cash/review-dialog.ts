import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { CashSessionResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  FieldComponent,
  RadioGroupComponent,
  StatusTagComponent,
  formatInstant,
  formatMoney,
  type RadioOption
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DIFFERENCE_TONE, REVIEW_REASON_LENGTH, differenceKind } from '../cash-rules';
import { period, required } from './deposit-dialog';

export interface ReviewDialogData {
  readonly session: CashSessionResponse;
  /** The company's limit (UC-POS-008) the count was above. */
  readonly limit: number;
}

/** The session after the review, or a refusal that closed the dialog so the page shows what is stored now. */
export type ReviewDialogResult = { readonly saved: CashSessionResponse } | { readonly reload: true };

type Decision = 'CONFIRM' | 'REJECT';

/**
 * "Revisar cierre" (UC-POS-007, BR-POS-007): the count of a session in review (the expected cash, the count, the difference, the
 * limit, the notes and who counted) and the reason, required; for a shortage, who bears it (BR-POS-013, slice 15b stage 4: the
 * cashier, a receivable from them, or the company, a loss), required to confirm; then "Confirmar cierre" (the difference posts on
 * the count's date to the account of its role, the session closes) or "Rechazar cierre" (the count is discarded, the session opens
 * again; it names no bearer), the pair of
 * an approval (patterns.md: one filled confirm, an outlined warn reject). Sends the session's version as `If-Match` and one
 * `Idempotency-Key` per decision and reason. A refusal of the posting (a system account, a dimension, the period) is said in the
 * dialog, which stays open so the reviewer may reject instead; a stale or settled session closes it and the page reloads.
 */
@Component({
  selector: 'bba-review-close-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    RadioGroupComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.review.title' | translate: { number: session.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="decide()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="review-facts">
            <div>
              <dt class="text-caption">{{ 'sales.cash.expectedCash' | translate }}</dt>
              <dd class="figure">Q {{ money(session.expectedCash) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.countedCash' | translate }}</dt>
              <dd class="figure" data-testid="review-counted">Q {{ money(session.countedCash ?? 0) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.difference' | translate }}</dt>
              <dd data-testid="review-difference"><bba-status-tag [tone]="difference.tone" [label]="difference.label" /></dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.review.limit' | translate }}</dt>
              <dd>Q {{ money(data.limit) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.review.counter' | translate }}</dt>
              <dd>
                {{ 'sales.cash.countedByValue' | translate: { name: session.closedBy?.name ?? '—', when: instant(session.closedAt) } }}
              </dd>
            </div>
            <div class="wide">
              <dt class="text-caption">{{ 'sales.cash.closeNotes' | translate }}</dt>
              <dd>{{ session.closeNotes || '—' }}</dd>
            </div>
          </dl>
          <bba-radio-group
            data-testid="review-decision"
            [label]="'sales.cash.review.decision' | translate"
            [control]="decision"
            [options]="decisions"
          />
          @if (chosen() === 'CONFIRM' && shortage) {
            <bba-radio-group
              data-testid="review-bearer"
              [label]="'sales.cash.review.bearer' | translate"
              [control]="bearer"
              [options]="bearers"
            />
          }
          <bba-field
            data-testid="review-reason"
            [label]="'sales.cash.review.reason' | translate"
            [control]="reason"
            [multiline]="true"
            [rows]="2"
            [maxLength]="reasonLength"
            [hint]="'sales.cash.review.reasonHint' | translate"
          />
          <bba-banner tone="warning">{{ 'sales.cash.review.warning' | translate }}</bba-banner>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="review-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              [label]="'sales.form.systemAccounts' | translate"
              (clicked)="goToSystemAccounts()"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving() !== null" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [tone]="chosen() === 'REJECT' ? 'warn' : 'default'"
          [icon]="chosen() === 'REJECT' ? 'undo' : 'task_alt'"
          data-testid="review-submit"
          [label]="submitLabel() | translate"
          [loading]="saving() !== null"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    .facts .wide {
      grid-column: 1 / -1;
    }
    dd {
      margin: 0;
    }
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ReviewCloseDialog {
  protected readonly data = inject<ReviewDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReviewCloseDialog, ReviewDialogResult>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly session = this.data.session;
  protected readonly reasonLength = REVIEW_REASON_LENGTH;
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, required('sales.cash.review.reasonRequired'), Validators.maxLength(REVIEW_REASON_LENGTH)]
  });
  /** BR-POS-013: a shortage's confirmation names who bears it; an overage has no bearer. */
  protected readonly shortage = (this.session.difference ?? 0) < 0;
  protected readonly bearer = new FormControl<string | null>(null, [Validators.required, required('sales.cash.review.bearerRequired')]);
  /** The review's decision (GAP-SALES-03): chosen first, then who bears a shortage (only to confirm) and the reason. */
  protected readonly decision = new FormControl<Decision | null>(null, [
    Validators.required,
    required('sales.cash.review.decisionRequired')
  ]);
  protected readonly decisions: RadioOption[] = [
    {
      value: 'CONFIRM',
      label: this.translate.instant(
        this.shortage ? 'sales.cash.review.decisionConfirmShortage' : 'sales.cash.review.decisionConfirmOverage'
      ) as string,
      hint: this.translate.instant(this.shortage ? 'sales.cash.review.confirmShortage' : 'sales.cash.review.confirmOption') as string
    },
    {
      value: 'REJECT',
      label: this.translate.instant('sales.cash.review.decisionReject') as string,
      hint: this.translate.instant('sales.cash.review.rejectOption') as string
    }
  ];
  protected readonly chosen = toSignal(this.decision.valueChanges, { initialValue: null });
  /** One primary whose label follows the decision. */
  protected readonly submitLabel = computed(() => {
    const chosen = this.chosen();
    return chosen === 'CONFIRM'
      ? 'sales.cash.review.confirmAction'
      : chosen === 'REJECT'
        ? 'sales.cash.review.reject'
        : 'sales.cash.review.submit';
  });
  protected readonly bearers: RadioOption[] = (['CASHIER', 'COMPANY'] as const).map((value) => ({
    value,
    label: this.translate.instant(`sales.cash.shortageBearer.${value}`) as string,
    hint: this.translate.instant(`sales.cash.review.bearerHint.${value}`) as string
  }));
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ decision: this.decision, reason: this.reason });
  protected readonly saving = signal<Decision | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);
  protected readonly difference = (() => {
    const value = this.session.difference ?? 0;
    const kind = differenceKind(value);
    return {
      tone: DIFFERENCE_TONE[kind],
      label: this.translate.instant(`sales.cash.differenceKind.${kind}`, { amount: formatMoney(Math.abs(value)) }) as string
    };
  })();

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  protected cancel(): void {
    if (this.saving() === null) this.dialogRef.close();
  }

  protected goToSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  protected async decide(): Promise<void> {
    if (this.saving() !== null) return;
    this.decision.markAsTouched();
    this.reason.markAsTouched();
    const decision = this.decision.value;
    // The bearer only for a shortage's confirmation (E8): a rejection or an overage sends none.
    const withBearer = decision === 'CONFIRM' && this.shortage;
    if (withBearer) this.bearer.markAsTouched();
    if (decision === null || this.reason.invalid || (withBearer && this.bearer.invalid)) return;
    const body = {
      decision,
      reason: this.reason.value.trim(),
      ...(withBearer ? { bearer: this.bearer.value as 'CASHIER' | 'COMPANY' } : {})
    };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(decision);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.reviewCashClose(
          {
            path: { id: this.session.id },
            header: { 'If-Match': `"${this.session.version}"`, 'Idempotency-Key': this.key.current() }
          },
          body
        )
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      const failure = toApiError(error);
      const params = { ...failure.params } as Record<string, unknown>;
      if (failure.code === 'POS_SESSION_NOT_IN_REVIEW' || failure.code === 'VERSION_CONFLICT') {
        // E3, E5: another person reviewed it meanwhile; the page shows what is stored now.
        this.dialogRef.close({ reload: true });
        return;
      }
      if (failure.code === 'SAL_SYSTEM_ACCOUNT_MISSING') {
        this.failure.set({
          key: 'sales.cash.close.roleMissing',
          params: { role: this.roleLabel(String(params['role'] ?? 'CASH_DIFFERENCE')) },
          systemAccounts: this.store.can('account.update')
        });
      } else if (failure.code === 'JRN_PERIOD_CLOSED') {
        this.failure.set({ key: 'sales.cash.periodClosed', params: { period: period(params) } });
      } else if (failure.code === 'POS_REVIEW_SAME_PERSON') {
        this.failure.set({
          key: params['role'] === 'COUNTER' ? 'sales.cash.review.barredCounter' : 'sales.cash.review.barredCashier',
          params: {}
        });
      } else {
        this.failure.set({ key: errorKey(failure.code), params });
      }
      this.saving.set(null);
      this.dialogRef.disableClose = false;
    }
  }

  private roleLabel(role: string): string {
    const key = `sales.role.${role}`;
    const text = this.translate.instant(key) as string;
    return text === key ? role : text;
  }
}
