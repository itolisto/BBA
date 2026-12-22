import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import type { SupplierInvoiceRequest } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { OriginNav } from '@bba/core';
import { PageHeaderComponent, ToastService } from '@bba/ui';
import { InvoiceFormComponent } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';

/**
 * "Registrar factura" (UC-PAY-003, `/compras/facturas/nueva`): the invoice form of `@bba/widgets` (shared with the record of a
 * received DTE, UC-INT-004), recording through `POST /supplier-invoices`; `?proveedor=&oc=` comes from an order's "Registrar
 * factura" (UC-PAY-003 A1). A posted invoice opens on its page with the toast of its number and its entry's.
 */
@Component({
  selector: 'bba-invoice-form-page',
  imports: [PageHeaderComponent, InvoiceFormComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backTo"
      [title]="'purchasing.invoiceForm.title' | translate"
      [subtitle]="'purchasing.invoiceForm.subtitle' | translate"
    />
    <bba-invoice-form [supplier]="proveedor()" [order]="oc()" [submit]="record" />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class InvoiceFormPage {
  readonly proveedor = input<string | undefined>();
  readonly oc = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/facturas',
    label: this.translate.instant('purchasing.invoices.title') as string
  });
  private readonly toast = inject(ToastService);

  protected readonly record = async (body: SupplierInvoiceRequest, key: string): Promise<void> => {
    // write-lock-ignore: bba-invoice-form holds its saving lock from before this call until this promise settles
    const saved = await firstValueFrom(this.api.recordSupplierInvoice({ header: { 'Idempotency-Key': key } }, body));
    if (saved.entry) {
      this.toast.success('widgets.invoiceForm.done', { number: saved.number, entry: saved.entry.number });
    } else {
      // UC-PAY-003 A5 (slice 12c): it differs from its order and waits for an authorisation.
      this.toast.success('widgets.invoiceForm.waiting', { number: saved.number, count: saved.differences?.length ?? 0 });
    }
    await this.router.navigate(['/compras/facturas', saved.id], carryOrigin(this.backTo));
  };
}
