import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, KeyValueComponent, type KeyValueItem } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface ValidateDialogData {
  readonly customer: CustomerResponse;
  /** What the reviewer is about to approve: credit, IVA and the three accounts, already formatted. */
  readonly items: readonly KeyValueItem[];
}

/**
 * "¿Validar a …?" (UC-CLI-005, PARTNERS-05): the lead sentence, then the terms and accounts the reviewer is signing off as a list of
 * label and value, not one run-on sentence. It sends the version on screen as `If-Match` and closes with the customer; a refusal
 * (`CLI_NOT_QUALIFIED`, segregation of duties) is said inline and the dialog stays open.
 */
@Component({
  selector: 'bba-customer-validate-dialog',
  imports: [MatDialogTitle, MatDialogContent, MatDialogActions, MatIcon, ButtonComponent, KeyValueComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'partners.page.confirm.validate.title' | translate: { name: data.customer.legalName } }}</h2>
    <mat-dialog-content>
      <p>{{ 'partners.customers.confirm.validate' | translate }}</p>
      <bba-key-value data-testid="validate-terms" [items]="data.items" />
      @if (failure(); as failed) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failed.key | translate: failed.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'ui.confirm.cancel' | translate" [disabled]="running()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="fact_check"
        data-testid="confirm-validate"
        [label]="'partners.page.confirm.validate.confirm' | translate"
        [loading]="running()"
        (clicked)="accept()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p {
      margin: 0 0 var(--space-3);
    }
    .form-error {
      margin-top: var(--space-3);
    }
  `
})
export class CustomerValidateDialog {
  protected readonly data = inject<ValidateDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<CustomerValidateDialog, CustomerResponse>>(MatDialogRef);
  private readonly api = inject(CliApi);

  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.running()) this.ref.close();
  }

  protected async accept(): Promise<void> {
    if (this.running()) return;
    this.running.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.validateCustomer({ path: { id: this.data.customer.id }, header: { 'If-Match': `"${this.data.customer.version}"` } })
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } });
      this.running.set(false);
      this.ref.disableClose = false;
    }
  }
}
