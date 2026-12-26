import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { SaleResponse } from '@bba/api';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CONFIRM_REFRESH_LIMIT_MS,
  type ConfirmErrorLink,
  type ConfirmOptions,
  FieldComponent,
  MIN_REASON_LENGTH,
  ReasonComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { GoodsQuestionComponent, goodsControls, readGoods } from '../goods-question';
import { GOODS_WITH_CUSTOMER, type NoteGoods, noteBlockOf, voidReferenceRequired } from '../sale-note-rules';

/**
 * What "Anular venta" says and does, on either of its two windows: the shared confirmation when no units come back, this dialog when
 * they do. `action` takes [goods] only from this dialog.
 */
export interface VoidSaleOptions extends Omit<ConfirmOptions, 'action' | 'date' | 'reason' | 'cancelLabel' | 'tone'> {
  readonly reason: { readonly label: string; readonly maxLength: number };
  readonly action: (reason: string, goods?: NoteGoods) => Promise<void>;
  readonly refresh: () => Promise<unknown>;
}

export interface VoidSaleDialogData {
  /** A sale whose void puts units back (`voidReturnsGoods`). */
  readonly sale: SaleResponse;
  readonly options: VoidSaleOptions;
}

/**
 * "Anular venta" of a sale of goods (UC-SAL-004 E23, V344:N-103b): the confirmation's title, message, warning and reason, and then
 * what happened to the goods with the warehouse's receipt (`bba-goods-question`, the credit note form's). While units are still with
 * the customer the confirm is disabled and the dialog says what to do instead. It behaves as `ConfirmDialogService` does: the reason
 * focused and checked on submit, one request per press, not closable while it runs, a refusal inline (field errors on their
 * fields), and the page read again before it closes with `true`.
 */
@Component({
  selector: 'bba-void-sale-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    TranslatePipe,
    ButtonComponent,
    FieldComponent,
    ReasonComponent,
    GoodsQuestionComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ options.title | translate: options.params }}</h2>
    <form [formGroup]="form" (ngSubmit)="accept()" novalidate>
      <mat-dialog-content>
        <p>{{ options.message | translate: options.params }}</p>
        @if (options.warning) {
          <p class="text-secondary">{{ options.warning | translate: options.params }}</p>
        }
        <bba-field
          class="reason"
          [label]="options.reason.label | translate"
          [control]="reason"
          [multiline]="true"
          [maxLength]="options.reason.maxLength"
          [hint]="'ui.confirm.reasonHint' | translate"
          [required]="true"
          [autofocus]="true"
        />
        <bba-goods-question
          class="goods"
          data-testid="void-goods"
          [controls]="goods"
          [referenceRequired]="referenceRequired()"
          tip="sales.voidDialog.goodsReferenceTip"
          [advice]="advice"
        />
        @if (failure(); as failed) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.link; as link) {
            <a class="error-link" data-testid="confirm-error-link" [href]="href(link)" (click)="follow($event, link)">{{
              link.label | translate: link.params
            }}</a>
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="void-goods-blocked" [text]="blocked()" />
        <bba-button variant="text" [label]="'ui.confirm.cancel' | translate" [disabled]="running()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          tone="warn"
          [icon]="options.icon ?? null"
          [label]="options.confirmLabel | translate"
          [loading]="running()"
          [disabled]="!!blocked()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    p + p {
      margin-top: var(--space-2);
    }
    .reason,
    .goods,
    .form-error {
      margin-top: var(--space-3);
    }
    .reason {
      display: block;
    }
    .error-link {
      display: inline-block;
      margin-top: var(--space-2);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class VoidSaleDialogComponent {
  private readonly data = inject<VoidSaleDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<VoidSaleDialogComponent, boolean>>(MatDialogRef);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly options = this.data.options;
  /** A named customer whose sale takes a credit note is sent to a partial one; any other has the goods come back first. */
  protected readonly advice =
    this.data.sale.receiver.idKind !== 'CF' && noteBlockOf(this.data.sale, 'NCV') === null
      ? 'sales.voidDialog.withCustomerNote'
      : 'sales.voidDialog.withCustomerNoNote';

  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.maxLength(this.options.reason.maxLength)]
  });
  protected readonly goods = goodsControls(inject(DestroyRef));
  protected readonly form = new FormGroup({
    reason: this.reason,
    goodsOutcome: this.goods.outcome,
    goodsReference: this.goods.reference
  });
  private readonly choice = toSignal(this.goods.outcome.valueChanges, { initialValue: this.goods.outcome.value });
  protected readonly referenceRequired = computed(() => voidReferenceRequired(this.data.sale, this.choice()));
  protected readonly blocked = computed(() => (this.choice() === GOODS_WITH_CUSTOMER ? 'sales.voidDialog.withCustomerBlock' : null));
  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; link: ConfirmErrorLink | null } | null>(null);

  protected href(link: ConfirmErrorLink): string {
    return this.router.serializeUrl(this.router.createUrlTree([...link.route], { queryParams: link.queryParams ?? {} }));
  }

  /** The refusal's way out: the dialog closes (nothing was done) and the app goes where it is resolved. */
  protected follow(event: MouseEvent, link: ConfirmErrorLink): void {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.button !== 0) return;
    event.preventDefault();
    this.ref.close(false);
    void this.router.navigate([...link.route], { queryParams: link.queryParams ?? {} });
  }

  protected cancel(): void {
    if (!this.running()) this.ref.close(false);
  }

  protected async accept(): Promise<void> {
    if (this.running() || this.blocked()) return;
    const reason = this.reason.value.trim();
    const short = reason.length < MIN_REASON_LENGTH;
    if (short) {
      this.reason.setErrors(
        reason.length === 0 ? { required: true } : { minlength: { requiredLength: MIN_REASON_LENGTH, actualLength: reason.length } }
      );
      this.reason.markAsTouched();
    }
    const goods = readGoods(this.goods, this.referenceRequired());
    if (short || !goods) {
      const first = short ? '.reason textarea' : this.goods.outcome.invalid ? '.goods input' : '.goods .reference input';
      this.host.nativeElement.querySelector<HTMLElement>(first)?.focus();
      return;
    }
    this.running.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      await this.options.action(reason, goods);
    } catch (error) {
      const failure = toApiError(error);
      for (const item of failure.fieldErrors) {
        const control = this.form.get(item.field);
        control?.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        control?.markAsTouched();
      }
      this.failure.set({
        key: this.options.errorKey?.(failure) ?? errorKey(failure.code),
        params: this.options.errorParams?.(failure) ?? { ...failure.params },
        link: this.options.errorLink?.(failure) ?? null
      });
      this.running.set(false);
      this.ref.disableClose = false;
      return;
    }
    await this.refreshed();
    this.ref.close(true);
  }

  /** The page's read, for no longer than the confirmation waits: the void did succeed, and a failed read is the page's to show. */
  private async refreshed(): Promise<void> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const limit = new Promise<void>((resolve) => (timer = setTimeout(resolve, CONFIRM_REFRESH_LIMIT_MS)));
    try {
      await Promise.race([this.options.refresh(), limit]);
    } catch {
      // Nothing to say here.
    } finally {
      clearTimeout(timer);
    }
  }
}
