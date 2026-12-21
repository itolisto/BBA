import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationPostingResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ComboboxComponent,
  type ComboOption,
  KeyValueComponent,
  type KeyValueItem,
  formatAmount,
  formatDate
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { type AccountField, accountReasonKey, editableLines, postingBody, sideTotal } from './posting-rules';

export interface PostDialogData {
  readonly movement: AssociationPostingResponse;
  /** The active posting accounts of the company's chart: the options of every picker. */
  readonly accounts: readonly ComboOption[];
  /** The chart could not be read: the pickers are empty and say so. */
  readonly accountsFailed: boolean;
}

/** What the page does next: `posted` (the movement moved to the posted tab) or `stale` (the server says it is no longer postable). */
export type PostDialogResult = 'posted' | 'stale';

/** The refusals that mean the movement is no longer what the queue showed: the page reloads. */
const STALE = new Set(['ASO_ALREADY_POSTED', 'ASO_NOT_POSTABLE']);

/**
 * "Contabilizar" one movement (UC-ASO-081, BR-ASO-029): the proposed entry with an account picker for every line the poster may
 * change (a savings part, the interest, the counterpart) and, read-only, the capital lines, which are the loan's stored receivable
 * account and cannot be changed. The poster chooses accounts only: the amounts, the date and the reference are the movement's, and
 * the request carries nothing else. The counterpart has no default for a deposit, a withdrawal or a payment, so it is asked for. One
 * `Idempotency-Key` per intention, kept on a retry; the server's refusals show in the dialog (a closed month leaves the movement in
 * the queue: `JRN_PERIOD_CLOSED`).
 */
@Component({
  selector: 'bba-posting-post-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.ledger.post.title' | translate: { number: data.movement.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="post-summary" [items]="summary()" />
          <p class="text-secondary">{{ 'association.ledger.post.hint' | translate }}</p>
          @if (data.accountsFailed) {
            <bba-banner tone="warning" data-testid="accounts-failed">{{ 'association.ledger.post.accountsFailed' | translate }}</bba-banner>
          }
          <ul class="lines" data-testid="post-lines">
            @for (line of data.movement.lines; track $index) {
              <li class="line" [attr.data-role]="line.role" [attr.data-side]="line.side">
                <div class="what">
                  <span class="role">{{ 'association.ledger.roles.' + line.role | translate }}</span>
                  <span class="side text-secondary">{{ 'association.ledger.sides.' + line.side | translate }}</span>
                  <span class="amount mono">{{ money(line.amount) }}</span>
                </div>
                @if (fieldOf(line); as field) {
                  <bba-combobox
                    [name]="field"
                    [attr.data-testid]="'account-' + field"
                    [label]="'association.ledger.post.account' | translate"
                    [control]="controls[field]!"
                    [options]="data.accounts"
                  />
                } @else {
                  <p class="fixed" data-testid="fixed-account">
                    <span class="mono">{{ line.accountCode }}</span> {{ line.accountName }}
                    <span class="text-secondary">{{ 'association.ledger.post.fixed' | translate }}</span>
                  </p>
                }
              </li>
            }
          </ul>
          <p class="balance" data-testid="post-balance" [class.text-secondary]="balanced()">
            {{
              (balanced() ? 'association.ledger.post.balanced' : 'association.ledger.post.unbalanced')
                | translate: { debit: money(debits()), credit: money(credits()) }
            }}
          </p>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="post-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-post"
          [label]="'association.ledger.post.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .lines {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .line {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    .what {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: var(--space-3);
    }
    .role {
      font-weight: var(--font-weight-semibold);
    }
    .amount {
      margin-inline-start: auto;
    }
    .fixed {
      margin: 0;
    }
    .balance {
      margin: 0;
      font-weight: var(--font-weight-semibold);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class PostDialog {
  protected readonly data = inject<PostDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PostDialog, PostDialogResult>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  /** One control per field the poster may fill, started at the line's default account and required. */
  protected readonly controls: Partial<Record<AccountField, FormControl<string | null>>> = Object.fromEntries(
    editableLines(this.data.movement.lines).map(({ line, field }) => [
      field,
      new FormControl<string | null>(line.accountId ?? null, { validators: [Validators.required] })
    ])
  );
  protected readonly form = new FormGroup(this.controls as Record<string, FormControl<string | null>>);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** The server says the movement is no longer what the queue showed: closing the dialog reloads the queue. */
  private readonly stale = signal(false);
  protected readonly debits = computed(() => sideTotal(this.data.movement.lines, 'DEBIT'));
  protected readonly credits = computed(() => sideTotal(this.data.movement.lines, 'CREDIT'));
  protected readonly balanced = computed(() => this.debits() === this.credits());
  protected readonly summary = computed<KeyValueItem[]>(() => {
    const t = (key: string) => this.translate.instant(`association.ledger.fields.${key}`) as string;
    const movement = this.data.movement;
    return [
      { label: t('number'), value: movement.number, mono: true },
      { label: t('reference'), value: movement.reference, mono: true },
      { label: t('date'), value: formatDate(movement.date) },
      { label: t('total'), value: formatAmount(movement.total) },
      { label: t('member'), value: movement.memberName ? `${movement.memberName} · ${movement.memberNumber}` : null }
    ];
  });

  protected readonly fieldOf = (line: AssociationPostingResponse['lines'][number]): AccountField | null =>
    editableLines([line])[0]?.field ?? null;

  protected money(cents: number): string {
    return formatAmount(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close(this.stale() ? 'stale' : undefined);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    const movement = this.data.movement;
    try {
      await firstValueFrom(
        this.api.postAssociationMovement(
          { path: { kind: movement.kind, id: movement.id }, header: { 'Idempotency-Key': this.key.current() } },
          postingBody(movement.lines, this.form.getRawValue())
        )
      );
      this.key.renew();
      this.dialogRef.close('posted');
    } catch (error) {
      let failure = failureOf(error, (field) => this.form.get(field));
      // An account the server refuses says why under its picker (a bank's, a system role's, a subledger's, a loan's receivable).
      for (const refused of toApiError(error).fieldErrors) {
        const key = accountReasonKey(refused);
        const control = key ? this.form.get(refused.field) : null;
        if (!key || !control) continue;
        control.setErrors({ server: { key, params: {} } });
        if (failure.code === 'VALIDATION_FAILED' && failure.key.startsWith('core.fieldErrors.')) failure = { ...failure, key, params: {} };
      }
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
      if (STALE.has(failure.code)) this.stale.set(true);
    }
  }
}
