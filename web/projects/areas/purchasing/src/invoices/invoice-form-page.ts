import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import type { SupplierInvoiceRequest } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { ButtonComponent, PageHeaderComponent, ToastService } from '@bba/ui';
import { InvoiceFormComponent } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/**
 * "Registrar factura" (UC-PAY-003, `/compras/facturas/nueva`): the invoice form of `@bba/widgets` (shared with the record of a
 * received DTE, UC-INT-004), recording through `POST /supplier-invoices`; `?proveedor=&oc=` comes from an order's "Registrar
 * factura" (UC-PAY-003 A1). A posted invoice opens on its page with the toast of its number and its entry's.
 */
@Component({
  selector: 'bba-invoice-form-page',
  imports: [PageHeaderComponent, ButtonComponent, InvoiceFormComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'purchasing.invoiceForm.title' | translate" [subtitle]="'purchasing.invoiceForm.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="arrow_back" [label]="'purchasing.invoiceForm.back' | translate" (clicked)="back()" />
      </div>
    </bba-page-header>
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
  private readonly toast = inject(ToastService);

  protected readonly record = async (body: SupplierInvoiceRequest, key: string): Promise<void> => {
    const saved = await firstValueFrom(this.api.recordSupplierInvoice({ header: { 'Idempotency-Key': key } }, body));
    if (saved.entry) {
      this.toast.success('widgets.invoiceForm.done', { number: saved.number, entry: saved.entry.number });
    } else {
      // UC-PAY-003 A5 (slice 12c): it differs from its order and waits for an authorisation.
      this.toast.success('widgets.invoiceForm.waiting', { number: saved.number, count: saved.differences?.length ?? 0 });
    }
    void this.router.navigate(['/compras/facturas', saved.id]);
  };

  protected back(): void {
    void this.router.navigate(['/compras/facturas']);
  }
}
